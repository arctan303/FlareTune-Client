use std::collections::{HashMap, VecDeque};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant};

use parking_lot::{Mutex, RwLock};
use reqwest::header::{
    HeaderMap, HeaderValue, ACCEPT, CONTENT_TYPE, COOKIE, ORIGIN, RETRY_AFTER, SET_COOKIE,
};
use reqwest::{Client, Method, Response};
use serde::de::DeserializeOwned;
use serde::{Deserialize, Serialize};
use tauri::http::{Response as HttpResponse, StatusCode};
use tauri::State;

use crate::models::{
    IpcError, LyricsResponse, SearchResponse, SessionState, SessionUser, TrackListResponse,
};

pub const SESSION_COOKIE_NAME: &str = "__Host-ft_session";
const HEADER_REQUESTED_WITH: &str = "X-Requested-With";
const HEADER_EXPECTED_ACCOUNT: &str = "X-FlareTune-Expected-Account";
const REQUESTED_WITH_VALUE: &str = "FlareTune";

const COVER_CACHE_MAX_ITEMS: usize = 64;
const COVER_CACHE_MAX_ENTRY_BYTES: usize = 4 * 1024 * 1024;
const COVER_CACHE_MAX_TOTAL_BYTES: usize = 32 * 1024 * 1024;
const DISK_COVER_CACHE_MAGIC: &[u8; 4] = b"FTCV";
const DISK_COVER_CACHE_MAX_FILES: usize = 500;
const DISK_COVER_CACHE_MAX_BYTES: u64 = 128 * 1024 * 1024;
const DISK_COVER_EVICT_INTERVAL: u64 = 16;
static DISK_COVER_WRITE_SEQ: AtomicU64 = AtomicU64::new(0);
static DISK_COVER_EVICTING: AtomicBool = AtomicBool::new(false);
const BACKOFF_DEFAULT_SECS: u64 = 10;
const BACKOFF_MIN_SECS: u64 = 1;
const BACKOFF_MAX_SECS: u64 = 60;

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct StoredSession {
    pub base_url: Option<String>,
    /// Stored strictly in local app_data_dir/session.json; NEVER logged.
    pub session_token: Option<String>,
    pub account_id: Option<String>,
    #[serde(default)]
    pub must_change_password: bool,
    #[serde(default)]
    pub cached_user: Option<SessionUser>,
}

fn cover_disk_cache_key(base_url: &str, account_id: Option<&str>, path_and_query: &str) -> String {
    let input = format!("{}|{}|{}", base_url, account_id.unwrap_or(""), path_and_query);
    let mut h1: u64 = 0xcbf29ce484222325;
    let mut h2: u64 = 0x84222325cbf29ce4;
    for (i, &b) in input.as_bytes().iter().enumerate() {
        h1 ^= b as u64;
        h1 = h1.wrapping_mul(0x100000001b3);
        h2 ^= (b as u64).wrapping_add(i as u64);
        h2 = h2.wrapping_mul(0x9e3779b97f4a7c15);
    }
    format!("{h1:016x}{h2:016x}")
}

fn encode_disk_cover(content_type: &str, bytes: &[u8]) -> Option<Vec<u8>> {
    let ct_bytes = content_type.as_bytes();
    let ct_len = u16::try_from(ct_bytes.len()).ok()?;
    let mut out = Vec::with_capacity(4 + 2 + ct_bytes.len() + bytes.len());
    out.extend_from_slice(DISK_COVER_CACHE_MAGIC);
    out.extend_from_slice(&ct_len.to_be_bytes());
    out.extend_from_slice(ct_bytes);
    out.extend_from_slice(bytes);
    Some(out)
}

fn decode_disk_cover(raw: &[u8]) -> Option<CachedMedia> {
    if raw.len() < 6 || &raw[..4] != DISK_COVER_CACHE_MAGIC {
        return None;
    }
    let ct_len = u16::from_be_bytes([raw[4], raw[5]]) as usize;
    let body_start = 6 + ct_len;
    if raw.len() < body_start {
        return None;
    }
    let content_type = std::str::from_utf8(&raw[6..body_start]).ok()?.to_string();
    let bytes = raw[body_start..].to_vec();
    Some(CachedMedia {
        content_type,
        bytes,
    })
}

fn read_disk_cover(cache_dir: &Path, key: &str) -> Option<CachedMedia> {
    let path = cache_dir.join("covers").join(format!("{key}.ftcv"));
    let raw = std::fs::read(&path).ok()?;
    decode_disk_cover(&raw)
}

fn write_disk_cover(cache_dir: &Path, key: &str, content_type: &str, bytes: &[u8]) -> Option<u64> {
    if bytes.len() > COVER_CACHE_MAX_ENTRY_BYTES {
        return None;
    }
    let encoded = encode_disk_cover(content_type, bytes)?;
    let dir = cache_dir.join("covers");
    if std::fs::create_dir_all(&dir).is_err() {
        return None;
    }
    let seq = DISK_COVER_WRITE_SEQ.fetch_add(1, Ordering::Relaxed);
    let target = dir.join(format!("{key}.ftcv"));
    let tmp = dir.join(format!("{key}.{seq}.ftcv.tmp"));
    if std::fs::write(&tmp, encoded).is_err() {
        let _ = std::fs::remove_file(&tmp);
        return None;
    }
    if std::fs::rename(&tmp, &target).is_err() {
        let _ = std::fs::remove_file(&tmp);
        return None;
    }
    Some(seq)
}

fn evict_disk_cover_cache(cache_dir: &Path) {
    let dir = cache_dir.join("covers");
    let Ok(read_dir) = std::fs::read_dir(&dir) else {
        return;
    };
    let mut entries: Vec<(PathBuf, u64, std::time::SystemTime)> = Vec::new();
    let mut total_bytes: u64 = 0;
    for entry in read_dir.flatten() {
        let path = entry.path();
        if path.extension().and_then(|s| s.to_str()) != Some("ftcv") {
            continue;
        }
        let Ok(meta) = entry.metadata() else {
            continue;
        };
        let len = meta.len();
        let mtime = meta.modified().unwrap_or(std::time::SystemTime::UNIX_EPOCH);
        total_bytes = total_bytes.saturating_add(len);
        entries.push((path, len, mtime));
    }
    if entries.len() <= DISK_COVER_CACHE_MAX_FILES && total_bytes <= DISK_COVER_CACHE_MAX_BYTES {
        return;
    }
    entries.sort_by_key(|(_, _, mtime)| *mtime);
    let mut count = entries.len();
    for (path, len, _) in entries {
        if count <= DISK_COVER_CACHE_MAX_FILES && total_bytes <= DISK_COVER_CACHE_MAX_BYTES {
            break;
        }
        if std::fs::remove_file(&path).is_ok() {
            count = count.saturating_sub(1);
            total_bytes = total_bytes.saturating_sub(len);
        }
    }
}

