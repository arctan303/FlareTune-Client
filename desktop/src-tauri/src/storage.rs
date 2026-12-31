use std::fs;
use std::path::{Path, PathBuf};

use tauri::State;

use crate::audio::AudioState;
use crate::models::StorageInfo;

const PORTABLE_MARKER_FILES: &[&str] = &["portable", "portable.txt"];
const PORTABLE_DATA_DIR_NAME: &str = "data";
const WEBVIEW2_SUBDIR_NAME: &str = "webview2";
const WRITE_PROBE_FILE: &str = ".flaretune_write_probe";

#[derive(Debug, Clone)]
pub struct AppPaths {
    pub root_dir: PathBuf,
    pub cache_dir: PathBuf,
    pub audio_cache_dir: PathBuf,
    #[allow(dead_code)]
    pub webview2_dir: Option<PathBuf>,
    pub is_portable: bool,
}

impl AppPaths {
    pub fn from_root(root_dir: PathBuf, is_portable: bool) -> Self {
        let cache_dir = root_dir.join("cache");
        let audio_cache_dir = cache_dir.join("audio");
        let webview2_dir = if is_portable {
            Some(root_dir.join(WEBVIEW2_SUBDIR_NAME))
        } else {
            None
        };
        let _ = fs::create_dir_all(&root_dir);
        let _ = fs::create_dir_all(&cache_dir);
        let _ = fs::create_dir_all(&audio_cache_dir);
        Self {
            root_dir,
            cache_dir,
            audio_cache_dir,
            webview2_dir,
            is_portable,
        }
    }
}

/// Checks whether a directory can be created and written to.
pub fn is_dir_writable(dir: &Path) -> bool {
    if fs::create_dir_all(dir).is_err() {
        return false;
    }
    let probe = dir.join(WRITE_PROBE_FILE);
    match fs::write(&probe, b"ok") {
        Ok(()) => {
            let _ = fs::remove_file(&probe);
            true
        }
        Err(_) => false,
    }
}

/// Detects whether portable mode should be activated for the given executable directory.
/// Triggers when `<exe_dir>/portable`, `<exe_dir>/portable.txt`, or an existing `<exe_dir>/data/`
/// directory is present AND `<exe_dir>/data/` is writable.
pub fn probe_portable_root_for_exe_dir(exe_dir: &Path) -> Option<PathBuf> {
    let has_marker = PORTABLE_MARKER_FILES
        .iter()
        .any(|name| exe_dir.join(name).exists());
    let data_dir = exe_dir.join(PORTABLE_DATA_DIR_NAME);
    let has_data_dir = data_dir.is_dir();

    if !has_marker && !has_data_dir {
        return None;
    }

    if is_dir_writable(&data_dir) {
        Some(data_dir)
    } else {
        eprintln!(
            "[flaretune] Portable marker/data detected at '{}', but directory is not writable; falling back to standard AppData.",
            data_dir.display()
        );
        None
    }
}

/// Must be called BEFORE `tauri::Builder::default()` creates any WebView2 controller.
/// If portable mode is active, redirects `WEBVIEW2_USER_DATA_FOLDER` to `<exe_dir>/data/webview2`
/// and returns `Some(<exe_dir>/data)`.
pub fn init_portable_env_before_builder() -> Option<PathBuf> {
    let exe_path = std::env::current_exe().ok()?;
    let exe_dir = exe_path.parent()?;
    let data_root = probe_portable_root_for_exe_dir(exe_dir)?;
    let webview2_dir = data_root.join(WEBVIEW2_SUBDIR_NAME);
    let _ = fs::create_dir_all(&webview2_dir);
    std::env::set_var("WEBVIEW2_USER_DATA_FOLDER", &webview2_dir);
    Some(data_root)
}

#[tauri::command]
pub fn app_get_storage_info(
    paths: State<'_, AppPaths>,
    audio: State<'_, AudioState>,
) -> StorageInfo {
    let cache_stats = audio.cache_stats();
    StorageInfo {
        is_portable: paths.is_portable,
        data_dir: paths.root_dir.to_string_lossy().to_string(),
        audio_cache_bytes: cache_stats.total_bytes,
        audio_cache_limit_bytes: cache_stats.limit_bytes,
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::time::{SystemTime, UNIX_EPOCH};

    fn make_temp_test_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("flaretune_storage_test_{tag}_{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn portable_not_activated_without_marker_or_data_dir() {
        let dir = make_temp_test_dir("none");
        assert_eq!(probe_portable_root_for_exe_dir(&dir), None);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn portable_activated_with_marker_file() {
        let dir = make_temp_test_dir("marker");
        fs::write(dir.join("portable"), b"").unwrap();
        let root = probe_portable_root_for_exe_dir(&dir).expect("should activate portable mode");
        assert_eq!(root, dir.join("data"));
        assert!(root.is_dir());
        assert!(!root.join(WRITE_PROBE_FILE).exists());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn portable_activated_with_portable_txt_or_existing_data_dir() {
        let dir_txt = make_temp_test_dir("txt");
        fs::write(dir_txt.join("portable.txt"), b"portable").unwrap();
        assert_eq!(
            probe_portable_root_for_exe_dir(&dir_txt),
            Some(dir_txt.join("data"))
        );
        let _ = fs::remove_dir_all(&dir_txt);

        let dir_data = make_temp_test_dir("data");
        fs::create_dir_all(dir_data.join("data")).unwrap();
        assert_eq!(
            probe_portable_root_for_exe_dir(&dir_data),
            Some(dir_data.join("data"))
        );
        let _ = fs::remove_dir_all(&dir_data);
    }
}
