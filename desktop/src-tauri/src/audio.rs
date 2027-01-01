use std::io::{self, Read, Seek, SeekFrom};
use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, AtomicU64, Ordering};
use std::sync::Arc;
use std::time::{Duration, Instant, SystemTime, UNIX_EPOCH};

use cpal::traits::{DeviceTrait, HostTrait, StreamTrait};
use cpal::{SampleFormat, StreamConfig};
use futures_util::StreamExt;
use parking_lot::{Condvar, Mutex, RwLock};
use reqwest::header::{HeaderMap, CONTENT_RANGE, CONTENT_TYPE, COOKIE, LOCATION};
use ringbuf::traits::{Consumer, Observer, Producer, Split};
use ringbuf::{HeapCons, HeapProd, HeapRb};
use rustfft::num_complex::Complex;
use rustfft::FftPlanner;
use serde::{Deserialize, Serialize};
use symphonia::core::audio::SampleBuffer;
use symphonia::core::codecs::{DecoderOptions, CODEC_TYPE_NULL};
use symphonia::core::errors::Error as SymphoniaError;
use symphonia::core::formats::{FormatOptions, SeekMode, SeekTo};
use symphonia::core::io::{MediaSource, MediaSourceStream};
use symphonia::core::meta::MetadataOptions;
use symphonia::core::probe::Hint;
use symphonia::core::units::Time;
use tauri::{AppHandle, Emitter, State};
use tokio::io::AsyncWriteExt;

use crate::api::ApiState;
use crate::audio_cache::{
    build_audio_cache_key, clamp_cache_limit, AudioCacheManager, DEFAULT_AUDIO_CACHE_LIMIT_BYTES,
};
use crate::models::{
    AudioCacheStats, AudioFftEvent, AudioQuality, AudioStateEvent, IpcError, PlaybackStatus,
    UnifiedTrack,
};
use crate::native::NativeState;
use crate::storage::AppPaths;

const FFT_SIZE: usize = 2048;
const FFT_BINS: usize = 64;
const FFT_RING_CAPACITY: usize = 16384;
const TRACK_RING_SECONDS: usize = 3;
pub(crate) const MAX_CROSSFADE_MS: u32 = 12_000;
/// Fixed internal mixing/decoding sample rate. Output devices may run at any rate; the CPAL
/// callback resamples from this fixed rate to the device rate so device switches never require
/// rebuilding decoder state or reallocating ringbuffers.
const OUTPUT_SAMPLE_RATE: u32 = 48_000;
const STREAM_RESPONSE_TIMEOUT: Duration = Duration::from_secs(20);
const STREAM_READ_IDLE_TIMEOUT: Duration = Duration::from_secs(20);
const OUTPUT_RETRY_INTERVAL: Duration = Duration::from_secs(2);
const AUDIO_OUTPUT_UNAVAILABLE_CODE: &str = "AUDIO_OUTPUT_UNAVAILABLE";

fn now_epoch_ms() -> u64 {
    SystemTime::now()
        .duration_since(UNIX_EPOCH)
        .map(|d| d.as_millis() as u64)
        .unwrap_or(0)
}

/// Compute linear ReplayGain multiplier and actual applied gain in dB with anti-clipping peak clamp.
/// Returns `(linear_gain, applied_gain_db)`.
pub fn compute_replay_gain(
    track_gain_db: Option<f32>,
    track_peak: Option<f32>,
    preamp_db: f32,
    enabled: bool,
) -> (f32, f32) {
    if !enabled {
        return (1.0, 0.0);
    }
    let Some(raw_gain_db) = track_gain_db else {
        let clamped_preamp = preamp_db.clamp(-24.0, 24.0);
        let lin = 10.0_f32.powf(clamped_preamp / 20.0);
        return (lin, clamped_preamp);
    };

    let target_db = (raw_gain_db + preamp_db).clamp(-60.0, 30.0);
    let mut gain_linear = 10.0_f32.powf(target_db / 20.0);

    // Anti-clipping peak clamping: ensure gain_linear * peak <= 1.0
    if let Some(peak) = track_peak {
        if peak.is_finite() && peak > 0.0 && gain_linear * peak > 1.0 {
            gain_linear = 1.0 / peak;
        }
    }

    let applied_db = if gain_linear > 0.0 {
        20.0 * gain_linear.log10()
    } else {
        -60.0
    };
    (gain_linear, applied_db)
}

/// Stateful 2048-point Hann-windowed FFT analyzer producing 64 log-spaced bins,
/// band energies (`bass`, `mid`, `treble`), `rms`, and transient `beat` pulse.
pub struct FftAnalyzer {
    fft: Arc<dyn rustfft::Fft<f32>>,
    window: Vec<f32>,
    sample_rate: f32,
    ring_window: Vec<f32>,
    fft_buf: Vec<Complex<f32>>,
    magnitudes: Vec<f32>,
    write_pos: usize,
    smoothed_bins: [f32; FFT_BINS],
    avg_energy: f32,
    beat_envelope: f32,
}

impl FftAnalyzer {
    pub fn new(sample_rate: u32) -> Self {
        let mut planner = FftPlanner::<f32>::new();
        let fft = planner.plan_fft_forward(FFT_SIZE);

        let window: Vec<f32> = (0..FFT_SIZE)
            .map(|i| {
                let phase = 2.0 * std::f32::consts::PI * (i as f32) / ((FFT_SIZE - 1) as f32);
                0.5 * (1.0 - phase.cos())
            })
            .collect();

        Self {
            fft,
            window,
            sample_rate: (sample_rate.max(8000)) as f32,
            ring_window: vec![0.0; FFT_SIZE],
            fft_buf: vec![Complex::new(0.0_f32, 0.0_f32); FFT_SIZE],
            magnitudes: vec![0.0_f32; FFT_SIZE / 2],
            write_pos: 0,
            smoothed_bins: [0.0; FFT_BINS],
            avg_energy: 0.01,
            beat_envelope: 0.0,
        }
    }

    pub fn push_samples(&mut self, samples: &[f32]) {
        for &s in samples {
            self.ring_window[self.write_pos] = s;
            self.write_pos = (self.write_pos + 1) % FFT_SIZE;
        }
    }

    pub fn compute(&mut self) -> AudioFftEvent {
        let mut sum_sq = 0.0_f32;

        for i in 0..FFT_SIZE {
            let idx = (self.write_pos + i) % FFT_SIZE;
            let sample = self.ring_window[idx];
            sum_sq += sample * sample;
            self.fft_buf[i] = Complex::new(sample * self.window[i], 0.0);
        }

        let rms = ((sum_sq / FFT_SIZE as f32).sqrt() * 2.2).clamp(0.0, 1.0);

        self.fft.process(&mut self.fft_buf);

        let half = FFT_SIZE / 2;
        let norm = (FFT_SIZE as f32) * 0.25;
        for i in 0..half {
            self.magnitudes[i] = self.fft_buf[i].norm() / norm;
        }

        let raw_bins = compute_log_bins(&self.magnitudes, self.sample_rate, FFT_SIZE, FFT_BINS);

        // Smooth bins with fast attack, gentle decay for 60fps visuals
        let mut bins = Vec::with_capacity(FFT_BINS);
        for i in 0..FFT_BINS {
            let target = raw_bins[i];
            let prev = self.smoothed_bins[i];
            let next = if target > prev {
                prev * 0.35 + target * 0.65
            } else {
                prev * 0.80 + target * 0.20
            };
            self.smoothed_bins[i] = next.clamp(0.0, 1.0);
            bins.push(self.smoothed_bins[i]);
        }

        let bass = band_energy(&self.magnitudes, self.sample_rate, FFT_SIZE, 20.0, 250.0);
        let mid = band_energy(&self.magnitudes, self.sample_rate, FFT_SIZE, 250.0, 2000.0);
        let treble = band_energy(&self.magnitudes, self.sample_rate, FFT_SIZE, 2000.0, 16000.0);

        // Transient beat impulse detector (bass + low-mid punch against rolling average)
        let punch = bass * 0.75 + mid * 0.25;
        let ratio = punch / (self.avg_energy + 0.04);
        self.avg_energy = self.avg_energy * 0.92 + punch * 0.08;
        let onset = if ratio > 1.28 && punch > 0.12 {
            ((ratio - 1.20) * 1.4).clamp(0.0, 1.0)
        } else {
            0.0
        };
        if onset > self.beat_envelope {
            self.beat_envelope = onset;
        } else {
            self.beat_envelope *= 0.84;
        }

        AudioFftEvent {
            bins,
            bass,
            mid,
            treble,
            rms,
            beat: self.beat_envelope.clamp(0.0, 1.0),
            timestamp_ms: now_epoch_ms(),
        }
    }

    pub fn reset(&mut self) {
        self.ring_window.fill(0.0);
        self.smoothed_bins = [0.0; FFT_BINS];
        self.beat_envelope = 0.0;
        self.avg_energy = 0.01;
    }
}

/// Map linear FFT magnitudes (length `fft_size / 2`) into `num_bins` logarithmically spaced
/// frequency buckets (20Hz .. min(16000Hz, nyquist)), dB-scaled and normalized to `0.0..=1.0`.
pub fn compute_log_bins(
    magnitudes: &[f32],
    sample_rate: f32,
    fft_size: usize,
    num_bins: usize,
) -> Vec<f32> {
    if magnitudes.is_empty() || num_bins == 0 || sample_rate <= 0.0 || fft_size == 0 {
        return vec![0.0; num_bins];
    }

    let min_freq = 20.0_f32;
    let max_freq = (sample_rate * 0.5).min(16_000.0).max(min_freq + 1.0);
    let freq_per_bin = sample_rate / fft_size as f32;
    let max_idx = magnitudes.len().saturating_sub(1);

    let log_min = min_freq.ln();
    let log_max = max_freq.ln();
    let mut out = Vec::with_capacity(num_bins);

    for b in 0..num_bins {
        let t0 = b as f32 / num_bins as f32;
        let t1 = (b + 1) as f32 / num_bins as f32;
        let f0 = (log_min + (log_max - log_min) * t0).exp();
        let f1 = (log_min + (log_max - log_min) * t1).exp();

        let idx0 = ((f0 / freq_per_bin).floor() as usize).clamp(1, max_idx);
        let idx1 = ((f1 / freq_per_bin).ceil() as usize).clamp(idx0, max_idx);

        let mut peak = 0.0_f32;
        let mut sum = 0.0_f32;
        let count = (idx1 - idx0 + 1) as f32;
        for &m in &magnitudes[idx0..=idx1] {
            if m > peak {
                peak = m;
            }
            sum += m;
        }
        let mag = peak * 0.65 + (sum / count) * 0.35;
        let db = 20.0 * (mag + 1e-7).log10();
        // Map [-68 dB .. -4 dB] -> [0.0 .. 1.0]
        let normalized = ((db + 68.0) / 64.0).clamp(0.0, 1.0);
        out.push(normalized);
    }

    out
}

fn band_energy(
    magnitudes: &[f32],
    sample_rate: f32,
    fft_size: usize,
    low_hz: f32,
    high_hz: f32,
) -> f32 {
    if magnitudes.is_empty() || sample_rate <= 0.0 {
        return 0.0;
    }
    let freq_per_bin = sample_rate / fft_size as f32;
    let max_idx = magnitudes.len().saturating_sub(1);
    let i0 = ((low_hz / freq_per_bin).floor() as usize).clamp(1, max_idx);
    let i1 = ((high_hz / freq_per_bin).ceil() as usize).clamp(i0, max_idx);

    let mut sum_sq = 0.0_f32;
    let count = (i1 - i0 + 1) as f32;
    for &m in &magnitudes[i0..=i1] {
        sum_sq += m * m;
    }
    let rms = (sum_sq / count).sqrt();
    let db = 20.0 * (rms + 1e-7).log10();
    ((db + 64.0) / 58.0).clamp(0.0, 1.0)
}

/// Simple stateful linear stereo resampler (source_rate -> target_rate).
struct StereoResampler {
    ratio: f64,
    phase: f64,
    prev_l: f32,
    prev_r: f32,
    initialized: bool,
}

impl StereoResampler {
    fn new(src_rate: u32, dst_rate: u32) -> Self {
        Self {
            ratio: (src_rate.max(1) as f64) / (dst_rate.max(1) as f64),
            phase: 0.0,
            prev_l: 0.0,
            prev_r: 0.0,
            initialized: false,
        }
    }

    fn reset(&mut self) {
        self.phase = 0.0;
        self.prev_l = 0.0;
        self.prev_r = 0.0;
        self.initialized = false;
    }

    fn process(&mut self, input_stereo: &[f32], out: &mut Vec<f32>) {
        out.clear();
        let frames = input_stereo.len() / 2;
        if frames == 0 {
            return;
        }
        if (self.ratio - 1.0).abs() < 1e-6 {
            out.extend_from_slice(input_stereo);
            return;
        }

        if !self.initialized {
            self.prev_l = input_stereo[0];
            self.prev_r = input_stereo[1];
            self.initialized = true;
        }

        while self.phase < frames as f64 {
            let idx = self.phase.floor() as isize;
            let frac = (self.phase - idx as f64) as f32;

            let (l0, r0) = if idx <= 0 {
                (self.prev_l, self.prev_r)
            } else {
                let i = (idx as usize - 1) * 2;
                (input_stereo[i], input_stereo[i + 1])
            };
            let i1 = (idx.max(0) as usize).min(frames - 1) * 2;
            let (l1, r1) = (input_stereo[i1], input_stereo[i1 + 1]);

            out.push(l0 + (l1 - l0) * frac);
            out.push(r0 + (r1 - r0) * frac);
            self.phase += self.ratio;
        }

        self.phase -= frames as f64;
        self.prev_l = input_stereo[(frames - 1) * 2];
        self.prev_r = input_stereo[(frames - 1) * 2 + 1];
    }
}

/// Progressive HTTP-backed MediaSource for Symphonia.
/// Streams bytes into an in-memory buffer while immediately allowing decoding & seeking.
struct StreamBufferInner {
    data: Vec<u8>,
    total_len: Option<u64>,
    eof: bool,
    error: Option<String>,
    cancelled: bool,
}

struct StreamBuffer {
    inner: Mutex<StreamBufferInner>,
    condvar: Condvar,
}

impl StreamBuffer {
    fn new(total_len: Option<u64>) -> Arc<Self> {
        Arc::new(Self {
            inner: Mutex::new(StreamBufferInner {
                data: Vec::with_capacity(256 * 1024),
                total_len,
                eof: false,
                error: None,
                cancelled: false,
            }),
            condvar: Condvar::new(),
        })
    }

    fn push_chunk(&self, chunk: &[u8]) -> bool {
        let mut g = self.inner.lock();
        if g.cancelled {
            return false;
        }
        g.data.extend_from_slice(chunk);
        self.condvar.notify_all();
        true
    }

    fn finish(&self) {
        let mut g = self.inner.lock();
        g.eof = true;
        if g.total_len.is_none() {
            g.total_len = Some(g.data.len() as u64);
        }
        self.condvar.notify_all();
    }

