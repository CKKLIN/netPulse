use crate::cert::CertManager;
use crate::pipeline::{HttpMessage, HttpResponseMessage, Pipeline, RouteAction};
use crate::storage::{CaptureStore, CaptureSummary};
use rustls::pki_types::ServerName;
use rustls::{ClientConfig, RootCertStore};
use std::pin::Pin;
use std::sync::atomic::{AtomicU64, Ordering};
use std::sync::Arc;
use std::task::{Context, Poll};
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};
use tokio::io::{AsyncRead, AsyncReadExt, AsyncWrite, AsyncWriteExt, ReadBuf};
use tokio::net::{TcpListener, TcpStream};
use tokio_rustls::{TlsAcceptor, TlsConnector};
use tracing::{debug, warn};

const UPSTREAM_CONNECT_TIMEOUT: Duration = Duration::from_secs(15);
const TLS_ACCEPT_TIMEOUT: Duration = Duration::from_secs(10);

struct CountingStream<S> {
    inner: S,
    read_bytes: Arc<AtomicU64>,
}

impl<S> CountingStream<S> {
    fn new(inner: S) -> (Self, Arc<AtomicU64>) {
        let counter = Arc::new(AtomicU64::new(0));
        (
            Self {
                inner,
                read_bytes: Arc::clone(&counter),
            },
            counter,
        )
    }
}

impl<S: AsyncRead + Unpin> AsyncRead for CountingStream<S> {
    fn poll_read(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &mut ReadBuf<'_>,
    ) -> Poll<std::io::Result<()>> {
        let before = buf.filled().len();
        let res = Pin::new(&mut self.inner).poll_read(cx, buf);
        let after = buf.filled().len();
        if after > before {
            self.read_bytes
                .fetch_add((after - before) as u64, Ordering::Relaxed);
        }
        res
    }
}

impl<S: AsyncWrite + Unpin> AsyncWrite for CountingStream<S> {
    fn poll_write(
        mut self: Pin<&mut Self>,
        cx: &mut Context<'_>,
        buf: &[u8],
    ) -> Poll<std::io::Result<usize>> {
        Pin::new(&mut self.inner).poll_write(cx, buf)
    }

    fn poll_flush(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_flush(cx)
    }

    fn poll_shutdown(mut self: Pin<&mut Self>, cx: &mut Context<'_>) -> Poll<std::io::Result<()>> {
        Pin::new(&mut self.inner).poll_shutdown(cx)
    }
}

/// High-performance async HTTP/HTTPS MITM proxy with zero-copy bypass.
pub struct ProxyServer {
    cert_mgr: Arc<CertManager>,
    store: Arc<CaptureStore>,
    pipeline: Arc<Pipeline>,
    tls_client_cfg: Arc<ClientConfig>,
}

impl ProxyServer {
    pub fn new(
        cert_mgr: Arc<CertManager>,
        store: Arc<CaptureStore>,
        pipeline: Arc<Pipeline>,
    ) -> Self {
        let mut root_store = RootCertStore::empty();
        root_store.extend(webpki_roots::TLS_SERVER_ROOTS.iter().cloned());
        let client_cfg = ClientConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()
        .expect("valid TLS versions")
        .with_root_certificates(root_store)
        .with_no_client_auth();

        Self {
            cert_mgr,
            store,
            pipeline,
            tls_client_cfg: Arc::new(client_cfg),
        }
    }

    pub async fn run(
        self: Arc<Self>,
        bind_addr: &str,
        mut shutdown: tokio::sync::watch::Receiver<bool>,
    ) -> std::io::Result<u16> {
        let listener = TcpListener::bind(bind_addr).await?;
        let port = listener.local_addr()?.port();

        tokio::spawn(async move {
            loop {
                tokio::select! {
                    _ = shutdown.changed() => {
                        if *shutdown.borrow() {
                            break;
                        }
                    }
                    accepted = listener.accept() => {
                        match accepted {
                            Ok((stream, peer)) => {
                                let srv = Arc::clone(&self);
                                tokio::spawn(async move {
                                    let uid = resolve_uid_for_port(peer.port());
                                    if let Err(e) = srv.handle_client(stream, uid).await {
                                        debug!("client session ended: {e}");
                                    }
                                });
                            }
                            Err(e) => {
                                warn!("accept error: {e}");
                            }
                        }
                    }
                }
            }
        });

        Ok(port)
    }

