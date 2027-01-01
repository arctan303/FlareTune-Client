use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::Duration;

use parking_lot::{Condvar, Mutex, RwLock};
use tauri::{
    AppHandle, Emitter, LogicalSize, Manager, PhysicalPosition, PhysicalSize, State, WebviewUrl,
    WebviewWindow, WebviewWindowBuilder,
};

use crate::models::{
    IpcError, LyricsHitRect, LyricsSyncEvent, LyricsUnlockHoverEvent, LyricsWindowState,
    MediaKeyEvent,
    MicaResult, MiniWindowState, NativePrefs, PlaybackStatus, UnifiedTrack, WindowBounds,
    WindowBoundsStore,
};
use crate::loopback_pages;
use crate::smtc::SmtcController;
use crate::taskbar::TaskbarController;
use crate::tray::TrayMenuHandles;
use crate::ui_strings::UiStrings;

const LYRICS_DEFAULT_WIDTH: u32 = 960;
const LYRICS_DEFAULT_HEIGHT: u32 = 160;
const LYRICS_MIN_WIDTH: u32 = 420;
const LYRICS_MIN_HEIGHT: u32 = 88;
const LYRICS_BOTTOM_MARGIN_LOGICAL: i32 = 64;

const MINI_WIDTH_LOGICAL: f64 = 360.0;
const MINI_COMPACT_HEIGHT_LOGICAL: f64 = 78.0;
const MINI_EXPANDED_HEIGHT_LOGICAL: f64 = 128.0;
const MINI_EDGE_MARGIN_LOGICAL: i32 = 24;

const UNLOCK_HOTZONE_WIDTH_LOGICAL: f64 = 140.0;
const UNLOCK_HOTZONE_HEIGHT_LOGICAL: f64 = 36.0;
const UNLOCK_HOTZONE_HYSTERESIS_LOGICAL: f64 = 8.0;

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
pub enum ManagedWindowKind {
    Main,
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

static PENDING_GOOGLE_CALLBACK: std::sync::OnceLock<Mutex<Option<String>>> =
    std::sync::OnceLock::new();

/// Remember a Google OAuth deep-link callback globally so it is never lost
/// even if `tauri-plugin-single-instance` fires before `setup()` calls `app.manage`.
pub fn set_pending_google_callback(url: String) {
    let slot = PENDING_GOOGLE_CALLBACK.get_or_init(|| Mutex::new(None));
    *slot.lock() = Some(url);
}

pub fn take_pending_google_callback() -> Option<String> {
    let slot = PENDING_GOOGLE_CALLBACK.get_or_init(|| Mutex::new(None));
    slot.lock().take()
}

pub struct NativeState {
    prefs_file: PathBuf,
    bounds_file: PathBuf,
    lyrics_visible: AtomicBool,
    lyrics_click_through: AtomicBool,
    lyrics_unlock_hovered: AtomicBool,
    lyrics_fullscreen_hidden: AtomicBool,
    lyrics_hover_expanded: AtomicBool,
    lyrics_hit_rects: Mutex<Vec<LyricsHitRect>>,
    lyrics_visibility_lock: Mutex<()>,
    mini_visible: AtomicBool,
    mini_expanded: AtomicBool,
    mini_visibility_lock: Mutex<()>,
    quitting: AtomicBool,
    prefs: RwLock<NativePrefs>,
    bounds: Mutex<WindowBoundsStore>,
    bounds_save_gen: AtomicU64,
    current_smtc_track_id: Mutex<Option<String>>,
    current_track: Mutex<Option<UnifiedTrack>>,
    last_window_title: Mutex<String>,
    last_smtc_playback: Mutex<Option<(PlaybackStatus, f64, std::time::Instant)>>,
    taskbar: TaskbarController,
    smtc: SmtcController,
    tray_handles: Mutex<Option<TrayMenuHandles>>,
    hover_wake: Arc<(Mutex<()>, Condvar)>,
    failed_shortcuts: Mutex<Vec<String>>,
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
            lyrics_hover_expanded: AtomicBool::new(false),
            lyrics_hit_rects: Mutex::new(Vec::new()),
            lyrics_visibility_lock: Mutex::new(()),
            mini_visible: AtomicBool::new(false),
            mini_expanded: AtomicBool::new(false),
            mini_visibility_lock: Mutex::new(()),
            quitting: AtomicBool::new(false),
            prefs: RwLock::new(loaded_prefs),
            bounds: Mutex::new(loaded_bounds),
            bounds_save_gen: AtomicU64::new(0),
            current_smtc_track_id: Mutex::new(None),
            current_track: Mutex::new(None),
            last_window_title: Mutex::new("FlareTune".to_string()),
            last_smtc_playback: Mutex::new(None),
            taskbar: TaskbarController::new(),
            smtc: SmtcController::new(),
            tray_handles: Mutex::new(None),
            hover_wake: Arc::new((Mutex::new(()), Condvar::new())),
            failed_shortcuts: Mutex::new(Vec::new()),
        }
    }

    pub fn set_failed_shortcuts(&self, failed: Vec<String>) {
        *self.failed_shortcuts.lock() = failed;
    }

    pub fn take_failed_shortcuts(&self) -> Vec<String> {
        std::mem::take(&mut *self.failed_shortcuts.lock())
    }

    pub fn set_tray_handles(&self, handles: TrayMenuHandles) {
        let lyrics = self.lyrics_state();
        handles.sync_lyrics_state(lyrics.visible, lyrics.click_through);
        *self.tray_handles.lock() = Some(handles);
    }

    pub fn init_taskbar(&self, app: &AppHandle) {
        self.taskbar.init(app);
    }

    pub fn ensure_taskbar_attached(&self, app: &AppHandle) {
        self.taskbar.ensure_attached(app);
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
            self.lyrics_hover_expanded.store(false, Ordering::Release);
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
        self.lyrics_hover_expanded.store(false, Ordering::Release);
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
        // Take the same mutex the watcher holds while re-checking its predicate so a
        // state change can never slip in between that check and the condvar wait.
        let (lock, cvar) = &*self.hover_wake;
        let _guard = lock.lock();
        cvar.notify_all();
    }

    fn should_poll_lyrics_cursor(&self) -> bool {
        self.lyrics_visible.load(Ordering::Acquire)
            && !self.lyrics_fullscreen_hidden.load(Ordering::Acquire)
    }

    /// Initialize native Windows SMTC (System Media Transport Controls) attached to the main window HWND.
    pub fn init_smtc(&self, app: &AppHandle) {
        self.smtc.init(app);
    }

    /// Update SMTC metadata when the active track changes (with optional in-memory cover bytes).
    pub fn update_smtc_metadata(
        &self,
        app: &AppHandle,
        track: Option<&UnifiedTrack>,
        cover: Option<(&str, &[u8])>,
    ) {
        {
            let mut active = self.current_smtc_track_id.lock();
            *active = track.map(|t| t.id.clone());
        }
        {
            let mut cur = self.current_track.lock();
            *cur = track.cloned();
        }
        *self.last_smtc_playback.lock() = None;
        self.smtc.set_metadata(
            app,
            track.cloned(),
            cover.map(|(ct, bytes)| (ct.to_string(), bytes.to_vec())),
        );
        self.sync_window_title_and_tooltip(app, track, PlaybackStatus::Loading);
    }

    /// Apply freshly fetched cover art bytes only if `track.id` is still the active track.
    pub fn update_smtc_cover_if_current(
        &self,
        app: &AppHandle,
        track: &UnifiedTrack,
        content_type: &str,
        bytes: &[u8],
    ) {
        let is_current = self.current_smtc_track_id.lock().as_deref() == Some(track.id.as_str());
        if is_current {
            self.smtc.set_metadata(
                app,
                Some(track.clone()),
                Some((content_type.to_string(), bytes.to_vec())),
            );
        }
    }

    fn sync_window_title_and_tooltip(
        &self,
        app: &AppHandle,
        track: Option<&UnifiedTrack>,
        status: PlaybackStatus,
    ) {
        let next = format_window_title(track, status);
        {
            let mut last = self.last_window_title.lock();
            if *last == next {
                return;
            }
            *last = next.clone();
        }
        if let Some(win) = app.get_webview_window("main") {
            let _ = win.set_title(&next);
        }
        if let Some(handles) = self.tray_handles.lock().as_ref() {
            handles.sync_tooltip(&next);
        }
    }

    /// Update SMTC playback status, taskbar thumbnail button state, window title, and tray labels.
    pub fn update_playback_state(
        &self,
        app: &AppHandle,
        status: PlaybackStatus,
        position_sec: f64,
        duration_sec: f64,
    ) {
        let is_playing = matches!(status, PlaybackStatus::Playing);
        self.taskbar.set_playing(app, is_playing);
        if let Some(handles) = self.tray_handles.lock().as_ref() {
            handles.sync_playing(is_playing);
        }
        let track_snapshot = self.current_track.lock().clone();
        self.sync_window_title_and_tooltip(app, track_snapshot.as_ref(), status);
        self.update_smtc_playback(app, status, position_sec, duration_sec);
    }

    /// Update SMTC playback status and timeline position (throttled when unchanged).
    pub fn update_smtc_playback(
        &self,
        app: &AppHandle,
        status: PlaybackStatus,
        position_sec: f64,
        duration_sec: f64,
    ) {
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

        self.smtc.set_playback(app, status, position_sec, duration_sec);
    }

    fn schedule_bounds_persist(self: &Arc<Self>) {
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

    /// Record a window's latest geometry and debounce-persist to `window_bounds.json`.
    pub fn record_window_bounds(self: &Arc<Self>, kind: ManagedWindowKind, bounds: WindowBounds) {
        if !is_plausible_bounds(&bounds) {
            return;
        }
        {
            let mut store = self.bounds.lock();
            match kind {
                ManagedWindowKind::Main => store.main = Some(bounds),
                ManagedWindowKind::Lyrics => store.lyrics = Some(bounds),
                ManagedWindowKind::Mini => store.mini = Some(bounds),
            }
        }
        self.schedule_bounds_persist();
    }

    fn set_window_maximized_in_memory(&self, kind: ManagedWindowKind, maximized: bool) -> bool {
        if kind != ManagedWindowKind::Main {
            return false;
        }
        let mut store = self.bounds.lock();
        if let Some(existing) = store.main.as_mut() {
            if existing.maximized != maximized {
                existing.maximized = maximized;
                return true;
            }
        }
        false
    }

    /// Update only the `maximized` flag for the main window without overwriting its normal
    /// position, size, or scale factor.
    pub fn record_window_maximized(self: &Arc<Self>, kind: ManagedWindowKind, maximized: bool) {
        if self.set_window_maximized_in_memory(kind, maximized) {
            self.schedule_bounds_persist();
        }
    }

    pub fn saved_bounds(&self, kind: ManagedWindowKind) -> Option<WindowBounds> {
        let store = self.bounds.lock();
            match kind {
                ManagedWindowKind::Main => store.main,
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

/// Lightweight toggle for `WS_EX_LAYERED | WS_EX_TRANSPARENT` only, without calling
/// `ShowWindow`, `SWP_SHOWWINDOW`, or touching Z-order. Used by the cursor watcher thread
/// for smooth, flicker-free dynamic click-through in unlocked mode.
/// On Windows, `WS_EX_TRANSPARENT` alone does NOT pass clicks through on a DWM-transparent
/// window created without `WS_EX_LAYERED` (which is how `tao` creates `.transparent(true)` windows).
fn set_lyrics_passthrough_style(window: &WebviewWindow, enabled: bool) -> Result<(), IpcError> {
    #[cfg(target_os = "windows")]
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            GetWindowLongW, SetWindowLongW, SetWindowPos, GWL_EXSTYLE, SWP_FRAMECHANGED,
            SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE, SWP_NOZORDER, WS_EX_LAYERED,
            WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW, WS_EX_TRANSPARENT,
        };

        let raw_hwnd = window.hwnd().map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed getting lyrics hwnd: {e}"))
        })?;
        let hwnd = HWND(raw_hwnd.0);
        unsafe {
            let ex_style = GetWindowLongW(hwnd, GWL_EXSTYLE);
            let base = ex_style | (WS_EX_NOACTIVATE.0 as i32) | (WS_EX_TOOLWINDOW.0 as i32);
            let passthrough_bits = (WS_EX_LAYERED.0 as i32) | (WS_EX_TRANSPARENT.0 as i32);
            let target = if enabled {
                base | passthrough_bits
            } else {
                base & !passthrough_bits
            };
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
        return Ok(());
    }
    #[cfg(not(target_os = "windows"))]
    {
        window.set_ignore_cursor_events(enabled).map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed setting click-through: {e}"))
        })
    }
}