fn parse_retry_after_secs(headers: &HeaderMap) -> u64 {
    headers
        .get(RETRY_AFTER)
        .and_then(|v| v.to_str().ok())
        .and_then(|s| s.trim().parse::<u64>().ok())
        .unwrap_or(BACKOFF_DEFAULT_SECS)
        .clamp(BACKOFF_MIN_SECS, BACKOFF_MAX_SECS)
}

#[derive(Clone)]
pub struct CachedMedia {
    pub content_type: String,
    pub bytes: Vec<u8>,
}

struct CoverLruCache {
    entries: VecDeque<(String, CachedMedia)>,
    total_bytes: usize,
}

impl CoverLruCache {
    fn new() -> Self {
        Self {
            entries: VecDeque::new(),
            total_bytes: 0,
        }
    }

    fn get(&mut self, key: &str) -> Option<CachedMedia> {
        let pos = self.entries.iter().position(|(k, _)| k == key)?;
        let item = self.entries.remove(pos)?;
        let cloned = item.1.clone();
        self.entries.push_back(item);
        Some(cloned)
    }

    fn insert(&mut self, key: String, media: CachedMedia) {
        let entry_len = media.bytes.len();
        if entry_len > COVER_CACHE_MAX_ENTRY_BYTES {
            return;
        }
        if let Some(pos) = self.entries.iter().position(|(k, _)| k == &key) {
            if let Some((_, old)) = self.entries.remove(pos) {
                self.total_bytes = self.total_bytes.saturating_sub(old.bytes.len());
            }
        }
        while self.entries.len() >= COVER_CACHE_MAX_ITEMS
            || self.total_bytes + entry_len > COVER_CACHE_MAX_TOTAL_BYTES
        {
            if let Some((_, evicted)) = self.entries.pop_front() {
                self.total_bytes = self.total_bytes.saturating_sub(evicted.bytes.len());
            } else {
                break;
            }
        }
        self.total_bytes += entry_len;
        self.entries.push_back((key, media));
    }

    fn clear(&mut self) {
        self.entries.clear();
        self.total_bytes = 0;
    }
}

#[derive(Clone)]
pub struct ApiState {
    client: Client,
    session: Arc<RwLock<StoredSession>>,
    session_file: PathBuf,
    cache_dir: PathBuf,
    cover_cache: Arc<Mutex<CoverLruCache>>,
    backoff_until: Arc<Mutex<HashMap<String, Instant>>>,
}

impl ApiState {
    pub fn new(app_data_dir: PathBuf, cache_dir: PathBuf) -> Self {
        let client = Client::builder()
            .connect_timeout(Duration::from_secs(15))
            .timeout(Duration::from_secs(60))
            .pool_idle_timeout(Duration::from_secs(90))
            .tcp_keepalive(Some(Duration::from_secs(60)))
            .user_agent(format!("FlareTune-Desktop/{}", env!("CARGO_PKG_VERSION")))
            .build()
            .expect("failed to build reqwest client");

        let session_file = app_data_dir.join("session.json");
        let loaded = load_session_from_disk(&session_file);

        Self {
            client,
            session: Arc::new(RwLock::new(loaded)),
            session_file,
            cache_dir,
            cover_cache: Arc::new(Mutex::new(CoverLruCache::new())),
            backoff_until: Arc::new(Mutex::new(HashMap::new())),
        }
    }

    fn check_backoff(&self, base_url: &str) -> Result<(), IpcError> {
        let mut guard = self.backoff_until.lock();
        if let Some(&until) = guard.get(base_url) {
            if Instant::now() < until {
                return Err(IpcError::with_status(
                    "RATE_LIMITED",
                    "Too many requests. Please try again later.",
                    429,
                ));
            }
            guard.remove(base_url);
        }
        Ok(())
    }

    fn record_backoff(&self, base_url: &str, headers: &HeaderMap, status: u16, code: Option<&str>) {
        let should_backoff = status == 429
            || (status == 503
                && (code == Some("D1_READ_QUOTA_EXCEEDED")
                    || headers.contains_key(RETRY_AFTER)));
        if !should_backoff {
            return;
        }
        let delay = Duration::from_secs(parse_retry_after_secs(headers));
        let deadline = Instant::now() + delay;
        let mut guard = self.backoff_until.lock();
        match guard.get_mut(base_url) {
            Some(existing) if *existing > deadline => {}
            Some(existing) => *existing = deadline,
            None => {
                guard.insert(base_url.to_string(), deadline);
            }
        }
    }

    pub fn snapshot_session(&self) -> StoredSession {
        self.session.read().clone()
    }

    fn persist_session(&self, data: &StoredSession) {
        if let Some(parent) = self.session_file.parent() {
            let _ = std::fs::create_dir_all(parent);
        }
        if let Ok(json) = serde_json::to_string_pretty(data) {
            let tmp = self.session_file.with_extension("json.tmp");
            if std::fs::write(&tmp, json).is_ok() {
                let _ = std::fs::rename(&tmp, &self.session_file);
            }
        }
    }

    fn update_session_with_user(
        &self,
        base_url: Option<String>,
        token: Option<String>,
        account_id: Option<String>,
        must_change_password: bool,
        cached_user: Option<SessionUser>,
    ) {
        let (updated, clear_cache) = {
            let mut guard = self.session.write();
            let changed = guard.account_id != account_id || guard.base_url != base_url;
            guard.base_url = base_url;
            guard.session_token = token;
            guard.account_id = account_id;
            guard.must_change_password = must_change_password;
            guard.cached_user = cached_user;
            (guard.clone(), changed)
        };
        if clear_cache {
            self.cover_cache.lock().clear();
        }
        self.persist_session(&updated);
    }

