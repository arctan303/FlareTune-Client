use std::collections::HashSet;
use std::fs::{self, File};
use std::io::{Read, Write};
use std::path::{Component, Path, PathBuf};
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Mutex;
use std::time::{Duration, Instant};

use crc32fast::Hasher as Crc32Hasher;
use flate2::read::DeflateDecoder;
use futures_util::StreamExt;
use reqwest::header::LOCATION;
use reqwest::Url;
use serde::{Deserialize, Serialize};
use sha2::{Digest, Sha256};
use tauri::{AppHandle, Emitter, State};

use crate::models::IpcError;
use crate::storage::AppPaths;

const MIRROR_HOST: &str = "file.arcinks.com";
const GITHUB_ALLOWED_HOSTS: &[&str] = &[
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "github-releases.githubusercontent.com",
    "uploads.github.com",
];
const MAX_REDIRECT_HOPS: usize = 4;
const MAX_DOWNLOAD_BYTES: u64 = 512 * 1024 * 1024;
const MAX_UNCOMPRESSED_BYTES: u64 = 512 * 1024 * 1024;
const MAX_ZIP_ENTRIES: usize = 2048;
const PORTABLE_MARKER_FILES: &[&str] = &["portable", "portable.txt"];
const UNINSTALLER_FILES: &[&str] = &["uninstall.exe", "unins000.exe"];
const UPDATES_TEMP_SUBDIR: &str = "flaretune-updates";
const APP_EXE_NAME: &str = "flaretune-desktop.exe";

#[derive(Debug, Clone, Copy, PartialEq, Eq, Serialize, Deserialize)]
#[serde(rename_all = "lowercase")]
pub enum InstallKind {
    Installer,
    Portable,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdaterInfo {
    pub install_kind: InstallKind,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadUpdateRequest {
    pub version: String,
    pub kind: InstallKind,
    pub file_name: String,
    pub sha256: String,
    #[serde(default)]
    pub url: Option<String>,
    #[serde(default)]
    pub source_url: Option<String>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct DownloadUpdateResponse {
    pub version: String,
    pub kind: InstallKind,
    pub file_name: String,
    pub sha256: String,
    pub size: u64,
}

#[derive(Debug, Clone, Serialize)]
#[serde(rename_all = "camelCase")]
pub struct UpdateProgressEvent {
    pub stage: String,
    pub loaded: u64,
    pub total: Option<u64>,
}

#[derive(Debug, Clone)]
struct PreparedUpdate {
    version: String,
    kind: InstallKind,
    file_path: PathBuf,
    #[allow(dead_code)]
    sha256: String,
}

pub struct UpdaterState {
    busy: AtomicBool,
    prepared: Mutex<Option<PreparedUpdate>>,
}

impl UpdaterState {
    pub fn new() -> Self {
        Self {
            busy: AtomicBool::new(false),
            prepared: Mutex::new(None),
        }
    }
}

struct BusyGuard<'a>(&'a AtomicBool);

impl Drop for BusyGuard<'_> {
    fn drop(&mut self) {
        self.0.store(false, Ordering::Release);
    }
}

fn dir_contains_any_ci(dir: &Path, targets: &[&str]) -> bool {
    let Ok(entries) = fs::read_dir(dir) else {
        return false;
    };
    for entry in entries.flatten() {
        let name = entry.file_name();
        let lower = name.to_string_lossy().to_ascii_lowercase();
        if targets.iter().any(|t| lower == *t) {
            return true;
        }
    }
    false
}

fn normalized_path_lower(path: &Path) -> String {
    let canonical = fs::canonicalize(path).unwrap_or_else(|_| path.to_path_buf());
    canonical
        .to_string_lossy()
        .replace('/', "\\")
        .trim_end_matches('\\')
        .to_ascii_lowercase()
}

fn is_under_any_root(dir: &Path, roots: &[PathBuf]) -> bool {
    let dir_norm = normalized_path_lower(dir);
    for root in roots {
        let root_norm = normalized_path_lower(root);
        if root_norm.is_empty() {
            continue;
        }
        if dir_norm == root_norm || dir_norm.starts_with(&format!("{root_norm}\\")) {
            return true;
        }
    }
    false
}

fn standard_windows_install_roots() -> Vec<PathBuf> {
    let mut roots = Vec::new();
    for var in ["ProgramFiles", "ProgramFiles(x86)"] {
        if let Ok(val) = std::env::var(var) {
            if !val.trim().is_empty() {
                roots.push(PathBuf::from(val));
            }
        }
    }
    if let Ok(local_app_data) = std::env::var("LOCALAPPDATA") {
        if !local_app_data.trim().is_empty() {
            let base = PathBuf::from(local_app_data);
            roots.push(base.join("Programs"));
            roots.push(base.join("FlareTune"));
        }
    }
    roots
}

/// Pure, testable install kind detection for Windows.
/// - Explicit portable runtime (`storage_is_portable` or `portable`/`portable.txt` marker) -> Portable.
/// - Presence of NSIS uninstaller (`uninstall.exe` / `unins000.exe`) in exe_dir -> Installer.
/// - Running under a standard Windows install root (`Program Files`, `%LOCALAPPDATA%\Programs`, etc.) -> Installer.
/// - Otherwise (standalone unpacked folder) -> Portable.
pub fn detect_install_kind_for_dir(
    exe_dir: &Path,
    storage_is_portable: bool,
    install_roots: &[PathBuf],
) -> InstallKind {
    if storage_is_portable || dir_contains_any_ci(exe_dir, PORTABLE_MARKER_FILES) {
        return InstallKind::Portable;
    }
    if dir_contains_any_ci(exe_dir, UNINSTALLER_FILES) {
        return InstallKind::Installer;
    }
    if is_under_any_root(exe_dir, install_roots) {
        return InstallKind::Installer;
    }
    InstallKind::Portable
}

pub fn detect_current_install_kind(storage_is_portable: bool) -> InstallKind {
    let Ok(exe_path) = std::env::current_exe() else {
        return if storage_is_portable {
            InstallKind::Portable
        } else {
            InstallKind::Installer
        };
    };
    let Some(exe_dir) = exe_path.parent() else {
        return InstallKind::Installer;
    };
    let roots = standard_windows_install_roots();
    detect_install_kind_for_dir(exe_dir, storage_is_portable, &roots)
}

/// Validates and normalizes a 64-character hex SHA-256 string to lowercase.
pub fn validate_sha256_hex(raw: &str) -> Result<String, IpcError> {
    let trimmed = raw.trim();
    if trimmed.len() != 64 || !trimmed.bytes().all(|b| b.is_ascii_hexdigit()) {
        return Err(IpcError::new(
            "UPDATER_INVALID_SHA256",
            "Expected a 64-character hexadecimal SHA-256 digest",
        ));
    }
    Ok(trimmed.to_ascii_lowercase())
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum SourceTier {
    MirrorOnly,
    GithubTrusted,
}

fn validate_url_for_tier(url: &Url, tier: SourceTier) -> Result<(), IpcError> {
    if url.scheme() != "https" {
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            "Only HTTPS update URLs are allowed",
        ));
    }
    if !url.username().is_empty() || url.password().is_some() {
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            "Credentials in update URL are not allowed",
        ));
    }
    if url.port().is_some() {
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            "Non-standard ports in update URL are not allowed",
        ));
    }
    let Some(host) = url.host_str() else {
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            "Update URL missing host",
        ));
    };
    let host_lower = host.to_ascii_lowercase();
    let allowed = match tier {
        SourceTier::MirrorOnly => host_lower == MIRROR_HOST,
        SourceTier::GithubTrusted => GITHUB_ALLOWED_HOSTS.iter().any(|h| *h == host_lower),
    };
    if !allowed {
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            format!("Host '{host_lower}' is not in the update allowlist"),
        ));
    }
    Ok(())
}

