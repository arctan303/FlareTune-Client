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
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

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

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackAudioProcessor : BaseAudioProcessor() {
    @Volatile var parameters = PlaybackAudioParameters()
    private var trackGain = 1f

    private var gain = 1f
    private var bass = 0f
    private var vocal = 0f
    private var width = 0f
    private var limiterGain = 1f
    private var smoothing = 0f
    private var limiterRelease = 0f
    private var bassPole = 0f
    private var vocalLowPole = 0f
    private var vocalHighPole = 0f
    private var bassState = FloatArray(0)
    private var vocalLowState = FloatArray(0)
    private var vocalHighState = FloatArray(0)
    private var frame = FloatArray(0)
    private var filterStateDirty = false
    internal var lastQueueInputBypassed = false
        private set

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat =
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT && inputAudioFormat.channelCount > 0) inputAudioFormat else AudioFormat.NOT_SET

    fun adoptRenderedSong(song: Song?) { trackGain = normalizationGain(song, enabled = true) }

    override fun onFlush(streamMetadata: StreamMetadata) {
        val channels = inputAudioFormat.channelCount.coerceAtLeast(0)
        val rate = inputAudioFormat.sampleRate.coerceAtLeast(1)
        bassState = FloatArray(channels)
        vocalLowState = FloatArray(channels)
        vocalHighState = FloatArray(channels)
        frame = FloatArray(channels)
        filterStateDirty = false
        lastQueueInputBypassed = false
        smoothing = (1.0 - exp(-1.0 / (0.008 * rate))).toFloat()
        limiterRelease = (1.0 - exp(-1.0 / (0.060 * rate))).toFloat()
        bassPole = lowPassPole(180, rate)
        vocalLowPole = lowPassPole(700, rate)
        vocalHighPole = lowPassPole(3_800, rate)
        val current = parameters
        bass = bassBoost(current)
        vocal = vocalBoost(current)
        width = widthBoost(current)
        gain = trackAndEffectGain(current, maxOf(bass, vocal, width))
        limiterGain = 1f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val channels = frame.size
        if (channels <= 0) return
        val bytesPerFrame = Short.SIZE_BYTES * channels
        val frames = inputBuffer.remaining() / bytesPerFrame
        val byteCount = frames * bytesPerFrame
        if (byteCount == 0) return
        val output = replaceOutputBuffer(byteCount)
        val current = parameters
        val targetBass = bassBoost(current)
        val targetVocal = vocalBoost(current)
        val targetWidth = widthBoost(current)
        val targetGain = trackAndEffectGain(current, maxOf(targetBass, targetVocal, targetWidth))

        if (isUnityBypass(targetGain, targetBass, targetVocal, targetWidth)) {
            if (filterStateDirty) {
                bassState.fill(0f)
                vocalLowState.fill(0f)
                vocalHighState.fill(0f)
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
            gain = approach(gain, targetGain)
            bass = approach(bass, targetBass)
            vocal = approach(vocal, targetVocal)
            width = approach(width, targetWidth)
            for (channel in frame.indices) {
                val sample = inputBuffer.short / 32768f
                bassState[channel] += (sample - bassState[channel]) * bassPole
                vocalLowState[channel] += (sample - vocalLowState[channel]) * vocalLowPole
                vocalHighState[channel] += (sample - vocalHighState[channel]) * vocalHighPole
                val upperMid = vocalHighState[channel] - vocalLowState[channel]
                frame[channel] = (sample + bassState[channel] * bass + upperMid * vocal) * gain
            }
            if (channels == 2) {
                val side = (frame[0] - frame[1]) * 0.5f * width
                frame[0] += side
                frame[1] -= side
            }
            var peak = 0f
            for (sample in frame) peak = maxOf(peak, abs(sample))
            // Preserve the bit-exact original path at unity, including full-scale PCM samples.
            val limit = if (gain == 1f && bass == 0f && vocal == 0f && width == 0f) 1f else 0.995f
            val targetLimiter = if (peak > limit) limit / peak else 1f
            limiterGain = if (targetLimiter <= limiterGain) {
                targetLimiter
            } else {
                val nextLimiter = limiterGain + (targetLimiter - limiterGain) * limiterRelease
                if (nextLimiter <= limiterGain || targetLimiter - nextLimiter < 0.00002f) targetLimiter else nextLimiter
            }
            val outputScale = limiterGain * 32768f
            for (sample in frame) output.putShort((sample * outputScale).roundToInt().coerceIn(-32768, 32767).toShort())
        }
        output.flip()
    }

    private fun isUnityBypass(targetGain: Float, targetBass: Float, targetVocal: Float, targetWidth: Float): Boolean =
        gain == 1f && targetGain == 1f &&
            bass == 0f && targetBass == 0f &&
            vocal == 0f && targetVocal == 0f &&
            width == 0f && targetWidth == 0f &&
            limiterGain == 1f

    private fun approach(current: Float, target: Float): Float {
        if (abs(current - target) < 0.00002f) return target
        val next = current + (target - current) * smoothing
        return if (next == current || abs(next - target) < 0.00002f) target else next
    }

    private fun trackAndEffectGain(values: PlaybackAudioParameters, strongestEffect: Float) =
        (if (values.normalizeVolume) trackGain else 1f) * (1f - strongestEffect * 0.28f)

    private fun lowPassPole(hz: Int, sampleRate: Int) =
        (1.0 - exp(-2 * Math.PI * min(hz.toDouble(), sampleRate * 0.45) / sampleRate)).toFloat()

    private fun bassBoost(values: PlaybackAudioParameters) =
        if (values.preset == AudioEffectPreset.BASS) 0.30f * values.strength else 0f

    private fun vocalBoost(values: PlaybackAudioParameters) =
        if (values.preset == AudioEffectPreset.VOCAL) 0.40f * values.strength else 0f

    private fun widthBoost(values: PlaybackAudioParameters) =
        if (frame.size == 2 && values.preset == AudioEffectPreset.WIDE) 0.28f * values.strength else 0f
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