    fn clear_session_token(&self) {
        let updated = {
            let mut guard = self.session.write();
            guard.session_token = None;
            guard.account_id = None;
            guard.must_change_password = false;
            guard.cached_user = None;
            guard.clone()
        };
        self.cover_cache.lock().clear();
        self.persist_session(&updated);
    }

    fn clear_session(&self) {
        self.update_session_with_user(None, None, None, false, None);
        self.cover_cache.lock().clear();
    }

    fn maybe_refresh_cookie_from_headers(&self, headers: &HeaderMap) {
        if let Some(new_token) = extract_session_cookie_from_headers(headers) {
            let updated = {
                let mut guard = self.session.write();
                if guard.session_token.as_deref() != Some(new_token.as_str()) {
                    guard.session_token = Some(new_token);
                    Some(guard.clone())
                } else {
                    None
                }
            };
            if let Some(s) = updated {
                self.persist_session(&s);
            }
        }
    }

    /// Build headers for an API request to the FlareTune instance.
    pub fn build_auth_headers(
        &self,
        base_url: &str,
        method: &Method,
        token: Option<&str>,
        account_id: Option<&str>,
        include_origin_on_get: bool,
    ) -> HeaderMap {
        let mut headers = HeaderMap::new();
        headers.insert(ACCEPT, HeaderValue::from_static("application/json"));

        let is_mutation = !matches!(*method, Method::GET | Method::HEAD);
        if is_mutation || include_origin_on_get {
            if let Ok(origin_val) = HeaderValue::from_str(base_url) {
                headers.insert(ORIGIN, origin_val);
            }
            headers.insert(
                HEADER_REQUESTED_WITH,
                HeaderValue::from_static(REQUESTED_WITH_VALUE),
            );
        }
        if is_mutation {
            headers.insert(CONTENT_TYPE, HeaderValue::from_static("application/json"));
        }

        if let Some(tok) = token {
            if !tok.is_empty() {
                if let Ok(cookie_val) = HeaderValue::from_str(&format!("{SESSION_COOKIE_NAME}={tok}")) {
                    headers.insert(COOKIE, cookie_val);
                }
            }
        }

        if let Some(acc) = account_id {
            if !acc.is_empty() {
                if let Ok(acc_val) = HeaderValue::from_str(acc) {
                    headers.insert(HEADER_EXPECTED_ACCOUNT, acc_val);
                }
            }
        }

        headers
    }

    /// Build minimal headers for authenticated media/stream requests.
    pub fn build_media_headers(&self) -> Result<(String, HeaderMap), IpcError> {
        let snap = self.snapshot_session();
        let base_url = snap
            .base_url
            .filter(|s| !s.is_empty())
            .ok_or_else(|| IpcError::new("UNAUTHORIZED", "No FlareTune server configured"))?;

        let mut headers = HeaderMap::new();
        if let Some(tok) = snap.session_token.as_deref() {
            if !tok.is_empty() {
                if let Ok(val) = HeaderValue::from_str(&format!("{SESSION_COOKIE_NAME}={tok}")) {
                    headers.insert(COOKIE, val);
                }
            }
        }
        if let Some(acc) = snap.account_id.as_deref() {
            if !acc.is_empty() {
                if let Ok(val) = HeaderValue::from_str(acc) {
                    headers.insert(HEADER_EXPECTED_ACCOUNT, val);
                }
            }
        }
        Ok((base_url, headers))
    }

    pub(crate) async fn send_json<T: DeserializeOwned>(
        &self,
        method: Method,
        path_and_query: &str,
        body: Option<serde_json::Value>,
        include_origin_on_get: bool,
    ) -> Result<(T, HeaderMap), IpcError> {
        let snap = self.snapshot_session();
        let base_url = snap
            .base_url
            .as_deref()
            .filter(|s| !s.is_empty())
            .ok_or_else(|| IpcError::new("UNAUTHORIZED", "Not connected to a FlareTune server"))?;

        let url = format!("{base_url}{path_and_query}");
        self.check_backoff(base_url)?;
        let headers = self.build_auth_headers(
            base_url,
            &method,
            snap.session_token.as_deref(),
            snap.account_id.as_deref(),
            include_origin_on_get,
        );

        let mut req = self.client.request(method, &url).headers(headers);
        if let Some(json_body) = body {
            req = req.json(&json_body);
        }

        let resp = req
            .send()
            .await
            .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Request failed: {e}")))?;

        let status = resp.status().as_u16();
        let resp_headers = resp.headers().clone();
        self.maybe_refresh_cookie_from_headers(&resp_headers);

        match unwrap_api_envelope::<T>(resp).await {
            Ok(data) => Ok((data, resp_headers)),
            Err(err) => {
                self.record_backoff(base_url, &resp_headers, status, Some(err.code.as_str()));
                Err(err)
            }
        }
    }

    pub(crate) async fn send_binary<T: DeserializeOwned>(
        &self,
        method: Method,
        path_and_query: &str,
        bytes: Vec<u8>,
        content_type: &str,
    ) -> Result<(T, HeaderMap), IpcError> {
        let snap = self.snapshot_session();
        let base_url = snap
            .base_url
            .as_deref()
            .filter(|s| !s.is_empty())
            .ok_or_else(|| IpcError::new("UNAUTHORIZED", "Not connected to a FlareTune server"))?;

        let url = format!("{base_url}{path_and_query}");
        let mut headers = self.build_auth_headers(
            base_url,
            &method,
            snap.session_token.as_deref(),
            snap.account_id.as_deref(),
            false,
        );
        let size_header = bytes.len().to_string();
        if let Ok(val) = HeaderValue::from_str(content_type) {
            headers.insert(reqwest::header::CONTENT_TYPE, val);
        }
        if let Ok(val) = HeaderValue::from_str(&size_header) {
            headers.insert("X-FlareTune-Media-Size", val);
        }

        let resp = self
            .client
            .request(method, &url)
            .headers(headers)
            .body(bytes)
            .send()
            .await
            .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Upload failed: {e}")))?;

        let resp_headers = resp.headers().clone();
        self.maybe_refresh_cookie_from_headers(&resp_headers);

        let data = unwrap_api_envelope::<T>(resp).await?;
        Ok((data, resp_headers))
    }

