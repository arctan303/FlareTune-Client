package com.arcinks.flaretune

import android.content.pm.ActivityInfo
import com.arcinks.flaretune.ui.resolveDesiredPhoneOrientation
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneLandscapeOrientationTest {

    @Test
    fun resolveDesiredPhoneOrientationMatchesRules() {
        // Non-phone or multi-window -> UNSPECIFIED
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = false,
                inMultiWindow = false,
                manualLandscapeLocked = false,
                playerOverlayVisible = true,
                lyricWorkbenchActive = false,
                lyricTimelineActive = false,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = true,
                manualLandscapeLocked = true,
                playerOverlayVisible = true,
                lyricWorkbenchActive = false,
                lyricTimelineActive = false,
            ),
        )
        // Manual landscape lock -> SENSOR_LANDSCAPE
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = false,
                manualLandscapeLocked = true,
                playerOverlayVisible = true,
                lyricWorkbenchActive = false,
                lyricTimelineActive = false,
            ),
        )
        // Player overlay unlocked without lyric editors -> USER (follows system auto-rotate)
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_USER,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = false,
                manualLandscapeLocked = false,
                playerOverlayVisible = true,
                lyricWorkbenchActive = false,
                lyricTimelineActive = false,
            ),
        )
        // Player overlay with lyric workbench or timeline -> PORTRAIT
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = false,
                manualLandscapeLocked = false,
                playerOverlayVisible = true,
                lyricWorkbenchActive = true,
                lyricTimelineActive = false,
            ),
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = false,
                manualLandscapeLocked = false,
                playerOverlayVisible = true,
                lyricWorkbenchActive = false,
                lyricTimelineActive = true,
            ),
        )
        // Outside player overlay -> PORTRAIT
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_PORTRAIT,
            resolveDesiredPhoneOrientation(
                isPhoneDevice = true,
                inMultiWindow = false,
                manualLandscapeLocked = false,
                playerOverlayVisible = false,
                lyricWorkbenchActive = false,
                lyricTimelineActive = false,
            ),
        )
    }
}
