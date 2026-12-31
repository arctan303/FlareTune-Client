use std::collections::HashMap;
use std::fs;
use std::io::{self, Write};
use std::path::{Path, PathBuf};
use std::sync::atomic::{AtomicU64, Ordering};
use std::time::{SystemTime, UNIX_EPOCH};

use parking_lot::Mutex;
use serde::{Deserialize, Serialize};

use crate::models::{AudioCacheStats, AudioQuality};

pub const DEFAULT_AUDIO_CACHE_LIMIT_BYTES: u64 = 1024 * 1024 * 1024; // 1 GB
pub const MIN_AUDIO_CACHE_LIMIT_BYTES: u64 = 64 * 1024 * 1024; // 64 MB
pub const MAX_AUDIO_CACHE_LIMIT_BYTES: u64 = 20 * 1024 * 1024 * 1024; // 20 GB

const INDEX_FILE_NAME: &str = "index.json";
const INDEX_PERSIST_MIN_INTERVAL_MS: u64 = 15_000;

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Minimal, dependency-free SHA-256 implementation for deterministic cache keys.
pub fn sha256_hex(input: &[u8]) -> String {
    const K: [u32; 64] = [
        0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4,
        0xab1c5ed5, 0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe,
        0x9bdc06a7, 0xc19bf174, 0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f,
        0x4a7484aa, 0x5cb0a9dc, 0x76f988da, 0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7,
        0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967, 0x27b70a85, 0x2e1b2138, 0x4d2c6dfc,
        0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85, 0xa2bfe8a1, 0xa81a664b,
        0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070, 0x19a4c116,
        0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
        0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7,
        0xc67178f2,
    ];

    let mut h: [u32; 8] = [
        0x6a09e667, 0xbb67ae85, 0x3c6ef372, 0xa54ff53a, 0x510e527f, 0x9b05688c, 0x1f83d9ab,
        0x5be0cd19,
    ];

    let bit_len = (input.len() as u64).wrapping_mul(8);
    let mut padded = Vec::with_capacity(input.len() + 72);
    padded.extend_from_slice(input);
    padded.push(0x80);
    while (padded.len() % 64) != 56 {
        padded.push(0);
    }
    padded.extend_from_slice(&bit_len.to_be_bytes());

    let mut w = [0u32; 64];
    for chunk in padded.chunks_exact(64) {
        for i in 0..16 {
            w[i] = u32::from_be_bytes([
                chunk[i * 4],
                chunk[i * 4 + 1],
                chunk[i * 4 + 2],
                chunk[i * 4 + 3],
            ]);
        }
        for i in 16..64 {
            let s0 = w[i - 15].rotate_right(7) ^ w[i - 15].rotate_right(18) ^ (w[i - 15] >> 3);
            let s1 = w[i - 2].rotate_right(17) ^ w[i - 2].rotate_right(19) ^ (w[i - 2] >> 10);
            w[i] = w[i - 16]
                .wrapping_add(s0)
                .wrapping_add(w[i - 7])
                .wrapping_add(s1);
        }

        let [mut a, mut b, mut c, mut d, mut e, mut f, mut g, mut hh] = h;
        for i in 0..64 {
            let s1 = e.rotate_right(6) ^ e.rotate_right(11) ^ e.rotate_right(25);
            let ch = (e & f) ^ ((!e) & g);
            let temp1 = hh
                .wrapping_add(s1)
                .wrapping_add(ch)
                .wrapping_add(K[i])
                .wrapping_add(w[i]);
            let s0 = a.rotate_right(2) ^ a.rotate_right(13) ^ a.rotate_right(22);
            let maj = (a & b) ^ (a & c) ^ (b & c);
            let temp2 = s0.wrapping_add(maj);

            hh = g;
            g = f;
            f = e;
            e = d.wrapping_add(temp1);
            d = c;
            c = b;
            b = a;
            a = temp1.wrapping_add(temp2);
        }

        h[0] = h[0].wrapping_add(a);
        h[1] = h[1].wrapping_add(b);
        h[2] = h[2].wrapping_add(c);
        h[3] = h[3].wrapping_add(d);
        h[4] = h[4].wrapping_add(e);
        h[5] = h[5].wrapping_add(f);
        h[6] = h[6].wrapping_add(g);
        h[7] = h[7].wrapping_add(hh);
    }

    let mut out = String::with_capacity(64);
    for word in h {
        out.push_str(&format!("{word:08x}"));
    }
    out
}

