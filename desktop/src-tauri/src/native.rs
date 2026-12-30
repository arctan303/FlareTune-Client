use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::{Arc, Condvar, Mutex as StdMutex};
use std::time::Duration;

use parking_lot::{Mutex, RwLock};
use tauri::{
    AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, PhysicalSize, State, WebviewWindow,
};

use crate::models::{
    IpcError, LyricsSyncEvent, LyricsUnlockHoverEvent, LyricsWindowState, MediaKeyEvent,
    MicaResult, MiniWindowState, NativePrefs, PlaybackStatus, UnifiedTrack, WindowBounds,
    WindowBoundsStore,
};
use crate::taskbar::TaskbarController;
use crate::tray::TrayMenuHandles;

const LYRICS_DEFAULT_WIDTH: u32 = 960;
const LYRICS_DEFAULT_HEIGHT: u32 = 160;
const LYRICS_MIN_WIDTH: u32 = 420;
const LYRICS_MIN_HEIGHT: u32 = 88;
const LYRICS_BOTTOM_MARGIN_LOGICAL: i32 = 64;

const MINI_WIDTH_LOGICAL: f64 = 360.0;
const MINI_COMPACT_HEIGHT_LOGICAL: f64 = 78.0;
const MINI_EXPANDED_HEIGHT_LOGICAL: f64 = 136.0;
const MINI_EDGE_MARGIN_LOGICAL: i32 = 24;

const UNLOCK_HOTZONE_WIDTH_LOGICAL: f64 = 140.0;
const UNLOCK_HOTZONE_HEIGHT_LOGICAL: f64 = 36.0;
const UNLOCK_HOTZONE_HYSTERESIS_LOGICAL: f64 = 8.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ManagedWindowKind {
    Lyrics,
    Mini,
}

#[derive(Debug, Clone, Copy, PartialEq)]
pub struct WorkAreaRect {
    pub x: i32,
    pub y: i32,
    pub width: u32,
    pub height: u32,
    pub scale_factor: f64,
}

pub struct NativeState {
    prefs_file: PathBuf,
    bounds_file: PathBuf,
    lyrics_visible: AtomicBool,
    lyrics_click_through: AtomicBool,
    lyrics_unlock_hovered: AtomicBool,
    lyrics_fullscreen_hidden: AtomicBool,
    lyrics_visibility_lock: Mutex<()>,
    mini_visible: AtomicBool,
    mini_expanded: AtomicBool,
    quitting: AtomicBool,
    prefs: RwLock<NativePrefs>,
    bounds: Mutex<WindowBoundsStore>,
    bounds_save_gen: AtomicU64,
    current_smtc_track_id: Mutex<Option<String>>,
    last_smtc_playback: Mutex<Option<(PlaybackStatus, f64, std::time::Instant)>>,
    taskbar: TaskbarController,
    tray_handles: Mutex<Option<TrayMenuHandles>>,
    hover_wake: Arc<(StdMutex<()>, Condvar)>,
    #[cfg(target_os = "windows")]
    smtc: Mutex<Option<souvlaki::MediaControls>>,
}

impl NativeState {
    pub fn new(app_data_dir: PathBuf) -> Self {
        let prefs_file = app_data_dir.join("native_prefs.json");
        let bounds_file = app_data_dir.join("window_bounds.json");

        let loaded_prefs = load_json_or_default::<NativePrefs>(&prefs_file);
        let loaded_bounds = load_json_or_default::<WindowBoundsStore>(&bounds_file);

        Self {
            prefs_file,
            bounds_file,
            lyrics_visible: AtomicBool::new(false),
            lyrics_click_through: AtomicBool::new(false),
            lyrics_unlock_hovered: AtomicBool::new(false),
            lyrics_fullscreen_hidden: AtomicBool::new(false),
            lyrics_visibility_lock: Mutex::new(()),
            mini_visible: AtomicBool::new(false),
            mini_expanded: AtomicBool::new(false),
            quitting: AtomicBool::new(false),
            prefs: RwLock::new(loaded_prefs),
            bounds: Mutex::new(loaded_bounds),
            bounds_save_gen: AtomicU64::new(0),
            current_smtc_track_id: Mutex::new(None),
            last_smtc_playback: Mutex::new(None),
            taskbar: TaskbarController::new(),
            tray_handles: Mutex::new(None),
            hover_wake: Arc::new((StdMutex::new(()), Condvar::new())),
            #[cfg(target_os = "windows")]
            smtc: Mutex::new(None),
        }
    }

    pub fn set_tray_handles(&self, handles: TrayMenuHandles) {
        let lyrics = self.lyrics_state();
        handles.sync_lyrics_state(lyrics.visible, lyrics.click_through);
        *self.tray_handles.lock() = Some(handles);
    }

    pub fn init_taskbar(&self, app: &AppHandle) {
        self.taskbar.init(app);
    }

    pub fn is_quitting(&self) -> bool {
        self.quitting.load(Ordering::Acquire)
    }

    pub fn set_quitting(&self, quitting: bool) {
        self.quitting.store(quitting, Ordering::Release);
    }

    pub fn prefs(&self) -> NativePrefs {
        self.prefs.read().clone()
    }

    pub fn close_to_tray(&self) -> bool {
        self.prefs.read().close_to_tray
    }

    pub fn auto_hide_fullscreen(&self) -> bool {
        self.prefs.read().auto_hide_fullscreen
    }

    pub fn set_close_to_tray(&self, enabled: bool) -> NativePrefs {
        let updated = {
            let mut guard = self.prefs.write();
            guard.close_to_tray = enabled;
            guard.clone()
        };
        persist_json(&self.prefs_file, &updated);
        updated
    }

    pub fn set_auto_hide_fullscreen(&self, enabled: bool) -> NativePrefs {
        let updated = {
            let mut guard = self.prefs.write();
            guard.auto_hide_fullscreen = enabled;
            guard.clone()
        };
        persist_json(&self.prefs_file, &updated);
        updated
    }

    pub fn lyrics_state(&self) -> LyricsWindowState {
        LyricsWindowState {
            visible: self.lyrics_visible.load(Ordering::Acquire),
            click_through: self.lyrics_click_through.load(Ordering::Acquire),
        }
    }