/// Toggle `WS_EX_LAYERED | WS_EX_TRANSPARENT` for the desktop lyrics window on Windows
/// (matching tao's `IGNORE_CURSOR_EVENT` flag pair) while keeping `WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW`.
pub fn apply_lyrics_click_through_style(
    window: &WebviewWindow,
    enabled: bool,
    keep_visible: bool,
) -> Result<(), IpcError> {
    #[cfg(target_os = "windows")]
    {
        use windows::Win32::Foundation::HWND;
        use windows::Win32::UI::WindowsAndMessaging::{
            GetWindowLongW, SetWindowLongW, SetWindowPos, ShowWindow, GWL_EXSTYLE, HWND_TOPMOST,
            SET_WINDOW_POS_FLAGS, SWP_FRAMECHANGED, SWP_NOACTIVATE, SWP_NOMOVE, SWP_NOSIZE,
            SWP_SHOWWINDOW, SW_SHOWNOACTIVATE, WS_EX_LAYERED, WS_EX_NOACTIVATE, WS_EX_TOOLWINDOW,
            WS_EX_TRANSPARENT,
        };

        let raw_hwnd = window.hwnd().map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed getting lyrics hwnd: {e}"))
        })?;
        let hwnd = HWND(raw_hwnd.0);
        unsafe {
            let ex_style = GetWindowLongW(hwnd, GWL_EXSTYLE);
            let base = ex_style | (WS_EX_NOACTIVATE.0 as i32) | (WS_EX_TOOLWINDOW.0 as i32);
            let passthrough_bits = (WS_EX_LAYERED.0 as i32) | (WS_EX_TRANSPARENT.0 as i32);
            let target = if enabled {
                base | passthrough_bits
            } else {
                base & !passthrough_bits
            };
            if target != ex_style {
                let _ = SetWindowLongW(hwnd, GWL_EXSTYLE, target);
            }
            let mut flags = SWP_NOMOVE | SWP_NOSIZE | SWP_NOACTIVATE | SWP_FRAMECHANGED;
            if keep_visible {
                let _ = ShowWindow(hwnd, SW_SHOWNOACTIVATE);
                flags |= SET_WINDOW_POS_FLAGS(SWP_SHOWWINDOW.0);
            }
            let _ = SetWindowPos(hwnd, Some(HWND_TOPMOST), 0, 0, 0, 0, flags);
        }
        return Ok(());
    }
    #[cfg(not(target_os = "windows"))]
    {
        let _ = keep_visible;
        window.set_ignore_cursor_events(enabled).map_err(|e| {
            IpcError::new("WINDOW_ERROR", format!("Failed setting click-through: {e}"))
        })
    }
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

/// Pure geometric check for whether physical cursor `(px, py)` falls inside a window rect.
pub fn point_in_window_rect(
    px: i32,
    py: i32,
    rect_left: i32,
    rect_top: i32,
    rect_right: i32,
    rect_bottom: i32,
) -> bool {
    px >= rect_left && px <= rect_right && py >= rect_top && py <= rect_bottom
}

#[cfg(target_os = "windows")]
fn query_cursor_in_lyrics_window(window: &WebviewWindow) -> Option<bool> {
    use windows::Win32::Foundation::{HWND, POINT, RECT};
    use windows::Win32::UI::WindowsAndMessaging::{GetCursorPos, GetWindowRect};

    let raw_hwnd = window.hwnd().ok()?;
    let hwnd = HWND(raw_hwnd.0);

    let mut pt = POINT::default();
    let mut rect = RECT::default();
    unsafe {
        GetCursorPos(&mut pt).ok()?;
        GetWindowRect(hwnd, &mut rect).ok()?;
    }

    Some(point_in_window_rect(
        pt.x,
        pt.y,
        rect.left,
        rect.top,
        rect.right,
        rect.bottom,
    ))
}

