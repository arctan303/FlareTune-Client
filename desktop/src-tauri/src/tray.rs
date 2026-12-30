//! System tray icon & context menu for FlareTune Desktop.
//!
//! - Left click toggles main window show/hide.
//! - Right-click menu exposes main window toggle, mini-player toggle, desktop lyrics
//!   toggle & click-through lock/unlock, media controls (play/pause, prev, next), and quit.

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
    pub toggle_lyrics: MenuItem<Wry>,
    pub toggle_lyrics_lock: MenuItem<Wry>,
    pub media_play_pause: MenuItem<Wry>,
    last_playing: AtomicBool,
    has_synced_playing: AtomicBool,
}

impl TrayMenuHandles {
    pub fn sync_tooltip(&self, text: &str) {
        let _ = self.tray.set_tooltip(Some(text));
    }

    pub fn sync_lyrics_state(&self, visible: bool, click_through: bool) {
        let lyrics_label = if visible {
            "隐藏桌面歌词"
        } else {
            "显示桌面歌词"
        };
        let lock_label = if click_through {
            "解锁桌面歌词"
        } else {
            "锁定桌面歌词"
        };
        let _ = self.toggle_lyrics.set_text(lyrics_label);
        let _ = self.toggle_lyrics_lock.set_text(lock_label);
    }

    pub fn sync_playing(&self, is_playing: bool) {
        let was_synced = self.has_synced_playing.swap(true, Ordering::AcqRel);
        let prev = self.last_playing.swap(is_playing, Ordering::AcqRel);
        if was_synced && prev == is_playing {
            return;
        }
        let label = if is_playing { "暂停" } else { "播放" };
        let _ = self.media_play_pause.set_text(label);
    }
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
    let item_main = MenuItem::with_id(app, MENU_TOGGLE_MAIN, "显示 / 隐藏主窗口", true, None::<&str>)?;
    let item_mini = MenuItem::with_id(app, MENU_TOGGLE_MINI, "迷你播放器", true, None::<&str>)?;
    let sep1 = PredefinedMenuItem::separator(app)?;
    let item_lyrics = MenuItem::with_id(app, MENU_TOGGLE_LYRICS, "显示桌面歌词", true, None::<&str>)?;
    let item_lyrics_lock = MenuItem::with_id(
        app,
        MENU_TOGGLE_LYRICS_LOCK,
        "锁定桌面歌词",
        true,
        None::<&str>,
    )?;
    let sep2 = PredefinedMenuItem::separator(app)?;
    let item_play_pause =
        MenuItem::with_id(app, MENU_MEDIA_PLAY_PAUSE, "播放 / 暂停", true, None::<&str>)?;
    let item_prev = MenuItem::with_id(app, MENU_MEDIA_PREV, "上一首", true, None::<&str>)?;
    let item_next = MenuItem::with_id(app, MENU_MEDIA_NEXT, "下一首", true, None::<&str>)?;
    let sep3 = PredefinedMenuItem::separator(app)?;
    let item_quit = MenuItem::with_id(app, MENU_QUIT, "退出程序", true, None::<&str>)?;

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
        toggle_lyrics: item_lyrics,
        toggle_lyrics_lock: item_lyrics_lock,
        media_play_pause: item_play_pause,
        last_playing: AtomicBool::new(false),
        has_synced_playing: AtomicBool::new(false),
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