    pub fn set_lyrics_visible(&self, visible: bool) -> LyricsWindowState {
        self.lyrics_visible.store(visible, Ordering::Release);
        if !visible {
            self.lyrics_fullscreen_hidden.store(false, Ordering::Release);
            self.lyrics_unlock_hovered.store(false, Ordering::Release);
        }
        let state = self.lyrics_state();
        if let Some(handles) = self.tray_handles.lock().as_ref() {
            handles.sync_lyrics_state(state.visible, state.click_through);
        }
        self.wake_hover_watcher();
        state
    }

    pub fn set_lyrics_click_through(&self, enabled: bool) -> LyricsWindowState {
        self.lyrics_click_through.store(enabled, Ordering::Release);
        if !enabled {
            self.lyrics_unlock_hovered.store(false, Ordering::Release);
        }
        let state = self.lyrics_state();
        if let Some(handles) = self.tray_handles.lock().as_ref() {
            handles.sync_lyrics_state(state.visible, state.click_through);
        }
        self.wake_hover_watcher();
        state
    }

    pub fn mini_state(&self) -> MiniWindowState {
        MiniWindowState {
            visible: self.mini_visible.load(Ordering::Acquire),
            expanded: self.mini_expanded.load(Ordering::Acquire),
        }
    }

    pub fn set_mini_visible(&self, visible: bool) -> MiniWindowState {
        self.mini_visible.store(visible, Ordering::Release);
        self.mini_state()
    }

    pub fn set_mini_expanded(&self, expanded: bool) -> MiniWindowState {
        self.mini_expanded.store(expanded, Ordering::Release);
        self.mini_state()
    }

    fn wake_hover_watcher(&self) {
        let (_lock, cvar) = &*self.hover_wake;
        cvar.notify_all();
    }

    fn should_poll_unlock_hotzone(&self) -> bool {
        self.lyrics_visible.load(Ordering::Acquire)
            && self.lyrics_click_through.load(Ordering::Acquire)
            && !self.lyrics_fullscreen_hidden.load(Ordering::Acquire)
    }

    /// Initialize Windows SMTC (System Media Transport Controls) attached to the main window HWND.
    pub fn init_smtc(&self, app: &AppHandle) {
        #[cfg(target_os = "windows")]
        {
            use souvlaki::{MediaControlEvent, MediaControls, PlatformConfig};

            let hwnd_ptr = app
                .get_webview_window("main")
                .and_then(|w| w.hwnd().ok())
                .map(|h| h.0 as *mut std::ffi::c_void);

            let config = PlatformConfig {
                dbus_name: "flaretune",
                display_name: "FlareTune",
                hwnd: hwnd_ptr,
            };

            match MediaControls::new(config) {
                Ok(mut controls) => {
                    let app_clone = app.clone();
                    if let Err(err) = controls.attach(move |event: MediaControlEvent| {
                        let action = match event {
                            MediaControlEvent::Play => Some("play"),
                            MediaControlEvent::Pause => Some("pause"),
                            MediaControlEvent::Toggle => Some("play_pause"),
                            MediaControlEvent::Next => Some("next"),
                            MediaControlEvent::Previous => Some("prev"),
                            MediaControlEvent::Stop => Some("stop"),
                            _ => None,
                        };
                        if let Some(act) = action {
                            let _ = app_clone.emit(
                                "native://media-key",
                                MediaKeyEvent {
                                    action: act.to_string(),
                                },
                            );
                        }
                    }) {
                        eprintln!("[flaretune] SMTC attach failed: {err:?}");
                    } else {
                        *self.smtc.lock() = Some(controls);
                    }
                }
                Err(err) => {
                    eprintln!("[flaretune] SMTC unavailable: {err:?}");
                }
            }
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = app;
        }
    }

    /// Update SMTC metadata when the active track changes (with optional `file://` cover URL).
    pub fn update_smtc_metadata(
        &self,
        track: Option<&UnifiedTrack>,
        cover_file_url: Option<&str>,
    ) {
        {
            let mut active = self.current_smtc_track_id.lock();
            *active = track.map(|t| t.id.clone());
        }
        self.apply_smtc_metadata(track, cover_file_url);
    }

    /// Apply a freshly materialized cover art file URL only if `track.id` is still the active track.
    pub fn update_smtc_cover_if_current(&self, track: &UnifiedTrack, cover_file_url: &str) {
        let is_current = self.current_smtc_track_id.lock().as_deref() == Some(track.id.as_str());
        if is_current {
            self.apply_smtc_metadata(Some(track), Some(cover_file_url));
        }
    }

    fn apply_smtc_metadata(&self, track: Option<&UnifiedTrack>, cover_file_url: Option<&str>) {
        *self.last_smtc_playback.lock() = None;
        #[cfg(target_os = "windows")]
        {
            use souvlaki::MediaMetadata;

            let mut guard = self.smtc.lock();
            if let Some(controls) = guard.as_mut() {
                if let Some(t) = track {
                    let title = t.display_title.as_deref().unwrap_or(&t.title);
                    let duration = t
                        .duration
                        .filter(|d| d.is_finite() && *d > 0.0)
                        .map(Duration::from_secs_f64);
                    let _ = controls.set_metadata(MediaMetadata {
                        title: Some(title),
                        album: if t.album.is_empty() {
                            None
                        } else {
                            Some(t.album.as_str())
                        },
                        artist: if t.artist.is_empty() {
                            None
                        } else {
                            Some(t.artist.as_str())
                        },
                        duration,
                        cover_url: cover_file_url,
                    });
                } else {
                    let _ = controls.set_metadata(MediaMetadata::default());
                }
            }
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (track, cover_file_url);
        }
    }

    /// Update SMTC playback status, taskbar thumbnail button state, and tray play/pause label.
    pub fn update_playback_state(&self, app: &AppHandle, status: PlaybackStatus, position_sec: f64) {
        let is_playing = matches!(status, PlaybackStatus::Playing);
        self.taskbar.set_playing(app, is_playing);
        if let Some(handles) = self.tray_handles.lock().as_ref() {
            handles.sync_playing(is_playing);
        }
        self.update_smtc_playback(status, position_sec);
    }

