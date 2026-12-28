package com.arcinks.flaretune.ui.theme

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.BlurMaskFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.RuntimeShader
import android.graphics.Shader as AndroidShader
import android.os.Build
import android.os.PowerManager
import android.util.Log
import androidx.annotation.RequiresApi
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSimple
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.RenderEffect as ComposeRenderEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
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
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt

internal val LocalSurfaceStyle = staticCompositionLocalOf { AppSurfaceStyle.FROSTED }

@Composable
internal fun currentSurfaceStyle(): AppSurfaceStyle = LocalSurfaceStyle.current

internal fun isLiveBackdropBlurSupported(
    sdkInt: Int = Build.VERSION.SDK_INT,
    powerSaveMode: Boolean = false,
): Boolean = sdkInt >= Build.VERSION_CODES.S && !powerSaveMode

internal fun isEdgeRefractionSupported(
    sdkInt: Int = Build.VERSION.SDK_INT,
    powerSaveMode: Boolean = false,
): Boolean = sdkInt >= Build.VERSION_CODES.TIRAMISU && !powerSaveMode

internal data class FlareGlassSpec(
    val blurRadius: Dp,
    val saturation: Float,
    val tintColor: Color,
    val fallbackColor: Color,
    val sheenTopAlpha: Float,
    val sheenMidAlpha: Float,
    val innerGlowTopAlpha: Float,
    val rimTopColor: Color,
    val rimBottomColor: Color,
    val topSpecularColor: Color,
    val bottomSpecularColor: Color,
    val shadowAmbientAlpha: Float,
    val shadowSpotAlpha: Float,
    val refractionBezelDp: Dp,
    val refractionMaxDispDp: Dp,
)

internal fun resolveFlareGlassSpec(style: AppSurfaceStyle, dark: Boolean): FlareGlassSpec = when (style) {
    AppSurfaceStyle.FROSTED -> if (dark) {
        FlareGlassSpec(
            blurRadius = 22.dp,
            saturation = 1.00f,
            tintColor = Color(0xFF262628).copy(alpha = 0.60f),
            fallbackColor = Color(0xFF262628).copy(alpha = 0.94f),
            sheenTopAlpha = 0f,
            sheenMidAlpha = 0f,
            innerGlowTopAlpha = 0f,
            rimTopColor = Color.White.copy(alpha = 0.20f),
            rimBottomColor = Color.White.copy(alpha = 0.20f),
            topSpecularColor = Color.Transparent,
            bottomSpecularColor = Color.Transparent,
            shadowAmbientAlpha = 0.14f,
            shadowSpotAlpha = 0.18f,
            refractionBezelDp = 0.dp,
            refractionMaxDispDp = 0.dp,
        )
    } else {
        FlareGlassSpec(
            blurRadius = 22.dp,
            saturation = 1.00f,
            tintColor = Color(0xFFF5F5F7).copy(alpha = 0.55f),
            fallbackColor = Color(0xFFF5F5F7).copy(alpha = 0.94f),
            sheenTopAlpha = 0f,
            sheenMidAlpha = 0f,
            innerGlowTopAlpha = 0f,
            rimTopColor = Color.Black.copy(alpha = 0.10f),
            rimBottomColor = Color.Black.copy(alpha = 0.10f),
            topSpecularColor = Color.Transparent,
            bottomSpecularColor = Color.Transparent,
            shadowAmbientAlpha = 0.08f,
            shadowSpotAlpha = 0.10f,
            refractionBezelDp = 0.dp,
            refractionMaxDispDp = 0.dp,
        )
    }

    AppSurfaceStyle.CLEAR -> if (dark) {
        FlareGlassSpec(
            blurRadius = 8.dp,
            saturation = 1.50f,
            tintColor = Color(0xFF121212).copy(alpha = 0.40f),
            fallbackColor = Color(0xFF1A1A1E).copy(alpha = 0.90f),
            sheenTopAlpha = 0f,
            sheenMidAlpha = 0f,
            innerGlowTopAlpha = 0f,
            rimTopColor = Color.Transparent,
            rimBottomColor = Color.Transparent,
            topSpecularColor = Color.Transparent,
            bottomSpecularColor = Color.Transparent,
            shadowAmbientAlpha = 0.12f,
            shadowSpotAlpha = 0.16f,
            refractionBezelDp = 24.dp,
            refractionMaxDispDp = 24.dp,
        )
    } else {
        FlareGlassSpec(
            blurRadius = 8.dp,
            saturation = 1.50f,
            tintColor = Color(0xFFFAFAFA).copy(alpha = 0.40f),
            fallbackColor = Color(0xFFF6F6F8).copy(alpha = 0.92f),
            sheenTopAlpha = 0f,
            sheenMidAlpha = 0f,
            innerGlowTopAlpha = 0f,
            rimTopColor = Color.Transparent,
            rimBottomColor = Color.Transparent,
            topSpecularColor = Color.Transparent,
            bottomSpecularColor = Color.Transparent,
            shadowAmbientAlpha = 0.10f,
            shadowSpotAlpha = 0.12f,
            refractionBezelDp = 24.dp,
            refractionMaxDispDp = 24.dp,
        )
    }
}

