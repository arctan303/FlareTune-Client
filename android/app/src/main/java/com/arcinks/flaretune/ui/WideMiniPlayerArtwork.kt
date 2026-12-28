package com.arcinks.flaretune.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import com.arcinks.flaretune.ui.theme.FlareBackdropState
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.abs

@Immutable
internal data class MiniPlayerColorPalette(
    val primary: Color,
    val secondary: Color,
    val accent: Color,
) {
    companion object {
        val Default = MiniPlayerColorPalette(
            primary = Color(0xFF333740),
            secondary = Color(0xFF282C35),
            accent = Color(0xFF1F222A),
        )
    }
}

internal val WideMiniPlayerFallbackTone = MiniPlayerColorPalette.Default.primary

@Composable
internal fun rememberWideMiniPlayerBackdrop(tone: Color): Modifier =
    rememberMiniPlayerAuroraBackdrop(
        MiniPlayerColorPalette(
            primary = tone,
            secondary = lerp(Color(0xFF1A1D24), tone, 0.78f),
            accent = lerp(Color(0xFF14161C), tone, 0.62f),
        ),
    )

@Composable
internal fun rememberMiniPlayerAuroraBackdrop(
    palette: MiniPlayerColorPalette,
    alpha: Float = 1f,
    backdrop: FlareBackdropState? = null,
): Modifier {
    val progress = remember { Animatable(1f) }
    val palettes = remember { mutableStateOf(palette to palette) }
    val latestAlpha by rememberUpdatedState(alpha)
    val latestBackdrop by rememberUpdatedState(backdrop)
    LaunchedEffect(palette) {
        val (from, to) = palettes.value
        if (palette == to) return@LaunchedEffect
        val frac = progress.value
        val displayed = MiniPlayerColorPalette(
            primary = lerp(from.primary, to.primary, frac),
            secondary = lerp(from.secondary, to.secondary, frac),
            accent = lerp(from.accent, to.accent, frac),
        )
        progress.snapTo(0f)
        palettes.value = displayed to palette
        progress.animateTo(1f, tween(420, easing = FlareMotion.StandardDecelerate))
    }
    return remember {
        Modifier.drawWithCache {
            val leftToRight = layoutDirection == LayoutDirection.Ltr
            val start = Offset(if (leftToRight) 0f else size.width, size.height * 0.5f)
            val end = Offset(if (leftToRight) size.width else 0f, size.height * 0.5f)
            fun brush(p: MiniPlayerColorPalette) = Brush.linearGradient(
                colorStops = arrayOf(
                    0.0f to p.primary,
                    0.52f to p.secondary,
                    1.0f to p.accent,
                ),
                start = start,
                end = end,
            )
            // Subtle top highlight & gentle bottom depth for glass-like cohesion without muddying hue
            val legibility = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.05f),
                0.35f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.16f),
            )
            val (from, to) = palettes.value
            val toBrush = brush(to)
            val fromBrush = if (from == to) toBrush else brush(from)
            onDrawBehind {
                val activeBackdrop = latestBackdrop
                val canBlurNow = activeBackdrop != null &&
                    activeBackdrop.active &&
                    activeBackdrop.hasRecorded &&
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    drawContext.canvas.nativeCanvas.isHardwareAccelerated
                val baseAlpha = (if (activeBackdrop != null && !canBlurNow) 1f else latestAlpha).coerceIn(0f, 1f)
                val fraction = progress.value
                if (fraction < 1f) drawRect(fromBrush, alpha = baseAlpha)
                if (fraction > 0f) drawRect(toBrush, alpha = fraction * baseAlpha)
                drawRect(legibility)
            }
        }
    }
}