    /// Update SMTC playback status and timeline position (throttled when unchanged).
    pub fn update_smtc_playback(&self, status: PlaybackStatus, position_sec: f64) {
        #[cfg(target_os = "windows")]
        {
            use souvlaki::{MediaPlayback, MediaPosition};

            let now = std::time::Instant::now();
            {
                let mut last_guard = self.last_smtc_playback.lock();
                if let Some((last_status, last_pos, last_at)) = *last_guard {
                    let same_status = last_status == status;
                    let expected_pos = if matches!(last_status, PlaybackStatus::Playing) {
                        last_pos + now.duration_since(last_at).as_secs_f64()
                    } else {
                        last_pos
                    };
                    let jump_threshold = if matches!(status, PlaybackStatus::Playing) {
                        1.5
                    } else {
                        0.25
                    };
                    let jumped = (position_sec - expected_pos).abs() > jump_threshold;
                    let stale = matches!(status, PlaybackStatus::Playing)
                        && now.duration_since(last_at) >= Duration::from_secs(5);
                    if same_status && !jumped && !stale {
                        return;
                    }
                }
                *last_guard = Some((status, position_sec, now));
            }

            let mut guard = self.smtc.lock();
            if let Some(controls) = guard.as_mut() {
                let pos = if position_sec.is_finite() && position_sec >= 0.0 {
                    Some(MediaPosition(Duration::from_secs_f64(position_sec)))
                } else {
                    None
                };
                let playback = match status {
                    PlaybackStatus::Playing => MediaPlayback::Playing { progress: pos },
                    PlaybackStatus::Paused | PlaybackStatus::Loading => {
                        MediaPlayback::Paused { progress: pos }
                    }
                    PlaybackStatus::Idle | PlaybackStatus::Ended | PlaybackStatus::Error => {
                        MediaPlayback::Stopped
                    }
                };
                let _ = controls.set_playback(playback);
            }
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (status, position_sec);
        }
    }

    /// Record a window's latest geometry and debounce-persist to `window_bounds.json`.
    pub fn record_window_bounds(self: &Arc<Self>, kind: ManagedWindowKind, bounds: WindowBounds) {
        if !is_plausible_bounds(&bounds) {
            return;
        }
        {
            let mut store = self.bounds.lock();
            match kind {
                ManagedWindowKind::Lyrics => store.lyrics = Some(bounds),
                ManagedWindowKind::Mini => store.mini = Some(bounds),
            }
        }
        let gen = self.bounds_save_gen.fetch_add(1, Ordering::AcqRel) + 1;
        let state_clone = Arc::clone(self);
        tauri::async_runtime::spawn(async move {
            tokio::time::sleep(Duration::from_millis(350)).await;
            if state_clone.bounds_save_gen.load(Ordering::Acquire) == gen {
                let snapshot = state_clone.bounds.lock().clone();
                persist_json(&state_clone.bounds_file, &snapshot);
            }
        });
    }

    pub fn saved_bounds(&self, kind: ManagedWindowKind) -> Option<WindowBounds> {
        let store = self.bounds.lock();
        match kind {
            ManagedWindowKind::Lyrics => store.lyrics,
            ManagedWindowKind::Mini => store.mini,
        }
    }
}

// --- Windows Win32 Helpers ---

/// Apply `WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW` to the desktop lyrics window so it never steals focus.
pub fn configure_lyrics_window_styles(window: &WebviewWindow) {
    #[cfg(target_os = "windows")]
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            GetWindowLongW, SetWindowLongW, SetWindowPos, GWL_EXSTYLE, SWP_FRAMECHANGED,
            SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE, SWP_NOZORDER, WS_EX_NOACTIVATE,
            WS_EX_TOOLWINDOW,
        };

        if let Ok(raw_hwnd) = window.hwnd() {
            let hwnd = HWND(raw_hwnd.0);
            unsafe {
                let ex_style = GetWindowLongW(hwnd, GWL_EXSTYLE);
                let target =
                    ex_style | (WS_EX_NOACTIVATE.0 as i32) | (WS_EX_TOOLWINDOW.0 as i32);
                if target != ex_style {
                    let _ = SetWindowLongW(hwnd, GWL_EXSTYLE, target);
                    let _ = SetWindowPos(
                        hwnd,
                        None,
                        0,
                        0,
                        0,
                        0,
                        SWP_NOMOVE
                            | SWP_NOSIZE
                            | SWP_NOZORDER
                            | SWP_NOACTIVATE
                            | SWP_FRAMECHANGED,
                    );
                }
            }
        }
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = window;
    }
}

/// Show a window as topmost without activating it or stealing foreground focus.
pub fn show_window_no_activate(window: &WebviewWindow) -> Result<(), IpcError> {
    #[cfg(target_os = "windows")]
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            SetWindowPos, ShowWindow, HWND_TOPMOST, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
            SWP_SHOWWINDOW, SW_SHOWNOACTIVATE,
        };

        configure_lyrics_window_styles(window);
        if let Ok(raw_hwnd) = window.hwnd() {
            let hwnd = HWND(raw_hwnd.0);
            unsafe {
                let _ = ShowWindow(hwnd, SW_SHOWNOACTIVATE);
                let _ = SetWindowPos(
                    hwnd,
                    Some(HWND_TOPMOST),
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_SHOWWINDOW,
                );
            }
            return Ok(());
        }
    }

    window
        .show()
        .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to show window: {e}")))?;
    let _ = window.set_always_on_top(true);
    Ok(())
}

