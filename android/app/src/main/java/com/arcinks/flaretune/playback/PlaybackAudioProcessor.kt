package com.arcinks.flaretune.playback

import android.content.Context
import android.os.Handler
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.mediacodec.MediaCodecAdapter
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import com.arcinks.flaretune.model.Song
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal data class PlaybackAudioParameters(
    val normalizeVolume: Boolean = true,
    val preset: AudioEffectPreset = AudioEffectPreset.ORIGINAL,
    val strength: Float = 0f,
)

internal fun normalizationGain(song: Song?, enabled: Boolean): Float {
    val gain = song?.trackGainDb?.takeIf { it.isFinite() && it in -60.0..30.0 } ?: return 1f
    val peak = song.trackPeak?.takeIf { it.isFinite() && it > 0.0 } ?: return 1f
    if (!enabled) return 1f
    return min(10.0.pow(gain / 20.0), TRUE_PEAK_HEADROOM / peak).toFloat()
}

private const val TRUE_PEAK_HEADROOM = 0.98
private const val TARGET_ADAPTIVE_RMS = 0.17782794f // ~ -15 dBFS (~ -14 LUFS for music)
private const val TARGET_ADAPTIVE_RMS_SQ = TARGET_ADAPTIVE_RMS * TARGET_ADAPTIVE_RMS
private const val SILENCE_GATE_SQ = 0.00562341f * 0.00562341f // -45 dBFS
private const val ADAPTIVE_GAIN_MIN = 0.35f // ~ -9.1 dB
private const val ADAPTIVE_GAIN_MAX = 2.20f // ~ +6.8 dB