    fn fail(&self, msg: String) {
        let mut g = self.inner.lock();
        g.error = Some(msg);
        g.eof = true;
        self.condvar.notify_all();
    }

    fn cancel(&self) {
        let mut g = self.inner.lock();
        g.cancelled = true;
        g.eof = true;
        self.condvar.notify_all();
    }

    fn set_total_len(&self, total_len: Option<u64>) {
        if let Some(len) = total_len {
            let mut g = self.inner.lock();
            g.total_len = Some(len);
            self.condvar.notify_all();
        }
    }

    fn error_message(&self) -> Option<String> {
        self.inner.lock().error.clone()
    }

    fn progress(&self) -> (usize, Option<u64>) {
        let g = self.inner.lock();
        (g.data.len(), g.total_len)
    }

    fn is_complete_ok(&self) -> bool {
        let g = self.inner.lock();
        g.eof && g.error.is_none() && !g.cancelled && !g.data.is_empty()
    }
}

struct HttpMediaSource {
    buf: Arc<StreamBuffer>,
    pos: u64,
}

impl HttpMediaSource {
    fn new(buf: Arc<StreamBuffer>) -> Self {
        Self { buf, pos: 0 }
    }
}

impl Read for HttpMediaSource {
    fn read(&mut self, out: &mut [u8]) -> io::Result<usize> {
        let mut g = self.buf.inner.lock();
        loop {
            if g.cancelled {
                return Err(io::Error::new(io::ErrorKind::Interrupted, "stream cancelled"));
            }
            let pos = self.pos as usize;
            if pos < g.data.len() {
                let avail = g.data.len() - pos;
                let n = avail.min(out.len());
                out[..n].copy_from_slice(&g.data[pos..pos + n]);
                self.pos += n as u64;
                return Ok(n);
            }
            if let Some(ref err) = g.error {
                return Err(io::Error::new(io::ErrorKind::Other, err.clone()));
            }
            if g.eof {
                return Ok(0);
            }
            self.buf.condvar.wait(&mut g);
        }
    }
}

impl Seek for HttpMediaSource {
    fn seek(&mut self, pos: SeekFrom) -> io::Result<u64> {
        let g = self.buf.inner.lock();
        let len = g.total_len.unwrap_or(g.data.len() as u64) as i64;
        let next = match pos {
            SeekFrom::Start(offset) => offset as i64,
            SeekFrom::Current(delta) => self.pos as i64 + delta,
            SeekFrom::End(delta) => len + delta,
        };
        if next < 0 {
            return Err(io::Error::new(
                io::ErrorKind::InvalidInput,
                "cannot seek before start of stream",
            ));
        }
        self.pos = next as u64;
        Ok(self.pos)
    }
}

impl MediaSource for HttpMediaSource {
    fn is_seekable(&self) -> bool {
        let g = self.buf.inner.lock();
        g.total_len.is_some() || g.eof
    }

    fn byte_len(&self) -> Option<u64> {
        let g = self.buf.inner.lock();
        g.total_len
    }
}

/// Real-time mixer state shared between the control/decoder threads and the CPAL WASAPI callback.
struct TrackSlot {
    cons: HeapCons<f32>,
    gain: f32,
    fade_pos: u64,
    fade_total: u64,
    fade_in: bool,
    eof_reached: Arc<AtomicBool>,
    played_frames: Arc<AtomicU64>,
    generation: u64,
}

struct MixerInner {
    active: Option<TrackSlot>,
    fading_out: Option<TrackSlot>,
    paused: bool,
    target_volume: f32,
    current_volume: f32,
    fft_prod: HeapProd<f32>,
}

impl MixerInner {
    fn mix_frame(&mut self) -> (f32, f32, bool) {
        // Smooth volume ramp (~5ms smoothing to eliminate zipper noise)
        self.current_volume += (self.target_volume - self.current_volume) * 0.005;

        if self.paused {
            return (0.0, 0.0, false);
        }

        let mut out_l = 0.0_f32;
        let mut out_r = 0.0_f32;
        let mut active_finished = false;

        // Mix fading-out track (crossfade tail)
        let mut drop_fading = false;
        if let Some(slot) = self.fading_out.as_mut() {
            if let (Some(l), Some(r)) = (slot.cons.try_pop(), slot.cons.try_pop()) {
                let env = if slot.fade_total > 0 {
                    let t = (slot.fade_pos as f32 / slot.fade_total as f32).clamp(0.0, 1.0);
                    slot.fade_pos = slot.fade_pos.saturating_add(1);
                    if slot.fade_pos >= slot.fade_total {
                        drop_fading = true;
                    }
                    // Equal-power fade-out curve
                    (t * std::f32::consts::FRAC_PI_2).cos()
                } else {
                    drop_fading = true;
                    0.0
                };
                out_l += l * slot.gain * env;
                out_r += r * slot.gain * env;
            } else {
                drop_fading = true;
            }
        }
        if drop_fading {
            self.fading_out = None;
        }

        // Mix active track
        if let Some(slot) = self.active.as_mut() {
            if let (Some(l), Some(r)) = (slot.cons.try_pop(), slot.cons.try_pop()) {
                let env = if slot.fade_in && slot.fade_total > 0 && slot.fade_pos < slot.fade_total {
                    let t = (slot.fade_pos as f32 / slot.fade_total as f32).clamp(0.0, 1.0);
                    slot.fade_pos = slot.fade_pos.saturating_add(1);
                    // Equal-power fade-in curve
                    (t * std::f32::consts::FRAC_PI_2).sin()
                } else {
                    1.0
                };
                out_l += l * slot.gain * env;
                out_r += r * slot.gain * env;
                slot.played_frames.fetch_add(1, Ordering::Relaxed);
            } else if slot.eof_reached.load(Ordering::Acquire) {
                active_finished = true;
            }
        }

        let final_l = (out_l * self.current_volume).clamp(-1.0, 1.0);
        let final_r = (out_r * self.current_volume).clamp(-1.0, 1.0);

        let mono = (final_l + final_r) * 0.5;
        let _ = self.fft_prod.try_push(mono);

        (final_l, final_r, active_finished)
    }
}

type SeekReply = tokio::sync::oneshot::Sender<Result<(), IpcError>>;

enum EngineCommand {
    Play {
        track: UnifiedTrack,
        quality: AudioQuality,
        start_position_sec: f64,
    },
    Pause,
    Resume,
    Seek {
        position_sec: f64,
        reply: SeekReply,
    },
    SetVolume(f32),
    SetCrossfade(u32),
    SetReplayGain {
        enabled: bool,
        preamp_db: f32,
    },
    SetQuality(AudioQuality),
    SetFftEnabled(bool),
}

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct StoredAudioPrefs {
    #[serde(default = "default_audio_volume")]
    volume: f32,
    #[serde(default)]
    muted: bool,
    #[serde(default)]
    crossfade_ms: u32,
    #[serde(default = "default_true_bool")]
    replay_gain_enabled: bool,
    #[serde(default)]
    quality: AudioQuality,
    #[serde(default = "default_cache_limit")]
    audio_cache_limit_bytes: u64,
}

fn default_audio_volume() -> f32 {
    0.85
}

fn default_true_bool() -> bool {
    true
}

fn default_cache_limit() -> u64 {
    DEFAULT_AUDIO_CACHE_LIMIT_BYTES
}

impl Default for StoredAudioPrefs {
    fn default() -> Self {
        Self {
            volume: 0.85,
            muted: false,
            crossfade_ms: 0,
            replay_gain_enabled: true,
            quality: AudioQuality::High,
            audio_cache_limit_bytes: DEFAULT_AUDIO_CACHE_LIMIT_BYTES,
        }
    }
}

fn load_audio_prefs(path: &PathBuf) -> StoredAudioPrefs {
    let mut prefs: StoredAudioPrefs = std::fs::read_to_string(path)
        .ok()
        .and_then(|raw| serde_json::from_str(&raw).ok())
        .unwrap_or_default();
    if !prefs.volume.is_finite() {
        prefs.volume = 0.85;
    }
    prefs.volume = prefs.volume.clamp(0.0, 1.0);
    prefs.crossfade_ms = prefs.crossfade_ms.min(MAX_CROSSFADE_MS);
    prefs.audio_cache_limit_bytes = clamp_cache_limit(prefs.audio_cache_limit_bytes);
    prefs
}