#[cfg(target_os = "windows")]
fn is_left_mouse_button_down() -> bool {
    extern "system" {
        fn GetAsyncKeyState(v_key: i32) -> i16;
    }
    const VK_LBUTTON: i32 = 0x01;
    unsafe { (GetAsyncKeyState(VK_LBUTTON) as u16 & 0x8000) != 0 }
}

/// Pure geometric check for whether physical cursor `(px, py)` falls inside any of the
/// logical-pixel lyric hit rectangles reported by the frontend (relative to the window origin).
/// Used purely for `WS_EX_TRANSPARENT` dynamic click-through — NEVER for `SetWindowRgn` clipping.
pub fn point_in_hit_rects(
    px: i32,
    py: i32,
    rect_left: i32,
    rect_top: i32,
    scale_factor: f64,
    rects: &[LyricsHitRect],
) -> bool {
    let scale = if scale_factor.is_finite() && scale_factor > 0.25 {
        scale_factor
    } else {
        1.0
    };
    let lx = (px - rect_left) as f64 / scale;
    let ly = (py - rect_top) as f64 / scale;
    rects.iter().any(|r| {
        r.width.is_finite()
            && r.height.is_finite()
            && r.width > 0.0
            && r.height > 0.0
            && lx >= r.x
            && lx <= r.x + r.width
            && ly >= r.y
            && ly <= r.y + r.height
    })
}

#[cfg(target_os = "windows")]
fn query_cursor_in_lyrics_hit_rects(
    window: &WebviewWindow,
    rects: &[LyricsHitRect],
) -> Option<bool> {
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

    Some(point_in_hit_rects(
        pt.x, pt.y, rect.left, rect.top, scale, rects,
    ))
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
/// 1. 30ms `GetCursorPos` unlock hotzone / text-hover polling (parked on Condvar with 0% CPU when not `visible && !fullscreen_hidden`)
/// 2. 1.5s `SHQueryUserNotificationState` fullscreen/game auto-hide watcher
pub fn start_native_watchers(app: AppHandle, native: Arc<NativeState>) {
    // 1. Unlock hotzone & dynamic click-through watcher (Windows only)
    #[cfg(target_os = "windows")]
    {
        let app_hover = app.clone();
        let native_hover = Arc::clone(&native);
        let _ = std::thread::Builder::new()
            .name("flaretune-lyrics-hotzone".into())
            .spawn(move || {
                let mut outside_since: Option<std::time::Instant> = None;
                const COLLAPSE_LEAVE_GRACE: Duration = Duration::from_millis(220);

                loop {
                    // Park silently while lyrics is hidden or auto-hidden by fullscreen
                    if !native_hover.should_poll_lyrics_cursor() {
                        outside_since = None;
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
                        if native_hover
                            .lyrics_hover_expanded
                            .swap(false, Ordering::AcqRel)
                        {
                            let _ = app_hover.emit_to(
                                "lyrics",
                                "lyrics://text-hover",
                                LyricsUnlockHoverEvent { hovered: false },
                            );
                        }
                        let (lock, cvar) = &*native_hover.hover_wake;
                        let mut guard = lock.lock();
                        if !native_hover.should_poll_lyrics_cursor() {
                            // Bounded wait is a safety net in addition to the lock-protected
                            // wakeup, so a missed notification can never park this thread forever.
                            let _ = cvar.wait_for(&mut guard, Duration::from_millis(500));
                        }
                        continue;
                    }

                    let mut emit_unlock_hover: Option<bool> = None;
                    let mut emit_text_hover: Option<bool> = None;

                    if let Some(window) = app_hover.get_webview_window("lyrics") {
                        // Serialize state reads and Win32 style updates with lock/visibility toggles
                        // so a stale unlocked tick can never clear WS_EX_TRANSPARENT after locking.
                        let _vis_guard = native_hover.lyrics_visibility_lock.lock();
                        if !native_hover.should_poll_lyrics_cursor() {
                            outside_since = None;
                        } else {
                            let visible = native_hover.lyrics_visible.load(Ordering::Acquire);
                            let locked = native_hover.lyrics_click_through.load(Ordering::Acquire);

                            if locked {
                                outside_since = None;
                                // Locked mode: keep existing top-center unlock capsule hotzone logic
                                let was_hovered =
                                    native_hover.lyrics_unlock_hovered.load(Ordering::Acquire);
                                if let Some(in_zone) =
                                    query_cursor_in_lyrics_hotzone(&window, was_hovered)
                                {
                                    if in_zone && !was_hovered {
                                        native_hover
                                            .lyrics_unlock_hovered
                                            .store(true, Ordering::Release);
                                        let _ = apply_lyrics_click_through_style(
                                            &window,
                                            false,
                                            visible,
                                        );
                                        emit_unlock_hover = Some(true);
                                    } else if !in_zone && was_hovered {
                                        native_hover
                                            .lyrics_unlock_hovered
                                            .store(false, Ordering::Release);
                                        let _ = apply_lyrics_click_through_style(
                                            &window,
                                            true,
                                            visible,
                                        );
                                        emit_unlock_hover = Some(false);
                                    } else if !in_zone && !was_hovered {
                                        // Idempotent guard: ensure locked mode never permanently
                                        // loses WS_EX_LAYERED | WS_EX_TRANSPARENT.
                                        let _ = set_lyrics_passthrough_style(&window, true);
                                    }
                                }
                            } else {
                                // Unlocked mode: Kugou-style pure WS_EX_LAYERED | WS_EX_TRANSPARENT dynamic click-through.
                                // Rust's Win32 cursor watcher is the sole source of truth for expansion/collapse.
                                // set_lyrics_passthrough_style checks target != ex_style before calling SetWindowLongW,
                                // so calling it directly ensures tao can never silently clear click-through after resize/move.
                                let expanded =
                                    native_hover.lyrics_hover_expanded.load(Ordering::Acquire);
                                if expanded {
                                    let _ = set_lyrics_passthrough_style(&window, false);
                                    if !is_left_mouse_button_down()
                                        && query_cursor_in_lyrics_window(&window) == Some(false)
                                    {
                                        let now = std::time::Instant::now();
                                        let since = *outside_since.get_or_insert(now);
                                        if now.duration_since(since) >= COLLAPSE_LEAVE_GRACE {
                                            outside_since = None;
                                            native_hover
                                                .lyrics_hover_expanded
                                                .store(false, Ordering::Release);
                                            let _ = set_lyrics_passthrough_style(&window, true);
                                            emit_text_hover = Some(false);
                                        }
                                    } else {
                                        outside_since = None;
                                    }
                                } else {
                                    outside_since = None;
                                    let rects = native_hover.lyrics_hit_rects.lock().clone();
                                    if rects.is_empty() {
                                        let _ = set_lyrics_passthrough_style(&window, true);
                                    } else if query_cursor_in_lyrics_hit_rects(&window, &rects)
                                        == Some(true)
                                        && !is_left_mouse_button_down()
                                    {
                                        let _ = set_lyrics_passthrough_style(&window, false);
                                        native_hover
                                            .lyrics_hover_expanded
                                            .store(true, Ordering::Release);
                                        emit_text_hover = Some(true);
                                    } else {
                                        let _ = set_lyrics_passthrough_style(&window, true);
                                    }
                                }
                            }
                        }
                    }

                    if let Some(hovered) = emit_unlock_hover {
                        let _ = app_hover.emit_to(
                            "lyrics",
                            "lyrics://unlock-hover",
                            LyricsUnlockHoverEvent { hovered },
                        );
                    }
                    if let Some(hovered) = emit_text_hover {
                        let _ = app_hover.emit_to(
                            "lyrics",
                            "lyrics://text-hover",
                            LyricsUnlockHoverEvent { hovered },
                        );
                    }

                    std::thread::sleep(Duration::from_millis(30));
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
                let mut emit_collapse_hover = false;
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
                                emit_collapse_hover = native
                                    .lyrics_hover_expanded
                                    .swap(false, Ordering::AcqRel);
                                if let Some(win) = app.get_webview_window("lyrics") {
                                    let _ = show_window_no_activate(&win);
                                    let _ = apply_lyrics_click_through_style(&win, true, true);
                                }
                                wake_hover = true;
                            }
                        }
                    } else if fullscreen_active && !currently_hidden {
                        native
                            .lyrics_fullscreen_hidden
                            .store(true, Ordering::Release);
                        emit_collapse_hover = native
                            .lyrics_hover_expanded
                            .swap(false, Ordering::AcqRel);
                        if let Some(win) = app.get_webview_window("lyrics") {
                            let _ = hide_window_force(&win);
                        }
                        wake_hover = true;
                    } else if !fullscreen_active && currently_hidden {
                        native
                            .lyrics_fullscreen_hidden
                            .store(false, Ordering::Release);
                        emit_collapse_hover = native
                            .lyrics_hover_expanded
                            .swap(false, Ordering::AcqRel);
                        if let Some(win) = app.get_webview_window("lyrics") {
                            let _ = show_window_no_activate(&win);
                            let _ = apply_lyrics_click_through_style(&win, true, true);
                        }
                        wake_hover = true;
                    }
                }
                if emit_collapse_hover {
                    let _ = app.emit_to(
                        "lyrics",
                        "lyrics://text-hover",
                        LyricsUnlockHoverEvent { hovered: false },
                    );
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
        maximized: false,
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
        maximized: false,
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

fn sanitize_scale_factor(scale: f64) -> f64 {
    if scale.is_finite() && scale > 0.25 {
        scale
    } else {
        1.0
    }
}

/// Validate saved window bounds against online monitors and adjust dimensions/position for
/// the target monitor's DPI `scale_factor` and work area.
pub fn resolve_bounds_for_monitor(
    bounds: &WindowBounds,
    monitors: &[WorkAreaRect],
) -> Option<WindowBounds> {
    if !is_plausible_bounds(bounds) || monitors.is_empty() {
        return None;
    }
    let cx = bounds.x + (bounds.width as i32) / 2;
    let cy = bounds.y + (bounds.height as i32) / 2;

    let monitor = monitors.iter().find(|m| {
        let right = m.x + m.width as i32;
        let bottom = m.y + m.height as i32;
        cx >= m.x && cx <= right && cy >= m.y && cy <= bottom
    })?;

    let saved_scale = sanitize_scale_factor(bounds.scale_factor);
    let monitor_scale = sanitize_scale_factor(monitor.scale_factor);

    let (raw_w, raw_h) = if (saved_scale - monitor_scale).abs() > 0.01 {
        let ratio = monitor_scale / saved_scale;
        (
            ((bounds.width as f64) * ratio).round() as u32,
            ((bounds.height as f64) * ratio).round() as u32,
        )
    } else {
        (bounds.width, bounds.height)
    };

    let width = raw_w.clamp(100, monitor.width.max(100));
    let height = raw_h.clamp(40, monitor.height.max(40));

    let max_x = monitor.x + (monitor.width as i32 - width as i32).max(0);
    let max_y = monitor.y + (monitor.height as i32 - height as i32).max(0);
    let x = bounds.x.clamp(monitor.x, max_x);
    let y = bounds.y.clamp(monitor.y, max_y);

    Some(WindowBounds {
        x,
        y,
        width,
        height,
        scale_factor: monitor_scale,
        maximized: bounds.maximized,
    })
}

/// Restore saved geometry for `main`, `lyrics`, or `mini`, validating against monitor work areas
/// and DPI scale factor, and re-applying maximized state for `main` after restoring normal bounds.
pub fn restore_window_bounds(
    window: &WebviewWindow,
    native: &NativeState,
    kind: ManagedWindowKind,
) {
    let (monitors, primary) = collect_monitor_work_areas(window);
    let saved = native.saved_bounds(kind);
    let should_maximize =
        matches!(kind, ManagedWindowKind::Main) && saved.map(|b| b.maximized).unwrap_or(false);

    let target = saved
        .and_then(|b| resolve_bounds_for_monitor(&b, &monitors))
        .or_else(|| {
            primary.and_then(|p| match kind {
                ManagedWindowKind::Main => None,
                ManagedWindowKind::Lyrics => Some(default_lyrics_bounds(
                    &p,
                    LYRICS_DEFAULT_WIDTH,
                    LYRICS_DEFAULT_HEIGHT,
                )),
                ManagedWindowKind::Mini => Some(default_mini_bounds(
                    &p,
                    MINI_WIDTH_LOGICAL as u32,
                    MINI_COMPACT_HEIGHT_LOGICAL as u32,
                )),
            })
        });

    if let Some(bounds) = target {
        if matches!(kind, ManagedWindowKind::Lyrics | ManagedWindowKind::Main) {
            let _ = window.set_size(PhysicalSize::new(bounds.width, bounds.height));
        }
        let _ = window.set_position(PhysicalPosition::new(bounds.x, bounds.y));
    }

    if should_maximize {
        let _ = window.maximize();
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
            // Maximized bounds cover the full screen including the taskbar; only record
            // `maximized = true` so the saved normal position/size remain intact.
            if win_clone.is_maximized().unwrap_or(false) {
                native.record_window_maximized(kind, true);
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
                        maximized: false,
                    },
                );
            }
        }
    });
}

