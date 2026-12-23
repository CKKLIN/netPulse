use parking_lot::RwLock;
use std::sync::Arc;

/// Action decided by the routing/interceptor pipeline before forwarding traffic.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RouteAction {
    /// Intercept and parse/decrypt (MITM) the connection.
    Inspect,
    /// Zero-copy passthrough without TLS decryption or payload buffering.
    Bypass,
    /// Drop/block the connection (e.g. ad/telemetry blocking rule).
    Block,
}

#[derive(Debug, Clone)]
pub struct HttpMessage {
    pub method: String,
    pub path: String,
    pub host: String,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

#[derive(Debug, Clone)]
pub struct HttpResponseMessage {
    pub status: u16,
    pub headers: Vec<(String, String)>,
    pub body: Vec<u8>,
}

/// Extensible interceptor hook: implement this trait to add custom rewrite/mock/logging plugins.
pub trait TrafficInterceptor: Send + Sync {
    fn name(&self) -> &str;
    fn on_connect(&self, _host: &str, _port: u16) -> RouteAction {
        RouteAction::Inspect
    }
    fn on_request(&self, _req: &mut HttpMessage) {}
    fn on_response(&self, _req: &HttpMessage, _res: &mut HttpResponseMessage) {}
}

/// Default domain bypass interceptor (e.g., for pinned banking apps or streaming CDN).
pub struct DomainRuleInterceptor {
    bypass_domains: RwLock<Vec<String>>,
    block_domains: RwLock<Vec<String>>,
}

impl DomainRuleInterceptor {
    pub fn new() -> Self {
        Self {
            bypass_domains: RwLock::new(Vec::new()),
            block_domains: RwLock::new(Vec::new()),
        }
    }

    pub fn set_bypass_domains(&self, domains: Vec<String>) {
        *self.bypass_domains.write() = domains
            .into_iter()
            .map(|d| d.trim().to_ascii_lowercase())
            .filter(|d| !d.is_empty())
            .collect();
    }

    pub fn set_block_domains(&self, domains: Vec<String>) {
        *self.block_domains.write() = domains
            .into_iter()
            .map(|d| d.trim().to_ascii_lowercase())
            .filter(|d| !d.is_empty())
            .collect();
    }
}

impl TrafficInterceptor for DomainRuleInterceptor {
    fn name(&self) -> &str {
        "domain-rules"
    }

    fn on_connect(&self, host: &str, _port: u16) -> RouteAction {
        let lower = host.to_ascii_lowercase();
        if self.block_domains.read().iter().any(|d| lower == *d || lower.ends_with(&format!(".{d}"))) {
            return RouteAction::Block;
        }
        if self.bypass_domains.read().iter().any(|d| lower == *d || lower.ends_with(&format!(".{d}"))) {
            return RouteAction::Bypass;
        }
        RouteAction::Inspect
    }
}

/// Ordered pipeline of interceptors.
pub struct Pipeline {
    interceptors: RwLock<Vec<Arc<dyn TrafficInterceptor>>>,
}

impl Pipeline {
    pub fn new() -> Self {
        Self {
            interceptors: RwLock::new(Vec::new()),
        }
    }

    pub fn register(&self, interceptor: Arc<dyn TrafficInterceptor>) {
        self.interceptors.write().push(interceptor);
    }

    pub fn decide_connect(&self, host: &str, port: u16) -> RouteAction {
        for item in self.interceptors.read().iter() {
            match item.on_connect(host, port) {
                RouteAction::Inspect => continue,
                other => return other,
            }
        }
        RouteAction::Inspect
    }

    pub fn process_request(&self, req: &mut HttpMessage) {
        for item in self.interceptors.read().iter() {
            item.on_request(req);
        }
    }

    pub fn process_response(&self, req: &HttpMessage, res: &mut HttpResponseMessage) {
        for item in self.interceptors.read().iter() {
            item.on_response(req, res);
        }
    }
}