fn persist_audio_prefs(path: &PathBuf, prefs: &StoredAudioPrefs) {
    if let Some(parent) = path.parent() {
        let _ = std::fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(prefs) {
        let _ = std::fs::write(path, json);
    }
}

#[derive(Clone)]
struct MemCachedTrack {
    key: String,
    stream_buf: Arc<StreamBuffer>,
    content_type: Option<String>,
    final_url: String,
}

struct SeekOutcome {
    generation: u64,
    target_sec: f64,
    applied: bool,
    reason: Option<String>,
}

struct ActivePlaybackHandle {
    generation: u64,
    cancel: Arc<AtomicBool>,
    seek_tx: std::sync::mpsc::Sender<f64>,
    seek_result_rx: std::sync::mpsc::Receiver<SeekOutcome>,
    seek_ack_tx: std::sync::mpsc::Sender<()>,
    stream_buf: Option<Arc<StreamBuffer>>,
    played_frames: Arc<AtomicU64>,
    base_position_sec: Arc<Mutex<f64>>,
}

const SEEK_REPLY_TIMEOUT: Duration = Duration::from_secs(15);
const SEEK_ACK_TIMEOUT: Duration = Duration::from_secs(10);

fn validate_seek_position(position_sec: f64) -> Result<f64, IpcError> {
    if !position_sec.is_finite() || position_sec < 0.0 {
        return Err(IpcError::new(
            "INVALID_REQUEST",
            "positionSec must be a non-negative finite number",
        ));
    }
    Ok(position_sec)
}

fn compute_position_sec(base_sec: f64, played_frames: u64) -> f64 {
    (base_sec + (played_frames as f64) / (OUTPUT_SAMPLE_RATE as f64)).max(0.0)
}

fn seek_error_from_outcome(outcome: &SeekOutcome) -> IpcError {
    IpcError::new(
        "SEEK_FAILED",
        outcome
            .reason
            .clone()
            .filter(|msg| !msg.trim().is_empty())
            .unwrap_or_else(|| "Audio seek was rejected by the demuxer".to_string()),
    )
}

fn settle_pending_seeks(pending: &mut Vec<(Instant, SeekReply)>, result: Result<(), IpcError>) {
    for (_, tx) in std::mem::take(pending) {
        let _ = tx.send(result.clone());
    }
}

fn expire_pending_seeks(pending: &mut Vec<(Instant, SeekReply)>, now: Instant) {
    let mut remaining = Vec::with_capacity(pending.len());
    for (deadline, tx) in std::mem::take(pending) {
        if now >= deadline {
            let _ = tx.send(Err(IpcError::new(
                "SEEK_TIMEOUT",
                "Timed out waiting for audio seek to complete",
            )));
        } else {
            remaining.push((deadline, tx));
        }
    }
    *pending = remaining;
}

pub struct AudioState {
    cmd_tx: Mutex<std::sync::mpsc::Sender<EngineCommand>>,
    snapshot: Arc<RwLock<AudioStateEvent>>,
    fft_enabled: Arc<AtomicBool>,
    cache: Arc<AudioCacheManager>,
    prefs: Arc<RwLock<StoredAudioPrefs>>,
    prefs_file: PathBuf,
}

impl AudioState {
    pub fn new(
        app: AppHandle,
        api: ApiState,
        native: Arc<NativeState>,
        paths: AppPaths,
    ) -> Self {
        let prefs_file = paths.root_dir.join("audio_prefs.json");
        let loaded_prefs = load_audio_prefs(&prefs_file);
        let cache = Arc::new(AudioCacheManager::new(
            paths.audio_cache_dir.clone(),
            loaded_prefs.audio_cache_limit_bytes,
        ));

        let initial_state = AudioStateEvent {
            status: PlaybackStatus::Idle,
            track: None,
            position_sec: 0.0,
            duration_sec: 0.0,
            buffered_sec: 0.0,
            volume: loaded_prefs.volume,
            crossfade_ms: loaded_prefs.crossfade_ms,
            replay_gain_enabled: loaded_prefs.replay_gain_enabled,
            applied_gain_db: 0.0,
            quality: loaded_prefs.quality,
            error: None,
            timestamp_ms: now_epoch_ms(),
        };

        let snapshot = Arc::new(RwLock::new(initial_state));
        let fft_enabled = Arc::new(AtomicBool::new(false));
        let prefs = Arc::new(RwLock::new(loaded_prefs));
        let (cmd_tx, cmd_rx) = std::sync::mpsc::channel::<EngineCommand>();

        let snapshot_clone = Arc::clone(&snapshot);
        let fft_enabled_clone = Arc::clone(&fft_enabled);
        let cache_clone = Arc::clone(&cache);
        let prefs_clone = Arc::clone(&prefs);
        let prefs_file_clone = prefs_file.clone();

        std::thread::Builder::new()
            .name("flaretune-audio-engine".into())
            .spawn(move || {
                run_audio_engine(
                    app,
                    api,
                    native,
                    cmd_rx,
                    snapshot_clone,
                    fft_enabled_clone,
                    cache_clone,
                    prefs_clone,
                    prefs_file_clone,
                );
            })
            .expect("failed to spawn audio engine thread");

        Self {
            cmd_tx: Mutex::new(cmd_tx),
            snapshot,
            fft_enabled,
            cache,
            prefs,
            prefs_file,
        }
    }

    fn send_cmd(&self, cmd: EngineCommand) -> Result<(), IpcError> {
        self.cmd_tx
            .lock()
            .send(cmd)
            .map_err(|_| IpcError::new("AUDIO_ENGINE_STOPPED", "Audio engine is not running"))
    }

    pub fn current_state(&self) -> AudioStateEvent {
        self.snapshot.read().clone()
    }

    pub fn cache_stats(&self) -> AudioCacheStats {
        self.cache.stats()
    }

}

/// Identity of the current default output device + format; used to detect hot-plug / device switches.
fn current_output_signature() -> Option<String> {
    let host = cpal::default_host();
    let device = host.default_output_device()?;
    let name = device.name().ok()?;
    let cfg = device.default_output_config().ok()?;
    Some(format!(
        "{name}|{}|{}|{:?}",
        cfg.sample_rate().0,
        cfg.channels(),
        cfg.sample_format()
    ))
}

/// Adapts the fixed 48 kHz mixer pipeline to whatever sample rate the active output device uses.
/// Keeps the decoder/ringbuffer independent from the device rate so hot-plugging a device with a
/// different default sample rate never requires restarting playback.
struct OutputResampler {
    step: f64,
    phase: f64,
    prev: Option<(f32, f32)>,
    next: Option<(f32, f32)>,
}

impl OutputResampler {
    fn new(device_rate: u32) -> Self {
        let rate = if device_rate == 0 {
            OUTPUT_SAMPLE_RATE
        } else {
            device_rate
        };
        Self {
            step: OUTPUT_SAMPLE_RATE as f64 / rate as f64,
            phase: 0.0,
            prev: None,
            next: None,
        }
    }

    fn next_frame<F: FnMut() -> (f32, f32)>(&mut self, mut pull: F) -> (f32, f32) {
        if (self.step - 1.0).abs() < 1e-9 {
            return pull();
        }
        let mut prev = match self.prev {
            Some(v) => v,
            None => {
                let v = pull();
                self.prev = Some(v);
                v
            }
        };
        let mut next = match self.next {
            Some(v) => v,
            None => {
                let v = pull();
                self.next = Some(v);
                v
            }
        };
        let out = (
            prev.0 + (next.0 - prev.0) * self.phase as f32,
            prev.1 + (next.1 - prev.1) * self.phase as f32,
        );
        self.phase += self.step;
        while self.phase >= 1.0 {
            self.phase -= 1.0;
            prev = next;
            next = pull();
        }
        self.prev = Some(prev);
        self.next = Some(next);
        out
    }
}

struct OutputMixState {
    resampler: OutputResampler,
}

impl OutputMixState {
    fn new(device_rate: u32) -> Self {
        Self {
            resampler: OutputResampler::new(device_rate),
        }
    }

    fn next_frame(&mut self, mixer: &mut MixerInner, finished: &AtomicBool) -> (f32, f32) {
        let mut ended = false;
        let resampler = &mut self.resampler;
        let (l, r) = resampler.next_frame(|| {
            let (l, r, e) = mixer.mix_frame();
            if e {
                ended = true;
            }
            (l, r)
        });
        if ended {
            finished.store(true, Ordering::Release);
        }
        (l, r)
    }
}

fn build_cpal_output(
    mixer: Arc<Mutex<MixerInner>>,
    finished_flag: Arc<AtomicBool>,
    stream_failed: Arc<AtomicBool>,
) -> Result<cpal::Stream, String> {
    let host = cpal::default_host();
    let device = host
        .default_output_device()
        .ok_or_else(|| "no default output device".to_string())?;
    let supported = device
        .default_output_config()
        .map_err(|e| format!("no default output config: {e}"))?;
    let device_sample_rate = supported.sample_rate().0;
    let channels = (supported.channels() as usize).max(1);
    let sample_format = supported.sample_format();
    let config: StreamConfig = supported.into();

    let make_err = || {
        let failed = Arc::clone(&stream_failed);
        move |err: cpal::StreamError| {
            eprintln!("[flaretune] CPAL output stream error: {err}");
            failed.store(true, Ordering::Release);
        }
    };

    let stream = match sample_format {
        SampleFormat::F32 => {
            let mut state = OutputMixState::new(device_sample_rate);
            let err_fn = make_err();
            device
                .build_output_stream(
                    &config,
                    move |data: &mut [f32], _| {
                        let mut m = mixer.lock();
                        for frame in data.chunks_mut(channels) {
                            let (l, r) = state.next_frame(&mut m, &finished_flag);
                            if channels == 1 {
                                frame[0] = (l + r) * 0.5;
                            } else {
                                frame[0] = l;
                                frame[1] = r;
                                for ch in frame.iter_mut().skip(2) {
                                    *ch = 0.0;
                                }
                            }
                        }
                    },
                    err_fn,
                    None,
                )
                .map_err(|e| format!("failed to build f32 output stream: {e}"))?
        }
        SampleFormat::I16 => {
            let mut state = OutputMixState::new(device_sample_rate);
            let err_fn = make_err();
            device
                .build_output_stream(
                    &config,
                    move |data: &mut [i16], _| {
                        let mut m = mixer.lock();
                        for frame in data.chunks_mut(channels) {
                            let (l, r) = state.next_frame(&mut m, &finished_flag);
                            let li = (l * i16::MAX as f32) as i16;
                            let ri = (r * i16::MAX as f32) as i16;
                            if channels == 1 {
                                frame[0] = (((l + r) * 0.5) * i16::MAX as f32) as i16;
                            } else {
                                frame[0] = li;
                                frame[1] = ri;
                                for ch in frame.iter_mut().skip(2) {
                                    *ch = 0;
                                }
                            }
                        }
                    },
                    err_fn,
                    None,
                )
                .map_err(|e| format!("failed to build i16 output stream: {e}"))?
        }
        SampleFormat::U16 => {
            let mut state = OutputMixState::new(device_sample_rate);
            let err_fn = make_err();
            device
                .build_output_stream(
                    &config,
                    move |data: &mut [u16], _| {
                        let mut m = mixer.lock();
                        for frame in data.chunks_mut(channels) {
                            let (l, r) = state.next_frame(&mut m, &finished_flag);
                            let lu = ((l * 0.5 + 0.5).clamp(0.0, 1.0) * u16::MAX as f32) as u16;
                            let ru = ((r * 0.5 + 0.5).clamp(0.0, 1.0) * u16::MAX as f32) as u16;
                            if channels == 1 {
                                let mu = (((l + r) * 0.25 + 0.5).clamp(0.0, 1.0) * u16::MAX as f32)
                                    as u16;
                                frame[0] = mu;
                            } else {
                                frame[0] = lu;
                                frame[1] = ru;
                                for ch in frame.iter_mut().skip(2) {
                                    *ch = u16::MAX / 2;
                                }
                            }
                        }
                    },
                    err_fn,
                    None,
                )
                .map_err(|e| format!("failed to build u16 output stream: {e}"))?
        }
        other => return Err(format!("unsupported output sample format: {other:?}")),
    };

    stream
        .play()
        .map_err(|e| format!("failed to start output stream: {e}"))?;
    Ok(stream)
}

/// Records a decoder error only when `generation` is still the active playback generation.
/// The first error of a generation wins so older/duplicate failures cannot mask the root cause.
fn record_decoder_error(
    slot: &Mutex<Option<(u64, IpcError)>>,
    active_gen: &AtomicU64,
    generation: u64,
    cancel: &AtomicBool,
    err: IpcError,
) {
    if cancel.load(Ordering::Relaxed) || active_gen.load(Ordering::Acquire) != generation {
        return;
    }
    let mut guard = slot.lock();
    if active_gen.load(Ordering::Acquire) != generation {
        return;
    }
    match guard.as_ref() {
        Some((existing_gen, _)) if *existing_gen == generation => {}
        _ => *guard = Some((generation, err)),
    }
}

/// Takes the pending error only if it belongs to the current engine generation; stale entries
/// from a superseded playback session are discarded.
fn take_decoder_error(
    slot: &Mutex<Option<(u64, IpcError)>>,
    generation: u64,
) -> Option<IpcError> {
    let mut guard = slot.lock();
    match guard.as_ref() {
        Some((err_gen, _)) if *err_gen == generation => guard.take().map(|(_, e)| e),
        Some(_) => {
            *guard = None;
            None
        }
        None => None,
    }
}

#[derive(Default)]
struct DetectedDuration {
    generation: u64,
    bits: u64,
}

fn set_detected_duration(
    slot: &Mutex<DetectedDuration>,
    active_gen: &AtomicU64,
    generation: u64,
    seconds: f64,
) {
    if !seconds.is_finite() || seconds < 0.0 {
        return;
    }
    let mut guard = slot.lock();
    if active_gen.load(Ordering::Acquire) == generation {
        guard.generation = generation;
        guard.bits = seconds.to_bits();
    }
}

fn duration_for_generation(slot: &Mutex<DetectedDuration>, generation: u64) -> f64 {
    let guard = slot.lock();
    if guard.generation == generation {
        f64::from_bits(guard.bits)
    } else {
        0.0
    }
}

#[allow(clippy::too_many_arguments)]
fn run_audio_engine(
    app: AppHandle,
    api: ApiState,
    native: Arc<NativeState>,
    cmd_rx: std::sync::mpsc::Receiver<EngineCommand>,
    snapshot: Arc<RwLock<AudioStateEvent>>,
    fft_enabled: Arc<AtomicBool>,
    cache: Arc<AudioCacheManager>,
    prefs: Arc<RwLock<StoredAudioPrefs>>,
    prefs_file: PathBuf,
) {
    let rt = tokio::runtime::Builder::new_multi_thread()
        .worker_threads(2)
        .enable_all()
        .build()
        .expect("failed to create audio tokio runtime");

    let fft_rb = HeapRb::<f32>::new(FFT_RING_CAPACITY);
    let (fft_prod, mut fft_cons) = fft_rb.split();

    let initial_vol = prefs.read().volume;
    let mixer = Arc::new(Mutex::new(MixerInner {
        active: None,
        fading_out: None,
        paused: true,
        target_volume: initial_vol,
        current_volume: initial_vol,
        fft_prod,
    }));

    let last_mem_cache: Arc<Mutex<Option<MemCachedTrack>>> = Arc::new(Mutex::new(None));

    let active_finished_flag = Arc::new(AtomicBool::new(false));
    let stream_failed_flag = Arc::new(AtomicBool::new(false));
    let mut output_stream = match build_cpal_output(
        Arc::clone(&mixer),
        Arc::clone(&active_finished_flag),
        Arc::clone(&stream_failed_flag),
    ) {
        Ok(stream) => Some(stream),
        Err(err) => {
            eprintln!("[flaretune] audio output unavailable at startup: {err}");
            None
        }
    };
    let mut output_device_sig = current_output_signature();
    let mut last_device_check = Instant::now();
    let mut output_retry_at: Option<Instant> = if output_stream.is_none() {
        Some(Instant::now() + OUTPUT_RETRY_INTERVAL)
    } else {
        None
    };
    let mut output_error_active = false;

    // Spawn dedicated 60fps FFT analyzer thread with strict power saving
    let fft_playing_flag = Arc::new(AtomicBool::new(false));
    {
        let app_fft = app.clone();
        let fft_enabled_thr = Arc::clone(&fft_enabled);
        let fft_playing_thr = Arc::clone(&fft_playing_flag);
        std::thread::Builder::new()
            .name("flaretune-fft".into())
            .spawn(move || {
                let mut analyzer = FftAnalyzer::new(OUTPUT_SAMPLE_RATE);
                let mut scratch = vec![0.0_f32; 2048];
                let frame_interval = Duration::from_micros(16_667); // ~60fps

                loop {
                    let should_run = fft_playing_thr.load(Ordering::Relaxed)
                        && fft_enabled_thr.load(Ordering::Relaxed);

                    if !should_run {
                        // Drain stale samples cheaply and sleep without computing FFT or emitting
                        let avail = fft_cons.occupied_len();
                        if avail > 0 {
                            fft_cons.skip(avail);
                            analyzer.reset();
                        }
                        std::thread::sleep(Duration::from_millis(40));
                        continue;
                    }

                    let tick_start = Instant::now();
                    let n = fft_cons.pop_slice(&mut scratch);
                    if n > 0 {
                        analyzer.push_samples(&scratch[..n]);
                    }
                    let event = analyzer.compute();
                    let _ = app_fft.emit_to("main", "audio://fft", event);

                    let elapsed = tick_start.elapsed();
                    if elapsed < frame_interval {
                        std::thread::sleep(frame_interval - elapsed);
                    }
                }
            })
            .expect("failed to spawn FFT thread");
    }

    let mut generation: u64 = 0;
    let mut current_handle: Option<ActivePlaybackHandle> = None;
    let mut preamp_db: f32 = 0.0;
    let mut last_state_emit = Instant::now();
    let mut pending_seeks: Vec<(Instant, SeekReply)> = Vec::new();
    let active_gen = Arc::new(AtomicU64::new(0));
    let detected_duration: Arc<Mutex<DetectedDuration>> =
        Arc::new(Mutex::new(DetectedDuration::default()));
    let decoder_error: Arc<Mutex<Option<(u64, IpcError)>>> = Arc::new(Mutex::new(None));
    let stream_http_client = reqwest::Client::builder()
        .redirect(reqwest::redirect::Policy::none())
        .connect_timeout(Duration::from_secs(15))
        .read_timeout(STREAM_READ_IDLE_TIMEOUT)
        .pool_idle_timeout(Duration::from_secs(90))
        .user_agent(format!("FlareTune-Desktop/{}", env!("CARGO_PKG_VERSION")))
        .build()
        .expect("failed to build audio stream HTTP client");

    let emit_state = |snap: &Arc<RwLock<AudioStateEvent>>, app: &AppHandle, native: &NativeState| {
        let mut s = snap.write();
        s.timestamp_ms = now_epoch_ms();
        let cloned = s.clone();
        drop(s);
        let _ = app.emit("audio://state", &cloned);
        native.update_playback_state(app, cloned.status, cloned.position_sec, cloned.duration_sec);
    };

    loop {
        // Watchdog: rebuild the output stream after device errors (sleep/resume, unplugged
        // headphones) or when the system default output device changes (Bluetooth, dock).
        let stream_error = stream_failed_flag.swap(false, Ordering::AcqRel);
        let mut device_changed = false;
        if last_device_check.elapsed() >= Duration::from_millis(1500) {
            last_device_check = std::time::Instant::now();
            let sig = current_output_signature();
            if sig != output_device_sig {
                output_device_sig = sig;
                device_changed = true;
            }
        }
        let retry_due = output_stream.is_none()
            && output_retry_at.map(|at| Instant::now() >= at).unwrap_or(true);
        if stream_error || device_changed || retry_due {
            if output_stream.is_some() {
                drop(output_stream.take());
            }
            let was_output_error = output_error_active;
            match build_cpal_output(
                Arc::clone(&mixer),
                Arc::clone(&active_finished_flag),
                Arc::clone(&stream_failed_flag),
            ) {
                Ok(stream) => {
                    output_stream = Some(stream);
                    output_retry_at = None;
                    output_error_active = false;
                    eprintln!(
                        "[flaretune] audio output stream ready ({})",
                        if device_changed {
                            "device changed"
                        } else if stream_error {
                            "stream error recovered"
                        } else {
                            "retry"
                        }
                    );
                    if was_output_error {
                        let (has_active, paused) = {
                            let m = mixer.lock();
                            (m.active.is_some(), m.paused)
                        };
                        let mut recovered = false;
                        {
                            let mut s = snapshot.write();
                            if matches!(s.status, PlaybackStatus::Error)
                                && s.error.as_ref().map(|e| e.code.as_str())
                                    == Some(AUDIO_OUTPUT_UNAVAILABLE_CODE)
                            {
                                s.error = None;
                                s.status = if has_active {
                                    if paused {
                                        PlaybackStatus::Paused
                                    } else {
                                        PlaybackStatus::Playing
                                    }
                                } else {
                                    PlaybackStatus::Idle
                                };
                                recovered = true;
                            }
                        }
                        if recovered {
                            let is_playing =
                                matches!(snapshot.read().status, PlaybackStatus::Playing);
                            fft_playing_flag.store(is_playing, Ordering::Release);
                            emit_state(&snapshot, &app, &native);
                        }
                    }
                }
                Err(err) => {
                    output_stream = None;
                    output_retry_at = Some(Instant::now() + OUTPUT_RETRY_INTERVAL);
                    let current_status = snapshot.read().status;
                    let is_output_error = matches!(current_status, PlaybackStatus::Error)
                        && snapshot.read().error.as_ref().map(|e| e.code.as_str())
                            == Some(AUDIO_OUTPUT_UNAVAILABLE_CODE);
                    if is_output_error {
                        output_error_active = true;
                    } else if matches!(
                        current_status,
                        PlaybackStatus::Loading | PlaybackStatus::Playing
                    ) {
                        {
                            let mut s = snapshot.write();
                            s.status = PlaybackStatus::Error;
                            s.error = Some(IpcError::new(
                                AUDIO_OUTPUT_UNAVAILABLE_CODE,
                                format!("Audio output device unavailable: {err}"),
                            ));
                        }
                        output_error_active = true;
                        fft_playing_flag.store(false, Ordering::Release);
                        eprintln!("[flaretune] audio output unavailable: {err}");
                        emit_state(&snapshot, &app, &native);
                    } else {
                        output_error_active = false;
                        if !matches!(current_status, PlaybackStatus::Idle) {
                            eprintln!("[flaretune] audio output unavailable: {err}");
                        }
                    }
                }
            }
        }

        // Wait for a command directly on std::sync::mpsc (never blocks on Tokio runtime)
        let is_active_playback = matches!(
            snapshot.read().status,
            PlaybackStatus::Playing | PlaybackStatus::Loading
        );
        let wait_dur = if is_active_playback {
            Duration::from_millis(50)
        } else {
            Duration::from_millis(500)
        };
        let first_cmd = match cmd_rx.recv_timeout(wait_dur) {
            Ok(cmd) => Some(cmd),
            Err(std::sync::mpsc::RecvTimeoutError::Timeout) => None,
            Err(std::sync::mpsc::RecvTimeoutError::Disconnected) => break,
        };

        let mut pending_cmd = first_cmd;
        while let Some(cmd) = pending_cmd.take().or_else(|| cmd_rx.try_recv().ok()) {
            match cmd {
                EngineCommand::Play {
                    track,
                    quality,
                    start_position_sec,
                } => {
                    settle_pending_seeks(
                        &mut pending_seeks,
                        Err(IpcError::new(
                            "SEEK_CANCELLED",
                            "Track changed before seek completed",
                        )),
                    );
                    generation += 1;
                    let this_gen = generation;
                    active_gen.store(this_gen, Ordering::Release);
                    active_finished_flag.store(false, Ordering::Release);
                    *decoder_error.lock() = None;
                    output_error_active = false;
                    if output_stream.is_none() {
                        output_retry_at = Some(Instant::now());
                    }

                    let crossfade_ms = snapshot.read().crossfade_ms;
                    let rg_enabled = snapshot.read().replay_gain_enabled;
                    let (gain_linear, applied_gain_db) = compute_replay_gain(
                        track.track_gain_db,
                        track.track_peak,
                        preamp_db,
                        rg_enabled,
                    );

                    // Cancel previous download/decode cleanly
                    if let Some(prev) = current_handle.take() {
                        prev.cancel.store(true, Ordering::Release);
                        if let Some(ref sb) = prev.stream_buf {
                            // Do not poison a completed mem-cached buffer with `cancelled = true`
                            if !sb.is_complete_ok() {
                                sb.cancel();
                            }
                        }
                    }

                    // Move currently playing slot to fading_out if crossfade is enabled
                    let fade_frames =
                        ((crossfade_ms as u64) * (OUTPUT_SAMPLE_RATE as u64)) / 1000;
                    {
                        let mut m = mixer.lock();
                        if fade_frames > 0 && !m.paused {
                            if let Some(mut old_slot) = m.active.take() {
                                old_slot.fade_pos = 0;
                                old_slot.fade_total = fade_frames;
                                old_slot.fade_in = false;
                                m.fading_out = Some(old_slot);
                            }
                        } else {
                            m.active = None;
                            m.fading_out = None;
                        }
                        m.paused = false;
                    }

                    let initial_dur = track
                        .duration
                        .filter(|d| d.is_finite() && *d > 0.0)
                        .unwrap_or(0.0);
                    *detected_duration.lock() = DetectedDuration {
                        generation: this_gen,
                        bits: initial_dur.to_bits(),
                    };

                    {
                        let mut s = snapshot.write();
                        s.status = PlaybackStatus::Loading;
                        s.track = Some(track.clone());
                        s.position_sec = start_position_sec.max(0.0);
                        s.duration_sec = initial_dur;
                        s.buffered_sec = 0.0;
                        s.quality = quality;
                        s.applied_gain_db = applied_gain_db;
                        s.error = None;
                    }
                    native.update_smtc_metadata(&app, Some(&track), None);
                    if let Some(cover_url) = track.cover_url.clone().filter(|u| !u.trim().is_empty())
                    {
                        let app_for_cover = app.clone();
                        let api_for_cover = api.clone();
                        let native_for_cover = Arc::clone(&native);
                        let track_for_cover = track.clone();
                        tauri::async_runtime::spawn(async move {
                            if let Some((content_type, bytes)) =
                                api_for_cover.fetch_cover_bytes(&cover_url).await
                            {
                                native_for_cover.update_smtc_cover_if_current(
                                    &app_for_cover,
                                    &track_for_cover,
                                    &content_type,
                                    &bytes,
                                );
                            }
                        });
                    }
                    fft_playing_flag.store(false, Ordering::Release);
                    emit_state(&snapshot, &app, &native);

                    // Prepare ringbuffer for the new track
                    let rb_capacity = (OUTPUT_SAMPLE_RATE as usize) * 2 * TRACK_RING_SECONDS;
                    let rb = HeapRb::<f32>::new(rb_capacity);
                    let (prod, cons) = rb.split();

                    let cancel = Arc::new(AtomicBool::new(false));
                    let eof_reached = Arc::new(AtomicBool::new(false));
                    let played_frames = Arc::new(AtomicU64::new(0));
                    let base_position_sec = Arc::new(Mutex::new(start_position_sec.max(0.0)));
                    let (seek_tx, seek_rx) = std::sync::mpsc::channel::<f64>();
                    let (seek_result_tx, seek_result_rx) =
                        std::sync::mpsc::channel::<SeekOutcome>();
                    let (seek_ack_tx, seek_ack_rx) = std::sync::mpsc::channel::<()>();

                    {
                        let mut m = mixer.lock();
                        let should_fade_in = fade_frames > 0 && m.fading_out.is_some();
                        m.active = Some(TrackSlot {
                            cons,
                            gain: gain_linear,
                            fade_pos: 0,
                            fade_total: if should_fade_in { fade_frames } else { 0 },
                            fade_in: should_fade_in,
                            eof_reached: Arc::clone(&eof_reached),
                            played_frames: Arc::clone(&played_frames),
                            generation: this_gen,
                        });
                    }

                    let session_snap = api.snapshot_session();
                    let cache_scope = session_snap
                        .account_id
                        .as_deref()
                        .or(session_snap.base_url.as_deref())
                        .unwrap_or("default");
                    let cache_key = build_audio_cache_key(
                        cache_scope,
                        &track.id,
                        &track.recording_version,
                        quality,
                    );
                    let allow_disk_cache = track.capabilities.cacheable;

                    // Fast path 1: Local disk LRU cache HIT (strictly for `capabilities.cacheable == true`)
                    let disk_hit = if allow_disk_cache {
                        cache.lookup(&cache_key).and_then(|hit| {
                            std::fs::File::open(&hit.path).ok().map(|file| (file, hit))
                        })
                    } else {
                        None
                    };

                    if let Some((file, hit)) = disk_hit {
                        current_handle = Some(ActivePlaybackHandle {
                            generation: this_gen,
                            cancel: Arc::clone(&cancel),
                            seek_tx,
                            seek_result_rx,
                            seek_ack_tx,
                            stream_buf: None,
                            played_frames: Arc::clone(&played_frames),
                            base_position_sec: Arc::clone(&base_position_sec),
                        });

                        let hint = build_symphonia_hint(
                            hit.content_type.as_deref(),
                            track.mime_type.as_deref(),
                            &track.media_url,
                        );
                        let dec_active_gen = Arc::clone(&active_gen);
                        let dec_cancel = Arc::clone(&cancel);
                        let dec_eof = Arc::clone(&eof_reached);
                        let dec_err = Arc::clone(&decoder_error);
                        let dec_played = Arc::clone(&played_frames);
                        let dec_base_pos = Arc::clone(&base_position_sec);
                        let dec_dur_bits = Arc::clone(&detected_duration);
                        let dec_snap = Arc::clone(&snapshot);
                        let dec_fft_playing = Arc::clone(&fft_playing_flag);
                        let dec_app = app.clone();
                        let dec_native = Arc::clone(&native);

                        if std::thread::Builder::new()
                            .name(format!("flaretune-dec-cache-{this_gen}"))
                            .spawn(move || {
                                run_decoder_thread(
                                    this_gen,
                                    dec_active_gen,
                                    Box::new(file),
                                    None,
                                    hint,
                                    OUTPUT_SAMPLE_RATE,
                                    start_position_sec,
                                    prod,
                                    seek_rx,
                                    seek_result_tx.clone(),
                                    seek_ack_rx,
                                    dec_cancel,
                                    dec_eof,
                                    dec_err,
                                    dec_played,
                                    dec_base_pos,
                                    dec_dur_bits,
                                    dec_snap,
                                    dec_fft_playing,
                                    dec_app,
                                    dec_native,
                                );
                            })
                            .is_err()
                        {
                            *decoder_error.lock() = Some((
                                this_gen,
                                IpcError::new(
                                    "AUDIO_DECODE_ERROR",
                                    "Failed to spawn cached audio decoder thread",
                                ),
                            ));
                            eof_reached.store(true, Ordering::Release);
                        }
                        continue;
                    }

                    // Fast path 2: In-memory replay cache HIT for non-cacheable external tracks
                    // (supports instant single-track loop / replay / seek without writing to disk)
                    let mem_hit = if !allow_disk_cache {
                        last_mem_cache
                            .lock()
                            .as_ref()
                            .filter(|c| c.key == cache_key && c.stream_buf.is_complete_ok())
                            .cloned()
                    } else {
                        None
                    };

                    if let Some(mem_cached) = mem_hit {
                        current_handle = Some(ActivePlaybackHandle {
                            generation: this_gen,
                            cancel: Arc::clone(&cancel),
                            seek_tx,
                            seek_result_rx,
                            seek_ack_tx: seek_ack_tx.clone(),
                            stream_buf: Some(Arc::clone(&mem_cached.stream_buf)),
                            played_frames: Arc::clone(&played_frames),
                            base_position_sec: Arc::clone(&base_position_sec),
                        });

                        let hint = build_symphonia_hint(
                            mem_cached.content_type.as_deref(),
                            track.mime_type.as_deref(),
                            &mem_cached.final_url,
                        );
                        let dec_active_gen = Arc::clone(&active_gen);
                        let dec_cancel = Arc::clone(&cancel);
                        let dec_eof = Arc::clone(&eof_reached);
                        let dec_err = Arc::clone(&decoder_error);
                        let dec_played = Arc::clone(&played_frames);
                        let dec_base_pos = Arc::clone(&base_position_sec);
                        let dec_dur_bits = Arc::clone(&detected_duration);
                        let dec_snap = Arc::clone(&snapshot);
                        let dec_fft_playing = Arc::clone(&fft_playing_flag);
                        let dec_app = app.clone();
                        let dec_native = Arc::clone(&native);
                        let source = HttpMediaSource::new(Arc::clone(&mem_cached.stream_buf));

                        if std::thread::Builder::new()
                            .name(format!("flaretune-dec-mem-{this_gen}"))
                            .spawn(move || {
                                run_decoder_thread(
                                    this_gen,
                                    dec_active_gen,
                                    Box::new(source),
                                    Some(mem_cached.stream_buf),
                                    hint,
                                    OUTPUT_SAMPLE_RATE,
                                    start_position_sec,
                                    prod,
                                    seek_rx,
                                    seek_result_tx.clone(),
                                    seek_ack_rx,
                                    dec_cancel,
                                    dec_eof,
                                    dec_err,
                                    dec_played,
                                    dec_base_pos,
                                    dec_dur_bits,
                                    dec_snap,
                                    dec_fft_playing,
                                    dec_app,
                                    dec_native,
                                );
                            })
                            .is_err()
                        {
                            *decoder_error.lock() = Some((
                                this_gen,
                                IpcError::new(
                                    "AUDIO_DECODE_ERROR",
                                    "Failed to spawn memory-cached audio decoder thread",
                                ),
                            ));
                            eof_reached.store(true, Ordering::Release);
                        }
                        continue;
                    }

                    // Streaming path (Cache MISS): progressive HTTP download + Symphonia decode
                    let stream_buf = StreamBuffer::new(track.file_size);
                    current_handle = Some(ActivePlaybackHandle {
                        generation: this_gen,
                        cancel: Arc::clone(&cancel),
                        seek_tx,
                        seek_result_rx,
                        seek_ack_tx,
                        stream_buf: Some(Arc::clone(&stream_buf)),
                        played_frames: Arc::clone(&played_frames),
                        base_position_sec: Arc::clone(&base_position_sec),
                    });

                    // Build authenticated stream URL with ?quality= (and &codec=aac for YouTube)
                    let stream_url_and_headers = build_track_stream_request(&api, &track, quality);
                    match stream_url_and_headers {
                        Err(err) => {
                            *decoder_error.lock() = Some((this_gen, err));
                            eof_reached.store(true, Ordering::Release);
                        }
                        Ok((url, headers)) => {
                            let client = stream_http_client.clone();
                            let dl_buf = Arc::clone(&stream_buf);
                            let dl_cancel = Arc::clone(&cancel);
                            let dl_eof = Arc::clone(&eof_reached);
                            let dl_err = Arc::clone(&decoder_error);
                            let dec_played = Arc::clone(&played_frames);
                            let dec_base_pos = Arc::clone(&base_position_sec);
                            let dec_dur_bits = Arc::clone(&detected_duration);
                            let dec_snap = Arc::clone(&snapshot);
                            let dec_fft_playing = Arc::clone(&fft_playing_flag);
                            let dec_app = app.clone();
                            let dec_native = Arc::clone(&native);
                            let dec_active_gen = Arc::clone(&active_gen);
                            let track_mime_hint = track.mime_type.clone();
                            let track_id_for_cache = track.id.clone();
                            let cache_for_dl = Arc::clone(&cache);
                            let mem_cache_for_dl = Arc::clone(&last_mem_cache);
                            let dec_seek_result_tx = seek_result_tx.clone();

                            rt.spawn(async move {
                                let (resp, final_url) =
                                    match send_audio_stream_request(&client, &url, headers).await {
                                        Ok(pair) => pair,
                                        Err(err) => {
                                            if !dl_cancel.load(Ordering::Relaxed) {
                                                let msg = err.message.clone();
                                                record_decoder_error(
                                                    &dl_err,
                                                    &dec_active_gen,
                                                    this_gen,
                                                    &dl_cancel,
                                                    err,
                                                );
                                                dl_buf.fail(msg);
                                            }
                                            dl_eof.store(true, Ordering::Release);
                                            return;
                                        }
                                    };

                                if dl_cancel.load(Ordering::Relaxed)
                                    || dec_active_gen.load(Ordering::Acquire) != this_gen
                                {
                                    dl_eof.store(true, Ordering::Release);
                                    return;
                                }

                                if !resp.status().is_success() {
                                    let status = resp.status().as_u16();
                                    let body_text = tokio::time::timeout(
                                        STREAM_RESPONSE_TIMEOUT,
                                        resp.text(),
                                    )
                                    .await
                                    .ok()
                                    .and_then(|r| r.ok())
                                    .unwrap_or_default();
                                    let err = parse_stream_http_error(status, &body_text);
                                    let msg = err.message.clone();
                                    record_decoder_error(
                                        &dl_err,
                                        &dec_active_gen,
                                        this_gen,
                                        &dl_cancel,
                                        err,
                                    );
                                    dl_buf.fail(msg);
                                    dl_eof.store(true, Ordering::Release);
                                    return;
                                }

                                let response_content_type = resp
                                    .headers()
                                    .get(CONTENT_TYPE)
                                    .and_then(|v| v.to_str().ok())
                                    .map(|s| s.to_string());

                                let resolved_len = resp.content_length().or_else(|| {
                                    resp.headers()
                                        .get(CONTENT_RANGE)
                                        .and_then(|v| v.to_str().ok())
                                        .and_then(parse_content_range_total)
                                });
                                dl_buf.set_total_len(resolved_len);

                                let hint = build_symphonia_hint(
                                    response_content_type.as_deref(),
                                    track_mime_hint.as_deref(),
                                    &final_url,
                                );

                                // Spawn Symphonia decoder thread now that headers & Hint are ready
                                let dec_buf = Arc::clone(&dl_buf);
                                let dec_cancel = Arc::clone(&dl_cancel);
                                let dec_eof = Arc::clone(&dl_eof);
                                let dec_err = Arc::clone(&dl_err);
                                let dec_thread_gen = Arc::clone(&dec_active_gen);
                                if std::thread::Builder::new()
                                    .name(format!("flaretune-dec-{this_gen}"))
                                    .spawn(move || {
                                        let source = HttpMediaSource::new(Arc::clone(&dec_buf));
                                        run_decoder_thread(
                                            this_gen,
                                            dec_thread_gen,
                                            Box::new(source),
                                            Some(dec_buf),
                                            hint,
                                            OUTPUT_SAMPLE_RATE,
                                            start_position_sec,
                                            prod,
                                            seek_rx,
                                            dec_seek_result_tx,
                                            seek_ack_rx,
                                            dec_cancel,
                                            dec_eof,
                                            dec_err,
                                            dec_played,
                                            dec_base_pos,
                                            dec_dur_bits,
                                            dec_snap,
                                            dec_fft_playing,
                                            dec_app,
                                            dec_native,
                                        );
                                    })
                                    .is_err()
                                {
                                    record_decoder_error(
                                        &dl_err,
                                        &dec_active_gen,
                                        this_gen,
                                        &dl_cancel,
                                        IpcError::new(
                                            "AUDIO_DECODE_ERROR",
                                            "Failed to spawn audio decoder thread",
                                        ),
                                    );
                                    dl_eof.store(true, Ordering::Release);
                                    return;
                                }

                                // Optional atomic `.part` tee writer for cacheable local tracks
                                let part_path = if allow_disk_cache {
                                    Some(cache_for_dl.part_path(&cache_key, this_gen))
                                } else {
                                    None
                                };
                                let mut part_file = match part_path.as_ref() {
                                    Some(p) => tokio::fs::File::create(p).await.ok(),
                                    None => None,
                                };
                                let mut part_write_ok = part_file.is_some();
                                let mut received_bytes: u64 = 0;

                                let mut byte_stream = resp.bytes_stream();
                                loop {
                                    if dl_cancel.load(Ordering::Relaxed) {
                                        drop(part_file);
                                        if let Some(ref p) = part_path {
                                            cache_for_dl.abort_part(p);
                                        }
                                        return;
                                    }
                                    let next_chunk = match tokio::time::timeout(
                                        STREAM_READ_IDLE_TIMEOUT,
                                        byte_stream.next(),
                                    )
                                    .await
                                    {
                                        Ok(chunk) => chunk,
                                        Err(_) => {
                                            drop(part_file);
                                            if let Some(ref p) = part_path {
                                                cache_for_dl.abort_part(p);
                                            }
                                            if dl_cancel.load(Ordering::Relaxed)
                                                || dec_active_gen.load(Ordering::Acquire) != this_gen
                                            {
                                                return;
                                            }
                                            let msg = format!(
                                                "Audio stream timed out: no data received for {}s",
                                                STREAM_READ_IDLE_TIMEOUT.as_secs()
                                            );
                                            record_decoder_error(
                                                &dl_err,
                                                &dec_active_gen,
                                                this_gen,
                                                &dl_cancel,
                                                IpcError::new("NETWORK_ERROR", msg.clone()),
                                            );
                                            dl_buf.fail(msg);
                                            dl_eof.store(true, Ordering::Release);
                                            return;
                                        }
                                    };
                                    let Some(chunk_res) = next_chunk else {
                                        break;
                                    };
                                    match chunk_res {
                                        Ok(bytes) => {
                                            received_bytes =
                                                received_bytes.saturating_add(bytes.len() as u64);
                                            if part_write_ok {
                                                if let Some(ref mut f) = part_file {
                                                    if f.write_all(&bytes).await.is_err() {
                                                        part_write_ok = false;
                                                    }
                                                }
                                            }
                                            if !dl_buf.push_chunk(&bytes) {
                                                drop(part_file);
                                                if let Some(ref p) = part_path {
                                                    cache_for_dl.abort_part(p);
                                                }
                                                return;
                                            }
                                        }
                                        Err(e) => {
                                            drop(part_file);
                                            if let Some(ref p) = part_path {
                                                cache_for_dl.abort_part(p);
                                            }
                                            let msg = format!("Stream interrupted: {e}");
                                            record_decoder_error(
                                                &dl_err,
                                                &dec_active_gen,
                                                this_gen,
                                                &dl_cancel,
                                                IpcError::new("NETWORK_ERROR", msg.clone()),
                                            );
                                            dl_buf.fail(msg);
                                            dl_eof.store(true, Ordering::Release);
                                            return;
                                        }
                                    }
                                }
                                dl_buf.finish();

                                // Commit disk cache atomically on complete, verified download
                                if let Some(ref p) = part_path {
                                    let len_matches = resolved_len
                                        .map(|expected| received_bytes == expected)
                                        .unwrap_or(received_bytes > 0);
                                    if part_write_ok && len_matches {
                                        if let Some(mut f) = part_file.take() {
                                            let _ = f.flush().await;
                                            drop(f);
                                        }
                                        let _ = cache_for_dl.commit_part(
                                            cache_key,
                                            p,
                                            track_id_for_cache,
                                            quality,
                                            response_content_type,
                                            received_bytes,
                                        );
                                    } else {
                                        drop(part_file);
                                        cache_for_dl.abort_part(p);
                                    }
                                } else if dl_buf.is_complete_ok() {
                                    // Non-cacheable external track: retain only the current track in RAM
                                    *mem_cache_for_dl.lock() = Some(MemCachedTrack {
                                        key: cache_key,
                                        stream_buf: Arc::clone(&dl_buf),
                                        content_type: response_content_type,
                                        final_url,
                                    });
                                }
                            });
                        }
                    }
                }
                EngineCommand::Pause => {
                    mixer.lock().paused = true;
                    fft_playing_flag.store(false, Ordering::Release);
                    {
                        let mut s = snapshot.write();
                        if matches!(s.status, PlaybackStatus::Playing | PlaybackStatus::Loading) {
                            s.status = PlaybackStatus::Paused;
                        }
                    }
                    emit_state(&snapshot, &app, &native);
                }
                EngineCommand::Resume => {
                    let has_track = snapshot.read().track.is_some();
                    if has_track {
                        mixer.lock().paused = false;
                        {
                            let mut s = snapshot.write();
                            if s.status == PlaybackStatus::Paused {
                                s.status = PlaybackStatus::Playing;
                                fft_playing_flag.store(true, Ordering::Release);
                            }
                        }
                        emit_state(&snapshot, &app, &native);
                    }
                }
                EngineCommand::Seek {
                    position_sec,
                    reply,
                } => {
                    let target = match validate_seek_position(position_sec) {
                        Ok(target) => target,
                        Err(err) => {
                            let _ = reply.send(Err(err));
                            continue;
                        }
                    };
                    // Do NOT touch the ringbuffer here: the decoder thread performs
                    // `format.seek` first and only on success does the engine flush stale
                    // pre-seek samples (see the SeekOutcome handling below).
                    let mut reply_slot = Some(reply);
                    if let Some(ref handle) = current_handle {
                        if handle.generation == generation {
                            let has_active_slot = {
                                let m = mixer.lock();
                                m.active
                                    .as_ref()
                                    .map(|s| s.generation == generation)
                                    .unwrap_or(false)
                            };
                            if has_active_slot && handle.seek_tx.send(target).is_ok() {
                                if let Some(tx) = reply_slot.take() {
                                    pending_seeks.push((Instant::now() + SEEK_REPLY_TIMEOUT, tx));
                                }
                            }
                        }
                    }
                    if let Some(reply) = reply_slot {
                        let _ = reply.send(Err(IpcError::new(
                            "SEEK_UNAVAILABLE",
                            "No active audio track available to seek",
                        )));
                    }
                }
                EngineCommand::SetVolume(vol) => {
                    let clamped = vol.clamp(0.0, 1.0);
                    mixer.lock().target_volume = clamped;
                    snapshot.write().volume = clamped;
                    let updated = {
                        let mut p = prefs.write();
                        p.volume = clamped;
                        p.muted = clamped == 0.0;
                        p.clone()
                    };
                    persist_audio_prefs(&prefs_file, &updated);
                    emit_state(&snapshot, &app, &native);
                }
                EngineCommand::SetCrossfade(ms) => {
                    let clamped = ms.min(MAX_CROSSFADE_MS);
                    snapshot.write().crossfade_ms = clamped;
                    let updated = {
                        let mut p = prefs.write();
                        p.crossfade_ms = clamped;
                        p.clone()
                    };
                    persist_audio_prefs(&prefs_file, &updated);
                    emit_state(&snapshot, &app, &native);
                }
                EngineCommand::SetReplayGain { enabled, preamp_db: p } => {
                    preamp_db = p.clamp(-24.0, 24.0);
                    let (gain_lin, applied_db) = {
                        let s = snapshot.read();
                        let (tg, tp) = s
                            .track
                            .as_ref()
                            .map(|t| (t.track_gain_db, t.track_peak))
                            .unwrap_or((None, None));
                        compute_replay_gain(tg, tp, preamp_db, enabled)
                    };
                    if let Some(slot) = mixer.lock().active.as_mut() {
                        slot.gain = gain_lin;
                    }
                    {
                        let mut s = snapshot.write();
                        s.replay_gain_enabled = enabled;
                        s.applied_gain_db = applied_db;
                    }
                    let updated = {
                        let mut pr = prefs.write();
                        pr.replay_gain_enabled = enabled;
                        pr.clone()
                    };
                    persist_audio_prefs(&prefs_file, &updated);
                    emit_state(&snapshot, &app, &native);
                }
                EngineCommand::SetQuality(q) => {
                    snapshot.write().quality = q;
                    let updated = {
                        let mut p = prefs.write();
                        p.quality = q;
                        p.clone()
                    };
                    persist_audio_prefs(&prefs_file, &updated);
                    emit_state(&snapshot, &app, &native);
                }
                EngineCommand::SetFftEnabled(enabled) => {
                    fft_enabled.store(enabled, Ordering::Release);
                }
            }
        }

        // Apply seek confirmations from the decoder thread; rejected seeks keep the
        // untouched ringbuffer and counters and report an error to the IPC caller.
        let mut seek_position_update: Option<f64> = None;
        if let Some(ref handle) = current_handle {
            if handle.generation == generation {
                loop {
                    match handle.seek_result_rx.try_recv() {
                        Ok(outcome) => {
                            if outcome.generation != generation {
                                continue;
                            }
                            if outcome.applied {
                                let target = outcome.target_sec.max(0.0);
                                // The decoder thread is parked on `seek_ack_rx` after sending
                                // this outcome, so it cannot push post-seek samples yet.
                                // Holding `mixer` blocks the CPAL callback from popping or
                                // incrementing `played_frames` while we drop all pre-seek
                                // samples and reset position counters atomically together.
                                {
                                    let mut m = mixer.lock();
                                    if let Some(slot) = m.active.as_mut() {
                                        if slot.generation == generation {
                                            let avail = slot.cons.occupied_len();
                                            if avail > 0 {
                                                slot.cons.skip(avail);
                                            }
                                        }
                                    }
                                    handle.played_frames.store(0, Ordering::Relaxed);
                                    *handle.base_position_sec.lock() = target;
                                }
                                seek_position_update = Some(target);
                                let _ = handle.seek_ack_tx.send(());
                                settle_pending_seeks(&mut pending_seeks, Ok(()));
                            } else {
                                let frames = handle.played_frames.load(Ordering::Relaxed);
                                let base = *handle.base_position_sec.lock();
                                let pos = compute_position_sec(base, frames);
                                eprintln!(
                                    "[flaretune-audio] seek to {:.2}s rejected; keeping {:.2}s",
                                    outcome.target_sec, pos
                                );
                                seek_position_update = Some(pos);
                                settle_pending_seeks(
                                    &mut pending_seeks,
                                    Err(seek_error_from_outcome(&outcome)),
                                );
                            }
                        }
                        Err(std::sync::mpsc::TryRecvError::Empty) => break,
                        Err(std::sync::mpsc::TryRecvError::Disconnected) => {
                            settle_pending_seeks(
                                &mut pending_seeks,
                                Err(IpcError::new(
                                    "SEEK_FAILED",
                                    "Audio decoder stopped before seek completed",
                                )),
                            );
                            break;
                        }
                    }
                }
            }
        }
        if !pending_seeks.is_empty() {
            expire_pending_seeks(&mut pending_seeks, Instant::now());
        }
        if let Some(pos) = seek_position_update {
            snapshot.write().position_sec = pos;
            emit_state(&snapshot, &app, &native);
        }

        // Check for decoder errors on current generation
        let maybe_err = take_decoder_error(&decoder_error, generation);
        if let Some(err) = maybe_err {
            eprintln!("[flaretune-audio] playback error ({}): {}", err.code, err.message);
            fft_playing_flag.store(false, Ordering::Release);
            {
                let mut s = snapshot.write();
                s.status = PlaybackStatus::Error;
                s.error = Some(err);
            }
            emit_state(&snapshot, &app, &native);
        }

        // Check if active track finished playing
        if active_finished_flag.swap(false, Ordering::AcqRel) {
            let should_end = {
                let m = mixer.lock();
                m.active
                    .as_ref()
                    .map(|s| s.generation == generation && s.eof_reached.load(Ordering::Acquire))
                    .unwrap_or(false)
            };
            if should_end {
                fft_playing_flag.store(false, Ordering::Release);
                mixer.lock().active = None;
                {
                    let mut s = snapshot.write();
                    if s.status == PlaybackStatus::Playing || s.status == PlaybackStatus::Loading {
                        s.status = PlaybackStatus::Ended;
                        if s.duration_sec > 0.0 {
                            s.position_sec = s.duration_sec;
                        }
                    }
                }
                emit_state(&snapshot, &app, &native);
            }
        }

        // Periodic ~500ms progress update while playing or loading (frontends interpolate at 60fps locally)
        if last_state_emit.elapsed() >= Duration::from_millis(500) {
            let status = snapshot.read().status;
            if matches!(status, PlaybackStatus::Playing | PlaybackStatus::Loading) {
                if let Some(ref handle) = current_handle {
                    if handle.generation == generation {
                        let frames = handle.played_frames.load(Ordering::Relaxed);
                        let base = *handle.base_position_sec.lock();
                        let pos = compute_position_sec(base, frames);
                        let dur = duration_for_generation(&detected_duration, generation);
                        let buffered = match &handle.stream_buf {
                            Some(sb) => {
                                let (downloaded, total) = sb.progress();
                                match (total, dur > 0.0) {
                                    (Some(t), true) if t > 0 => {
                                        ((downloaded as f64 / t as f64) * dur).clamp(0.0, dur)
                                    }
                                    _ => pos,
                                }
                            }
                            None => if dur > 0.0 { dur } else { pos },
                        };
                        {
                            let mut s = snapshot.write();
                            s.position_sec = if dur > 0.0 { pos.min(dur) } else { pos };
                            if dur > 0.0 {
                                s.duration_sec = dur;
                            }
                            s.buffered_sec = buffered;
                        }
                        emit_state(&snapshot, &app, &native);
                    }
                }
                last_state_emit = Instant::now();
            }
        }
    }
}

const MAX_STREAM_REDIRECTS: usize = 5;

fn is_youtube_track(track: &UnifiedTrack, path: &str) -> bool {
    track.source.eq_ignore_ascii_case("youtube")
        || track.id.starts_with("trk_youtube_")
        || path.contains("/trk_youtube_")
}

fn build_track_stream_url(
    base_url: &str,
    track: &UnifiedTrack,
    quality: AudioQuality,
) -> Result<String, IpcError> {
    let raw_media = if track.media_url.trim().is_empty() {
        format!("/media/tracks/{}", track.id)
    } else {
        track.media_url.trim().to_string()
    };

    let full_base = if raw_media.starts_with("http://") || raw_media.starts_with("https://") {
        raw_media
    } else if raw_media.starts_with('/') {
        format!("{base_url}{raw_media}")
    } else {
        format!("{base_url}/{raw_media}")
    };

    let mut parsed = reqwest::Url::parse(&full_base)
        .map_err(|e| IpcError::new("INVALID_REQUEST", format!("Invalid track stream URL: {e}")))?;

    let has_quality = parsed.query_pairs().any(|(k, _)| k == "quality");
    let has_codec = parsed.query_pairs().any(|(k, _)| k == "codec");
    let is_youtube = is_youtube_track(track, parsed.path());

    {
        let mut pairs = parsed.query_pairs_mut();
        if !has_quality {
            pairs.append_pair("quality", quality.as_query_str());
        }
        // Symphonia 0.5 does not include an Opus decoder; request AAC (audio/mp4)
        // from FlareTune's YouTube media proxy so Symphonia decodes it natively.
        if is_youtube && !has_codec {
            pairs.append_pair("codec", "aac");
        }
    }

    Ok(parsed.into())
}

fn build_track_stream_request(
    api: &ApiState,
    track: &UnifiedTrack,
    quality: AudioQuality,
) -> Result<(String, HeaderMap), IpcError> {
    let (base_url, headers) = api.build_media_headers()?;
    let url = build_track_stream_url(&base_url, track, quality)?;
    // `track.media_url` may be an absolute URL pointing at a third-party host (or a
    // tampered catalog entry). The session cookie must never leave the instance origin.
    let base_origin = reqwest::Url::parse(&base_url)
        .map_err(|e| IpcError::new("INVALID_REQUEST", format!("Invalid instance URL: {e}")))?;
    let target = reqwest::Url::parse(&url)
        .map_err(|e| IpcError::new("INVALID_REQUEST", format!("Invalid track stream URL: {e}")))?;
    let headers = if is_same_origin(&base_origin, &target) {
        headers
    } else {
        strip_cross_origin_headers(&headers)
    };
    Ok((url, headers))
}

fn is_same_origin(a: &reqwest::Url, b: &reqwest::Url) -> bool {
    a.scheme() == b.scheme()
        && a.host_str() == b.host_str()
        && a.port_or_known_default() == b.port_or_known_default()
}

fn strip_cross_origin_headers(headers: &HeaderMap) -> HeaderMap {
    let mut cleaned = HeaderMap::new();
    for (name, value) in headers {
        let lower = name.as_str().to_ascii_lowercase();
        if name == COOKIE
            || lower == "authorization"
            || lower == "x-flaretune-expected-account"
            || lower == "host"
            || lower == "origin"
        {
            continue;
        }
        cleaned.append(name.clone(), value.clone());
    }
    cleaned
}

async fn send_audio_stream_request(
    client: &reqwest::Client,
    initial_url: &str,
    initial_headers: HeaderMap,
) -> Result<(reqwest::Response, String), IpcError> {
    let origin_url = reqwest::Url::parse(initial_url)
        .map_err(|e| IpcError::new("INVALID_REQUEST", format!("Invalid stream URL: {e}")))?;
    let mut current_url = origin_url.clone();
    let mut current_headers = initial_headers;

    for hop in 0..=MAX_STREAM_REDIRECTS {
        let resp = tokio::time::timeout(
            STREAM_RESPONSE_TIMEOUT,
            client
                .get(current_url.clone())
                .headers(current_headers.clone())
                .send(),
        )
        .await
        .map_err(|_| {
            IpcError::new(
                "NETWORK_ERROR",
                format!(
                    "Audio stream request timed out after {}s waiting for response headers",
                    STREAM_RESPONSE_TIMEOUT.as_secs()
                ),
            )
        })?
        .map_err(|e| IpcError::new("NETWORK_ERROR", format!("Audio stream fetch failed: {e}")))?;

        let status = resp.status();
        if matches!(status.as_u16(), 301 | 302 | 303 | 307 | 308) {
            if hop == MAX_STREAM_REDIRECTS {
                return Err(IpcError::with_status(
                    "STREAM_HTTP_ERROR",
                    "Audio stream exceeded redirect limit",
                    status.as_u16(),
                ));
            }
            let Some(loc) = resp.headers().get(LOCATION).and_then(|v| v.to_str().ok()) else {
                return Ok((resp, current_url.into()));
            };
            let next_url = current_url.join(loc).map_err(|e| {
                IpcError::new(
                    "STREAM_HTTP_ERROR",
                    format!("Invalid redirect Location header: {e}"),
                )
            })?;
            if !is_same_origin(&origin_url, &next_url) {
                current_headers = strip_cross_origin_headers(&current_headers);
            }
            current_url = next_url;
            continue;
        }

        return Ok((resp, current_url.into()));
    }

    Err(IpcError::new(
        "STREAM_HTTP_ERROR",
        "Audio stream redirect loop terminated unexpectedly",
    ))
}

fn parse_stream_http_error(status: u16, body: &str) -> IpcError {
    if let Ok(val) = serde_json::from_str::<serde_json::Value>(body) {
        let code = val
            .get("error")
            .and_then(|v| v.as_str())
            .map(|s| s.to_string())
            .unwrap_or_else(|| {
                if status == 401 {
                    "UNAUTHORIZED".to_string()
                } else {
                    "STREAM_HTTP_ERROR".to_string()
                }
            });
        if let Some(msg) = val.get("message").and_then(|v| v.as_str()) {
            if !msg.trim().is_empty() {
                return IpcError::with_status(code, msg.trim(), status);
            }
        }
    }
    let code = if status == 401 {
        "UNAUTHORIZED"
    } else {
        "STREAM_HTTP_ERROR"
    };
    IpcError::with_status(code, format!("Audio stream returned HTTP {status}"), status)
}

fn parse_content_range_total(header_val: &str) -> Option<u64> {
    let (_, total_str) = header_val.trim().rsplit_once('/')?;
    total_str.trim().parse::<u64>().ok()
}

fn normalize_mime_type(raw: &str) -> Option<String> {
    let essence = raw.split(';').next()?.trim().to_ascii_lowercase();
    if essence.is_empty() {
        None
    } else {
        Some(essence)
    }
}

fn mime_to_symphonia_pair(mime: &str) -> Option<(&'static str, &'static str)> {
    match mime {
        "audio/mpeg" | "audio/mp3" => Some(("audio/mpeg", "mp3")),
        "audio/mp4" | "audio/x-m4a" | "audio/m4a" | "video/mp4" => Some(("audio/mp4", "m4a")),
        "audio/aac" | "audio/aacp" | "audio/x-aac" => Some(("audio/aac", "aac")),
        "audio/flac" | "audio/x-flac" => Some(("audio/flac", "flac")),
        "audio/ogg" | "application/ogg" => Some(("audio/ogg", "ogg")),
        "audio/wav" | "audio/x-wav" | "audio/wave" => Some(("audio/wav", "wav")),
        "audio/webm" | "video/webm" => Some(("audio/webm", "webm")),
        "audio/x-matroska" | "video/x-matroska" => Some(("audio/x-matroska", "mka")),
        _ => None,
    }
}

fn extract_audio_ext_from_url(url: &str) -> Option<&'static str> {
    let path = reqwest::Url::parse(url)
        .map(|u| u.path().to_ascii_lowercase())
        .unwrap_or_else(|_| url.split('?').next().unwrap_or(url).to_ascii_lowercase());
    for (suffix, ext) in [
        (".mp3", "mp3"),
        (".flac", "flac"),
        (".m4a", "m4a"),
        (".mp4", "mp4"),
        (".aac", "aac"),
        (".ogg", "ogg"),
        (".wav", "wav"),
        (".webm", "webm"),
        (".mka", "mka"),
    ] {
        if path.ends_with(suffix) {
            return Some(ext);
        }
    }
    None
}