private class BiquadCoeffs(
    val b0: Float,
    val b1: Float,
    val b2: Float,
    val a1: Float,
    val a2: Float,
) {
    companion object {
        val IDENTITY = BiquadCoeffs(1f, 0f, 0f, 0f, 0f)

        fun lowShelf(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double): BiquadCoeffs {
            val f = min(freqHz, sampleRate * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            val b0 = a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)
            val b1 = 2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)
            val b2 = a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)
            val a1 = -2.0 * ((a - 1.0) + (a + 1.0) * cosW0)
            val a2 = (a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha
            return BiquadCoeffs((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (a1 / a0).toFloat(), (a2 / a0).toFloat())
        }

        fun peaking(sampleRate: Int, freqHz: Double, q: Double, gainDb: Double): BiquadCoeffs {
            val f = min(freqHz, sampleRate * 0.45)
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * f / sampleRate
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = sinW0 / (2.0 * q)
            val a0 = 1.0 + alpha / a
            val b0 = 1.0 + alpha * a
            val b1 = -2.0 * cosW0
            val b2 = 1.0 - alpha * a
            val a1 = -2.0 * cosW0
            val a2 = 1.0 - alpha / a
            return BiquadCoeffs((b0 / a0).toFloat(), (b1 / a0).toFloat(), (b2 / a0).toFloat(), (a1 / a0).toFloat(), (a2 / a0).toFloat())
        }
    }
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackAudioProcessor : BaseAudioProcessor() {
    @Volatile var parameters = PlaybackAudioParameters()
    private var trackGain = 1f
    private var adaptiveLoudnessActive = false

    private var gain = 1f
    private var bass = 0f
    private var vocal = 0f
    private var width = 0f
    private var limiterGain = 1f
    private var adaptiveGain = 1f
    private var rmsPower = TARGET_ADAPTIVE_RMS_SQ

    private var smoothing = 0f
    private var limiterRelease = 0f
    private var rmsAlpha = 0f
    private var adaptiveAttack = 0f
    private var adaptiveRelease = 0f

    private var bassCoeffs = BiquadCoeffs.IDENTITY
    private var vocalPeakCoeffs = BiquadCoeffs.IDENTITY
    private var vocalLowCutCoeffs = BiquadCoeffs.IDENTITY

    private var bassZ1 = FloatArray(0)
    private var bassZ2 = FloatArray(0)
    private var vocalPeakZ1 = FloatArray(0)
    private var vocalPeakZ2 = FloatArray(0)
    private var vocalLowZ1 = FloatArray(0)
    private var vocalLowZ2 = FloatArray(0)
    private var frame = FloatArray(0)
    private var filterStateDirty = false
    private var bassFilterDirty = false
    private var vocalFilterDirty = false
    internal var lastQueueInputBypassed = false
        private set

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        val supported = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_24BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_32BIT ||
            inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        return if (supported && inputAudioFormat.channelCount > 0) inputAudioFormat else AudioFormat.NOT_SET
    }

    fun adoptRenderedSong(song: Song?) {
        val hasReplayGain = song?.trackGainDb?.let { it.isFinite() && it in -60.0..30.0 } == true &&
            song.trackPeak?.let { it.isFinite() && it > 0.0 } == true
        trackGain = if (hasReplayGain) normalizationGain(song, enabled = true) else 1f
        adaptiveLoudnessActive = song != null && !hasReplayGain
        adaptiveGain = 1f
        rmsPower = TARGET_ADAPTIVE_RMS_SQ
    }

    override fun onFlush(streamMetadata: StreamMetadata) {
        val channels = inputAudioFormat.channelCount.coerceAtLeast(0)
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        bassZ1 = FloatArray(channels)
        bassZ2 = FloatArray(channels)
        vocalPeakZ1 = FloatArray(channels)
        vocalPeakZ2 = FloatArray(channels)
        vocalLowZ1 = FloatArray(channels)
        vocalLowZ2 = FloatArray(channels)
        frame = FloatArray(channels)
        filterStateDirty = false
        bassFilterDirty = false
        vocalFilterDirty = false
        lastQueueInputBypassed = false
        smoothing = (1.0 - exp(-1.0 / (0.008 * rate))).toFloat()
        limiterRelease = (1.0 - exp(-1.0 / (0.060 * rate))).toFloat()
        rmsAlpha = (1.0 - exp(-1.0 / (0.600 * rate))).toFloat()
        adaptiveAttack = (1.0 - exp(-1.0 / (0.250 * rate))).toFloat()
        adaptiveRelease = (1.0 - exp(-1.0 / (1.500 * rate))).toFloat()
        bassCoeffs = BiquadCoeffs.lowShelf(rate, freqHz = 110.0, q = 0.707, gainDb = 6.5)
        vocalPeakCoeffs = BiquadCoeffs.peaking(rate, freqHz = 2_200.0, q = 0.80, gainDb = 5.5)
        vocalLowCutCoeffs = BiquadCoeffs.lowShelf(rate, freqHz = 160.0, q = 0.707, gainDb = -2.5)
        val current = parameters
        bass = bassAmount(current)
        vocal = vocalAmount(current)
        width = widthAmount(current)
        adaptiveGain = 1f
        rmsPower = TARGET_ADAPTIVE_RMS_SQ
        gain = trackAndEffectGain(current, bass, vocal, width, adaptiveGain)
        limiterGain = 1f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = frame.size
        if (channels <= 0) return
        val encoding = inputAudioFormat.encoding
        val bytesPerSample = bytesPerSample(encoding)
        if (bytesPerSample <= 0) return
        val bytesPerFrame = bytesPerSample * channels
        val frames = inputBuffer.remaining() / bytesPerFrame
        val byteCount = frames * bytesPerFrame
        if (byteCount == 0) return
        val output = replaceOutputBuffer(byteCount)
        val current = parameters
        val targetBass = bassAmount(current)
        val targetVocal = vocalAmount(current)
        val targetWidth = widthAmount(current)
        val useAdaptive = current.normalizeVolume && adaptiveLoudnessActive
        val staticTargetGain = trackAndEffectGain(current, targetBass, targetVocal, targetWidth, 1f)

        if (!useAdaptive && isUnityBypass(staticTargetGain, targetBass, targetVocal, targetWidth)) {
            if (filterStateDirty) {
                clearFilterStates()
                filterStateDirty = false
            }
            if (inputBuffer.remaining() == byteCount) {
                output.put(inputBuffer)
            } else {
                val savedLimit = inputBuffer.limit()
                inputBuffer.limit(inputBuffer.position() + byteCount)
                output.put(inputBuffer)
                inputBuffer.limit(savedLimit)
            }
            output.flip()
            lastQueueInputBypassed = true
            return
        }

        lastQueueInputBypassed = false
        filterStateDirty = true
        repeat(frames) {
            var framePower = 0f
            for (channel in frame.indices) {
                val sample = readSample(inputBuffer, encoding)
                frame[channel] = sample
                framePower += sample * sample
            }
            if (useAdaptive) {
                val meanPower = framePower / channels
                if (meanPower > SILENCE_GATE_SQ) {
                    rmsPower += (meanPower - rmsPower) * rmsAlpha
                }
                val desiredAdaptive = (TARGET_ADAPTIVE_RMS / sqrt(rmsPower.coerceAtLeast(SILENCE_GATE_SQ)))
                    .coerceIn(ADAPTIVE_GAIN_MIN, ADAPTIVE_GAIN_MAX)
                val step = if (desiredAdaptive < adaptiveGain) adaptiveAttack else adaptiveRelease
                adaptiveGain += (desiredAdaptive - adaptiveGain) * step
            } else if (adaptiveGain != 1f) {
                adaptiveGain = approach(adaptiveGain, 1f)
            }

            val targetGain = trackAndEffectGain(current, targetBass, targetVocal, targetWidth, if (useAdaptive) adaptiveGain else 1f)
            gain = approach(gain, targetGain)
            bass = approach(bass, targetBass)
            vocal = approach(vocal, targetVocal)
            width = approach(width, targetWidth)

            for (channel in frame.indices) {
                var s = frame[channel]
                if (bass > 0f || targetBass > 0f) {
                    val wet = runBiquad(s, bassCoeffs, bassZ1, bassZ2, channel)
                    s += (wet - s) * bass
                    bassFilterDirty = true
                } else if (bassFilterDirty && channel == 0) {
                    bassZ1.fill(0f)
                    bassZ2.fill(0f)
                    bassFilterDirty = false
                }
                if (vocal > 0f || targetVocal > 0f) {
                    val lowCut = runBiquad(s, vocalLowCutCoeffs, vocalLowZ1, vocalLowZ2, channel)
                    val wet = runBiquad(lowCut, vocalPeakCoeffs, vocalPeakZ1, vocalPeakZ2, channel)
                    s += (wet - s) * vocal
                    vocalFilterDirty = true
                } else if (vocalFilterDirty && channel == 0) {
                    vocalPeakZ1.fill(0f)
                    vocalPeakZ2.fill(0f)
                    vocalLowZ1.fill(0f)
                    vocalLowZ2.fill(0f)
                    vocalFilterDirty = false
                }
                frame[channel] = s * gain
            }
            if (channels == 2 && (width > 0f || targetWidth > 0f)) {
                val side = (frame[0] - frame[1]) * 0.5f * (0.75f * width)
                frame[0] += side
                frame[1] -= side
            }
            var peak = 0f
            for (sample in frame) peak = maxOf(peak, abs(sample))
            val limit = if (gain == 1f && bass == 0f && vocal == 0f && width == 0f) 1f else 0.995f
            val targetLimiter = if (peak > limit) limit / peak else 1f
            limiterGain = if (targetLimiter <= limiterGain) {
                targetLimiter
            } else {
                val nextLimiter = limiterGain + (targetLimiter - limiterGain) * limiterRelease
                if (nextLimiter <= limiterGain || targetLimiter - nextLimiter < 0.00002f) targetLimiter else nextLimiter
            }
            for (sample in frame) {
                writeSample(output, encoding, sample * limiterGain)
            }
        }
        output.flip()
    }

    private fun runBiquad(x: Float, c: BiquadCoeffs, z1: FloatArray, z2: FloatArray, ch: Int): Float {
        val y = c.b0 * x + z1[ch]
        z1[ch] = c.b1 * x - c.a1 * y + z2[ch]
        z2[ch] = c.b2 * x - c.a2 * y
        return y
    }

    private fun clearFilterStates() {
        bassZ1.fill(0f)
        bassZ2.fill(0f)
        vocalPeakZ1.fill(0f)
        vocalPeakZ2.fill(0f)
        vocalLowZ1.fill(0f)
        vocalLowZ2.fill(0f)
        bassFilterDirty = false
        vocalFilterDirty = false
        adaptiveGain = 1f
        rmsPower = TARGET_ADAPTIVE_RMS_SQ
    }

    private fun isUnityBypass(targetGain: Float, targetBass: Float, targetVocal: Float, targetWidth: Float): Boolean =
        gain == 1f && targetGain == 1f &&
            bass == 0f && targetBass == 0f &&
            vocal == 0f && targetVocal == 0f &&
            width == 0f && targetWidth == 0f &&
            adaptiveGain == 1f &&
            limiterGain == 1f

    private fun approach(current: Float, target: Float): Float {
        if (abs(current - target) < 0.00002f) return target
        val next = current + (target - current) * smoothing
        return if (next == current || abs(next - target) < 0.00002f) target else next
    }

    private fun trackAndEffectGain(
        values: PlaybackAudioParameters,
        bassAmt: Float,
        vocalAmt: Float,
        widthAmt: Float,
        adaptive: Float,
    ): Float {
        val norm = if (values.normalizeVolume) trackGain * adaptive else 1f
        val headroom = 1f - maxOf(bassAmt * 0.16f, vocalAmt * 0.14f, widthAmt * 0.16f)
        return norm * headroom
    }

    private fun bassAmount(values: PlaybackAudioParameters) =
        if (values.preset == AudioEffectPreset.BASS) values.strength.coerceIn(0f, 1f) else 0f

    private fun vocalAmount(values: PlaybackAudioParameters) =
        if (values.preset == AudioEffectPreset.VOCAL) values.strength.coerceIn(0f, 1f) else 0f

    private fun widthAmount(values: PlaybackAudioParameters) =
        if (frame.size == 2 && values.preset == AudioEffectPreset.WIDE) values.strength.coerceIn(0f, 1f) else 0f

    private fun bytesPerSample(encoding: Int): Int = when (encoding) {
        C.ENCODING_PCM_16BIT -> 2
        C.ENCODING_PCM_24BIT -> 3
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_FLOAT -> 4
        else -> 0
    }

    private fun readSample(buffer: ByteBuffer, encoding: Int): Float = when (encoding) {
        C.ENCODING_PCM_16BIT -> buffer.short / 32768f
        C.ENCODING_PCM_24BIT -> {
            val b0 = buffer.get().toInt() and 0xFF
            val b1 = buffer.get().toInt() and 0xFF
            val b2 = buffer.get().toInt()
            val sample = (b2 shl 16) or (b1 shl 8) or b0
            sample / 8_388_608f
        }
        C.ENCODING_PCM_32BIT -> buffer.int / 2_147_483_648f
        C.ENCODING_PCM_FLOAT -> buffer.float.let { if (it.isFinite()) it else 0f }
        else -> 0f
    }

    private fun writeSample(buffer: ByteBuffer, encoding: Int, value: Float) {
        when (encoding) {
            C.ENCODING_PCM_16BIT -> {
                buffer.putShort((value * 32768f).roundToInt().coerceIn(-32768, 32767).toShort())
            }
            C.ENCODING_PCM_24BIT -> {
                val scaled = (value * 8_388_608f).roundToInt().coerceIn(-8_388_608, 8_388_607)
                buffer.put((scaled and 0xFF).toByte())
                buffer.put(((scaled shr 8) and 0xFF).toByte())
                buffer.put(((scaled shr 16) and 0xFF).toByte())
            }
            C.ENCODING_PCM_32BIT -> {
                val scaled = (value.toDouble() * 2_147_483_648.0).coerceIn(-2_147_483_648.0, 2_147_483_647.0).toInt()
                buffer.putInt(scaled)
            }
            C.ENCODING_PCM_FLOAT -> {
                buffer.putFloat(value.coerceIn(-1f, 1f))
            }
        }
    }
}

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackRenderers(context: Context, private val processor: PlaybackAudioProcessor) : DefaultRenderersFactory(context) {
    override fun buildAudioSink(context: Context, enableFloatOutput: Boolean, enableAudioTrackPlaybackParams: Boolean): AudioSink =
        DefaultAudioSink.Builder(context)
            .setAudioProcessors(arrayOf(processor))
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(enableAudioTrackPlaybackParams)
            .build()

    override fun buildAudioRenderers(
        context: Context,
        extensionRendererMode: Int,
        mediaCodecSelector: MediaCodecSelector,
        enableDecoderFallback: Boolean,
        audioSink: AudioSink,
        eventHandler: Handler,
        eventListener: AudioRendererEventListener,
        out: ArrayList<Renderer>,
    ) {
        out.add(PlaybackAudioRenderer(context, codecAdapterFactory, mediaCodecSelector, enableDecoderFallback,
            eventHandler, eventListener, audioSink, processor))
    }
}

