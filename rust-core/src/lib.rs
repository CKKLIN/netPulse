pub mod cert;
pub mod decrypt;
pub mod pipeline;
pub mod proxy;
pub mod storage;

use crate::cert::CertManager;
use crate::pipeline::{DomainRuleInterceptor, Pipeline};
use crate::proxy::ProxyServer;
use crate::storage::{CaptureStore, CaptureSummary, SlabRef};
use parking_lot::Mutex;
use std::path::PathBuf;
use std::sync::Arc;
use tokio::runtime::Runtime;
use tokio::sync::watch;

/// Top-level engine facade shared between native tests and Android JNI.
pub struct NetPulseEngine {
    runtime: Runtime,
    cert_mgr: Arc<CertManager>,
    store: Arc<CaptureStore>,
    pipeline: Arc<Pipeline>,
    domain_rules: Arc<DomainRuleInterceptor>,
    shutdown_tx: Mutex<Option<watch::Sender<bool>>>,
    proxy_port: Mutex<Option<u16>>,
}

impl NetPulseEngine {
    pub fn init(data_dir: impl Into<PathBuf>) -> Result<Self, Box<dyn std::error::Error + Send + Sync>> {
        let dir = data_dir.into();
        std::fs::create_dir_all(&dir)?;
        let runtime = tokio::runtime::Builder::new_multi_thread()
            .worker_threads(2)
            .enable_all()
            .build()?;

        let cert_mgr = Arc::new(CertManager::load_or_generate(&dir, "NetPulse Root CA")?);
        let store = Arc::new(CaptureStore::open(&dir, 5000)?);
        let pipeline = Arc::new(Pipeline::new());
        let domain_rules = Arc::new(DomainRuleInterceptor::new());
        pipeline.register(domain_rules.clone());

        Ok(Self {
            runtime,
            cert_mgr,
            store,
            pipeline,
            domain_rules,
            shutdown_tx: Mutex::new(None),
            proxy_port: Mutex::new(None),
        })
    }

    pub fn start_proxy(&self, bind_addr: &str) -> std::io::Result<u16> {
        let (tx, rx) = watch::channel(false);
        let srv = Arc::new(ProxyServer::new(
            Arc::clone(&self.cert_mgr),
            Arc::clone(&self.store),
            Arc::clone(&self.pipeline),
        ));
        let port = self.runtime.block_on(srv.run(bind_addr, rx))?;
        *self.shutdown_tx.lock() = Some(tx);
        *self.proxy_port.lock() = Some(port);
        Ok(port)
    }

    pub fn stop(&self) {
        if let Some(tx) = self.shutdown_tx.lock().take() {
            let _ = tx.send(true);
        }
        *self.proxy_port.lock() = None;
    }

    pub fn ca_pem(&self) -> &str {
        self.cert_mgr.ca_pem()
    }

    pub fn set_bypass_domains(&self, domains: Vec<String>) {
        self.domain_rules.set_bypass_domains(domains);
    }

    pub fn list_recent(&self, limit: usize, filter: Option<&str>) -> Vec<CaptureSummary> {
        self.store.list_recent(limit, filter)
    }

    pub fn read_payload(&self, offset: u64, len: u32, max_bytes: usize) -> std::io::Result<Vec<u8>> {
        self.store.read_payload(SlabRef { offset, len }, max_bytes)
    }

    pub fn clear_captures(&self) -> std::io::Result<()> {
        self.store.clear()
    }

    pub fn tls_failed_uids(&self) -> Vec<i32> {
        self.store.tls_failed_uids()
    }
}

// --- Android JNI Bindings ---
use jni::objects::{JClass, JString};
use jni::sys::{jboolean, jbyteArray, jint, jlong, jstring, JNI_FALSE, JNI_TRUE};
use jni::JNIEnv;
use std::sync::OnceLock;

static ENGINE: OnceLock<Mutex<Option<NetPulseEngine>>> = OnceLock::new();