/// Unconditionally hide a managed topmost window immediately.
///
/// On Windows, `show_window_no_activate` displays the HWND directly via Win32
/// `ShowWindow(SW_SHOWNOACTIVATE)` / `SetWindowPos(SWP_SHOWWINDOW)`, bypassing tao's
/// internal visibility flag. Calling only `window.hide()` can therefore leave the
/// transparent WebView2 HWND visible on screen frozen on its last frame. We invoke
/// `window.hide()` to sync tao state AND forcefully hide the Win32 HWND via
/// `ShowWindow(SW_HIDE)` + `SetWindowPos(SWP_HIDEWINDOW)`.
pub fn hide_window_force(window: &WebviewWindow) -> Result<(), IpcError> {
    #[cfg(target_os = "windows")]
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            SetWindowPos, ShowWindow, SWP_HIDEWINDOW, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
            SWP_NOZORDER, SW_HIDE,
        };

        let _ = window.hide();
        if let Ok(raw_hwnd) = window.hwnd() {
            let hwnd = HWND(raw_hwnd.0);
            unsafe {
                let _ = ShowWindow(hwnd, SW_HIDE);
                let _ = SetWindowPos(
                    hwnd,
                    None,
                    0,
                    0,
                    0,
                    0,
                    SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_NOZORDER | SWP_HIDEWINDOW,
                );
            }
            return Ok(());
        }
    }

    window
        .hide()
        .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to hide window: {e}")))
}

/// Pure geometric check for whether physical cursor `(px, py)` falls inside the top-center
/// unlock hotzone of a lyrics window rect `(left, top, right, bottom)`.
pub fn point_in_unlock_hotzone(
    px: i32,
    py: i32,
    rect_left: i32,
    rect_top: i32,
    rect_right: i32,
    rect_bottom: i32,
    scale_factor: f64,
    was_hovered: bool,
) -> bool {
    let scale = if scale_factor.is_finite() && scale_factor > 0.25 {
        scale_factor
    } else {
        1.0
    };
    let pad = if was_hovered {
        (UNLOCK_HOTZONE_HYSTERESIS_LOGICAL * scale).round() as i32
    } else {
        0
    };
    let half_w = ((UNLOCK_HOTZONE_WIDTH_LOGICAL * scale) * 0.5).round() as i32 + pad;
    let zone_h = (UNLOCK_HOTZONE_HEIGHT_LOGICAL * scale).round() as i32 + pad;

    let center_x = rect_left + (rect_right - rect_left) / 2;
    let zone_left = (center_x - half_w).max(rect_left);
    let zone_right = (center_x + half_w).min(rect_right);
    let zone_top = rect_top;
    let zone_bottom = (rect_top + zone_h).min(rect_bottom);

    px >= zone_left && px <= zone_right && py >= zone_top && py <= zone_bottom
}

#[cfg(target_os = "windows")]
fn query_cursor_in_lyrics_hotzone(window: &WebviewWindow, was_hovered: bool) -> Option<bool> {
    use windows::Win32::Foundation::{HWND, POINT, RECT};
    use windows::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetWindowRect};

    let raw_hwnd = window.hwnd().ok()?;
    let hwnd = HWND(raw_hwnd.0);
    let scale = window.scale_factor().unwrap_or(1.0);

    let mut pt = POINT::default();
    let mut rect = RECT::default();
    unsafe {
        GetCursorPos(&mut pt).ok()?;
        GetWindowRect(hwnd, &mut rect).ok()?;
    }

    Some(point_in_unlock_hotzone(
        pt.x,
        pt.y,
        rect.left,
        rect.top,
        rect.right,
        rect.bottom,
        scale,
        was_hovered,
    ))
}

#[cfg(target_os = "windows")]
fn is_fullscreen_app_active() -> bool {
    use windows::Win32::UI::Shell::{
        SHQueryUserNotificationState, QUNS_BUSY, QUNS_PRESENTATION_MODE,
        QUNS_RUNNING_D3D_FULL_SCREEN,
    };

    unsafe {
        match SHQueryUserNotificationState() {
            Ok(state) => {
                state == QUNS_RUNNING_D3D_FULL_SCREEN
                    || state == QUNS_BUSY
                    || state == QUNS_PRESENTATION_MODE
            }
            Err(_) => false,
        }
    }
}

#[cfg(not(target_os = "windows"))]
fn is_fullscreen_app_active() -> bool {
    false
}