    async fn handle_client(&self, mut client: TcpStream, uid: i32) -> Result<(), Box<dyn std::error::Error + Send + Sync>> {
        let mut buf = [0u8; 8192];
        let n = client.read(&mut buf).await?;
        if n == 0 {
            return Ok(());
        }

        let head = &buf[..n];
        let mut headers = [httparse::EMPTY_HEADER; 64];
        let mut req = httparse::Request::new(&mut headers);
        let status = req.parse(head)?;

        if req.method == Some("CONNECT") {
            let target = req.path.unwrap_or("");
            let (host, port) = split_host_port(target, 443);

            match self.pipeline.decide_connect(&host, port) {
                RouteAction::Block => {
                    client.write_all(b"HTTP/1.1 403 Forbidden\r\n\r\n").await?;
                    return Ok(());
                }
                RouteAction::Bypass => {
                    let start = Instant::now();
                    let mut upstream = match tokio::time::timeout(
                        UPSTREAM_CONNECT_TIMEOUT,
                        TcpStream::connect((host.as_str(), port)),
                    )
                    .await
                    {
                        Ok(Ok(s)) => s,
                        Ok(Err(e)) => {
                            let _ = client.write_all(b"HTTP/1.1 502 Bad Gateway\r\n\r\n").await;
                            return Err(Box::new(e));
                        }
                        Err(_) => {
                            let _ = client.write_all(b"HTTP/1.1 504 Gateway Timeout\r\n\r\n").await;
                            return Ok(());
                        }
                    };
                    client
                        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                        .await?;

                    let record_id = self.store.alloc_id();
                    self.store.push_summary(CaptureSummary {
                        id: record_id,
                        timestamp_ms: now_unix_ms(),
                        uid,
                        protocol: "BYPASS".into(),
                        method: "PASS".into(),
                        host: host.clone(),
                        path: format!(":{port} · 直通透传"),
                        status: 0,
                        latency_ms: 0,
                        req_size: 0,
                        res_size: 0,
                        req_headers: Vec::new(),
                        res_headers: vec![("X-Muerzhi-Mode".into(), "bypass-tunnel".into())],
                        req_body_ref: None,
                        res_body_ref: None,
                    });

                    let (up_bytes, down_bytes) =
                        tokio::io::copy_bidirectional(&mut client, &mut upstream)
                            .await
                            .unwrap_or((0, 0));
                    self.store.update_tunnel_stats(
                        record_id,
                        start.elapsed().as_millis() as u64,
                        up_bytes,
                        down_bytes,
                    );
                    return Ok(());
                }
                RouteAction::Inspect => {
                    let start = Instant::now();
                    client
                        .write_all(b"HTTP/1.1 200 Connection Established\r\n\r\n")
                        .await?;
                    let server_cfg = self.cert_mgr.server_config_for(&host)?;
                    let acceptor = TlsAcceptor::from(server_cfg);
                    let (counting_client, read_counter) = CountingStream::new(client);

                    let accept_res = tokio::time::timeout(
                        TLS_ACCEPT_TIMEOUT,
                        acceptor.accept(counting_client),
                    )
                    .await;

                    let mut tls_client = match accept_res {
                        Ok(Ok(s)) => s,
                        Ok(Err(e)) => {
                            if read_counter.load(Ordering::Relaxed) > 0 {
                                self.store.record_tls_failure(uid);
                                self.pipeline.notify_tls_client_failure(&host);
                                self.store.push_summary(CaptureSummary {
                                    id: self.store.alloc_id(),
                                    timestamp_ms: now_unix_ms(),
                                    uid,
                                    protocol: "TLS-ERR".into(),
                                    method: "TLS".into(),
                                    host: host.clone(),
                                    path: format!(":{port} · 证书被拒，已自动旁路后续连接"),
                                    status: 0,
                                    latency_ms: start.elapsed().as_millis() as u64,
                                    req_size: read_counter.load(Ordering::Relaxed),
                                    res_size: 0,
                                    req_headers: Vec::new(),
                                    res_headers: vec![
                                        ("X-Muerzhi-Mode".into(), "auto-bypass-triggered".into()),
                                        ("X-Muerzhi-Error".into(), e.to_string()),
                                    ],
                                    req_body_ref: None,
                                    res_body_ref: None,
                                });
                            }
                            return Err(Box::new(e));
                        }
                        Err(_) => {
                            if read_counter.load(Ordering::Relaxed) > 0 {
                                self.store.record_tls_failure(uid);
                                self.pipeline.notify_tls_client_failure(&host);
                            }
                            return Ok(());
                        }
                    };

                    let upstream = tokio::time::timeout(
                        UPSTREAM_CONNECT_TIMEOUT,
                        TcpStream::connect((host.as_str(), port)),
                    )
                    .await
                    .map_err(|_| std::io::Error::new(std::io::ErrorKind::TimedOut, "upstream tcp timeout"))??;
                    let connector = TlsConnector::from(Arc::clone(&self.tls_client_cfg));
                    let server_name = ServerName::try_from(host.clone())?;
                    let mut tls_upstream = tokio::time::timeout(
                        UPSTREAM_CONNECT_TIMEOUT,
                        connector.connect(server_name, upstream),
                    )
                    .await
                    .map_err(|_| std::io::Error::new(std::io::ErrorKind::TimedOut, "upstream tls timeout"))??;

                    self.relay_http_stream(&mut tls_client, &mut tls_upstream, "HTTPS", &host, uid, None)
                        .await?;
                    return Ok(());
                }
            }
        }

        // Plain HTTP request
        if status.is_partial() {
            return Ok(());
        }
        let host_hdr = req
            .headers
            .iter()
            .find(|h| h.name.eq_ignore_ascii_case("host"))
            .and_then(|h| std::str::from_utf8(h.value).ok())
            .unwrap_or("");
        let (host, port) = split_host_port(host_hdr, 80);
        if host.is_empty() {
            return Ok(());
        }

        if self.pipeline.decide_connect(&host, port) == RouteAction::Block {
            client.write_all(b"HTTP/1.1 403 Forbidden\r\n\r\n").await?;
            return Ok(());
        }

        let mut upstream = tokio::time::timeout(
            UPSTREAM_CONNECT_TIMEOUT,
            TcpStream::connect((host.as_str(), port)),
        )
        .await
        .map_err(|_| std::io::Error::new(std::io::ErrorKind::TimedOut, "upstream tcp timeout"))??;
        self.relay_http_stream(&mut client, &mut upstream, "HTTP", &host, uid, Some(head))
            .await?;
        Ok(())
    }

