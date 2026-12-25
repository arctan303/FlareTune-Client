package com.arcinks.flaretune.ui

import android.animation.ValueAnimator
import android.content.Context
import android.os.Build
import android.provider.Settings
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp

/**
 * Unified restrained flagship motion specifications shared across FlareTune Android UI.
 * Aligns transitions and micro-interactions around critically damped springs and crisp
 * deceleration curves without bouncy overshoot.
 */
internal object FlareMotion {
    val StandardDecelerate = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
    val EmphasizedDecelerate = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)
    val SplashSmoothSCurve = CubicBezierEasing(0.22f, 0f, 0.12f, 1f)

    const val Fast = 150
    const val Standard = 220
    const val PageEnter = 270
    const val PageExit = 220
    const val Backdrop = 480

    val SecondaryParallaxOffset = 24.dp
    const val SecondaryBackdropDimAlpha = 0.14f

    fun <T> snappySpring(visibilityThreshold: T? = null) = spring(
        dampingRatio = 0.94f,
        stiffness = 520f,
        visibilityThreshold = visibilityThreshold,
    )

    fun <T> gentleSpring(visibilityThreshold: T? = null) = spring(
        dampingRatio = 0.92f,
        stiffness = 380f,
        visibilityThreshold = visibilityThreshold,
    )

    val SnappyFloatSpring = spring<Float>(
        dampingRatio = 0.94f,
        stiffness = 520f,
    )

    val GentleFloatSpring = spring<Float>(
        dampingRatio = 0.92f,
        stiffness = 380f,
    )

    val PressReleaseSpring = spring<Float>(
        dampingRatio = 0.90f,
        stiffness = Spring.StiffnessMediumLow,
    )

    /**
     * Expressive spring (dampingRatio ~0.7f) reserved strictly for hero artwork and full-screen
     * player expand moments. Keep list, dock, and dialog transitions on critically damped springs.
     */
    val HeroSpring = spring<Float>(
        dampingRatio = 0.7f,
        stiffness = 360f,
    )

    fun <T> fastTween() = tween<T>(durationMillis = Fast, easing = StandardDecelerate)
    fun <T> standardTween() = tween<T>(durationMillis = Standard, easing = StandardDecelerate)
    fun <T> pageEnterTween() = tween<T>(durationMillis = PageEnter, easing = StandardDecelerate)
    fun <T> pageExitTween() = tween<T>(durationMillis = PageExit, easing = StandardDecelerate)
    fun pageEnterOffsetTween() = tween<IntOffset>(durationMillis = PageEnter, easing = StandardDecelerate)
    fun pageExitOffsetTween() = tween<IntOffset>(durationMillis = PageExit, easing = StandardDecelerate)
}

internal fun systemAnimatorsEnabled(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }
