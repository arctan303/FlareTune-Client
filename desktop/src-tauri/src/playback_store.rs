//! Native atomic playback session persistence (`playback_state.json`).
//!
//! Stores per-account playback queue/progress/checkpoint receipts separately from
//! playback preferences (`playMode`, `volume`, `quality`, `crossfadeMs`,
//! `replayGainEnabled`) so clearing a queue never drops user preferences.

use std::collections::HashMap;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use std::time::{SystemTime, UNIX_EPOCH};

use parking_lot::Mutex;
use serde::{Deserialize, Serialize};
use tauri::State;

use crate::audio::{AudioState, MAX_CROSSFADE_MS};
use crate::models::{IpcError, UnifiedTrack};

pub const PLAYBACK_STORE_VERSION: u32 = 1;
pub const MAX_PERSISTED_QUEUE: usize = 500;

fn default_version() -> u32 {
    PLAYBACK_STORE_VERSION
}

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct PersistedPlaybackPrefs {
    pub play_mode: Option<String>,
    pub volume: Option<f32>,
    pub muted: Option<bool>,
    pub prev_volume: Option<f32>,
    pub quality: Option<String>,
    pub crossfade_ms: Option<u32>,
    pub replay_gain_enabled: Option<bool>,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize, PartialEq)]