    async fn relay_http_stream<C, U>(
        &self,
        client: &mut C,
        upstream: &mut U,
        protocol: &str,
        host: &str,
        uid: i32,
        initial_bytes: Option<&[u8]>,
    ) -> Result<(), Box<dyn std::error::Error + Send + Sync>>
    where
        C: AsyncRead + AsyncWrite + Unpin,
        U: AsyncRead + AsyncWrite + Unpin,
    {
        let mut pending_req = Vec::with_capacity(8192);
        if let Some(init) = initial_bytes {
            pending_req.extend_from_slice(init);
        }

        loop {
            let mut tmp = [0u8; 16384];
            let req_total_len = loop {
                if let Some(len) = complete_http_request_len(&pending_req) {
                    break len;
                }
                let n = client.read(&mut tmp).await?;
                if n == 0 {
                    if pending_req.is_empty() {
                        return Ok(());
                    }
                    break pending_req.len();
                }
                pending_req.extend_from_slice(&tmp[..n]);
                if pending_req.len() > 8 * 1024 * 1024 {
                    break pending_req.len();
                }
            };

            let req_buf: Vec<u8> = pending_req.drain(..req_total_len).collect();
            let start = Instant::now();
            let mut parsed_req = parse_http_request_message(&req_buf, host);
            self.pipeline.process_request(&mut parsed_req);

            let req_wants_close = has_connection_close(&parsed_req.headers);
            let is_head_req = parsed_req.method.eq_ignore_ascii_case("HEAD");

            upstream.write_all(&req_buf).await?;

            let mut res_buf = Vec::with_capacity(16384);
            let mut upstream_eof = false;
            loop {
                let n = upstream.read(&mut tmp).await?;
                if n == 0 {
                    upstream_eof = true;
                    break;
                }
                res_buf.extend_from_slice(&tmp[..n]);
                client.write_all(&tmp[..n]).await?;
                if is_http_response_complete(&res_buf, is_head_req)
                    || res_buf.len() > 32 * 1024 * 1024
                {
                    break;
                }
            }

            let mut parsed_res = parse_http_response_message(&res_buf);
            self.pipeline.process_response(&parsed_req, &mut parsed_res);

            let res_status = parsed_res.status;
            let res_wants_close = has_connection_close(&parsed_res.headers);
            let req_body_ref = self.store.write_payload(&parsed_req.body)?;
            let res_body_ref = self.store.write_payload(&parsed_res.body)?;

            let ts = now_unix_ms();

            self.store.push_summary(CaptureSummary {
                id: self.store.alloc_id(),
                timestamp_ms: ts,
                uid,
                protocol: protocol.to_string(),
                method: parsed_req.method,
                host: parsed_req.host,
                path: parsed_req.path,
                status: res_status,
                latency_ms: start.elapsed().as_millis() as u64,
                req_size: req_buf.len() as u64,
                res_size: res_buf.len() as u64,
                req_headers: parsed_req.headers,
                res_headers: parsed_res.headers,
                req_body_ref,
                res_body_ref,
            });

            if res_status == 101 {
                let _ = tokio::io::copy_bidirectional(client, upstream).await;
                break;
            }

            if upstream_eof || req_wants_close || res_wants_close || res_buf.len() > 32 * 1024 * 1024 {
                break;
            }
        }

        Ok(())
    }
}

