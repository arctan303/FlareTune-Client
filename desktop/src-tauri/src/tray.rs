//! System tray icon & context menu for FlareTune Desktop.
//!
//! - Left click toggles main window show/hide.
//! - Right-click menu exposes main window toggle, mini-player toggle, desktop lyrics
//!   toggle & click-through lock/unlock, media controls (play/pause, prev, next), and quit.
//! - Labels come from `ui_strings` pushed by the webview and update live on language switch.

use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, OnceLock};
use std::time::Instant;

use tauri::menu::{Menu, MenuItem, PredefinedMenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};
use tauri::{AppHandle, Emitter, Manager, Wry};

use crate::models::MediaKeyEvent;
use crate::native::{
    set_lyrics_click_through_internal, toggle_lyrics_window_internal, toggle_mini_window_internal,
    NativeState,
};
use crate::ui_strings::UiStrings;

const TRAY_ID: &str = "flaretune-tray";

const MENU_TOGGLE_MAIN: &str = "tray_toggle_main";
const MENU_TOGGLE_MINI: &str = "tray_toggle_mini";
const MENU_TOGGLE_LYRICS: &str = "tray_toggle_lyrics";
const MENU_TOGGLE_LYRICS_LOCK: &str = "tray_toggle_lyrics_lock";
const MENU_MEDIA_PLAY_PAUSE: &str = "tray_media_play_pause";
const MENU_MEDIA_PREV: &str = "tray_media_prev";
const MENU_MEDIA_NEXT: &str = "tray_media_next";
const MENU_QUIT: &str = "tray_quit";

pub struct TrayMenuHandles {
    pub tray: TrayIcon<Wry>,
    toggle_main: MenuItem<Wry>,
    toggle_mini: MenuItem<Wry>,
    toggle_lyrics: MenuItem<Wry>,
    toggle_lyrics_lock: MenuItem<Wry>,
    media_play_pause: MenuItem<Wry>,
    media_prev: MenuItem<Wry>,
    media_next: MenuItem<Wry>,
    quit: MenuItem<Wry>,
    last_playing: AtomicBool,
    has_synced_playing: AtomicBool,
    lyrics_visible: AtomicBool,
    lyrics_click_through: AtomicBool,
}

impl TrayMenuHandles {
    pub fn sync_tooltip(&self, text: &str) {
        let _ = self.tray.set_tooltip(Some(text));
    }

    /// Refresh every menu label from `strings`, preserving state-dependent variants.
    pub fn apply_strings(&self, strings: &UiStrings) {
        let _ = self.toggle_main.set_text(&strings.toggle_main);
        let _ = self.toggle_mini.set_text(&strings.toggle_mini);
        let _ = self.media_prev.set_text(&strings.prev);
        let _ = self.media_next.set_text(&strings.next);
        let _ = self.quit.set_text(&strings.quit);
        self.apply_lyrics_strings(strings);
        self.apply_play_pause_strings(strings);
    }

    fn apply_lyrics_strings(&self, strings: &UiStrings) {
        let visible = self.lyrics_visible.load(Ordering::Acquire);
        let click_through = self.lyrics_click_through.load(Ordering::Acquire);
        let lyrics_label = if visible {
            &strings.lyrics_hide
        } else {
            &strings.lyrics_show
        };
        let lock_label = if click_through {
            &strings.lyrics_unlock
        } else {
            &strings.lyrics_lock
        };
        let _ = self.toggle_lyrics.set_text(lyrics_label);
        let _ = self.toggle_lyrics_lock.set_text(lock_label);
    }

    fn apply_play_pause_strings(&self, strings: &UiStrings) {
        let is_playing = self.last_playing.load(Ordering::Acquire);
        let label = if is_playing {
            &strings.pause
        } else {
            &strings.play
        };
        let _ = self.media_play_pause.set_text(label);
    }

    pub fn sync_lyrics_state(&self, visible: bool, click_through: bool) {
        self.lyrics_visible.store(visible, Ordering::Release);
        self.lyrics_click_through
            .store(click_through, Ordering::Release);
        self.apply_lyrics_strings(&crate::ui_strings::get());
    }

    pub fn sync_playing(&self, is_playing: bool) {
        let was_synced = self.has_synced_playing.swap(true, Ordering::AcqRel);
        let prev = self.last_playing.swap(is_playing, Ordering::AcqRel);
        if was_synced && prev == is_playing {
            return;
        }
        self.apply_play_pause_strings(&crate::ui_strings::get());
    }
}

/// Resolve dynamic tray labels for the active language (unit-test helper).
#[cfg(test)]
pub fn resolve_tray_labels(
    strings: &UiStrings,
    visible: bool,
    click_through: bool,
    playing: bool,
) -> [&str; 4] {
    [
        if visible {
            &strings.lyrics_hide
        } else {
            &strings.lyrics_show
        },
        if click_through {
            &strings.lyrics_unlock
        } else {
            &strings.lyrics_lock
        },
        if playing { &strings.pause } else { &strings.play },
        &strings.play_pause,
    ]
}

/// Toggle main window visibility: hide if visible & not minimized, otherwise restore & focus.
pub fn toggle_main_window(app: &AppHandle) {
    let Some(main_win) = app.get_webview_window("main") else {
        return;
    };
    let is_visible = main_win.is_visible().unwrap_or(false);
    let is_minimized = main_win.is_minimized().unwrap_or(false);

    if is_visible && !is_minimized {
        let _ = main_win.hide();
    } else {
        let _ = main_win.unminimize();
        let _ = main_win.show();
        let _ = main_win.set_focus();
        if let Some(native) = app.try_state::<Arc<NativeState>>() {
            native.ensure_taskbar_attached(app);
        }
    }
}