@Stable
internal class FlareBackdropState(
    val layer: GraphicsLayer,
    val sharedBandLayer: GraphicsLayer,
) {
    var active by mutableStateOf(false)
    var sourceRootOffset by mutableStateOf(Offset.Zero)
    var hasRecorded by mutableStateOf(false)
    var hasSharedBand by mutableStateOf(false)
    var bandStyle by mutableStateOf(AppSurfaceStyle.FROSTED)
    var bandDark by mutableStateOf(true)
    var bandRenderEffect by mutableStateOf<ComposeRenderEffect?>(null)
    var bandBgColor by mutableStateOf(Color.Black)
    var bandTopPx: Float = 0f
    var bandActualHeightPx: Float = 0f
    val bandScale: Float = 0.5f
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
    dark: Boolean = isFlareDarkTheme(),
): FlareBackdropState {
    val layer = rememberGraphicsLayer()
    val sharedBandLayer = rememberGraphicsLayer()
    val state = remember(layer, sharedBandLayer) { FlareBackdropState(layer, sharedBandLayer) }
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
    val spec = remember(surfaceStyle, dark) { resolveFlareGlassSpec(surfaceStyle, dark) }
    val blurPx = with(LocalDensity.current) { spec.blurRadius.toPx() }
    val pageBg = MaterialTheme.colorScheme.background
    val sharedRenderEffect = remember(blurPx, spec.saturation, surfaceStyle, state.bandScale) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && blurPx > 0.5f) {
            createGlassRenderEffect(blurPx * state.bandScale, spec.saturation)
        } else {
            null
        }
    }
    state.active = isLiveBackdropBlurSupported(powerSaveMode = powerSave)
    state.bandStyle = surfaceStyle
    state.bandDark = dark
    state.bandRenderEffect = sharedRenderEffect
    state.bandBgColor = pageBg
    return state
}

internal enum class FlareBackdropBand { BOTTOM, TOP }

internal val LocalFlareBackdropState = compositionLocalOf<FlareBackdropState?> { null }

internal val LocalBackdropFreezeProvider = compositionLocalOf<() -> Boolean> { { false } }