fn parse_and_validate_url(raw: &str, tier: SourceTier) -> Result<Url, IpcError> {
    let url = Url::parse(raw.trim()).map_err(|_| {
        IpcError::new("UPDATER_UNTRUSTED_URL", "Invalid update download URL")
    })?;
    validate_url_for_tier(&url, tier)?;
    Ok(url)
}

fn build_updater_http_client() -> Result<reqwest::Client, IpcError> {
    reqwest::Client::builder()
        .cookie_store(false)
        .redirect(reqwest::redirect::Policy::none())
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(Duration::from_secs(60))
        .user_agent(format!("FlareTune-Desktop/{}", env!("CARGO_PKG_VERSION")))
        .build()
        .map_err(|err| IpcError::new("UPDATER_HTTP_INIT", err.to_string()))
}

fn updates_root_dir() -> PathBuf {
    std::env::temp_dir().join(UPDATES_TEMP_SUBDIR)
}

fn sanitize_version_segment(version: &str) -> Result<String, IpcError> {
    let trimmed = version.trim();
    if trimmed.is_empty()
        || trimmed.len() > 64
        || !trimmed
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-' || b == b'_')
    {
        return Err(IpcError::new("UPDATER_INVALID_REQUEST", "Invalid version string"));
    }
    Ok(trimmed.to_string())
}

fn sanitize_asset_filename(file_name: &str, kind: InstallKind) -> Result<String, IpcError> {
    let trimmed = file_name.trim();
    if trimmed.is_empty()
        || trimmed.len() > 160
        || trimmed.contains('/')
        || trimmed.contains('\\')
        || trimmed.contains("..")
        || trimmed.contains('\0')
        || !trimmed
            .bytes()
            .all(|b| b.is_ascii_alphanumeric() || b == b'.' || b == b'-' || b == b'_')
    {
        return Err(IpcError::new("UPDATER_INVALID_REQUEST", "Invalid asset file name"));
    }
    let lower = trimmed.to_ascii_lowercase();
    let valid_ext = match kind {
        InstallKind::Installer => lower.ends_with(".exe"),
        InstallKind::Portable => lower.ends_with(".zip"),
    };
    if !valid_ext {
        return Err(IpcError::new(
            "UPDATER_INVALID_REQUEST",
            "Asset file extension does not match install kind",
        ));
    }
    Ok(trimmed.to_string())
}

fn emit_progress(app: &AppHandle, stage: &str, loaded: u64, total: Option<u64>) {
    let _ = app.emit(
        "updater://progress",
        UpdateProgressEvent {
            stage: stage.to_string(),
            loaded,
            total,
        },
    );
}

async fn send_with_verified_redirects(
    client: &reqwest::Client,
    initial_url: Url,
    tier: SourceTier,
) -> Result<reqwest::Response, IpcError> {
    let mut current = initial_url;
    for hop in 0..=MAX_REDIRECT_HOPS {
        validate_url_for_tier(&current, tier)?;
        let resp = client
            .get(current.clone())
            .send()
            .await
            .map_err(|err| IpcError::new("UPDATER_DOWNLOAD_FAILED", err.to_string()))?;

        if resp.status().is_redirection() {
            if hop == MAX_REDIRECT_HOPS {
                return Err(IpcError::new(
                    "UPDATER_TOO_MANY_REDIRECTS",
                    "Exceeded maximum redirect hops during update download",
                ));
            }
            let loc = resp
                .headers()
                .get(LOCATION)
                .and_then(|v| v.to_str().ok())
                .ok_or_else(|| {
                    IpcError::new("UPDATER_DOWNLOAD_FAILED", "Redirect missing Location header")
                })?;
            let next = current.join(loc).map_err(|_| {
                IpcError::new("UPDATER_UNTRUSTED_URL", "Invalid redirect Location URL")
            })?;
            validate_url_for_tier(&next, tier)?;
            current = next;
            continue;
        }

        if !resp.status().is_success() {
            return Err(IpcError::with_status(
                "UPDATER_DOWNLOAD_FAILED",
                format!("HTTP {} while downloading update", resp.status().as_u16()),
                resp.status().as_u16(),
            ));
        }

        return Ok(resp);
    }

    Err(IpcError::new(
        "UPDATER_TOO_MANY_REDIRECTS",
        "Exceeded maximum redirect hops during update download",
    ))
}