/// Start background threads for:
/// 1. 40ms `GetCursorPos` unlock hotzone polling (parked on Condvar with 0% CPU when not `visible && locked`)
/// 2. 1.5s `SHQueryUserNotificationState` fullscreen/game auto-hide watcher
pub fn start_native_watchers(app: AppHandle, native: Arc<NativeState>) {
    // 1. Unlock hotzone watcher (Windows only)
    #[cfg(target_os = "windows")]
    {
        let app_hover = app.clone();
        let native_hover = Arc::clone(&native);
        let _ = std::thread::Builder::new()
            .name("flaretune-lyrics-hotzone".into())
            .spawn(move || {
                loop {
                    // Park silently while lyrics is not visible + locked
                    if !native_hover.should_poll_unlock_hotzone() {
                        if native_hover
                            .lyrics_unlock_hovered
                            .swap(false, Ordering::AcqRel)
                        {
                            let _ = app_hover.emit_to(
                                "lyrics",
                                "lyrics://unlock-hover",
                                LyricsUnlockHoverEvent { hovered: false },
                            );
                        }
                        let (lock, cvar) = &*native_hover.hover_wake;
                        let guard = lock.lock().unwrap_or_else(|e| e.into_inner());
                        if !native_hover.should_poll_unlock_hotzone() {
                            drop(cvar.wait(guard));
                        }
                        continue;
                    }

                    if let Some(window) = app_hover.get_webview_window("lyrics") {
                        let was_hovered =
                            native_hover.lyrics_unlock_hovered.load(Ordering::Acquire);
                        if let Some(in_zone) = query_cursor_in_lyrics_hotzone(&window, was_hovered)
                        {
                            if in_zone && !was_hovered {
                                native_hover
                                    .lyrics_unlock_hovered
                                    .store(true, Ordering::Release);
                                let _ = window.set_ignore_cursor_events(false);
                                let _ = app_hover.emit_to(
                                    "lyrics",
                                    "lyrics://unlock-hover",
                                    LyricsUnlockHoverEvent { hovered: true },
                                );
                            } else if !in_zone && was_hovered {
                                native_hover
                                    .lyrics_unlock_hovered
                                    .store(false, Ordering::Release);
                                if native_hover.lyrics_click_through.load(Ordering::Acquire) {
                                    let _ = window.set_ignore_cursor_events(true);
                                }
                                let _ = app_hover.emit_to(
                                    "lyrics",
                                    "lyrics://unlock-hover",
                                    LyricsUnlockHoverEvent { hovered: false },
                                );
                            }
                        }
                    }

                    std::thread::sleep(Duration::from_millis(40));
                }
            });
    }

    // 2. Fullscreen / D3D game / presentation auto-hide watcher (1.5s poll)
    let _ = std::thread::Builder::new()
        .name("flaretune-fullscreen-guard".into())
        .spawn(move || {
            loop {
                std::thread::sleep(Duration::from_millis(1500));

                let auto_hide = native.auto_hide_fullscreen();
                let fullscreen_active = if auto_hide {
                    is_fullscreen_app_active()
                } else {
                    false
                };

                // Serialize visibility changes with toggle_lyrics_window_internal so this
                // thread can never resurrect a lyrics window right after the user closed it.
                let mut wake_hover = false;
                {
                    let _vis_guard = native.lyrics_visibility_lock.lock();
                    let visible = native.lyrics_visible.load(Ordering::Acquire);
                    let currently_hidden = native.lyrics_fullscreen_hidden.load(Ordering::Acquire);

                    if !visible || !auto_hide {
                        if currently_hidden {
                            native
                                .lyrics_fullscreen_hidden
                                .store(false, Ordering::Release);
                            if visible {
                                if let Some(win) = app.get_webview_window("lyrics") {
                                    let _ = show_window_no_activate(&win);
                                    let locked =
                                        native.lyrics_click_through.load(Ordering::Acquire);
                                    let _ = win.set_ignore_cursor_events(locked);
                                }
                                wake_hover = true;
                            }
                        }
                    } else if fullscreen_active && !currently_hidden {
                        native
                            .lyrics_fullscreen_hidden
                            .store(true, Ordering::Release);
                        if let Some(win) = app.get_webview_window("lyrics") {
                            let _ = hide_window_force(&win);
                        }
                        wake_hover = true;
                    } else if !fullscreen_active && currently_hidden {
                        native
                            .lyrics_fullscreen_hidden
                            .store(false, Ordering::Release);
                        if let Some(win) = app.get_webview_window("lyrics") {
                            let _ = show_window_no_activate(&win);
                            let locked = native.lyrics_click_through.load(Ordering::Acquire);
                            let _ = win.set_ignore_cursor_events(locked);
                        }
                        wake_hover = true;
                    }
                }
                if wake_hover {
                    native.wake_hover_watcher();
                }
            }
        });
}

// --- Multi-Monitor / DPI Safe Window Geometry Persistence ---

pub fn is_plausible_bounds(bounds: &WindowBounds) -> bool {
    bounds.x > -30_000
        && bounds.y > -30_000
        && bounds.width >= 100
        && bounds.height >= 40
        && bounds.width <= 16_000
        && bounds.height <= 9_000
}

/// Returns true if the saved window's center point lies within any online monitor's work area
/// (and at least a usable portion of the window is on-screen).
pub fn is_bounds_visible_on_monitors(bounds: &WindowBounds, monitors: &[WorkAreaRect]) -> bool {
    if !is_plausible_bounds(bounds) || monitors.is_empty() {
        return false;
    }
    let cx = bounds.x + (bounds.width as i32) / 2;
    let cy = bounds.y + (bounds.height as i32) / 2;

    monitors.iter().any(|m| {
        let right = m.x + m.width as i32;
        let bottom = m.y + m.height as i32;
        cx >= m.x && cx <= right && cy >= m.y && cy <= bottom
    })
}

/// Default lyrics placement: primary monitor work area bottom-center, 64 logical px above taskbar.
pub fn default_lyrics_bounds(
    primary: &WorkAreaRect,
    width_logical: u32,
    height_logical: u32,
) -> WindowBounds {
    let scale = if primary.scale_factor.is_finite() && primary.scale_factor > 0.25 {
        primary.scale_factor
    } else {
        1.0
    };
    let w = ((width_logical as f64) * scale)
        .round()
        .clamp((LYRICS_MIN_WIDTH as f64) * scale, primary.width as f64) as u32;
    let h = ((height_logical as f64) * scale)
        .round()
        .clamp((LYRICS_MIN_HEIGHT as f64) * scale, primary.height as f64) as u32;
    let bottom_margin = (LYRICS_BOTTOM_MARGIN_LOGICAL as f64 * scale).round() as i32;

    let x = primary.x + ((primary.width as i32 - w as i32) / 2).max(0);
    let y = (primary.y + primary.height as i32 - h as i32 - bottom_margin).max(primary.y);

    WindowBounds {
        x,
        y,
        width: w,
        height: h,
        scale_factor: scale,
    }
}

/// Default mini-player placement: primary monitor work area bottom-right with 24 logical px margin.
pub fn default_mini_bounds(
    primary: &WorkAreaRect,
    width_logical: u32,
    height_logical: u32,
) -> WindowBounds {
    let scale = if primary.scale_factor.is_finite() && primary.scale_factor > 0.25 {
        primary.scale_factor
    } else {
        1.0
    };
    let w = ((width_logical as f64) * scale).round() as u32;
    let h = ((height_logical as f64) * scale).round() as u32;
    let margin = (MINI_EDGE_MARGIN_LOGICAL as f64 * scale).round() as i32;

    let x = (primary.x + primary.width as i32 - w as i32 - margin).max(primary.x);
    let y = (primary.y + primary.height as i32 - h as i32 - margin).max(primary.y);

    WindowBounds {
        x,
        y,
        width: w,
        height: h,
        scale_factor: scale,
    }
}

fn collect_monitor_work_areas(window: &WebviewWindow) -> (Vec<WorkAreaRect>, Option<WorkAreaRect>) {
    let monitors: Vec<WorkAreaRect> = window
        .available_monitors()
        .unwrap_or_default()
        .into_iter()
        .map(|m| {
            let area = m.work_area();
            WorkAreaRect {
                x: area.position.x,
                y: area.position.y,
                width: area.size.width,
                height: area.size.height,
                scale_factor: m.scale_factor(),
            }
        })
        .collect();

    let primary = window
        .primary_monitor()
        .ok()
        .flatten()
        .map(|m| {
            let area = m.work_area();
            WorkAreaRect {
                x: area.position.x,
                y: area.position.y,
                width: area.size.width,
                height: area.size.height,
                scale_factor: m.scale_factor(),
            }
        })
        .or_else(|| monitors.first().copied());

    (monitors, primary)
}

