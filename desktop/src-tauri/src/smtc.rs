//! Native Windows SMTC (System Media Transport Controls) backed by `windows` WinRT APIs.
//!
//! Uses `ISystemMediaTransportControlsInterop::GetForWindow` and feeds album cover art
//! directly via `InMemoryRandomAccessStream` + `RandomAccessStreamReference::CreateFromStream`
//! (with optional in-memory WebP/other -> PNG transcode via `Graphics::Imaging`), avoiding
//! `souvlaki`'s broken `file://` URI handling and temporary disk files.

use std::sync::atomic::{AtomicBool, Ordering};
use tauri::AppHandle;

use crate::models::{PlaybackStatus, UnifiedTrack};

pub struct SmtcController {
    #[cfg(target_os = "windows")]
    initialized: AtomicBool,
    #[cfg(not(target_os = "windows"))]
    _unused: AtomicBool,
}

impl SmtcController {
    pub fn new() -> Self {
        Self {
            #[cfg(target_os = "windows")]
            initialized: AtomicBool::new(false),
            #[cfg(not(target_os = "windows"))]
            _unused: AtomicBool::new(false),
        }
    }

    /// Initialize WinRT SMTC attached to the main window HWND on the UI STA thread.
    pub fn init(&self, app: &AppHandle) {
        #[cfg(target_os = "windows")]
        {
            if self.initialized.swap(true, Ordering::AcqRel) {
                return;
            }
            let app_clone = app.clone();
            let _ = app.run_on_main_thread(move || {
                win_impl::init_smtc(&app_clone);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = app;
        }
    }

    /// Update SMTC metadata for the active track and optional in-memory cover bytes.
    pub fn set_metadata(
        &self,
        app: &AppHandle,
        track: Option<UnifiedTrack>,
        cover: Option<(String, Vec<u8>)>,
    ) {
        #[cfg(target_os = "windows")]
        {
            if !self.initialized.load(Ordering::Acquire) {
                return;
            }
            if let Some((content_type, bytes)) = cover {
                if !bytes.is_empty() && !win_impl::is_directly_supported_image_type(&content_type) {
                    // Transcode non-JPEG/PNG covers off the STA UI thread to avoid stalls/deadlocks
                    // with apartment-threaded WIC codecs.
                    let app_clone = app.clone();
                    tauri::async_runtime::spawn_blocking(move || {
                        let prepared = match win_impl::transcode_cover_bytes_to_png(&bytes) {
                            Ok(png) => ("image/png".to_string(), png),
                            Err(_) => (content_type, bytes),
                        };
                        let _ = app_clone.run_on_main_thread(move || {
                            win_impl::set_metadata(
                                track.as_ref(),
                                Some((prepared.0.as_str(), prepared.1.as_slice())),
                                true,
                            );
                        });
                    });
                    return;
                }
                let _ = app.run_on_main_thread(move || {
                    win_impl::set_metadata(
                        track.as_ref(),
                        Some((content_type.as_str(), bytes.as_slice())),
                        true,
                    );
                });
                return;
            }
            let _ = app.run_on_main_thread(move || {
                win_impl::set_metadata(track.as_ref(), None, false);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (app, track, cover);
        }
    }

    /// Update SMTC playback status and timeline position/duration.
    pub fn set_playback(
        &self,
        app: &AppHandle,
        status: PlaybackStatus,
        position_sec: f64,
        duration_sec: f64,
    ) {
        #[cfg(target_os = "windows")]
        {
            if !self.initialized.load(Ordering::Acquire) {
                return;
            }
            let _ = app.run_on_main_thread(move || {
                win_impl::set_playback(status, position_sec, duration_sec);
            });
        }
        #[cfg(not(target_os = "windows"))]
        {
            let _ = (app, status, position_sec, duration_sec);
        }
    }
}

#[cfg(target_os = "windows")]
mod win_impl {
    use tauri::{AppHandle, Emitter, Manager};
    use windows::core::{factory, HSTRING};
    use windows::Foundation::{TimeSpan, TypedEventHandler};
    use windows::Graphics::Imaging::{BitmapDecoder, BitmapEncoder};
    use windows::Media::{
        MediaPlaybackStatus, MediaPlaybackType, PlaybackPositionChangeRequestedEventArgs,
        SystemMediaTransportControls, SystemMediaTransportControlsButton,
        SystemMediaTransportControlsButtonPressedEventArgs,
        SystemMediaTransportControlsTimelineProperties,
    };
    use windows::Storage::Streams::{
        DataWriter, InMemoryRandomAccessStream, RandomAccessStreamReference,
    };
    use windows::Win32::Foundation::HWND;
    use windows::Win32::System::Com::{CoInitializeEx, COINIT_APARTMENTTHREADED};
    use windows::Win32::System::WinRT::ISystemMediaTransportControlsInterop;

    use crate::models::{MediaKeyEvent, PlaybackStatus, UnifiedTrack};

    struct MainThreadSmtc {
        controls: SystemMediaTransportControls,
        _button_token: i64,
        _seek_token: i64,
    }

    std::thread_local! {
        static MAIN_SMTC: std::cell::RefCell<Option<MainThreadSmtc>> = const { std::cell::RefCell::new(None) };
    }

    pub fn init_smtc(app: &AppHandle) {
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

        let controls = match create_smtc_for_window(hwnd) {
            Ok(c) => c,
            Err(err) => {
                eprintln!("[flaretune] Native SMTC init failed: {err:?}");
                return;
            }
        };

        let _ = controls.SetIsEnabled(true);
        let _ = controls.SetIsPlayEnabled(true);
        let _ = controls.SetIsPauseEnabled(true);
        let _ = controls.SetIsNextEnabled(true);
        let _ = controls.SetIsPreviousEnabled(true);
        let _ = controls.SetIsStopEnabled(true);

        let app_btn = app.clone();
        let button_handler = TypedEventHandler::<
            SystemMediaTransportControls,
            SystemMediaTransportControlsButtonPressedEventArgs,
        >::new(move |_sender, args| {
            let Some(args) = args.as_ref() else {
                return Ok(());
            };
            let btn = args.Button()?;
            let action = match btn {
                SystemMediaTransportControlsButton::Play => Some("play"),
                SystemMediaTransportControlsButton::Pause => Some("pause"),
                SystemMediaTransportControlsButton::Next => Some("next"),
                SystemMediaTransportControlsButton::Previous => Some("prev"),
                SystemMediaTransportControlsButton::Stop => Some("stop"),
                _ => None,
            };
            if let Some(act) = action {
                let _ = app_btn.emit(
                    "native://media-key",
                    MediaKeyEvent {
                        action: act.to_string(),
                    },
                );
            }
            Ok(())
        });

        let button_token = match controls.ButtonPressed(&button_handler) {
            Ok(t) => t,
            Err(err) => {
                eprintln!("[flaretune] SMTC ButtonPressed attach failed: {err:?}");
                return;
            }
        };

        let app_seek = app.clone();
        let seek_handler = TypedEventHandler::<
            SystemMediaTransportControls,
            PlaybackPositionChangeRequestedEventArgs,
        >::new(move |_sender, args| {
            let Some(args) = args.as_ref() else {
                return Ok(());
            };
            let pos = args.RequestedPlaybackPosition()?;
            let secs = (pos.Duration.max(0) as f64) / 10_000_000.0;
            let _ = app_seek.emit("native://media-seek", secs);
            Ok(())
        });

        let seek_token = match controls.PlaybackPositionChangeRequested(&seek_handler) {
            Ok(t) => t,
            Err(err) => {
                eprintln!("[flaretune] SMTC PlaybackPositionChangeRequested attach failed: {err:?}");
                0
            }
        };

        MAIN_SMTC.with(|slot| {
            *slot.borrow_mut() = Some(MainThreadSmtc {
                controls,
                _button_token: button_token,
                _seek_token: seek_token,
            });
        });
    }

    fn create_smtc_for_window(hwnd: HWND) -> windows::core::Result<SystemMediaTransportControls> {
        let interop = factory::<SystemMediaTransportControls, ISystemMediaTransportControlsInterop>()?;
        unsafe { interop.GetForWindow(hwnd) }
    }

    pub fn set_metadata(
        track: Option<&UnifiedTrack>,
        cover: Option<(&str, &[u8])>,
        is_cover_patch: bool,
    ) {
        MAIN_SMTC.with(|slot| {
            let borrow = slot.borrow();
            let Some(smtc) = borrow.as_ref() else {
                return;
            };
            if let Err(err) = apply_metadata(&smtc.controls, track, cover, is_cover_patch) {
                eprintln!("[flaretune] SMTC set_metadata failed: {err:?}");
            }
        });
    }

    fn apply_metadata(
        controls: &SystemMediaTransportControls,
        track: Option<&UnifiedTrack>,
        cover: Option<(&str, &[u8])>,
        is_cover_patch: bool,
    ) -> windows::core::Result<()> {
        let updater = controls.DisplayUpdater()?;
        let Some(t) = track else {
            updater.ClearAll()?;
            updater.Update()?;
            return Ok(());
        };

        // Clear any stale thumbnail from the previous track when updating without a cover
        if cover.is_none() {
            let _ = updater.ClearAll();
        }

        updater.SetType(MediaPlaybackType::Music)?;
        let props = updater.MusicProperties()?;
        let title = t.display_title.as_deref().unwrap_or(&t.title);
        props.SetTitle(&HSTRING::from(title))?;
        props.SetArtist(&HSTRING::from(t.artist.as_str()))?;
        props.SetAlbumTitle(&HSTRING::from(t.album.as_str()))?;

        if let Some((content_type, bytes)) = cover {
            if !bytes.is_empty() {
                match build_thumbnail_reference(content_type, bytes) {
                    Ok(thumb_ref) => {
                        if let Err(err) = updater.SetThumbnail(&thumb_ref) {
                            eprintln!("[flaretune] SMTC SetThumbnail failed: {err:?}");
                        }
                    }
                    Err(err) => {
                        eprintln!("[flaretune] SMTC cover stream build failed: {err:?}");
                    }
                }
            }
        }

        updater.Update()?;

        // Only reset timeline to 0:00 on initial track metadata push, never when async cover art arrives.
        if !is_cover_patch {
            if let Some(dur) = t.duration.filter(|d| d.is_finite() && *d > 0.0) {
                let _ = apply_timeline(controls, 0.0, dur);
            }
        }

        Ok(())
    }

    pub fn is_directly_supported_image_type(content_type: &str) -> bool {
        let ct = content_type
            .split(';')
            .next()
            .unwrap_or("")
            .trim()
            .to_ascii_lowercase();
        matches!(ct.as_str(), "image/jpeg" | "image/jpg" | "image/png")
    }

    pub fn transcode_cover_bytes_to_png(bytes: &[u8]) -> windows::core::Result<Vec<u8>> {
        let src = InMemoryRandomAccessStream::new()?;
        let writer = DataWriter::CreateDataWriter(&src)?;
        writer.WriteBytes(bytes)?;
        let _ = writer.StoreAsync()?.join()?;
        let _ = writer.FlushAsync()?.join()?;
        let _ = writer.DetachStream()?;
        src.Seek(0)?;

        let png_stream = transcode_to_png(&src)?;
        let size = png_stream.Size()? as usize;
        png_stream.Seek(0)?;
        let reader = windows::Storage::Streams::DataReader::CreateDataReader(&png_stream)?;
        let loaded = reader.LoadAsync(size as u32)?.join()? as usize;
        let mut out = vec![0u8; loaded];
        reader.ReadBytes(&mut out)?;
        let _ = reader.DetachStream()?;
        Ok(out)
    }

    fn build_thumbnail_reference(
        content_type: &str,
        bytes: &[u8],
    ) -> windows::core::Result<RandomAccessStreamReference> {
        let stream = InMemoryRandomAccessStream::new()?;
        let writer = DataWriter::CreateDataWriter(&stream)?;
        writer.WriteBytes(bytes)?;
        let _ = writer.StoreAsync()?.join()?;
        let _ = writer.FlushAsync()?.join()?;
        // Detach before dropping DataWriter so the underlying stream stays open.
        let _ = writer.DetachStream()?;
        stream.Seek(0)?;

        let _ = content_type;
        RandomAccessStreamReference::CreateFromStream(&stream)
    }

    fn transcode_to_png(
        source: &InMemoryRandomAccessStream,
    ) -> windows::core::Result<InMemoryRandomAccessStream> {
        let decoder = BitmapDecoder::CreateAsync(source)?.join()?;
        let bitmap = decoder.GetSoftwareBitmapAsync()?.join()?;
        let png_stream = InMemoryRandomAccessStream::new()?;
        let encoder_id = BitmapEncoder::PngEncoderId()?;
        let encoder = BitmapEncoder::CreateAsync(encoder_id, &png_stream)?.join()?;
        encoder.SetSoftwareBitmap(&bitmap)?;
        encoder.FlushAsync()?.join()?;
        png_stream.Seek(0)?;
        Ok(png_stream)
    }

    pub fn set_playback(status: PlaybackStatus, position_sec: f64, duration_sec: f64) {
        MAIN_SMTC.with(|slot| {
            let borrow = slot.borrow();
            let Some(smtc) = borrow.as_ref() else {
                return;
            };
            let win_status = match status {
                PlaybackStatus::Playing => MediaPlaybackStatus::Playing,
                PlaybackStatus::Paused | PlaybackStatus::Loading => MediaPlaybackStatus::Paused,
                PlaybackStatus::Idle | PlaybackStatus::Ended | PlaybackStatus::Error => {
                    MediaPlaybackStatus::Stopped
                }
            };
            if let Err(err) = smtc.controls.SetPlaybackStatus(win_status) {
                eprintln!("[flaretune] SMTC SetPlaybackStatus failed: {err:?}");
            }
            if duration_sec.is_finite() && duration_sec > 0.0 {
                let _ = apply_timeline(&smtc.controls, position_sec, duration_sec);
            }
        });
    }

    fn secs_to_timespan(secs: f64) -> TimeSpan {
        let clamped = if secs.is_finite() && secs > 0.0 {
            secs
        } else {
            0.0
        };
        TimeSpan {
            Duration: (clamped * 10_000_000.0).round() as i64,
        }
    }

    fn apply_timeline(
        controls: &SystemMediaTransportControls,
        position_sec: f64,
        duration_sec: f64,
    ) -> windows::core::Result<()> {
        let timeline = SystemMediaTransportControlsTimelineProperties::new()?;
        let zero = secs_to_timespan(0.0);
        let end = secs_to_timespan(duration_sec);
        let pos = secs_to_timespan(position_sec.clamp(0.0, duration_sec));
        timeline.SetStartTime(zero)?;
        timeline.SetMinSeekTime(zero)?;
        timeline.SetEndTime(end)?;
        timeline.SetMaxSeekTime(end)?;
        timeline.SetPosition(pos)?;
        controls.UpdateTimelineProperties(&timeline)
    }
}