// --- Shared Internal Window Helpers (used by IPC, Tray, and Global Shortcuts) ---

fn ensure_lyrics_window(app: &AppHandle, state: &Arc<NativeState>) -> Result<WebviewWindow, IpcError> {
    if let Some(window) = app.get_webview_window("lyrics") {
        return Ok(window);
    }
    let window = WebviewWindowBuilder::new(
        app,
        "lyrics",
        WebviewUrl::App("/#/lyrics".into()),
    )
    .title("FlareTune Lyrics")
    .inner_size(LYRICS_DEFAULT_WIDTH as f64, LYRICS_DEFAULT_HEIGHT as f64)
    .min_inner_size(LYRICS_MIN_WIDTH as f64, LYRICS_MIN_HEIGHT as f64)
    .decorations(false)
    .transparent(true)
    .always_on_top(true)
    .skip_taskbar(true)
    .resizable(true)
    .shadow(false)
    .visible(false)
    .build()
    .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to create lyrics window: {e}")))?;

    configure_lyrics_window_styles(&window);
    restore_window_bounds(&window, state, ManagedWindowKind::Lyrics);
    attach_bounds_persistence(&window, Arc::clone(state), ManagedWindowKind::Lyrics);

    let app_handle = app.clone();
    let native_for_close = Arc::clone(state);
    window.on_window_event(move |event| {
        if let tauri::WindowEvent::CloseRequested { api, .. } = event {
            api.prevent_close();
            let app_bg = app_handle.clone();
            let native_bg = Arc::clone(&native_for_close);
            tauri::async_runtime::spawn_blocking(move || {
                let _ = toggle_lyrics_window_internal(&app_bg, &native_bg, Some(false));
            });
        }
    });

    Ok(window)
}

fn ensure_mini_window(app: &AppHandle, state: &Arc<NativeState>) -> Result<WebviewWindow, IpcError> {
    if let Some(window) = app.get_webview_window("mini") {
        return Ok(window);
    }
    let window = WebviewWindowBuilder::new(app, "mini", WebviewUrl::App("/#/mini".into()))
        .title("FlareTune Mini")
        .inner_size(MINI_WIDTH_LOGICAL, MINI_COMPACT_HEIGHT_LOGICAL)
        .decorations(false)
        .transparent(true)
        .always_on_top(true)
        .skip_taskbar(true)
        .resizable(false)
        .shadow(false)
        .visible(false)
        .build()
        .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to create mini window: {e}")))?;

    if let Err(err) = window.set_icon(tauri::include_image!("icons/128x128@2x.png")) {
        eprintln!("[flaretune] Mini window set_icon failed: {err}");
    }
    restore_window_bounds(&window, state, ManagedWindowKind::Mini);
    attach_bounds_persistence(&window, Arc::clone(state), ManagedWindowKind::Mini);

    let app_handle = app.clone();
    let native_for_close = Arc::clone(state);
    let mini_win_clone = window.clone();
    window.on_window_event(move |event| {
        if let tauri::WindowEvent::CloseRequested { api, .. } = event {
            api.prevent_close();
            let _ = mini_win_clone.hide();
            let next_state = native_for_close.set_mini_visible(false);
            let _ = app_handle.emit("mini://window-state", next_state);
        }
    });

    Ok(window)
}