/** Assign ReplayGain on the renderer's stream boundary, before PCM reaches the output queue. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
private class PlaybackAudioRenderer(
    context: Context,
    codecFactory: MediaCodecAdapter.Factory,
    selector: MediaCodecSelector,
    enableDecoderFallback: Boolean,
    handler: Handler,
    listener: AudioRendererEventListener,
    sink: AudioSink,
    private val processor: PlaybackAudioProcessor,
) : MediaCodecAudioRenderer(context, codecFactory, selector, enableDecoderFallback, handler, listener, sink) {
    private val songsByStream = object : LinkedHashMap<Long, Song?>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, Song?>?) = size > 32
    }
    private val period = Timeline.Period()
    private val window = Timeline.Window()

    override fun onStreamChanged(formats: Array<out Format>, startPositionUs: Long, offsetUs: Long, mediaPeriodId: MediaSource.MediaPeriodId) {
        val timeline = getTimeline()
        val periodIndex = timeline.getIndexOfPeriod(mediaPeriodId.periodUid)
        val song = if (periodIndex == C.INDEX_UNSET) null else
            timeline.getWindow(timeline.getPeriod(periodIndex, period).windowIndex, window).mediaItem.song()
        songsByStream[offsetUs] = song
        super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
    }

    override fun onOutputStreamOffsetUsChanged(outputStreamOffsetUs: Long) {
        processor.adoptRenderedSong(songsByStream[outputStreamOffsetUs])
        super.onOutputStreamOffsetUsChanged(outputStreamOffsetUs)
    }
}