/// Build a Symphonia `Hint` from the HTTP response `Content-Type`, track `mime_type`,
/// and URL extension. Strips MIME parameters (`; codecs=...`) and avoids poisoning
/// probing with generic `application/octet-stream`.
fn build_symphonia_hint(
    response_content_type: Option<&str>,
    track_mime_type: Option<&str>,
    media_url: &str,
) -> Hint {
    let mut hint = Hint::new();

    let candidates = [
        response_content_type.and_then(normalize_mime_type),
        track_mime_type.and_then(normalize_mime_type),
    ];

    let mut applied_mime = false;
    for candidate in candidates.into_iter().flatten() {
        if candidate == "application/octet-stream" {
            continue;
        }
        if let Some((canonical_mime, ext)) = mime_to_symphonia_pair(&candidate) {
            hint.mime_type(canonical_mime);
            hint.with_extension(ext);
            applied_mime = true;
            break;
        }
        if candidate.starts_with("audio/") {
            hint.mime_type(&candidate);
            applied_mime = true;
            break;
        }
    }

    if !applied_mime {
        if let Some(ext) = extract_audio_ext_from_url(media_url) {
            hint.with_extension(ext);
        }
    }

    hint
}

#[allow(clippy::too_many_arguments)]
fn run_decoder_thread(
    this_gen: u64,
    active_gen: Arc<AtomicU64>,
    media_source: Box<dyn MediaSource>,
    stream_buf_for_err: Option<Arc<StreamBuffer>>,
    hint: Hint,
    output_sample_rate: u32,
    start_position_sec: f64,
    mut prod: HeapProd<f32>,
    seek_rx: std::sync::mpsc::Receiver<f64>,
    seek_result_tx: std::sync::mpsc::Sender<SeekOutcome>,
    seek_ack_rx: std::sync::mpsc::Receiver<()>,
    cancel: Arc<AtomicBool>,
    eof_reached: Arc<AtomicBool>,
    decoder_error: Arc<Mutex<Option<(u64, IpcError)>>>,
    played_frames: Arc<AtomicU64>,
    base_position_sec: Arc<Mutex<f64>>,
    detected_duration: Arc<Mutex<DetectedDuration>>,
    snapshot: Arc<RwLock<AudioStateEvent>>,
    fft_playing_flag: Arc<AtomicBool>,
    app: AppHandle,
    native: Arc<NativeState>,
) {
    let mss = MediaSourceStream::new(media_source, Default::default());

    let probed = match symphonia::default::get_probe().format(
        &hint,
        mss,
        &FormatOptions {
            enable_gapless: true,
            ..Default::default()
        },
        &MetadataOptions::default(),
    ) {
        Ok(p) => p,
        Err(e) => {
            record_decoder_error(
                &decoder_error,
                &active_gen,
                this_gen,
                &cancel,
                IpcError::new(
                    "AUDIO_DECODE_ERROR",
                    format!("Failed probing audio format: {e}"),
                ),
            );
            eof_reached.store(true, Ordering::Release);
            return;
        }
    };

    let mut format = probed.format;
    let track = match format
        .tracks()
        .iter()
        .find(|t| t.codec_params.codec != CODEC_TYPE_NULL)
        .or_else(|| format.default_track())
    {
        Some(t) => t.clone(),
        None => {
            record_decoder_error(
                &decoder_error,
                &active_gen,
                this_gen,
                &cancel,
                IpcError::new("AUDIO_DECODE_ERROR", "No audio track found in media stream"),
            );
            eof_reached.store(true, Ordering::Release);
            return;
        }
    };

    let track_id = track.id;
    let src_sample_rate = track.codec_params.sample_rate.unwrap_or(44_100);

    // Compute duration from codec params if available
    if let (Some(n_frames), Some(tb)) = (track.codec_params.n_frames, track.codec_params.time_base) {
        let time = tb.calc_time(n_frames);
        let dur = time.seconds as f64 + time.frac;
        set_detected_duration(&detected_duration, &active_gen, this_gen, dur);
    }

    let mut decoder = match symphonia::default::get_codecs()
        .make(&track.codec_params, &DecoderOptions::default())
    {
        Ok(d) => d,
        Err(e) => {
            record_decoder_error(
                &decoder_error,
                &active_gen,
                this_gen,
                &cancel,
                IpcError::new("AUDIO_DECODE_ERROR", format!("Unsupported audio codec: {e}")),
            );
            eof_reached.store(true, Ordering::Release);
            return;
        }
    };

    if start_position_sec > 0.1 {
        let secs = start_position_sec.floor() as u64;
        let frac = start_position_sec - secs as f64;
        if let Err(seek_err) = format.seek(
            SeekMode::Accurate,
            SeekTo::Time {
                time: Time::new(secs, frac),
                track_id: Some(track_id),
            },
        ) {
            // The stream cannot start at the requested offset; roll the reported position
            // back to 0 and let the engine surface the rejected seek.
            *base_position_sec.lock() = 0.0;
            played_frames.store(0, Ordering::Release);
            let _ = seek_result_tx.send(SeekOutcome {
                generation: this_gen,
                target_sec: start_position_sec,
                applied: false,
                reason: Some(format!("{seek_err}")),
            });
        }
    }

    let mut resampler = StereoResampler::new(src_sample_rate, output_sample_rate);
    let mut stereo_buf: Vec<f32> = Vec::with_capacity(4096);
    let mut resampled_buf: Vec<f32> = Vec::with_capacity(4096);
    let mut transitioned_to_playing = false;
    let mut deferred_seek: Option<f64> = None;

    loop {
        if cancel.load(Ordering::Relaxed) || active_gen.load(Ordering::Acquire) != this_gen {
            break;
        }

        // Handle pending seek requests (keep only latest)
        let mut pending_seek = deferred_seek.take();
        while let Ok(target) = seek_rx.try_recv() {
            pending_seek = Some(target);
        }
        if let Some(target_sec) = pending_seek {
            let clamped_target = target_sec.max(0.0);
            let secs = clamped_target.floor() as u64;
            let frac = (clamped_target - secs as f64).clamp(0.0, 0.999999);
            match format.seek(
                SeekMode::Accurate,
                SeekTo::Time {
                    time: Time::new(secs, frac),
                    track_id: Some(track_id),
                },
            ) {
                Ok(_) => {
                    decoder.reset();
                    resampler.reset();
                    // Drain any stale acks from a previous timed-out handshake so ack counts
                    // stay strictly 1:1 with applied seek outcomes.
                    while seek_ack_rx.try_recv().is_ok() {}
                    if seek_result_tx
                        .send(SeekOutcome {
                            generation: this_gen,
                            target_sec: clamped_target,
                            applied: true,
                            reason: None,
                        })
                        .is_err()
                    {
                        break;
                    }
                    // Park until the engine has flushed pre-seek ringbuffer samples and reset
                    // base_position_sec / played_frames. Only afterwards push post-seek samples,
                    // so new audio can never be mixed with (or dropped by) the stale flush.
                    let deadline = Instant::now() + SEEK_ACK_TIMEOUT;
                    let mut stop_decoder = false;
                    loop {
                        if cancel.load(Ordering::Relaxed)
                            || active_gen.load(Ordering::Acquire) != this_gen
                        {
                            stop_decoder = true;
                            break;
                        }
                        match seek_ack_rx.recv_timeout(Duration::from_millis(20)) {
                            Ok(()) => break,
                            Err(std::sync::mpsc::RecvTimeoutError::Timeout) => {
                                if Instant::now() >= deadline {
                                    break;
                                }
                            }
                            Err(std::sync::mpsc::RecvTimeoutError::Disconnected) => {
                                stop_decoder = true;
                                break;
                            }
                        }
                    }
                    if stop_decoder {
                        break;
                    }
                }
                Err(seek_err) => {
                    // Never touch base_position_sec/played_frames or the ringbuffer on failure:
                    // the engine keeps continuous playback and restores snapshot position from
                    // the untouched counters, then reports the real error to `audio_seek`.
                    let _ = seek_result_tx.send(SeekOutcome {
                        generation: this_gen,
                        target_sec: clamped_target,
                        applied: false,
                        reason: Some(format!("{seek_err}")),
                    });
                }
            }
        }

        let packet = match format.next_packet() {
            Ok(p) => p,
            Err(SymphoniaError::IoError(ref io_err))
                if io_err.kind() == io::ErrorKind::UnexpectedEof =>
            {
                break;
            }
            Err(SymphoniaError::ResetRequired) => {
                decoder.reset();
                continue;
            }
            Err(_) => {
                if let Some(stream_err) = stream_buf_for_err
                    .as_ref()
                    .and_then(|sb| sb.error_message())
                {
                    record_decoder_error(
                        &decoder_error,
                        &active_gen,
                        this_gen,
                        &cancel,
                        IpcError::new("NETWORK_ERROR", stream_err),
                    );
                }
                break;
            }
        };

        if packet.track_id() != track_id {
            continue;
        }

        let decoded = match decoder.decode(&packet) {
            Ok(d) => d,
            Err(SymphoniaError::DecodeError(_)) => continue,
            Err(_) => break,
        };

        let spec = *decoded.spec();
        let channels = spec.channels.count().max(1);
        let frames = decoded.frames();
        if frames == 0 {
            continue;
        }

        let mut sample_buf = SampleBuffer::<f32>::new(decoded.capacity() as u64, spec);
        sample_buf.copy_interleaved_ref(decoded);
        let interleaved = sample_buf.samples();

        // Downmix/upmix to stereo interleaved f32
        stereo_buf.clear();
        stereo_buf.reserve(frames * 2);
        if channels == 1 {
            for &s in interleaved {
                stereo_buf.push(s);
                stereo_buf.push(s);
            }
        } else {
            for frame in interleaved.chunks(channels) {
                stereo_buf.push(frame[0]);
                stereo_buf.push(frame[1]);
            }
        }

        resampler.process(&stereo_buf, &mut resampled_buf);

        // Push resampled stereo samples into the lock-free ringbuffer
        let mut offset = 0;
        while offset < resampled_buf.len() {
            if cancel.load(Ordering::Relaxed) || active_gen.load(Ordering::Acquire) != this_gen {
                break;
            }
            let pushed = prod.push_slice(&resampled_buf[offset..]);
            offset += pushed;
            if offset < resampled_buf.len() {
                // Ringbuffer is full; wait briefly and preserve any incoming seek target
                std::thread::sleep(Duration::from_millis(5));
                if let Ok(target) = seek_rx.try_recv() {
                    deferred_seek = Some(target);
                    break;
                }
            }
        }

        if !transitioned_to_playing && active_gen.load(Ordering::Acquire) == this_gen {
            transitioned_to_playing = true;
            let mut should_emit = false;
            {
                let mut s = snapshot.write();
                // Re-check generation under the snapshot lock so a superseded decoder thread
                // can never flip a newly started track's `Loading` state to `Playing`.
                if active_gen.load(Ordering::Acquire) == this_gen
                    && s.status == PlaybackStatus::Loading
                {
                    s.status = PlaybackStatus::Playing;
                    s.timestamp_ms = now_epoch_ms();
                    should_emit = true;
                }
            }
            if should_emit {
                fft_playing_flag.store(true, Ordering::Release);
                let cloned = snapshot.read().clone();
                let _ = app.emit("audio://state", &cloned);
                native.update_playback_state(&app, cloned.status, cloned.position_sec, cloned.duration_sec);
            }
        }
    }

    eof_reached.store(true, Ordering::Release);
}

