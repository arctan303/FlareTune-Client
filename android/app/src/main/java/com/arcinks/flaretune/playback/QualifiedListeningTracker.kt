package com.arcinks.flaretune.playback

import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.PlaybackSnapshot

/**
 * History and statistics use the same audible time. Sample at most one second apart.
 * The shorter admission clock (10s, or a seek to/past 10s while playing) stays independent
 * from the 30s history qualification so admitting a track never records a play event.
 */
internal class QualifiedListeningTracker(
    private val onAdmitted: (Song) -> Unit = {},
    private val onQualified: (Song) -> Unit,
) {
    private var songId: String? = null
    private var lastPosition: Long? = null
    private var wasPlaying = false
    private var accumulatedMs = 0L
    private var recorded = false
    private var admitted = false

    fun onMediaItemTransition() {
        songId = null
        lastPosition = null
        wasPlaying = false
        accumulatedMs = 0
        recorded = false
        admitted = false
    }

    /** A standby decoder only contributes time after it became audible during an overlap. */
    fun seedAudibleHandoff(handoff: AudibleHandoff) {
        songId = handoff.song.id
        lastPosition = handoff.positionMs
        wasPlaying = true
        accumulatedMs = handoff.audibleMs.coerceIn(0L, handoff.positionMs)
    }

    /** A user seek discards the discontinuity, retaining already heard time in this iteration. */
    fun onPositionDiscontinuity() { lastPosition = null; wasPlaying = false }

    fun observe(snapshot: PlaybackSnapshot) {
        val song = snapshot.current
        if (song == null || song.id.isBlank()) { onMediaItemTransition(); return }
        val playing = snapshot.playing && !snapshot.buffering && !snapshot.failed
        val position = snapshot.positionMs.coerceAtLeast(0)
        if (songId != song.id) {
            onMediaItemTransition()
            songId = song.id
            lastPosition = position
            wasPlaying = playing
            return
        }
        val previousPosition = lastPosition
        val duration = snapshot.durationMs.takeIf { it > 0 }
            ?: (song.durationSeconds * 1000).takeIf { it.isFinite() && it > 0 }?.toLong() ?: 0
        val previous = previousPosition?.takeIf { playing && wasPlaying }
        val delta = if (previous != null) position - previous else 0L
        // Matches Web's positive <1.5s progress rule; jumps and pauses never add listening time.
        if (delta in 1..1499) accumulatedMs += delta
        if (!admitted && playing) {
            val shortTrackDone = duration in 1 until ADMIT_THRESHOLD_MS &&
                (position >= duration - 500 || accumulatedMs.toDouble() >= duration * .5)
            if (position >= ADMIT_THRESHOLD_MS || accumulatedMs >= ADMIT_THRESHOLD_MS || shortTrackDone) {
                admitted = true
                onAdmitted(song)
            }
        }
        if (!recorded && previous != null) {
            if (accumulatedMs >= 30_000 || (duration in 1..59_999 && accumulatedMs.toDouble() >= duration * .5)) {
                recorded = true
                onQualified(song)
            }
        }
        lastPosition = position
        wasPlaying = playing
    }

    private companion object {
        const val ADMIT_THRESHOLD_MS = 10_000L
    }
}