fn engine_slot() -> &'static Mutex<Option<NetPulseEngine>> {
    ENGINE.get_or_init(|| Mutex::new(None))
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeInit(
    mut env: JNIEnv,
    _class: JClass,
    data_dir: JString,
) -> jint {
    let path: String = match env.get_string(&data_dir) {
        Ok(s) => s.into(),
        Err(_) => return -1,
    };
    match NetPulseEngine::init(path) {
        Ok(eng) => {
            *engine_slot().lock() = Some(eng);
            0
        }
        Err(_) => -2,
    }
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeStartProxy(
    mut env: JNIEnv,
    _class: JClass,
    bind_addr: JString,
) -> jint {
    let addr: String = match env.get_string(&bind_addr) {
        Ok(s) => s.into(),
        Err(_) => return -1,
    };
    let guard = engine_slot().lock();
    if let Some(eng) = guard.as_ref() {
        match eng.start_proxy(&addr) {
            Ok(port) => port as jint,
            Err(_) => -2,
        }
    } else {
        -3
    }
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeStop(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(eng) = engine_slot().lock().as_ref() {
        eng.stop();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeGetCaPem(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let guard = engine_slot().lock();
    let pem = guard.as_ref().map(|e| e.ca_pem().to_string()).unwrap_or_default();
    env.new_string(pem).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeListCapturesJson(
    mut env: JNIEnv,
    _class: JClass,
    limit: jint,
    filter: JString,
) -> jstring {
    let filter_str: Option<String> = env.get_string(&filter).ok().map(|s| s.into());
    let guard = engine_slot().lock();
    let json = if let Some(eng) = guard.as_ref() {
        let items = eng.list_recent(limit.max(1) as usize, filter_str.as_deref());
        serde_json::to_string(&items).unwrap_or_else(|_| "[]".to_string())
    } else {
        "[]".to_string()
    };
    env.new_string(json).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeReadPayloadText(
    env: JNIEnv,
    _class: JClass,
    offset: jlong,
    len: jint,
) -> jstring {
    let guard = engine_slot().lock();
    let text = if let Some(eng) = guard.as_ref() {
        match eng.read_payload(offset as u64, len.max(0) as u32, 256 * 1024) {
            Ok(bytes) => String::from_utf8_lossy(&bytes).to_string(),
            Err(_) => String::new(),
        }
    } else {
        String::new()
    };
    env.new_string(text).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeReadPayloadBytes(
    env: JNIEnv,
    _class: JClass,
    offset: jlong,
    len: jint,
) -> jbyteArray {
    let guard = engine_slot().lock();
    let bytes = if let Some(eng) = guard.as_ref() {
        eng.read_payload(offset as u64, len.max(0) as u32, 32 * 1024 * 1024)
            .unwrap_or_default()
    } else {
        Vec::new()
    };
    env.byte_array_from_slice(&bytes)
        .map(|arr| arr.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeIsProxyActive(
    _env: JNIEnv,
    _class: JClass,
) -> jboolean {
    let guard = engine_slot().lock();
    let active = guard
        .as_ref()
        .and_then(|e| *e.proxy_port.lock())
        .is_some();
    if active {
        JNI_TRUE
    } else {
        JNI_FALSE
    }
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeClearCaptures(
    _env: JNIEnv,
    _class: JClass,
) {
    if let Some(eng) = engine_slot().lock().as_ref() {
        let _ = eng.clear_captures();
    }
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeDecryptWeChatVideo(
    mut env: JNIEnv,
    _class: JClass,
    data: jbyteArray,
    decode_key_str: JString,
) -> jbyteArray {
    let key_str: String = match env.get_string(&decode_key_str) {
        Ok(s) => s.into(),
        Err(_) => return std::ptr::null_mut(),
    };
    let Ok(decode_key) = key_str.trim().parse::<u64>() else {
        return std::ptr::null_mut();
    };
    let jarr = unsafe { jni::objects::JByteArray::from_raw(data) };
    let mut bytes = match env.convert_byte_array(&jarr) {
        Ok(b) => b,
        Err(_) => return std::ptr::null_mut(),
    };
    crate::decrypt::decrypt_wechat_video_in_place(&mut bytes, decode_key);
    env.byte_array_from_slice(&bytes)
        .map(|arr| arr.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_com_netpulse_app_NativeBridge_nativeGetTlsFailedUidsJson(
    env: JNIEnv,
    _class: JClass,
) -> jstring {
    let guard = engine_slot().lock();
    let uids = guard
        .as_ref()
        .map(|eng| eng.tls_failed_uids())
        .unwrap_or_default();
    let json = serde_json::to_string(&uids).unwrap_or_else(|_| "[]".to_string());
    env.new_string(json)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[cfg(test)]
mod tests {
    use super::*;
    use tokio::io::{AsyncReadExt, AsyncWriteExt};
    use tokio::net::{TcpListener, TcpStream};

    #[test]
    fn end_to_end_http_capture_through_proxy() {
        let temp_dir = std::env::temp_dir().join("netpulse_e2e_test");
        let engine = NetPulseEngine::init(&temp_dir).unwrap();
        let proxy_port = engine.start_proxy("127.0.0.1:0").unwrap();

        engine.runtime.block_on(async move {
            // Spin up a local mock HTTP origin server
            let origin = TcpListener::bind("127.0.0.1:0").await.unwrap();
            let origin_port = origin.local_addr().unwrap().port();
            tokio::spawn(async move {
                if let Ok((mut sock, _)) = origin.accept().await {
                    let mut buf = [0u8; 1024];
                    let _ = sock.read(&mut buf).await;
                    let body = r#"{"ok":true}"#;
                    let resp = format!(
                        "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Length: {}\r\n\r\n{}",
                        body.len(),
                        body
                    );
                    let _ = sock.write_all(resp.as_bytes()).await;
                }
            });

            let mut client = TcpStream::connect(("127.0.0.1", proxy_port)).await.unwrap();
            let req = format!(
                "GET /api/ping HTTP/1.1\r\nHost: 127.0.0.1:{origin_port}\r\nConnection: close\r\n\r\n"
            );
            client.write_all(req.as_bytes()).await.unwrap();
            let mut resp_buf = Vec::new();
            let _ = client.read_to_end(&mut resp_buf).await;
            let resp_str = String::from_utf8_lossy(&resp_buf);
            assert!(resp_str.contains("200 OK"));
            assert!(resp_str.contains(r#"{"ok":true}"#));
        });

        // Give the background relay task a brief moment to commit summary
        std::thread::sleep(std::time::Duration::from_millis(50));
        let captures = engine.list_recent(10, None);
        assert_eq!(captures.len(), 1);
        assert_eq!(captures[0].method, "GET");
        assert_eq!(captures[0].path, "/api/ping");
        assert_eq!(captures[0].status, 200);
        let body_ref = captures[0].res_body_ref.unwrap();
        let body = engine.read_payload(body_ref.offset, body_ref.len, 1024).unwrap();
        assert_eq!(body, br#"{"ok":true}"#);

        engine.stop();
        let _ = std::fs::remove_dir_all(&temp_dir);
    }
}
