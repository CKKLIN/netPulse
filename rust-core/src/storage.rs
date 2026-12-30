use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use std::collections::{HashSet, VecDeque};
use std::fs::{File, OpenOptions};
use std::io::{Read, Seek, SeekFrom, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};

/// Lightweight metadata kept in memory for fast scrolling and filtering.
#[derive(Debug, Clone, Serialize, Deserialize)]
pub struct CaptureSummary {
    pub id: u64,
    pub timestamp_ms: u64,
    pub uid: i32,
    pub protocol: String,
    pub method: String,
    pub host: String,
    pub path: String,
    pub status: u16,
    pub latency_ms: u64,
    pub req_size: u64,
    pub res_size: u64,
    pub req_headers: Vec<(String, String)>,
    pub res_headers: Vec<(String, String)>,
    pub req_body_ref: Option<SlabRef>,
    pub res_body_ref: Option<SlabRef>,
}

/// Disk offset reference into the append-only slab file.
#[derive(Debug, Clone, Copy, Serialize, Deserialize)]
pub struct SlabRef {
    pub offset: u64,
    pub len: u32,
}

/// Bounded in-memory index + streaming disk slab for request/response payloads.
pub struct CaptureStore {
    next_id: AtomicU64,
    max_entries: usize,
    summaries: Mutex<VecDeque<CaptureSummary>>,
    tls_failed_uids: Mutex<HashSet<i32>>,
    slab_path: PathBuf,
    slab_writer: Mutex<File>,
    slab_cursor: AtomicU64,
}

impl CaptureStore {
    pub fn open(data_dir: impl AsRef<Path>, max_entries: usize) -> std::io::Result<Self> {
        let dir = data_dir.as_ref();
        std::fs::create_dir_all(dir)?;
        let slab_path = dir.join("payloads.slab");
        let file = OpenOptions::new()
            .create(true)
            .write(true)
            .truncate(true)
            .open(&slab_path)?;

        Ok(Self {
            next_id: AtomicU64::new(1),
            max_entries: max_entries.max(100),
            summaries: Mutex::new(VecDeque::with_capacity(max_entries.min(4096))),
            tls_failed_uids: Mutex::new(HashSet::new()),
            slab_path,
            slab_writer: Mutex::new(file),
            slab_cursor: AtomicU64::new(0),
        })
    }

    pub fn alloc_id(&self) -> u64 {
        self.next_id.fetch_add(1, Ordering::Relaxed)
    }

    /// Streams payload bytes directly to the disk slab without retaining them in RAM.
    pub fn write_payload(&self, bytes: &[u8]) -> std::io::Result<Option<SlabRef>> {
        if bytes.is_empty() {
            return Ok(None);
        }
        let mut writer = self.slab_writer.lock();
        let offset = self.slab_cursor.load(Ordering::Relaxed);
        writer.write_all(bytes)?;
        let len = bytes.len().min(u32::MAX as usize) as u32;
        self.slab_cursor.store(offset + len as u64, Ordering::Relaxed);
        Ok(Some(SlabRef { offset, len }))
    }

    /// Reads payload on-demand when the user inspects a capture entry in the UI.
    pub fn read_payload(&self, slab_ref: SlabRef, max_preview_bytes: usize) -> std::io::Result<Vec<u8>> {
        let mut file = File::open(&self.slab_path)?;
        file.seek(SeekFrom::Start(slab_ref.offset))?;
        let to_read = (slab_ref.len as usize).min(max_preview_bytes);
        let mut buf = vec![0u8; to_read];
        file.read_exact(&mut buf)?;
        Ok(buf)
    }

    pub fn push_summary(&self, summary: CaptureSummary) {
        let mut guard = self.summaries.lock();
        if guard.len() >= self.max_entries {
            guard.pop_front();
        }
        guard.push_back(summary);
    }

    pub fn update_tunnel_stats(&self, id: u64, latency_ms: u64, req_size: u64, res_size: u64) {
        let mut guard = self.summaries.lock();
        if let Some(entry) = guard.iter_mut().rev().find(|item| item.id == id) {
            entry.latency_ms = latency_ms;
            entry.req_size = req_size;
            entry.res_size = res_size;
        }
    }

    pub fn list_recent(&self, limit: usize, filter: Option<&str>) -> Vec<CaptureSummary> {
        let guard = self.summaries.lock();
        let needle = filter.map(|s| s.trim().to_ascii_lowercase());
        guard
            .iter()
            .rev()
            .filter(|item| match &needle {
                None => true,
                Some(q) if q.is_empty() => true,
                Some(q) => {
                    let full_url = format!("{}{}", item.host, item.path).to_ascii_lowercase();
                    full_url.contains(q)
                        || item.method.to_ascii_lowercase().contains(q)
                        || item.protocol.to_ascii_lowercase().contains(q)
                        || item.status.to_string().contains(q)
                        || item
                            .req_headers
                            .iter()
                            .any(|(k, v)| k.to_ascii_lowercase().contains(q) || v.to_ascii_lowercase().contains(q))
                }
            })
            .take(limit)
            .cloned()
            .collect()
    }

    pub fn record_tls_failure(&self, uid: i32) {
        if uid > 0 {
            self.tls_failed_uids.lock().insert(uid);
        }
    }

    pub fn tls_failed_uids(&self) -> Vec<i32> {
        self.tls_failed_uids.lock().iter().copied().collect()
    }

    pub fn clear(&self) -> std::io::Result<()> {
        self.summaries.lock().clear();
        self.tls_failed_uids.lock().clear();
        let mut writer = self.slab_writer.lock();
        writer.set_len(0)?;
        writer.seek(SeekFrom::Start(0))?;
        self.slab_cursor.store(0, Ordering::Relaxed);
        Ok(())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn slab_writes_and_reads_on_demand() {
        let temp_dir = std::env::temp_dir().join("muerzhi_storage_test");
        let store = CaptureStore::open(&temp_dir, 100).unwrap();
        let r = store.write_payload(b"hello muerzhi payload").unwrap().unwrap();
        let read_back = store.read_payload(r, 1024).unwrap();
        assert_eq!(read_back, b"hello muerzhi payload");
        let _ = std::fs::remove_dir_all(&temp_dir);
    }

    #[test]
    fn search_matches_full_url_and_query_params() {
        let temp_dir = std::env::temp_dir().join("muerzhi_search_test");
        let store = CaptureStore::open(&temp_dir, 100).unwrap();
        store.push_summary(CaptureSummary {
            id: 1,
            timestamp_ms: 1000,
            uid: 10123,
            protocol: "HTTPS".into(),
            method: "GET".into(),
            host: "api.example.com".into(),
            path: "/v2/profile?user_id=42&tab=posts".into(),
            status: 200,
            latency_ms: 12,
            req_size: 100,
            res_size: 200,
            req_headers: vec![("User-Agent".into(), "MUERZHI/1.0".into())],
            res_headers: vec![],
            req_body_ref: None,
            res_body_ref: None,
        });

        assert_eq!(store.list_recent(10, Some("example.com/v2/profile")).len(), 1);
        assert_eq!(store.list_recent(10, Some("user_id=42")).len(), 1);
        assert_eq!(store.list_recent(10, Some("tab=posts")).len(), 1);
        assert_eq!(store.list_recent(10, Some("not_found_param")).len(), 0);
        let _ = std::fs::remove_dir_all(&temp_dir);
    }
}