async fn download_and_verify_single(
    app: &AppHandle,
    client: &reqwest::Client,
    url: Url,
    tier: SourceTier,
    dest_path: &Path,
    expected_sha256: &str,
) -> Result<u64, IpcError> {
    let part_path = dest_path.with_extension("part");
    let _ = fs::remove_file(&part_path);
    let _ = fs::remove_file(dest_path);

    let resp = send_with_verified_redirects(client, url, tier).await?;
    let total = resp.content_length();
    if let Some(len) = total {
        if len > MAX_DOWNLOAD_BYTES {
            return Err(IpcError::new(
                "UPDATER_DOWNLOAD_TOO_LARGE",
                "Update asset exceeds maximum allowed size",
            ));
        }
    }

    let mut file = File::create(&part_path)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
    let mut hasher = Sha256::new();
    let mut loaded: u64 = 0;
    let mut last_emit = Instant::now() - Duration::from_secs(1);
    let mut stream = resp.bytes_stream();

    while let Some(chunk_res) = stream.next().await {
        let chunk = match chunk_res {
            Ok(c) => c,
            Err(err) => {
                drop(file);
                let _ = fs::remove_file(&part_path);
                return Err(IpcError::new("UPDATER_DOWNLOAD_FAILED", err.to_string()));
            }
        };
        loaded = loaded.saturating_add(chunk.len() as u64);
        if loaded > MAX_DOWNLOAD_BYTES {
            drop(file);
            let _ = fs::remove_file(&part_path);
            return Err(IpcError::new(
                "UPDATER_DOWNLOAD_TOO_LARGE",
                "Update asset exceeds maximum allowed size",
            ));
        }
        if let Err(err) = file.write_all(&chunk) {
            drop(file);
            let _ = fs::remove_file(&part_path);
            return Err(IpcError::new("UPDATER_IO_ERROR", err.to_string()));
        }
        hasher.update(&chunk);

        if last_emit.elapsed() >= Duration::from_millis(80) {
            emit_progress(app, "downloading", loaded, total);
            last_emit = Instant::now();
        }
    }

    if let Err(err) = file.flush() {
        drop(file);
        let _ = fs::remove_file(&part_path);
        return Err(IpcError::new("UPDATER_IO_ERROR", err.to_string()));
    }
    drop(file);

    emit_progress(app, "verifying", loaded, total.or(Some(loaded)));

    let digest = hasher.finalize();
    let mut actual_hex = String::with_capacity(64);
    for byte in digest {
        use std::fmt::Write as _;
        let _ = write!(&mut actual_hex, "{byte:02x}");
    }

    if actual_hex != expected_sha256 {
        let _ = fs::remove_file(&part_path);
        return Err(IpcError::new(
            "UPDATER_SHA256_MISMATCH",
            "Downloaded update failed SHA-256 verification",
        ));
    }

    fs::rename(&part_path, dest_path).map_err(|err| {
        let _ = fs::remove_file(&part_path);
        IpcError::new("UPDATER_IO_ERROR", err.to_string())
    })?;

    Ok(loaded)
}