// --- Tauri IPC Commands ---

#[tauri::command]
pub fn audio_play(
    state: State<'_, AudioState>,
    track: UnifiedTrack,
    quality: Option<AudioQuality>,
    start_position_sec: Option<f64>,
) -> Result<(), IpcError> {
    let resolved_quality = quality.unwrap_or_else(|| state.snapshot.read().quality);
    state.send_cmd(EngineCommand::Play {
        track,
        quality: resolved_quality,
        start_position_sec: start_position_sec.unwrap_or(0.0).max(0.0),
    })
}

#[tauri::command]
pub fn audio_pause(state: State<'_, AudioState>) -> Result<(), IpcError> {
    state.send_cmd(EngineCommand::Pause)
}

#[tauri::command]
pub fn audio_resume(state: State<'_, AudioState>) -> Result<(), IpcError> {
    state.send_cmd(EngineCommand::Resume)
}

#[tauri::command]
pub async fn audio_seek(
    state: State<'_, AudioState>,
    position_sec: f64,
) -> Result<(), IpcError> {
    let target = validate_seek_position(position_sec)?;
    let (reply_tx, reply_rx) = tokio::sync::oneshot::channel();
    // `cmd_tx` is an unbounded std mpsc sender, so `send` never blocks the async runtime.
    state.send_cmd(EngineCommand::Seek {
        position_sec: target,
        reply: reply_tx,
    })?;
    // Await the engine's real seek receipt without blocking any runtime thread. The engine
    // only replies Ok after `format.seek` succeeded and stale ringbuffer data was flushed.
    match tokio::time::timeout(SEEK_REPLY_TIMEOUT + Duration::from_secs(5), reply_rx).await {
        Ok(Ok(result)) => result,
        Ok(Err(_)) => Err(IpcError::new(
            "AUDIO_ENGINE_STOPPED",
            "Audio engine dropped the seek request",
        )),
        Err(_) => Err(IpcError::new(
            "SEEK_TIMEOUT",
            "Timed out waiting for audio seek confirmation",
        )),
    }
}

