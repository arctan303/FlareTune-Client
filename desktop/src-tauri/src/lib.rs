mod api;
mod api_phase1;
mod audio;
mod audio_cache;
mod models;
mod native;
mod storage;
mod taskbar;
mod tray;

use std::sync::Arc;

use tauri::{Emitter, Manager};

use crate::api::ApiState;
use crate::audio::AudioState;
use crate::native::{ManagedWindowKind, NativeState};
use crate::storage::AppPaths;

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    // Detect portable mode and redirect WEBVIEW2_USER_DATA_FOLDER BEFORE Tauri creates any WebView2 controller.
    let portable_root = storage::init_portable_env_before_builder();

    tauri::Builder::default()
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

            // Manage core path/API/native states immediately before audio initialization
            // so IPC commands and ftmedia protocol requests never hit unmanaged state
            // if the already-hot WebView2 connects before AudioState::new finishes.
            app.manage(app_paths.clone());
            app.manage(api_state.clone());
            app.manage(Arc::clone(&native_state));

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
                let app_handle = app.handle().clone();
                let native_for_main_close = Arc::clone(&native_state);
                let main_win_clone = main_window.clone();
                main_window.on_window_event(move |event| {
                    if let tauri::WindowEvent::CloseRequested { api, .. } = event {
                        if !native_for_main_close.is_quitting()
                            && native_for_main_close.close_to_tray()
                        {
                            api.prevent_close();
                            let _ = main_win_clone.hide();
                        } else {
                            native_for_main_close.set_quitting(true);
                            app_handle.exit(0);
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
            api::api_logout,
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
            // Windows native, desktop lyrics & mini-player commands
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
        .run(tauri::generate_context!())
        .expect("error while running FlareTune desktop application");
}
