//! Windows `ITaskbarList3` taskbar thumbnail media toolbar (Previous / Play-Pause / Next).
//!
//! Uses official Microsoft COM `ITaskbarList3` + `SetWindowSubclass` to intercept
//! `WM_COMMAND` (`THBN_CLICKED`), re-register buttons on `TaskbarButtonCreated`
//! (e.g. after Explorer restarts), adapt icon contrast to `SystemUsesLightTheme`
//! (`WM_SETTINGCHANGE`), and scale icons crisply per monitor DPI (`WM_DPICHANGED`).
//! Zero Shell injection, fully Win10 / Win11 24H2 safe.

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

    /// Re-verify thumbnail toolbar attachment when the main window is shown or restored.
    pub fn ensure_attached(&self, app: &AppHandle) {
        #[cfg(target_os = "windows")]
        {
            if !self.initialized.load(Ordering::Acquire) {
                return;
            }
            let _ = app.run_on_main_thread(win_impl::resync_taskbar);
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = app;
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

/// Pure normalized glyph rasterizers shared across DPIs and light/dark themes.
#[allow(dead_code)]
fn set_px(buf: &mut [[u8; 4]], size: i32, x: i32, y: i32, rgb: [u8; 3], alpha: u8) {
    if (0..size).contains(&x) && (0..size).contains(&y) {
        let idx = (y * size + x) as usize;
        let a = alpha.max(buf[idx][3]);
        buf[idx] = [rgb[0], rgb[1], rgb[2], a];
    }
}

#[allow(dead_code)]
fn render_play_glyph(size: i32, rgb: [u8; 3]) -> Vec<[u8; 4]> {
    let s = size.max(1) as f32;
    let mut buf = vec![[0u8; 4]; (size * size) as usize];
    // Centered right-pointing triangle using normalized coordinates
    let x_min = (0.25 * s).floor() as i32;
    let x_max = (0.82 * s).ceil() as i32;
    let y_min = (0.14 * s).floor() as i32;
    let y_max = (0.86 * s).ceil() as i32;
    let cy = (s - 1.0) * 0.5;
    for y in y_min..=y_max {
        let ny = (y as f32 - cy).abs() / (0.36 * s);
        let right_edge = (0.80 - ny * 0.55) * s;
        for x in x_min..=x_max {
            let left_cov = (x as f32 - 0.24 * s + 0.5).clamp(0.0, 1.0);
            let right_cov = (right_edge - x as f32 + 0.5).clamp(0.0, 1.0);
            let cov = left_cov.min(right_cov);
            if cov > 0.0 {
                set_px(&mut buf, size, x, y, rgb, (cov * 255.0).round() as u8);
            }
        }
    }
    buf
}

#[allow(dead_code)]
fn render_pause_glyph(size: i32, rgb: [u8; 3]) -> Vec<[u8; 4]> {
    let s = size.max(1) as f32;
    let mut buf = vec![[0u8; 4]; (size * size) as usize];
    let y_min = (0.18 * s).round() as i32;
    let y_max = (0.82 * s).round() as i32;
    let l1 = (0.24 * s).round() as i32;
    let r1 = (0.42 * s).round() as i32;
    let l2 = (0.58 * s).round() as i32;
    let r2 = (0.76 * s).round() as i32;
    for y in y_min..y_max {
        for x in l1..r1.max(l1 + 1) {
            set_px(&mut buf, size, x, y, rgb, 255);
        }
        for x in l2..r2.max(l2 + 1) {
            set_px(&mut buf, size, x, y, rgb, 255);
        }
    }
    buf
}

#[allow(dead_code)]
fn render_prev_glyph(size: i32, rgb: [u8; 3]) -> Vec<[u8; 4]> {
    let s = size.max(1) as f32;
    let mut buf = vec![[0u8; 4]; (size * size) as usize];
    let y_min = (0.18 * s).round() as i32;
    let y_max = (0.82 * s).round() as i32;
    // Left vertical bar
    let bar_l = (0.18 * s).round() as i32;
    let bar_r = (0.30 * s).round() as i32;
    for y in y_min..y_max {
        for x in bar_l..bar_r.max(bar_l + 1) {
            set_px(&mut buf, size, x, y, rgb, 255);
        }
    }
    // Left-pointing triangle
    let cy = (s - 1.0) * 0.5;
    let x_min = (0.36 * s).floor() as i32;
    let x_max = (0.82 * s).ceil() as i32;
    for y in y_min..y_max {
        let ny = (y as f32 - cy).abs() / (0.32 * s);
        let left_edge = (0.38 + ny * 0.44) * s;
        for x in x_min..=x_max {
            let left_cov = (x as f32 - left_edge + 0.6).clamp(0.0, 1.0);
            let right_cov = (0.80 * s - x as f32 + 0.5).clamp(0.0, 1.0);
            let cov = left_cov.min(right_cov);
            if cov > 0.0 {
                set_px(&mut buf, size, x, y, rgb, (cov * 255.0).round() as u8);
            }
        }
    }
    buf
}

#[allow(dead_code)]
fn render_next_glyph(size: i32, rgb: [u8; 3]) -> Vec<[u8; 4]> {
    let s = size.max(1) as f32;
    let mut buf = vec![[0u8; 4]; (size * size) as usize];
    let y_min = (0.18 * s).round() as i32;
    let y_max = (0.82 * s).round() as i32;
    // Right-pointing triangle
    let cy = (s - 1.0) * 0.5;
    let x_min = (0.18 * s).floor() as i32;
    let x_max = (0.64 * s).ceil() as i32;
    for y in y_min..y_max {
        let ny = (y as f32 - cy).abs() / (0.32 * s);
        let right_edge = (0.62 - ny * 0.44) * s;
        for x in x_min..=x_max {
            let left_cov = (x as f32 - 0.20 * s + 0.5).clamp(0.0, 1.0);
            let right_cov = (right_edge - x as f32 + 0.6).clamp(0.0, 1.0);
            let cov = left_cov.min(right_cov);
            if cov > 0.0 {
                set_px(&mut buf, size, x, y, rgb, (cov * 255.0).round() as u8);
            }
        }
    }
    // Right vertical bar
    let bar_l = (0.70 * s).round() as i32;
    let bar_r = (0.82 * s).round() as i32;
    for y in y_min..y_max {
        for x in bar_l..bar_r.max(bar_l + 1) {
            set_px(&mut buf, size, x, y, rgb, 255);
        }
    }
    buf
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
    use windows::Win32::System::Registry::{RegGetValueW, HKEY_CURRENT_USER, RRF_RT_REG_DWORD};
    use windows::Win32::UI::Controls::{
        ImageList_Create, ImageList_Destroy, ImageList_ReplaceIcon, HIMAGELIST, ILC_COLOR32,
        ILC_MASK,
    };
    use windows::Win32::UI::HiDpi::{GetDpiForWindow, GetSystemMetricsForDpi};
    use windows::Win32::UI::Shell::{
        DefSubclassProc, ITaskbarList3, RemoveWindowSubclass, SetWindowSubclass, TaskbarList,
        THBF_ENABLED, THBN_CLICKED, THB_BITMAP, THB_FLAGS, THB_TOOLTIP, THUMBBUTTON,
    };
    use windows::Win32::UI::WindowsAndMessaging::{
        ChangeWindowMessageFilterEx, CreateIconIndirect, DestroyIcon, RegisterWindowMessageW,
        HICON, ICONINFO, MSGFLT_ALLOW, SM_CXSMICON, WM_COMMAND, WM_DPICHANGED, WM_NCDESTROY,
        WM_SETTINGCHANGE,
    };

    use super::{render_next_glyph, render_pause_glyph, render_play_glyph, render_prev_glyph};
    use crate::models::MediaKeyEvent;

    const SUBCLASS_ID: usize = 0x4654_5442; // "FTTB"
    const BTN_PREV: u32 = 1001;
    const BTN_PLAY_PAUSE: u32 = 1002;
    const BTN_NEXT: u32 = 1003;

    const IMG_PREV: u32 = 0;
    const IMG_PLAY: u32 = 1;
    const IMG_PAUSE: u32 = 2;
    const IMG_NEXT: u32 = 3;

    struct ToolbarImageList {
        himl: HIMAGELIST,
        size: i32,
        light_theme: bool,
    }

    impl Drop for ToolbarImageList {
        fn drop(&mut self) {
            if !self.himl.is_invalid() {
                unsafe {
                    let _ = ImageList_Destroy(Some(self.himl));
                }
            }
        }
    }

    struct SubclassContext {
        app: AppHandle,
        taskbar_created_msg: u32,
        is_playing: Arc<AtomicBool>,
    }

    std::thread_local! {
        static MAIN_TOOLBAR: std::cell::RefCell<Option<MainThreadToolbar>> = const { std::cell::RefCell::new(None) };
    }

    struct MainThreadToolbar {
        hwnd: HWND,
        taskbar: Option<ITaskbarList3>,
        is_playing: Arc<AtomicBool>,
        images: Option<ToolbarImageList>,
        buttons_added: bool,
        strings: UiStrings,
    }

    static RESYNC_NEEDED: AtomicBool = AtomicBool::new(false);
    static WATCHDOG_STARTED: AtomicBool = AtomicBool::new(false);

    fn is_system_light_theme() -> bool {
        let mut value: u32 = 0;
        let mut size = std::mem::size_of::<u32>() as u32;
        let status = unsafe {
            RegGetValueW(
                HKEY_CURRENT_USER,
                w!("Software\\Microsoft\\Windows\\CurrentVersion\\Themes\\Personalize"),
                w!("SystemUsesLightTheme"),
                RRF_RT_REG_DWORD,
                None,
                Some(&mut value as *mut u32 as *mut c_void),
                Some(&mut size),
            )
        };
        status.is_ok() && value == 1
    }

    fn query_icon_size(hwnd: HWND) -> i32 {
        let dpi = unsafe { GetDpiForWindow(hwnd) };
        let effective_dpi = if dpi == 0 { 96 } else { dpi };
        let px = unsafe { GetSystemMetricsForDpi(SM_CXSMICON, effective_dpi) };
        px.clamp(16, 64)
    }

    fn build_image_list(size: i32, light_theme: bool) -> Option<ToolbarImageList> {
        let rgb = if light_theme {
            [24, 24, 24]
        } else {
            [255, 255, 255]
        };
        let himl = unsafe { ImageList_Create(size, size, ILC_COLOR32 | ILC_MASK, 4, 0) };
        if himl.is_invalid() {
            return None;
        }
        let glyphs = [
            render_prev_glyph(size, rgb),
            render_play_glyph(size, rgb),
            render_pause_glyph(size, rgb),
            render_next_glyph(size, rgb),
        ];
        for rgba in glyphs {
            let Some(hicon) = create_rgba_icon(&rgba, size) else {
                unsafe {
                    let _ = ImageList_Destroy(Some(himl));
                }
                return None;
            };
            let idx = unsafe { ImageList_ReplaceIcon(himl, -1, hicon) };
            unsafe {
                let _ = DestroyIcon(hicon);
            }
            if idx < 0 {
                unsafe {
                    let _ = ImageList_Destroy(Some(himl));
                }
                return None;
            }
        }
        Some(ToolbarImageList {
            himl,
            size,
            light_theme,
        })
    }

    fn is_immersive_color_set(lparam: LPARAM) -> bool {
        if lparam.0 == 0 {
            return true;
        }
        let ptr = lparam.0 as *const u16;
        unsafe {
            let mut len = 0usize;
            while len < 64 && *ptr.add(len) != 0 {
                len += 1;
            }
            let slice = std::slice::from_raw_parts(ptr, len);
            let s = String::from_utf16_lossy(slice);
            s.eq_ignore_ascii_case("ImmersiveColorSet")
        }
    }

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

        let taskbar_created_msg = unsafe { RegisterWindowMessageW(w!("TaskbarButtonCreated")) };
        if taskbar_created_msg != 0 {
            unsafe {
                let _ = ChangeWindowMessageFilterEx(hwnd, taskbar_created_msg, MSGFLT_ALLOW, None);
            }
        }

        let strings = crate::ui_strings::get();
        let size = query_icon_size(hwnd);
        let light = is_system_light_theme();
        let images = build_image_list(size, light);
        let initial_playing = is_playing.load(Ordering::Acquire);

        let (taskbar, buttons_added) = match (create_taskbar_list3(), images.as_ref()) {
            (Some(taskbar), Some(img)) => {
                match attach_buttons(&taskbar, hwnd, img.himl, &strings, initial_playing) {
                    Ok(()) => (Some(taskbar), true),
                    Err(_) => {
                        RESYNC_NEEDED.store(true, Ordering::Release);
                        (Some(taskbar), false)
                    }
                }
            }
            _ => {
                RESYNC_NEEDED.store(true, Ordering::Release);
                (None, false)
            }
        };

        MAIN_TOOLBAR.with(|slot| {
            *slot.borrow_mut() = Some(MainThreadToolbar {
                hwnd,
                taskbar,
                is_playing: Arc::clone(&is_playing),
                images,
                buttons_added,
                strings,
            });
        });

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
        });
        let ctx_ptr = Box::into_raw(ctx) as usize;

        let ok = unsafe { SetWindowSubclass(hwnd, Some(taskbar_subclass_proc), SUBCLASS_ID, ctx_ptr) };
        if !ok.as_bool() {
            unsafe {
                let _ = Box::from_raw(ctx_ptr as *mut SubclassContext);
            }
            MAIN_TOOLBAR.with(|slot| {
                *slot.borrow_mut() = None;
            });
            RESYNC_NEEDED.store(false, Ordering::Release);
            eprintln!("[flaretune] SetWindowSubclass failed for taskbar toolbar");
        }
    }

    fn prepare_new_images_if_needed(tb: &MainThreadToolbar) -> Option<ToolbarImageList> {
        let want_size = query_icon_size(tb.hwnd);
        let want_light = is_system_light_theme();
        let needs_rebuild = match tb.images.as_ref() {
            Some(img) => img.size != want_size || img.light_theme != want_light,
            None => true,
        };
        if !needs_rebuild {
            return None;
        }
        build_image_list(want_size, want_light)
    }

    pub fn resync_taskbar() {
        MAIN_TOOLBAR.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let Some(tb) = borrow.as_mut() else {
                RESYNC_NEEDED.store(false, Ordering::Release);
                return;
            };
            let mut new_images = prepare_new_images_if_needed(tb);
            let playing = tb.is_playing.load(Ordering::Acquire);
            if tb.taskbar.is_none() {
                tb.taskbar = create_taskbar_list3();
            }
            let Some(taskbar) = tb.taskbar.as_ref() else {
                RESYNC_NEEDED.store(true, Ordering::Release);
                return;
            };
            if tb.buttons_added {
                if let Some(new_img) = new_images.take() {
                    if unsafe { taskbar.ThumbBarSetImageList(tb.hwnd, new_img.himl) }.is_err() {
                        tb.buttons_added = false;
                        tb.taskbar = None;
                        RESYNC_NEEDED.store(true, Ordering::Release);
                        return;
                    }
                    // Only drop the previous HIMAGELIST after ThumbBarSetImageList hands off the new one.
                    tb.images = Some(new_img);
                }
                let btn = make_play_pause_button(&tb.strings, playing);
                if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &[btn]) }.is_ok() {
                    RESYNC_NEEDED.store(false, Ordering::Release);
                    return;
                }
                tb.buttons_added = false;
                tb.taskbar = None;
            }
            if let Some(new_img) = new_images.take() {
                tb.images = Some(new_img);
            }
            let Some(img) = tb.images.as_ref() else {
                RESYNC_NEEDED.store(true, Ordering::Release);
                return;
            };
            if let Some(taskbar) = create_taskbar_list3() {
                if attach_buttons(&taskbar, tb.hwnd, img.himl, &tb.strings, playing).is_ok() {
                    tb.taskbar = Some(taskbar);
                    tb.buttons_added = true;
                    RESYNC_NEEDED.store(false, Ordering::Release);
                    return;
                }
            }
            RESYNC_NEEDED.store(true, Ordering::Release);
        });
    }

    pub fn update_play_pause_button(_app: &AppHandle, playing: bool) {
        MAIN_TOOLBAR.with(|slot| {
            if let Some(tb) = slot.borrow_mut().as_mut() {
                tb.is_playing.store(playing, Ordering::Release);
                if tb.buttons_added {
                    if let Some(taskbar) = tb.taskbar.as_ref() {
                        let btn = make_play_pause_button(&tb.strings, playing);
                        if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &[btn]) }.is_err() {
                            RESYNC_NEEDED.store(true, Ordering::Release);
                        }
                        return;
                    }
                }
                RESYNC_NEEDED.store(true, Ordering::Release);
            }
        });
    }

    fn reload_toolbar_icons() {
        MAIN_TOOLBAR.with(|slot| {
            let mut borrow = slot.borrow_mut();
            let Some(tb) = borrow.as_mut() else {
                return;
            };
            let Some(new_img) = prepare_new_images_if_needed(tb) else {
                return;
            };
            let Some(taskbar) = tb.taskbar.as_ref() else {
                tb.images = Some(new_img);
                RESYNC_NEEDED.store(true, Ordering::Release);
                return;
            };
            if tb.buttons_added {
                let playing = tb.is_playing.load(Ordering::Acquire);
                let buttons = make_all_buttons(&tb.strings, playing);
                if unsafe { taskbar.ThumbBarSetImageList(tb.hwnd, new_img.himl) }.is_err()
                    || unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &buttons) }.is_err()
                {
                    tb.buttons_added = false;
                    RESYNC_NEEDED.store(true, Ordering::Release);
                    return;
                }
                // Drop previous HIMAGELIST only after ThumbBarSetImageList succeeded.
                tb.images = Some(new_img);
            } else {
                tb.images = Some(new_img);
            }
        });
    }

    pub fn update_strings(strings: &UiStrings) {
        MAIN_TOOLBAR.with(|slot| {
            if let Some(tb) = slot.borrow_mut().as_mut() {
                tb.strings = strings.clone();
                if tb.buttons_added {
                    let buttons =
                        make_all_buttons(&tb.strings, tb.is_playing.load(Ordering::Acquire));
                    if let Some(taskbar) = tb.taskbar.as_ref() {
                        if unsafe { taskbar.ThumbBarUpdateButtons(tb.hwnd, &buttons) }.is_err() {
                            RESYNC_NEEDED.store(true, Ordering::Release);
                        }
                        return;
                    }
                }
                RESYNC_NEEDED.store(true, Ordering::Release);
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
                let playing = ctx.is_playing.load(Ordering::Acquire);
                let strings = crate::ui_strings::get();
                MAIN_TOOLBAR.with(|slot| {
                    let mut borrow = slot.borrow_mut();
                    let Some(tb) = borrow.as_mut() else {
                        return;
                    };
                    tb.strings = strings.clone();
                    if let Some(new_img) = prepare_new_images_if_needed(tb) {
                        tb.images = Some(new_img);
                    }
                    let created = create_taskbar_list3().and_then(|taskbar| {
                        let img = tb.images.as_ref()?;
                        attach_buttons(&taskbar, hwnd, img.himl, &strings, playing).ok()?;
                        Some(taskbar)
                    });
                    match created {
                        Some(taskbar) => {
                            tb.taskbar = Some(taskbar);
                            tb.buttons_added = true;
                            tb.is_playing.store(playing, Ordering::Release);
                            RESYNC_NEEDED.store(false, Ordering::Release);
                        }
                        None => {
                            tb.buttons_added = false;
                            RESYNC_NEEDED.store(true, Ordering::Release);
                        }
                    }
                });
            } else if msg == WM_SETTINGCHANGE {
                if is_immersive_color_set(lparam) {
                    reload_toolbar_icons();
                }
            } else if msg == WM_DPICHANGED {
                reload_toolbar_icons();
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

    fn make_button(id: u32, image_index: u32, tooltip: &str) -> THUMBBUTTON {
        let mut tip = [0u16; 260];
        fill_tooltip(&mut tip, tooltip);
        THUMBBUTTON {
            dwMask: THB_BITMAP | THB_TOOLTIP | THB_FLAGS,
            iId: id,
            iBitmap: image_index,
            hIcon: HICON::default(),
            szTip: tip,
            dwFlags: THBF_ENABLED,
        }
    }

    fn make_play_pause_button(strings: &UiStrings, playing: bool) -> THUMBBUTTON {
        if playing {
            make_button(BTN_PLAY_PAUSE, IMG_PAUSE, &strings.pause)
        } else {
            make_button(BTN_PLAY_PAUSE, IMG_PLAY, &strings.play)
        }
    }

    fn make_all_buttons(strings: &UiStrings, playing: bool) -> [THUMBBUTTON; 3] {
        [
            make_button(BTN_PREV, IMG_PREV, &strings.prev),
            make_play_pause_button(strings, playing),
            make_button(BTN_NEXT, IMG_NEXT, &strings.next),
        ]
    }

    fn attach_buttons(
        taskbar: &ITaskbarList3,
        hwnd: HWND,
        himl: HIMAGELIST,
        strings: &UiStrings,
        playing: bool,
    ) -> windows::core::Result<()> {
        unsafe {
            taskbar.ThumbBarSetImageList(hwnd, himl)?;
            taskbar.ThumbBarAddButtons(hwnd, &make_all_buttons(strings, playing))
        }
    }

    /// Create a `size x size` 32-bit BGRA Win32 HICON from an RGBA buffer.
    fn create_rgba_icon(rgba: &[[u8; 4]], size: i32) -> Option<HICON> {
        unsafe {
            let bmi = BITMAPINFO {
                bmiHeader: BITMAPINFOHEADER {
                    biSize: std::mem::size_of::<BITMAPINFOHEADER>() as u32,
                    biWidth: size,
                    biHeight: -size, // top-down DIB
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

            let dst =
                std::slice::from_raw_parts_mut(bits as *mut u8, (size * size * 4) as usize);
            for (i, px) in rgba.iter().enumerate() {
                let base = i * 4;
                dst[base] = px[2]; // B
                dst[base + 1] = px[1]; // G
                dst[base + 2] = px[0]; // R
                dst[base + 3] = px[3]; // A
            }

            let hbm_mask: HBITMAP = CreateBitmap(size, size, 1, 1, None);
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
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn glyph_rasterizers_scale_and_respect_theme_rgb() {
        for size in [16, 24, 32] {
            for rgb in [[255, 255, 255], [24, 24, 24]] {
                for buf in [
                    render_prev_glyph(size, rgb),
                    render_play_glyph(size, rgb),
                    render_pause_glyph(size, rgb),
                    render_next_glyph(size, rgb),
                ] {
                    assert_eq!(buf.len(), (size * size) as usize);
                    let opaque: Vec<&[u8; 4]> = buf.iter().filter(|px| px[3] > 0).collect();
                    assert!(!opaque.is_empty(), "glyph should have visible pixels at {size}px");
                    for px in opaque {
                        assert_eq!([px[0], px[1], px[2]], rgb);
                    }
                }
            }
        }
    }
}
