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
import androidx.compose.ui.test.performScrollTo
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.LyricTimelineDialog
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
    private var loads = 0
    private var closes = 0
    private var saved = 0

    private fun show(conflictOnce: Boolean = false) {
        rule.setContent {
            FlareTuneTheme {
                LyricTimelineDialog(Song("song", "Current song", audioUrl = "https://music.example/song"), 2100,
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
                    onDismiss = { closes++ }, onSaved = { saved++ })
            }
        }
    }

    @Test fun previewCanBeCancelledWithoutWriting() {
        show()
        rule.onNodeWithText("50 ms earlier").performClick()
        rule.onNodeWithText("0:01.950").performScrollTo().assertIsDisplayed()
        capturePreview()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle {
            assertEquals(1, closes)
            assertEquals(emptyList<Pair<Int, String>>(), mutations)
        }
    }

    private fun capturePreview() {
        val directory = File(checkNotNull(System.getProperty("flaretune.screenshots.dir"))).apply { mkdirs() }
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
        rule.onNodeWithText("50 ms later").performClick()
        rule.onNodeWithTag("lyric_timeline_save").performClick()
        rule.onNodeWithTag("lyric_timeline_save").assertIsNotEnabled()
        rule.onNodeWithText("Try again").performScrollTo().performClick()
        rule.onNodeWithText("0:02.050").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf(50 to "version-1"), mutations) }
        rule.onNodeWithTag("lyric_timeline_save").performClick()
        rule.runOnIdle {
            assertEquals(listOf(50 to "version-1", 50 to "version-2"), mutations)
            assertEquals(1, saved)
        }
    }
}