/// Restore saved geometry for `lyrics` or `mini`, falling back to primary monitor safe bounds if off-screen.
pub fn restore_window_bounds(
    window: &WebviewWindow,
    native: &NativeState,
    kind: ManagedWindowKind,
) {
    let (monitors, primary) = collect_monitor_work_areas(window);
    let saved = native.saved_bounds(kind);

    let target = match saved {
        Some(b) if is_bounds_visible_on_monitors(&b, &monitors) => Some(b),
        _ => primary.map(|p| match kind {
            ManagedWindowKind::Lyrics => {
                default_lyrics_bounds(&p, LYRICS_DEFAULT_WIDTH, LYRICS_DEFAULT_HEIGHT)
            }
            ManagedWindowKind::Mini => default_mini_bounds(
                &p,
                MINI_WIDTH_LOGICAL as u32,
                MINI_COMPACT_HEIGHT_LOGICAL as u32,
            ),
        }),
    };

    if let Some(bounds) = target {
        if matches!(kind, ManagedWindowKind::Lyrics) {
            let _ = window.set_size(PhysicalSize::new(bounds.width, bounds.height));
        }
        let _ = window.set_position(PhysicalPosition::new(bounds.x, bounds.y));
    }
}

/// Attach `Moved` / `Resized` listeners to persist window bounds with debounce.
pub fn attach_bounds_persistence(
    window: &WebviewWindow,
    native: Arc<NativeState>,
    kind: ManagedWindowKind,
) {
    let win_clone = window.clone();
    window.on_window_event(move |event| {
        if matches!(
            event,
            tauri::WindowEvent::Moved(_) | tauri::WindowEvent::Resized(_)
        ) {
            if !win_clone.is_visible().unwrap_or(false) {
                return;
            }
            if let (Ok(pos), Ok(size)) = (win_clone.outer_position(), win_clone.outer_size()) {
                let scale = win_clone.scale_factor().unwrap_or(1.0);
                native.record_window_bounds(
                    kind,
                    WindowBounds {
                        x: pos.x,
                        y: pos.y,
                        width: size.width,
                        height: size.height,
                        scale_factor: scale,
                    },
                );
            }
        }
    });
}

// --- Shared Internal Window Helpers (used by IPC, Tray, and Global Shortcuts) ---

pub fn toggle_lyrics_window_internal(
    app: &AppHandle,
    state: &NativeState,
    visible: Option<bool>,
) -> Result<LyricsWindowState, IpcError> {
    let window = app
        .get_webview_window("lyrics")
        .ok_or_else(|| IpcError::new("WINDOW_NOT_FOUND", "Lyrics window not found"))?;

    let next_state = {
        let _vis_guard = state.lyrics_visibility_lock.lock();
        let current = state.lyrics_visible.load(Ordering::Acquire);
        let target = visible.unwrap_or(!current);

        // Update logical state before touching Win32/tao so background watchers
        // immediately observe the intended visibility.
        let next = state.set_lyrics_visible(target);

        if target {
            restore_window_bounds(&window, state, ManagedWindowKind::Lyrics);
            if let Err(err) = show_window_no_activate(&window) {
                let reverted = state.set_lyrics_visible(current);
                let _ = app.emit("lyrics://window-state", reverted);
                return Err(err);
            }
            let locked = state.lyrics_click_through.load(Ordering::Acquire);
            let _ = window.set_ignore_cursor_events(locked);
        } else {
            hide_window_force(&window)?;
        }

        next
    };

    let _ = app.emit("lyrics://window-state", next_state.clone());
    Ok(next_state)
}

pub fn set_lyrics_click_through_internal(
    app: &AppHandle,
    state: &NativeState,
    enabled: bool,
) -> Result<LyricsWindowState, IpcError> {
    let window = app
        .get_webview_window("lyrics")
        .ok_or_else(|| IpcError::new("WINDOW_NOT_FOUND", "Lyrics window not found"))?;

    window
        .set_ignore_cursor_events(enabled)
        .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed setting click-through: {e}")))?;

    let next_state = state.set_lyrics_click_through(enabled);
    if !enabled {
        let _ = app.emit_to(
            "lyrics",
            "lyrics://unlock-hover",
            LyricsUnlockHoverEvent { hovered: false },
        );
    }
    let _ = app.emit("lyrics://window-state", next_state.clone());
    Ok(next_state)
}

pub fn toggle_mini_window_internal(
    app: &AppHandle,
    state: &NativeState,
    visible: Option<bool>,
    hide_main: Option<bool>,
) -> Result<MiniWindowState, IpcError> {
    let window = app
        .get_webview_window("mini")
        .ok_or_else(|| IpcError::new("WINDOW_NOT_FOUND", "Mini player window not found"))?;

    let current = state.mini_visible.load(Ordering::Acquire);
    let target = visible.unwrap_or(!current);

    if target {
        restore_window_bounds(&window, state, ManagedWindowKind::Mini);
        let expanded = state.mini_expanded.load(Ordering::Acquire);
        let height = if expanded {
            MINI_EXPANDED_HEIGHT_LOGICAL
        } else {
            MINI_COMPACT_HEIGHT_LOGICAL
        };
        let _ = window.set_size(LogicalSize::new(MINI_WIDTH_LOGICAL, height));
        window.show().map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed to show mini window: {e}"))
        })?;
        let _ = window.set_always_on_top(true);
        let _ = window.set_focus();

        if hide_main.unwrap_or(false) {
            if let Some(main_win) = app.get_webview_window("main") {
                let _ = main_win.hide();
            }
        }
    } else {
        window.hide().map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed to hide mini window: {e}"))
        })?;
        if hide_main == Some(false) {
            if let Some(main_win) = app.get_webview_window("main") {
                let _ = main_win.unminimize();
                let _ = main_win.show();
                let _ = main_win.set_focus();
            }
        }
    }

    let next_state = state.set_mini_visible(target);
    let _ = app.emit("mini://window-state", next_state.clone());
    Ok(next_state)
}

