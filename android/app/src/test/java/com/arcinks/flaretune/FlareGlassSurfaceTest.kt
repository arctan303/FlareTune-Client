package com.arcinks.flaretune

import android.app.Application
import android.os.Build
import com.arcinks.flaretune.data.AndroidTranslationPreferences
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.ui.theme.isLiveBackdropBlurSupported
import com.arcinks.flaretune.ui.theme.resolveFlareGlassSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class FlareGlassSurfaceTest {

    @Test
    fun surfaceStylePreferencesDefaultToFrostedAndRoundTripAllModes() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = AndroidTranslationPreferences(context)
        assertEquals(AppSurfaceStyle.FROSTED, prefs.readSurfaceStyle())

        for (style in AppSurfaceStyle.entries) {
            prefs.writeSurfaceStyle(style)
            assertEquals(style, prefs.readSurfaceStyle())
        }
    }

    @Test
    fun liveBackdropBlurSupportChecksApiLevelAndPowerSaveMode() {
        assertFalse(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.R, powerSaveMode = false))
        assertTrue(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.S, powerSaveMode = false))
        assertTrue(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = false))
        assertFalse(isLiveBackdropBlurSupported(sdkInt = Build.VERSION_CODES.TIRAMISU, powerSaveMode = true))
    }

    @Test
    fun glassSpecsPreserveHierarchyAndLightClearLegibilityFloor() {
        for (dark in listOf(false, true)) {
            val frosted = resolveFlareGlassSpec(AppSurfaceStyle.FROSTED, dark)
            val clear = resolveFlareGlassSpec(AppSurfaceStyle.CLEAR, dark)
            val solid = resolveFlareGlassSpec(AppSurfaceStyle.SOLID, dark)

            assertTrue("FROSTED blur should be positive", frosted.blurRadius.value > 0f)
            assertTrue("CLEAR blur should be at least FROSTED blur", clear.blurRadius.value >= frosted.blurRadius.value)
            assertEquals("SOLID blur should be zero", 0f, solid.blurRadius.value, 0.001f)
            assertTrue(
                "FROSTED tint alpha should exceed CLEAR tint alpha (dark=$dark)",
                frosted.tintColor.alpha > clear.tintColor.alpha,
            )
            assertEquals("SOLID tint should be opaque", 1f, solid.tintColor.alpha, 0.001f)
        }
        val lightClear = resolveFlareGlassSpec(AppSurfaceStyle.CLEAR, dark = false)
        assertTrue(
            "Light CLEAR tint must stay >= 0.40 alpha for legibility, was ${lightClear.tintColor.alpha}",
            lightClear.tintColor.alpha >= 0.40f,
        )
    }
}
