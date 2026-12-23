use lru::LruCache;
use parking_lot::Mutex;
use rcgen::{
    BasicConstraints, Certificate, CertificateParams, DistinguishedName, DnType,
    ExtendedKeyUsagePurpose, IsCa, KeyPair, KeyUsagePurpose, SanType,
};
use rustls::pki_types::{CertificateDer, PrivateKeyDer, PrivatePkcs8KeyDer};
use rustls::ServerConfig;
use std::num::NonZeroUsize;
use std::path::Path;
use std::sync::Arc;
use thiserror::Error;

#[derive(Error, Debug)]
pub enum CertError {
    #[error("Certificate generation failed: {0}")]
    Rcgen(#[from] rcgen::Error),
    #[error("TLS config failed: {0}")]
    Rustls(#[from] rustls::Error),
    #[error("Invalid DNS name: {0}")]
    InvalidName(String),
}

/// Manages the local Root CA and LRU-cached dynamic leaf certificates for MITM.
pub struct CertManager {
    ca_cert: Certificate,
    ca_key: KeyPair,
    ca_der: Vec<u8>,
    ca_pem: String,
    /// Shared leaf keypair avoids expensive ECDSA keygen on every new domain.
    leaf_key: KeyPair,
    leaf_key_der: Vec<u8>,
    cache: Mutex<LruCache<String, Arc<ServerConfig>>>,
}

impl CertManager {
    /// Loads a persisted Root CA key + cert from `data_dir`, or generates and saves a new one.
    pub fn load_or_generate(data_dir: &Path, common_name: &str) -> Result<Self, CertError> {
        let key_path = data_dir.join("ca_key.pem");
        let pem_path = data_dir.join("ca_cert.pem");
        let der_path = data_dir.join("ca_cert.der");

        if let (Ok(key_pem), Ok(saved_pem), Ok(saved_der)) = (
            std::fs::read_to_string(&key_path),
            std::fs::read_to_string(&pem_path),
            std::fs::read(&der_path),
        ) {
            if let Ok(ca_key) = KeyPair::from_pem(&key_pem) {
                let mut mgr = Self::from_ca_key(ca_key, common_name)?;
                mgr.ca_pem = saved_pem;
                mgr.ca_der = saved_der;
                return Ok(mgr);
            }
        }

        let created = Self::generate_new(common_name)?;
        let _ = std::fs::create_dir_all(data_dir);
        let _ = std::fs::write(&key_path, created.ca_key.serialize_pem());
        let _ = std::fs::write(&pem_path, &created.ca_pem);
        let _ = std::fs::write(&der_path, &created.ca_der);
        Ok(created)
    }

    /// Generates a fresh ECDSA P-256 Root CA for local interception.
    pub fn generate_new(common_name: &str) -> Result<Self, CertError> {
        let ca_key = KeyPair::generate()?;
        Self::from_ca_key(ca_key, common_name)
    }

    fn from_ca_key(ca_key: KeyPair, common_name: &str) -> Result<Self, CertError> {
        let mut params = CertificateParams::default();
        params.is_ca = IsCa::Ca(BasicConstraints::Unconstrained);
        params.serial_number = Some(1u64.into());
        params.not_before = rcgen::date_time_ymd(2025, 1, 1);
        params.not_after = rcgen::date_time_ymd(2035, 1, 1);
        params.key_usages = vec![
            KeyUsagePurpose::KeyCertSign,
            KeyUsagePurpose::CrlSign,
            KeyUsagePurpose::DigitalSignature,
        ];
        let mut dn = DistinguishedName::new();
        dn.push(DnType::CommonName, common_name);
        dn.push(DnType::OrganizationName, "NetPulse Local Capture");
        params.distinguished_name = dn;

        let ca_cert = params.self_signed(&ca_key)?;
        let ca_der = ca_cert.der().to_vec();
        let ca_pem = ca_cert.pem();

        let leaf_key = KeyPair::generate()?;
        let leaf_key_der = leaf_key.serialize_der();

        Ok(Self {
            ca_cert,
            ca_key,
            ca_der,
            ca_pem,
            leaf_key,
            leaf_key_der,
            cache: Mutex::new(LruCache::new(NonZeroUsize::new(512).unwrap())),
        })
    }

    pub fn ca_pem(&self) -> &str {
        &self.ca_pem
    }

    pub fn ca_der(&self) -> &[u8] {
        &self.ca_der
    }

    /// Returns a cached `rustls::ServerConfig` for `host`, signing a leaf cert on cache miss.
    pub fn server_config_for(&self, host: &str) -> Result<Arc<ServerConfig>, CertError> {
        let clean_host = host.split(':').next().unwrap_or(host).to_ascii_lowercase();
        if let Some(cfg) = self.cache.lock().get(&clean_host) {
            return Ok(Arc::clone(cfg));
        }

        let mut params = CertificateParams::new(vec![clean_host.clone()])?;
        params.is_ca = IsCa::NoCa;
        params.key_usages = vec![
            KeyUsagePurpose::DigitalSignature,
            KeyUsagePurpose::KeyEncipherment,
        ];
        params.extended_key_usages = vec![ExtendedKeyUsagePurpose::ServerAuth];
        if let Ok(ip) = clean_host.parse() {
            params.subject_alt_names = vec![SanType::IpAddress(ip)];
        }

        let leaf_cert = params.signed_by(&self.leaf_key, &self.ca_cert, &self.ca_key)?;
        let cert_chain = vec![
            CertificateDer::from(leaf_cert.der().to_vec()),
            CertificateDer::from(self.ca_der.clone()),
        ];
        let key_der = PrivateKeyDer::Pkcs8(PrivatePkcs8KeyDer::from(self.leaf_key_der.clone()));

        let mut server_cfg = ServerConfig::builder_with_provider(Arc::new(
            rustls::crypto::ring::default_provider(),
        ))
        .with_safe_default_protocol_versions()?
        .with_no_client_auth()
        .with_single_cert(cert_chain, key_der)?;
        server_cfg.alpn_protocols = vec![b"http/1.1".to_vec()];

        let arc_cfg = Arc::new(server_cfg);
        self.cache.lock().put(clean_host, Arc::clone(&arc_cfg));
        Ok(arc_cfg)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn generates_ca_and_leaf_configs() {
        let mgr = CertManager::generate_new("NetPulse Test CA").unwrap();
        assert!(mgr.ca_pem().contains("BEGIN CERTIFICATE"));
        let cfg1 = mgr.server_config_for("api.example.com").unwrap();
        let cfg2 = mgr.server_config_for("api.example.com:443").unwrap();
        assert!(Arc::ptr_eq(&cfg1, &cfg2));
    }

    #[test]
    fn persists_ca_across_reloads() {
        let dir = std::env::temp_dir().join("netpulse_ca_persist_test");
        let _ = std::fs::remove_dir_all(&dir);
        let mgr1 = CertManager::load_or_generate(&dir, "NetPulse Test CA").unwrap();
        let mgr2 = CertManager::load_or_generate(&dir, "NetPulse Test CA").unwrap();
        assert_eq!(mgr1.ca_pem(), mgr2.ca_pem());
        let _ = std::fs::remove_dir_all(&dir);
    }
}
