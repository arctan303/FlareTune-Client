//! Windows `ITaskbarList3` taskbar thumbnail media toolbar (Previous / Play-Pause / Next).
//!
//! Uses official Microsoft COM `ITaskbarList3` + `SetWindowSubclass` to intercept
//! `WM_COMMAND` (`THBN_CLICKED`) and re-register buttons on `TaskbarButtonCreated`
//! (e.g. after Explorer restarts). Zero Shell injection, fully Win10 / Win11 24H2 safe.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;
use tauri::AppHandle;

pub struct TaskbarController {
    is_playing: Arc<AtomicBool>,
    #[cfg(target_os = "windows")]
    initialized: AtomicBool,
}

impl TaskbarController {
    pub fn new() -> Self {
        Self {
            is_playing: Arc::new(AtomicBool::new(false)),
            #[cfg(target_os = "windows")]
            initialized: AtomicBool::new(false),
        }
    }

    /// Attach the thumbnail toolbar and subclass the main window HWND.
    pub fn init(&self, app: &AppHandle) {
        #[cfg(target_os = "windows")]
        {
            if self.initialized.swap(true, Ordering::AcqRel) {
                return;
            }
            let app_clone = app.clone();
            let is_playing = Arc::clone(&self.is_playing);
            let _ = app.run_on_main_thread(move || {
                win_impl::install_taskbar_toolbar(&app_clone, is_playing);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (app, &self.is_playing);
        }
    }

    /// Update the Play/Pause thumbnail button icon & tooltip when playback state changes.
    pub fn set_playing(&self, app: &AppHandle, playing: bool) {
        let prev = self.is_playing.swap(playing, Ordering::AcqRel);
        if prev == playing {
            return;
        }
        #[cfg(target_os = "windows")]
        {
            if !self.initialized.load(Ordering::Acquire) {
                return;
            }
            let app_clone = app.clone();
            let _ = app.run_on_main_thread(move || {
                win_impl::update_play_pause_button(&app_clone, playing);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = app;
        }
    }

    /// Refresh thumbnail button tooltips after a language switch.
    pub fn set_strings(&self, app: &AppHandle) {
        #[cfg(target_os = "windows")]
        {
            let strings = crate::ui_strings::get();
            let _ = app.run_on_main_thread(move || {
                win_impl::update_strings(&strings);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (app, crate::ui_strings::get());
        }
    }
}

#[cfg(target_os = "windows")]
mod win_impl {
    use std::ffi::c_void;
    use std::sync::atomic::{AtomicBool, Ordering};
    use std::sync::Arc;

    use tauri::{AppHandle, Emitter, Manager};
    use windows::core::w;

    use crate::ui_strings::UiStrings;
    use windows::Win32::Foundation::{HWND, LPARAM, LRESULT, TRUE, WPARAM};
    use windows::Win32::Graphics::Gdi::{
        CreateBitmap, CreateDIBSection, DeleteObject, BITMAPINFO, BITMAPINFOHEADER, BI_RGB,
        DIB_RGB_COLORS, HBITMAP, HDC,
    };
    use windows::Win32::System::Com::{
        CoCreateInstance, CoInitializeEx, CLSCTX_INPROC_SERVER, COINIT_APARTMENTTHREADED,
    };
    use windows::Win32::UI::Shell::{
        DefSubclassProc, ITaskbarList3, RemoveWindowSubclass, SetWindowSubclass, TaskbarList,
        THBF_ENABLED, THBN_CLICKED, THB_FLAGS, THB_ICON, THB_TOOLTIP, THUMBBUTTON,
    };
    use windows::Win32::UI::WindowsAndMessaging::{
        CreateIconIndirect, DestroyIcon, RegisterWindowMessageW, HICON, ICONINFO, WM_COMMAND,
        WM_NCDESTROY,
    };

    use crate::models::MediaKeyEvent;

    const SUBCLASS_ID: usize = 0x4654_5442; // "FTTB"
    const BTN_PREV: u32 = 1001;
    const BTN_PLAY_PAUSE: u32 = 1002;
    const BTN_NEXT: u32 = 1003;

    const ICON_SIZE: i32 = 16;

    /// Copyable raw HICON handles derived from the owning `ToolbarIcons`.
    #[derive(Clone, Copy)]
    struct IconSet {
        prev: HICON,
        play: HICON,
        pause: HICON,
        next: HICON,
    }

    /// Holds Win32 resources owned by the main window subclass on the UI thread.
    struct ToolbarIcons {
        set: IconSet,
    }

    impl Drop for ToolbarIcons {
        fn drop(&mut self) {
            unsafe {
                for icon in [
                    self.set.prev,
                    self.set.play,
                    self.set.pause,
                    self.set.next,
                ] {
                    if !icon.is_invalid() {
                        let _ = DestroyIcon(icon);
                    }
                }
            }
        }
    }

    struct SubclassContext {
        app: AppHandle,
        taskbar_created_msg: u32,
        is_playing: Arc<AtomicBool>,
        icons: ToolbarIcons,
    }

    // Store a thread-local handle to the active main-thread toolbar state so
    // `update_play_pause_button` and the resync watchdog (always dispatched via
    // `run_on_main_thread`) can update directly.
    std::thread_local! {
        static MAIN_TOOLBAR: std::cell::RefCell<Option<MainThreadToolbar>> = const { std::cell::RefCell::new(None) };
    }

    struct MainThreadToolbar {
        hwnd: HWND,
        taskbar: Option<ITaskbarList3>,
        is_playing: Arc<AtomicBool>,
        icons: IconSet,
        strings: UiStrings,
    }

    /// Set whenever the COM taskbar object could not be created or buttons could not be
    /// (re-)registered (e.g. Explorer not ready yet, or restarted). A lightweight watchdog
    /// retries on the UI thread until the toolbar is in sync again.
    static RESYNC_NEEDED: AtomicBool = AtomicBool::new(false);
    static WATCHDOG_STARTED: AtomicBool = AtomicBool::new(false);

    pub fn install_taskbar_toolbar(app: &AppHandle, is_playing: Arc<AtomicBool>) {
        let Some(main_win) = app.get_webview_window("main") else {
            return;
        };
        let Ok(raw_hwnd) = main_win.hwnd() else {
            return;
        };
        let hwnd = HWND(raw_hwnd.0);

        unsafe {
            let _ = CoInitializeEx(None, COINIT_APARTMENTTHREADED);
        }

        let icons = match create_toolbar_icons() {
            Some(ic) => ic,
            None => {
                eprintln!("[flaretune] Failed creating taskbar toolbar icons");
                return;
            }
        };

        let taskbar_created_msg = unsafe { RegisterWindowMessageW(w!("TaskbarButtonCreated")) };

        // Attempt immediate attachment (if taskbar button already exists). If COM is not
        // available yet, keep thread-local state so the watchdog can synchronize later.
        let strings = crate::ui_strings::get();
        let initial_playing = is_playing.load(Ordering::Acquire);
        let taskbar = create_taskbar_list3().and_then(|taskbar| {
            match add_buttons(&taskbar, hwnd, icons.set, &strings, initial_playing) {
                Ok(()) => Some(taskbar),
                Err(_) => {
                    RESYNC_NEEDED.store(true, Ordering::Release);
                    None
                }
            }
        });
        if taskbar.is_none() {
            RESYNC_NEEDED.store(true, Ordering::Release);
        }

        MAIN_TOOLBAR.with(|slot| {
            *slot.borrow_mut() = Some(MainThreadToolbar {
                hwnd,
                taskbar,
                is_playing: Arc::clone(&is_playing),
                icons: icons.set,
                strings,
            });
        });

        // Watchdog thread: retries taskbar COM creation / button registration after failures
        // or Explorer restarts without hammering the UI thread on the happy path.
        if !WATCHDOG_STARTED.swap(true, Ordering::AcqRel) {
            let app_watch = app.clone();
            let _ = std::thread::Builder::new()
                .name("flaretune-taskbar-watch".into())
                .spawn(move || loop {
                    std::thread::sleep(std::time::Duration::from_secs(2));
                    if RESYNC_NEEDED.load(Ordering::Acquire) {
                        let _ = app_watch.run_on_main_thread(resync_taskbar);
                    }
                });
        }

        let ctx = Box::new(SubclassContext {
            app: app.clone(),
            taskbar_created_msg,
            is_playing,
            icons,
        });
        let ctx_ptr = Box::into_raw(ctx) as usize;

        let ok = unsafe { SetWindowSubclass(hwnd, Some(taskbar_subclass_proc), SUBCLASS_ID, ctx_ptr) };
        if !ok.as_bool() {
            // Reclaim memory if subclassing failed
            unsafe {
                let _ = Box::from_raw(ctx_ptr as *mut SubclassContext);
            }
            MAIN_TOOLBAR.with(|slot| {
                *slot.borrow_mut() = None;
            });
            eprintln!("[flaretune] SetWindowSubclass failed for taskbar toolbar");
        }
    }

    /// Re-create (or update) the thumbnail toolbar from the current thread-local state.
    /// Runs on the UI thread; safe to call repeatedly.
    fn resync_taskbar() {
        MAIN_TOOLBAR.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let Some(tb) = borrow.as_mut() else {
                return;
            };
            let playing = tb.is_playing.load(Ordering::Acquire);
            let buttons = build_buttons(tb.icons, &tb.strings, playing);
            if let Some(taskbar) = tb.taskbar.as_ref() {
                if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &buttons) }.is_ok() {
                    RESYNC_NEEDED.store(false, Ordering::Release);
                    return;
                }
                // Existing taskbar object is stale (e.g. Explorer restarted): recreate below.
                tb.taskbar = None;
            }
            let Some(taskbar) = create_taskbar_list3() else {
                RESYNC_NEEDED.store(true, Ordering::Release);
                return;
            };
            if unsafe { taskbar.ThumbBarAddButtons(tb.hwnd, &buttons) }.is_ok() {
                tb.taskbar = Some(taskbar);
                RESYNC_NEEDED.store(false, Ordering::Release);
            } else {
                RESYNC_NEEDED.store(true, Ordering::Release);
            }
        });
    }

    pub fn update_play_pause_button(_app: &AppHandle, playing: bool) {
        MAIN_TOOLBAR.with(|slot| {
            if let Some(tb) = slot.borrow_mut().as_mut() {
                tb.is_playing.store(playing, Ordering::Release);
                if let Some(taskbar) = tb.taskbar.as_ref() {
                    let btn = make_play_pause_button(
                        tb.icons.play,
                        tb.icons.pause,
                        &tb.strings,
                        playing,
                    );
                    if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &[btn]) }.is_err() {
                        // The taskbar may have been recreated by Explorer; force a full resync.
                        RESYNC_NEEDED.store(true, Ordering::Release);
                    }
                } else {
                    RESYNC_NEEDED.store(true, Ordering::Release);
                }
            }
        });
    }