pub fn build_audio_cache_key(
    scope: &str,
    track_id: &str,
    recording_version: &str,
    quality: AudioQuality,
) -> String {
    let raw = format!(
        "v1|{}|{}|{}|{}",
        scope.trim(),
        track_id.trim(),
        recording_version.trim(),
        quality.as_query_str()
    );
    sha256_hex(raw.as_bytes())
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct AudioCacheEntry {
    pub key: String,
    pub track_id: String,
    pub quality: AudioQuality,
    #[serde(default, skip_serializing_if = "Option::is_none")]
    pub content_type: Option<String>,
    pub byte_len: u64,
    pub last_access_ms: u64,
}

#[derive(Debug, Clone, Default, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct AudioCacheIndex {
    #[serde(default = "default_index_version")]
    version: u32,
    #[serde(default)]
    entries: HashMap<String, AudioCacheEntry>,
}

fn default_index_version() -> u32 {
    1
}

pub struct CachedAudioHit {
    pub path: PathBuf,
    pub content_type: Option<String>,
    #[allow(dead_code)]
    pub byte_len: u64,
}

pub struct AudioCacheManager {
    dir: PathBuf,
    index_path: PathBuf,
    limit_bytes: AtomicU64,
    last_persist_ms: AtomicU64,
    index: Mutex<AudioCacheIndex>,
}

impl AudioCacheManager {
    pub fn new(dir: PathBuf, limit_bytes: u64) -> Self {
        let _ = fs::create_dir_all(&dir);
        let clamped_limit = clamp_cache_limit(limit_bytes);
        let index_path = dir.join(INDEX_FILE_NAME);

        // Clean up any orphaned .part files left from previous interrupted runs
        if let Ok(entries) = fs::read_dir(&dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                if path.extension().and_then(|e| e.to_str()) == Some("part") {
                    let _ = fs::remove_file(&path);
                }
            }
        }

        let parsed_index = fs::read_to_string(&index_path)
            .ok()
            .and_then(|raw| serde_json::from_str::<AudioCacheIndex>(&raw).ok());
        // Only sweep unindexed `.bin` files when the index was actually readable; if the
        // index is missing or corrupt, keeping the media files is the conservative choice.
        let index_loaded = parsed_index.is_some();
        let mut loaded = parsed_index.unwrap_or_else(|| AudioCacheIndex {
            version: 1,
            entries: HashMap::new(),
        });

        // Reconcile index against actual files on disk
        let mut dirty = false;
        loaded.entries.retain(|key, entry| {
            let bin_path = dir.join(format!("{key}.bin"));
            match fs::metadata(&bin_path) {
                Ok(meta) if meta.is_file() && meta.len() == entry.byte_len && entry.byte_len > 0 => {
                    true
                }
                _ => {
                    let _ = fs::remove_file(&bin_path);
                    dirty = true;
                    false
                }
            }
        });

        // Conservative orphan cleanup: remove only obviously-derived cache files
        // (`<sha256>.bin`) that are no longer referenced by a successfully loaded index.
        if index_loaded {
            if let Ok(entries) = fs::read_dir(&dir) {
                for entry in entries.flatten() {
                    let path = entry.path();
                    if path.extension().and_then(|e| e.to_str()) != Some("bin") {
                        continue;
                    }
                    let Some(stem) = path.file_stem().and_then(|s| s.to_str()) else {
                        continue;
                    };
                    if !is_cache_key_stem(stem) || loaded.entries.contains_key(stem) {
                        continue;
                    }
                    let _ = fs::remove_file(&path);
                }
            }
        }

        let mgr = Self {
            dir,
            index_path,
            limit_bytes: AtomicU64::new(clamped_limit),
            last_persist_ms: AtomicU64::new(0),
            index: Mutex::new(loaded),
        };