// --- Global Shortcuts ---

/// Safely register global media & desktop-lyrics shortcuts; degrades gracefully if already occupied.
pub fn register_global_shortcuts(app: &AppHandle, native: Arc<NativeState>) {
    use tauri_plugin_global_shortcut::{GlobalShortcutExt, ShortcutState};

    let media_bindings: [(&str, &str); 3] = [
        ("Ctrl+Alt+Space", "play_pause"),
        ("Ctrl+Alt+Right", "next"),
        ("Ctrl+Alt+Left", "prev"),
    ];

    for (combo, action) in media_bindings {
        let app_handle = app.clone();
        let action_owned = action.to_string();
        if let Err(err) = app.global_shortcut().on_shortcut(combo, move |_app, _sc, event| {
            if event.state() == ShortcutState::Pressed {
                let _ = app_handle.emit(
                    "native://media-key",
                    MediaKeyEvent {
                        action: action_owned.clone(),
                    },
                );
            }
        }) {
            eprintln!("[flaretune] Global shortcut '{combo}' already in use or unavailable: {err}");
        }
    }

    // Ctrl+Alt+D: toggle desktop lyrics visibility
    {
        let app_handle = app.clone();
        let native_clone = Arc::clone(&native);
        if let Err(err) =
            app.global_shortcut()
                .on_shortcut("Ctrl+Alt+D", move |_app, _sc, event| {
                    if event.state() == ShortcutState::Pressed {
                        let _ = toggle_lyrics_window_internal(&app_handle, &native_clone, None);
                    }
                })
        {
            eprintln!(
                "[flaretune] Global shortcut 'Ctrl+Alt+D' already in use or unavailable: {err}"
            );
        }
    }

    // Ctrl+Alt+L: toggle desktop lyrics click-through lock/unlock
    {
        let app_handle = app.clone();
        let native_clone = Arc::clone(&native);
        if let Err(err) =
            app.global_shortcut()
                .on_shortcut("Ctrl+Alt+L", move |_app, _sc, event| {
                    if event.state() == ShortcutState::Pressed {
                        let next_locked = !native_clone.lyrics_state().click_through;
                        let _ = set_lyrics_click_through_internal(
                            &app_handle,
                            &native_clone,
                            next_locked,
                        );
                    }
                })
        {
            eprintln!(
                "[flaretune] Global shortcut 'Ctrl+Alt+L' already in use or unavailable: {err}"
            );
        }
    }
}

// --- JSON Disk Helpers ---

fn load_json_or_default<T: serde::de::DeserializeOwned + Default>(path: &PathBuf) -> T {
    std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str::<T>(&raw).ok())
        .unwrap_or_default()
}

fn persist_json<T: serde::Serialize>(path: &PathBuf, value: &T) {
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(value) {
        let _ = std::fs::write(path, json);
    }
}

// --- Tauri IPC Commands ---

#[tauri::command]
pub fn window_apply_mica(
    app: AppHandle,
    mode: String,
    dark: Option<bool>,
) -> Result<MicaResult, IpcError> {
    let window = app
        .get_webview_window("main")
        .ok_or_else(|| IpcError::new("WINDOW_NOT_FOUND", "Main window not found"))?;

    #[cfg(target_os = "windows")]
    {
        use window_vibrancy::{
            apply_acrylic, apply_mica, apply_tabbed, clear_acrylic, clear_mica, clear_tabbed,
        };

        let _ = clear_mica(&window);
        let _ = clear_tabbed(&window);
        let _ = clear_acrylic(&window);

        let normalized = mode.trim().to_ascii_lowercase();
        let result = match normalized.as_str() {
            "none" => {
                return Ok(MicaResult {
                    applied: true,
                    fallback: "none".to_string(),
                });
            }
            "mica" => apply_mica(&window, dark),
            "mica_alt" => apply_tabbed(&window, dark),
            "acrylic" => {
                let tint = if dark.unwrap_or(true) {
                    Some((18, 18, 24, 165))
                } else {
                    Some((245, 246, 250, 180))
                };
                apply_acrylic(&window, tint)
            }
            _ => {
                return Err(IpcError::new(
                    "INVALID_REQUEST",
                    format!("Unsupported vibrancy mode: {mode}"),
                ));
            }
        };

        match result {
            Ok(()) => Ok(MicaResult {
                applied: true,
                fallback: "none".to_string(),
            }),
            Err(_) => Ok(MicaResult {
                applied: false,
                fallback: "solid".to_string(),
            }),
        }
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = (window, mode, dark);
        Ok(MicaResult {
            applied: false,
            fallback: "solid".to_string(),
        })
    }
}

#[tauri::command]
pub fn lyrics_window_toggle(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    visible: Option<bool>,
) -> Result<LyricsWindowState, IpcError> {
    toggle_lyrics_window_internal(&app, state.inner(), visible)
}

#[tauri::command]
pub fn lyrics_window_set_click_through(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    enabled: bool,
) -> Result<LyricsWindowState, IpcError> {
    set_lyrics_click_through_internal(&app, state.inner(), enabled)
}

#[tauri::command]
pub fn lyrics_window_get_state(
    state: State<'_, Arc<NativeState>>,
) -> Result<LyricsWindowState, IpcError> {
    Ok(state.lyrics_state())
}

/// Broadcast lyrics sync payload to the `"lyrics"` desktop window.
/// Accepts either `{ payload: LyricsSyncEvent }` or a flat `LyricsSyncEvent` JSON object.
#[tauri::command]
pub fn lyrics_emit_sync(
    app: AppHandle,
    request: tauri::ipc::Request<'_>,
) -> Result<(), IpcError> {
    let payload: LyricsSyncEvent = match request.body() {
        tauri::ipc::InvokeBody::Json(val) => {
            if let Some(inner) = val.get("payload") {
                serde_json::from_value(inner.clone())
            } else {
                serde_json::from_value(val.clone())
            }
            .map_err(|e| {
                IpcError::new("INVALID_REQUEST", format!("Invalid lyrics sync payload: {e}"))
            })?
        }
        tauri::ipc::InvokeBody::Raw(bytes) => serde_json::from_slice(bytes).map_err(|e| {
            IpcError::new(
                "INVALID_REQUEST",
                format!("Invalid raw lyrics sync payload: {e}"),
            )
        })?,
    };

    let _ = app.emit_to("lyrics", "lyrics://sync", payload);
    Ok(())
}

