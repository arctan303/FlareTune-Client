package com.arcinks.flaretune.playback

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.ShuffleOrder
import com.arcinks.flaretune.model.Song
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackLane(val player: ExoPlayer, private val audio: PlaybackAudioProcessor) {
    private var sleepGain = 1f
    private var focusGain = 1f
    var transitionGain = 1f
        set(value) { field = value; applyOutputGain() }

    fun apply(settings: AudioPlaybackSettings, sleepGain: Float, focusGain: Float) {
        audio.parameters = PlaybackAudioParameters(settings.normalizeVolume, settings.effectPreset, settings.effectStrength)
        this.sleepGain = sleepGain
        this.focusGain = focusGain
        applyOutputGain()
    }

    // AudioTrack applies this to samples already queued, including standby's decoded first frames.
    private fun applyOutputGain() { player.volume = transitionGain * sleepGain * focusGain }
}

internal data class AudibleHandoff(val song: Song, val positionMs: Long, val audibleMs: Long)

internal fun crossfadeDurationMs(repeatMode: Int, outgoingMs: Long, incomingMs: Long, configuredMs: Long): Long? =
    configuredMs.takeIf { repeatMode != Player.REPEAT_MODE_ONE && outgoingMs >= 2 * it && incomingMs >= 2 * it }

/** Same-album consecutive tracks on the same disc fall back to gapless playback instead of crossfading. */
internal fun isConsecutiveAlbumTransition(outgoing: Song?, incoming: Song?): Boolean {
    val outgoingAlbum = outgoing?.albumId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    val incomingAlbum = incoming?.albumId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
    if (outgoingAlbum != incomingAlbum) return false
    val outgoingTrack = outgoing.trackNumber?.takeIf { it > 0 } ?: return false
    val incomingTrack = incoming.trackNumber?.takeIf { it > 0 } ?: return false
    val outgoingDisc = outgoing.discNumber?.takeIf { it > 0 } ?: 1
    val incomingDisc = incoming.discNumber?.takeIf { it > 0 } ?: 1
    return outgoingDisc == incomingDisc && incomingTrack == outgoingTrack + 1
}

internal fun crossfadeGains(progress: Float): Pair<Float, Float> {
    val angle = progress.coerceIn(0f, 1f) * PI / 2
    val outgoing = cos(angle).toFloat().coerceAtLeast(0f)
    val incoming = sin(angle).toFloat()
    // Equal power with a fixed −3 dB reserve while both output tracks are active.
    return outgoing * 0.70710677f to incoming * 0.70710677f
}

