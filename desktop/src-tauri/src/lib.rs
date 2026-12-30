mod api;
mod api_phase1;
mod audio;
mod audio_cache;
mod models;
mod native;
mod playback_store;
mod storage;
mod taskbar;
mod tray;

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::Arc;

use tauri::{Emitter, Manager};

use crate::api::ApiState;
use crate::audio::AudioState;
use crate::native::{ManagedWindowKind, NativeState};
use crate::playback_store::PlaybackStoreState;
use crate::storage::AppPaths;

/// Best-effort flush of playback preferences/progress before the process exits.
pub(crate) fn flush_playback_state(app: &tauri::AppHandle) {
    if let (Some(store), Some(audio)) = (
        app.try_state::<PlaybackStoreState>(),
        app.try_state::<AudioState>(),
    ) {
        store.flush_from_audio_state(&audio);
    }
}

/// Guarantees the exit-time flush runs at most once across `quit_app`, `ExitRequested`
/// and `Exit` (which all fire on a single normal quit). Not used by manual/IPC saves.
static EXIT_FLUSH_DONE: AtomicBool = AtomicBool::new(false);

fn flush_playback_state_once_on_exit(app: &tauri::AppHandle) {
    if EXIT_FLUSH_DONE
        .compare_exchange(false, true, Ordering::AcqRel, Ordering::Acquire)
        .is_ok()
    {
        flush_playback_state(app);
    }
}