        if dirty {
            let mut guard = mgr.index.lock();
            mgr.evict_lru_locked(&mut guard, None);
            mgr.persist_index_locked(&guard);
        }

        mgr
    }

    pub fn bin_path(&self, key: &str) -> PathBuf {
        self.dir.join(format!("{key}.bin"))
    }

    pub fn part_path(&self, key: &str, generation: u64) -> PathBuf {
        let _ = fs::create_dir_all(&self.dir);
        self.dir.join(format!("{key}.{generation}.part"))
    }

    pub fn lookup(&self, key: &str) -> Option<CachedAudioHit> {
        let mut guard = self.index.lock();
        let path = self.bin_path(key);
        let entry = guard.entries.get_mut(key)?;
        match fs::metadata(&path) {
            Ok(meta) if meta.is_file() && meta.len() == entry.byte_len && entry.byte_len > 0 => {
                entry.last_access_ms = now_epoch_ms();
                let hit = CachedAudioHit {
                    path,
                    content_type: entry.content_type.clone(),
                    byte_len: entry.byte_len,
                };
                // Cache hits are frequent: keep LRU timestamps in memory and throttle index
                // disk writes instead of rewriting index.json on every lookup.
                let now = entry.last_access_ms;
                if now.saturating_sub(self.last_persist_ms.load(Ordering::Relaxed))
                    >= INDEX_PERSIST_MIN_INTERVAL_MS
                {
                    self.persist_index_locked(&guard);
                }
                Some(hit)
            }
            _ => {
                guard.entries.remove(key);
                let _ = fs::remove_file(&path);
                self.persist_index_locked(&guard);
                None
            }
        }
    }

    pub fn commit_part(
        &self,
        key: String,
        part_path: &Path,
        track_id: String,
        quality: AudioQuality,
        content_type: Option<String>,
        byte_len: u64,
    ) -> io::Result<()> {
        let limit = self.limit_bytes.load(Ordering::Acquire);
        if byte_len == 0 || byte_len > limit {
            let _ = fs::remove_file(part_path);
            return Ok(());
        }

        let bin_path = self.bin_path(&key);
        let mut guard = self.index.lock();
        // `fs::rename` replaces an existing destination atomically on Windows and Unix
        // (MoveFileExW + MOVEFILE_REPLACE_EXISTING), so never delete the old `.bin` first.
        if let Err(err) = fs::rename(part_path, &bin_path) {
            let _ = fs::remove_file(part_path);
            return Err(err);
        }

        guard.entries.insert(
            key.clone(),
            AudioCacheEntry {
                key: key.clone(),
                track_id,
                quality,
                content_type,
                byte_len,
                last_access_ms: now_epoch_ms(),
            },
        );
        self.evict_lru_locked(&mut guard, Some(&key));
        self.persist_index_locked(&guard);
        Ok(())
    }

    pub fn abort_part(&self, part_path: &Path) {
        let _ = fs::remove_file(part_path);
    }

    pub fn stats(&self) -> AudioCacheStats {
        let guard = self.index.lock();
        let total_bytes: u64 = guard.entries.values().map(|e| e.byte_len).sum();
        AudioCacheStats {
            total_bytes,
            entry_count: guard.entries.len(),
            limit_bytes: self.limit_bytes.load(Ordering::Acquire),
        }
    }

    pub fn set_limit(&self, limit_bytes: u64) -> AudioCacheStats {
        let clamped = clamp_cache_limit(limit_bytes);
        self.limit_bytes.store(clamped, Ordering::Release);
        let mut guard = self.index.lock();
        self.evict_lru_locked(&mut guard, None);
        self.persist_index_locked(&guard);
        let total_bytes: u64 = guard.entries.values().map(|e| e.byte_len).sum();
        AudioCacheStats {
            total_bytes,
            entry_count: guard.entries.len(),
            limit_bytes: clamped,
        }
    }

    pub fn clear(&self) -> AudioCacheStats {
        let mut guard = self.index.lock();
        let keys: Vec<String> = guard.entries.keys().cloned().collect();
        for key in keys {
            // Keep the index entry when the file is locked by the OS so the index and the
            // files on disk never diverge.
            if remove_file_if_exists(&self.bin_path(&key)) {
                guard.entries.remove(&key);
            }
        }
        if let Ok(entries) = fs::read_dir(&self.dir) {
            for entry in entries.flatten() {
                let path = entry.path();
                let Some(ext) = path.extension().and_then(|e| e.to_str()) else {
                    continue;
                };
                if ext == "part" {
                    let _ = fs::remove_file(&path);
                } else if ext == "bin" {
                    let tracked = path
                        .file_stem()
                        .and_then(|s| s.to_str())
                        .map(|stem| guard.entries.contains_key(stem))
                        .unwrap_or(false);
                    if !tracked {
                        let _ = fs::remove_file(&path);
                    }
                }
            }
        }
        self.persist_index_locked(&guard);
        let total_bytes: u64 = guard.entries.values().map(|e| e.byte_len).sum();
        AudioCacheStats {
            total_bytes,
            entry_count: guard.entries.len(),
            limit_bytes: self.limit_bytes.load(Ordering::Acquire),
        }
    }

    fn evict_lru_locked(&self, index: &mut AudioCacheIndex, protected_key: Option<&str>) {
        let limit = self.limit_bytes.load(Ordering::Acquire);
        let mut total: u64 = index.entries.values().map(|e| e.byte_len).sum();
        if total <= limit {
            return;
        }

        let mut victims: Vec<(String, u64, u64)> = index
            .entries
            .values()
            .filter(|e| protected_key != Some(e.key.as_str()))
            .map(|e| (e.key.clone(), e.last_access_ms, e.byte_len))
            .collect();
        // Oldest access first
        victims.sort_by_key(|(_, last_access, _)| *last_access);

        for (key, _, size) in victims {
            if total <= limit {
                break;
            }
            // If the file cannot be removed (held open on Windows), keep the entry so the
            // index still accounts for the bytes actually occupied on disk.
            if remove_file_if_exists(&self.bin_path(&key)) {
                index.entries.remove(&key);
                total = total.saturating_sub(size);
            }
        }
    }

    fn persist_index_locked(&self, index: &AudioCacheIndex) {
        let _ = fs::create_dir_all(&self.dir);
        let Ok(json) = serde_json::to_vec_pretty(index) else {
            return;
        };
        let tmp = self.dir.join("index.json.tmp");
        let write_result = (|| -> io::Result<()> {
            let mut file = fs::File::create(&tmp)?;
            file.write_all(&json)?;
            file.sync_all()?;
            Ok(())
        })();
        if write_result.is_err() {
            let _ = fs::remove_file(&tmp);
            return;
        }
        // `fs::rename` replaces existing files atomically on Unix and Windows
        // (MoveFileExW + MOVEFILE_REPLACE_EXISTING), so index.json is never truncated
        // in place and a crash leaves either the old or the new complete index.
        // Only record `last_persist_ms` on success so a failed write is retried on the
        // next throttled lookup instead of being skipped for 15 seconds.
        if fs::rename(&tmp, &self.index_path).is_ok() {
            self.last_persist_ms.store(now_epoch_ms(), Ordering::Relaxed);
        } else {
            let _ = fs::remove_file(&tmp);
        }
    }
}