    /// Handle `ftmedia://localhost/media/...` or `http://ftmedia.localhost/media/...` custom protocol requests.
    pub async fn handle_ftmedia_request(&self, uri_str: &str) -> HttpResponse<Vec<u8>> {
        let parsed = match reqwest::Url::parse(uri_str) {
            Ok(u) => u,
            Err(_) => {
                return HttpResponse::builder()
                    .status(StatusCode::BAD_REQUEST)
                    .body(b"Invalid media URI".to_vec())
                    .unwrap();
            }
        };

        let mut path_and_query = parsed.path().to_string();
        if let Some(q) = parsed.query() {
            path_and_query.push('?');
            path_and_query.push_str(q);
        }

        let raw_path = parsed.path();
        let raw_lower = raw_path.to_ascii_lowercase();
        if raw_path.contains("..")
            || raw_path.contains('\\')
            || raw_lower.contains("%2e")
            || raw_lower.contains("%2f")
            || raw_lower.contains("%5c")
            || (!raw_path.starts_with("/media/")
                && !raw_path.starts_with("/api/account/images/"))
        {
            return HttpResponse::builder()
                .status(StatusCode::FORBIDDEN)
                .body(b"Only /media/ and /api/account/images/ paths are allowed".to_vec())
                .unwrap();
        }

        if let Some(cached) = self.cover_cache.lock().get(&path_and_query) {
            return HttpResponse::builder()
                .status(StatusCode::OK)
                .header("Content-Type", cached.content_type)
                .header("Cache-Control", "public, max-age=86400")
                .header("Access-Control-Allow-Origin", "*")
                .body(cached.bytes)
                .unwrap();
        }

        let snap = self.snapshot_session();
        let disk_key = snap
            .base_url
            .as_deref()
            .filter(|s| !s.is_empty())
            .map(|base| cover_disk_cache_key(base, snap.account_id.as_deref(), &path_and_query));
        if let Some(ref key) = disk_key {
            if let Some(disk_cached) = read_disk_cover(&self.cache_dir, key) {
                self.cover_cache
                    .lock()
                    .insert(path_and_query.clone(), disk_cached.clone());
                return HttpResponse::builder()
                    .status(StatusCode::OK)
                    .header("Content-Type", disk_cached.content_type)
                    .header("Cache-Control", "public, max-age=86400")
                    .header("Access-Control-Allow-Origin", "*")
                    .body(disk_cached.bytes)
                    .unwrap();
            }
        }

        let (base_url, headers) = match self.build_media_headers() {
            Ok(v) => v,
            Err(_) => {
                return HttpResponse::builder()
                    .status(StatusCode::UNAUTHORIZED)
                    .body(b"Unauthorized".to_vec())
                    .unwrap();
            }
        };

        let target_url = format!("{base_url}{path_and_query}");
        let normalized_ok = reqwest::Url::parse(&target_url)
            .map(|u| {
                let p = u.path();
                p.starts_with("/media/") || p.starts_with("/api/account/images/")
            })
            .unwrap_or(false);
        if !normalized_ok {
            return HttpResponse::builder()
                .status(StatusCode::FORBIDDEN)
                .body(b"Only /media/ and /api/account/images/ paths are allowed".to_vec())
                .unwrap();
        }
        let resp = match self.client.get(&target_url).headers(headers).send().await {
            Ok(r) => r,
            Err(_) => {
                return HttpResponse::builder()
                    .status(StatusCode::BAD_GATEWAY)
                    .body(b"Upstream media fetch failed".to_vec())
                    .unwrap();
            }
        };

        let status = StatusCode::from_u16(resp.status().as_u16()).unwrap_or(StatusCode::BAD_GATEWAY);
        let content_type = resp
            .headers()
            .get(CONTENT_TYPE)
            .and_then(|v| v.to_str().ok())
            .unwrap_or("application/octet-stream")
            .to_string();

        let bytes = match resp.bytes().await {
            Ok(b) => b.to_vec(),
            Err(_) => {
                return HttpResponse::builder()
                    .status(StatusCode::BAD_GATEWAY)
                    .body(b"Failed reading upstream media body".to_vec())
                    .unwrap();
            }
        };

        if status == StatusCode::OK {
            self.cover_cache.lock().insert(
                path_and_query,
                CachedMedia {
                    content_type: content_type.clone(),
                    bytes: bytes.clone(),
                },
            );
            if let Some(key) = disk_key {
                let cache_dir = self.cache_dir.clone();
                let ct_clone = content_type.clone();
                let bytes_clone = bytes.clone();
                tauri::async_runtime::spawn_blocking(move || {
                    if let Some(seq) = write_disk_cover(&cache_dir, &key, &ct_clone, &bytes_clone) {
                        if seq % DISK_COVER_EVICT_INTERVAL == 0
                            && DISK_COVER_EVICTING
                                .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
                                .is_ok()
                        {
                            evict_disk_cover_cache(&cache_dir);
                            DISK_COVER_EVICTING.store(false, Ordering::Release);
                        }
                    }
                });
            }
        }

        HttpResponse::builder()
            .status(status)
            .header("Content-Type", content_type)
            .header("Cache-Control", "public, max-age=86400")
            .header("Access-Control-Allow-Origin", "*")
            .body(bytes)
            .unwrap()
    }

    /// Fetch (or reuse from LRU cache) a track's cover art bytes and MIME content type
    /// so Windows SMTC can stream the real album cover directly from memory.
    pub async fn fetch_cover_bytes(&self, raw_cover_url: &str) -> Option<(String, Vec<u8>)> {
        let trimmed = raw_cover_url.trim();
        if trimmed.is_empty() {
            return None;
        }

        // Normalize ftmedia://localhost/media/... into /media/...
        let cache_key = if let Ok(parsed) = reqwest::Url::parse(trimmed) {
            if parsed.scheme() == "ftmedia"
                || parsed.host_str() == Some("ftmedia.localhost")
            {
                let mut p = parsed.path().to_string();
                if let Some(q) = parsed.query() {
                    p.push('?');
                    p.push_str(q);
                }
                p
            } else {
                trimmed.to_string()
            }
        } else {
            trimmed.to_string()
        };

        let cached = self.cover_cache.lock().get(&cache_key);
        let media = match cached {
            Some(hit) => hit,
            None => {
                let (target_url, headers) = if cache_key.starts_with('/') {
                    let (base_url, hdrs) = self.build_media_headers().ok()?;
                    (format!("{base_url}{cache_key}"), hdrs)
                } else if cache_key.starts_with("http://") || cache_key.starts_with("https://") {
                    (cache_key.clone(), HeaderMap::new())
                } else {
                    return None;
                };

                let resp = self
                    .client
                    .get(&target_url)
                    .headers(headers)
                    .timeout(Duration::from_secs(10))
                    .send()
                    .await
                    .ok()?;

                if !resp.status().is_success() {
                    return None;
                }

                let content_type = resp
                    .headers()
                    .get(CONTENT_TYPE)
                    .and_then(|v| v.to_str().ok())
                    .unwrap_or("image/jpeg")
                    .to_string();

                let bytes = resp.bytes().await.ok()?.to_vec();
                if bytes.is_empty() || bytes.len() > COVER_CACHE_MAX_ENTRY_BYTES {
                    return None;
                }

                let entry = CachedMedia {
                    content_type,
                    bytes,
                };
                self.cover_cache.lock().insert(cache_key, entry.clone());
                entry
            }
        };

        Some((media.content_type, media.bytes))
    }
}