    pub fn update_strings(strings: &UiStrings) {
        MAIN_TOOLBAR.with(|slot| {
            if let Some(tb) = slot.borrow_mut().as_mut() {
                tb.strings = strings.clone();
                let buttons = build_buttons(tb.icons, &tb.strings, tb.is_playing.load(Ordering::Acquire));
                if let Some(taskbar) = tb.taskbar.as_ref() {
                    if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &buttons) }.is_err() {
                        RESYNC_NEEDED.store(true, Ordering::Release);
                    }
                } else {
                    RESYNC_NEEDED.store(true, Ordering::Release);
                }
            }
        });
    }

    unsafe extern "system" fn taskbar_subclass_proc(
        hwnd: HWND,
        msg: u32,
        wparam: WPARAM,
        lparam: LPARAM,
        uid_subclass: usize,
        dw_ref_data: usize,
    ) -> LRESULT {
        if dw_ref_data != 0 {
            let ctx = &*(dw_ref_data as *const SubclassContext);

            if msg == WM_COMMAND {
                let hiword = ((wparam.0 >> 16) & 0xFFFF) as u32;
                let loword = (wparam.0 & 0xFFFF) as u32;
                if hiword == THBN_CLICKED {
                    let action = match loword {
                        BTN_PREV => Some("prev"),
                        BTN_PLAY_PAUSE => Some("play_pause"),
                        BTN_NEXT => Some("next"),
                        _ => None,
                    };
                    if let Some(act) = action {
                        let _ = ctx.app.emit(
                            "native://media-key",
                            MediaKeyEvent {
                                action: act.to_string(),
                            },
                        );
                        return LRESULT(0);
                    }
                }
            } else if ctx.taskbar_created_msg != 0 && msg == ctx.taskbar_created_msg {
                // Explorer restarted or taskbar button was just created: (re-)register buttons
                // with the latest playback state and retry later if creation failed.
                let playing = ctx.is_playing.load(Ordering::Acquire);
                let strings = crate::ui_strings::get();
                let created = create_taskbar_list3().and_then(|taskbar| {
                    match add_buttons(&taskbar, hwnd, ctx.icons.set, &strings, playing) {
                        Ok(()) => Some(taskbar),
                        Err(_) => None,
                    }
                });
                match created {
                    Some(taskbar) => {
                        MAIN_TOOLBAR.with(|slot| {
                            if let Some(tb) = slot.borrow_mut().as_mut() {
                                tb.taskbar = Some(taskbar);
                                tb.strings = strings;
                                tb.is_playing.store(playing, Ordering::Release);
                            }
                        });
                        RESYNC_NEEDED.store(false, Ordering::Release);
                    }
                    None => RESYNC_NEEDED.store(true, Ordering::Release),
                }
            } else if msg == WM_NCDESTROY {
                MAIN_TOOLBAR.with(|slot| {
                    *slot.borrow_mut() = None;
                });
                RESYNC_NEEDED.store(false, Ordering::Release);
                let _ = RemoveWindowSubclass(hwnd, Some(taskbar_subclass_proc), uid_subclass);
                let _ = Box::from_raw(dw_ref_data as *mut SubclassContext);
                return DefSubclassProc(hwnd, msg, wparam, lparam);
            }
        }

        DefSubclassProc(hwnd, msg, wparam, lparam)
    }

    fn create_taskbar_list3() -> Option<ITaskbarList3> {
        unsafe {
            let taskbar: ITaskbarList3 =
                CoCreateInstance(&TaskbarList, None, CLSCTX_INPROC_SERVER).ok()?;
            taskbar.HrInit().ok()?;
            Some(taskbar)
        }
    }

    fn fill_tooltip(dest: &mut [u16; 260], text: &str) {
        dest.fill(0);
        for (i, unit) in text.encode_utf16().take(259).enumerate() {
            dest[i] = unit;
        }
    }

    fn make_button(id: u32, icon: HICON, tooltip: &str) -> THUMBBUTTON {
        let mut tip = [0u16; 260];
        fill_tooltip(&mut tip, tooltip);
        THUMBBUTTON {
            dwMask: THB_ICON | THB_TOOLTIP | THB_FLAGS,
            iId: id,
            iBitmap: 0,
            hIcon: icon,
            szTip: tip,
            dwFlags: THBF_ENABLED,
        }
    }

    fn make_play_pause_button(
        play_icon: HICON,
        pause_icon: HICON,
        strings: &UiStrings,
        playing: bool,
    ) -> THUMBBUTTON {
        if playing {
            make_button(BTN_PLAY_PAUSE, pause_icon, &strings.pause)
        } else {
            make_button(BTN_PLAY_PAUSE, play_icon, &strings.play)
        }
    }

    fn build_buttons(icons: IconSet, strings: &UiStrings, playing: bool) -> [THUMBBUTTON; 3] {
        [
            make_button(BTN_PREV, icons.prev, &strings.prev),
            make_play_pause_button(icons.play, icons.pause, strings, playing),
            make_button(BTN_NEXT, icons.next, &strings.next),
        ]
    }

    fn add_buttons(
        taskbar: &ITaskbarList3,
        hwnd: HWND,
        icons: IconSet,
        strings: &UiStrings,
        playing: bool,
    ) -> windows::core::Result<()> {
        let buttons = build_buttons(icons, strings, playing);
        unsafe { taskbar.ThumbBarAddButtons(hwnd, &buttons) }
    }

    fn create_toolbar_icons() -> Option<ToolbarIcons> {
        let prev = create_rgba_icon(&render_prev_glyph())?;
        let play = create_rgba_icon(&render_play_glyph())?;
        let pause = create_rgba_icon(&render_pause_glyph())?;
        let next = create_rgba_icon(&render_next_glyph())?;
        Some(ToolbarIcons {
            set: IconSet {
                prev,
                play,
                pause,
                next,
            },
        })
    }

    /// Create a 16x16 32-bit BGRA Win32 HICON from an RGBA buffer.
    fn create_rgba_icon(rgba: &[[u8; 4]; (ICON_SIZE * ICON_SIZE) as usize]) -> Option<HICON> {
        unsafe {
            let bmi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: ICON_SIZE,
                    biHeight: -ICON_SIZE, // top-down DIB
                    biPlanes: 1,
                    biBitCount: 32,
                    biCompression: BI_RGB.0,
                    biSizeImage: 0,
                    biXPelsPerMeter: 0,
                    biYPelsPerMeter: 0,
                    biClrUsed: 0,
                    biClrImportant: 0,
                },
                bmiColors: [Default::default()],
            };

            let mut bits: *mut c_void = std::ptr::null_mut();
            let hbm_color: HBITMAP =
                CreateDIBSection(Some(HDC::default()), &bmi, DIB_RGB_COLORS, &mut bits, None, 0)
                    .ok()?;

            if bits.is_null() {
                let _ = DeleteObject(hbm_color.into());
                return None;
            }

            let dst = std::slice::from_raw_parts_mut(
                bits as *mut u8,
                (ICON_SIZE * ICON_SIZE * 4) as usize,
            );
            for (i, px) in rgba.iter().enumerate() {
                let base = i * 4;
                dst[base] = px[2]; // B
                dst[base + 1] = px[1]; // G
                dst[base + 2] = px[0]; // R
                dst[base + 3] = px[3]; // A
            }

            let hbm_mask: HBITMAP = CreateBitmap(ICON_SIZE, ICON_SIZE, 1, 1, None);
            if hbm_mask.is_invalid() {
                let _ = DeleteObject(hbm_color.into());
                return None;
            }

            let icon_info = ICONINFO {
                fIcon: TRUE,
                xHotspot: 0,
                yHotspot: 0,
                hbmMask: hbm_mask,
                hbmColor: hbm_color,
            };

            let hicon = CreateIconIndirect(&icon_info);
            let _ = DeleteObject(hbm_color.into());
            let _ = DeleteObject(hbm_mask.into());
            hicon.ok()
        }
    }

    fn set_px(buf: &mut [[u8; 4]; 256], x: i32, y: i32, alpha: u8) {
        if (0..ICON_SIZE).contains(&x) && (0..ICON_SIZE).contains(&y) {
            let idx = (y * ICON_SIZE + x) as usize;
            let a = alpha.max(buf[idx][3]);
            buf[idx] = [255, 255, 255, a];
        }
    }

    fn render_play_glyph() -> [[u8; 4]; 256] {
        let mut buf = [[0u8; 4]; 256];
        // Right-pointing triangle centered in 16x16: x from 4..13, y from 2..13
        for y in 2..=13 {
            let dy = (y as f32 - 7.5).abs();
            let max_x = 12.8 - dy * 1.45;
            for x in 4..=13 {
                let cov = (max_x - x as f32 + 0.5).clamp(0.0, 1.0);
                if cov > 0.0 {
                    set_px(&mut buf, x, y, (cov * 255.0) as u8);
                }
            }
        }
        buf
    }

    fn render_pause_glyph() -> [[u8; 4]; 256] {
        let mut buf = [[0u8; 4]; 256];
        // Two crisp vertical bars
        for y in 3..=12 {
            for x in [4, 5, 6, 9, 10, 11] {
                set_px(&mut buf, x, y, 255);
            }
        }
        buf
    }

    fn render_prev_glyph() -> [[u8; 4]; 256] {
        let mut buf = [[0u8; 4]; 256];
        // Left bar: x in 3..=4, y in 3..=12
        for y in 3..=12 {
            set_px(&mut buf, 3, y, 255);
            set_px(&mut buf, 4, y, 255);
        }
        // Left-pointing triangle: x from 6..=12, y in 3..=12
        for y in 3..=12 {
            let dy = (y as f32 - 7.5).abs();
            let min_x = 6.0 + dy * 1.25;
            for x in 6..=12 {
                let cov = (x as f32 - min_x + 0.7).clamp(0.0, 1.0);
                if cov > 0.0 {
                    set_px(&mut buf, x, y, (cov * 255.0) as u8);
                }
            }
        }
        buf
    }

    fn render_next_glyph() -> [[u8; 4]; 256] {
        let mut buf = [[0u8; 4]; 256];
        // Right-pointing triangle: x from 3..=9, y in 3..=12
        for y in 3..=12 {
            let dy = (y as f32 - 7.5).abs();
            let max_x = 9.2 - dy * 1.25;
            for x in 3..=9 {
                let cov = (max_x - x as f32 + 0.7).clamp(0.0, 1.0);
                if cov > 0.0 {
                    set_px(&mut buf, x, y, (cov * 255.0) as u8);
                }
            }
        }
        // Right bar: x in 11..=12, y in 3..=12
        for y in 3..=12 {
            set_px(&mut buf, 11, y, 255);
            set_px(&mut buf, 12, y, 255);
        }
        buf
    }
}