pub fn toggle_lyrics_window_internal(
    app: &AppHandle,
    state: &NativeState,
    visible: Option<bool>,
) -> Result<LyricsWindowState, IpcError> {
    let next_state = {
        let _vis_guard = state.lyrics_visibility_lock.lock();
        let current = state.lyrics_visible.load(Ordering::Acquire);
        let target = visible.unwrap_or(!current);

        if !target {
            let next = state.set_lyrics_visible(false);
            if let Some(window) = app.get_webview_window("lyrics") {
                hide_window_force(&window)?;
            }
            next
        } else {
            let window = match app.get_webview_window("lyrics") {
                Some(w) => w,
                None => {
                    let native_arc = app
                        .try_state::<Arc<NativeState>>()
                        .map(|s| Arc::clone(s.inner()))
                        .ok_or_else(|| {
                            IpcError::new("STATE_NOT_FOUND", "NativeState not managed")
                        })?;
                    ensure_lyrics_window(app, &native_arc)?
                }
            };

            // Reset hover state and start collapsed with WS_EX_TRANSPARENT enabled before
            // waking the cursor watcher so blank areas pass clicks through immediately from ms 0.
            restore_window_bounds(&window, state, ManagedWindowKind::Lyrics);
            if let Err(err) = show_window_no_activate(&window) {
                return Err(err);
            }
            state.lyrics_hover_expanded.store(false, Ordering::Release);
            let _ = apply_lyrics_click_through_style(&window, true, true);
            state.set_lyrics_visible(true)
        }
    };

    let _ = app.emit("lyrics://window-state", next_state.clone());
    Ok(next_state)
}

pub fn set_lyrics_click_through_internal(
    app: &AppHandle,
    state: &NativeState,
    enabled: bool,
) -> Result<LyricsWindowState, IpcError> {
    let next_state = {
        let _vis_guard = state.lyrics_visibility_lock.lock();
        let prev_enabled = state.lyrics_click_through.load(Ordering::Acquire);
        // Update logical lock state before applying Win32 styles so the cursor watcher
        // always observes the new lock state under the same mutex.
        let next = state.set_lyrics_click_through(enabled);
        if let Some(window) = app.get_webview_window("lyrics") {
            let keep_visible = state.lyrics_visible.load(Ordering::Acquire)
                && !state.lyrics_fullscreen_hidden.load(Ordering::Acquire);
            // Both locked mode and freshly unlocked (collapsed) mode start with WS_EX_TRANSPARENT
            // so non-text blank areas never block clicks before the cursor enters lyric text.
            if let Err(err) = apply_lyrics_click_through_style(&window, true, keep_visible) {
                let _ = state.set_lyrics_click_through(prev_enabled);
                return Err(err);
            }
        }
        next
    };

    if !enabled {
        let _ = app.emit_to(
            "lyrics",
            "lyrics://unlock-hover",
            LyricsUnlockHoverEvent { hovered: false },
        );
        let _ = app.emit_to(
            "lyrics",
            "lyrics://text-hover",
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
    let _vis_guard = state.mini_visibility_lock.lock();
    let current = state.mini_visible.load(Ordering::Acquire);
    let target = visible.unwrap_or(!current);

    if target {
        let window = match app.get_webview_window("mini") {
            Some(w) => w,
            None => {
                let native_arc = app
                    .try_state::<Arc<NativeState>>()
                    .map(|s| Arc::clone(s.inner()))
                    .ok_or_else(|| IpcError::new("STATE_NOT_FOUND", "NativeState not managed"))?;
                ensure_mini_window(app, &native_arc)?
            }
        };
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
        if let Some(window) = app.get_webview_window("mini") {
            window.hide().map_err(|e| {
                IpcError::new("WINDOW_ERROR", format!("Failed to hide mini window: {e}"))
            })?;
        }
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
    let mut failed: Vec<&str> = Vec::new();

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
            failed.push(combo);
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
                        let app_bg = app_handle.clone();
                        let native_bg = Arc::clone(&native_clone);
                        tauri::async_runtime::spawn_blocking(move || {
                            let _ = toggle_lyrics_window_internal(&app_bg, &native_bg, None);
                        });
                    }
                })
        {
            eprintln!(
                "[flaretune] Global shortcut 'Ctrl+Alt+D' already in use or unavailable: {err}"
            );
            failed.push("Ctrl+Alt+D");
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
            failed.push("Ctrl+Alt+L");
        }
    }

    if !failed.is_empty() {
        let failed_owned: Vec<String> = failed.into_iter().map(str::to_string).collect();
        native.set_failed_shortcuts(failed_owned.clone());
        let _ = app.emit("native://shortcut-status", failed_owned);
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

/// Return a deep-link callback that arrived before the frontend registered its listener.
#[tauri::command]
pub fn take_google_callback() -> Option<String> {
    take_pending_google_callback()
}

/// Return and clear any global shortcuts that failed to register during startup.
#[tauri::command]
pub fn take_failed_shortcuts(state: State<'_, Arc<NativeState>>) -> Vec<String> {
    state.take_failed_shortcuts()
}

fn is_loopback_host(host: &str) -> bool {
    let lower = host.to_ascii_lowercase();
    matches!(lower.as_str(), "localhost" | "127.0.0.1" | "::1" | "[::1]")
}

pub fn validate_external_url(raw: &str) -> Result<String, IpcError> {
    let trimmed = raw.trim();
    if trimmed.is_empty()
        || trimmed.len() > 4096
        || trimmed.chars().any(|c| c.is_whitespace() || c.is_control())
    {
        return Err(IpcError::new("INVALID_URL", "Invalid external URL"));
    }
    let parsed = reqwest::Url::parse(trimmed)
        .map_err(|_| IpcError::new("INVALID_URL", "Invalid external URL"))?;
    let host = parsed
        .host_str()
        .ok_or_else(|| IpcError::new("INVALID_URL", "Invalid external URL"))?;
    match parsed.scheme() {
        "https" => {}
        "http" if is_loopback_host(host) => {}
        _ => {
            return Err(IpcError::new(
                "INVALID_URL",
                "External URL must use https:// (http:// is only allowed for loopback hosts)",
            ));
        }
    }
    Ok(trimmed.to_string())
}

/// Open an http(s) URL in the user's default browser.
#[tauri::command]
pub async fn open_external_url(url: String) -> Result<(), IpcError> {
    let validated = validate_external_url(&url)?;
    // ShellExecuteW can block on slow shell extensions; keep it off the IPC thread.
    tauri::async_runtime::spawn_blocking(move || open_external_url_blocking(&validated))
        .await
        .map_err(|err| {
            IpcError::new(
                "OPEN_FAILED",
                format!("Failed to open the default browser: {err}"),
            )
        })?
}

fn open_external_url_blocking(validated: &str) -> Result<(), IpcError> {
    let trimmed = validated;

    #[cfg(target_os = "windows")]
    {
        use std::ffi::OsStr;
        use std::os::windows::ffi::OsStrExt;
        use windows::core::PCWSTR;
        use windows::Win32::UI::Shell::ShellExecuteW;
        use windows::Win32::UI::WindowsAndMessaging::SW_SHOWNORMAL;

        let to_wide = |text: &str| -> Vec<u16> {
            OsStr::new(text)
                .encode_wide()
                .chain(std::iter::once(0))
                .collect()
        };
        let verb = to_wide("open");
        let target = to_wide(trimmed);
        let result = unsafe {
            ShellExecuteW(
                None,
                PCWSTR(verb.as_ptr()),
                PCWSTR(target.as_ptr()),
                PCWSTR::null(),
                PCWSTR::null(),
                SW_SHOWNORMAL,
            )
        };
        // ShellExecuteW returns a value > 32 on success.
        if result.0 as isize <= 32 {
            return Err(IpcError::new(
                "OPEN_FAILED",
                "Failed to open the default browser",
            ));
        }
        Ok(())
    }

    #[cfg(not(target_os = "windows"))]
    {
        let _ = trimmed;
        Err(IpcError::new(
            "UNSUPPORTED",
            "External browser is only implemented on Windows",
        ))
    }
}

static ACTIVE_LOOPBACK_CANCEL: std::sync::OnceLock<Mutex<Option<Arc<AtomicBool>>>> =
    std::sync::OnceLock::new();

fn loopback_cancel_slot() -> &'static Mutex<Option<Arc<AtomicBool>>> {
    ACTIVE_LOOPBACK_CANCEL.get_or_init(|| Mutex::new(None))
}