/** The outgoing lane supplies session metadata until the already audible incoming lane takes over. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackCrossfade(
    first: PlaybackLane,
    private val createStandby: () -> PlaybackLane,
    private val elapsedRealtime: () -> Long,
    private val isCurrent: () -> Boolean,
    private val onTickRequested: () -> Unit = {},
    private val resumeAfterBoundary: (ExoPlayer) -> Unit = { it.play() },
    private val onAudibleFallback: (AudibleHandoff) -> Unit = {},
    private val onHandoff: (PlaybackLane, AudibleHandoff) -> Unit,
) : Player.Listener, AutoCloseable {
    private data class Candidate(
        val outgoingUid: Any,
        val nextIndex: Int,
        val lane: PlaybackLane,
        var fadeMs: Long,
        var requestedAtMs: Long? = null,
        var outgoingStartMs: Long? = null,
        var incomingStartMs: Long = 0L,
    )

    var active: PlaybackLane = first
        private set
    private var candidate: Candidate? = null
    private var rejected: Pair<Any, Int>? = null
    private var closed = false
    private var sleepingAtBoundary = false
    private var settings = AudioPlaybackSettings()
    private var outputStartupMs: Long? = null
    private var activeReadyAtMs: Long? = null
    var sleepGain = 1f
        set(value) { field = value; applyAudio() }
    var focusGain = 1f
        set(value) { field = value; applyAudio() }
    var localOutputLocked = false
        set(value) { field = value; applyAudio() }
    private val outputFocusGain get() = if (localOutputLocked) 0f else focusGain

    init { first.player.addListener(this) }

    val nextTickMs: Long?
        get() {
            if (closed || !isCurrent()) return null
            val player = active.player
            candidate?.let { prepared ->
                if (prepared.requestedAtMs != null) return ACTIVE_OVERLAP_TICK_MS
                if (!player.isPlaying) return null
                val duration = player.duration
                if (duration == C.TIME_UNSET || duration <= 0L) return IDLE_NEAR_WINDOW_TICK_MS
                val remaining = duration - player.currentPosition
                val lead = (outputStartupMs ?: DEFAULT_STARTUP_MS).coerceAtMost(prepared.fadeMs / 4)
                val distanceToStart = remaining - (prepared.fadeMs + lead)
                if (distanceToStart <= 0L) return ACTIVE_OVERLAP_TICK_MS
                val speed = player.playbackParameters.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
                val realDistanceMs = (distanceToStart / speed).toLong()
                return (realDistanceMs / 2L).coerceIn(ACTIVE_OVERLAP_TICK_MS, IDLE_NEAR_WINDOW_TICK_MS)
            }
            if (!settings.crossfadeEnabled || sleepingAtBoundary || !player.isPlaying || player.repeatMode == Player.REPEAT_MODE_ONE) {
                return null
            }
            val fade = settings.crossfadeSeconds * 1000L
            val uid = player.windowUid() ?: return null
            val next = player.nextMediaItemIndex
            if (next == C.INDEX_UNSET || next == player.currentMediaItemIndex || rejected == (uid to next)) return null
            val currentSong = player.currentMediaItem?.song()
            val nextSong = player.getMediaItemAt(next).song()
            if (isConsecutiveAlbumTransition(currentSong, nextSong)) return null
            val duration = player.duration
            if (duration == C.TIME_UNSET || duration <= 0L) return UNKNOWN_DURATION_TICK_MS
            if (duration < 2 * fade) return null
            val knownNextDuration = nextSong.durationSeconds.takeIf { it.isFinite() && it > 0.0 }
            if (knownNextDuration != null && knownNextDuration * 1000.0 < 2 * fade) return null
            val remaining = duration - player.currentPosition
            if (remaining < fade - MAX_PREPARE_LAG_MS) return null
            val distanceToWindow = remaining - (fade + STANDBY_LEAD_MS)
            if (distanceToWindow <= 0L) return IDLE_NEAR_WINDOW_TICK_MS
            val speed = player.playbackParameters.speed.takeIf { it.isFinite() && it > 0f } ?: 1f
            val realDistanceMs = (distanceToWindow / speed).toLong()
            return (realDistanceMs - WINDOW_APPROACH_MARGIN_MS).coerceIn(IDLE_NEAR_WINDOW_TICK_MS, MAX_FAR_TICK_MS)
        }

    fun adopt(next: AudioPlaybackSettings) {
        if (next.crossfadeEnabled != settings.crossfadeEnabled || next.crossfadeSeconds != settings.crossfadeSeconds) invalidate()
        settings = next
        applyAudio()
        onTickRequested()
    }

    fun setSleepBoundary(value: Boolean) {
        if (value) invalidate()
        sleepingAtBoundary = value
        active.player.setPauseAtEndOfMediaItems(value)
        onTickRequested()
    }

    private fun applyAudio() {
        active.apply(settings, sleepGain, outputFocusGain)
        candidate?.lane?.apply(settings, sleepGain, outputFocusGain)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        activeReadyAtMs = elapsedRealtime().takeIf { isPlaying }
        onTickRequested()
    }

    override fun onPlaybackStateChanged(playbackState: Int) {
        onTickRequested()
    }

    /** The sink reports an estimated start of playout after the device clock first advances. */
    fun observeOutputStart(lane: PlaybackLane, onsetMs: Long) {
        val requested = candidate?.takeIf { it.lane === lane }?.requestedAtMs
            ?: activeReadyAtMs.takeIf { active === lane }
        val startup = requested?.let { onsetMs - it }?.takeIf { it in 0L..MAX_OBSERVED_STARTUP_MS } ?: return
        outputStartupMs = outputStartupMs?.let { (it + startup * 2) / 3 } ?: startup
        if (active === lane) activeReadyAtMs = null
    }

    fun resetOutputTiming() {
        outputStartupMs = null
        activeReadyAtMs = null
    }

    override fun onPlayerError(error: PlaybackException) {
        invalidate()
    }

    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
        if (playWhenReady) return
        if (reason != Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM || sleepingAtBoundary || !isCurrent()) {
            invalidate()
            return
        }
        val player = active.player
        val prepared = candidate?.takeIf { it.outgoingUid == player.windowUid() }
        val audible = prepared?.takeIf { it.outgoingStartMs != null }?.let {
            (it.lane.player.currentPosition - it.incomingStartMs).coerceAtLeast(0L)
        }
        if (prepared != null && audible != null && prepared.lane.player.isPlaying) {
            handoff(prepared, audible)
            return
        }
        // Media3 cleared playWhenReady for our temporary pause. Continue on the primary queue
        // when the other lane has stopped rendering, keeping the part of its intro already heard.
        val destination = prepared?.takeIf { it.requestedAtMs != null }?.let {
            it.nextIndex to (audible ?: 0L)
        }
        invalidate()
        if (destination != null) {
            if (audible != null && audible > 0L) {
                onAudibleFallback(AudibleHandoff(player.getMediaItemAt(destination.first).song(), destination.second, audible))
            }
            player.seekTo(destination.first, destination.second)
            resumeAfterBoundary(player)
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) invalidate()
        onTickRequested()
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        onTickRequested()
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        onTickRequested()
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) {
        invalidate()
        onTickRequested()
    }

    override fun onRepeatModeChanged(repeatMode: Int) {
        invalidate()
        onTickRequested()
    }

    override fun onPlaybackParametersChanged(playbackParameters: PlaybackParameters) {
        onTickRequested()
    }

    fun tick() {
        if (closed) return
        if (!isCurrent()) { invalidate(); return }
        val player = active.player
        val now = elapsedRealtime()
        candidate?.let { prepared ->
            if (prepared.outgoingUid != player.windowUid()) {
                reject(prepared)
                return
            }
            if (prepared.lane.player.playerError != null) {
                reject(prepared)
                return
            }
            if (prepared.requestedAtMs != null) {
                updateOverlap(prepared, now)
                return
            }
            val remaining = player.duration - player.currentPosition
            if (remaining < prepared.fadeMs - MAX_PREPARE_LAG_MS) { reject(prepared); return }
            val lead = (outputStartupMs ?: DEFAULT_STARTUP_MS).coerceAtMost(prepared.fadeMs / 4)
            if (remaining <= prepared.fadeMs + lead && player.isPlaying && prepared.lane.player.playbackState == Player.STATE_READY) {
                val fade = crossfadeDurationMs(player.repeatMode, player.duration, prepared.lane.player.duration, prepared.fadeMs)
                if (fade != null) start(prepared) else reject(prepared)
            }
            return
        }
        if (!settings.crossfadeEnabled || sleepingAtBoundary || !player.isPlaying || player.repeatMode == Player.REPEAT_MODE_ONE) return
        val fade = settings.crossfadeSeconds * 1000L
        val uid = player.windowUid() ?: return
        val next = player.nextMediaItemIndex
        val duration = player.duration
        if (next == C.INDEX_UNSET || next == player.currentMediaItemIndex || rejected == (uid to next) || duration < 2 * fade) return
        val currentSong = player.currentMediaItem?.song()
        val nextSong = player.getMediaItemAt(next).song()
        if (isConsecutiveAlbumTransition(currentSong, nextSong)) return
        val knownNextDuration = nextSong.durationSeconds.takeIf { it.isFinite() && it > 0.0 }
        if (knownNextDuration != null && knownNextDuration * 1000.0 < 2 * fade) return
        if (duration - player.currentPosition in (fade - MAX_PREPARE_LAG_MS)..(fade + STANDBY_LEAD_MS)) {
            prepare(player, uid, next, fade)
        }
    }

    private fun prepare(player: ExoPlayer, uid: Any, next: Int, fade: Long): Boolean {
        val timeline = player.currentTimeline
        if (timeline.windowCount != player.mediaItemCount) return false
        val lane = createStandby()
        candidate = Candidate(uid, next, lane, fade)
        val queue = List(player.mediaItemCount, player::getMediaItemAt)
        lane.transitionGain = 0f
        lane.player.setMediaItems(queue, next, 0L)
        lane.player.repeatMode = player.repeatMode
        if (player.shuffleModeEnabled) {
            val order = readShuffleOrder(timeline)
            lane.player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, elapsedRealtime()))
            lane.player.shuffleModeEnabled = true
        }
        lane.player.playbackParameters = player.playbackParameters
        lane.apply(settings, sleepGain, outputFocusGain)
        lane.player.prepare()
        return true
    }

    private fun start(prepared: Candidate) {
        prepared.requestedAtMs = elapsedRealtime()
        prepared.incomingStartMs = prepared.lane.player.currentPosition
        // A slow tick at the natural boundary must not publish the incoming item twice.
        active.player.setPauseAtEndOfMediaItems(true)
        prepared.lane.player.play()
        onTickRequested()
    }

    private fun updateOverlap(prepared: Candidate, now: Long) {
        val outgoing = active.player
        val incoming = prepared.lane.player
        val requested = prepared.requestedAtMs ?: return
        val startupExpired = now - requested > MAX_START_LAG_MS
        if (!incoming.isPlaying || !outgoing.isPlaying) {
            if (startupExpired || prepared.outgoingStartMs != null) {
                reject(prepared)
            }
            return
        }
        val outgoingPosition = outgoing.currentPosition
        val audible = (incoming.currentPosition - prepared.incomingStartMs).coerceAtLeast(0L)
        if (prepared.outgoingStartMs == null && audible == 0L) {
            if (startupExpired) {
                reject(prepared)
            }
            return
        }
        val firstPosition = prepared.outgoingStartMs ?: (outgoingPosition - audible).coerceAtLeast(0L).also {
            prepared.outgoingStartMs = it
        }
        val outgoingElapsed = (outgoingPosition - firstPosition).coerceAtLeast(0L)
        // Finish at the real media end. A startup estimate that lands early widens the overlap
        // by its error while keeping the outgoing tail and the incoming introduction intact.
        val fraction = outgoingElapsed / (outgoing.duration - firstPosition).coerceAtLeast(1L).toFloat()
        if (fraction >= 1f) {
            handoff(prepared, audible)
            return
        }
        val (oldGain, nextGain) = crossfadeGains(fraction)
        active.transitionGain = oldGain
        prepared.lane.transitionGain = nextGain
    }

    private fun handoff(prepared: Candidate, audible: Long) {
        val incoming = prepared.lane
        val song = incoming.player.currentMediaItem?.song() ?: return reject(prepared)
        val retired = active
        retired.player.removeListener(this)
        retired.transitionGain = 0f
        candidate = null
        rejected = null
        active = incoming
        activeReadyAtMs = null
        incoming.player.setPauseAtEndOfMediaItems(sleepingAtBoundary)
        incoming.player.preloadConfiguration = ExoPlayer.PreloadConfiguration(3_000_000L)
        incoming.player.addListener(this)
        incoming.transitionGain = 1f
        onHandoff(incoming, AudibleHandoff(song, incoming.player.currentPosition, audible))
        onTickRequested()
        retired.player.release()
    }

    fun invalidate() {
        rejected = null
        releaseStandby()
    }

    private fun reject(prepared: Candidate) {
        releaseStandby()
        rejected = prepared.outgoingUid to prepared.nextIndex
    }

    private fun releaseStandby() {
        val stale = candidate
        candidate = null
        active.transitionGain = 1f
        if (stale?.requestedAtMs != null) {
            active.player.setPauseAtEndOfMediaItems(sleepingAtBoundary)
        }
        stale?.lane?.player?.release()
    }

    override fun close() {
        if (closed) return
        closed = true
        invalidate()
        active.player.removeListener(this)
    }

    companion object {
        private const val ACTIVE_OVERLAP_TICK_MS = 12L
        private const val IDLE_NEAR_WINDOW_TICK_MS = 175L
        private const val UNKNOWN_DURATION_TICK_MS = 1_000L
        private const val WINDOW_APPROACH_MARGIN_MS = 500L
        private const val MAX_FAR_TICK_MS = 30_000L
        private const val STANDBY_LEAD_MS = 3_000L
        private const val DEFAULT_STARTUP_MS = 120L
        private const val MAX_OBSERVED_STARTUP_MS = 650L
        private const val MAX_PREPARE_LAG_MS = 450L
        private const val MAX_START_LAG_MS = 450L
    }
}

private fun readShuffleOrder(timeline: Timeline): IntArray {
    var index = timeline.getFirstWindowIndex(true)
    return IntArray(timeline.windowCount) {
        index.also { index = timeline.getNextWindowIndex(index, Player.REPEAT_MODE_OFF, true) }
    }
}