@Composable
internal fun WideMiniPlayerArtwork(
    coverUrl: String?,
    loader: ImageLoader?,
    artworkSize: Dp,
    cachedPalette: MiniPlayerColorPalette?,
    onCoverPalette: (String, MiniPlayerColorPalette?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val reportPalette by rememberUpdatedState(onCoverPalette)
    val paletteKnown by rememberUpdatedState(cachedPalette != null)
    val targetPx = quantizeArtworkDecodePx(with(LocalDensity.current) { artworkSize.roundToPx() })
    Box(
        modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                val leftToRight = layoutDirection == LayoutDirection.Ltr
                // Smooth S-curve feather into the seam-matched primary backdrop so there is no hard cut or dirty band
                val mask = Brush.horizontalGradient(
                    0f to Color.Black,
                    0.46f to Color.Black,
                    0.62f to Color.Black.copy(alpha = 0.88f),
                    0.76f to Color.Black.copy(alpha = 0.54f),
                    0.89f to Color.Black.copy(alpha = 0.18f),
                    1f to Color.Transparent,
                    startX = if (leftToRight) 0f else size.width,
                    endX = if (leftToRight) size.width else 0f,
                )
                onDrawWithContent {
                    drawContent()
                    drawRect(mask, blendMode = BlendMode.DstIn)
                }
            }
            .background(cachedPalette?.primary ?: WideMiniPlayerFallbackTone),
        contentAlignment = Alignment.Center,
    ) {
        var loadFailed by remember(coverUrl, loader) { mutableStateOf(false) }
        if (loader == null || coverUrl.isNullOrBlank() || loadFailed) {
            DefaultAlbumCover(Modifier.fillMaxSize(), dark = true)
        }
        if (loader != null && !coverUrl.isNullOrBlank()) {
            val allowHardwareForLoad = remember(coverUrl) { cachedPalette != null }
            val request = remember(context, coverUrl, targetPx, allowHardwareForLoad) {
                ImageRequest.Builder(context)
                    .data(coverUrl)
                    .size(targetPx)
                    .allowHardware(allowHardwareForLoad)
                    .build()
            }
            SessionArtwork(
                model = request,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { result ->
                    loadFailed = false
                    if (!paletteKnown) {
                        val bitmap = (result.result.drawable as? BitmapDrawable)?.bitmap
                        scope.launch {
                            val extracted = withContext(Dispatchers.Default) {
                                bitmap?.let { sampleMiniPlayerPalette(it, isRtl = isRtl) }
                            }
                            reportPalette(coverUrl, extracted)
                        }
                    }
                },
                onError = {
                    loadFailed = true
                    if (!paletteKnown) reportPalette(coverUrl, null)
                },
            )
        }
    }
}

internal suspend fun loadMiniPlayerPalette(
    context: Context,
    coverUrl: String,
    loader: ImageLoader,
): MiniPlayerColorPalette? {
    val request = ImageRequest.Builder(context)
        .data(coverUrl)
        .size(64)
        .allowHardware(false)
        .build()
    val result = runCatching { loader.execute(request) }.getOrNull()
    val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return null
    return withContext(Dispatchers.Default) { sampleMiniPlayerPalette(bmp) }
}

/**
 * Extracts a cohesive, seam-matched 3-stop palette from the cover:
 * - Primary is heavily anchored to the cover's fade seam edge (right edge in LTR, left edge in RTL)
 *   so the artwork melts smoothly into the capsule with zero harsh seam.
 * - Secondary & accent stay analogous (gentle hue drift + velvety depth) instead of picking
 *   clashing hues 60°–120° apart that turn muddy in linear RGB interpolation.
 * - Saturation is kept natural & refined (no forced neon S >= 0.50 on skin-tone / pastel covers).
 */
internal fun sampleMiniPlayerPalette(bitmap: Bitmap, isRtl: Boolean = false): MiniPlayerColorPalette? {
    if (bitmap.isRecycled || (Build.VERSION.SDK_INT >= 26 && bitmap.config == Bitmap.Config.HARDWARE)) return null
    val width = bitmap.width
    val height = bitmap.height
    if (width <= 0 || height <= 0) return null

    val binCount = 18 // 20-degree buckets for finer hue fidelity
    val binWeight = FloatArray(binCount)
    val binHueSin = FloatArray(binCount)
    val binHueCos = FloatArray(binCount)
    val binSatSum = FloatArray(binCount)
    val binLightSum = FloatArray(binCount)

    // Separate seam-edge accumulator (rightmost 30% in LTR, leftmost 30% in RTL)
    var seamWeight = 0f
    var seamHueSin = 0f
    var seamHueCos = 0f
    var seamSatSum = 0f
    var seamLightSum = 0f

    val hsl = FloatArray(3)
    var totalPixels = 0
    var fallbackL = 0f

    val cols = 24
    val rows = 24
    for (r in 0 until rows) {
        val y = ((r + 0.5f) * height / rows).toInt().coerceIn(0, height - 1)
        for (c in 0 until cols) {
            val x = ((c + 0.5f) * width / cols).toInt().coerceIn(0, width - 1)
            val px = bitmap.getPixel(x, y)
            if ((px ushr 24) < 128) continue
            totalPixels++
            ColorUtils.colorToHSL(px, hsl)
            val h = hsl[0]
            val s = hsl[1]
            val l = hsl[2]
            fallbackL += l

            if (s < 0.10f || l < 0.06f || l > 0.94f) continue
            val xNorm = (c + 0.5f) / cols
            val seamProximity = if (isRtl) (1f - xNorm) else xNorm
            val edgeBias = 0.55f + 1.15f * seamProximity * seamProximity
            val midLightness = (1f - abs(l - 0.48f) * 1.45f).coerceAtLeast(0.18f)
            val weight = (0.30f + s * 1.10f) * midLightness * edgeBias
            val bin = ((h / (360f / binCount)).toInt() % binCount + binCount) % binCount
            val rad = Math.toRadians(h.toDouble())
            val sinR = kotlin.math.sin(rad).toFloat()
            val cosR = kotlin.math.cos(rad).toFloat()

            binWeight[bin] += weight
            binHueSin[bin] += sinR * weight
            binHueCos[bin] += cosR * weight
            binSatSum[bin] += s * weight
            binLightSum[bin] += l * weight

            if (seamProximity >= 0.68f) {
                val sw = (0.35f + s * 0.85f) * midLightness
                seamWeight += sw
                seamHueSin += sinR * sw
                seamHueCos += cosR * sw
                seamSatSum += s * sw
                seamLightSum += l * sw
            }
        }
    }
    if (totalPixels == 0) return null

    val rankedBins = (0 until binCount)
        .filter { binWeight[it] > 0.05f }
        .sortedByDescending { binWeight[it] }

    if (rankedBins.isEmpty()) {
        // Truly monochrome cover: sleek dark neutral graphite gradient.
        val baseL = (fallbackL / totalPixels).coerceIn(0.16f, 0.24f)
        val c1 = Color(ColorUtils.HSLToColor(floatArrayOf(220f, 0.06f, baseL + 0.03f)))
        val c2 = Color(ColorUtils.HSLToColor(floatArrayOf(220f, 0.06f, baseL)))
        val c3 = Color(ColorUtils.HSLToColor(floatArrayOf(220f, 0.06f, (baseL - 0.04f).coerceAtLeast(0.10f))))
        return MiniPlayerColorPalette(c1, c2, c3)
    }

    fun normalizeHue(deg: Float): Float = ((deg % 360f) + 360f) % 360f

    fun shortestHueDelta(from: Float, to: Float): Float {
        var d = (to - from) % 360f
        if (d > 180f) d -= 360f
        if (d < -180f) d += 360f
        return d
    }

    // Dominant hue from the strongest weighted bucket
    val topBin = rankedBins[0]
    val domW = binWeight[topBin]
    val domHue = normalizeHue(Math.toDegrees(kotlin.math.atan2(binHueSin[topBin].toDouble(), binHueCos[topBin].toDouble())).toFloat())
    val domRawSat = binSatSum[topBin] / domW
    val domRawLight = binLightSum[topBin] / domW

    // Blend primary hue gently toward the actual seam edge so the cover fade has no color jump
    val primaryHue = if (seamWeight > 0.15f) {
        val seamHue = normalizeHue(Math.toDegrees(kotlin.math.atan2(seamHueSin.toDouble(), seamHueCos.toDouble())).toFloat())
        val delta = shortestHueDelta(domHue, seamHue).coerceIn(-36f, 36f)
        normalizeHue(domHue + delta * 0.45f)
    } else {
        domHue
    }

    // Refined natural saturation: preserve muted/warm covers instead of forcing neon S >= 0.50
    val blendedRawSat = if (seamWeight > 0.15f) {
        domRawSat * 0.65f + (seamSatSum / seamWeight) * 0.35f
    } else {
        domRawSat
    }
    val primarySat = (blendedRawSat * 0.72f + 0.08f).coerceIn(0.22f, 0.54f)
    val primaryLight = (domRawLight * 0.25f + 0.18f).coerceIn(0.21f, 0.29f)

    // Look for a harmonious analogous second hue (within 15°..48° of primary) rather than a clashing opposite hue
    val harmoniousBin = rankedBins.drop(1).firstOrNull { bin ->
        val h = normalizeHue(Math.toDegrees(kotlin.math.atan2(binHueSin[bin].toDouble(), binHueCos[bin].toDouble())).toFloat())
        val d = abs(shortestHueDelta(primaryHue, h))
        d in 14f..52f
    }
    val secondaryHue = if (harmoniousBin != null) {
        val h2 = normalizeHue(Math.toDegrees(kotlin.math.atan2(binHueSin[harmoniousBin].toDouble(), binHueCos[harmoniousBin].toDouble())).toFloat())
        normalizeHue(primaryHue + shortestHueDelta(primaryHue, h2) * 0.65f)
    } else {
        // Gentle analogous shift toward cooler/deeper tone
        normalizeHue(primaryHue + 14f)
    }
    val secondarySat = (primarySat * 0.92f).coerceIn(0.20f, 0.48f)
    val secondaryLight = (primaryLight - 0.045f).coerceIn(0.16f, 0.24f)

    val accentHue = normalizeHue(secondaryHue + shortestHueDelta(primaryHue, secondaryHue).coerceIn(-18f, 18f) * 0.55f)
    val accentSat = (primarySat * 0.82f).coerceIn(0.16f, 0.42f)
    val accentLight = (secondaryLight - 0.04f).coerceIn(0.12f, 0.20f)

    return MiniPlayerColorPalette(
        primary = Color(ColorUtils.HSLToColor(floatArrayOf(primaryHue, primarySat, primaryLight))),
        secondary = Color(ColorUtils.HSLToColor(floatArrayOf(secondaryHue, secondarySat, secondaryLight))),
        accent = Color(ColorUtils.HSLToColor(floatArrayOf(accentHue, accentSat, accentLight))),
    )
}

internal fun sampleWideMiniPlayerTone(bitmap: Bitmap, isRtl: Boolean = false): Color? =
    sampleMiniPlayerPalette(bitmap, isRtl = isRtl)?.primary
