package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Build
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.data.AndroidTranslationPreferences
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.FlareGlassDropdownMenu
import com.arcinks.flaretune.ui.FlareGlassMenuHostOverlay
import com.arcinks.flaretune.ui.FlareGlassMenuHostState
import com.arcinks.flaretune.ui.FlareGlassMenuItem
import com.arcinks.flaretune.ui.FrostedHeaderScaffold
import com.arcinks.flaretune.ui.LocalFlareGlassMenuHost
import com.arcinks.flaretune.ui.LyricTimelineBar
import com.arcinks.flaretune.ui.computeGlassMenuPlacement
import com.arcinks.flaretune.ui.theme.FlareBackdropBand
import com.arcinks.flaretune.ui.theme.FlareBackdropState
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import com.arcinks.flaretune.ui.theme.LocalBackdropFreezeProvider
import com.arcinks.flaretune.ui.theme.flareBackdropSource
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.isEdgeRefractionSupported
import com.arcinks.flaretune.ui.theme.isLiveBackdropBlurSupported
import com.arcinks.flaretune.ui.theme.rememberFlareBackdropState
import com.arcinks.flaretune.ui.theme.resolveFlareGlassSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FlareGlassSurfaceTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun surfaceStylePreferencesDefaultToFrostedRoundTripAndMigrateLegacySolid() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = AndroidTranslationPreferences(context)
        assertEquals(AppSurfaceStyle.FROSTED, prefs.readSurfaceStyle())

        for (style in AppSurfaceStyle.entries) {
            prefs.writeSurfaceStyle(style)
            assertEquals(style, prefs.readSurfaceStyle())
        }

        context.getSharedPreferences("playback_display_v1", Application.MODE_PRIVATE)
            .edit()
            .putString("surface_style", "solid")
            .commit()
        assertEquals(AppSurfaceStyle.FROSTED, prefs.readSurfaceStyle())
    }

    @Test
    fun liveBackdropBlurAndEdgeRefractionCheckApiLevelAndPowerSaveMode() {
        assertFalse(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.R, powerSaveMode = false))
        assertTrue(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.S, powerSaveMode = false))
        assertTrue(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = false))
        assertFalse(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = true))

        assertFalse(isEdgeRefractionSupported(sdkInt = Build.VERSION_CODES.S, powerSaveMode = false))
        assertFalse(isEdgeRefractionSupported(sdkInt = Build.VERSION_CODES.S_V2, powerSaveMode = false))
        assertTrue(isEdgeRefractionSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = false))
        assertFalse(isEdgeRefractionSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = true))
    }

    @Test
    fun glassSpecsPreserveHierarchyRefractionAndRestrainedLightSheen() {
        for (dark in listOf(false, true)) {
            val frosted = resolveFlareGlassSpec(AppSurfaceStyle.FROSTED, dark)
            val clear = resolveFlareGlassSpec(AppSurfaceStyle.CLEAR, dark)

            assertTrue("FROSTED blur should exceed CLEAR blur (dark=$dark)", frosted.blurRadius > clear.blurRadius)
            assertTrue("CLEAR blur should stay positive (dark=$dark)", clear.blurRadius.value > 0f)
            assertEquals("FROSTED should not apply edge refraction (dark=$dark)", 0f, frosted.refractionMaxDispDp.value, 0.001f)
            assertTrue("CLEAR should apply edge refraction (dark=$dark)", clear.refractionMaxDispDp.value > 0f)
            assertTrue(
                "FROSTED tint alpha should exceed CLEAR tint alpha (dark=$dark)",
                frosted.tintColor.alpha > clear.tintColor.alpha,
            )
        }
        val lightClear = resolveFlareGlassSpec(AppSurfaceStyle.CLEAR, dark = false)
        val lightFrosted = resolveFlareGlassSpec(AppSurfaceStyle.FROSTED, dark = false)
        assertTrue(
            "Light CLEAR tint must stay >= 0.34 alpha for legibility, was ${lightClear.tintColor.alpha}",
            lightClear.tintColor.alpha >= 0.34f,
        )
        assertTrue(
            "Light FROSTED sheen must stay restrained (<= 0.22) to avoid milky top haze, was ${lightFrosted.sheenTopAlpha}",
            lightFrosted.sheenTopAlpha <= 0.22f,
        )
    }

    @Test
    fun disabledTopBackdropSourceSkipsRecordingAndClearFlags() {
        lateinit var capturedState: FlareBackdropState
        lateinit var hostView: View
        composeRule.setContent {
            hostView = LocalView.current
            FlareTuneTheme {
                val state = rememberFlareBackdropState()
                remember(state) {
                    capturedState = state
                    state.hasRecorded = true
                    state.hasSharedBand = true
                    true
                }
                Box(
                    Modifier
                        .size(200.dp)
                        .flareBackdropSource(
                            state = state,
                            bandHeight = 120.dp,
                            band = FlareBackdropBand.TOP,
                            enabled = false,
                        ),
                ) {
                    Text("Body")
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            val bmp = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
            try {
                hostView.draw(Canvas(bmp))
            } finally {
                bmp.recycle()
            }
            assertFalse("Disabled backdrop source should clear hasRecorded", capturedState.hasRecorded)
            assertFalse("Disabled backdrop source should clear hasSharedBand", capturedState.hasSharedBand)
        }
    }

    @Test
    fun glassHeaderScaffoldAndLyricTimelineBarRenderWithoutErrors() {
        val sampleSong = Song(
            id = "song-1",
            title = "Test Track",
            artist = "Test Artist",
            album = "Test Album",
            durationSeconds = 200.0,
            audioUrl = "https://example.invalid/audio.mp3",
        )
        val sampleDoc = LyricDocument(
            lines = listOf(LyricLine(text = "Line 1", timeSeconds = 5.0)),
            syncMode = "line",
        )
        composeRule.setContent {
            FlareTuneTheme(surfaceStyle = AppSurfaceStyle.CLEAR) {
                CompositionLocalProvider(LocalBackdropFreezeProvider provides { false }) {
                    FrostedHeaderScaffold(
                        topInset = 0.dp,
                        glassHeader = true,
                        backdropActive = true,
                        headerContent = {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .height(48.dp)
                                    .flareGlassSurface(shape = CircleShape),
                            ) {
                                Text("Search")
                            }
                        },
                        bodyContent = {
                            LyricTimelineBar(
                                song = sampleSong,
                                playing = false,
                                onTogglePlay = {},
                                load = { LyricTimeline(etag = "e1", document = sampleDoc) },
                                save = { _, _ -> LyricTimelineSave },
                                onPreviewDeltaChange = {},
                                onDismiss = {},
                                onSaved = {},
                            )
                        },
                    )
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("lyric_timeline_bar").assertExists()
    }

    @Test
    fun glassMenuPlacementAlignsFlipsAndClampsWithinHostBounds() {
        val host = IntSize(width = 1000, height = 800)
        val menu = IntSize(width = 240, height = 220)

        val topLeft = computeGlassMenuPlacement(
            anchorInHost = Rect(20f, 40f, 120f, 96f),
            menuSize = menu,
            hostSize = host,
            gapPx = 8,
            edgePadPx = 12,
            topPadPx = 16,
            bottomPadPx = 20,
        )
        assertFalse(topLeft.openUpward)
        assertFalse(topLeft.alignEnd)
        assertEquals(20, topLeft.offset.x)
        assertEquals(104, topLeft.offset.y)

        val topRight = computeGlassMenuPlacement(
            anchorInHost = Rect(880f, 40f, 995f, 96f),
            menuSize = menu,
            hostSize = host,
            gapPx = 8,
            edgePadPx = 12,
            topPadPx = 16,
            bottomPadPx = 20,
        )
        assertFalse(topRight.openUpward)
        assertTrue(topRight.alignEnd)
        assertEquals(748, topRight.offset.x)
        assertEquals(104, topRight.offset.y)

        val bottomRight = computeGlassMenuPlacement(
            anchorInHost = Rect(840f, 700f, 960f, 756f),
            menuSize = menu,
            hostSize = host,
            gapPx = 8,
            edgePadPx = 12,
            topPadPx = 16,
            bottomPadPx = 20,
        )
        assertTrue(bottomRight.openUpward)
        assertTrue(bottomRight.alignEnd)
        assertEquals(720, bottomRight.offset.x)
        assertEquals(472, bottomRight.offset.y)
    }

    @Test
    fun glassDropdownMenuDispatchesSelectionViaInWindowHostAndFallback() {
        var inWindowPicked = ""
        composeRule.setContent {
            FlareTuneTheme {
                val hostState = remember { FlareGlassMenuHostState() }
                var open by remember { mutableStateOf(true) }
                CompositionLocalProvider(LocalFlareGlassMenuHost provides hostState) {
                    Box(Modifier.size(400.dp)) {
                        FlareGlassDropdownMenu(
                            expanded = open,
                            onDismissRequest = { open = false },
                            anchorBoundsInWindow = Rect(240f, 40f, 340f, 88f),
                        ) {
                            FlareGlassMenuItem(
                                text = { Text("YouTube Music") },
                                selected = true,
                                onClick = {
                                    inWindowPicked = "youtube"
                                    open = false
                                },
                                modifier = Modifier.testTag("menu_yt"),
                            )
                        }
                        FlareGlassMenuHostOverlay(
                            hostState = hostState,
                            topInset = 0.dp,
                            bottomInset = 0.dp,
                        )
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("menu_yt").performClick()
        composeRule.waitForIdle()
        assertEquals("youtube", inWindowPicked)
    }

    @Test
    fun glassDropdownMenuFallbackDispatchesSelectionWithoutHost() {
        var fallbackPicked = ""
        composeRule.setContent {
            FlareTuneTheme {
                var open by remember { mutableStateOf(true) }
                CompositionLocalProvider(LocalFlareGlassMenuHost provides null) {
                    Box(Modifier.size(400.dp)) {
                        FlareGlassDropdownMenu(
                            expanded = open,
                            onDismissRequest = { open = false },
                            anchorBoundsInWindow = Rect.Zero,
                        ) {
                            FlareGlassMenuItem(
                                text = { Text("Kugou") },
                                selected = false,
                                onClick = {
                                    fallbackPicked = "kugou"
                                    open = false
                                },
                                modifier = Modifier.testTag("fallback_menu_kg"),
                            )
                        }
                    }
                }
            }
        }
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("fallback_menu_kg").performClick()
        composeRule.waitForIdle()
        assertEquals("kugou", fallbackPicked)
    }
}
