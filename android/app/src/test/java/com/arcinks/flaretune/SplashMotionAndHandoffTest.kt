package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.data.AppThemeMode
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.ClientActions
import com.arcinks.flaretune.ui.ClientApp
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.ColdOpenSplashOverlay
import com.arcinks.flaretune.ui.LibraryTab
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PlaybackSnapshot
import com.arcinks.flaretune.ui.SplashExitMath
import com.arcinks.flaretune.ui.SplashHandoffMetrics
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.assertEquals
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

    private fun drawDecorAndSamplePixel(x: Int = 4, y: Int = 4): Int {
        var pixel = 0
        rule.runOnIdle {
            val decor = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(
                decor.width.coerceAtLeast(16),
                decor.height.coerceAtLeast(16),
                Bitmap.Config.ARGB_8888,
            )
            decor.draw(Canvas(bmp))
            pixel = bmp.getPixel(x, y)
            bmp.recycle()
        }
        return pixel
    }

    @Test
    fun splashExitMath_fadesOutMonotonicallyFromOpaqueToZero() {
        val start = SplashExitMath.evaluate(progress = 0f)
        assertEquals(1f, start.scrimAlpha, 0.001f)
        assertEquals(1f, start.emblemAlpha, 0.001f)
        assertEquals(0f, start.emblemTranslationYDp, 0.001f)
        assertTrue(start.homeTranslationYDp > 0f)

        var prevScrim = start.scrimAlpha
        var prevEmblem = start.emblemAlpha
        var prevHomeY = start.homeTranslationYDp
        for (step in 1..20) {
            val frame = SplashExitMath.evaluate(progress = step / 20f)
            assertTrue("Scrim alpha must decrease monotonically, got ${frame.scrimAlpha}", frame.scrimAlpha <= prevScrim)
            assertTrue("Emblem alpha must decrease monotonically, got ${frame.emblemAlpha}", frame.emblemAlpha <= prevEmblem)
            assertTrue("Home lift offset must decrease monotonically, got ${frame.homeTranslationYDp}", frame.homeTranslationYDp <= prevHomeY)
            prevScrim = frame.scrimAlpha
            prevEmblem = frame.emblemAlpha
            prevHomeY = frame.homeTranslationYDp
        }

        val mid = SplashExitMath.evaluate(progress = 0.4f)
        assertTrue(mid.scrimAlpha in 0.05f..0.95f)
        assertTrue(mid.emblemAlpha in 0.05f..0.95f)
        assertTrue(mid.emblemTranslationYDp < 0f)

        val end = SplashExitMath.evaluate(progress = 1f)
        assertEquals(0f, end.scrimAlpha, 0.001f)
        assertEquals(0f, end.emblemAlpha, 0.001f)
        assertEquals(0f, end.homeTranslationYDp, 0.001f)
        assertEquals(1f, end.homeAlpha, 0.001f)
    }

    @Test
    fun splashExitMath_clampsOutOfRangeProgress() {
        val beforeStart = SplashExitMath.evaluate(progress = -0.5f)
        assertEquals(1f, beforeStart.scrimAlpha, 0.001f)
        assertEquals(1f, beforeStart.emblemAlpha, 0.001f)

        val afterEnd = SplashExitMath.evaluate(progress = 1.5f)
        assertEquals(0f, afterEnd.scrimAlpha, 0.001f)
        assertEquals(0f, afterEnd.emblemAlpha, 0.001f)
    }

    @Test
    fun coldSplashBreathUsesActualSystemArtworkWithoutMovingIt() {
        val mask = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888)
        val paint = Paint().apply { color = AndroidColor.WHITE }
        Canvas(mask).drawRect(8f, 12f, 28f, 32f, paint)
        var systemSplashRemoved by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme {
                ColdOpenSplashOverlay(
                    state = ClientUiState(screen = ClientScreen.RESTORING),
                    handoff = SplashHandoffMetrics(100, 100, 170f, 230f, mask.asImageBitmap()),
                    destinationDrawn = false,
                    systemSplashRemoved = systemSplashRemoved,
                    onFinished = {},
                )
            }
        }

        rule.mainClock.advanceTimeBy(96)
        val first = AndroidColor.red(drawDecorAndSamplePixel(140, 200))
        val nearbyScrim = drawDecorAndSamplePixel(150, 200)
        assertTrue("The native mask must be painted at the measured placement", first > 230)
        assertTrue(AndroidColor.red(nearbyScrim) < 30)

        rule.runOnIdle { systemSplashRemoved = true }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(640)
        val breathing = AndroidColor.red(drawDecorAndSamplePixel(140, 200))
        assertTrue("Loading dim should be subtle at the same coordinate ($first → $breathing)", breathing in 190 until first)
        assertEquals(nearbyScrim, drawDecorAndSamplePixel(150, 200))
    }

    @Test
    fun coldSplashDissolvesAfterDestinationDrawWithVisibleIntermediateFrame() {
        var destinationDrawn by mutableStateOf(false)
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme {
                Box(Modifier.fillMaxSize().background(Color.Magenta)) {
                    ColdOpenSplashOverlay(
                        state = ClientUiState(screen = ClientScreen.LIBRARY),
                        handoff = null,
                        destinationDrawn = destinationDrawn,
                        onFinished = {},
                    )
                }
            }
        }

        rule.mainClock.advanceTimeBy(64)
        val held = AndroidColor.red(drawDecorAndSamplePixel())
        assertTrue("The first screen must still be covered", held < 30)
        rule.runOnIdle { destinationDrawn = true }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(260)
        val mid = AndroidColor.red(drawDecorAndSamplePixel())
        assertTrue("Both the scrim and the first screen must appear during the fade ($held → $mid)", mid in 70..245)
        rule.mainClock.advanceTimeBy(420)
        assertEquals(AndroidColor.MAGENTA, drawDecorAndSamplePixel())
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
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(950)
        rule.waitForIdle()
        val remaining = rule.onAllNodesWithTag("cold_open_splash").fetchSemanticsNodes()
        assertTrue("Expected splash dismissed, remaining=${remaining.size} clock=${rule.mainClock.currentTime}", remaining.isEmpty())
    }

    @Test
    fun coldHomeShowsRestoredMiniPlayerWithoutMountingTheFullPlayerUntilOpened() {
        var state by mutableStateOf(ClientUiState(screen = ClientScreen.RESTORING))
        val song = Song("recovered", "Recovered track", audioUrl = "https://example.invalid/recovered.mp3")
        rule.mainClock.autoAdvance = false
        rule.setContent {
            FlareTuneTheme {
                ClientApp(state = state, actions = NoopSplashActions(), playColdOpenSplash = true)
            }
        }
        rule.mainClock.advanceTimeBy(96)
        rule.runOnIdle {
            state = state.copy(
                screen = ClientScreen.LIBRARY,
                navigationIdentity = "cold-account",
                playback = PlaybackSnapshot(current = song, queue = listOf(song)),
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(2600)
        rule.waitForIdle()
        rule.onNodeWithTag("cold_open_splash").assertDoesNotExist()
        rule.onNodeWithTag("mini_player").assertExists()
        rule.onNodeWithTag("full_player_content_host", useUnmergedTree = true).assertDoesNotExist()

        rule.mainClock.autoAdvance = true
        rule.onNodeWithTag("mini_player").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("player_mode").assertExists()
    }

    @Test
    fun accountSwitchSplash_displaysRestoringTextAfterDelay() {
        var state by mutableStateOf(ClientUiState(screen = ClientScreen.RESTORING, splashNonce = 1))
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

        rule.mainClock.advanceTimeBy(120)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithText(restoringText, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())

        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        rule.onNodeWithTag("cold_open_splash").assertExists()
        assertTrue(rule.onAllNodesWithText(restoringText, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty())

        rule.runOnIdle {
            state = ClientUiState(
                screen = ClientScreen.LIBRARY,
                destination = MainDestination.HOME,
                splashNonce = 1,
            )
        }
        rule.mainClock.advanceTimeByFrame()
        rule.waitForIdle()
        rule.mainClock.advanceTimeBy(950)
        rule.waitForIdle()
        assertTrue(rule.onAllNodesWithTag("cold_open_splash").fetchSemanticsNodes().isEmpty())
    }

    @Test
    fun launcherSplashAndNotificationDrawables_parseAndRenderNonEmptyPixels() {
        val brightDrawables = listOf(
            R.drawable.ic_launcher,
            R.drawable.ic_launcher_foreground,
            R.drawable.ic_splash_brand,
            R.drawable.ic_notification,
        )
        for (resId in brightDrawables) {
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

        val monochrome = ContextCompat.getDrawable(rule.activity, R.drawable.ic_launcher_monochrome)
        assertTrue("Expected ic_launcher_monochrome to load", monochrome != null)
        val monoBmp = Bitmap.createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        monochrome!!.setBounds(0, 0, 108, 108)
        monochrome.draw(Canvas(monoBmp))
        var darkPixels = 0
        for (y in 20 until 88) {
            for (x in 20 until 88) {
                val px = monoBmp.getPixel(x, y)
                if (AndroidColor.alpha(px) > 128 && AndroidColor.red(px) < 20) {
                    darkPixels++
                }
            }
        }
        monoBmp.recycle()
        assertTrue("Expected non-empty monochrome emblem pixels", darkPixels > 100)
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
        val beforeRemovalPixel = drawDecorAndSamplePixel()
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
        drawDecorAndSamplePixel()
        drawDecorAndSamplePixel() // Second draw confirms deduplication.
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
        val bridgedPixel = drawDecorAndSamplePixel()
        assertTrue(
            "Expected scrim to bridge to App light #FFFFFF after 160ms, got #${Integer.toHexString(bridgedPixel)}",
            AndroidColor.red(bridgedPixel) > 240 && AndroidColor.green(bridgedPixel) > 240,
        )

        // Advance into fade-out exit and verify Skia draw pass succeeds cleanly.
        rule.mainClock.advanceTimeBy(520)
        rule.waitForIdle()
        drawDecorAndSamplePixel()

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
        val pixel = drawDecorAndSamplePixel()
        assertTrue(
            "Expected account-switch splash to render App light theme immediately, got #${Integer.toHexString(pixel)}",
            AndroidColor.red(pixel) > 240 && AndroidColor.green(pixel) > 240,
        )
    }
}