fn load_session_from_disk(path: &PathBuf) -> StoredSession {
    std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<StoredSession>(&raw).ok())
        .unwrap_or_default()
}

fn is_loopback_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    matches!(lower.as_str(), "localhost" | "127.0.0.1" | "::1" | "[::1]")
}

pub fn normalize_base_url(raw: &str) -> Result<String, IpcError> {
    let trimmed = raw.trim();
    if trimmed.is_empty() {
        return Err(IpcError::new("INVALID_REQUEST", "Server URL cannot be empty"));
    }
    let parsed = reqwest::Url::parse(trimmed)
        .map_err(|_| IpcError::new("INVALID_REQUEST", "Invalid server URL format"))?;
    if !parsed.username().is_empty() || parsed.password().is_some() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Server URL must not contain credentials",
        ));
    }
    if parsed.path() != "" && parsed.path() != "/" {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Server URL must be an origin without a path",
        ));
    }
    if parsed.query().is_some() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Server URL must not contain a query string",
        ));
    }
    if parsed.fragment().is_some() {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "Server URL must not contain a fragment",
        ));
    }
    let host = parsed
        .host_str()
        .ok_or_else(|| IpcError::new("INVALID_REQUEST", "Server URL must include a host"))?;
    match parsed.scheme() {
        "https" => {}
        "http" if is_loopback_host(host) => {}
        "http" => {
            return Err(IpcError::new(
                "INVALID_REQUEST",
                "Server URL must use https:// (http:// is only allowed for loopback hosts)",
            ));
        }
        _ => {
            return Err(IpcError::new(
                "INVALID_REQUEST",
                "Server URL must use http:// or https://",
            ));
        }
    }
    Ok(parsed.origin().ascii_serialization())
}

/// Extract `__Host-ft_session` token value from a single `Set-Cookie` header string.
pub fn extract_session_cookie(set_cookie_value: &str) -> Option<String> {
    let first_pair = set_cookie_value.split(';').next()?.trim();
    let (name, value) = first_pair.split_once('=')?;
    if name.trim() == SESSION_COOKIE_NAME {
        let trimmed_val = value.trim();
        if !trimmed_val.is_empty() {
            return Some(trimmed_val.to_string());
        }
    }
    None
}

pub fn extract_session_cookie_from_headers(headers: &HeaderMap) -> Option<String> {
    for val in headers.get_all(SET_COOKIE) {
        if let Ok(s) = val.to_str() {
            if let Some(token) = extract_session_cookie(s) {
                return Some(token);
            }
        }
    }
    None
}

#[derive(Debug, Deserialize)]
struct ApiEnvelope<T> {
    ok: bool,
    data: Option<T>,
    error: Option<String>,
    message: Option<String>,
}

async fn unwrap_api_envelope<T: DeserializeOwned>(resp: Response) -> Result<T, IpcError> {
    let status = resp.status().as_u16();
    let text = resp
        .text()
        .await
        .map_err(|e| IpcError::with_status("NETWORK_ERROR", format!("Failed reading response: {e}"), status))?;

    let envelope: ApiEnvelope<T> = serde_json::from_str(&text).map_err(|e| {
        let code = if status == 401 {
            "UNAUTHORIZED"
        } else if status == 403 {
            "FORBIDDEN"
        } else {
            "INVALID_RESPONSE"
        };
        IpcError::with_status(code, format!("Failed parsing server response: {e}"), status)
    })?;

    if envelope.ok {
        envelope.data.ok_or_else(|| {
            IpcError::with_status("INVALID_RESPONSE", "Server returned ok=true with missing data", status)
        })
    } else {
        let code = envelope.error.unwrap_or_else(|| {
            if status == 401 {
                "UNAUTHORIZED".to_string()
            } else {
                "API_ERROR".to_string()
            }
        });
        let message = envelope
            .message
            .unwrap_or_else(|| format!("Request failed with status {status}"));
        Err(IpcError::with_status(code, message, status))
    }
}

pub(crate) fn url_encode_component(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    for b in input.bytes() {
        match b {
            b'A'..=b'Z' | b'a'..=b'z' | b'0'..=b'9' | b'-' | b'_' | b'.' | b'~' => {
                out.push(b as char);
            }
            _ => {
                out.push_str(&format!("%{b:02X}"));
            }
        }
    }
    out
}

#[derive(Debug, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AuthPayload {
    #[serde(default)]
    authenticated: bool,
    #[serde(default)]
    must_change_password: bool,
    #[serde(default)]
    user: Option<SessionUser>,
}

// --- Tauri IPC Commands ---