#[tauri::command]
pub fn audio_set_volume(state: State<'_, AudioState>, volume: f32) -> Result<(), IpcError> {
    if !volume.is_finite() {
        return Err(IpcError::new("INVALID_REQUEST", "volume must be finite"));
    }
    state.send_cmd(EngineCommand::SetVolume(volume.clamp(0.0, 1.0)))
}

#[tauri::command]
pub fn audio_set_crossfade(state: State<'_, AudioState>, duration_ms: u32) -> Result<(), IpcError> {
    state.send_cmd(EngineCommand::SetCrossfade(duration_ms.min(MAX_CROSSFADE_MS)))
}

#[tauri::command]
pub fn audio_set_replay_gain(
    state: State<'_, AudioState>,
    enabled: bool,
    preamp_db: Option<f32>,
) -> Result<(), IpcError> {
    state.send_cmd(EngineCommand::SetReplayGain {
        enabled,
        preamp_db: preamp_db.unwrap_or(0.0),
    })
}

#[tauri::command]
pub fn audio_set_quality(
    state: State<'_, AudioState>,
    quality: AudioQuality,
) -> Result<(), IpcError> {
    state.send_cmd(EngineCommand::SetQuality(quality))
}

#[tauri::command]
pub fn audio_set_fft_enabled(state: State<'_, AudioState>, enabled: bool) -> Result<(), IpcError> {
    state.fft_enabled.store(enabled, Ordering::Release);
    state.send_cmd(EngineCommand::SetFftEnabled(enabled))
}

