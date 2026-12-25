package com.arcinks.flaretune

import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricInterlude
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricWord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTimelineBoundsTest {
    @Test fun negativeOffsetsAreAllowedNearZeroForServerClamping() {
        val timeline = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("First line", timeSeconds = 0.0),
        )))
        assertTrue(timeline.allows(-50))
        assertTrue(timeline.allows(-5000))
        assertFalse(timeline.allows(-5001))
    }

    @Test fun upperBoundaryIncludesWordTimingAndOnlyToleratesFloatingPointError() {
        val lastWordEnd = 86399.80000000002
        val timeline = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("Last word", timeSeconds = 86399.7,
                words = listOf(LyricWord("word", 86399.7, lastWordEnd))),
        )))
        assertTrue(timeline.allows(200))
        assertFalse(timeline.allows(201))
    }

    @Test fun realSubMillisecondUpperOverflowIsStillOutOfBounds() {
        val late = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("Last line", timeSeconds = 86399.8000001),
        )))
        assertFalse(late.allows(200))
    }

    @Test fun calibrationLeavesOptionalInterludesForTheServerToClip() {
        val timeline = LyricTimeline("revision", LyricDocument(
            lines = listOf(LyricLine("First line", timeSeconds = 2.0)),
            interludes = listOf(LyricInterlude(0.2, 1.0), LyricInterlude(86398.0, 86399.8)),
        ))
        assertTrue(timeline.allows(-500))
        assertTrue(timeline.allows(-2000))
        assertTrue(timeline.allows(3000))
        assertTrue(timeline.allows(-5000))
        assertFalse(timeline.allows(-5001))
    }
}
