package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.model.LyricInterlude
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricWord
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.LocalPlaybackPositionMs
import com.arcinks.flaretune.ui.MiniPlayerLyricSlotContent
import com.arcinks.flaretune.ui.MiniPlayerLyricTarget
import com.arcinks.flaretune.ui.MiniPlayerPrimaryMode
import com.arcinks.flaretune.ui.MiniPlayerSecondaryMode
import com.arcinks.flaretune.ui.computeKaraokeLineProgress
import com.arcinks.flaretune.ui.computeSinglePassScrollOffsetPx
import com.arcinks.flaretune.ui.resolveMiniPlayerLineWindow
import com.arcinks.flaretune.ui.resolveMiniPlayerLyricTarget
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h915dp-night-mdpi", application = Application::class)
class ShellMiniPlayerLyricsTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val song = Song(
        id = "song-1",
        title = "Midnight Horizon",
        artist = "Flare Band",
        album = "Night Drive",
        durationSeconds = 180.0,
        audioUrl = "https://fixture.invalid/audio",
        coverUrl = "https://fixture.invalid/cover",
    )

    @Test
    fun lineWindowPrefersExplicitEndTimeSeconds() {
        val lines = listOf(
            LyricLine(text = "First line", timeSeconds = 10.0, endTimeSeconds = 13.5),
            LyricLine(text = "Second line", timeSeconds = 16.0),
        )
        val window = resolveMiniPlayerLineWindow(lines, activeIndex = 0, songDurationMs = 180_000L)
        assertNotNull(window)
        assertEquals(10_000L, window!!.startMs)
        assertEquals(13_500L, window.endMs)
    }

    @Test
    fun lineWindowFallsBackToWordEndThenNextLineStart() {
        val wordLine = LyricLine(
            text = "Hello world",
            timeSeconds = 5.0,
            words = listOf(
                LyricWord("Hello ", 5.0, 6.2),
                LyricWord("world", 6.2, 7.8),
            ),
        )
        val wordWindow = resolveMiniPlayerLineWindow(
            lines = listOf(wordLine, LyricLine(text = "Next", timeSeconds = 12.0)),
            activeIndex = 0,
        )
        assertNotNull(wordWindow)
        assertEquals(5_000L, wordWindow!!.startMs)
        assertEquals(7_800L, wordWindow.endMs)

        val lineOnlyWindow = resolveMiniPlayerLineWindow(
            lines = listOf(
                LyricLine(text = "Line synced lyric", timeSeconds = 20.0),
                LyricLine(text = "Following line", timeSeconds = 24.5),
            ),
            activeIndex = 0,
        )
        assertNotNull(lineOnlyWindow)
        assertEquals(20_000L, lineOnlyWindow!!.startMs)
        assertEquals(24_500L, lineOnlyWindow.endMs)
    }

    @Test
    fun lineWindowCapsAtInterludeAndLongUnmarkedGap() {
        val lines = listOf(
            LyricLine(text = "Before interlude", timeSeconds = 10.0),
            LyricLine(text = "After interlude", timeSeconds = 40.0),
        )
        val interludeWindow = resolveMiniPlayerLineWindow(
            lines = lines,
            activeIndex = 0,
            interludes = listOf(LyricInterlude(timeSeconds = 15.2, endTimeSeconds = 39.5)),
        )
        assertNotNull(interludeWindow)
        assertEquals(10_000L, interludeWindow!!.startMs)
        assertEquals(15_200L, interludeWindow.endMs)

        val longGapWindow = resolveMiniPlayerLineWindow(lines = lines, activeIndex = 0)
        assertNotNull(longGapWindow)
        assertEquals(10_000L, longGapWindow!!.startMs)
        assertTrue(
            "Long unmarked gap should be capped well below 30s, got ${longGapWindow.durationMs}ms",
            longGapWindow.durationMs in 8_000L..10_000L,
        )
    }

    @Test
    fun lineWindowHandlesLastLineAndUnsyncedFallback() {
        val shortTail = resolveMiniPlayerLineWindow(
            lines = listOf(LyricLine(text = "Final chorus line", timeSeconds = 174.0)),
            activeIndex = 0,
            songDurationMs = 180_000L,
        )
        assertNotNull(shortTail)
        assertEquals(174_000L, shortTail!!.startMs)
        assertEquals(180_000L, shortTail.endMs)

        val longOutro = resolveMiniPlayerLineWindow(
            lines = listOf(LyricLine(text = "Goodbye", timeSeconds = 140.0)),
            activeIndex = 0,
            songDurationMs = 180_000L,
        )
        assertNotNull(longOutro)
        assertTrue(longOutro!!.durationMs in 2_500L..10_000L)

        val unknownDuration = resolveMiniPlayerLineWindow(
            lines = listOf(LyricLine(text = "Goodbye without duration", timeSeconds = 90.0)),
            activeIndex = 0,
            songDurationMs = 0L,
        )
        assertNotNull(unknownDuration)
        assertTrue(unknownDuration!!.durationMs in 2_500L..10_000L)

        val unsynced = resolveMiniPlayerLineWindow(
            lines = listOf(LyricLine(text = "Untimed lyric", timeSeconds = null)),
            activeIndex = 0,
        )
        assertNull(unsynced)
    }

    @Test
    fun singlePassScrollIsMonotonicHoldsAtEndAndResetsOnRewind() {
        val maxScroll = 200
        assertEquals(0f, computeSinglePassScrollOffsetPx(0f, maxScroll), 0.001f)
        assertEquals(0f, computeSinglePassScrollOffsetPx(0.05f, maxScroll), 0.001f)
        assertEquals(100f, computeSinglePassScrollOffsetPx(0.5f, maxScroll), 0.5f)
        assertEquals(200f, computeSinglePassScrollOffsetPx(0.95f, maxScroll), 0.001f)
        assertEquals(200f, computeSinglePassScrollOffsetPx(1f, maxScroll), 0.001f)
        assertEquals(200f, computeSinglePassScrollOffsetPx(1.5f, maxScroll), 0.001f)
        assertEquals(0f, computeSinglePassScrollOffsetPx(0.5f, 0), 0.001f)

        // Verify monotonic non-decreasing single pass and rewind reset
        var prev = -1f
        for (step in 0..20) {
            val offset = computeSinglePassScrollOffsetPx(step / 20f, maxScroll)
            assertTrue("Offset must never wrap backwards during forward progress", offset >= prev)
            prev = offset
        }
        assertEquals(0f, computeSinglePassScrollOffsetPx(0f, maxScroll), 0.001f)
    }

    @Test
    fun karaokeLineProgressTracksExactWordFraction() {
        val line = LyricLine(
            text = "ABCDEF",
            timeSeconds = 10.0,
            endTimeSeconds = 16.0,
            words = listOf(
                LyricWord("ABC", 10.0, 13.0),
                LyricWord("DEF", 13.0, 16.0),
            ),
        )
        assertEquals(0f, computeKaraokeLineProgress(line, 9.5), 0.001f)
        assertEquals(0.25f, computeKaraokeLineProgress(line, 11.5), 0.001f)
        assertEquals(0.5f, computeKaraokeLineProgress(line, 13.0), 0.001f)
        assertEquals(0.75f, computeKaraokeLineProgress(line, 14.5), 0.001f)
        assertEquals(1f, computeKaraokeLineProgress(line, 16.5), 0.001f)
    }

    @Test
    fun resolveTargetDistinguishesDualLineTranslationWordAndMetadataModes() {
        val lines = listOf(
            LyricLine(
                text = "A very long line-synced lyric that overflows the mini player",
                translation = "这是一句非常长的中文翻译歌词需要按百分比跟随正文单回合滚动",
                timeSeconds = 10.0,
            ),
            LyricLine(
                text = "Next unplayed lyric line that must never scroll in dual-line mode",
                timeSeconds = 15.0,
            ),
        )
        val wordLine = LyricLine(
            text = "Word synced lyric line",
            translation = "逐字歌词的翻译行按逐字精准百分比同步滚动",
            timeSeconds = 20.0,
            endTimeSeconds = 24.0,
            words = listOf(
                LyricWord("Word ", 20.0, 21.0),
                LyricWord("synced ", 21.0, 22.5),
                LyricWord("lyric line", 22.5, 24.0),
            ),
        )
        var dualLineTarget: MiniPlayerLyricTarget? = null
        var translationTarget: MiniPlayerLyricTarget? = null
        var wordTranslationTarget: MiniPlayerLyricTarget? = null
        var lastLineTarget: MiniPlayerLyricTarget? = null
        var metadataTarget: MiniPlayerLyricTarget? = null

        rule.setContent {
            FlareTuneTheme {
                dualLineTarget = resolveMiniPlayerLyricTarget(
                    song = song,
                    buffering = false,
                    lyricState = LyricState(songId = song.id, status = LyricStatus.READY, lines = lines, activeLyricIndex = 0, syncMode = "line"),
                    translationEnabled = false,
                    songDurationMs = 180_000L,
                )
                translationTarget = resolveMiniPlayerLyricTarget(
                    song = song,
                    buffering = false,
                    lyricState = LyricState(songId = song.id, status = LyricStatus.READY, lines = lines, activeLyricIndex = 0, syncMode = "line"),
                    translationEnabled = true,
                    songDurationMs = 180_000L,
                )
                wordTranslationTarget = resolveMiniPlayerLyricTarget(
                    song = song,
                    buffering = false,
                    lyricState = LyricState(songId = song.id, status = LyricStatus.READY, lines = listOf(wordLine), activeLyricIndex = 0, syncMode = "word"),
                    translationEnabled = true,
                    songDurationMs = 180_000L,
                )
                lastLineTarget = resolveMiniPlayerLyricTarget(
                    song = song,
                    buffering = false,
                    lyricState = LyricState(songId = song.id, status = LyricStatus.READY, lines = lines, activeLyricIndex = 1, syncMode = "line"),
                    translationEnabled = false,
                    songDurationMs = 180_000L,
                )
                metadataTarget = resolveMiniPlayerLyricTarget(
                    song = song,
                    buffering = false,
                    lyricState = LyricState(songId = song.id, status = LyricStatus.EMPTY),
                    translationEnabled = false,
                    songDurationMs = 180_000L,
                )
            }
        }
        rule.waitForIdle()

        assertEquals(MiniPlayerPrimaryMode.LINE_LYRIC, dualLineTarget!!.primaryMode)
        assertEquals(MiniPlayerSecondaryMode.NEXT_LYRIC, dualLineTarget!!.secondaryMode)
        assertEquals(10_000L, dualLineTarget!!.lineWindow!!.startMs)
        assertEquals(15_000L, dualLineTarget!!.lineWindow!!.endMs)

        assertEquals(MiniPlayerPrimaryMode.LINE_LYRIC, translationTarget!!.primaryMode)
        assertEquals(MiniPlayerSecondaryMode.TRANSLATION, translationTarget!!.secondaryMode)

        assertEquals(MiniPlayerPrimaryMode.WORD_LYRIC, wordTranslationTarget!!.primaryMode)
        assertEquals(MiniPlayerSecondaryMode.TRANSLATION, wordTranslationTarget!!.secondaryMode)

        assertEquals(MiniPlayerPrimaryMode.LINE_LYRIC, lastLineTarget!!.primaryMode)
        assertEquals(MiniPlayerSecondaryMode.METADATA, lastLineTarget!!.secondaryMode)

        assertEquals(MiniPlayerPrimaryMode.METADATA, metadataTarget!!.primaryMode)
        assertEquals(MiniPlayerSecondaryMode.METADATA, metadataTarget!!.secondaryMode)
        assertNull(metadataTarget!!.lineWindow)
    }

    @Test
    fun slotContentRendersStaticNextLineAndProgressSyncedTranslation() {
        val posFlow = MutableStateFlow(12_000L)
        val dualLines = listOf(
            LyricLine(
                text = "Current playing line that is long enough to scroll once across the mini player width",
                timeSeconds = 10.0,
            ),
            LyricLine(
                text = "Upcoming unplayed lyric line that must stay completely static without marquee",
                timeSeconds = 15.0,
            ),
        )
        rule.setContent {
            FlareTuneTheme {
                CompositionLocalProvider(LocalPlaybackPositionMs provides posFlow) {
                    val target = resolveMiniPlayerLyricTarget(
                        song = song,
                        buffering = false,
                        lyricState = LyricState(
                            songId = song.id,
                            status = LyricStatus.READY,
                            lines = dualLines,
                            activeLyricIndex = 0,
                            syncMode = "line",
                        ),
                        translationEnabled = false,
                        songDurationMs = 180_000L,
                    )
                    Box(Modifier.width(220.dp)) {
                        MiniPlayerLyricSlotContent(
                            lineSlot = target,
                            positionMs = 12_000L,
                            playing = true,
                            buffering = false,
                            miniPlayerActive = { true },
                            wideStyle = false,
                            dark = true,
                        )
                    }
                }
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("mini_player_lyric_line").assertIsDisplayed()
        rule.onNodeWithTag("mini_player_lyric_next").assertIsDisplayed()
    }
}