fn cancel_active_loopback_listener() {
    if let Some(prev) = loopback_cancel_slot().lock().take() {
        prev.store(true, Ordering::Release);
    }
}

/// Extract the request target from an HTTP/1.x GET request line.
fn parse_loopback_request_target(request_bytes: &[u8]) -> Option<String> {
    let text = std::str::from_utf8(request_bytes).ok()?;
    let line = text.lines().next()?.trim_end_matches('\r');
    let mut parts = line.split_whitespace();
    let method = parts.next()?;
    let target = parts.next()?;
    let version = parts.next()?;
    if method != "GET" || !version.starts_with("HTTP/1.") || !target.starts_with('/') {
        return None;
    }
    Some(target.to_string())
}

fn write_http_response(stream: &mut std::net::TcpStream, status: &str, content_type: &str, body: &str) {
    use std::io::Write;
    let resp = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {content_type}\r\nCache-Control: no-store\r\nContent-Length: {}\r\nConnection: close\r\n\r\n{body}",
        body.len()
    );
    let _ = stream.write_all(resp.as_bytes());
    let _ = stream.flush();
}

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum LoopbackCallbackOutcome {
    Code,
    Error,
}

/// Validate that `target` is a Google OAuth callback carrying a non-empty `code` or `error`
/// query parameter. Anything else must not complete (or cancel) the pending loopback wait.
fn parse_loopback_callback_outcome(target: &str) -> Option<LoopbackCallbackOutcome> {
    let url = reqwest::Url::parse(&format!("http://127.0.0.1{target}")).ok()?;
    if url.path().trim_end_matches('/') != "/auth/google/callback" {
        return None;
    }
    let mut code_count = 0usize;
    let mut error_count = 0usize;
    let mut has_empty_param = false;
    for (key, value) in url.query_pairs() {
        let is_empty = value.trim().is_empty();
        match key.as_ref() {
            "code" => {
                if is_empty {
                    has_empty_param = true;
                } else {
                    code_count += 1;
                }
            }
            "error" => {
                if is_empty {
                    has_empty_param = true;
                } else {
                    error_count += 1;
                }
            }
            _ => {}
        }
    }
    if has_empty_param {
        return None;
    }
    match (code_count, error_count) {
        (1, 0) => Some(LoopbackCallbackOutcome::Code),
        (0, 1) => Some(LoopbackCallbackOutcome::Error),
        // Repeated code/error, missing params, or mixed code+error: keep waiting.
        _ => None,
    }
}

/// Apply freshly pushed UI labels to all native controls.
pub fn apply_ui_strings(app: &AppHandle, strings: &UiStrings) {
    if let Some(state) = app.try_state::<Arc<NativeState>>() {
        if let Some(handles) = state.tray_handles.lock().as_ref() {
            handles.apply_strings(strings);
        }
        state.taskbar.set_strings(app);
    }
}

/// Start a one-shot RFC 8252 loopback HTTP listener on `127.0.0.1:0` to receive
/// the Google OAuth callback from the system browser without URL scheme registration.
#[tauri::command]
pub fn start_google_loopback_listener(
    app: AppHandle,
    language: Option<String>,
) -> Result<u16, IpcError> {
    let language = language.unwrap_or_else(|| "en".into());
    cancel_active_loopback_listener();

    let listener = std::net::TcpListener::bind("127.0.0.1:0")
        .map_err(|e| IpcError::new("LOOPBACK_ERROR", format!("Failed to bind local callback port: {e}")))?;
    let port = listener
        .local_addr()
        .map_err(|e| IpcError::new("LOOPBACK_ERROR", format!("Failed to read callback port: {e}")))?
        .port();
    listener
        .set_nonblocking(true)
        .map_err(|e| IpcError::new("LOOPBACK_ERROR", format!("Failed to configure callback listener: {e}")))?;

    let cancel = Arc::new(AtomicBool::new(false));
    *loopback_cancel_slot().lock() = Some(Arc::clone(&cancel));

    std::thread::spawn(move || {
        use std::io::Read;
        let deadline = std::time::Instant::now() + std::time::Duration::from_secs(10 * 60);
        while !cancel.load(Ordering::Acquire) && std::time::Instant::now() < deadline {
            match listener.accept() {
                Ok((mut stream, _addr)) => {
                    let _ = stream.set_read_timeout(Some(std::time::Duration::from_secs(3)));
                    let _ = stream.set_write_timeout(Some(std::time::Duration::from_secs(3)));
                    let mut buf = [0u8; 8192];
                    let n = match stream.read(&mut buf) {
                        Ok(n) if n > 0 => n,
                        _ => continue,
                    };
                    let Some(target) = parse_loopback_request_target(&buf[..n]) else {
                        write_http_response(&mut stream, "400 Bad Request", "text/plain; charset=utf-8", "Bad Request");
                        continue;
                    };
                    let path_only = target.split('?').next().unwrap_or(target.as_str()).trim_end_matches('/');
                    if path_only == "/favicon.ico" {
                        write_http_response(&mut stream, "204 No Content", "text/plain", "");
                        continue;
                    }
                    if path_only != "/auth/google/callback" {
                        write_http_response(&mut stream, "404 Not Found", "text/plain; charset=utf-8", "Not Found");
                        continue;
                    }
                    let Some(outcome) = parse_loopback_callback_outcome(&target) else {
                        // Unrelated local requests (or callbacks missing code/error) get a
                        // bad-request response and the listener keeps waiting for the real
                        // browser redirect instead of terminating the login attempt early.
                        write_http_response(&mut stream, "400 Bad Request", "text/plain; charset=utf-8", "Bad Request");
                        continue;
                    };
                    let success = matches!(outcome, LoopbackCallbackOutcome::Code);
                    write_http_response(
                        &mut stream,
                        "200 OK",
                        "text/html; charset=utf-8",
                        &loopback_pages::result_html(success, &language),
                    );
                    let callback_url = format!("http://127.0.0.1:{port}{target}");
                    set_pending_google_callback(callback_url);
                    if let Some(window) = app.get_webview_window("main") {
                        let _ = window.unminimize();
                        let _ = window.show();
                        let _ = window.set_focus();
                    }
                    let _ = app.emit("native://google-callback", ());
                    break;
                }
                Err(ref err) if err.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(std::time::Duration::from_millis(50));
                }
                Err(_) => break,
            }
        }
        let mut slot = loopback_cancel_slot().lock();
        if let Some(current) = slot.as_ref() {
            if Arc::ptr_eq(current, &cancel) {
                slot.take();
            }
        }
    });

    Ok(port)
}

#[tauri::command]
pub fn cancel_google_loopback_listener() {
    cancel_active_loopback_listener();
}

/// Format the main window title (shown in the taskbar thumbnail header) and tray tooltip.
pub fn format_window_title(track: Option<&UnifiedTrack>, status: PlaybackStatus) -> String {
    if !matches!(
        status,
        PlaybackStatus::Playing | PlaybackStatus::Paused | PlaybackStatus::Loading
    ) {
        return "FlareTune".to_string();
    }
    let Some(t) = track else {
        return "FlareTune".to_string();
    };
    let title = t.display_title.as_deref().unwrap_or(&t.title).trim();
    let artist = t.artist.trim();
    if title.is_empty() {
        return "FlareTune".to_string();
    }
    if artist.is_empty() {
        format!("{title} · FlareTune")
    } else {
        format!("{title} - {artist} · FlareTune")
    }
}

