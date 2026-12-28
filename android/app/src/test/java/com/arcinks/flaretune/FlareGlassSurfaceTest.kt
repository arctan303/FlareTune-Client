package com.arcinks.flaretune

import android.app.Application
import android.os.Build
import com.arcinks.flaretune.data.AndroidTranslationPreferences
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.ui.theme.isEdgeRefractionSupported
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
}