internal fun Modifier.flareBackdropSource(
    state: FlareBackdropState,
    bandHeight: Dp = 240.dp,
    band: FlareBackdropBand = FlareBackdropBand.BOTTOM,
    enabled: Boolean = true,
    freeze: () -> Boolean = { false },
): Modifier = this
    .onGloballyPositioned { coords ->
        if (coords.isAttached) {
            state.sourceRootOffset = coords.positionInRoot()
        }
    }
    .drawWithContent {
        val active = enabled && state.active
        val effect = state.bandRenderEffect
        val bgColor = state.bandBgColor
        if (!active || !drawContext.canvas.nativeCanvas.isHardwareAccelerated || size.width <= 0f || size.height <= 0f) {
            if (state.hasRecorded || state.hasSharedBand) {
                Snapshot.withoutReadObservation {
                    state.hasRecorded = false
                    state.hasSharedBand = false
                }
            }
            drawContent()
        } else if (freeze() && state.hasRecorded) {
            drawContent()
        } else {
            state.layer.record {
                this@drawWithContent.drawContent()
            }
            drawLayer(state.layer)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && effect != null) {
                val bandH = bandHeight.toPx().coerceIn(1f, size.height)
                val bandTop = when (band) {
                    FlareBackdropBand.TOP -> 0f
                    FlareBackdropBand.BOTTOM -> (size.height - bandH).coerceAtLeast(0f)
                }
                val scale = state.bandScale
                val scaledW = ceil(size.width * scale).toInt().coerceAtLeast(1)
                val scaledH = ceil(bandH * scale).toInt().coerceAtLeast(1)
                state.sharedBandLayer.renderEffect = effect
                state.sharedBandLayer.clip = true
                state.sharedBandLayer.record(size = IntSize(scaledW, scaledH)) {
                    drawRect(bgColor)
                    scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero) {
                        translate(left = 0f, top = -bandTop) {
                            drawLayer(state.layer)
                        }
                    }
                }
                Snapshot.withoutReadObservation {
                    state.bandTopPx = bandTop
                    state.bandActualHeightPx = bandH
                    state.hasSharedBand = true
                    state.hasRecorded = true
                }
            } else {
                Snapshot.withoutReadObservation {
                    state.hasSharedBand = false
                    state.hasRecorded = true
                }
            }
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

private const val EDGE_REFRACTION_AGSL = """
uniform shader content;
uniform float2 uSize;
uniform float uRadius;
uniform float uBezel;
uniform float uMaxDisp;
uniform float uStrength;

float roundedRectSDF(float2 p, float2 halfSize, float r) {
    float2 q = abs(p - halfSize) - (halfSize - r);
    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
}

half4 main(float2 fragCoord) {
    float2 halfSize = uSize * 0.5;
    float r = clamp(uRadius, 0.0, min(halfSize.x, halfSize.y));
    float d = roundedRectSDF(fragCoord, halfSize, r);
    float depth = -d;
    if (depth >= 0.0 && depth < uBezel && uBezel > 0.5 && uStrength > 0.001) {
        float eps = 1.0;
        float gx = roundedRectSDF(fragCoord + float2(eps, 0.0), halfSize, r) -
                   roundedRectSDF(fragCoord - float2(eps, 0.0), halfSize, r);
        float gy = roundedRectSDF(fragCoord + float2(0.0, eps), halfSize, r) -
                   roundedRectSDF(fragCoord - float2(0.0, eps), halfSize, r);
        float2 g = float2(gx, gy);
        float gl = length(g);
        if (gl > 0.0001) {
            g /= gl;
            float inv = clamp(1.0 - depth / uBezel, 0.0, 1.0);
            // Kyant Backdrop lens curve: circleMap(1 - depth / height).
            float prof = 1.0 - sqrt(max(0.0, 1.0 - inv * inv));
            float disp = prof * uMaxDisp * uStrength;
            float2 uv = clamp(fragCoord - g * disp, float2(0.5), max(uSize - float2(0.5), float2(0.5)));
            return content.eval(uv);
        }
    }
    float2 safeUv = clamp(fragCoord, float2(0.5), max(uSize - float2(0.5), float2(0.5)));
    return content.eval(safeUv);
}
"""

// Kyant Backdrop Highlight.Default: a thin 45-degree directional edge highlight, not a full rim.
private const val CLEAR_EDGE_HIGHLIGHT_AGSL = """
uniform float2 size;
uniform float4 cornerRadii;
layout(color) uniform half4 color;
uniform float angle;
uniform float falloff;

float radiusAt(float2 coord, float4 radii) {
    if (coord.x >= 0.0) {
        if (coord.y <= 0.0) return radii.y;
        else return radii.z;
    } else {
        if (coord.y <= 0.0) return radii.x;
        else return radii.w;
    }
}

float2 gradSdRoundedRect(float2 coord, float2 halfSize, float radius) {
    float2 cornerCoord = abs(coord) - (halfSize - float2(radius));
    if (cornerCoord.x >= 0.0 || cornerCoord.y >= 0.0) {
        return sign(coord) * normalize(max(cornerCoord, 0.0));
    } else {
        float gradX = step(cornerCoord.y, cornerCoord.x);
        return sign(coord) * float2(gradX, 1.0 - gradX);
    }
}

half4 main(float2 coord) {
    float2 halfSize = size * 0.5;
    float2 centeredCoord = coord - halfSize;
    float radius = radiusAt(centeredCoord, cornerRadii);
    float gradRadius = min(radius * 1.5, min(halfSize.x, halfSize.y));
    float2 grad = gradSdRoundedRect(centeredCoord, halfSize, gradRadius);
    float2 normal = float2(cos(angle), sin(angle));
    float d = dot(grad, normal);
    float intensity = pow(abs(d), falloff);
    return color * intensity;
}
"""