fn remove_file_if_exists(path: &Path) -> bool {
    match fs::remove_file(path) {
        Ok(()) => true,
        Err(err) if err.kind() == io::ErrorKind::NotFound => true,
        Err(_) => false,
    }
}

fn is_cache_key_stem(stem: &str) -> bool {
    stem.len() == 64 && stem.chars().all(|c| c.is_ascii_hexdigit())
}

pub fn clamp_cache_limit(limit_bytes: u64) -> u64 {
    limit_bytes.clamp(MIN_AUDIO_CACHE_LIMIT_BYTES, MAX_AUDIO_CACHE_LIMIT_BYTES)
}

#[cfg(test)]
mod tests {
    use super::*;

    fn make_cache_test_dir(tag: &str) -> PathBuf {
        let nanos = SystemTime::now()
            .duration_since(UNIX_EPOCH)
            .unwrap()
            .as_nanos();
        let dir = std::env::temp_dir().join(format!("flaretune_audio_cache_test_{tag}_{nanos}"));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    #[test]
    fn sha256_matches_standard_vector() {
        assert_eq!(
            sha256_hex(b"abc"),
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
        );
    }

    #[test]
    fn lru_cache_commits_hits_evicts_oldest_and_clears() {
        let dir = make_cache_test_dir("lru");
        // Use MIN_AUDIO_CACHE_LIMIT_BYTES (64MB) or override directly in test via internal limit
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        // Set a tiny limit directly for deterministic unit test
        mgr.limit_bytes.store(25, Ordering::Release);

        let k1 = build_audio_cache_key("acc1", "trk_1", "rv1", AudioQuality::High);
        let k2 = build_audio_cache_key("acc1", "trk_2", "rv1", AudioQuality::High);
        let k3 = build_audio_cache_key("acc1", "trk_3", "rv1", AudioQuality::High);

        let p1 = mgr.part_path(&k1, 1);
        fs::write(&p1, vec![1u8; 10]).unwrap();
        mgr.commit_part(k1.clone(), &p1, "trk_1".into(), AudioQuality::High, Some("audio/mpeg".into()), 10)
            .unwrap();
        std::thread::sleep(std::time::Duration::from_millis(5));

        let p2 = mgr.part_path(&k2, 2);
        fs::write(&p2, vec![2u8; 10]).unwrap();
        mgr.commit_part(k2.clone(), &p2, "trk_2".into(), AudioQuality::High, Some("audio/mpeg".into()), 10)
            .unwrap();
        std::thread::sleep(std::time::Duration::from_millis(5));

        // Touch k1 so k2 becomes the oldest LRU entry
        let hit1 = mgr.lookup(&k1).expect("k1 should hit");
        assert_eq!(hit1.byte_len, 10);
        std::thread::sleep(std::time::Duration::from_millis(5));

        // Commit k3 (10 bytes): total would be 30 > 25, so k2 must be evicted, k1 & k3 kept
        let p3 = mgr.part_path(&k3, 3);
        fs::write(&p3, vec![3u8; 10]).unwrap();
        mgr.commit_part(k3.clone(), &p3, "trk_3".into(), AudioQuality::High, Some("audio/flac".into()), 10)
            .unwrap();

        assert!(mgr.lookup(&k1).is_some(), "recently accessed k1 should remain");
        assert!(mgr.lookup(&k2).is_none(), "oldest k2 should be evicted");
        assert!(mgr.lookup(&k3).is_some(), "new k3 should remain");

        let stats = mgr.stats();
        assert_eq!(stats.entry_count, 2);
        assert_eq!(stats.total_bytes, 20);

        let cleared = mgr.clear();
        assert_eq!(cleared.entry_count, 0);
        assert_eq!(cleared.total_bytes, 0);

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn index_write_is_atomic_and_lookup_hits_are_throttled() {
        let dir = make_cache_test_dir("index_atomic");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let k1 = build_audio_cache_key("acc", "trk_1", "rv", AudioQuality::High);
        let p1 = mgr.part_path(&k1, 1);
        fs::write(&p1, vec![1u8; 16]).unwrap();
        mgr.commit_part(
            k1.clone(),
            &p1,
            "trk_1".into(),
            AudioQuality::High,
            None,
            16,
        )
        .unwrap();

        let index_path = dir.join("index.json");
        assert!(index_path.exists());
        assert!(!dir.join("index.json.tmp").exists());
        let before = fs::read_to_string(&index_path).unwrap();
        std::thread::sleep(std::time::Duration::from_millis(5));
        assert!(mgr.lookup(&k1).is_some());
        let after = fs::read_to_string(&index_path).unwrap();
        assert_eq!(
            before, after,
            "lookup inside throttle window must not rewrite index.json"
        );

        // Force the throttle window open; the next hit persists the updated timestamp.
        mgr.last_persist_ms.store(0, Ordering::Release);
        std::thread::sleep(std::time::Duration::from_millis(5));
        assert!(mgr.lookup(&k1).is_some());
        let persisted = fs::read_to_string(&index_path).unwrap();
        assert_ne!(persisted, after);
        assert!(!dir.join("index.json.tmp").exists());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn commit_part_atomically_replaces_existing_bin() {
        let dir = make_cache_test_dir("overwrite");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let key = build_audio_cache_key("acc", "trk_1", "rv", AudioQuality::High);

        let p1 = mgr.part_path(&key, 1);
        fs::write(&p1, vec![1u8; 10]).unwrap();
        mgr.commit_part(key.clone(), &p1, "trk_1".into(), AudioQuality::High, None, 10)
            .unwrap();

        let p2 = mgr.part_path(&key, 2);
        fs::write(&p2, vec![2u8; 20]).unwrap();
        mgr.commit_part(
            key.clone(),
            &p2,
            "trk_1".into(),
            AudioQuality::High,
            Some("audio/flac".into()),
            20,
        )
        .unwrap();

        let bin_path = mgr.bin_path(&key);
        assert_eq!(fs::read(&bin_path).unwrap(), vec![2u8; 20]);
        assert!(!p1.exists() && !p2.exists(), ".part files should be renamed away");
        let leftover_parts = fs::read_dir(&dir)
            .unwrap()
            .flatten()
            .filter(|e| e.path().extension().and_then(|s| s.to_str()) == Some("part"))
            .count();
        assert_eq!(leftover_parts, 0);
        let hit = mgr.lookup(&key).expect("overwritten key should hit");
        assert_eq!(hit.byte_len, 20);
        assert_eq!(hit.content_type.as_deref(), Some("audio/flac"));
        assert_eq!(fs::read(hit.path).unwrap(), vec![2u8; 20]);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn commit_part_failure_cleans_part_and_preserves_existing_entry() {
        let dir = make_cache_test_dir("commit_fail");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let key = build_audio_cache_key("acc", "trk_1", "rv", AudioQuality::High);
        let bin_path = mgr.bin_path(&key);

        // A non-empty directory at `<key>.bin` makes `fs::rename` fail on all platforms.
        fs::create_dir(&bin_path).unwrap();
        fs::write(bin_path.join("keep"), b"x").unwrap();
        mgr.index.lock().entries.insert(
            key.clone(),
            AudioCacheEntry {
                key: key.clone(),
                track_id: "trk_old".into(),
                quality: AudioQuality::High,
                content_type: None,
                byte_len: 10,
                last_access_ms: 1,
            },
        );

        let part = mgr.part_path(&key, 9);
        fs::write(&part, vec![3u8; 16]).unwrap();
        let res = mgr.commit_part(key.clone(), &part, "trk_new".into(), AudioQuality::Lossless, None, 16);
        assert!(res.is_err());
        assert!(!part.exists(), "failed rename must clean up .part file");
        assert!(bin_path.join("keep").exists(), "original destination must be untouched");
        let guard = mgr.index.lock();
        let entry = guard.entries.get(&key).unwrap();
        assert_eq!(entry.track_id, "trk_old");
        assert_eq!(entry.byte_len, 10);
        assert_eq!(entry.quality, AudioQuality::High);
        drop(guard);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn failed_persist_does_not_advance_last_persist_ms_and_retries_next_lookup() {
        let dir = make_cache_test_dir("persist_retry");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let key = build_audio_cache_key("acc", "trk_1", "rv", AudioQuality::High);
        let p1 = mgr.part_path(&key, 1);
        fs::write(&p1, vec![1u8; 16]).unwrap();
        mgr.commit_part(key.clone(), &p1, "trk_1".into(), AudioQuality::High, None, 16)
            .unwrap();
        assert!(mgr.last_persist_ms.load(Ordering::Relaxed) > 0);

        // Force throttle window open and make `File::create(index.json.tmp)` fail by
        // occupying the tmp path with a directory.
        mgr.last_persist_ms.store(0, Ordering::Relaxed);
        let tmp_path = dir.join("index.json.tmp");
        fs::create_dir(&tmp_path).unwrap();
        assert!(mgr.lookup(&key).is_some());
        assert_eq!(
            mgr.last_persist_ms.load(Ordering::Relaxed),
            0,
            "failed persist must leave last_persist_ms unchanged"
        );

        // Once the obstruction is removed, the next lookup immediately retries and succeeds.
        fs::remove_dir(&tmp_path).unwrap();
        assert!(mgr.lookup(&key).is_some());
        assert!(mgr.last_persist_ms.load(Ordering::Relaxed) > 0);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn eviction_keeps_entry_when_file_cannot_be_removed() {
        let dir = make_cache_test_dir("evict_locked");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let k1 = build_audio_cache_key("acc", "trk_locked", "rv", AudioQuality::High);
        let k2 = build_audio_cache_key("acc", "trk_gone", "rv", AudioQuality::High);
        // A directory at the .bin path makes `remove_file` fail on every platform.
        fs::create_dir(dir.join(format!("{k1}.bin"))).unwrap();
        {
            let mut guard = mgr.index.lock();
            guard.entries.insert(
                k1.clone(),
                AudioCacheEntry {
                    key: k1.clone(),
                    track_id: "trk_locked".into(),
                    quality: AudioQuality::High,
                    content_type: None,
                    byte_len: 10,
                    last_access_ms: 1,
                },
            );
            guard.entries.insert(
                k2.clone(),
                AudioCacheEntry {
                    key: k2.clone(),
                    track_id: "trk_gone".into(),
                    quality: AudioQuality::High,
                    content_type: None,
                    byte_len: 10,
                    last_access_ms: 2,
                },
            );
            mgr.limit_bytes.store(15, Ordering::Release);
            mgr.evict_lru_locked(&mut guard, None);
            assert!(guard.entries.contains_key(&k1), "locked file keeps its index entry");
            assert!(!guard.entries.contains_key(&k2), "missing file is dropped");
            assert_eq!(guard.entries.len(), 1);
        }
        let stats = mgr.stats();
        assert_eq!(stats.entry_count, 1);
        assert_eq!(stats.total_bytes, 10);
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn startup_removes_only_unindexed_cache_key_bins_when_index_is_valid() {
        let dir = make_cache_test_dir("orphan_bin");
        let mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        let k1 = build_audio_cache_key("acc", "trk_1", "rv", AudioQuality::High);
        let p1 = mgr.part_path(&k1, 1);
        fs::write(&p1, vec![1u8; 8]).unwrap();
        mgr.commit_part(k1.clone(), &p1, "trk_1".into(), AudioQuality::High, None, 8)
            .unwrap();
        drop(mgr);

        let orphan = dir.join(format!("{}.bin", "a".repeat(64)));
        fs::write(&orphan, b"orphan").unwrap();
        let weird = dir.join("notes.bin");
        fs::write(&weird, b"notes").unwrap();

        let mgr2 = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        assert!(mgr2.lookup(&k1).is_some());
        assert!(!orphan.exists(), "unindexed sha-key bin should be swept");
        assert!(weird.exists(), "non-cache-key bin must be left alone");
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn startup_keeps_bins_when_index_is_corrupt() {
        let dir = make_cache_test_dir("orphan_keep");
        fs::write(dir.join("index.json"), "{ broken").unwrap();
        let bin = dir.join(format!("{}.bin", "b".repeat(64)));
        fs::write(&bin, b"data").unwrap();
        let _mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        assert!(bin.exists());
        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn startup_cleans_orphaned_part_files() {
        let dir = make_cache_test_dir("orphan");
        let orphan = dir.join("deadbeef.1.part");
        fs::write(&orphan, b"partial").unwrap();
        let _mgr = AudioCacheManager::new(dir.clone(), DEFAULT_AUDIO_CACHE_LIMIT_BYTES);
        assert!(!orphan.exists());
        let _ = fs::remove_dir_all(&dir);
    }
}
