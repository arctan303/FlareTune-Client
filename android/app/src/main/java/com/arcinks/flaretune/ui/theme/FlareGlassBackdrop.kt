package com.arcinks.flaretune.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.os.PowerManager
import androidx.annotation.RequiresApi
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.data.AppSurfaceStyle
import kotlin.math.roundToInt

internal val LocalSurfaceStyle = staticCompositionLocalOf { AppSurfaceStyle.FROSTED }

@Composable
internal fun currentSurfaceStyle(): AppSurfaceStyle = LocalSurfaceStyle.current

internal fun isLiveBackdropBlurSupported(
    sdkInt: Int = Build.VERSION.SDK_INT,
    powerSaveMode: Boolean = false,
): Boolean = sdkInt >= Build.VERSION_CODES.S && !powerSaveMode

internal data class FlareGlassSpec(
    val blurRadius: Dp,
    val saturation: Float,
    val tintColor: Color,
    val fallbackColor: Color,
    val sheenTopAlpha: Float,
    val sheenMidAlpha: Float,
    val rimTopColor: Color,
    val rimBottomColor: Color,
    val shadowAmbientAlpha: Float,
    val shadowSpotAlpha: Float,
)

internal fun resolveFlareGlassSpec(style: AppSurfaceStyle, dark: Boolean): FlareGlassSpec = when (style) {
    AppSurfaceStyle.FROSTED -> if (dark) {
        FlareGlassSpec(
            blurRadius = 18.dp,
            saturation = 1.65f,
            tintColor = Color(0xFF222226).copy(alpha = 0.62f),
            fallbackColor = Color(0xFF1C1C20).copy(alpha = 0.94f),
            sheenTopAlpha = 0.13f,
            sheenMidAlpha = 0.025f,
            rimTopColor = Color.White.copy(alpha = 0.36f),
            rimBottomColor = Color.White.copy(alpha = 0.10f),
            shadowAmbientAlpha = 0.38f,
            shadowSpotAlpha = 0.48f,
        )
    } else {
        FlareGlassSpec(
            blurRadius = 18.dp,
            saturation = 1.65f,
            tintColor = Color(0xFFF5F5F7).copy(alpha = 0.64f),
            fallbackColor = Color(0xFFF3F4F6).copy(alpha = 0.95f),
            sheenTopAlpha = 0.48f,
            sheenMidAlpha = 0.08f,
            rimTopColor = Color.White.copy(alpha = 0.90f),
            rimBottomColor = Color.Black.copy(alpha = 0.10f),
            shadowAmbientAlpha = 0.14f,
            shadowSpotAlpha = 0.18f,
        )
    }

    AppSurfaceStyle.CLEAR -> if (dark) {
        FlareGlassSpec(
            blurRadius = 22.dp,
            saturation = 1.85f,
            tintColor = Color(0xFF18181C).copy(alpha = 0.28f),
            fallbackColor = Color(0xFF1A1A1E).copy(alpha = 0.88f),
            sheenTopAlpha = 0.16f,
            sheenMidAlpha = 0.03f,
            rimTopColor = Color.White.copy(alpha = 0.42f),
            rimBottomColor = Color.White.copy(alpha = 0.12f),
            shadowAmbientAlpha = 0.30f,
            shadowSpotAlpha = 0.38f,
        )
    } else {
        FlareGlassSpec(
            blurRadius = 22.dp,
            saturation = 1.85f,
            tintColor = Color(0xFFFFFFFF).copy(alpha = 0.44f),
            fallbackColor = Color(0xFFF6F6F8).copy(alpha = 0.90f),
            sheenTopAlpha = 0.56f,
            sheenMidAlpha = 0.12f,
            rimTopColor = Color.White.copy(alpha = 0.96f),
            rimBottomColor = Color.Black.copy(alpha = 0.12f),
            shadowAmbientAlpha = 0.11f,
            shadowSpotAlpha = 0.15f,
        )
    }

    AppSurfaceStyle.SOLID -> if (dark) {
        FlareGlassSpec(
            blurRadius = 0.dp,
            saturation = 1f,
            tintColor = Color(0xFF1A1A1E),
            fallbackColor = Color(0xFF1A1A1E),
            sheenTopAlpha = 0.04f,
            sheenMidAlpha = 0f,
            rimTopColor = Color.White.copy(alpha = 0.12f),
            rimBottomColor = Color.White.copy(alpha = 0.05f),
            shadowAmbientAlpha = 0.36f,
            shadowSpotAlpha = 0.44f,
        )
    } else {
        FlareGlassSpec(
            blurRadius = 0.dp,
            saturation = 1f,
            tintColor = Color(0xFFF3F4F6),
            fallbackColor = Color(0xFFF3F4F6),
            sheenTopAlpha = 0.22f,
            sheenMidAlpha = 0f,
            rimTopColor = Color.White.copy(alpha = 0.85f),
            rimBottomColor = Color.Black.copy(alpha = 0.08f),
            shadowAmbientAlpha = 0.12f,
            shadowSpotAlpha = 0.15f,
        )
    }
}

@Stable
internal class FlareBackdropState(val layer: GraphicsLayer) {
    var active by mutableStateOf(false)
    var sourceRootOffset by mutableStateOf(Offset.Zero)
    var hasRecorded by mutableStateOf(false)
    var frameNonce by mutableLongStateOf(0L)
        private set

    private var rawCounter = 0L

    fun notifyContentDrawn() {
        rawCounter += 1L
        val next = rawCounter
        Snapshot.withoutReadObservation {
            frameNonce = next
        }
    }
}

private fun readPowerSaveMode(context: Context): Boolean =
    runCatching {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)