/// Strips the Windows extended-length verbatim prefix (`\\?\` or `\\?\UNC\`)
/// so canonicalized paths can be safely passed to external processes such as
/// `powershell.exe`, NSIS installers, and `explorer.exe /select,`.
pub fn strip_verbatim_prefix(path: &Path) -> PathBuf {
    let raw = path.to_string_lossy();
    if let Some(rest) = raw
        .strip_prefix(r"\\?\UNC\")
        .or_else(|| raw.strip_prefix(r"\\?\unc\"))
    {
        return PathBuf::from(format!(r"\\{rest}"));
    }
    if let Some(rest) = raw.strip_prefix(r"\\?\") {
        return PathBuf::from(rest);
    }
    path.to_path_buf()
}

fn ensure_path_inside_root(path: &Path, root: &Path) -> Result<PathBuf, IpcError> {
    let canon_root = fs::canonicalize(root)
        .map_err(|err| IpcError::new("UPDATER_PATH_INVALID", err.to_string()))?;
    let canon_path = fs::canonicalize(path)
        .map_err(|err| IpcError::new("UPDATER_PATH_INVALID", err.to_string()))?;
    if !canon_path.starts_with(&canon_root) {
        return Err(IpcError::new(
            "UPDATER_PATH_INVALID",
            "Target path escaped controlled update directory",
        ));
    }
    Ok(strip_verbatim_prefix(&canon_path))
}

/// Validates a single ZIP entry path against Zip Slip, absolute paths, drive letters, and NULs.
pub fn validate_zip_entry_relative_path(raw_name: &str) -> Result<PathBuf, IpcError> {
    if raw_name.is_empty() || raw_name.contains('\0') {
        return Err(IpcError::new("UPDATER_ZIP_INVALID", "Invalid empty or NUL zip entry"));
    }
    let normalized = raw_name.replace('\\', "/");
    if normalized.starts_with('/') || normalized.starts_with("//") {
        return Err(IpcError::new(
            "UPDATER_ZIP_SLIP",
            format!("Absolute zip entry rejected: {raw_name}"),
        ));
    }
    // Reject Windows drive letters like "C:foo" or "C:/foo"
    let bytes = normalized.as_bytes();
    if bytes.len() >= 2 && bytes[0].is_ascii_alphabetic() && bytes[1] == b':' {
        return Err(IpcError::new(
            "UPDATER_ZIP_SLIP",
            format!("Drive-prefixed zip entry rejected: {raw_name}"),
        ));
    }

    let mut clean = PathBuf::new();
    for segment in normalized.split('/') {
        if segment.is_empty() || segment == "." {
            continue;
        }
        if segment == ".." {
            return Err(IpcError::new(
                "UPDATER_ZIP_SLIP",
                format!("Parent traversal zip entry rejected: {raw_name}"),
            ));
        }
        if segment.contains(':') {
            return Err(IpcError::new(
                "UPDATER_ZIP_SLIP",
                format!("Colon in zip entry segment rejected: {raw_name}"),
            ));
        }
        clean.push(segment);
    }

    for comp in clean.components() {
        match comp {
            Component::Normal(_) => {}
            _ => {
                return Err(IpcError::new(
                    "UPDATER_ZIP_SLIP",
                    format!("Unsafe zip path component rejected: {raw_name}"),
                ));
            }
        }
    }

    Ok(clean)
}

fn read_u16_le(buf: &[u8], off: usize) -> Result<u16, IpcError> {
    let slice = buf
        .get(off..off + 2)
        .ok_or_else(|| IpcError::new("UPDATER_ZIP_INVALID", "Unexpected EOF in zip header"))?;
    Ok(u16::from_le_bytes([slice[0], slice[1]]))
}

fn read_u32_le(buf: &[u8], off: usize) -> Result<u32, IpcError> {
    let slice = buf
        .get(off..off + 4)
        .ok_or_else(|| IpcError::new("UPDATER_ZIP_INVALID", "Unexpected EOF in zip header"))?;
    Ok(u32::from_le_bytes([slice[0], slice[1], slice[2], slice[3]]))
}

/// Pure-Rust safe ZIP extractor using `flate2` + `crc32fast` (zero extra crates).
/// Enforces:
/// - Rejects Zip Slip (`..`, absolute paths, drive letters, colons, NULs)
/// - Rejects symlinks (Unix S_IFLNK and Windows reparse points)
/// - Verifies CRC-32 for every file entry
/// - Enforces entry count and total uncompressed size caps
/// - Verifies canonical extracted paths stay strictly inside `dest_dir`
pub fn extract_zip_safely(zip_path: &Path, dest_dir: &Path) -> Result<(), IpcError> {
    let data = fs::read(zip_path)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
    if data.len() < 22 {
        return Err(IpcError::new("UPDATER_ZIP_INVALID", "Archive is too small to be a valid ZIP"));
    }

    // Locate End of Central Directory (EOCD) signature 0x06054b50 from the tail.
    let search_start = data.len().saturating_sub(22 + 65_535);
    let mut eocd_pos = None;
    let mut i = data.len() - 22;
    loop {
        if data[i..i + 4] == [0x50, 0x4b, 0x05, 0x06] {
            let comment_len = u16::from_le_bytes([data[i + 20], data[i + 21]]) as usize;
            if i + 22 + comment_len == data.len() {
                eocd_pos = Some(i);
                break;
            }
        }
        if i == search_start {
            break;
        }
        i -= 1;
    }

    let eocd = eocd_pos
        .ok_or_else(|| IpcError::new("UPDATER_ZIP_INVALID", "ZIP EOCD record not found"))?;
    let total_entries = read_u16_le(&data, eocd + 10)? as usize;
    let cd_size = read_u32_le(&data, eocd + 12)? as usize;
    let cd_offset = read_u32_le(&data, eocd + 16)? as usize;

    if total_entries == 0 || total_entries > MAX_ZIP_ENTRIES {
        return Err(IpcError::new(
            "UPDATER_ZIP_INVALID",
            "ZIP entry count is empty or exceeds safety limit",
        ));
    }
    if cd_offset.saturating_add(cd_size) > data.len() {
        return Err(IpcError::new(
            "UPDATER_ZIP_INVALID",
            "ZIP central directory bounds are invalid",
        ));
    }

    if dest_dir.exists() {
        let _ = fs::remove_dir_all(dest_dir);
    }
    fs::create_dir_all(dest_dir)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
    let canon_dest = fs::canonicalize(dest_dir)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;

    let mut pos = cd_offset;
    let cd_end = cd_offset + cd_size;
    let mut total_written: u64 = 0;
    let mut seen_paths: HashSet<PathBuf> = HashSet::new();

    for _ in 0..total_entries {
        if pos + 46 > cd_end || data[pos..pos + 4] != [0x50, 0x4b, 0x01, 0x02] {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                "Invalid ZIP central directory entry header",
            ));
        }
        let version_made_by = read_u16_le(&data, pos + 4)?;
        let flags = read_u16_le(&data, pos + 8)?;
        let method = read_u16_le(&data, pos + 10)?;
        let expected_crc = read_u32_le(&data, pos + 16)?;
        let comp_size = read_u32_le(&data, pos + 20)? as usize;
        let uncomp_size = read_u32_le(&data, pos + 24)? as u64;
        let name_len = read_u16_le(&data, pos + 28)? as usize;
        let extra_len = read_u16_le(&data, pos + 30)? as usize;
        let comment_len = read_u16_le(&data, pos + 32)? as usize;
        let external_attr = read_u32_le(&data, pos + 38)?;
        let local_header_offset = read_u32_le(&data, pos + 42)? as usize;

        if flags & 0x0001 != 0 {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                "Encrypted ZIP entries are not supported",
            ));
        }

        let name_start = pos + 46;
        let name_end = name_start + name_len;
        if name_end > cd_end {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                "ZIP entry filename out of bounds",
            ));
        }
        let raw_name = std::str::from_utf8(&data[name_start..name_end])
            .map_err(|_| IpcError::new("UPDATER_ZIP_INVALID", "Non-UTF8 ZIP entry name"))?;

        // Reject Unix symlinks (S_IFLNK = 0o120000) and Windows reparse points (0x0400).
        let host_os = version_made_by >> 8;
        let unix_mode = (external_attr >> 16) & 0o170000;
        if unix_mode == 0o120000 || (matches!(host_os, 0 | 10 | 14) && (external_attr & 0x0400) != 0) {
            return Err(IpcError::new(
                "UPDATER_ZIP_SLIP",
                format!("Symlink zip entry rejected: {raw_name}"),
            ));
        }

        let is_dir = raw_name.ends_with('/') || raw_name.ends_with('\\');
        let rel_path = validate_zip_entry_relative_path(raw_name)?;

        pos = name_end
            .saturating_add(extra_len)
            .saturating_add(comment_len);

        if rel_path.as_os_str().is_empty() {
            continue;
        }

        let out_path = canon_dest.join(&rel_path);
        if is_dir {
            fs::create_dir_all(&out_path)
                .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
            let canon_out = fs::canonicalize(&out_path)
                .map_err(|err| IpcError::new("UPDATER_ZIP_SLIP", err.to_string()))?;
            if !canon_out.starts_with(&canon_dest) {
                return Err(IpcError::new(
                    "UPDATER_ZIP_SLIP",
                    "Extracted directory escaped destination root",
                ));
            }
            continue;
        }

        if !seen_paths.insert(rel_path.clone()) {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                format!("Duplicate zip entry rejected: {raw_name}"),
            ));
        }

        if local_header_offset + 30 > data.len()
            || data[local_header_offset..local_header_offset + 4] != [0x50, 0x4b, 0x03, 0x04]
        {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                "Invalid ZIP local file header",
            ));
        }
        let local_name_len = read_u16_le(&data, local_header_offset + 26)? as usize;
        let local_extra_len = read_u16_le(&data, local_header_offset + 28)? as usize;
        let data_start = local_header_offset + 30 + local_name_len + local_extra_len;
        let data_end = data_start.saturating_add(comp_size);
        if data_end > data.len() {
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                "ZIP entry payload out of bounds",
            ));
        }

        if let Some(parent) = out_path.parent() {
            fs::create_dir_all(parent)
                .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
            let canon_parent = fs::canonicalize(parent)
                .map_err(|err| IpcError::new("UPDATER_ZIP_SLIP", err.to_string()))?;
            if !canon_parent.starts_with(&canon_dest) {
                return Err(IpcError::new(
                    "UPDATER_ZIP_SLIP",
                    "Extracted file parent escaped destination root",
                ));
            }
        }

        let compressed_slice = &data[data_start..data_end];
        let mut out_file = File::create(&out_path)
            .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
        let mut crc = Crc32Hasher::new();
        let mut entry_written: u64 = 0;

        match method {
            0 => {
                if comp_size as u64 != uncomp_size {
                    return Err(IpcError::new(
                        "UPDATER_ZIP_INVALID",
                        "Stored zip entry size mismatch",
                    ));
                }
                total_written = total_written.saturating_add(comp_size as u64);
                if total_written > MAX_UNCOMPRESSED_BYTES {
                    return Err(IpcError::new(
                        "UPDATER_ZIP_INVALID",
                        "Uncompressed archive exceeds safety limit",
                    ));
                }
                out_file
                    .write_all(compressed_slice)
                    .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
                crc.update(compressed_slice);
                entry_written = comp_size as u64;
            }
            8 => {
                let mut decoder = DeflateDecoder::new(compressed_slice);
                let mut buf = [0u8; 32 * 1024];
                loop {
                    let n = decoder
                        .read(&mut buf)
                        .map_err(|err| IpcError::new("UPDATER_ZIP_INVALID", err.to_string()))?;
                    if n == 0 {
                        break;
                    }
                    entry_written = entry_written.saturating_add(n as u64);
                    total_written = total_written.saturating_add(n as u64);
                    if total_written > MAX_UNCOMPRESSED_BYTES || entry_written > uncomp_size {
                        return Err(IpcError::new(
                            "UPDATER_ZIP_INVALID",
                            "Decompressed zip entry exceeded declared or maximum size",
                        ));
                    }
                    out_file
                        .write_all(&buf[..n])
                        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
                    crc.update(&buf[..n]);
                }
            }
            _ => {
                return Err(IpcError::new(
                    "UPDATER_ZIP_INVALID",
                    format!("Unsupported ZIP compression method: {method}"),
                ));
            }
        }

        out_file
            .flush()
            .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
        drop(out_file);

        if entry_written != uncomp_size || crc.finalize() != expected_crc {
            let _ = fs::remove_file(&out_path);
            return Err(IpcError::new(
                "UPDATER_ZIP_INVALID",
                format!("ZIP CRC or size verification failed for {raw_name}"),
            ));
        }

        let canon_out = fs::canonicalize(&out_path)
            .map_err(|err| IpcError::new("UPDATER_ZIP_SLIP", err.to_string()))?;
        if !canon_out.starts_with(&canon_dest) {
            let _ = fs::remove_file(&out_path);
            return Err(IpcError::new(
                "UPDATER_ZIP_SLIP",
                "Extracted file escaped destination root",
            ));
        }
    }

    Ok(())
}

