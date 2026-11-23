package com.arcinks.flaretune.playback

import androidx.media3.common.C
import androidx.media3.common.PlaybackException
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
        val targetPositionMs: Long,
        var manualDeadlineMs: Long? = null,
        var requestedAtMs: Long? = null,
        var outgoingStartMs: Long? = null,
        var incomingStartMs: Long = 0L,
    ) {
        val isManual get() = manualDeadlineMs != null
    }

    private data class ManualCut(
        val nextIndex: Int,
        val positionMs: Long,
        val startMs: Long,
    )

    var active: PlaybackLane = first
        private set
    private var candidate: Candidate? = null
    private var cut: ManualCut? = null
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

    init { first.player.addListener(this) }

    val nextTickMs get() = if (candidate != null || cut != null) 12L else 175L
    val pendingManualIndex get() = candidate?.takeIf { it.isManual }?.nextIndex ?: cut?.nextIndex

    fun adopt(next: AudioPlaybackSettings) {
        if (next.crossfadeEnabled != settings.crossfadeEnabled || next.crossfadeSeconds != settings.crossfadeSeconds) invalidate()
        settings = next
        applyAudio()
    }

    fun setSleepBoundary(value: Boolean) {
        if (value) invalidate()
        sleepingAtBoundary = value
        active.player.setPauseAtEndOfMediaItems(value)
    }

    private fun applyAudio() {
        active.apply(settings, sleepGain, focusGain)
        candidate?.lane?.apply(settings, sleepGain, focusGain)
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        activeReadyAtMs = elapsedRealtime().takeIf { isPlaying }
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
        val target = manualDestination()
        invalidate()
        if (target != null && isCurrent() && active.player.playWhenReady) {
            active.player.seekTo(target.first, target.second)
            active.player.prepare()
        }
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
        val manual = manualDestination()
        val destination = manual ?: prepared?.takeIf { it.requestedAtMs != null }?.let {
            it.nextIndex to (it.targetPositionMs + (audible ?: 0L))
        }
        invalidate()
        if (destination != null) {
            if (manual == null && audible != null && audible > 0L) {
                onAudibleFallback(AudibleHandoff(player.getMediaItemAt(destination.first).song(), destination.second, audible))
            }
            player.seekTo(destination.first, destination.second)
            resumeAfterBoundary(player)
        }
    }

    override fun onTimelineChanged(timeline: Timeline, reason: Int) {
        if (reason == Player.TIMELINE_CHANGE_REASON_PLAYLIST_CHANGED) invalidate()
    }

    override fun onShuffleModeEnabledChanged(shuffleModeEnabled: Boolean) = invalidate()
    override fun onRepeatModeChanged(repeatMode: Int) = invalidate()

    fun manualSeek(index: Int, positionMs: Long): Boolean {
        val outgoing = active.player
        if (
            closed || !isCurrent() || !outgoing.isPlaying || sleepingAtBoundary ||
            index !in 0 until outgoing.mediaItemCount || index == outgoing.currentMediaItemIndex ||
            outgoing.repeatMode == Player.REPEAT_MODE_ONE || outgoing.duration in 1 until 2 * MANUAL_FADE_MS
        ) {
            return false
        }
        val targetSeconds = outgoing.getMediaItemAt(index).song().durationSeconds
        if (targetSeconds.isFinite() && targetSeconds > 0.0 && targetSeconds * 1000.0 < 2 * MANUAL_FADE_MS) return false
        val uid = outgoing.windowUid() ?: return false
        val position = if (positionMs == C.TIME_UNSET) 0L else positionMs.coerceAtLeast(0L)
        val deadline = elapsedRealtime() + MANUAL_PREPARE_MS
        val warm = candidate
        if (warm != null && warm.outgoingUid == uid && warm.requestedAtMs == null &&
            warm.nextIndex == index && warm.targetPositionMs == position) {
            warm.fadeMs = MANUAL_FADE_MS
            warm.manualDeadlineMs = deadline
        } else {
            invalidate()
            if (!prepare(outgoing, uid, index, MANUAL_FADE_MS, position, deadline)) return false
        }
        outgoing.setPauseAtEndOfMediaItems(true)
        onTickRequested()
        return true
    }

    private fun manualDestination(): Pair<Int, Long>? =
        candidate?.takeIf { it.isManual }?.let { it.nextIndex to it.targetPositionMs }
            ?: cut?.let { it.nextIndex to it.positionMs }

    fun tick() {
        if (closed) return
        if (!isCurrent()) { invalidate(); return }
        val player = active.player
        val now = elapsedRealtime()
        cut?.let { updateManualCut(player, it, now); return }
        candidate?.let { prepared ->
            if (prepared.outgoingUid != player.windowUid()) {
                reject(prepared)
                return
            }
            if (prepared.lane.player.playerError != null) {
                fallback(prepared, now)
                return
            }
            if (prepared.requestedAtMs != null) {
                updateOverlap(prepared, now)
                return
            }
            if (prepared.isManual) {
                if (player.isPlaying && prepared.lane.player.playbackState == Player.STATE_READY) {
                    val fade = crossfadeDurationMs(player.repeatMode, player.duration, prepared.lane.player.duration, prepared.fadeMs)
                    if (fade != null) start(prepared) else {
                        reject(prepared)
                        player.seekTo(prepared.nextIndex, prepared.targetPositionMs)
                    }
                } else if (now >= requireNotNull(prepared.manualDeadlineMs)) {
                    fallback(prepared, now)
                }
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
        val knownNextDuration = player.getMediaItemAt(next).song().durationSeconds.takeIf { it.isFinite() && it > 0.0 }
        if (knownNextDuration != null && knownNextDuration * 1000.0 < 2 * fade) return
        if (duration - player.currentPosition in (fade - MAX_PREPARE_LAG_MS)..(fade + STANDBY_LEAD_MS)) {
            prepare(player, uid, next, fade)
        }
    }

    private fun prepare(player: ExoPlayer, uid: Any, next: Int, fade: Long, position: Long = 0L, manualDeadline: Long? = null): Boolean {
        val timeline = player.currentTimeline
        if (timeline.windowCount != player.mediaItemCount) return false
        val lane = createStandby()
        candidate = Candidate(uid, next, lane, fade, position, manualDeadline)
        val queue = List(player.mediaItemCount, player::getMediaItemAt)
        lane.transitionGain = 0f
        lane.player.setMediaItems(queue, next, position)
        lane.player.repeatMode = player.repeatMode
        if (player.shuffleModeEnabled) {
            val order = readShuffleOrder(timeline)
            lane.player.setShuffleOrder(ShuffleOrder.DefaultShuffleOrder(order, elapsedRealtime()))
            lane.player.shuffleModeEnabled = true
        }
        lane.player.playbackParameters = player.playbackParameters
        lane.apply(settings, sleepGain, focusGain)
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
                fallback(prepared, now)
            }
            return
        }
        val outgoingPosition = outgoing.currentPosition
        val audible = (incoming.currentPosition - prepared.incomingStartMs).coerceAtLeast(0L)
        if (prepared.outgoingStartMs == null && audible == 0L) {
            if (startupExpired) {
                fallback(prepared, now)
            }
            return
        }
        val firstPosition = prepared.outgoingStartMs ?: (outgoingPosition - audible).coerceAtLeast(0L).also {
            prepared.outgoingStartMs = it
        }
        val outgoingElapsed = (outgoingPosition - firstPosition).coerceAtLeast(0L)
        // Finish at the real media end. A startup estimate that lands early widens the overlap
        // by its error while keeping the outgoing tail and the incoming introduction intact.
        val fraction = if (prepared.isManual) minOf(audible, outgoingElapsed) / prepared.fadeMs.toFloat()
            else outgoingElapsed / (outgoing.duration - firstPosition).coerceAtLeast(1L).toFloat()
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
        retired.player.release()
    }

    private fun updateManualCut(player: ExoPlayer, manual: ManualCut, now: Long) {
        val progress = ((now - manual.startMs) / MANUAL_FADE_MS.toFloat()).coerceIn(0f, 1f)
        active.transitionGain = 1f - progress
        if (progress < 1f) return
        cut = null
        player.setPauseAtEndOfMediaItems(sleepingAtBoundary)
        player.seekTo(manual.nextIndex, manual.positionMs)
        active.transitionGain = 1f
    }

    /** If a second decoder is unavailable, complete a short fade-out before changing the item. */
    private fun fallback(prepared: Candidate, now: Long) {
        reject(prepared)
        if (prepared.isManual && active.player.playWhenReady) {
            cut = ManualCut(prepared.nextIndex, prepared.targetPositionMs, now)
            active.player.setPauseAtEndOfMediaItems(true)
        }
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
        val staleCut = cut
        cut = null
        val stale = candidate
        candidate = null
        active.transitionGain = 1f
        if (stale?.requestedAtMs != null || stale?.isManual == true || staleCut != null) {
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
        private const val MANUAL_FADE_MS = 300L
        private const val MANUAL_PREPARE_MS = 400L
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
