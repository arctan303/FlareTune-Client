package com.arcinks.flaretune

import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.playback.QualifiedListeningTracker
import com.arcinks.flaretune.ui.PlaybackSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackAdmissionTest {
    private fun song(id: String = "trk_kugou_1") = Song(id, "Title", "Singer", "Album", 100.0,
        "https://music.example/media/$id.mp3", language = "en", source = "kugou")

    private fun snapshot(position: Long, duration: Long = 100_000, playing: Boolean = true,
        buffering: Boolean = false) = PlaybackSnapshot(current = song(), playing = playing,
        positionMs = position, durationMs = duration, buffering = buffering)

    @Test fun tenSecondsOfRealListeningAdmitsOnceWithoutRecordingPlayHistory() {
        val admitted = mutableListOf<String>()
        val qualified = mutableListOf<String>()
        val tracker = QualifiedListeningTracker(onAdmitted = { admitted += it.id }, onQualified = { qualified += it.id })
        for (time in 0L..9_000L step 1000) tracker.observe(snapshot(time))
        assertTrue(admitted.isEmpty())
        assertTrue(qualified.isEmpty())
        tracker.observe(snapshot(10_000))
        assertEquals(listOf("trk_kugou_1"), admitted)
        assertTrue(qualified.isEmpty())
        for (time in 11_000L..30_000L step 1000) tracker.observe(snapshot(time))
        assertEquals(1, admitted.size)
        assertEquals(listOf("trk_kugou_1"), qualified)
    }

    @Test fun seekingPastTheMarkWhilePlayingAdmitsWithoutCountingTheJump() {
        val admitted = mutableListOf<String>()
        val qualified = mutableListOf<String>()
        val tracker = QualifiedListeningTracker(onAdmitted = { admitted += it.id }, onQualified = { qualified += it.id })
        tracker.observe(snapshot(0))
        tracker.observe(snapshot(4_000))
        assertTrue(admitted.isEmpty())
        tracker.observe(snapshot(12_000))
        assertEquals(listOf("trk_kugou_1"), admitted)
        assertTrue(qualified.isEmpty())

        val paused = QualifiedListeningTracker(onAdmitted = { admitted += "paused" }, onQualified = {})
        paused.observe(snapshot(0))
        for (time in 1_000L..20_000L step 1000) paused.observe(snapshot(time, playing = false))
        assertFalse(admitted.contains("paused"))

        val buffering = QualifiedListeningTracker(onAdmitted = { admitted += "buffering" }, onQualified = {})
        buffering.observe(snapshot(0))
        for (time in 1_000L..20_000L step 1000) buffering.observe(snapshot(time, buffering = true))
        assertFalse(admitted.contains("buffering"))
    }

    @Test fun resumingPastTheMarkAdmitsOncePerIterationAndResetsOnTransition() {
        val admitted = mutableListOf<String>()
        val tracker = QualifiedListeningTracker(onAdmitted = { admitted += it.id }, onQualified = {})
        tracker.observe(snapshot(0))
        tracker.observe(snapshot(3_000))
        tracker.onPositionDiscontinuity()
        tracker.observe(snapshot(15_000))
        assertEquals(1, admitted.size)
        // A later discontinuity in the same iteration never re-admits.
        tracker.onPositionDiscontinuity()
        tracker.observe(snapshot(16_000))
        assertEquals(1, admitted.size)
        // The next iteration admits again after its own seek past the mark.
        tracker.onMediaItemTransition()
        tracker.observe(snapshot(0))
        tracker.onPositionDiscontinuity()
        tracker.observe(snapshot(12_000))
        assertEquals(2, admitted.size)
    }

    @Test fun pausedSeekPastTheMarkAdmitsOnResume() {
        val admitted = mutableListOf<String>()
        val tracker = QualifiedListeningTracker(onAdmitted = { admitted += it.id }, onQualified = {})
        tracker.observe(snapshot(0))
        tracker.observe(snapshot(2_000, playing = false))
        tracker.observe(snapshot(15_000, playing = false))
        assertTrue(admitted.isEmpty())
        tracker.observe(snapshot(15_000, playing = true))
        assertEquals(listOf("trk_kugou_1"), admitted)
    }

    @Test fun shortTracksAdmitAtCompletionOrHalfway() {
        val admitted = mutableListOf<String>()
        val ended = QualifiedListeningTracker(onAdmitted = { admitted += "ended" }, onQualified = {})
        ended.observe(snapshot(0, duration = 8_000))
        ended.observe(snapshot(3_000, duration = 8_000))
        ended.observe(snapshot(7_600, duration = 8_000))
        assertEquals(listOf("ended"), admitted)

        val half = QualifiedListeningTracker(onAdmitted = { admitted += "half" }, onQualified = {})
        half.observe(snapshot(0, duration = 8_000))
        for (time in 1_000L..3_000L step 1000) half.observe(snapshot(time, duration = 8_000))
        assertFalse(admitted.contains("half"))
        half.observe(snapshot(4_000, duration = 8_000))
        assertTrue(admitted.contains("half"))
    }
}