/// Finds the extracted root folder containing the target executable (either `staging_dir`
/// directly or a single wrapper folder inside `staging_dir`).
pub fn resolve_extracted_payload_dir(staging_dir: &Path, exe_name: &str) -> Result<PathBuf, IpcError> {
    if dir_contains_any_ci(staging_dir, &[&exe_name.to_ascii_lowercase()]) {
        return Ok(staging_dir.to_path_buf());
    }
    let mut subdirs = Vec::new();
    let entries = fs::read_dir(staging_dir)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
    for entry in entries.flatten() {
        let path = entry.path();
        if path.is_dir() {
            subdirs.push(path);
        }
    }
    if subdirs.len() == 1 && dir_contains_any_ci(&subdirs[0], &[&exe_name.to_ascii_lowercase()]) {
        return Ok(subdirs.remove(0));
    }
    Err(IpcError::new(
        "UPDATER_PAYLOAD_INVALID",
        format!("Extracted archive does not contain {exe_name}"),
    ))
}

/// Static PowerShell script for portable self-replacement.
/// All runtime values are passed via typed `param(...)` CLI arguments (no string interpolation).
const PORTABLE_APPLY_SCRIPT: &str = r#"param(
  [Parameter(Mandatory=$true)][int]$TargetPid,
  [Parameter(Mandatory=$true)][string]$AppDir,
  [Parameter(Mandatory=$true)][string]$PayloadDir,
  [Parameter(Mandatory=$true)][string]$ExeName,
  [Parameter(Mandatory=$true)][string]$ZipPath,
  [Parameter(Mandatory=$true)][string]$StagingDir
)

$ErrorActionPreference = 'Stop'