private class RefractionEffectCache {
    var width: Int = -1
    var height: Int = -1
    var radiusPx: Float = -1f
    var strength: Float = -1f
    var effect: ComposeRenderEffect? = null
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createEdgeRefractionShader(): RuntimeShader = RuntimeShader(EDGE_REFRACTION_AGSL)

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun createClearHighlightShader(): RuntimeShader = RuntimeShader(CLEAR_EDGE_HIGHLIGHT_AGSL)

private fun DrawScope.drawClearEdgeHighlight(
    outline: Outline,
    shader: RuntimeShader?,
) {
    if (outline !is Outline.Rounded || !outline.roundRect.isSimple) return
    val rr = outline.roundRect
    val minDim = minOf(size.width, size.height)
    val widthPx = 0.5.dp.toPx()
    val strokeWidth = ceil(widthPx.coerceAtMost(minDim / 2f)) * 2f
    val corner = rr.topLeftCornerRadius.x
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && shader != null) {
        val canvas = drawContext.canvas
        val clip = Path().apply { addOutline(outline) }
        canvas.save()
        canvas.clipPath(clip, ClipOp.Intersect)
        shader.setFloatUniform("size", size.width, size.height)
        shader.setFloatUniform("cornerRadii", corner, corner, corner, corner)
        shader.setColorUniform("color", android.graphics.Color.WHITE)
        shader.setFloatUniform("angle", (45f * PI / 180f).toFloat())
        shader.setFloatUniform("falloff", 1f)
        val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            this.strokeWidth = strokeWidth
            this.shader = shader
            alpha = 128
            blendMode = android.graphics.BlendMode.PLUS
            maskFilter = BlurMaskFilter(widthPx * 0.5f, BlurMaskFilter.Blur.NORMAL)
        }
        canvas.nativeCanvas.drawRoundRect(rr.left, rr.top, rr.right, rr.bottom, corner, corner, paint)
        canvas.restore()
    } else {
        val brush = Brush.linearGradient(
            colors = listOf(Color.White.copy(alpha = 0.5f), Color.Transparent),
            start = Offset(rr.left, rr.top),
            end = Offset(rr.right, rr.bottom),
        )
        val stroke = strokeWidth * 0.25f
        val inset = stroke * 0.5f
        drawRoundRect(
            brush = brush,
            topLeft = Offset(rr.left + inset, rr.top + inset),
            size = Size(
                (rr.width - inset * 2f).coerceAtLeast(0f),
                (rr.height - inset * 2f).coerceAtLeast(0f),
            ),
            cornerRadius = CornerRadius((corner - inset).coerceAtLeast(0f), (corner - inset).coerceAtLeast(0f)),
            style = Stroke(width = stroke),
            blendMode = BlendMode.Plus,
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun resolveCachedRefractionEffect(
    shader: RuntimeShader,
    cache: RefractionEffectCache,
    width: Int,
    height: Int,
    radiusPx: Float,
    bezelPx: Float,
    maxDispPx: Float,
    strength: Float,
): ComposeRenderEffect {
    val existing = cache.effect
    if (existing != null &&
        cache.width == width &&
        cache.height == height &&
        abs(cache.radiusPx - radiusPx) < 0.01f &&
        abs(cache.strength - strength) < 0.01f
    ) {
        return existing
    }
    shader.setFloatUniform("uSize", width.toFloat(), height.toFloat())
    shader.setFloatUniform("uRadius", radiusPx)
    shader.setFloatUniform("uBezel", bezelPx)
    shader.setFloatUniform("uMaxDisp", maxDispPx)
    shader.setFloatUniform("uStrength", strength)
    val next = AndroidRenderEffect.createRuntimeShaderEffect(shader, "content").asComposeRenderEffect()
    cache.width = width
    cache.height = height
    cache.radiusPx = radiusPx
    cache.strength = strength
    cache.effect = next
    return next
}

@Composable
internal fun Modifier.flareGlassSurface(
    shape: Shape,
    style: AppSurfaceStyle = currentSurfaceStyle(),
    dark: Boolean = isFlareDarkTheme(),
    elevation: Dp = 12.dp,
    backdrop: FlareBackdropState? = LocalFlareBackdropState.current,
    useSolidTint: Boolean = true,
    rootOffsetProvider: (() -> Offset)? = null,
    refractionStrength: () -> Float = { 1f },
    sampleFullBackdrop: Boolean = false,
): Modifier {
    val spec = remember(style, dark) { resolveFlareGlassSpec(style, dark) }
    val density = LocalDensity.current
    val blurPx = with(density) { spec.blurRadius.toPx() }
    val bezelPx = with(density) { spec.refractionBezelDp.toPx() }
    val maxDispPx = with(density) { spec.refractionMaxDispDp.toPx() }
    val effectiveElevation = when (style) {
        AppSurfaceStyle.CLEAR -> minOf(elevation, 10.dp)
        AppSurfaceStyle.FROSTED -> minOf(elevation, 8.dp)
    }
    val elevationPx = with(density) { effectiveElevation.toPx() }
    val strokePx = with(density) { (if (style == AppSurfaceStyle.FROSTED) 0.5.dp else 0.6.dp).toPx() }
    val specStrokePx = with(density) { 0.85.dp.toPx() }
    val innerGlowHeightPx = with(density) { 14.dp.toPx() }
    val localBlurLayer = if (sampleFullBackdrop) rememberGraphicsLayer() else null
    val wantsRefraction = style == AppSurfaceStyle.CLEAR &&
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        bezelPx > 0.5f &&
        maxDispPx > 0.5f
    val refractLayer = if (wantsRefraction) rememberGraphicsLayer() else null
    val refractShader = if (wantsRefraction && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember { runCatching { createEdgeRefractionShader() }.getOrNull() }
    } else {
        null
    }
    val clearHighlightShader = if (style == AppSurfaceStyle.CLEAR && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember {
            runCatching { createClearHighlightShader() }
                .onFailure { Log.w("FlareGlass", "CLEAR highlight shader unavailable; using gradient fallback", it) }
                .getOrNull()
        }
    } else {
        null
    }
    val refractCache = if (wantsRefraction) remember { RefractionEffectCache() } else null
    var pillRootOffset by remember { mutableStateOf(Offset.Zero) }
    val sheenBrush = remember(spec.sheenTopAlpha, spec.sheenMidAlpha) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = spec.sheenTopAlpha),
            0.42f to Color.White.copy(alpha = spec.sheenMidAlpha),
            1f to Color.Transparent,
        )
    }
    val innerGlowBrush = remember(spec.innerGlowTopAlpha, innerGlowHeightPx) {
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = spec.innerGlowTopAlpha),
            1f to Color.Transparent,
            startY = 0f,
            endY = innerGlowHeightPx.coerceAtLeast(1f),
        )
    }
    val rimBrush = remember(spec.rimTopColor, spec.rimBottomColor) {
        Brush.verticalGradient(listOf(spec.rimTopColor, spec.rimBottomColor))
    }
    val specRimBrush = remember(spec.topSpecularColor, spec.bottomSpecularColor) {
        Brush.verticalGradient(
            0f to spec.topSpecularColor,
            0.20f to Color.Transparent,
            0.82f to Color.Transparent,
            1f to spec.bottomSpecularColor,
        )
    }
    val ambientColor = remember(spec.shadowAmbientAlpha) { Color.Black.copy(alpha = spec.shadowAmbientAlpha) }
    val spotColor = remember(spec.shadowSpotAlpha) { Color.Black.copy(alpha = spec.shadowSpotAlpha) }

    return this
        .graphicsLayer {
            shadowElevation = elevationPx
            this.shape = shape
            clip = true
            ambientShadowColor = ambientColor
            spotShadowColor = spotColor
        }
        .then(
            if (rootOffsetProvider == null) {
                Modifier.onGloballyPositioned { coords ->
                    if (coords.isAttached) {
                        pillRootOffset = coords.positionInRoot()
                    }
                }
            } else {
                Modifier
            },
        )
        .drawBehind {
            val rootOffset = rootOffsetProvider?.invoke() ?: pillRootOffset
            val relX = rootOffset.x - (backdrop?.sourceRootOffset?.x ?: 0f)
            val relY = rootOffset.y - (backdrop?.sourceRootOffset?.y ?: 0f)
            val canBlurBand = !sampleFullBackdrop &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                backdrop != null &&
                backdrop.active &&
                backdrop.hasRecorded &&
                backdrop.hasSharedBand &&
                style == backdrop.bandStyle &&
                dark == backdrop.bandDark &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                blurPx > 0.5f &&
                relY + size.height > backdrop.bandTopPx &&
                relY < backdrop.bandTopPx + backdrop.bandActualHeightPx
            val canBlurFull = sampleFullBackdrop &&
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                backdrop != null &&
                backdrop.active &&
                backdrop.hasRecorded &&
                backdrop.bandRenderEffect != null &&
                style == backdrop.bandStyle &&
                dark == backdrop.bandDark &&
                drawContext.canvas.nativeCanvas.isHardwareAccelerated &&
                blurPx > 0.5f &&
                localBlurLayer != null &&
                size.width >= 1f &&
                size.height >= 1f
            val canBlur = canBlurBand || canBlurFull
            if (canBlurFull && localBlurLayer != null && backdrop != null) {
                // Observe content redraws so scrolling underneath updates the sampled glass blur.
                backdrop.frameNonce
                val scale = backdrop.bandScale
                val invScale = 1f / scale
                val padPx = ceil(blurPx).coerceAtLeast(1f)
                val scaledW = ceil((size.width + padPx * 2f) * scale).toInt().coerceAtLeast(1)
                val scaledH = ceil((size.height + padPx * 2f) * scale).toInt().coerceAtLeast(1)
                localBlurLayer.renderEffect = backdrop.bandRenderEffect
                localBlurLayer.clip = true
                localBlurLayer.record(size = IntSize(scaledW, scaledH)) {
                    drawRect(backdrop.bandBgColor)
                    scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero) {
                        translate(left = -(relX - padPx), top = -(relY - padPx)) {
                            drawLayer(backdrop.layer)
                        }
                    }
                }
                val strength = if (refractLayer != null && refractShader != null && refractCache != null) {
                    refractionStrength().coerceIn(0f, 1f)
                } else {
                    0f
                }
                if (strength > 0.001f &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    refractLayer != null &&
                    refractShader != null &&
                    refractCache != null
                ) {
                    val targetW = size.width.roundToInt().coerceAtLeast(1)
                    val targetH = size.height.roundToInt().coerceAtLeast(1)
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val cornerPx = if (outline is Outline.Rounded && outline.roundRect.isSimple) {
                        outline.roundRect.topLeftCornerRadius.x
                    } else {
                        minOf(size.width, size.height) * 0.5f
                    }
                    refractLayer.renderEffect = resolveCachedRefractionEffect(
                        shader = refractShader,
                        cache = refractCache,
                        width = targetW,
                        height = targetH,
                        radiusPx = cornerPx,
                        bezelPx = bezelPx,
                        maxDispPx = maxDispPx,
                        strength = strength,
                    )
                    refractLayer.clip = true
                    refractLayer.record(size = IntSize(targetW, targetH)) {
                        translate(left = -padPx, top = -padPx) {
                            scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                                drawLayer(localBlurLayer)
                            }
                        }
                    }
                    drawLayer(refractLayer)
                } else {
                    translate(left = -padPx, top = -padPx) {
                        scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                            drawLayer(localBlurLayer)
                        }
                    }
                }
            } else if (canBlurBand && backdrop != null) {
                // Observe content redraws so scrolling underneath updates the sampled glass blur.
                backdrop.frameNonce
                val invScale = 1f / backdrop.bandScale
                val strength = if (refractLayer != null && refractShader != null && refractCache != null) {
                    refractionStrength().coerceIn(0f, 1f)
                } else {
                    0f
                }
                if (strength > 0.001f &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    refractLayer != null &&
                    refractShader != null &&
                    refractCache != null
                ) {
                    val targetW = size.width.roundToInt().coerceAtLeast(1)
                    val targetH = size.height.roundToInt().coerceAtLeast(1)
                    val outline = shape.createOutline(size, layoutDirection, this)
                    val cornerPx = if (outline is Outline.Rounded && outline.roundRect.isSimple) {
                        outline.roundRect.topLeftCornerRadius.x
                    } else {
                        minOf(size.width, size.height) * 0.5f
                    }
                    refractLayer.renderEffect = resolveCachedRefractionEffect(
                        shader = refractShader,
                        cache = refractCache,
                        width = targetW,
                        height = targetH,
                        radiusPx = cornerPx,
                        bezelPx = bezelPx,
                        maxDispPx = maxDispPx,
                        strength = strength,
                    )
                    refractLayer.clip = true
                    refractLayer.record(size = IntSize(targetW, targetH)) {
                        translate(left = -relX, top = -(relY - backdrop.bandTopPx)) {
                            scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                                drawLayer(backdrop.sharedBandLayer)
                            }
                        }
                    }
                    drawLayer(refractLayer)
                } else {
                    translate(left = -relX, top = -(relY - backdrop.bandTopPx)) {
                        scale(scaleX = invScale, scaleY = invScale, pivot = Offset.Zero) {
                            drawLayer(backdrop.sharedBandLayer)
                        }
                    }
                }
            }
            if (useSolidTint) {
                drawRect(if (canBlur) spec.tintColor else spec.fallbackColor)
            }
            if (spec.sheenTopAlpha > 0.001f || spec.sheenMidAlpha > 0.001f) {
                drawRect(sheenBrush)
            }
            if (canBlur && spec.innerGlowTopAlpha > 0.001f) {
                drawRect(brush = innerGlowBrush, size = Size(size.width, innerGlowHeightPx.coerceAtMost(size.height)))
            }
        }
        .drawWithContent {
            drawContent()
            val outline = shape.createOutline(size, layoutDirection, this)
            if (style == AppSurfaceStyle.CLEAR) {
                drawClearEdgeHighlight(outline, clearHighlightShader)
            } else if (outline is Outline.Rounded && outline.roundRect.isSimple) {
                val rr = outline.roundRect
                val halfStroke = strokePx * 0.5f
                val corner = (rr.topLeftCornerRadius.x - halfStroke).coerceAtLeast(0f)
                drawRoundRect(
                    brush = rimBrush,
                    topLeft = Offset(rr.left + halfStroke, rr.top + halfStroke),
                    size = Size(
                        (rr.width - strokePx).coerceAtLeast(0f),
                        (rr.height - strokePx).coerceAtLeast(0f),
                    ),
                    cornerRadius = CornerRadius(corner, corner),
                    style = Stroke(width = strokePx),
                )
                if (spec.topSpecularColor.alpha + spec.bottomSpecularColor.alpha > 0.001f) {
                    val specInset = strokePx + specStrokePx * 0.5f
                    val specCorner = (rr.topLeftCornerRadius.x - specInset).coerceAtLeast(0f)
                    drawRoundRect(
                        brush = specRimBrush,
                        topLeft = Offset(rr.left + specInset, rr.top + specInset),
                        size = Size(
                            (rr.width - specInset * 2f).coerceAtLeast(0f),
                            (rr.height - specInset * 2f).coerceAtLeast(0f),
                        ),
                        cornerRadius = CornerRadius(specCorner, specCorner),
                        style = Stroke(width = specStrokePx),
                    )
                }
            } else {
                drawOutline(
                    outline = outline,
                    brush = rimBrush,
                    style = Stroke(width = strokePx),
                )
            }
        }
}
