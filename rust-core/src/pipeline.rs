use parking_lot::RwLock;
use std::collections::HashSet;
use std::sync::atomic::{AtomicBool, Ordering};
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
    fn on_tls_client_failure(&self, _host: &str) {}
    fn on_request(&self, _req: &mut HttpMessage) {}
    fn on_response(&self, _req: &HttpMessage, _res: &mut HttpResponseMessage) {}
}

pub fn normalize_domain_pattern(raw: &str) -> String {
    let mut s = raw.trim().to_ascii_lowercase();
    if let Some(stripped) = s.strip_prefix("*.") {
        s = stripped.to_string();
    } else if let Some(stripped) = s.strip_prefix('.') {
        s = stripped.to_string();
    }
    if let Some((host, _port)) = s.rsplit_once(':') {
        // Only strip trailing port if it looks like numeric port and not IPv6 literal.
        if !host.contains(':') && _port.chars().all(|c| c.is_ascii_digit()) {
            s = host.to_string();
        }
    }
    s
}

/// Default domain bypass interceptor (manual rules + auto-learned TLS pinning bypass).
pub struct DomainRuleInterceptor {
    bypass_domains: RwLock<Vec<String>>,
    auto_bypass_domains: RwLock<HashSet<String>>,
    auto_bypass_enabled: AtomicBool,
    block_domains: RwLock<Vec<String>>,
}

impl DomainRuleInterceptor {
    pub fn new() -> Self {
        Self {
            bypass_domains: RwLock::new(Vec::new()),
            auto_bypass_domains: RwLock::new(HashSet::new()),
            auto_bypass_enabled: AtomicBool::new(true),
            block_domains: RwLock::new(Vec::new()),
        }
    }

    pub fn set_bypass_domains(&self, domains: Vec<String>) {
        *self.bypass_domains.write() = domains
            .into_iter()
            .map(|d| normalize_domain_pattern(&d))
            .filter(|d| !d.is_empty())
            .collect();
    }

    pub fn bypass_domains(&self) -> Vec<String> {
        self.bypass_domains.read().clone()
    }

    pub fn set_block_domains(&self, domains: Vec<String>) {
        *self.block_domains.write() = domains
            .into_iter()
            .map(|d| normalize_domain_pattern(&d))
            .filter(|d| !d.is_empty())
            .collect();
    }

    pub fn set_auto_bypass_enabled(&self, enabled: bool) {
        self.auto_bypass_enabled.store(enabled, Ordering::Relaxed);
    }

    pub fn is_auto_bypass_enabled(&self) -> bool {
        self.auto_bypass_enabled.load(Ordering::Relaxed)
    }

    pub fn record_auto_bypass(&self, host: &str) -> bool {
        if !self.is_auto_bypass_enabled() {
            return false;
        }
        let normalized = normalize_domain_pattern(host);
        if normalized.is_empty() {
            return false;
        }
        self.auto_bypass_domains.write().insert(normalized)
    }

    pub fn remove_auto_bypass(&self, host: &str) -> bool {
        let normalized = normalize_domain_pattern(host);
        self.auto_bypass_domains.write().remove(&normalized)
    }

    pub fn clear_auto_bypass(&self) {
        self.auto_bypass_domains.write().clear();
    }

    pub fn auto_bypass_domains(&self) -> Vec<String> {
        let mut list: Vec<String> = self.auto_bypass_domains.read().iter().cloned().collect();
        list.sort();
        list
    }

    pub fn is_auto_bypassed(&self, host: &str) -> bool {
        if !self.is_auto_bypass_enabled() {
            return false;
        }
        let normalized = normalize_domain_pattern(host);
        self.auto_bypass_domains.read().contains(&normalized)
    }
}

impl TrafficInterceptor for DomainRuleInterceptor {
    fn name(&self) -> &str {
        "domain-rules"
    }

    fn on_connect(&self, host: &str, _port: u16) -> RouteAction {
        let lower = normalize_domain_pattern(host);
        if lower.is_empty() {
            return RouteAction::Inspect;
        }
        if self
            .block_domains
            .read()
            .iter()
            .any(|d| lower == *d || lower.ends_with(&format!(".{d}")))
        {
            return RouteAction::Block;
        }
        if self
            .bypass_domains
            .read()
            .iter()
            .any(|d| lower == *d || lower.ends_with(&format!(".{d}")))
        {
            return RouteAction::Bypass;
        }
        if self.is_auto_bypassed(&lower) {
            return RouteAction::Bypass;
        }
        RouteAction::Inspect
    }

    fn on_tls_client_failure(&self, host: &str) {
        self.record_auto_bypass(host);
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

    pub fn notify_tls_client_failure(&self, host: &str) {
        for item in self.interceptors.read().iter() {
            item.on_tls_client_failure(host);
        }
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

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn manual_bypass_matches_exact_and_subdomains() {
        let rules = DomainRuleInterceptor::new();
        rules.set_bypass_domains(vec!["*.douyin.com".into(), "  Api.Example.Org:443 ".into()]);

        assert_eq!(rules.on_connect("douyin.com", 443), RouteAction::Bypass);
        assert_eq!(rules.on_connect("aweme.snssdk.douyin.com", 443), RouteAction::Bypass);
        assert_eq!(rules.on_connect("api.example.org", 443), RouteAction::Bypass);
        assert_eq!(rules.on_connect("other.com", 443), RouteAction::Inspect);
    }

    #[test]
    fn auto_bypass_learns_and_respects_toggle_and_clear() {
        let rules = DomainRuleInterceptor::new();
        assert_eq!(rules.on_connect("pinned.app.com", 443), RouteAction::Inspect);

        assert!(rules.record_auto_bypass("Pinned.App.Com"));
        assert_eq!(rules.on_connect("pinned.app.com", 443), RouteAction::Bypass);
        assert_eq!(rules.auto_bypass_domains(), vec!["pinned.app.com".to_string()]);

        rules.set_auto_bypass_enabled(false);
        assert_eq!(rules.on_connect("pinned.app.com", 443), RouteAction::Inspect);

        rules.set_auto_bypass_enabled(true);
        assert_eq!(rules.on_connect("pinned.app.com", 443), RouteAction::Bypass);

        assert!(rules.remove_auto_bypass("pinned.app.com"));
        assert_eq!(rules.on_connect("pinned.app.com", 443), RouteAction::Inspect);

        rules.record_auto_bypass("a.com");
        rules.clear_auto_bypass();
        assert!(rules.auto_bypass_domains().is_empty());
    }
}