/// Unified quit path for window close, tray quit, and SMTC Quit: mark quitting, flush
/// playback state, then exit.
pub(crate) fn quit_app(app: &tauri::AppHandle) {
    if let Some(native) = app.try_state::<Arc<NativeState>>() {
        native.set_quitting(true);
    }
    flush_playback_state_once_on_exit(app);
    app.exit(0);
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    // Detect portable mode and redirect WEBVIEW2_USER_DATA_FOLDER BEFORE Tauri creates any WebView2 controller.
    let portable_root = storage::init_portable_env_before_builder();

    let app = tauri::Builder::default()
        .plugin(tauri_plugin_single_instance::init(|app, _args, _cwd| {
            // Second launch focuses the existing instance instead of starting a duplicate stack.
            if let Some(window) = app.get_webview_window("main") {
                let _ = window.unminimize();
                let _ = window.show();
                let _ = window.set_focus();
            }
        }))
        .plugin(tauri_plugin_global_shortcut::Builder::new().build())
        .register_asynchronous_uri_scheme_protocol("ftmedia", |ctx, request, responder| {
            let Some(api_state) = ctx.app_handle().try_state::<ApiState>() else {
                let resp = tauri::http::Response::builder()
                    .status(tauri::http::StatusCode::SERVICE_UNAVAILABLE)
                    .body(b"Service initializing".to_vec())
                    .unwrap();
                responder.respond(resp);
                return;
            };
            let api_state = api_state.inner().clone();
            let uri_str = request.uri().to_string();
            tauri::async_runtime::spawn(async move {
                let response = api_state.handle_ftmedia_request(&uri_str).await;
                responder.respond(response);
            });
        })
        .setup(move |app| {
            let app_paths = match portable_root {
                Some(root) => AppPaths::from_root(root, true),
                None => {
                    let std_dir = app
                        .path()
                        .app_data_dir()
                        .unwrap_or_else(|_| std::env::temp_dir().join("flaretune-desktop"));
                    AppPaths::from_root(std_dir, false)
                }
            };

            let api_state = ApiState::new(app_paths.root_dir.clone(), app_paths.cache_dir.clone());
            let native_state = Arc::new(NativeState::new(app_paths.root_dir.clone()));
            let playback_store = PlaybackStoreState::new(app_paths.root_dir.clone());

            // Manage core path/API/native states immediately before audio initialization
            // so IPC commands and ftmedia protocol requests never hit unmanaged state
            // if the already-hot WebView2 connects before AudioState::new finishes.
            app.manage(app_paths.clone());
            app.manage(api_state.clone());
            app.manage(Arc::clone(&native_state));
            app.manage(playback_store);

            let audio_state = AudioState::new(
                app.handle().clone(),
                api_state,
                Arc::clone(&native_state),
                app_paths,
            );
            app.manage(audio_state);

            // Ensure the main window & Windows taskbar always display the real FlareTune brand icon
            // in both `tauri dev` and release builds, and intercept CloseRequested for close-to-tray.
            if let Some(main_window) = app.get_webview_window("main") {
                if let Err(err) =
                    main_window.set_icon(tauri::include_image!("icons/128x128@2x.png"))
                {
                    eprintln!("[flaretune] Main window set_icon failed: {err}");
                }
                // Restore last window geometry and keep persisting it across moves/resizes.
                native::restore_window_bounds(&main_window, &native_state, ManagedWindowKind::Main);
                native::attach_bounds_persistence(
                    &main_window,
                    Arc::clone(&native_state),
                    ManagedWindowKind::Main,
                );
                // The window starts hidden to avoid a white/black flash before the first paint;
                // the frontend calls `window_show_main` once mounted. Fallback timer guarantees
                // the window still appears if the frontend fails to boot.
                let app_for_ready = app.handle().clone();
                let app_handle = app.handle().clone();
                let native_for_main_close = Arc::clone(&native_state);
                let hidden_to_tray = Arc::new(AtomicBool::new(false));
                let hidden_for_fallback = Arc::clone(&hidden_to_tray);
                let hidden_for_close = Arc::clone(&hidden_to_tray);
                std::thread::spawn(move || {
                    std::thread::sleep(std::time::Duration::from_millis(1800));
                    if hidden_for_fallback.load(Ordering::Acquire) {
                        return;
                    }
                    if let Some(win) = app_for_ready.get_webview_window("main") {
                        if !win.is_visible().unwrap_or(false) {
                            let _ = win.show();
                            let _ = win.set_focus();
                        }
                    }
                });
                let main_win_clone = main_window.clone();
                main_window.on_window_event(move |event| {
                    if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                        if !native_for_main_close.is_quitting()
                            && native_for_main_close.close_to_tray()
                        {
                            api.prevent_close();
                            hidden_for_close.store(true, Ordering::Release);
                            let _ = main_win_clone.hide();
                        } else {
                            quit_app(&app_handle);
                        }
                    }
                });
            }

            // Initialize system tray (icon + context menu)
            match tray::init_system_tray(app.handle(), Arc::clone(&native_state)) {
                Ok(handles) => native_state.set_tray_handles(handles),
                Err(err) => eprintln!("[flaretune] System tray init failed: {err}"),
            }

            // Initialize SMTC, ITaskbarList3 thumbnail toolbar, and global shortcuts
            native_state.init_smtc(app.handle());
            native_state.init_taskbar(app.handle());
            native::register_global_shortcuts(app.handle(), Arc::clone(&native_state));

            // Configure desktop lyrics window: WS_EX_NOACTIVATE | WS_EX_TOOLWINDOW,
            // multi-monitor safe bounds restore/persistence, and hide-on-close.
            if let Some(lyrics_window) = app.get_webview_window("lyrics") {
                native::configure_lyrics_window_styles(&lyrics_window);
                native::restore_window_bounds(
                    &lyrics_window,
                    &native_state,
                    ManagedWindowKind::Lyrics,
                );
                native::attach_bounds_persistence(
                    &lyrics_window,
                    Arc::clone(&native_state),
                    ManagedWindowKind::Lyrics,
                );

                let app_handle = app.handle().clone();
                let native_for_close = Arc::clone(&native_state);
                lyrics_window.on_window_event(move |event| {
                    if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                        api.prevent_close();
                        let _ = native::toggle_lyrics_window_internal(
                            &app_handle,
                            &native_for_close,
                            Some(false),
                        );
                    }
                });
            }

            // Configure mini-player window: bounds restore/persistence and hide-on-close.
            if let Some(mini_window) = app.get_webview_window("mini") {
                if let Err(err) =
                    mini_window.set_icon(tauri::include_image!("icons/128x128@2x.png"))
                {
                    eprintln!("[flaretune] Mini window set_icon failed: {err}");
                }
                native::restore_window_bounds(&mini_window, &native_state, ManagedWindowKind::Mini);
                native::attach_bounds_persistence(
                    &mini_window,
                    Arc::clone(&native_state),
                    ManagedWindowKind::Mini,
                );

                let app_handle = app.handle().clone();
                let native_for_close = Arc::clone(&native_state);
                let mini_win_clone = mini_window.clone();
                mini_window.on_window_event(move |event| {
                    if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                        api.prevent_close();
                        let _ = mini_win_clone.hide();
                        let next_state = native_for_close.set_mini_visible(false);
                        let _ = app_handle.emit("mini://window-state", next_state);
                    }
                });
            }

            // Start 40ms unlock-hotzone poller & 1.5s fullscreen/game auto-hide watcher
            native::start_native_watchers(app.handle().clone(), Arc::clone(&native_state));

            Ok(())
        })
        .invoke_handler(tauri::generate_handler![
            // API & Session commands (Phase 0)
            api::api_login,
            api::api_get_session,
            api::api_check_instance,
            api::api_change_password,
            api::api_google_status,
            api::api_google_exchange,
            api::api_logout,
            native::take_google_callback,
            native::start_google_loopback_listener,
            native::cancel_google_loopback_listener,
            native::take_failed_shortcuts,
            native::open_external_url,
            api::api_fetch_tracks,
            api::api_search,
            api::api_fetch_lyrics,
            // Phase 1: Sources, Random & Library Pin
            api_phase1::api_list_sources,
            api_phase1::api_random_tracks,
            api_phase1::api_get_library,
            api_phase1::api_toggle_library_pin,
            // Phase 1: Favorites
            api_phase1::api_list_favorites,
            api_phase1::api_toggle_favorite,
            // Phase 1: Playlists
            api_phase1::api_list_playlists,
            api_phase1::api_get_playlist,
            api_phase1::api_create_playlist,
            api_phase1::api_update_playlist,
            api_phase1::api_delete_playlist,
            api_phase1::api_add_playlist_tracks,
            api_phase1::api_remove_playlist_tracks,
            // Phase 1: Artists / Artist Groups / Albums
            api_phase1::api_list_artists,
            api_phase1::api_get_artist,
            api_phase1::api_resolve_artist,
            api_phase1::api_list_albums,
            api_phase1::api_get_album,
            api_phase1::api_list_artist_groups,
            api_phase1::api_search_artist_group_candidates,
            api_phase1::api_create_artist_group,
            api_phase1::api_update_artist_group,
            api_phase1::api_add_artist_group_member,
            api_phase1::api_remove_artist_group_member,
            api_phase1::api_dissolve_artist_group,
            // Phase 1: Admit / Listen / History / Checkpoint / Preferences
            api_phase1::api_admit_track,
            api_phase1::api_record_listen,
            api_phase1::api_get_play_stats,
            api_phase1::api_get_history,
            api_phase1::api_clear_history,
            api_phase1::api_get_checkpoint,
            api_phase1::api_save_checkpoint,
            api_phase1::api_get_preferences,
            api_phase1::api_save_preferences,
            // Phase 1: Lyrics Workbench & Admin Track Edit
            api_phase1::api_get_lyrics_workspace,
            api_phase1::api_search_lyrics,
            api_phase1::api_preview_lyrics,
            api_phase1::api_apply_lyrics,
            api_phase1::api_rescrape_lyrics,
            api_phase1::api_save_lyrics_offset,
            api_phase1::api_update_track,
            // Catalog edit relations, cover upload, single-source artist rename & artist photos
            api_phase1::api_get_catalog_track,
            api_phase1::api_search_local_catalog_artists,
            api_phase1::api_search_local_catalog_albums,
            api_phase1::api_create_local_catalog_artist,
            api_phase1::api_create_local_catalog_album,
            api_phase1::api_upload_catalog_cover,
            api_phase1::api_get_catalog_artist,
            api_phase1::api_update_catalog_artist_name,
            api_phase1::api_get_artist_photo_workspace,
            api_phase1::api_search_artist_photo_candidates,
            api_phase1::api_auto_artist_photo,
            api_phase1::api_select_artist_photo,
            api_phase1::api_upload_artist_photo,
            api_phase1::api_list_lyric_sources,
            // Audio engine & FFT commands (Phase 0)
            audio::audio_play,
            audio::audio_pause,
            audio::audio_resume,
            audio::audio_seek,
            audio::audio_set_volume,
            audio::audio_set_crossfade,
            audio::audio_set_replay_gain,
            audio::audio_set_quality,
            audio::audio_set_fft_enabled,
            audio::audio_get_state,
            audio::audio_get_cache_stats,
            audio::audio_clear_cache,
            audio::audio_set_cache_limit,
            // Storage / Portable mode info
            storage::app_get_storage_info,
            // Native playback session persistence
            playback_store::playback_state_load,
            playback_store::playback_state_save,
            // Windows native, desktop lyrics & mini-player commands
            native::window_show_main,
            native::window_apply_mica,
            native::window_set_close_to_tray,
            native::window_get_native_prefs,
            native::lyrics_window_toggle,
            native::lyrics_window_set_click_through,
            native::lyrics_window_get_state,
            native::lyrics_emit_sync,
            native::lyrics_set_auto_hide_fullscreen,
            native::mini_window_toggle,
            native::mini_window_set_expanded,
            native::mini_window_get_state,
        ])
        .build(tauri::generate_context!())
        .expect("error while building FlareTune desktop application");
    app.run(|app_handle, event| {
        // Neither ExitRequested nor CloseRequested prevent_exit on these paths (every
        // prevent_close in this crate belongs to window close-to-tray/hide, never quit).
        if let tauri::RunEvent::ExitRequested { .. } | tauri::RunEvent::Exit = event {
            flush_playback_state_once_on_exit(app_handle);
        }
    });
}
