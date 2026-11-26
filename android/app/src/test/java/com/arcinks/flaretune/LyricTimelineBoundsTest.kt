package com.arcinks.flaretune

import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricWord
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricTimelineBoundsTest {
    @Test fun successiveOffsetsCanBringTheFirstLineExactlyToZero() {
        val afterFirstOffset = 0.300 - 0.100
        val timeline = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("First line", timeSeconds = afterFirstOffset),
        )))
        assertTrue(timeline.allows(-200))
        assertFalse(timeline.allows(-201))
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

    @Test fun realSubMillisecondOverflowIsStillOutOfBounds() {
        val early = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("First line", timeSeconds = 0.1999999),
        )))
        val late = LyricTimeline("revision", LyricDocument(lines = listOf(
            LyricLine("Last line", timeSeconds = 86399.8000001),
        )))
        assertFalse(early.allows(-200))
        assertFalse(late.allows(200))
    }
}