fn now_unix_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .unwrap_or_default()
        .as_millis() as u64
}

fn resolve_uid_for_port(src_port: u16) -> i32 {
    #[cfg(any(target_os = "android", target_os = "linux"))]
    {
        let target_hex = format!(":{:04X}", src_port);
        for proc_path in ["/proc/net/tcp", "/proc/net/tcp6"] {
            if let Ok(content) = std::fs::read_to_string(proc_path) {
                for line in content.lines().skip(1) {
                    let cols: Vec<&str> = line.split_whitespace().collect();
                    if cols.len() >= 8 && cols[1].ends_with(&target_hex) {
                        if let Ok(uid) = cols[7].parse::<i32>() {
                            return uid;
                        }
                    }
                }
            }
        }
    }
    #[cfg(not(any(target_os = "android", target_os = "linux")))]
    let _ = src_port;
    0
}

fn split_host_port(input: &str, default_port: u16) -> (String, u16) {
    if let Some((h, p)) = input.rsplit_once(':') {
        if let Ok(port) = p.parse::<u16>() {
            return (h.to_string(), port);
        }
    }
    (input.to_string(), default_port)
}

fn parse_http_request_message(raw: &[u8], default_host: &str) -> HttpMessage {
    let mut headers = [httparse::EMPTY_HEADER; 64];
    let mut req = httparse::Request::new(&mut headers);
    if let Ok(httparse::Status::Complete(offset)) = req.parse(raw) {
        let hdrs: Vec<(String, String)> = req
            .headers
            .iter()
            .map(|h| {
                (
                    h.name.to_string(),
                    String::from_utf8_lossy(h.value).to_string(),
                )
            })
            .collect();
        let host = hdrs
            .iter()
            .find(|(k, _)| k.eq_ignore_ascii_case("host"))
            .map(|(_, v)| v.clone())
            .unwrap_or_else(|| default_host.to_string());
        return HttpMessage {
            method: req.method.unwrap_or("GET").to_string(),
            path: req.path.unwrap_or("/").to_string(),
            host,
            headers: hdrs,
            body: raw[offset..].to_vec(),
        };
    }
    HttpMessage {
        method: "TCP".to_string(),
        path: "/".to_string(),
        host: default_host.to_string(),
        headers: Vec::new(),
        body: raw.to_vec(),
    }
}