#[tauri::command]
pub fn lyrics_set_auto_hide_fullscreen(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    enabled: bool,
) -> Result<NativePrefs, IpcError> {
    let updated = state.set_auto_hide_fullscreen(enabled);
    if !enabled {
        let mut wake_hover = false;
        {
            let _vis_guard = state.lyrics_visibility_lock.lock();
            if state.lyrics_fullscreen_hidden.swap(false, Ordering::AcqRel)
                && state.lyrics_visible.load(Ordering::Acquire)
            {
                if let Some(win) = app.get_webview_window("lyrics") {
                    let _ = show_window_no_activate(&win);
                    let locked = state.lyrics_click_through.load(Ordering::Acquire);
                    let _ = win.set_ignore_cursor_events(locked);
                }
                wake_hover = true;
            }
        }
        if wake_hover {
            state.wake_hover_watcher();
        }
    }
    let _ = app.emit("native://prefs-changed", updated.clone());
    Ok(updated)
}

#[tauri::command]
pub fn mini_window_toggle(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    visible: Option<bool>,
    hide_main: Option<bool>,
) -> Result<MiniWindowState, IpcError> {
    toggle_mini_window_internal(&app, state.inner(), visible, hide_main)
}

#[tauri::command]
pub fn mini_window_set_expanded(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    expanded: bool,
) -> Result<MiniWindowState, IpcError> {
    let window = app
        .get_webview_window("mini")
        .ok_or_else(|| IpcError::new("WINDOW_NOT_FOUND", "Mini player window not found"))?;

    let target_h = if expanded {
        MINI_EXPANDED_HEIGHT_LOGICAL
    } else {
        MINI_COMPACT_HEIGHT_LOGICAL
    };
    window
        .set_size(LogicalSize::new(MINI_WIDTH_LOGICAL, target_h))
        .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to resize mini window: {e}")))?;

    let next_state = state.set_mini_expanded(expanded);
    let _ = app.emit("mini://window-state", next_state.clone());
    Ok(next_state)
}

#[tauri::command]
pub fn mini_window_get_state(
    state: State<'_, Arc<NativeState>>,
) -> Result<MiniWindowState, IpcError> {
    Ok(state.mini_state())
}

#[tauri::command]
pub fn window_set_close_to_tray(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    enabled: bool,
) -> Result<NativePrefs, IpcError> {
    let updated = state.set_close_to_tray(enabled);
    let _ = app.emit("native://prefs-changed", updated.clone());
    Ok(updated)
}

#[tauri::command]
pub fn window_get_native_prefs(
    state: State<'_, Arc<NativeState>>,
) -> Result<NativePrefs, IpcError> {
    Ok(state.prefs())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn unlock_hotzone_hits_top_center_and_respects_hysteresis() {
        // 960x160 window at (100, 800), scale 1.0 -> center_x = 580, hotzone x in [510, 650], y in [800, 836]
        assert!(point_in_unlock_hotzone(580, 810, 100, 800, 1060, 960, 1.0, false));
        assert!(point_in_unlock_hotzone(510, 836, 100, 800, 1060, 960, 1.0, false));
        // Outside without hysteresis
        assert!(!point_in_unlock_hotzone(505, 810, 100, 800, 1060, 960, 1.0, false));
        assert!(!point_in_unlock_hotzone(580, 840, 100, 800, 1060, 960, 1.0, false));
        // Inside with hysteresis (+8px)
        assert!(point_in_unlock_hotzone(505, 810, 100, 800, 1060, 960, 1.0, true));
        assert!(point_in_unlock_hotzone(580, 842, 100, 800, 1060, 960, 1.0, true));
    }

    #[test]
    fn unlock_hotzone_scales_with_dpi() {
        // 2.0 DPI scale -> half_w = 140, height = 72
        assert!(point_in_unlock_hotzone(620, 870, 0, 800, 1000, 1120, 2.0, false));
        assert!(!point_in_unlock_hotzone(650, 870, 0, 800, 1000, 1120, 2.0, false));
    }

    #[test]
    fn bounds_visibility_rejects_disconnected_monitor_and_minimized_coords() {
        let primary = WorkAreaRect {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.0,
        };
        let valid = WindowBounds {
            x: 480,
            y: 800,
            width: 960,
            height: 160,
            scale_factor: 1.0,
        };
        assert!(is_bounds_visible_on_monitors(&valid, &[primary]));

        // Previously on a second monitor to the right (now unplugged)
        let unplugged = WindowBounds {
            x: 2400,
            y: 500,
            width: 960,
            height: 160,
            scale_factor: 1.0,
        };
        assert!(!is_bounds_visible_on_monitors(&unplugged, &[primary]));

        // Windows minimized sentinel (-32000)
        let minimized = WindowBounds {
            x: -32000,
            y: -32000,
            width: 960,
            height: 160,
            scale_factor: 1.0,
        };
        assert!(!is_bounds_visible_on_monitors(&minimized, &[primary]));
    }

    #[test]
    fn default_lyrics_bounds_centers_64px_above_taskbar() {
        let primary = WorkAreaRect {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.0,
        };
        let b = default_lyrics_bounds(&primary, 960, 160);
        assert_eq!(b.x, 480);
        assert_eq!(b.y, 1040 - 160 - 64);
        assert_eq!(b.width, 960);
        assert_eq!(b.height, 160);
    }

    #[test]
    fn default_mini_bounds_anchors_bottom_right() {
        let primary = WorkAreaRect {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.0,
        };
        let b = default_mini_bounds(&primary, 360, 78);
        assert_eq!(b.x, 1920 - 360 - 24);
        assert_eq!(b.y, 1040 - 78 - 24);
        assert_eq!(b.width, 360);
        assert_eq!(b.height, 78);
    }
}
