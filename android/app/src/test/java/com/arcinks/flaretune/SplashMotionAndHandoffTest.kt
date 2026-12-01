package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.data.AppThemeMode
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.ClientActions
import com.arcinks.flaretune.ui.ClientApp
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.LibraryTab
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.SplashApertureMath
import com.arcinks.flaretune.ui.SplashHandoffMetrics
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private class NoopSplashActions : ClientActions {
    override fun navigate(destination: MainDestination) {}
    override fun loadMoreAlbums() {}
    override fun openAlbum(album: Album) {}
    override fun closeAlbum() {}
    override fun login(instanceUrl: String, username: String, password: String) {}
    override fun changePassword(currentPassword: String, newPassword: String) {}
    override fun logout() {}
    override fun search(query: String) {}
    override fun selectTab(tab: LibraryTab) {}
    override fun refresh() {}
    override fun loadMore() {}
    override fun playSong(song: Song) {}
    override fun togglePlay() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun selectQueueItem(index: Int) {}
    override fun retryPlayback() {}
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-night-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SplashMotionAndHandoffTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private fun drawDecorAndSampleCornerPixel(): Int {
        var pixel = 0
        rule.runOnIdle {
            val decor = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(
                decor.width.coerceAtLeast(16),
                decor.height.coerceAtLeast(16),
                Bitmap.Config.ARGB_8888,
            )
            decor.draw(Canvas(bmp))
            pixel = bmp.getPixel(4, 4)
            bmp.recycle()
        }
        return pixel
    }

    @Test
    fun splashApertureMath_frame0MatchesRestIconGeometry() {
        val unitScale = 288f / 108f
        val frame = SplashApertureMath.evaluate(
            beatProgress = 0f,
            openProgress = 0f,
            unitScale = unitScale,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        assertEquals(25.5f * unitScale, frame.ringRadiusPx, 0.01f)
        assertEquals(0f, frame.apertureHoleRadiusPx, 0.001f)
        assertEquals(1f, frame.scrimAlpha, 0.001f)
        assertEquals(0f, frame.ringRotationDeg, 0.001f)
        assertEquals(28f, frame.ringGapDeg, 0.001f)
        assertEquals(5.4f * unitScale, frame.ringStrokeWidthPx, 0.01f)
        assertEquals(1f, frame.ringAlpha, 0.001f)
        assertEquals(1f, frame.noteAlpha, 0.001f)
        assertEquals(0f, frame.noteBounce, 0.001f)
        assertEquals(0f, frame.noteLiftPx, 0.001f)
    }

    @Test
    fun splashApertureMath_spinUpCarriesMomentumAndPerksNote() {
        val mid = SplashApertureMath.evaluate(
            beatProgress = 0.5f,
            openProgress = 0f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        assertEquals(27f, mid.ringRotationDeg, 0.1f)
        assertEquals(1f, mid.noteBounce, 0.01f)
        assertTrue(mid.noteLiftPx > 5f)
        assertTrue(mid.noteHeadScale > 1.07f)
        assertEquals(0f, mid.apertureHoleRadiusPx, 0.001f)

        val end = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
            extraSpinDeg = 45f,
        )
        assertEquals(117f, end.ringRotationDeg, 0.1f)
        assertEquals(0f, end.noteBounce, 0.01f)
    }

    @Test
    fun splashApertureMath_apertureBloomsSmoothlyWithoutPopClosesGapAndDissolvesNote() {
        val baseRingR = 25.5f * 2f
        val at01 = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0.01f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        // Aperture hole blooms smoothly from 0 instead of popping to full inner ring radius on frame 1.
        assertTrue(at01.apertureHoleRadiusPx > 0f)
        assertTrue(at01.apertureHoleRadiusPx < baseRingR * 0.1f)

        val at36 = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0.36f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        assertEquals(0f, at36.noteAlpha, 0.001f)
        assertTrue(at36.ringGapDeg < 5f)
        assertTrue(at36.apertureHoleRadiusPx > baseRingR)
        assertEquals(1f, at36.scrimAlpha, 0.001f)

        val at50 = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0.50f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        assertEquals(0f, at50.ringGapDeg, 0.001f)

        val end = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 1f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
        )
        assertEquals(600f, end.ringRadiusPx, 0.5f)
        assertEquals(0f, end.scrimAlpha, 0.001f)
        assertEquals(0f, end.ringAlpha, 0.001f)
        assertEquals(128f, end.ringRotationDeg, 0.1f)
    }

    @Test
    fun splashApertureMath_fallbackAndMidFlightAcceleratedFadeNeverReCoverCenter() {
        val midFallback = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0.5f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = false,
        )
        assertFalse(midFallback.useApertureCutout)
        assertEquals(0f, midFallback.apertureHoleRadiusPx, 0.001f)
        assertTrue(midFallback.scrimAlpha in 0.05f..0.95f)
        assertTrue(midFallback.ringRadiusPx > 200f)

        // Mid-flight jank after aperture has opened keeps the center hole open while fading the border.
        val midAccelerated = SplashApertureMath.evaluate(
            beatProgress = 1f,
            openProgress = 0.35f,
            unitScale = 2f,
            maxApertureRadiusPx = 600f,
            useApertureCutout = true,
            acceleratedScrimFade = 0.5f,
        )
        assertTrue(midAccelerated.apertureHoleRadiusPx > 50f)
        assertEquals(0.5f, midAccelerated.scrimAlpha, 0.05f)
    }

    @Test
    fun splashApertureMath_offCenterFreeformMaxRadiusCoversFarthestCorner() {
        val r = SplashApertureMath.computeMaxApertureRadiusPx(
            widthPx = 1000f,
            heightPx = 600f,
            centerX = 200f,
            centerY = 100f,
            extraPaddingPx = 28f,
        )
        // Farthest corner is (1000, 600) at distance hypot(800, 500) = 943.40
        assertTrue(r >= 971f)
    }

    @Test
    fun coldOpenSplash_neverDisplaysRestoringTextEvenWhenRestoreTakesLongerThanSpinUp() {
        var state by mutableStateOf(ClientUiState(screen = ClientScreen.RESTORING))
        val restoringText = rule.activity.getString(R.string.ft_restoring)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme {
                ClientApp(
                    state = state,
                    actions = NoopSplashActions(),
                    playColdOpenSplash = true,
                )
            }
        }

        // Advance well past spin-up while still in RESTORING: splash stays visible with zero text.
        rule.mainClock.advanceTimeBy(650)
        rule.waitForIdle()
        rule.onNodeWithTag("cold_open_splash").assertExists()
        assertTrue(rule.onAllNodesWithText(restoringText, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        // Once destination arrives, splash opens smoothly into the UI without lingering.
        rule.runOnIdle {
            state = ClientUiState(
                screen = ClientScreen.LIBRARY,
                destination = MainDestination.HOME,
            )
        }
        rule.mainClock.advanceTimeBy(600)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("cold_open_splash").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun launcherSplashAndNotificationDrawables_parseAndRenderNonEmptyPixels() {
        val drawables = listOf(
            R.drawable.ic_launcher,
            R.drawable.ic_splash_brand,
            R.drawable.ic_notification,
        )
        for (resId in drawables) {
            val drawable = ContextCompat.getDrawable(rule.activity, resId)
            assertTrue("Expected drawable 0x${Integer.toHexString(resId)} to load", drawable != null)
            val bmp = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            drawable!!.setBounds(0, 0, 108, 108)
            drawable.draw(canvas)
            var brightPixels = 0
            for (y in 20 until 88) {
                for (x in 20 until 88) {
                    val px = bmp.getPixel(x, y)
                    if (AndroidColor.alpha(px) > 128 && AndroidColor.red(px) > 200) {
                        brightPixels++
                    }
                }
            }
            bmp.recycle()
            assertTrue("Expected non-empty bright emblem pixels for 0x${Integer.toHexString(resId)}", brightPixels > 100)
        }
    }

    @Test
    fun coldOpenSplash_waitsForSystemRemovalBeforeCrossThemeBridgeAndFiresNullThenHandoffDraw() {
        val drawnEvents = mutableListOf<Boolean>()
        val sampleSong = Song("s1", "Midnight Stream", "FlareTune", "Signals", 195.0, "https://fixture.invalid/s1.mp3", null)
        var state by mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                destination = MainDestination.HOME,
                themeMode = AppThemeMode.LIGHT, // Opposite of -night system qualifier (#121212)
                loading = true,
                homeLibraryLoading = true,
            ),
        )
        var handoff by mutableStateOf<SplashHandoffMetrics?>(null)
        var systemSplashRemoved by mutableStateOf(false)

        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme(themeMode = state.themeMode) {
                ClientApp(
                    state = state,
                    actions = NoopSplashActions(),
                    playColdOpenSplash = true,
                    splashHandoff = handoff,
                    systemSplashRemoved = systemSplashRemoved,
                    onSplashFirstFrameDrawn = { drawnEvents += it },
                )
            }
        }

        // Frame 0 before OnExitAnimationListener: draws with null handoff & stays locked to system dark (#121212).
        rule.mainClock.advanceTimeBy(80)
        rule.waitForIdle()
        val beforeRemovalPixel = drawDecorAndSampleCornerPixel()
        assertEquals(listOf(false), drawnEvents)
        assertTrue(
            "Expected scrim to remain locked to system dark #121212 before systemSplashRemoved, got #${Integer.toHexString(beforeRemovalPixel)}",
            AndroidColor.red(beforeRemovalPixel) < 30 && AndroidColor.green(beforeRemovalPixel) < 30,
        )

        // System SplashScreen delivers metrics; Compose draws pixel-locked frame and signals true once.
        rule.runOnIdle {
            handoff = SplashHandoffMetrics(
                iconWidthPx = 288,
                iconHeightPx = 288,
                centerXInWindow = 195f,
                centerYInWindow = 422f,
            )
        }
        rule.mainClock.advanceTimeBy(32)
        rule.waitForIdle()
        drawDecorAndSampleCornerPixel()
        drawDecorAndSampleCornerPixel() // Second draw confirms deduplication.
        assertEquals(listOf(false, true), drawnEvents)

        // System splash view is removed; 160ms bridge smoothly transitions scrim to App light (#FFFFFF).
        rule.runOnIdle {
            systemSplashRemoved = true
            state = state.copy(
                loading = false,
                homeLibraryLoading = false,
                homeLibrarySongs = listOf(sampleSong),
            )
        }
        rule.mainClock.advanceTimeBy(200)
        rule.waitForIdle()
        val bridgedPixel = drawDecorAndSampleCornerPixel()
        assertTrue(
            "Expected scrim to bridge to App light #FFFFFF after 160ms, got #${Integer.toHexString(bridgedPixel)}",
            AndroidColor.red(bridgedPixel) > 240 && AndroidColor.green(bridgedPixel) > 240,
        )

        // Advance into Beat 3 (EvenOdd aperture open) and verify Skia draw pass succeeds cleanly.
        rule.mainClock.advanceTimeBy(520)
        rule.waitForIdle()
        drawDecorAndSampleCornerPixel()

        rule.mainClock.advanceTimeBy(800)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("cold_open_splash").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun accountSwitchSplash_skipsSystemColorBridgeAndUsesAppThemeImmediately() {
        val sampleSong = Song("s1", "Midnight Stream", "FlareTune", "Signals", 195.0, "https://fixture.invalid/s1.mp3", null)
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            destination = MainDestination.HOME,
            splashNonce = 1,
            themeMode = AppThemeMode.LIGHT, // Opposite of -night system qualifier
            homeLibrarySongs = listOf(sampleSong),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme(themeMode = state.themeMode) {
                ClientApp(
                    state = state,
                    actions = NoopSplashActions(),
                    playColdOpenSplash = true,
                    systemSplashRemoved = false, // Ignored for splashNonce > 0
                )
            }
        }

        rule.mainClock.advanceTimeBy(32)
        rule.waitForIdle()
        val pixel = drawDecorAndSampleCornerPixel()
        assertTrue(
            "Expected account-switch splash to render App light theme immediately, got #${Integer.toHexString(pixel)}",
            AndroidColor.red(pixel) > 240 && AndroidColor.green(pixel) > 240,
        )
    }
}