fn parse_http_response_message(raw: &[u8]) -> HttpResponseMessage {
    let mut headers = [httparse::EMPTY_HEADER; 64];
    let mut res = httparse::Response::new(&mut headers);
    if let Ok(httparse::Status::Complete(offset)) = res.parse(raw) {
        let hdrs: Vec<(String, String)> = res
            .headers
            .iter()
            .map(|h| {
                (
                    h.name.to_string(),
                    String::from_utf8_lossy(h.value).to_string(),
                )
            })
            .collect();
        let is_chunked = hdrs.iter().any(|(k, v)| {
            k.eq_ignore_ascii_case("transfer-encoding")
                && v.to_ascii_lowercase().contains("chunked")
        });
        let raw_body = &raw[offset..];
        let body = if is_chunked {
            decode_chunked_body(raw_body)
        } else {
            raw_body.to_vec()
        };
        return HttpResponseMessage {
            status: res.code.unwrap_or(0),
            headers: hdrs,
            body,
        };
    }
    HttpResponseMessage {
        status: 0,
        headers: Vec::new(),
        body: raw.to_vec(),
    }
}

fn decode_chunked_body(input: &[u8]) -> Vec<u8> {
    let mut out = Vec::with_capacity(input.len());
    let mut pos = 0;
    while pos < input.len() {
        let rest = &input[pos..];
        let Some(rel_crlf) = rest.windows(2).position(|w| w == b"\r\n") else {
            break;
        };
        let size_line = std::str::from_utf8(&rest[..rel_crlf]).unwrap_or("");
        let size_hex = size_line.split(';').next().unwrap_or("").trim();
        let Ok(chunk_len) = usize::from_str_radix(size_hex, 16) else {
            // Not valid chunked framing; return original bytes as fallback
            return input.to_vec();
        };
        pos += rel_crlf + 2;
        if chunk_len == 0 {
            break;
        }
        let available = input.len().saturating_sub(pos);
        let to_copy = chunk_len.min(available);
        out.extend_from_slice(&input[pos..pos + to_copy]);
        pos += to_copy;
        if pos + 2 <= input.len() && &input[pos..pos + 2] == b"\r\n" {
            pos += 2;
        } else {
            break;
        }
    }
    out
}

fn has_connection_close(headers: &[(String, String)]) -> bool {
    headers.iter().any(|(k, v)| {
        k.eq_ignore_ascii_case("connection") && v.to_ascii_lowercase().contains("close")
    })
}

fn complete_http_request_len(raw: &[u8]) -> Option<usize> {
    let mut headers = [httparse::EMPTY_HEADER; 64];
    let mut req = httparse::Request::new(&mut headers);
    if let Ok(httparse::Status::Complete(offset)) = req.parse(raw) {
        for h in req.headers.iter() {
            if h.name.eq_ignore_ascii_case("content-length") {
                if let Ok(len_str) = std::str::from_utf8(h.value) {
                    if let Ok(cl) = len_str.trim().parse::<usize>() {
                        return if raw.len() >= offset + cl {
                            Some(offset + cl)
                        } else {
                            None
                        };
                    }
                }
            }
            if h.name.eq_ignore_ascii_case("transfer-encoding") {
                if raw[offset..].ends_with(b"0\r\n\r\n") {
                    return Some(raw.len());
                }
                return None;
            }
        }
        return Some(offset);
    }
    None
}

fn is_http_response_complete(raw: &[u8], is_head_req: bool) -> bool {
    let mut headers = [httparse::EMPTY_HEADER; 64];
    let mut res = httparse::Response::new(&mut headers);
    if let Ok(httparse::Status::Complete(offset)) = res.parse(raw) {
        let code = res.code.unwrap_or(0);
        if is_head_req || code == 204 || code == 304 || (100..200).contains(&code) {
            return true;
        }
        for h in res.headers.iter() {
            if h.name.eq_ignore_ascii_case("content-length") {
                if let Ok(len_str) = std::str::from_utf8(h.value) {
                    if let Ok(cl) = len_str.trim().parse::<usize>() {
                        return raw.len() >= offset + cl;
                    }
                }
            }
            if h.name.eq_ignore_ascii_case("transfer-encoding") {
                if raw[offset..].ends_with(b"0\r\n\r\n") {
                    return true;
                }
            }
        }
    }
    false
}