#[tauri::command]
pub fn window_show_main(app: AppHandle) -> Result<(), IpcError> {
    if let Some(window) = app.get_webview_window("main") {
        let _ = window.unminimize();
        let _ = window.show();
        let _ = window.set_focus();
    }
    if let Some(native) = app.try_state::<Arc<NativeState>>() {
        native.ensure_taskbar_attached(&app);
    }
    Ok(())
}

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
pub async fn lyrics_window_toggle(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    visible: Option<bool>,
) -> Result<LyricsWindowState, IpcError> {
    let native = Arc::clone(state.inner());
    tauri::async_runtime::spawn_blocking(move || {
        toggle_lyrics_window_internal(&app, &native, visible)
    })
    .await
    .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Lyrics window task failed: {e}")))?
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
pub async fn lyrics_set_auto_hide_fullscreen(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    enabled: bool,
) -> Result<NativePrefs, IpcError> {
    let updated = state.set_auto_hide_fullscreen(enabled);
    if !enabled {
        let app_bg = app.clone();
        let native_bg = Arc::clone(state.inner());
        let _ = tauri::async_runtime::spawn_blocking(move || {
            let mut wake_hover = false;
            let mut emit_collapse_hover = false;
            {
                let _vis_guard = native_bg.lyrics_visibility_lock.lock();
                if native_bg.lyrics_fullscreen_hidden.swap(false, Ordering::AcqRel)
                    && native_bg.lyrics_visible.load(Ordering::Acquire)
                {
                    emit_collapse_hover = native_bg
                        .lyrics_hover_expanded
                        .swap(false, Ordering::AcqRel);
                    if let Some(win) = app_bg.get_webview_window("lyrics") {
                        let _ = show_window_no_activate(&win);
                        let _ = apply_lyrics_click_through_style(&win, true, true);
                    }
                    wake_hover = true;
                }
            }
            if emit_collapse_hover {
                let _ = app_bg.emit_to(
                    "lyrics",
                    "lyrics://text-hover",
                    LyricsUnlockHoverEvent { hovered: false },
                );
            }
            if wake_hover {
                native_bg.wake_hover_watcher();
            }
        })
        .await;
    }
    let _ = app.emit("native://prefs-changed", updated.clone());
    Ok(updated)
}

#[tauri::command]
pub async fn mini_window_toggle(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    visible: Option<bool>,
    hide_main: Option<bool>,
) -> Result<MiniWindowState, IpcError> {
    let native = Arc::clone(state.inner());
    tauri::async_runtime::spawn_blocking(move || {
        toggle_mini_window_internal(&app, &native, visible, hide_main)
    })
    .await
    .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Mini window task failed: {e}")))?
}

#[tauri::command]
pub fn mini_window_set_expanded(
    app: AppHandle,
    state: State<'_, Arc<NativeState>>,
    expanded: bool,
) -> Result<MiniWindowState, IpcError> {
    if let Some(window) = app.get_webview_window("mini") {
        let target_h = if expanded {
            MINI_EXPANDED_HEIGHT_LOGICAL
        } else {
            MINI_COMPACT_HEIGHT_LOGICAL
        };
        window
            .set_size(LogicalSize::new(MINI_WIDTH_LOGICAL, target_h))
            .map_err(|e| IpcError::new("WINDOW_ERROR", format!("Failed to resize mini window: {e}")))?;
    }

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
pub fn lyrics_window_set_hit_rects(
    state: State<'_, Arc<NativeState>>,
    rects: Vec<LyricsHitRect>,
) -> Result<(), IpcError> {
    let clamped: Vec<LyricsHitRect> = rects
        .into_iter()
        .filter(|r| {
            r.x.is_finite()
                && r.y.is_finite()
                && r.width.is_finite()
                && r.height.is_finite()
                && r.width > 0.0
                && r.height > 0.0
        })
        .take(64)
        .collect();
    *state.lyrics_hit_rects.lock() = clamped;
    state.wake_hover_watcher();
    Ok(())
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
    fn window_rect_hit_test_matches_inclusive_bounds() {
        assert!(point_in_window_rect(100, 200, 100, 200, 500, 360));
        assert!(point_in_window_rect(500, 360, 100, 200, 500, 360));
        assert!(point_in_window_rect(300, 280, 100, 200, 500, 360));
        assert!(!point_in_window_rect(99, 280, 100, 200, 500, 360));
        assert!(!point_in_window_rect(300, 361, 100, 200, 500, 360));
    }

    #[test]
    fn hit_rects_match_logical_bounds_and_dpi_scaling() {
        let rects = vec![
            LyricsHitRect {
                x: 120.0,
                y: 40.0,
                width: 240.0,
                height: 36.0,
            },
            LyricsHitRect {
                x: 0.0,
                y: 0.0,
                width: 0.0,
                height: 10.0,
            },
        ];
        // Empty slice never hits
        assert!(!point_in_hit_rects(150, 50, 0, 0, 1.0, &[]));
        // Scale 1.0 at origin (100, 200)
        assert!(point_in_hit_rects(220, 240, 100, 200, 1.0, &rects));
        assert!(point_in_hit_rects(460, 276, 100, 200, 1.0, &rects));
        assert!(!point_in_hit_rects(219, 240, 100, 200, 1.0, &rects));
        assert!(!point_in_hit_rects(220, 277, 100, 200, 1.0, &rects));
        // Zero-width rect is ignored
        assert!(!point_in_hit_rects(100, 205, 100, 200, 1.0, &rects));
        // Scale 1.5 DPI: logical (120..360, 40..76) -> physical offset (180..540, 60..114)
        assert!(point_in_hit_rects(280, 260, 100, 200, 1.5, &rects));
        assert!(point_in_hit_rects(640, 314, 100, 200, 1.5, &rects));
        assert!(!point_in_hit_rects(279, 260, 100, 200, 1.5, &rects));
    }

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
            maximized: false,
        };
        assert!(is_bounds_visible_on_monitors(&valid, &[primary]));

        // Previously on a second monitor to the right (now unplugged)
        let unplugged = WindowBounds {
            x: 2400,
            y: 500,
            width: 960,
            height: 160,
            scale_factor: 1.0,
            maximized: false,
        };
        assert!(!is_bounds_visible_on_monitors(&unplugged, &[primary]));

        // Windows minimized sentinel (-32000)
        let minimized = WindowBounds {
            x: -32000,
            y: -32000,
            width: 960,
            height: 160,
            scale_factor: 1.0,
            maximized: false,
        };
        assert!(!is_bounds_visible_on_monitors(&minimized, &[primary]));
    }

    #[test]
    fn window_bounds_deserializes_legacy_json_without_maximized() {
        let legacy = r#"{"x":120,"y":80,"width":1280,"height":800,"scaleFactor":1.25}"#;
        let parsed: WindowBounds = serde_json::from_str(legacy).expect("legacy JSON should parse");
        assert_eq!(parsed.x, 120);
        assert_eq!(parsed.y, 80);
        assert_eq!(parsed.width, 1280);
        assert_eq!(parsed.height, 800);
        assert_eq!(parsed.scale_factor, 1.25);
        assert!(!parsed.maximized);

        let legacy_no_scale = r#"{"x":10,"y":20,"width":900,"height":600}"#;
        let parsed_no_scale: WindowBounds =
            serde_json::from_str(legacy_no_scale).expect("legacy JSON without scaleFactor should parse");
        assert_eq!(parsed_no_scale.scale_factor, 1.0);
        assert!(!parsed_no_scale.maximized);
    }

    #[test]
    fn window_bounds_maximized_round_trips_and_preserves_normal_geometry() {
        let original = WindowBounds {
            x: 160,
            y: 100,
            width: 1200,
            height: 760,
            scale_factor: 1.5,
            maximized: true,
        };
        let store = WindowBoundsStore {
            main: Some(original),
            lyrics: None,
            mini: None,
        };
        let json = serde_json::to_string(&store).expect("serialize WindowBoundsStore");
        let decoded: WindowBoundsStore =
            serde_json::from_str(&json).expect("deserialize WindowBoundsStore");
        assert_eq!(decoded.main, Some(original));

        // Verify record_window_maximized only flips the flag and never overwrites normal geometry.
        let tmp_dir = std::env::temp_dir().join(format!(
            "flaretune-bounds-test-{}",
            std::process::id()
        ));
        let state = Arc::new(NativeState::new(tmp_dir.clone()));
        let normal = WindowBounds {
            x: 200,
            y: 120,
            width: 1100,
            height: 720,
            scale_factor: 1.25,
            maximized: false,
        };
        state.bounds.lock().main = Some(normal);

        assert!(state.set_window_maximized_in_memory(ManagedWindowKind::Main, true));
        assert!(!state.set_window_maximized_in_memory(ManagedWindowKind::Main, true));
        assert!(!state.set_window_maximized_in_memory(ManagedWindowKind::Lyrics, true));
        let after = state.saved_bounds(ManagedWindowKind::Main).unwrap();
        assert!(after.maximized);
        assert_eq!(after.x, normal.x);
        assert_eq!(after.y, normal.y);
        assert_eq!(after.width, normal.width);
        assert_eq!(after.height, normal.height);
        assert_eq!(after.scale_factor, normal.scale_factor);
        let _ = std::fs::remove_dir_all(&tmp_dir);
    }

    #[test]
    fn resolve_bounds_for_monitor_handles_dpi_scaling_and_clamping() {
        let monitor_1x = WorkAreaRect {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.0,
        };
        let monitor_15x = WorkAreaRect {
            x: 0,
            y: 0,
            width: 1920,
            height: 1040,
            scale_factor: 1.5,
        };

        // Same DPI keeps exact bounds and preserves maximized flag
        let saved_same = WindowBounds {
            x: 100,
            y: 80,
            width: 1280,
            height: 800,
            scale_factor: 1.0,
            maximized: true,
        };
        assert_eq!(
            resolve_bounds_for_monitor(&saved_same, &[monitor_1x]),
            Some(saved_same)
        );

        // Downscale 2.0 -> 1.0 halves physical width/height
        let saved_2x = WindowBounds {
            x: 200,
            y: 100,
            width: 2400,
            height: 1600,
            scale_factor: 2.0,
            maximized: false,
        };
        let resolved_down = resolve_bounds_for_monitor(&saved_2x, &[monitor_1x]).unwrap();
        assert_eq!(resolved_down.width, 1200);
        assert_eq!(resolved_down.height, 800);
        assert_eq!(resolved_down.scale_factor, 1.0);
        assert_eq!(resolved_down.x, 200);
        assert_eq!(resolved_down.y, 100);

        // Upscale 1.0 -> 1.5 scales width/height and clamps to monitor work area
        let saved_1x_large = WindowBounds {
            x: 400,
            y: 200,
            width: 1400,
            height: 800,
            scale_factor: 1.0,
            maximized: true,
        };
        let resolved_up = resolve_bounds_for_monitor(&saved_1x_large, &[monitor_15x]).unwrap();
        assert_eq!(resolved_up.width, 1920); // 1400 * 1.5 = 2100, clamped to 1920
        assert_eq!(resolved_up.height, 1040); // 800 * 1.5 = 1200, clamped to 1040
        assert_eq!(resolved_up.x, 0);
        assert_eq!(resolved_up.y, 0);
        assert_eq!(resolved_up.scale_factor, 1.5);
        assert!(resolved_up.maximized);

        // Off-screen monitor returns None
        let offscreen = WindowBounds {
            x: 2500,
            y: 200,
            width: 1000,
            height: 700,
            scale_factor: 1.0,
            maximized: false,
        };
        assert_eq!(resolve_bounds_for_monitor(&offscreen, &[monitor_1x]), None);

        // Right/bottom edge overflow gets clamped back inside the work area
        let overflow = WindowBounds {
            x: 1300,
            y: 600,
            width: 900,
            height: 600,
            scale_factor: 1.0,
            maximized: false,
        };
        let resolved_clamped = resolve_bounds_for_monitor(&overflow, &[monitor_1x]).unwrap();
        assert_eq!(resolved_clamped.x, 1920 - 900);
        assert_eq!(resolved_clamped.y, 1040 - 600);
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

    #[test]
    fn parse_loopback_request_target_accepts_get_and_rejects_other_requests() {
        assert_eq!(
            parse_loopback_request_target(
                b"GET /auth/google/callback?code=abc HTTP/1.1\r\nHost: 127.0.0.1\r\n\r\n"
            ),
            Some("/auth/google/callback?code=abc".into())
        );
        assert_eq!(
            parse_loopback_request_target(b"POST /auth/google/callback HTTP/1.1\r\n\r\n"),
            None
        );
        assert_eq!(
            parse_loopback_request_target(b"GET http://evil.example/callback HTTP/1.1\r\n\r\n"),
            None
        );
    }

    #[test]
    fn loopback_callback_requires_non_empty_code_or_error() {
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=abc"),
            Some(LoopbackCallbackOutcome::Code)
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback/?error=cancelled"),
            Some(LoopbackCallbackOutcome::Error)
        );
        assert_eq!(parse_loopback_callback_outcome("/auth/google/callback"), None);
        assert_eq!(parse_loopback_callback_outcome("/auth/google/callback?code="), None);
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=%20"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?state=only"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/other/path?code=abc"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=abc&error=denied"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=a&code=b"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?error=a&error=b"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=&code=abc"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=abc&code="),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?code=%20&error=cancelled"),
            None
        );
        assert_eq!(
            parse_loopback_callback_outcome("/auth/google/callback?error=%09%20"),
            None
        );
    }

    #[test]
    fn format_window_title_handles_track_and_status() {
        let make_track = |title: &str, display_title: Option<&str>, artist: &str| -> UnifiedTrack {
            serde_json::from_value(serde_json::json!({
                "id": "t1",
                "title": title,
                "displayTitle": display_title,
                "artist": artist,
            }))
            .expect("valid minimal UnifiedTrack")
        };

        let t = make_track("Raw Title", None, "Artist A");
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Playing),
            "Raw Title - Artist A · FlareTune"
        );
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Paused),
            "Raw Title - Artist A · FlareTune"
        );
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Loading),
            "Raw Title - Artist A · FlareTune"
        );
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Idle),
            "FlareTune"
        );
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Ended),
            "FlareTune"
        );
        assert_eq!(
            format_window_title(Some(&t), PlaybackStatus::Error),
            "FlareTune"
        );

        let t_display = make_track("Raw", Some("Display Title"), "Artist B");
        assert_eq!(
            format_window_title(Some(&t_display), PlaybackStatus::Playing),
            "Display Title - Artist B · FlareTune"
        );

        let t_no_artist = make_track("Solo", None, "   ");
        assert_eq!(
            format_window_title(Some(&t_no_artist), PlaybackStatus::Playing),
            "Solo · FlareTune"
        );

        let t_blank = make_track("  ", None, "Artist");
        assert_eq!(
            format_window_title(Some(&t_blank), PlaybackStatus::Playing),
            "FlareTune"
        );
        assert_eq!(
            format_window_title(None, PlaybackStatus::Playing),
            "FlareTune"
        );
    }

    #[test]
    fn validate_external_url_enforces_https_or_loopback_and_length() {
        assert_eq!(
            validate_external_url("https://accounts.google.com/o/oauth2/v2/auth?x=1").unwrap(),
            "https://accounts.google.com/o/oauth2/v2/auth?x=1"
        );
        assert_eq!(
            validate_external_url("http://localhost:3000/auth").unwrap(),
            "http://localhost:3000/auth"
        );
        assert_eq!(
            validate_external_url("http://127.0.0.1:8080/auth").unwrap(),
            "http://127.0.0.1:8080/auth"
        );
        assert_eq!(
            validate_external_url("http://[::1]:8080/auth").unwrap(),
            "http://[::1]:8080/auth"
        );
        assert!(validate_external_url("http://example.com/auth").is_err());
        assert!(validate_external_url("javascript:alert(1)").is_err());
        assert!(validate_external_url("https://example.com/has space").is_err());
        assert!(validate_external_url("https://example.com/\nfoo").is_err());
        let too_long = format!("https://example.com/{}", "a".repeat(4100));
        assert!(validate_external_url(&too_long).is_err());
    }
}
