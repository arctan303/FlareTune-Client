package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.LyricTimelineBar
import com.arcinks.flaretune.ui.resolvePagerIndicatorDotFraction
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LyricTimelineDialogTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val mutations = mutableListOf<Pair<Int, String>>()
    private val previewDeltas = mutableListOf<Int>()
    private var loads = 0
    private var closes = 0
    private var saved = 0

    private fun show(conflictOnce: Boolean = false) {
        rule.setContent {
            FlareTuneTheme {
                LyricTimelineBar(
                    song = Song("song", "Current song", audioUrl = "https://music.example/song"),
                    playing = true,
                    onTogglePlay = {},
                    load = {
                        loads++
                        LyricTimeline("version-$loads", LyricDocument(syncMode = "line",
                            lines = listOf(LyricLine("Line", timeSeconds = 2.0))))
                    },
                    save = { deltaMs, etag ->
                        mutations += deltaMs to etag
                        if (conflictOnce && mutations.size == 1) throw ApiFailure(Failure.REQUEST, 409)
                        LyricTimelineSave(offlineCopyUpdated = true)
                    },
                    onPreviewDeltaChange = { previewDeltas += it },
                    onDismiss = { closes++ },
                    onSaved = { saved++ },
                )
            }
        }
    }

    @Test fun previewEmitsLiveOffsetAndCanBeCancelledWithoutWriting() {
        show()
        rule.onNodeWithTag("lyric_timeline_earlier").performClick()
        rule.onNodeWithText("50 ms earlier").assertIsDisplayed()
        rule.onNodeWithText("Saving updates the lyrics shown to everyone on this instance.").assertDoesNotExist()
        rule.runOnIdle { assertEquals(-50, previewDeltas.last()) }
        capturePreview()
        rule.onNodeWithTag("lyric_timeline_cancel").performClick()
        rule.runOnIdle {
            assertEquals(1, closes)
            assertEquals(emptyList<Pair<Int, String>>(), mutations)
        }
    }

    @Test fun pagerIndicatorDotFractionTracksContinuousScrollOffset() {
        assertEquals(1f, resolvePagerIndicatorDotFraction(3, 0, 0f, 0), 0.001f)
        assertEquals(0f, resolvePagerIndicatorDotFraction(3, 0, 0f, 1), 0.001f)
        assertEquals(0.75f, resolvePagerIndicatorDotFraction(3, 0, 0.25f, 0), 0.001f)
        assertEquals(0.25f, resolvePagerIndicatorDotFraction(3, 0, 0.25f, 1), 0.001f)
        assertEquals(0.5f, resolvePagerIndicatorDotFraction(3, 0, 0.5f, 0), 0.001f)
        assertEquals(0.5f, resolvePagerIndicatorDotFraction(3, 0, 0.5f, 1), 0.001f)
        assertEquals(0f, resolvePagerIndicatorDotFraction(3, 0, 0.5f, 2), 0.001f)
        assertEquals(1f, resolvePagerIndicatorDotFraction(3, 2, 0.4f, 2), 0.001f)
    }

    private fun capturePreview() {
        val dir = System.getProperty("flaretune.screenshots.dir") ?: return
        val directory = File(dir).apply { mkdirs() }
        rule.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().last { it.isShown && it.width > 0 && it.height > 0 }
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(directory, "lyric-timeline-preview.png").outputStream().use {
                bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            }
        }
    }

    @Test fun conflictKeepsTheAdjustmentForReviewBeforeSavingTheFreshVersion() {
        show(conflictOnce = true)
        rule.onNodeWithTag("lyric_timeline_later").performClick()
        rule.onNodeWithText("50 ms later").assertIsDisplayed()
        rule.onNodeWithTag("lyric_timeline_save").performClick()
        rule.onNodeWithTag("lyric_timeline_save").assertIsNotEnabled()
        rule.onNodeWithTag("lyric_timeline_retry").performClick()
        rule.onNodeWithText("50 ms later").assertIsDisplayed()
        rule.runOnIdle {
            assertEquals(listOf(50 to "version-1"), mutations)
            assertEquals(50, previewDeltas.last())
        }
        rule.onNodeWithTag("lyric_timeline_save").performClick()
        rule.runOnIdle {
            assertEquals(listOf(50 to "version-1", 50 to "version-2"), mutations)
            assertEquals(1, saved)
        }
    }
}