function Open-FallbackFolder {
  try {
    if (Test-Path -LiteralPath $ZipPath) {
      Start-Process -FilePath 'explorer.exe' -ArgumentList @("/select,`"$ZipPath`"")
    } elseif (Test-Path -LiteralPath $AppDir) {
      Start-Process -FilePath 'explorer.exe' -ArgumentList @($AppDir)
    }
  } catch {}
}

# Wait for the running FlareTune process to exit (up to 30 seconds).
$exited = $false
for ($i = 0; $i -lt 120; $i++) {
  if (-not (Get-Process -Id $TargetPid -ErrorAction SilentlyContinue)) {
    $exited = $true
    break
  }
  Start-Sleep -Milliseconds 250
}
if (-not $exited) {
  Open-FallbackFolder
  exit 1
}

Start-Sleep -Milliseconds 300

$backedUp = New-Object System.Collections.Generic.List[object]
$createdNew = New-Object System.Collections.Generic.List[string]

try {
  $payloadRoot = (Get-Item -LiteralPath $PayloadDir).FullName.TrimEnd('\')
  $files = Get-ChildItem -LiteralPath $payloadRoot -Recurse -File
  if ($files.Count -eq 0) {
    throw 'Empty update payload'
  }

  # Phase 1: back up existing destination files as .bak
  foreach ($f in $files) {
    $rel = $f.FullName.Substring($payloadRoot.Length + 1)
    if ($rel -match '^(?i)data(\\|/|$)') {
      continue
    }
    $dest = Join-Path $AppDir $rel
    if (Test-Path -LiteralPath $dest) {
      $bak = "$dest.bak"
      if (Test-Path -LiteralPath $bak) {
        Remove-Item -LiteralPath $bak -Force
      }
      Move-Item -LiteralPath $dest -Destination $bak -Force
      $backedUp.Add([PSCustomObject]@{ Dest = $dest; Bak = $bak })
    }
  }

  # Phase 2: copy new payload files into place
  foreach ($f in $files) {
    $rel = $f.FullName.Substring($payloadRoot.Length + 1)
    if ($rel -match '^(?i)data(\\|/|$)') {
      continue
    }
    $dest = Join-Path $AppDir $rel
    $destParent = Split-Path -Parent $dest
    if (-not (Test-Path -LiteralPath $destParent)) {
      New-Item -ItemType Directory -Path $destParent -Force | Out-Null
    }
    Copy-Item -LiteralPath $f.FullName -Destination $dest -Force
    $createdNew.Add($dest)
  }
} catch {
  # Rollback any newly copied files and restore every .bak file
  foreach ($path in $createdNew) {
    try {
      if (Test-Path -LiteralPath $path) {
        Remove-Item -LiteralPath $path -Force
      }
    } catch {}
  }
  foreach ($item in $backedUp) {
    try {
      if (Test-Path -LiteralPath $item.Bak) {
        Move-Item -LiteralPath $item.Bak -Destination $item.Dest -Force
      }
    } catch {}
  }
  Open-FallbackFolder
  exit 2
}

# Success: remove .bak files, relaunch updated exe, and clean up staging dir
foreach ($item in $backedUp) {
  try {
    if (Test-Path -LiteralPath $item.Bak) {
      Remove-Item -LiteralPath $item.Bak -Force
    }
  } catch {}
}

$newExe = Join-Path $AppDir $ExeName
try {
  Start-Process -FilePath $newExe -WorkingDirectory $AppDir
} catch {
  Open-FallbackFolder
  exit 3
}

try {
  if (Test-Path -LiteralPath $StagingDir) {
    Remove-Item -LiteralPath $StagingDir -Recurse -Force
  }
} catch {}
exit 0
"#;

fn open_explorer_select(path: &Path) {
    #[cfg(target_os = "windows")]
    {
        let clean = strip_verbatim_prefix(path);
        let _ = std::process::Command::new("explorer.exe")
            .arg(format!("/select,{}", clean.display()))
            .spawn();
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = path;
    }
}

#[tauri::command]
pub fn updater_get_info(paths: State<'_, AppPaths>) -> UpdaterInfo {
    UpdaterInfo {
        install_kind: detect_current_install_kind(paths.is_portable),
    }
}

#[tauri::command]
pub async fn updater_download_update(
    app: AppHandle,
    state: State<'_, UpdaterState>,
    request: DownloadUpdateRequest,
) -> Result<DownloadUpdateResponse, IpcError> {
    if state
        .busy
        .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
        .is_err()
    {
        return Err(IpcError::new(
            "UPDATER_BUSY",
            "An update download or installation is already in progress",
        ));
    }
    let _guard = BusyGuard(&state.busy);

    let expected_sha256 = validate_sha256_hex(&request.sha256)?;
    let version = sanitize_version_segment(&request.version)?;
    let file_name = sanitize_asset_filename(&request.file_name, request.kind)?;

    let mut candidates: Vec<(Url, SourceTier)> = Vec::new();
    if let Some(raw_url) = request.url.as_deref().map(str::trim).filter(|s| !s.is_empty()) {
        if let Ok(parsed) = parse_and_validate_url(raw_url, SourceTier::MirrorOnly) {
            candidates.push((parsed, SourceTier::MirrorOnly));
        }
    }
    if let Some(raw_src) = request
        .source_url
        .as_deref()
        .map(str::trim)
        .filter(|s| !s.is_empty())
    {
        if let Ok(parsed) = parse_and_validate_url(raw_src, SourceTier::GithubTrusted) {
            candidates.push((parsed, SourceTier::GithubTrusted));
        }
    }

    if candidates.is_empty() {
        emit_progress(&app, "failed", 0, None);
        return Err(IpcError::new(
            "UPDATER_UNTRUSTED_URL",
            "No trusted update download URL available",
        ));
    }

    let root = updates_root_dir();
    let version_dir = root.join(&version);
    fs::create_dir_all(&version_dir)
        .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
    let dest_path = version_dir.join(&file_name);

    let client = build_updater_http_client()?;
    emit_progress(&app, "downloading", 0, None);

    let mut last_err = IpcError::new("UPDATER_DOWNLOAD_FAILED", "Update download failed");
    let mut downloaded_size: Option<u64> = None;

    for (url, tier) in candidates {
        match download_and_verify_single(&app, &client, url, tier, &dest_path, &expected_sha256)
            .await
        {
            Ok(size) => {
                downloaded_size = Some(size);
                break;
            }
            Err(err) => {
                last_err = err;
            }
        }
    }

    let Some(size) = downloaded_size else {
        emit_progress(&app, "failed", 0, None);
        return Err(last_err);
    };

    let canon_dest = ensure_path_inside_root(&dest_path, &root)?;
    {
        let mut guard = state.prepared.lock().unwrap_or_else(|e| e.into_inner());
        *guard = Some(PreparedUpdate {
            version: version.clone(),
            kind: request.kind,
            file_path: canon_dest,
            sha256: expected_sha256.clone(),
        });
    }

    emit_progress(&app, "ready", size, Some(size));

    Ok(DownloadUpdateResponse {
        version,
        kind: request.kind,
        file_name,
        sha256: expected_sha256,
        size,
    })
}

#[tauri::command]
pub async fn updater_install_update(
    app: AppHandle,
    state: State<'_, UpdaterState>,
) -> Result<(), IpcError> {
    if state
        .busy
        .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
        .is_err()
    {
        return Err(IpcError::new(
            "UPDATER_BUSY",
            "An update download or installation is already in progress",
        ));
    }
    let _guard = BusyGuard(&state.busy);

    let prepared = {
        let guard = state.prepared.lock().unwrap_or_else(|e| e.into_inner());
        guard.clone()
    }
    .ok_or_else(|| IpcError::new("UPDATER_NOT_READY", "No verified update package is ready"))?;

    let root = updates_root_dir();
    let verified_path = ensure_path_inside_root(&prepared.file_path, &root)?;
    if !verified_path.is_file() {
        return Err(IpcError::new(
            "UPDATER_NOT_READY",
            "Downloaded update file no longer exists",
        ));
    }

    match prepared.kind {
        InstallKind::Installer => {
            let ext_ok = verified_path
                .extension()
                .and_then(|e| e.to_str())
                .map(|e| e.eq_ignore_ascii_case("exe"))
                .unwrap_or(false);
            if !ext_ok {
                return Err(IpcError::new(
                    "UPDATER_INVALID_REQUEST",
                    "Prepared installer package must be an .exe file",
                ));
            }
            emit_progress(&app, "installing", 0, None);
            match std::process::Command::new(&verified_path).spawn() {
                Ok(_) => {
                    crate::quit_app(&app);
                    Ok(())
                }
                Err(err) => {
                    open_explorer_select(&verified_path);
                    emit_progress(&app, "failed", 0, None);
                    Err(IpcError::new("UPDATER_LAUNCH_FAILED", err.to_string()))
                }
            }
        }
        InstallKind::Portable => {
            emit_progress(&app, "extracting", 0, None);
            let version_dir = verified_path
                .parent()
                .ok_or_else(|| IpcError::new("UPDATER_PATH_INVALID", "Invalid update directory"))?;
            let staging_dir = version_dir.join("staging");
            let zip_for_extract = verified_path.clone();
            let staging_for_extract = staging_dir.clone();

            let extract_res = tauri::async_runtime::spawn_blocking(move || {
                extract_zip_safely(&zip_for_extract, &staging_for_extract)?;
                resolve_extracted_payload_dir(&staging_for_extract, APP_EXE_NAME)
            })
            .await
            .map_err(|err| IpcError::new("UPDATER_EXTRACT_FAILED", err.to_string()))?;

            let payload_dir = match extract_res {
                Ok(dir) => dir,
                Err(err) => {
                    open_explorer_select(&verified_path);
                    emit_progress(&app, "failed", 0, None);
                    return Err(err);
                }
            };

            let current_exe = std::env::current_exe()
                .map_err(|err| IpcError::new("UPDATER_PATH_INVALID", err.to_string()))?;
            let app_dir = strip_verbatim_prefix(
                current_exe
                    .parent()
                    .ok_or_else(|| IpcError::new("UPDATER_PATH_INVALID", "Cannot resolve app directory"))?,
            );
            let exe_name = current_exe
                .file_name()
                .and_then(|n| n.to_str())
                .unwrap_or(APP_EXE_NAME);

            let script_path = version_dir.join(format!("apply-update-{}.ps1", prepared.version));
            fs::write(&script_path, PORTABLE_APPLY_SCRIPT)
                .map_err(|err| IpcError::new("UPDATER_IO_ERROR", err.to_string()))?;
            let verified_script = ensure_path_inside_root(&script_path, &root)?;
            let clean_payload_dir = strip_verbatim_prefix(&payload_dir);
            let clean_staging_dir = strip_verbatim_prefix(&staging_dir);

            emit_progress(&app, "installing", 0, None);

            let mut cmd = std::process::Command::new("powershell.exe");
            cmd.args([
                "-NoProfile",
                "-NonInteractive",
                "-ExecutionPolicy",
                "Bypass",
                "-WindowStyle",
                "Hidden",
                "-File",
            ])
            .arg(&verified_script)
            .arg("-TargetPid")
            .arg(std::process::id().to_string())
            .arg("-AppDir")
            .arg(&app_dir)
            .arg("-PayloadDir")
            .arg(&clean_payload_dir)
            .arg("-ExeName")
            .arg(exe_name)
            .arg("-ZipPath")
            .arg(&verified_path)
            .arg("-StagingDir")
            .arg(&clean_staging_dir);

            #[cfg(target_os = "windows")]
            {
                use std::os::windows::process::CommandExt;
                const CREATE_NO_WINDOW: u32 = 0x0800_0000;
                cmd.creation_flags(CREATE_NO_WINDOW);
            }

            match cmd.spawn() {
                Ok(_) => {
                    crate::quit_app(&app);
                    Ok(())
                }
                Err(err) => {
                    open_explorer_select(&verified_path);
                    emit_progress(&app, "failed", 0, None);
                    Err(IpcError::new("UPDATER_LAUNCH_FAILED", err.to_string()))
                }
            }
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use flate2::write::DeflateEncoder;
    use flate2::Compression;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn make_temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("flaretune_updater_test_{tag}_{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    fn build_test_zip(entries: &[(&str, &[u8], u16, u32)]) -> Vec<u8> {
        let mut out = Vec::new();
        let mut central = Vec::new();
        for (name, content, method, external_attr) in entries {
            let local_offset = out.len() as u32;
            let mut crc = Crc32Hasher::new();
            crc.update(content);
            let crc32 = crc.finalize();

            let payload: Vec<u8> = match *method {
                0 => content.to_vec(),
                8 => {
                    let mut enc = DeflateEncoder::new(Vec::new(), Compression::default());
                    enc.write_all(content).unwrap();
                    enc.finish().unwrap()
                }
                _ => panic!("unsupported test method"),
            };

            // Local file header
            out.extend_from_slice(&[0x50, 0x4b, 0x03, 0x04]);
            out.extend_from_slice(&20u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&method.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(&crc32.to_le_bytes());
            out.extend_from_slice(&(payload.len() as u32).to_le_bytes());
            out.extend_from_slice(&(content.len() as u32).to_le_bytes());
            out.extend_from_slice(&(name.len() as u16).to_le_bytes());
            out.extend_from_slice(&0u16.to_le_bytes());
            out.extend_from_slice(name.as_bytes());
            out.extend_from_slice(&payload);

            // Central directory header
            central.extend_from_slice(&[0x50, 0x4b, 0x01, 0x02]);
            central.extend_from_slice(&((3u16 << 8) | 20u16).to_le_bytes()); // Unix
            central.extend_from_slice(&20u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&method.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&crc32.to_le_bytes());
            central.extend_from_slice(&(payload.len() as u32).to_le_bytes());
            central.extend_from_slice(&(content.len() as u32).to_le_bytes());
            central.extend_from_slice(&(name.len() as u16).to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&0u16.to_le_bytes());
            central.extend_from_slice(&external_attr.to_le_bytes());
            central.extend_from_slice(&local_offset.to_le_bytes());
            central.extend_from_slice(name.as_bytes());
        }

        let cd_offset = out.len() as u32;
        let cd_size = central.len() as u32;
        out.extend_from_slice(&central);

        // EOCD
        out.extend_from_slice(&[0x50, 0x4b, 0x05, 0x06]);
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&(entries.len() as u16).to_le_bytes());
        out.extend_from_slice(&cd_size.to_le_bytes());
        out.extend_from_slice(&cd_offset.to_le_bytes());
        out.extend_from_slice(&0u16.to_le_bytes());
        out
    }

    #[test]
    fn strip_verbatim_prefix_handles_drive_unc_and_regular_paths() {
        assert_eq!(
            strip_verbatim_prefix(Path::new(r"\\?\C:\Users\demo\Temp\update.exe")),
            PathBuf::from(r"C:\Users\demo\Temp\update.exe")
        );
        assert_eq!(
            strip_verbatim_prefix(Path::new(r"\\?\UNC\server\share\update.zip")),
            PathBuf::from(r"\\server\share\update.zip")
        );
        assert_eq!(
            strip_verbatim_prefix(Path::new(r"C:\Program Files\FlareTune")),
            PathBuf::from(r"C:\Program Files\FlareTune")
        );
    }

    #[test]
    fn install_kind_detects_installer_and_portable_reliably() {
        let dir_inst = make_temp_dir("installer");
        fs::write(dir_inst.join("uninstall.exe"), b"nsis").unwrap();
        assert_eq!(
            detect_install_kind_for_dir(&dir_inst, false, &[]),
            InstallKind::Installer
        );

        let dir_port_marker = make_temp_dir("portable_marker");
        fs::write(dir_port_marker.join("portable.txt"), b"").unwrap();
        assert_eq!(
            detect_install_kind_for_dir(&dir_port_marker, false, &[dir_port_marker.clone()]),
            InstallKind::Portable
        );

        let dir_port_storage = make_temp_dir("portable_storage");
        assert_eq!(
            detect_install_kind_for_dir(&dir_port_storage, true, &[dir_port_storage.clone()]),
            InstallKind::Portable
        );

        let dir_under_root = make_temp_dir("program_files");
        let app_sub = dir_under_root.join("FlareTune");
        fs::create_dir_all(&app_sub).unwrap();
        assert_eq!(
            detect_install_kind_for_dir(&app_sub, false, &[dir_under_root.clone()]),
            InstallKind::Installer
        );

        let dir_standalone = make_temp_dir("standalone");
        assert_eq!(
            detect_install_kind_for_dir(&dir_standalone, false, &[]),
            InstallKind::Portable
        );

        let _ = fs::remove_dir_all(&dir_inst);
        let _ = fs::remove_dir_all(&dir_port_marker);
        let _ = fs::remove_dir_all(&dir_port_storage);
        let _ = fs::remove_dir_all(&dir_under_root);
        let _ = fs::remove_dir_all(&dir_standalone);
    }

    #[test]
    fn sha256_validation_accepts_64_hex_and_rejects_invalid() {
        let upper = "A".repeat(64);
        assert_eq!(validate_sha256_hex(&upper).unwrap(), "a".repeat(64));
        assert!(validate_sha256_hex("").is_err());
        assert!(validate_sha256_hex(&"a".repeat(63)).is_err());
        assert!(validate_sha256_hex(&"g".repeat(64)).is_err());
    }

    #[test]
    fn url_allowlist_enforces_https_and_trusted_hosts() {
        assert!(parse_and_validate_url(
            "https://file.arcinks.com/flaretune/client/windows-v1.1.3/setup.exe",
            SourceTier::MirrorOnly
        )
        .is_ok());
        assert!(parse_and_validate_url(
            "http://file.arcinks.com/flaretune/client/windows-v1.1.3/setup.exe",
            SourceTier::MirrorOnly
        )
        .is_err());
        assert!(parse_and_validate_url(
            "https://evil.example.com/setup.exe",
            SourceTier::MirrorOnly
        )
        .is_err());
        assert!(parse_and_validate_url(
            "https://github.com/arctan303/FlareTune-Client/releases/download/windows-v1.1.3/setup.exe",
            SourceTier::GithubTrusted
        )
        .is_ok());
        assert!(parse_and_validate_url(
            "https://objects.githubusercontent.com/some/asset",
            SourceTier::GithubTrusted
        )
        .is_ok());
        assert!(parse_and_validate_url(
            "https://github.com:8443/arctan303/FlareTune-Client/releases",
            SourceTier::GithubTrusted
        )
        .is_err());
        assert!(parse_and_validate_url(
            "https://user:pass@github.com/arctan303/FlareTune-Client",
            SourceTier::GithubTrusted
        )
        .is_err());
    }

    #[test]
    fn zip_extraction_succeeds_for_stored_and_deflate_and_blocks_zip_slip_and_symlinks() {
        let dir = make_temp_dir("zip_ok");
        let zip_path = dir.join("update.zip");
        let staging = dir.join("staging");

        let zip_bytes = build_test_zip(&[
            ("FlareTune/flaretune-desktop.exe", b"MZ-fake-binary", 8, 0),
            ("FlareTune/portable.txt", b"portable", 0, 0),
        ]);
        fs::write(&zip_path, zip_bytes).unwrap();

        extract_zip_safely(&zip_path, &staging).unwrap();
        let payload = resolve_extracted_payload_dir(&staging, APP_EXE_NAME).unwrap();
        assert_eq!(
            fs::read(payload.join(APP_EXE_NAME)).unwrap(),
            b"MZ-fake-binary"
        );
        assert_eq!(fs::read(payload.join("portable.txt")).unwrap(), b"portable");

        // Zip Slip: parent traversal
        let slip_zip = dir.join("slip.zip");
        fs::write(
            &slip_zip,
            build_test_zip(&[("../evil.exe", b"bad", 0, 0)]),
        )
        .unwrap();
        assert!(extract_zip_safely(&slip_zip, &dir.join("s1")).is_err());

        // Zip Slip: drive letter
        let drive_zip = dir.join("drive.zip");
        fs::write(
            &drive_zip,
            build_test_zip(&[("C:/Windows/evil.exe", b"bad", 0, 0)]),
        )
        .unwrap();
        assert!(extract_zip_safely(&drive_zip, &dir.join("s2")).is_err());

        // Zip Slip: absolute path
        let abs_zip = dir.join("abs.zip");
        fs::write(
            &abs_zip,
            build_test_zip(&[("/etc/passwd", b"bad", 0, 0)]),
        )
        .unwrap();
        assert!(extract_zip_safely(&abs_zip, &dir.join("s3")).is_err());

        // Symlink entry (Unix S_IFLNK = 0o120000 << 16)
        let sym_zip = dir.join("sym.zip");
        fs::write(
            &sym_zip,
            build_test_zip(&[("link", b"target", 0, 0o120777u32 << 16)]),
        )
        .unwrap();
        assert!(extract_zip_safely(&sym_zip, &dir.join("s4")).is_err());

        let _ = fs::remove_dir_all(&dir);
    }
}