#[serde(rename_all = "camelCase", default)]
pub struct PersistedCheckpointReceipt {
    pub revision: i64,
    pub fingerprint: Option<String>,
    pub locally_claimed: bool,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct PersistedAccountPlayback {
    pub queue: Vec<serde_json::Value>,
    pub queue_index: i64,
    pub track_id: Option<String>,
    pub position_sec: f64,
    pub updated_at: u64,
    pub applied_checkpoint: Option<PersistedCheckpointReceipt>,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase", default)]
pub struct PersistedPlaybackStore {
    #[serde(default = "default_version")]
    pub version: u32,
    pub device_id: Option<String>,
    pub active_account_key: Option<String>,
    pub prefs: PersistedPlaybackPrefs,
    pub accounts: HashMap<String, PersistedAccountPlayback>,
}

impl Default for PersistedPlaybackStore {
    fn default() -> Self {
        Self {
            version: PLAYBACK_STORE_VERSION,
            device_id: None,
            active_account_key: None,
            prefs: PersistedPlaybackPrefs::default(),
            accounts: HashMap::new(),
        }
    }
}

fn normalize_volume(value: Option<f32>) -> Option<f32> {
    value.and_then(|v| if v.is_finite() { Some(v.clamp(0.0, 1.0)) } else { None })
}

fn normalize_quality(value: Option<String>) -> Option<String> {
    value.and_then(|raw| {
        let normalized = raw.trim().to_ascii_lowercase();
        match normalized.as_str() {
            "standard" | "high" | "lossless" => Some(normalized),
            _ => None,
        }
    })
}

fn normalize_play_mode(value: Option<String>) -> Option<String> {
    value.and_then(|raw| {
        let normalized = raw.trim().to_ascii_lowercase();
        match normalized.as_str() {
            "sequence" | "loop" | "single" | "random" => Some(normalized),
            // Legacy value accepted by the frontend normalizer.
            "shuffle" => Some("random".to_string()),
            _ => None,
        }
    })
}

fn normalize_prefs(mut prefs: PersistedPlaybackPrefs) -> PersistedPlaybackPrefs {
    prefs.play_mode = normalize_play_mode(prefs.play_mode);
    prefs.volume = normalize_volume(prefs.volume);
    prefs.prev_volume = normalize_volume(prefs.prev_volume);
    prefs.quality = normalize_quality(prefs.quality);
    prefs.crossfade_ms = prefs.crossfade_ms.map(|ms| ms.min(MAX_CROSSFADE_MS));
    prefs
}

/// A persisted queue entry must be a JSON object that satisfies the same `UnifiedTrack`
/// contract the frontend expects (non-empty string `id`, correctly-typed optional fields).
fn is_valid_queue_item(value: &serde_json::Value) -> bool {
    let Some(obj) = value.as_object() else {
        return false;
    };
    let Some(id) = obj.get("id").and_then(|v| v.as_str()) else {
        return false;
    };
    if id.trim().is_empty() {
        return false;
    }
    serde_json::from_value::<UnifiedTrack>(value.clone()).is_ok()
}

fn normalize_account_queue(account: &mut PersistedAccountPlayback) {
    let original_len = account.queue.len();
    let original_index = if account.queue_index >= 0 && (account.queue_index as usize) < original_len
    {
        Some(account.queue_index as usize)
    } else {
        None
    };
    let original_track_id = account.track_id.clone();
    let original_active_id = original_track_id
        .clone()
        .filter(|s| !s.trim().is_empty())
        .or_else(|| {
            original_index
                .and_then(|i| account.queue.get(i))
                .and_then(|item| item.get("id"))
                .and_then(|v| v.as_str())
                .filter(|s| !s.trim().is_empty())
                .map(|s| s.to_string())
        });

    let mut kept = Vec::with_capacity(original_len);
    let mut anchor_new: Option<usize> = None;
    let mut track_id_new: Option<usize> = None;
    for (idx, item) in std::mem::take(&mut account.queue).into_iter().enumerate() {
        if !is_valid_queue_item(&item) {
            continue;
        }
        let kept_idx = kept.len();
        if Some(idx) == original_index {
            anchor_new = Some(kept_idx);
        }
        if let (Some(tid), Some(iid)) = (
            original_track_id.as_deref(),
            item.get("id").and_then(|v| v.as_str()),
        ) {
            if tid == iid && track_id_new.is_none() {
                track_id_new = Some(kept_idx);
            }
        }
        kept.push(item);
    }
    account.queue = kept;

    let len = account.queue.len();
    if len == 0 {
        account.queue_index = -1;
        account.track_id = None;
        account.position_sec = 0.0;
        return;
    }

    let anchor = anchor_new
        .or(track_id_new)
        .unwrap_or_else(|| original_index.unwrap_or(0).min(len - 1));

    if len > MAX_PERSISTED_QUEUE {
        // Keep the window centered on the current item so `queue_index` / `track_id`
        // still point at the same track after truncation.
        let start = anchor
            .saturating_sub(MAX_PERSISTED_QUEUE / 2)
            .min(len - MAX_PERSISTED_QUEUE);
        account.queue = account.queue[start..start + MAX_PERSISTED_QUEUE].to_vec();
        account.queue_index = (anchor - start) as i64;
    } else {
        account.queue_index = anchor as i64;
    }

    // `queue_index` (the surviving anchor / index fallback) is the single source of truth:
    // always align `track_id` with the item at `queue_index` so they never disagree.
    let active_id = account
        .queue
        .get(account.queue_index as usize)
        .and_then(|item| item.get("id"))
        .and_then(|v| v.as_str())
        .map(|s| s.to_string());
    account.track_id = active_id.clone();
    if !account.position_sec.is_finite()
        || account.position_sec < 0.0
        || (original_active_id.is_some() && original_active_id != active_id)
    {
        // Never carry an old track's progress onto a different active track.
        account.position_sec = 0.0;
    }
}

fn normalize_store(mut store: PersistedPlaybackStore) -> PersistedPlaybackStore {
    if store.version == 0 {
        store.version = PLAYBACK_STORE_VERSION;
    }
    store.prefs = normalize_prefs(store.prefs);
    for account in store.accounts.values_mut() {
        normalize_account_queue(account);
    }
    store
}

fn read_store_file(path: &Path) -> Option<PersistedPlaybackStore> {
    let raw = fs::read_to_string(path).ok()?;
    serde_json::from_str::<PersistedPlaybackStore>(&raw)
        .ok()
        .map(normalize_store)
}

fn load_store_from_path(path: &Path) -> PersistedPlaybackStore {
    if let Some(store) = read_store_file(path) {
        return store;
    }
    // A crash between removing and replacing the primary file (or a torn write) can
    // leave only the backup behind; recovering it avoids dropping all playback state.
    let backup_path = path.with_extension("json.bak");
    if let Some(store) = read_store_file(&backup_path) {
        return store;
    }
    PersistedPlaybackStore::default()
}

fn atomic_write_json(path: &Path, store: &PersistedPlaybackStore) -> Result<(), String> {
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let tmp_path = path.with_extension("json.tmp");
    let serialized = serde_json::to_vec_pretty(store).map_err(|e| e.to_string())?;
    {
        let mut file = fs::File::create(&tmp_path).map_err(|e| e.to_string())?;
        file.write_all(&serialized).map_err(|e| e.to_string())?;
        file.sync_all().map_err(|e| e.to_string())?;
    }

    #[cfg(target_os = "windows")]
    {
        // On Windows, `std::fs::rename` fails if the destination file already exists.
        if path.exists() {
            let backup_path = path.with_extension("json.bak");
            let _ = fs::remove_file(&backup_path);
            if let Err(err) = fs::rename(path, &backup_path) {
                let _ = fs::remove_file(&tmp_path);
                return Err(err.to_string());
            }
            match fs::rename(&tmp_path, path) {
                Ok(()) => {
                    let _ = fs::remove_file(&backup_path);
                    return Ok(());
                }
                Err(err) => {
                    // Best-effort restore of previous file if rename failed.
                    let _ = fs::rename(&backup_path, path);
                    let _ = fs::remove_file(&tmp_path);
                    return Err(err.to_string());
                }
            }
        }
    }

    fs::rename(&tmp_path, path).map_err(|e| {
        let _ = fs::remove_file(&tmp_path);
        e.to_string()
    })
}

#[derive(Clone)]
pub struct PlaybackStoreState {
    file_path: Arc<PathBuf>,
    data: Arc<Mutex<PersistedPlaybackStore>>,
}

impl PlaybackStoreState {
    pub fn new(app_data_dir: PathBuf) -> Self {
        let file_path = app_data_dir.join("playback_state.json");
        let loaded = load_store_from_path(&file_path);
        Self {
            file_path: Arc::new(file_path),
            data: Arc::new(Mutex::new(loaded)),
        }
    }

    pub fn load(&self) -> PersistedPlaybackStore {
        self.data.lock().clone()
    }

    pub fn save(&self, state: PersistedPlaybackStore) -> Result<(), String> {
        let normalized = normalize_store(state);
        let mut guard = self.data.lock();
        atomic_write_json(&self.file_path, &normalized)?;
        *guard = normalized;
        Ok(())
    }

    /// Best-effort flush before app exits so the last few seconds of playback progress
    /// and current audio preferences survive even when WebView2 `beforeunload` does not run.
    pub fn flush_from_audio_state(&self, audio: &AudioState) {
        let snap = audio.current_state();
        let mut guard = self.data.lock();

        guard.prefs.volume = Some(snap.volume.clamp(0.0, 1.0));
        guard.prefs.muted = Some(snap.volume == 0.0);
        if snap.volume > 0.0 {
            guard.prefs.prev_volume = Some(snap.volume.clamp(0.0, 1.0));
        }
        guard.prefs.quality = Some(snap.quality.as_query_str().to_string());
        guard.prefs.crossfade_ms = Some(snap.crossfade_ms);
        guard.prefs.replay_gain_enabled = Some(snap.replay_gain_enabled);

        if let (Some(account_key), Some(track)) =
            (guard.active_account_key.clone(), snap.track.as_ref())
        {
            if let Some(account) = guard.accounts.get_mut(&account_key) {
                if account.track_id.as_deref() == Some(track.id.as_str())
                    && snap.position_sec.is_finite()
                    && snap.position_sec >= 0.0
                {
                    account.position_sec = snap.position_sec;
                    account.updated_at = now_epoch_ms();
                }
            }
        }

        let _ = atomic_write_json(&self.file_path, &guard);
    }
}

#[tauri::command]
pub fn playback_state_load(
    store: State<'_, PlaybackStoreState>,
) -> Result<PersistedPlaybackStore, IpcError> {
    Ok(store.load())
}

#[tauri::command]
pub async fn playback_state_save(
    store: State<'_, PlaybackStoreState>,
    state: PersistedPlaybackStore,
) -> Result<(), IpcError> {
    let store = store.inner().clone();
    let result = tauri::async_runtime::spawn_blocking(move || store.save(state))
        .await
        .map_err(|err| IpcError {
            code: "PLAYBACK_STATE_SAVE_FAILED".to_string(),
            message: format!("Failed to save playback state: {err}"),
            status: None,
        })?;
    result.map_err(|msg| IpcError {
        code: "PLAYBACK_STATE_SAVE_FAILED".to_string(),
        message: msg,
        status: None,
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_temp_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .map(|d| d.as_nanos())
            .unwrap_or(0);
        let dir = std::env::temp_dir().join(format!(
            "flaretune_playback_store_{}_{}_{}",
            tag,
            std::process::id(),
            nanos
        ));
        let _ = fs::create_dir_all(&dir);
        dir
    }

    #[test]
    fn roundtrip_save_and_reload_including_overwrite() {
        let dir = make_temp_dir("roundtrip");
        let state = PlaybackStoreState::new(dir.clone());

        let mut store = PersistedPlaybackStore::default();
        store.device_id = Some("win-test-123".to_string());
        store.active_account_key = Some("https://example.com|acc1".to_string());
        store.prefs.play_mode = Some("random".to_string());
        store.prefs.volume = Some(0.65);
        store.prefs.quality = Some("lossless".to_string());
        store.accounts.insert(
            "https://example.com|acc1".to_string(),
            PersistedAccountPlayback {
                queue: vec![serde_json::json!({ "id": "t1", "title": "Song 1" })],
                queue_index: 0,
                track_id: Some("t1".to_string()),
                position_sec: 42.5,
                updated_at: 1000,
                applied_checkpoint: Some(PersistedCheckpointReceipt {
                    revision: 7,
                    fingerprint: Some("fp".to_string()),
                    locally_claimed: true,
                }),
            },
        );
        state.save(store).expect("first save should succeed");

        // Second save exercises Windows overwrite path.
        let mut updated = state.load();
        updated.prefs.play_mode = Some("single".to_string());
        updated
            .accounts
            .get_mut("https://example.com|acc1")
            .unwrap()
            .position_sec = 88.0;
        state.save(updated).expect("second save should succeed");

        let reloaded = PlaybackStoreState::new(dir.clone()).load();
        assert_eq!(reloaded.device_id.as_deref(), Some("win-test-123"));
        assert_eq!(reloaded.prefs.play_mode.as_deref(), Some("single"));
        assert_eq!(reloaded.prefs.volume, Some(0.65));
        assert_eq!(reloaded.prefs.quality.as_deref(), Some("lossless"));
        let acc = reloaded
            .accounts
            .get("https://example.com|acc1")
            .expect("account should exist");
        assert_eq!(acc.queue.len(), 1);
        assert_eq!(acc.position_sec, 88.0);
        assert_eq!(acc.applied_checkpoint.as_ref().unwrap().revision, 7);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn empty_queue_preserves_prefs() {
        let dir = make_temp_dir("empty_queue");
        let state = PlaybackStoreState::new(dir.clone());

        let mut store = PersistedPlaybackStore::default();
        store.prefs.play_mode = Some("loop".to_string());
        store.prefs.volume = Some(0.42);
        store.accounts.insert(
            "origin|u1".to_string(),
            PersistedAccountPlayback {
                queue: vec![],
                queue_index: 3,
                track_id: Some("stale".to_string()),
                position_sec: 12.0,
                updated_at: 100,
                applied_checkpoint: None,
            },
        );
        state.save(store).expect("save should succeed");

        let reloaded = PlaybackStoreState::new(dir.clone()).load();
        assert_eq!(reloaded.prefs.play_mode.as_deref(), Some("loop"));
        assert_eq!(reloaded.prefs.volume, Some(0.42));
        let acc = reloaded.accounts.get("origin|u1").unwrap();
        assert!(acc.queue.is_empty());
        assert_eq!(acc.queue_index, -1);
        assert!(acc.track_id.is_none());
        assert_eq!(acc.position_sec, 0.0);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn queue_is_truncated_to_max_limit() {
        let dir = make_temp_dir("truncate");
        let state = PlaybackStoreState::new(dir.clone());

        let mut store = PersistedPlaybackStore::default();
        let queue = (0..620)
            .map(|i| serde_json::json!({ "id": format!("t{i}") }))
            .collect();
        store.accounts.insert(
            "origin|u1".to_string(),
            PersistedAccountPlayback {
                queue,
                queue_index: 600,
                track_id: Some("t600".to_string()),
                position_sec: 5.0,
                updated_at: 1,
                applied_checkpoint: None,
            },
        );
        state.save(store).expect("save should succeed");

        let reloaded = state.load();
        let acc = reloaded.accounts.get("origin|u1").unwrap();
        assert_eq!(acc.queue.len(), MAX_PERSISTED_QUEUE);
        // The window stays centered on the current item so queue_index/track_id remain consistent.
        assert_eq!(acc.queue_index, 480);
        assert_eq!(acc.queue[acc.queue_index as usize]["id"], serde_json::json!("t600"));
        assert_eq!(acc.track_id.as_deref(), Some("t600"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn normalize_store_drops_invalid_queue_items_and_keeps_anchor() {
        let mut store = PersistedPlaybackStore::default();
        let queue = vec![
            serde_json::json!({ "id": "t1" }),
            serde_json::json!(42),
            serde_json::json!({ "title": "missing id" }),
            serde_json::json!({ "id": "   " }),
            serde_json::json!({ "id": "t2", "title": 7 }),
            serde_json::json!({ "id": "t3", "title": "Three" }),
        ];
        store.accounts.insert(
            "acc".to_string(),
            PersistedAccountPlayback {
                queue,
                queue_index: 5,
                track_id: Some("t3".to_string()),
                position_sec: 3.0,
                updated_at: 0,
                applied_checkpoint: None,
            },
        );
        let normalized = normalize_store(store);
        let acc = normalized.accounts.get("acc").unwrap();
        let ids: Vec<&str> = acc
            .queue
            .iter()
            .map(|v| v["id"].as_str().unwrap())
            .collect();
        assert_eq!(ids, vec!["t1", "t3"]);
        assert_eq!(acc.queue_index, 1);
        assert_eq!(acc.track_id.as_deref(), Some("t3"));
        assert_eq!(acc.position_sec, 3.0);
    }

    #[test]
    fn normalize_store_reanchors_when_current_item_is_dropped() {
        let mut store = PersistedPlaybackStore::default();
        store.accounts.insert(
            "acc".to_string(),
            PersistedAccountPlayback {
                queue: vec![
                    serde_json::json!({ "id": "t1" }),
                    serde_json::json!({ "id": "t2" }),
                    serde_json::json!({ "title": "bad" }),
                ],
                queue_index: 2,
                track_id: Some("t2".to_string()),
                position_sec: 1.0,
                updated_at: 0,
                applied_checkpoint: None,
            },
        );
        let normalized = normalize_store(store);
        let acc = normalized.accounts.get("acc").unwrap();
        assert_eq!(acc.queue.len(), 2);
        assert_eq!(acc.queue_index, 1);
        assert_eq!(acc.track_id.as_deref(), Some("t2"));

        let mut store = PersistedPlaybackStore::default();
        store.accounts.insert(
            "acc".to_string(),
            PersistedAccountPlayback {
                queue: vec![serde_json::json!({ "id": "t1" })],
                queue_index: 0,
                track_id: Some("gone".to_string()),
                position_sec: 1.0,
                updated_at: 0,
                applied_checkpoint: None,
            },
        );
        let normalized = normalize_store(store);
        let acc = normalized.accounts.get("acc").unwrap();
        assert_eq!(acc.track_id.as_deref(), Some("t1"));
        assert_eq!(acc.position_sec, 0.0);
    }

    #[test]
    fn normalize_store_aligns_track_id_with_queue_index_on_mismatch() {
        let store = PersistedPlaybackStore {
            accounts: HashMap::from([(
                "acc".to_string(),
                PersistedAccountPlayback {
                    queue: vec![
                        serde_json::json!({ "id": "t1" }),
                        serde_json::json!({ "id": "t2" }),
                        serde_json::json!({ "id": "t3" }),
                    ],
                    queue_index: 1,
                    track_id: Some("t3".to_string()),
                    position_sec: 12.0,
                    ..Default::default()
                },
            )]),
            ..Default::default()
        };
        // Mismatch: track_id says t3, queue_index points at t2. Index anchor wins and
        // track_id is unconditionally aligned to the item at queue_index.
        let normalized = normalize_store(store);
        let acc = normalized.accounts.get("acc").unwrap();
        assert_eq!(acc.queue_index, 1);
        assert_eq!(acc.track_id.as_deref(), Some("t2"));
        assert_eq!(acc.position_sec, 0.0);
    }

    #[test]
    fn normalize_store_resets_position_when_anchor_track_changes_or_position_invalid() {
        // Original current item (index 0, "t1") is dropped; anchor falls back to "t2".
        let store = PersistedPlaybackStore {
            accounts: HashMap::from([(
                "acc".to_string(),
                PersistedAccountPlayback {
                    queue: vec![
                        serde_json::json!({ "id": "t1", "title": 123 }),
                        serde_json::json!({ "id": "t2" }),
                    ],
                    queue_index: 0,
                    track_id: Some("t1".to_string()),
                    position_sec: 88.0,
                    ..Default::default()
                },
            )]),
            ..Default::default()
        };
        let normalized = normalize_store(store);
        let acc = normalized.accounts.get("acc").unwrap();
        assert_eq!(acc.queue_index, 0);
        assert_eq!(acc.track_id.as_deref(), Some("t2"));
        assert_eq!(acc.position_sec, 0.0);

        // Same track survives: valid non-negative progress (including 0.0) is preserved,
        // while negative or non-finite progress is clamped to 0.0.
        for (pos, expected) in [(0.0, 0.0), (15.5, 15.5), (-4.0, 0.0), (f64::NAN, 0.0)] {
            let store = PersistedPlaybackStore {
                accounts: HashMap::from([(
                    "acc".to_string(),
                    PersistedAccountPlayback {
                        queue: vec![
                            serde_json::json!({ "id": "t1", "title": "ok" }),
                            serde_json::json!({ "id": "t2" }),
                        ],
                        queue_index: 0,
                        track_id: Some("t1".to_string()),
                        position_sec: pos,
                        ..Default::default()
                    },
                )]),
                ..Default::default()
            };
            let normalized = normalize_store(store);
            let acc = normalized.accounts.get("acc").unwrap();
            assert_eq!(acc.track_id.as_deref(), Some("t1"));
            assert_eq!(acc.position_sec, expected);
        }
    }

    #[test]
    fn normalize_store_clamps_prefs_and_rejects_invalid_enums() {
        let mut store = PersistedPlaybackStore::default();
        store.prefs = PersistedPlaybackPrefs {
            play_mode: Some("shuffle".to_string()),
            volume: Some(2.5),
            muted: Some(true),
            prev_volume: Some(-1.0),
            quality: Some(" ULTRA ".to_string()),
            crossfade_ms: Some(999_999),
            replay_gain_enabled: Some(true),
        };
        let normalized = normalize_store(store);
        assert_eq!(normalized.prefs.play_mode.as_deref(), Some("random"));
        assert_eq!(normalized.prefs.volume, Some(1.0));
        assert_eq!(normalized.prefs.prev_volume, Some(0.0));
        assert_eq!(normalized.prefs.quality, None);
        assert_eq!(
            normalized.prefs.crossfade_ms,
            Some(crate::audio::MAX_CROSSFADE_MS)
        );

        let mut store = PersistedPlaybackStore::default();
        store.prefs.quality = Some(" Lossless ".to_string());
        store.prefs.play_mode = Some("not-a-mode".to_string());
        store.prefs.volume = Some(f32::NAN);
        let normalized = normalize_store(store);
        assert_eq!(normalized.prefs.quality.as_deref(), Some("lossless"));
        assert_eq!(normalized.prefs.play_mode, None);
        assert_eq!(normalized.prefs.volume, None);
    }

    #[test]
    fn missing_primary_file_recovers_from_backup() {
        let dir = make_temp_dir("backup");
        let state = PlaybackStoreState::new(dir.clone());
        let mut store = PersistedPlaybackStore::default();
        store.prefs.volume = Some(0.42);
        state.save(store).expect("save should succeed");

        let main = dir.join("playback_state.json");
        let backup = dir.join("playback_state.json.bak");
        fs::rename(&main, &backup).unwrap();

        let loaded = PlaybackStoreState::new(dir.clone()).load();
        assert_eq!(loaded.prefs.volume, Some(0.42));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn corrupted_json_falls_back_to_default() {
        let dir = make_temp_dir("corrupt");
        let file = dir.join("playback_state.json");
        fs::write(&file, "{ not valid json").unwrap();

        let loaded = PlaybackStoreState::new(dir.clone()).load();
        assert_eq!(loaded.version, PLAYBACK_STORE_VERSION);
        assert!(loaded.accounts.is_empty());
        assert!(loaded.prefs.play_mode.is_none());

        let _ = fs::remove_dir_all(&dir);
    }
}