#[tauri::command]
pub async fn api_login(
    state: State<'_, ApiState>,
    base_url: String,
    username: String,
    password: String,
) -> Result<SessionState, IpcError> {
    let normalized = normalize_base_url(&base_url)?;
    let url = format!("{normalized}/api/auth/login");

    let headers = state.build_auth_headers(&normalized, &Method::POST, None, None, false);
    let body = serde_json::json!({
        "username": username,
        "password": password,
    });

    let resp = state
        .client
        .post(&url)
        .headers(headers)
        .json(&body)
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Login request failed: {e}")))?;

    let resp_headers = resp.headers().clone();
    let token = extract_session_cookie_from_headers(&resp_headers);
    let auth: AuthPayload = match unwrap_api_envelope(resp).await {
        Ok(payload) => payload,
        Err(err) => {
            state.clear_session();
            return Err(err);
        }
    };

    let account_id = auth.user.as_ref().map(|u| u.account_id.clone());
    if auth.authenticated {
        let Some(fresh_token) = token else {
            state.clear_session();
            return Err(IpcError::new(
                "GOOGLE_FAILED",
                "Server did not issue a session cookie",
            ));
        };
        state.update_session_with_user(
            Some(normalized.clone()),
            Some(fresh_token),
            account_id,
            auth.must_change_password,
            auth.user.clone(),
        );
        state.cover_cache.lock().clear();
    } else {
        state.clear_session();
    }

    Ok(SessionState {
        base_url: Some(normalized),
        authenticated: auth.authenticated,
        must_change_password: auth.must_change_password,
        user: auth.user,
    })
}

/// Return cached session metadata purely from local disk/memory (zero network I/O)
/// so the UI can optimistically enter the shell on cold start.
#[tauri::command]
pub fn api_get_cached_session(state: State<'_, ApiState>) -> Result<SessionState, IpcError> {
    let snap = state.snapshot_session();
    let base_url = snap.base_url.filter(|s| !s.is_empty());
    let has_token = snap
        .session_token
        .as_deref()
        .map(|t| !t.is_empty())
        .unwrap_or(false);
    if let (Some(base), true, Some(user)) = (base_url.clone(), has_token, snap.cached_user) {
        return Ok(SessionState {
            base_url: Some(base),
            authenticated: true,
            must_change_password: snap.must_change_password,
            user: Some(user),
        });
    }
    Ok(SessionState::unauthenticated(base_url))
}

#[tauri::command]
pub async fn api_get_session(
    state: State<'_, ApiState>,
    base_url: Option<String>,
) -> Result<SessionState, IpcError> {
    let snap = state.snapshot_session();
    let stored_base = snap.base_url.clone().filter(|s| !s.is_empty());
    let target_base = match base_url {
        Some(raw) if !raw.trim().is_empty() => normalize_base_url(&raw)?,
        _ => match stored_base.clone() {
            Some(saved) => saved,
            None => return Ok(SessionState::unauthenticated(None)),
        },
    };

    // The stored token is bound to the instance origin it was issued for; never forward
    // it to another origin requested by the caller (e.g. via injected script).
    if stored_base.as_deref() != Some(target_base.as_str()) {
        return Ok(SessionState::unauthenticated(Some(target_base)));
    }

    let Some(token) = snap.session_token.as_deref().filter(|t| !t.is_empty()) else {
        return Ok(SessionState::unauthenticated(Some(target_base)));
    };

    let url = format!("{target_base}/api/auth/session");
    let headers = state.build_auth_headers(
        &target_base,
        &Method::GET,
        Some(token),
        snap.account_id.as_deref(),
        true, // Include Origin on GET /api/auth/session to trigger sliding renewal
    );

    let resp = state
        .client
        .get(&url)
        .headers(headers)
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Session check failed: {e}")))?;

    let status = resp.status().as_u16();
    let resp_headers = resp.headers().clone();

    if status == 401 {
        state.clear_session_token();
        return Ok(SessionState::unauthenticated(Some(target_base)));
    }

    let renewed_token = extract_session_cookie_from_headers(&resp_headers);
    let auth: AuthPayload = unwrap_api_envelope(resp).await?;

    let account_id = auth
        .user
        .as_ref()
        .map(|u| u.account_id.clone())
        .or(snap.account_id);
    if auth.authenticated {
        let final_token = renewed_token.or_else(|| Some(token.to_string()));
        state.update_session_with_user(
            Some(target_base.clone()),
            final_token,
            account_id,
            auth.must_change_password,
            auth.user.clone(),
        );
    } else {
        state.clear_session_token();
    }

    Ok(SessionState {
        base_url: Some(target_base),
        authenticated: auth.authenticated,
        must_change_password: auth.must_change_password,
        user: auth.user,
    })
}

#[derive(Debug, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct InstanceStatus {
    pub state: String,
    pub server_version: Option<String>,
    pub client_api_version: Option<u32>,
}

/// Validate an instance root URL against `/api/instance/status` before attempting login.
#[tauri::command]
pub async fn api_check_instance(
    state: State<'_, ApiState>,
    base_url: String,
) -> Result<InstanceStatus, IpcError> {
    let normalized = normalize_base_url(&base_url)?;
    let url = format!("{normalized}/api/instance/status");
    let headers = state.build_auth_headers(&normalized, &Method::GET, None, None, false);
    let resp = state
        .client
        .get(&url)
        .headers(headers)
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Instance check failed: {e}")))?;
    let data: serde_json::Value = unwrap_api_envelope(resp).await?;
    let state_str = data
        .get("state")
        .and_then(|v| v.as_str())
        .unwrap_or("unknown")
        .to_string();
    let server_version = data
        .get("serverVersion")
        .and_then(|v| v.as_str())
        .map(|s| s.to_string());
    let client_api_version = data
        .get("clientApiVersion")
        .and_then(|v| v.as_u64())
        .and_then(|n| u32::try_from(n).ok())
        .filter(|&n| n >= 1);
    Ok(InstanceStatus {
        state: state_str,
        server_version,
        client_api_version,
    })
}

#[derive(Debug, serde::Serialize)]
#[serde(rename_all = "camelCase")]
pub struct GoogleStatus {
    pub enabled: bool,
    pub native_enabled: bool,
    pub desktop_loopback: bool,
}