/// Build and attach the FlareTune system tray icon & context menu.
pub fn init_system_tray(
    app: &AppHandle,
    native_state: Arc<NativeState>,
) -> tauri::Result<TrayMenuHandles> {
    let strings = crate::ui_strings::get();
    let item_main =
        MenuItem::with_id(app, MENU_TOGGLE_MAIN, &strings.toggle_main, true, None::<&str>)?;
    let item_mini =
        MenuItem::with_id(app, MENU_TOGGLE_MINI, &strings.toggle_mini, true, None::<&str>)?;
    let sep1 = PredefinedMenuItem::separator(app)?;
    let item_lyrics =
        MenuItem::with_id(app, MENU_TOGGLE_LYRICS, &strings.lyrics_show, true, None::<&str>)?;
    let item_lyrics_lock = MenuItem::with_id(
        app,
        MENU_TOGGLE_LYRICS_LOCK,
        &strings.lyrics_lock,
        true,
        None::<&str>,
    )?;
    let sep2 = PredefinedMenuItem::separator(app)?;
    let item_play_pause =
        MenuItem::with_id(app, MENU_MEDIA_PLAY_PAUSE, &strings.play_pause, true, None::<&str>)?;
    let item_prev = MenuItem::with_id(app, MENU_MEDIA_PREV, &strings.prev, true, None::<&str>)?;
    let item_next = MenuItem::with_id(app, MENU_MEDIA_NEXT, &strings.next, true, None::<&str>)?;
    let sep3 = PredefinedMenuItem::separator(app)?;
    let item_quit = MenuItem::with_id(app, MENU_QUIT, &strings.quit, true, None::<&str>)?;

    let menu = Menu::with_items(
        app,
        &[
            &item_main,
            &item_mini,
            &sep1,
            &item_lyrics,
            &item_lyrics_lock,
            &sep2,
            &item_play_pause,
            &item_prev,
            &item_next,
            &sep3,
            &item_quit,
        ],
    )?;

    let native_for_menu = Arc::clone(&native_state);

    let tray = TrayIconBuilder::with_id(TRAY_ID)
        .icon(tauri::include_image!("icons/32x32.png"))
        .tooltip("FlareTune")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(move |app_handle, event| {
            let id = event.id().as_ref();
            match id {
                MENU_TOGGLE_MAIN => {
                    toggle_main_window(app_handle);
                }
                MENU_TOGGLE_MINI => {
                    let app_bg = app_handle.clone();
                    let native_bg = Arc::clone(&native_for_menu);
                    tauri::async_runtime::spawn_blocking(move || {
                        let _ = toggle_mini_window_internal(&app_bg, &native_bg, None, None);
                    });
                }
                MENU_TOGGLE_LYRICS => {
                    let app_bg = app_handle.clone();
                    let native_bg = Arc::clone(&native_for_menu);
                    tauri::async_runtime::spawn_blocking(move || {
                        let _ = toggle_lyrics_window_internal(&app_bg, &native_bg, None);
                    });
                }
                MENU_TOGGLE_LYRICS_LOCK => {
                    let next_locked = !native_for_menu.lyrics_state().click_through;
                    let _ = set_lyrics_click_through_internal(
                        app_handle,
                        &native_for_menu,
                        next_locked,
                    );
                }
                MENU_MEDIA_PLAY_PAUSE => {
                    let _ = app_handle.emit(
                        "native://media-key",
                        MediaKeyEvent {
                            action: "play_pause".to_string(),
                        },
                    );
                }
                MENU_MEDIA_PREV => {
                    let _ = app_handle.emit(
                        "native://media-key",
                        MediaKeyEvent {
                            action: "prev".to_string(),
                        },
                    );
                }
                MENU_MEDIA_NEXT => {
                    let _ = app_handle.emit(
                        "native://media-key",
                        MediaKeyEvent {
                            action: "next".to_string(),
                        },
                    );
                }
                MENU_QUIT => {
                    crate::quit_app(app_handle);
                }
                _ => {}
            }
        })
        .on_tray_icon_event(|tray_icon, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                // A double-click delivers two `Click(Up)` events; debounce so it toggles once.
                if take_single_click_slot() {
                    toggle_main_window(tray_icon.app_handle());
                }
            }
        })
        .build(app)?;

    Ok(TrayMenuHandles {
        tray,
        toggle_main: item_main,
        toggle_mini: item_mini,
        toggle_lyrics: item_lyrics,
        toggle_lyrics_lock: item_lyrics_lock,
        media_play_pause: item_play_pause,
        media_prev: item_prev,
        media_next: item_next,
        quit: item_quit,
        last_playing: AtomicBool::new(false),
        has_synced_playing: AtomicBool::new(false),
        lyrics_visible: AtomicBool::new(false),
        lyrics_click_through: AtomicBool::new(false),
    })
}

/// Returns true when this left-click should trigger the single-click action.
/// Two `Click(Up)` events within 350ms count as one double-click action.
fn take_single_click_slot() -> bool {
    static START: OnceLock<Instant> = OnceLock::new();
    static LAST_MS: AtomicU64 = AtomicU64::new(u64::MAX);
    let now = START.get_or_init(Instant::now).elapsed().as_millis() as u64;
    let prev = LAST_MS.swap(now, Ordering::AcqRel);
    prev == u64::MAX || now.saturating_sub(prev) > 350
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn tray_labels_follow_language_and_state() {
        let strings = UiStrings::default();
        let labels = resolve_tray_labels(&strings, true, false, true);
        assert_eq!(labels[0], strings.lyrics_hide);
        assert_eq!(labels[1], strings.lyrics_lock);
        assert_eq!(labels[2], strings.pause);
        assert_eq!(labels[3], strings.play_pause);
    }
}
