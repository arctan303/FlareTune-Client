//! Localized labels for native shell controls (system tray & Windows taskbar).
//!
//! The webview is the single source of truth for UI strings: it pushes the active
//! language's labels through `native_set_ui_strings` on startup and on every
//! language switch. Rust keeps English defaults for the brief pre-init window.

use std::sync::{OnceLock, RwLock};

use serde::{Deserialize, Serialize};
use tauri::command;

#[derive(Debug, Clone, Deserialize, Serialize)]
pub struct UiStrings {
    pub toggle_main: String,
    pub toggle_mini: String,
    pub lyrics_show: String,
    pub lyrics_hide: String,
    pub lyrics_lock: String,
    pub lyrics_unlock: String,
    pub play: String,
    pub pause: String,
    pub play_pause: String,
    pub prev: String,
    pub next: String,
    pub quit: String,
}

impl Default for UiStrings {
    fn default() -> Self {
        Self {
            toggle_main: "Show / Hide Main Window".into(),
            toggle_mini: "Mini Player".into(),
            lyrics_show: "Show Desktop Lyrics".into(),
            lyrics_hide: "Hide Desktop Lyrics".into(),
            lyrics_lock: "Lock Desktop Lyrics".into(),
            lyrics_unlock: "Unlock Desktop Lyrics".into(),
            play: "Play".into(),
            pause: "Pause".into(),
            play_pause: "Play / Pause".into(),
            prev: "Previous".into(),
            next: "Next".into(),
            quit: "Quit".into(),
        }
    }
}

static CURRENT: OnceLock<RwLock<UiStrings>> = OnceLock::new();

pub fn get() -> UiStrings {
    CURRENT
        .get_or_init(|| RwLock::new(UiStrings::default()))
        .read()
        .map(|guard| guard.clone())
        .unwrap_or_default()
}

fn store(strings: UiStrings) {
    let lock = CURRENT.get_or_init(|| RwLock::new(UiStrings::default()));
    if let Ok(mut guard) = lock.write() {
        *guard = strings;
    }
}

#[command]
pub fn native_set_ui_strings(
    app: tauri::AppHandle,
    strings: UiStrings,
) -> Result<(), String> {
    store(strings);
    let current = get();
    crate::native::apply_ui_strings(&app, &current);
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn defaults_are_english_and_overridable() {
        let defaults = UiStrings::default();
        assert_eq!(defaults.play, "Play");
        assert_eq!(defaults.toggle_main, "Show / Hide Main Window");
        assert!(!defaults.lyrics_show.is_empty());
    }
}