#[tauri::command]
pub fn audio_get_state(state: State<'_, AudioState>) -> AudioStateEvent {
    state.current_state()
}

#[tauri::command]
pub fn audio_get_cache_stats(state: State<'_, AudioState>) -> AudioCacheStats {
    state.cache_stats()
}

#[tauri::command]
pub async fn audio_clear_cache(state: State<'_, AudioState>) -> Result<AudioCacheStats, IpcError> {
    let cache = Arc::clone(&state.cache);
    tauri::async_runtime::spawn_blocking(move || cache.clear())
        .await
        .map_err(|err| IpcError::new("AUDIO_CACHE_ERROR", format!("Failed to clear audio cache: {err}")))
}

#[tauri::command]
pub async fn audio_set_cache_limit(
    state: State<'_, AudioState>,
    limit_bytes: u64,
) -> Result<AudioCacheStats, IpcError> {
    let cache = Arc::clone(&state.cache);
    let prefs = Arc::clone(&state.prefs);
    let prefs_file = state.prefs_file.clone();
    tauri::async_runtime::spawn_blocking(move || {
        let stats = cache.set_limit(limit_bytes);
        let updated = {
            let mut guard = prefs.write();
            guard.audio_cache_limit_bytes = stats.limit_bytes;
            guard.clone()
        };
        persist_audio_prefs(&prefs_file, &updated);
        stats
    })
    .await
    .map_err(|err| {
        IpcError::new(
            "AUDIO_CACHE_ERROR",
            format!("Failed to update audio cache limit: {err}"),
        )
    })
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn replay_gain_disabled_returns_unity() {
        let (lin, db) = compute_replay_gain(Some(-8.0), Some(0.95), 3.0, false);
        assert!((lin - 1.0).abs() < 1e-6);
        assert!((db - 0.0).abs() < 1e-6);
    }

    #[test]
    fn replay_gain_applies_negative_gain_without_clamping() {
        let (lin, db) = compute_replay_gain(Some(-6.0), Some(0.9), 0.0, true);
        let expected_lin = 10.0_f32.powf(-6.0 / 20.0);
        assert!((lin - expected_lin).abs() < 1e-4);
        assert!((db - (-6.0)).abs() < 1e-3);
    }

    #[test]
    fn replay_gain_clamps_to_prevent_clipping() {
        // +6 dB (~2.0x) on a track with peak 0.8 would exceed 1.0 (1.6 > 1.0),
        // so anti-clipping must clamp linear gain to 1.0 / 0.8 = 1.25 (~+1.938 dB).
        let (lin, db) = compute_replay_gain(Some(6.0), Some(0.8), 0.0, true);
        assert!((lin - 1.25).abs() < 1e-4);
        assert!(lin * 0.8 <= 1.0001);
        assert!((db - 20.0 * 1.25_f32.log10()).abs() < 1e-3);
    }

    #[test]
    fn fft_64_log_bins_detects_low_and_high_sine_waves() {
        let sample_rate = 48_000_u32;
        let mut analyzer = FftAnalyzer::new(sample_rate);

        // Generate 100 Hz bass sine wave
        let bass_wave: Vec<f32> = (0..FFT_SIZE)
            .map(|i| (2.0 * std::f32::consts::PI * 100.0 * i as f32 / sample_rate as f32).sin())
            .collect();
        analyzer.push_samples(&bass_wave);
        let bass_evt = analyzer.compute();

        assert_eq!(bass_evt.bins.len(), 64);
        assert!(bass_evt.bins.iter().all(|&b| (0.0..=1.0).contains(&b)));
        assert!(bass_evt.bass > bass_evt.treble, "100Hz tone should dominate bass over treble");
        assert!(bass_evt.rms > 0.5);

        // Reset and generate 6000 Hz treble sine wave
        analyzer.reset();
        let treble_wave: Vec<f32> = (0..FFT_SIZE)
            .map(|i| (2.0 * std::f32::consts::PI * 6000.0 * i as f32 / sample_rate as f32).sin())
            .collect();
        analyzer.push_samples(&treble_wave);
        let treble_evt = analyzer.compute();

        assert_eq!(treble_evt.bins.len(), 64);
        assert!(
            treble_evt.treble > treble_evt.bass,
            "6kHz tone should dominate treble over bass"
        );
    }

    #[test]
    fn compute_log_bins_handles_silence_and_bounds() {
        let silence = vec![0.0_f32; FFT_SIZE / 2];
        let bins = compute_log_bins(&silence, 48_000.0, FFT_SIZE, 64);
        assert_eq!(bins.len(), 64);
        assert!(bins.iter().all(|&v| v == 0.0));
    }

    fn sample_track(id: &str, source: &str, media_url: &str) -> UnifiedTrack {
        serde_json::from_value(serde_json::json!({
            "id": id,
            "source": source,
            "title": "Test Track",
            "artist": "Test Artist",
            "album": "Test Album",
            "mediaUrl": media_url,
        }))
        .expect("valid UnifiedTrack")
    }

    #[test]
    fn build_track_stream_url_appends_codec_aac_only_for_youtube() {
        let yt = sample_track("trk_youtube_dQw4w9WgXcQ", "youtube", "/media/tracks/trk_youtube_dQw4w9WgXcQ");
        let yt_url = build_track_stream_url("https://music.example.com", &yt, AudioQuality::High).unwrap();
        assert_eq!(
            yt_url,
            "https://music.example.com/media/tracks/trk_youtube_dQw4w9WgXcQ?quality=high&codec=aac"
        );

        let kg = sample_track("trk_kugou_12345678", "kugou", "/media/tracks/trk_kugou_12345678");
        let kg_url = build_track_stream_url("https://music.example.com", &kg, AudioQuality::Lossless).unwrap();
        assert_eq!(
            kg_url,
            "https://music.example.com/media/tracks/trk_kugou_12345678?quality=lossless"
        );

        let local = sample_track("trk_loc_abc123", "local", "/media/tracks/trk_loc_abc123");
        let local_url = build_track_stream_url("https://music.example.com", &local, AudioQuality::Standard).unwrap();
        assert_eq!(
            local_url,
            "https://music.example.com/media/tracks/trk_loc_abc123?quality=standard"
        );
    }

    #[test]
    fn content_type_hint_maps_all_sources_and_strips_parameters() {
        // YouTube AAC returns audio/mp4; codecs="mp4a.40.2"
        assert_eq!(
            normalize_mime_type("audio/mp4; codecs=\"mp4a.40.2\"").as_deref(),
            Some("audio/mp4")
        );
        assert_eq!(mime_to_symphonia_pair("audio/mp4"), Some(("audio/mp4", "m4a")));
        assert_eq!(mime_to_symphonia_pair("audio/mpeg"), Some(("audio/mpeg", "mp3")));
        assert_eq!(mime_to_symphonia_pair("audio/flac"), Some(("audio/flac", "flac")));
        assert_eq!(mime_to_symphonia_pair("audio/x-flac"), Some(("audio/flac", "flac")));
        assert_eq!(mime_to_symphonia_pair("audio/webm"), Some(("audio/webm", "webm")));
        assert_eq!(mime_to_symphonia_pair("audio/ogg"), Some(("audio/ogg", "ogg")));
        assert_eq!(mime_to_symphonia_pair("audio/wav"), Some(("audio/wav", "wav")));
        assert_eq!(mime_to_symphonia_pair("application/octet-stream"), None);

        // Verify Hint builds cleanly across all combinations without panicking
        let _ = build_symphonia_hint(Some("audio/mp4; codecs=\"mp4a.40.2\""), None, "/media/tracks/trk_youtube_abc");
        let _ = build_symphonia_hint(Some("application/octet-stream"), Some("audio/flac"), "/media/tracks/trk_kugou_123");
        let _ = build_symphonia_hint(None, None, "https://cdn.example.com/audio/demo.mp3?token=1");
    }

    #[test]
    fn cross_origin_redirect_strips_auth_headers() {
        let origin = reqwest::Url::parse("https://music.example.com/media/tracks/trk_kugou_1").unwrap();
        let same = reqwest::Url::parse("https://music.example.com/media/tracks/trk_kugou_2").unwrap();
        let cdn = reqwest::Url::parse("https://fs.open.kugou.com/stream.mp3").unwrap();
        assert!(is_same_origin(&origin, &same));
        assert!(!is_same_origin(&origin, &cdn));

        let mut headers = HeaderMap::new();
        headers.insert(COOKIE, reqwest::header::HeaderValue::from_static("__Host-ft_session=secret"));
        headers.insert(
            reqwest::header::HeaderName::from_static("x-flaretune-expected-account"),
            reqwest::header::HeaderValue::from_static("acc_1"),
        );
        headers.insert(
            reqwest::header::ACCEPT,
            reqwest::header::HeaderValue::from_static("*/*"),
        );

        let cleaned = strip_cross_origin_headers(&headers);
        assert!(!cleaned.contains_key(COOKIE));
        assert!(!cleaned.contains_key("x-flaretune-expected-account"));
        assert!(cleaned.contains_key(reqwest::header::ACCEPT));
    }

    #[test]
    fn unified_track_deserializes_third_party_nullable_fields() {
        let payload = serde_json::json!({
            "id": "trk_kugou_987654",
            "source": "kugou",
            "sourceId": "987654",
            "mediaType": "audio",
            "recordingVersion": null,
            "title": "Demo Song",
            "artist": "Singer A / Singer B",
            "album": null,
            "artists": [
                { "id": "art_kugou_111", "name": "Singer A" },
                { "id": null, "name": "Singer B" }
            ],
            "mimeType": null,
            "fileSize": null,
            "mediaUrl": "/media/tracks/trk_kugou_987654"
        });
        let track: UnifiedTrack = serde_json::from_value(payload).expect("should deserialize nullable fields");
        assert_eq!(track.id, "trk_kugou_987654");
        assert_eq!(track.album, "");
        assert_eq!(track.recording_version, "");
        let artists = track.artists.expect("artists present");
        assert_eq!(artists.len(), 2);
        assert_eq!(artists[0].id.as_deref(), Some("art_kugou_111"));
        assert_eq!(artists[1].id, None);
    }

    fn build_test_wav_bytes(sample_rate: u32, num_frames: usize) -> Vec<u8> {
        let channels: u16 = 2;
        let bits_per_sample: u16 = 16;
        let block_align = channels * (bits_per_sample / 8);
        let byte_rate = sample_rate * block_align as u32;
        let data_size = (num_frames * block_align as usize) as u32;
        let riff_size = 36 + data_size;

        let mut buf = Vec::with_capacity((44 + data_size) as usize);
        buf.extend_from_slice(b"RIFF");
        buf.extend_from_slice(&riff_size.to_le_bytes());
        buf.extend_from_slice(b"WAVE");
        buf.extend_from_slice(b"fmt ");
        buf.extend_from_slice(&16_u32.to_le_bytes());
        buf.extend_from_slice(&1_u16.to_le_bytes()); // PCM
        buf.extend_from_slice(&channels.to_le_bytes());
        buf.extend_from_slice(&sample_rate.to_le_bytes());
        buf.extend_from_slice(&byte_rate.to_le_bytes());
        buf.extend_from_slice(&block_align.to_le_bytes());
        buf.extend_from_slice(&bits_per_sample.to_le_bytes());
        buf.extend_from_slice(b"data");
        buf.extend_from_slice(&data_size.to_le_bytes());
        for i in 0..num_frames {
            let phase = 2.0 * std::f32::consts::PI * 440.0 * (i as f32) / (sample_rate as f32);
            let sample = (phase.sin() * 16000.0) as i16;
            buf.extend_from_slice(&sample.to_le_bytes());
            buf.extend_from_slice(&sample.to_le_bytes());
        }
        buf
    }

    #[test]
    fn output_resampler_adapts_fixed_48k_pipeline_to_device_rate() {
        // 48k -> 24k: step 2, emits every second internal frame.
        let mut rs = OutputResampler::new(24_000);
        let mut src = 0.0_f32;
        let mut pull = || {
            let v = src;
            src += 1.0;
            (v, v)
        };
        assert_eq!(rs.next_frame(&mut pull).0, 0.0);
        assert_eq!(rs.next_frame(&mut pull).0, 2.0);
        assert_eq!(rs.next_frame(&mut pull).0, 4.0);

        // 48k -> 96k: step 0.5, linearly interpolates between internal frames.
        let mut rs = OutputResampler::new(96_000);
        let mut src = 0.0_f32;
        let mut pull = || {
            let v = src;
            src += 1.0;
            (v, v)
        };
        assert_eq!(rs.next_frame(&mut pull).0, 0.0);
        assert!((rs.next_frame(&mut pull).0 - 0.5).abs() < 1e-6);
        assert!((rs.next_frame(&mut pull).0 - 1.0).abs() < 1e-6);
    }

    #[test]
    fn stale_decoder_writes_are_ignored_and_first_error_wins() {
        let active = AtomicU64::new(2);
        let cancel = AtomicBool::new(false);
        let errors: Mutex<Option<(u64, IpcError)>> = Mutex::new(None);

        record_decoder_error(&errors, &active, 1, &cancel, IpcError::new("STALE", "stale"));
        assert!(errors.lock().is_none());
        record_decoder_error(&errors, &active, 2, &cancel, IpcError::new("FIRST", "first"));
        record_decoder_error(&errors, &active, 2, &cancel, IpcError::new("SECOND", "second"));
        let taken = take_decoder_error(&errors, 2).expect("current generation error");
        assert_eq!(taken.code, "FIRST");
        assert!(take_decoder_error(&errors, 2).is_none());

        record_decoder_error(&errors, &active, 2, &cancel, IpcError::new("LATE", "late"));
        assert!(take_decoder_error(&errors, 3).is_none());
        assert!(errors.lock().is_none());

        let durations: Mutex<DetectedDuration> = Mutex::new(DetectedDuration::default());
        set_detected_duration(&durations, &active, 1, 99.0);
        assert_eq!(duration_for_generation(&durations, 1), 0.0);
        set_detected_duration(&durations, &active, 2, 123.5);
        assert!((duration_for_generation(&durations, 2) - 123.5).abs() < 1e-9);
        assert_eq!(duration_for_generation(&durations, 1), 0.0);
    }

    #[test]
    fn http_media_source_decodes_both_sized_and_chunked_without_content_length() {
        let wav = build_test_wav_bytes(44_100, 2048);

        for total_len in [Some(wav.len() as u64), None] {
            let stream_buf = StreamBuffer::new(total_len);
            let writer_buf = Arc::clone(&stream_buf);
            let wav_clone = wav.clone();
            let writer = std::thread::spawn(move || {
                for chunk in wav_clone.chunks(256) {
                    assert!(writer_buf.push_chunk(chunk));
                }
                writer_buf.finish();
            });

            let source = HttpMediaSource::new(Arc::clone(&stream_buf));
            let mss = MediaSourceStream::new(Box::new(source), Default::default());
            let hint = build_symphonia_hint(Some("audio/wav"), None, "/media/tracks/trk_test_1");

            let mut probed = symphonia::default::get_probe()
                .format(
                    &hint,
                    mss,
                    &FormatOptions {
                        enable_gapless: true,
                        ..Default::default()
                    },
                    &MetadataOptions::default(),
                )
                .expect("Symphonia should probe WAV stream with or without Content-Length");

            let track = probed.format.default_track().expect("audio track").clone();
            let mut decoder = symphonia::default::get_codecs()
                .make(&track.codec_params, &DecoderOptions::default())
                .expect("PCM decoder");

            let mut decoded_frames = 0_usize;
            while let Ok(packet) = probed.format.next_packet() {
                if packet.track_id() == track.id {
                    let decoded = decoder.decode(&packet).expect("decode packet");
                    decoded_frames += decoded.frames();
                }
            }
            writer.join().expect("writer thread joined");
            assert_eq!(decoded_frames, 2048);
        }
    }

    #[test]
    fn validate_seek_position_rejects_invalid_values_and_accepts_zero() {
        assert_eq!(validate_seek_position(0.0).unwrap(), 0.0);
        assert_eq!(validate_seek_position(123.25).unwrap(), 123.25);
        for bad in [-1.0, f64::NAN, f64::INFINITY, f64::NEG_INFINITY] {
            let err = validate_seek_position(bad).expect_err("invalid seek position");
            assert_eq!(err.code, "INVALID_REQUEST");
        }
    }

    #[test]
    fn ringbuffer_flush_after_successful_seek_preserves_late_pushes() {
        let rb = HeapRb::<f32>::new(32);
        let (mut prod, mut cons) = rb.split();
        prod.push_slice(&[10.0, 11.0, 12.0, 13.0]);
        // Simulate reading occupied_len and skipping exactly that prefix (all under the
        // mixer lock so CPAL cannot pop in between), with late pushes appended behind it.
        let avail = cons.occupied_len();
        prod.push_slice(&[20.0, 21.0]);
        cons.skip(avail);
        assert_eq!(cons.try_pop(), Some(20.0));
        assert_eq!(cons.try_pop(), Some(21.0));
        assert_eq!(cons.try_pop(), None);
        assert_eq!(compute_position_sec(42.0, 0), 42.0);
    }

    #[tokio::test]
    async fn seek_replies_settle_success_batch_and_failure_with_reason() {
        let (tx_a, rx_a) = tokio::sync::oneshot::channel();
        let (tx_b, rx_b) = tokio::sync::oneshot::channel();
        let mut pending = vec![
            (Instant::now() + Duration::from_secs(5), tx_a),
            (Instant::now() + Duration::from_secs(5), tx_b),
        ];
        settle_pending_seeks(&mut pending, Ok(()));
        assert!(pending.is_empty());
        assert!(rx_a.await.unwrap().is_ok());
        assert!(rx_b.await.unwrap().is_ok());

        // Failed seek: demuxer reason is forwarded as Err and position stays on old anchor.
        let failure = SeekOutcome {
            generation: 7,
            target_sec: 300.0,
            applied: false,
            reason: Some("seek target beyond stream".to_string()),
        };
        let before_pos = compute_position_sec(40.0, OUTPUT_SAMPLE_RATE as u64);
        assert!((before_pos - 41.0).abs() < 1e-9);
        let err = seek_error_from_outcome(&failure);
        assert_eq!(err.code, "SEEK_FAILED");
        assert_eq!(err.message, "seek target beyond stream");

        let (tx_fail, rx_fail) = tokio::sync::oneshot::channel();
        pending.push((Instant::now() + Duration::from_secs(5), tx_fail));
        settle_pending_seeks(&mut pending, Err(err.clone()));
        let received = rx_fail.await.unwrap().expect_err("seek must reject on failure");
        assert_eq!(received.code, "SEEK_FAILED");
        assert_eq!(received.message, "seek target beyond stream");
        assert_eq!(compute_position_sec(40.0, OUTPUT_SAMPLE_RATE as u64), before_pos);

        // Fallback message when demuxer error string is empty.
        let empty_reason = SeekOutcome {
            generation: 7,
            target_sec: 10.0,
            applied: false,
            reason: Some("  ".to_string()),
        };
        assert!(!seek_error_from_outcome(&empty_reason).message.trim().is_empty());
    }

    #[tokio::test]
    async fn expire_pending_seeks_only_times_out_expired_entries() {
        let now = Instant::now();
        let (tx_old, rx_old) = tokio::sync::oneshot::channel();
        let (tx_new, mut rx_new) = tokio::sync::oneshot::channel();
        let mut pending = vec![(now, tx_old), (now + Duration::from_secs(10), tx_new)];
        expire_pending_seeks(&mut pending, now + Duration::from_millis(1));
        assert_eq!(pending.len(), 1);
        let err = rx_old.await.unwrap().expect_err("expired seek errors");
        assert_eq!(err.code, "SEEK_TIMEOUT");
        // The non-expired oneshot sender is still alive inside `pending`.
        assert!(rx_new.try_recv().is_err());
    }
}