@Composable
internal fun rememberFlareBackdropState(
    surfaceStyle: AppSurfaceStyle = currentSurfaceStyle(),
): FlareBackdropState {
    val layer = rememberGraphicsLayer()
    val state = remember(layer) { FlareBackdropState(layer) }
    val context = LocalContext.current
    var powerSave by remember(context) { mutableStateOf(readPowerSaveMode(context)) }
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                if (intent?.action == PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) {
                    powerSave = readPowerSaveMode(ctx ?: context)
                }
            }
        }
        val registered = runCatching {
            ContextCompat.registerReceiver(
                context,
                receiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            true
        }.getOrDefault(false)
        onDispose {
            if (registered) {
                runCatching { context.unregisterReceiver(receiver) }
            }
        }
    }
    state.active = surfaceStyle != AppSurfaceStyle.SOLID &&
        isLiveBackdropBlurSupported(powerSaveMode = powerSave)
    return state
}

internal val LocalFlareBackdropState = compositionLocalOf<FlareBackdropState?> { null }

internal fun Modifier.flareBackdropSource(state: FlareBackdropState): Modifier = this
    .onGloballyPositioned { coords ->
        if (coords.isAttached) {
            state.sourceRootOffset = coords.positionInRoot()
        }
    }
    .drawWithContent {
        if (!state.active || !drawContext.canvas.nativeCanvas.isHardwareAccelerated) {
            if (state.hasRecorded) {
                Snapshot.withoutReadObservation { state.hasRecorded = false }
            }
            drawContent()
        } else {
            state.layer.record {
                this@drawWithContent.drawContent()
            }
            if (!state.hasRecorded) {
                Snapshot.withoutReadObservation { state.hasRecorded = true }
            }
            drawLayer(state.layer)
            state.notifyContentDrawn()
        }
    }

@RequiresApi(Build.VERSION_CODES.S)
private fun createGlassRenderEffect(
    blurRadiusPx: Float,
    saturation: Float,
): ComposeRenderEffect {
    val blur = AndroidRenderEffect.createBlurEffect(
        blurRadiusPx,
        blurRadiusPx,
        AndroidShader.TileMode.CLAMP,
    )
    val matrix = ColorMatrix().apply { setSaturation(saturation) }
    val colorFilter = AndroidRenderEffect.createColorFilterEffect(
        ColorMatrixColorFilter(matrix),
    )
    return AndroidRenderEffect.createChainEffect(blur, colorFilter).asComposeRenderEffect()
}

@Composable
internal fun Modifier.flareGlassSurface(
    shape: Shape,
    style: AppSurfaceStyle = currentSurfaceStyle(),
    dark: Boolean = isFlareDarkTheme(),
    elevation: Dp = 12.dp,
    backdrop: FlareBackdropState? = LocalFlareBackdropState.current,
    useSolidTint: Boolean = true,
): Modifier {
    val spec = remember(style, dark) { resolveFlareGlassSpec(style, dark) }
    val density = LocalDensity.current
    val blurPx = with(density) { spec.blurRadius.toPx() }
    val pageBg = MaterialTheme.colorScheme.background
    val pillBlurLayer = rememberGraphicsLayer()
    val glassRenderEffect = remember(blurPx, spec.saturation, style) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            style != AppSurfaceStyle.SOLID &&
            blurPx > 0.5f
        ) {
            createGlassRenderEffect(blurPx, spec.saturation)
        } else {
            null
        }
    }
    var pillRootOffset by remember { mutableStateOf(Offset.Zero) }
    val sheenBrush = remember(spec.sheenTopAlpha, spec.sheenMidAlpha) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = spec.sheenTopAlpha),
            0.42f to Color.White.copy(alpha = spec.sheenMidAlpha),
            1f to Color.Transparent,
        )
    }
    val rimBrush = remember(spec.rimTopColor, spec.rimBottomColor) {
        Brush.verticalGradient(listOf(spec.rimTopColor, spec.rimBottomColor))
    }

    return this
        .shadow(
            elevation = elevation,
            shape = shape,
            ambientColor = Color.Black.copy(alpha = spec.shadowAmbientAlpha),
            spotColor = Color.Black.copy(alpha = spec.shadowSpotAlpha),
        )
        .clip(shape)
        .onGloballyPositioned { coords ->
            if (coords.isAttached) {
                pillRootOffset = coords.positionInRoot()
            }
        }
        .drawBehind {
            val canBlur = style != AppSurfaceStyle.SOLID &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                backdrop != null &&
                backdrop.active &&
                backdrop.hasRecorded &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                blurPx > 0.5f &&
                glassRenderEffect != null
            if (canBlur) {
                // Observe content redraws so scrolling underneath updates the sampled glass blur.
                backdrop.frameNonce
                val relX = pillRootOffset.x - backdrop.sourceRootOffset.x
                val relY = pillRootOffset.y - backdrop.sourceRootOffset.y
                val padPx = blurPx.roundToInt().coerceIn(0, 64)
                val targetW = (size.width.roundToInt() + padPx * 2).coerceAtLeast(1)
                val targetH = (size.height.roundToInt() + padPx * 2).coerceAtLeast(1)
                pillBlurLayer.renderEffect = glassRenderEffect
                pillBlurLayer.clip = true
                pillBlurLayer.record(size = IntSize(targetW, targetH)) {
                    drawRect(pageBg)
                    translate(left = -relX + padPx, top = -relY + padPx) {
                        drawLayer(backdrop.layer)
                    }
                }
                translate(left = -padPx.toFloat(), top = -padPx.toFloat()) {
                    drawLayer(pillBlurLayer)
                }
            }
            if (useSolidTint) {
                drawRect(if (canBlur) spec.tintColor else spec.fallbackColor)
            }
            drawRect(sheenBrush)
        }
        .border(0.6.dp, rimBrush, shape)
}