/// Probe whether the instance offers Google login for the desktop loopback handoff.
/// Missing/disabled Google configuration is reported as `{ enabled: false }` rather than an error,
/// so the password form stays usable on older servers.
#[tauri::command]
pub async fn api_google_status(
    state: State<'_, ApiState>,
    base_url: String,
) -> Result<GoogleStatus, IpcError> {
    let normalized = normalize_base_url(&base_url)?;
    let url = format!("{normalized}/api/auth/google/status?client=desktop");
    let headers = state.build_auth_headers(&normalized, &Method::GET, None, None, false);
    let resp = state
        .client
        .get(&url)
        .headers(headers)
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Google status check failed: {e}")))?;

    if resp.status().as_u16() == 404 {
        return Ok(GoogleStatus {
            enabled: false,
            native_enabled: false,
            desktop_loopback: false,
        });
    }

    match unwrap_api_envelope::<serde_json::Value>(resp).await {
        Ok(data) => {
            let enabled = data.get("enabled").and_then(|v| v.as_bool()).unwrap_or(false);
            let native_enabled = data
                .get("nativeEnabled")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            let desktop_loopback = data
                .get("desktopLoopback")
                .and_then(|v| v.as_bool())
                .unwrap_or(false);
            Ok(GoogleStatus {
                enabled,
                native_enabled: enabled && native_enabled,
                desktop_loopback: enabled && desktop_loopback,
            })
        }
        Err(err)
            if matches!(
                err.code.as_str(),
                "NOT_FOUND" | "UNAUTHORIZED" | "google_secret_unavailable"
            ) =>
        {
            Ok(GoogleStatus {
                enabled: false,
                native_enabled: false,
                desktop_loopback: false,
            })
        }
        Err(err) => Err(err),
    }
}

/// Exchange a one-time Google handoff code (received via the loopback HTTP callback)
/// together with the PKCE verifier generated by this client.
#[tauri::command]
pub async fn api_google_exchange(
    state: State<'_, ApiState>,
    base_url: String,
    code: String,
    code_verifier: String,
) -> Result<SessionState, IpcError> {
    let normalized = normalize_base_url(&base_url)?;
    let url = format!("{normalized}/api/auth/google/exchange");
    let headers = state.build_auth_headers(&normalized, &Method::POST, None, None, false);
    let resp = state
        .client
        .post(&url)
        .headers(headers)
        .json(&serde_json::json!({
            "code": code,
            "codeVerifier": code_verifier,
        }))
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Google exchange failed: {e}")))?;

    let resp_headers = resp.headers().clone();
    let token = extract_session_cookie_from_headers(&resp_headers);
    let auth: AuthPayload = match unwrap_api_envelope(resp).await {
        Ok(payload) => payload,
        Err(err) => {
            state.clear_session();
            return Err(err);
        }
    };

    let account_id = auth.user.as_ref().map(|u| u.account_id.clone());
    if auth.authenticated {
        let Some(fresh_token) = token else {
            state.clear_session();
            return Err(IpcError::new(
                "GOOGLE_FAILED",
                "Server did not issue a session cookie",
            ));
        };
        state.update_session_with_user(
            Some(normalized.clone()),
            Some(fresh_token),
            account_id,
            auth.must_change_password,
            auth.user.clone(),
        );
        state.cover_cache.lock().clear();
    } else {
        state.clear_session();
    }

    Ok(SessionState {
        base_url: Some(normalized),
        authenticated: auth.authenticated,
        must_change_password: auth.must_change_password,
        user: auth.user,
    })
}

/// Change the signed-in account password. The server clears the session cookie on success,
/// so callers must sign in again with the new password.
#[tauri::command]
pub async fn api_change_password(
    state: State<'_, ApiState>,
    current_password: String,
    new_password: String,
) -> Result<(), IpcError> {
    let snap = state.snapshot_session();
    let base_url = snap
        .base_url
        .clone()
        .filter(|v| !v.is_empty())
        .ok_or_else(|| IpcError::new("UNAUTHORIZED", "Not signed in"))?;
    let token = snap
        .session_token
        .clone()
        .filter(|v| !v.is_empty())
        .ok_or_else(|| IpcError::new("UNAUTHORIZED", "Not signed in"))?;
    let url = format!("{base_url}/api/auth/change-password");
    let headers = state.build_auth_headers(
        &base_url,
        &Method::POST,
        Some(&token),
        snap.account_id.as_deref(),
        false,
    );
    let resp = state
        .client
        .post(&url)
        .headers(headers)
        .json(&serde_json::json!({
            "currentPassword": current_password,
            "newPassword": new_password,
        }))
        .send()
        .await
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Change password failed: {e}")))?;
    let _: serde_json::Value = unwrap_api_envelope(resp).await?;
    state.clear_session_token();
    Ok(())
}

#[tauri::command]
pub async fn api_logout(state: State<'_, ApiState>) -> Result<(), IpcError> {
    let snap = state.snapshot_session();
    if let (Some(base_url), Some(token)) = (snap.base_url.as_deref(), snap.session_token.as_deref()) {
        if !base_url.is_empty() && !token.is_empty() {
            let url = format!("{base_url}/api/auth/logout");
            let headers = state.build_auth_headers(
                base_url,
                &Method::POST,
                Some(token),
                snap.account_id.as_deref(),
                false,
            );
            let _ = state
                .client
                .post(&url)
                .headers(headers)
                .json(&serde_json::json!({}))
                .send()
                .await;
        }
    }
    state.clear_session_token();
    Ok(())
}

#[tauri::command]
pub async fn api_fetch_tracks(
    state: State<'_, ApiState>,
    limit: Option<u32>,
    cursor: Option<String>,
    language: Option<String>,
    source: Option<String>,
    sort: Option<String>,
) -> Result<TrackListResponse, IpcError> {
    let mut params: Vec<String> = Vec::new();
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }
    if let Some(lang) = language.filter(|s| !s.is_empty()) {
        params.push(format!("language={}", url_encode_component(&lang)));
    }
    if let Some(src) = source.filter(|s| !s.is_empty()) {
        params.push(format!("source={}", url_encode_component(&src)));
    }
    if let Some(srt) = sort.filter(|s| !s.is_empty()) {
        params.push(format!("sort={}", url_encode_component(&srt)));
    }

    let path = if params.is_empty() {
        "/api/tracks".to_string()
    } else {
        format!("/api/tracks?{}", params.join("&"))
    };

    let (data, _) = state
        .send_json::<TrackListResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_search(
    state: State<'_, ApiState>,
    q: String,
    r#type: Option<String>,
    source: Option<String>,
    language: Option<String>,
    limit: Option<u32>,
    cursor: Option<String>,
) -> Result<SearchResponse, IpcError> {
    let trimmed = q.trim();
    if trimmed.is_empty() {
        return Ok(SearchResponse {
            tracks: Vec::new(),
            artists: Vec::new(),
            albums: Vec::new(),
            next_cursor: None,
            source_warnings: Vec::new(),
        });
    }

    let mut params = vec![format!("q={}", url_encode_component(trimmed))];
    if let Some(t) = r#type.filter(|s| !s.is_empty()) {
        params.push(format!("type={}", url_encode_component(&t)));
    }
    if let Some(src) = source.filter(|s| !s.is_empty()) {
        params.push(format!("source={}", url_encode_component(&src)));
    }
    if let Some(lang) = language.filter(|s| !s.is_empty()) {
        params.push(format!("language={}", url_encode_component(&lang)));
    }
    if let Some(l) = limit {
        params.push(format!("limit={}", l.clamp(1, 100)));
    }
    if let Some(c) = cursor.filter(|s| !s.is_empty()) {
        params.push(format!("cursor={}", url_encode_component(&c)));
    }

    let path = format!("/api/tracks/search?{}", params.join("&"));
    let (data, _) = state
        .send_json::<SearchResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[tauri::command]
pub async fn api_fetch_lyrics(
    state: State<'_, ApiState>,
    track_id: String,
) -> Result<LyricsResponse, IpcError> {
    if track_id.trim().is_empty() {
        return Err(IpcError::new("INVALID_REQUEST", "trackId is required"));
    }
    let encoded_id = url_encode_component(track_id.trim());
    let path = format!("/api/tracks/{encoded_id}/lyrics");
    let (data, _) = state
        .send_json::<LyricsResponse>(Method::GET, &path, None, false)
        .await?;
    Ok(data)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn extracts_host_session_cookie_from_set_cookie() {
        let header = "__Host-ft_session=abcDEF123_-xyz4567890123456789012345678901; Path=/; HttpOnly; SameSite=Strict; Secure; Max-Age=15552000";
        let token = extract_session_cookie(header);
        assert_eq!(
            token.as_deref(),
            Some("abcDEF123_-xyz4567890123456789012345678901")
        );
    }

    #[test]
    fn ignores_unrelated_or_empty_cookies() {
        assert_eq!(extract_session_cookie("other_cookie=12345; Path=/"), None);
        assert_eq!(
            extract_session_cookie("__Host-ft_session=; Path=/; Max-Age=0"),
            None
        );
    }

    #[test]
    fn extracts_from_multiple_set_cookie_headers() {
        let mut headers = HeaderMap::new();
        headers.append(SET_COOKIE, HeaderValue::from_static("theme=dark; Path=/"));
        headers.append(
            SET_COOKIE,
            HeaderValue::from_static("__Host-ft_session=tok_999; Path=/; HttpOnly; Secure"),
        );
        assert_eq!(
            extract_session_cookie_from_headers(&headers).as_deref(),
            Some("tok_999")
        );
    }

    #[test]
    fn normalizes_base_url() {
        assert_eq!(
            normalize_base_url("  https://tune-dev.arcinks.com/ ").unwrap(),
            "https://tune-dev.arcinks.com"
        );
        assert!(normalize_base_url("https://tune-dev.arcinks.com///").is_err());
        assert_eq!(
            normalize_base_url("https://tune-dev.arcinks.com:8443/").unwrap(),
            "https://tune-dev.arcinks.com:8443"
        );
        assert_eq!(
            normalize_base_url("http://localhost:3000/").unwrap(),
            "http://localhost:3000"
        );
        assert_eq!(
            normalize_base_url("http://127.0.0.1:8080").unwrap(),
            "http://127.0.0.1:8080"
        );
        assert_eq!(
            normalize_base_url("http://[::1]:8080/").unwrap(),
            "http://[::1]:8080"
        );
        assert!(normalize_base_url("http://example.com").is_err());
        assert!(normalize_base_url("https://example.com/subpath").is_err());
        assert!(normalize_base_url("https://example.com?foo=bar").is_err());
        assert!(normalize_base_url("https://example.com#frag").is_err());
        assert!(normalize_base_url("https://user:pass@example.com").is_err());
        assert!(normalize_base_url("https://user@example.com").is_err());
        assert!(normalize_base_url("ftp://example.com").is_err());
        assert!(normalize_base_url("   ").is_err());
    }

    #[test]
    fn stored_session_deserializes_legacy_json_without_cached_user() {
        let legacy = r#"{"baseUrl":"https://tune.example.com","sessionToken":"tok","accountId":"u1"}"#;
        let parsed: StoredSession = serde_json::from_str(legacy).unwrap();
        assert_eq!(parsed.base_url.as_deref(), Some("https://tune.example.com"));
        assert!(!parsed.must_change_password);
        assert!(parsed.cached_user.is_none());
    }

    #[test]
    fn disk_cover_cache_roundtrips_and_isolates_accounts() {
        let key_a = cover_disk_cache_key("https://a.example", Some("u1"), "/media/cover/1");
        let key_b = cover_disk_cache_key("https://a.example", Some("u2"), "/media/cover/1");
        let key_c = cover_disk_cache_key("https://b.example", Some("u1"), "/media/cover/1");
        assert_ne!(key_a, key_b);
        assert_ne!(key_a, key_c);

        let dir = std::env::temp_dir().join(format!("flaretune-cover-test-{}", std::process::id()));
        let _ = std::fs::remove_dir_all(&dir);
        let payload = b"\x89PNG\r\n\x1a\nfakebytes";
        assert!(write_disk_cover(&dir, &key_a, "image/png", payload).is_some());
        let loaded = read_disk_cover(&dir, &key_a).expect("should read back cached cover");
        assert_eq!(loaded.content_type, "image/png");
        assert_eq!(loaded.bytes, payload);
        assert!(read_disk_cover(&dir, &key_b).is_none());
        let _ = std::fs::remove_dir_all(&dir);
    }

    #[test]
    fn backoff_blocks_and_clamps_retry_after() {
        let dir = std::env::temp_dir().join(format!("flaretune-backoff-test-{}", std::process::id()));
        let state = ApiState::new(dir.clone(), dir.clone());
        let mut headers = HeaderMap::new();
        headers.insert(RETRY_AFTER, HeaderValue::from_static("5"));
        state.record_backoff("https://a.example", &headers, 429, None);
        assert!(state.check_backoff("https://a.example").is_err());
        assert!(state.check_backoff("https://other.example").is_ok());
        assert_eq!(parse_retry_after_secs(&headers), 5);
        headers.insert(RETRY_AFTER, HeaderValue::from_static("999"));
        assert_eq!(parse_retry_after_secs(&headers), BACKOFF_MAX_SECS);
        let _ = std::fs::remove_dir_all(&dir);
    }
}
