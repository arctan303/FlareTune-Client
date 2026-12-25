package com.arcinks.flaretune.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.util.LruCache
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private data class ClassicBackdropPalette(
    val dominant: Color,
    val secondary: Color,
    val deep: Color,
) {
    companion object {
        val Default = ClassicBackdropPalette(
            dominant = Color(0xFF343238),
            secondary = Color(0xFF4A464C),
            deep = FlareTokens.ClassicBase,
        )
    }
}

private suspend fun extractBackdropPalette(bitmap: Bitmap): ClassicBackdropPalette =
    withContext(Dispatchers.Default) {
        val scaled = Bitmap.createScaledBitmap(bitmap, 32, 32, true)
        val pixels = IntArray(32 * 32)
        scaled.getPixels(pixels, 0, 32, 0, 0, 32, 32)
        if (scaled !== bitmap) scaled.recycle()

        var sumR = 0f
        var sumG = 0f
        var sumB = 0f
        var weight = 0f
        var bestR = -1f
        var bestG = -1f
        var bestB = -1f
        var maxVibrance = -1f

        for (px in pixels) {
            val a = android.graphics.Color.alpha(px)
            if (a < 128) continue
            val r = android.graphics.Color.red(px).toFloat()
            val g = android.graphics.Color.green(px).toFloat()
            val b = android.graphics.Color.blue(px).toFloat()
            val maxC = max(r, max(g, b))
            val minC = min(r, min(g, b))
            val delta = maxC - minC
            val lightness = (maxC + minC) / 510f
            val chromaWeight = 0.55f + (delta / 255f) * 0.45f
            sumR += r * chromaWeight
            sumG += g * chromaWeight
            sumB += b * chromaWeight
            weight += chromaWeight

            if (lightness < 0.12f || lightness > 0.88f || delta < 35f) continue
            val saturation = delta / (1f - kotlin.math.abs(2f * lightness - 1f) + 0.001f)
            val vibrance = saturation * 2f + (maxC / 255f)
            if (vibrance > maxVibrance) {
                maxVibrance = vibrance
                bestR = r
                bestG = g
                bestB = b
            }
        }
        if (weight <= 0f) return@withContext ClassicBackdropPalette.Default
        val avgR = (sumR / weight).coerceIn(0f, 255f)
        val avgG = (sumG / weight).coerceIn(0f, 255f)
        val avgB = (sumB / weight).coerceIn(0f, 255f)
        val rawDomR = if (bestR >= 0f) bestR else avgR
        val rawDomG = if (bestG >= 0f) bestG else avgG
        val rawDomB = if (bestB >= 0f) bestB else avgB
        val domLuma = (0.2126f * rawDomR + 0.7152f * rawDomG + 0.0722f * rawDomB) / 255f
        val domClamp = if (domLuma > 0.58f) 0.58f / domLuma else 1f
        val domR = (rawDomR * domClamp).roundToInt().coerceIn(0, 255)
        val domG = (rawDomG * domClamp).roundToInt().coerceIn(0, 255)
        val domB = (rawDomB * domClamp).roundToInt().coerceIn(0, 255)
        val rawSecR = avgR * 1.18f
        val rawSecG = avgG * 1.18f
        val rawSecB = avgB * 1.18f
        val secLuma = (0.2126f * rawSecR + 0.7152f * rawSecG + 0.0722f * rawSecB) / 255f
        val secClamp = if (secLuma > 0.50f) 0.50f / secLuma else 1f
        val secR = (rawSecR * secClamp).roundToInt().coerceIn(0, 255)
        val secG = (rawSecG * secClamp).roundToInt().coerceIn(0, 255)
        val secB = (rawSecB * secClamp).roundToInt().coerceIn(0, 255)
        val deepR = (avgR * 0.14f).roundToInt().coerceIn(8, 255)
        val deepG = (avgG * 0.14f).roundToInt().coerceIn(8, 255)
        val deepB = (avgB * 0.14f).roundToInt().coerceIn(8, 255)
        ClassicBackdropPalette(
            dominant = Color(domR, domG, domB),
            secondary = Color(secR, secG, secB),
            deep = Color(deepR, deepG, deepB),
        )
    }

private data class BackdropArtworkState(
    val coverUrl: String,
    val imageBitmap: ImageBitmap?,
)

internal fun stackBlurArgb(pixels: IntArray, width: Int, height: Int, radius: Int) {
    if (radius < 1 || width <= 0 || height <= 0) return
    val wm = width - 1
    val hm = height - 1
    val wh = width * height
    val div = radius + radius + 1
    val r = IntArray(wh)
    val g = IntArray(wh)
    val b = IntArray(wh)
    val vmin = IntArray(max(width, height))
    var divsum = (div + 1) shr 1
    divsum *= divsum
    val dv = IntArray(256 * divsum) { it / divsum }
    val stack = Array(div) { IntArray(3) }
    val r1 = radius + 1

    var yw = 0
    var yi = 0
    for (y in 0 until height) {
        var rsum = 0; var gsum = 0; var bsum = 0
        var rinsum = 0; var ginsum = 0; var binsum = 0
        var routsum = 0; var goutsum = 0; var boutsum = 0
        for (i in -radius..radius) {
            val p = pixels[yi + min(wm, max(i, 0))]
            val sir = stack[i + radius]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            val rbs = r1 - kotlin.math.abs(i)
            rsum += sir[0] * rbs; gsum += sir[1] * rbs; bsum += sir[2] * rbs
            if (i > 0) {
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            } else {
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            }
        }
        var stackpointer = radius
        for (x in 0 until width) {
            r[yi] = dv[rsum]; g[yi] = dv[gsum]; b[yi] = dv[bsum]
            rsum -= routsum; gsum -= goutsum; bsum -= boutsum
            val stackstart = stackpointer - radius + div
            var sir = stack[stackstart % div]
            routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
            if (y == 0) vmin[x] = min(x + radius + 1, wm)
            val p = pixels[yw + vmin[x]]
            sir[0] = (p and 0xff0000) shr 16
            sir[1] = (p and 0x00ff00) shr 8
            sir[2] = p and 0x0000ff
            rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            rsum += rinsum; gsum += ginsum; bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer % div]
            routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
            yi++
        }
        yw += width
    }

    for (x in 0 until width) {
        var rsum = 0; var gsum = 0; var bsum = 0
        var rinsum = 0; var ginsum = 0; var binsum = 0
        var routsum = 0; var goutsum = 0; var boutsum = 0
        var yp = -radius * width
        for (i in -radius..radius) {
            val idx = max(0, yp) + x
            val sir = stack[i + radius]
            sir[0] = r[idx]; sir[1] = g[idx]; sir[2] = b[idx]
            val rbs = r1 - kotlin.math.abs(i)
            rsum += r[idx] * rbs; gsum += g[idx] * rbs; bsum += b[idx] * rbs
            if (i > 0) {
                rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            } else {
                routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            }
            if (i < hm) yp += width
        }
        yi = x
        var stackpointer = radius
        for (y in 0 until height) {
            pixels[yi] = (0xff shl 24) or (dv[rsum] shl 16) or (dv[gsum] shl 8) or dv[bsum]
            rsum -= routsum; gsum -= goutsum; bsum -= boutsum
            val stackstart = stackpointer - radius + div
            var sir = stack[stackstart % div]
            routsum -= sir[0]; goutsum -= sir[1]; boutsum -= sir[2]
            if (x == 0) vmin[y] = min(y + r1, hm) * width
            val p = x + vmin[y]
            sir[0] = r[p]; sir[1] = g[p]; sir[2] = b[p]
            rinsum += sir[0]; ginsum += sir[1]; binsum += sir[2]
            rsum += rinsum; gsum += ginsum; bsum += binsum
            stackpointer = (stackpointer + 1) % div
            sir = stack[stackpointer]
            routsum += sir[0]; goutsum += sir[1]; boutsum += sir[2]
            rinsum -= sir[0]; ginsum -= sir[1]; binsum -= sir[2]
            yi += width
        }
    }
}

private fun stackBlurScaledCover(bitmap: Bitmap, targetSize: Int, radius: Int): Bitmap {
    val scaled = Bitmap.createScaledBitmap(bitmap, targetSize, targetSize, true)
    val pixels = IntArray(targetSize * targetSize)
    scaled.getPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)
    if (scaled !== bitmap) scaled.recycle()
    stackBlurArgb(pixels, targetSize, targetSize, radius = radius)
    return Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888).apply {
        setPixels(pixels, 0, targetSize, 0, 0, targetSize, targetSize)
    }
}

private suspend fun createBlurredBackdropBitmap(
    bitmap: Bitmap,
    palette: ClassicBackdropPalette,
): ImageBitmap =
    withContext(Dispatchers.Default) {
        val targetSize = 96
        val blurredCover = stackBlurScaledCover(bitmap, targetSize = targetSize, radius = 16)
        val composite = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(composite)
        val sizeF = targetSize.toFloat()

        // Preserve vibrant multi-color spatial regions of the cover with a single light legibility scrim.
        canvas.drawColor(FlareTokens.ClassicFallbackBase.toArgb())
        val basePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f,
                0f,
                sizeF,
                sizeF,
                intArrayOf(
                    palette.dominant.copy(alpha = 0.90f).toArgb(),
                    palette.secondary.copy(alpha = 0.78f).toArgb(),
                    palette.deep.toArgb(),
                ),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, sizeF, sizeF, basePaint)

        val satMatrix = android.graphics.ColorMatrix().apply { setSaturation(1.65f) }
        val coverPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (0.86f * 255f).roundToInt()
            colorFilter = android.graphics.ColorMatrixColorFilter(satMatrix)
        }
        val coverSamples = IntArray(targetSize * targetSize)
        blurredCover.getPixels(coverSamples, 0, targetSize, 0, 0, targetSize, targetSize)
        var lumaSum = 0f
        var lumaCount = 0
        for (i in coverSamples.indices step 16) {
            val px = coverSamples[i]
            lumaSum += (0.2126f * android.graphics.Color.red(px) +
                0.7152f * android.graphics.Color.green(px) +
                0.0722f * android.graphics.Color.blue(px)) / 255f
            lumaCount++
        }
        val avgCoverLuma = if (lumaCount > 0) lumaSum / lumaCount else 0f
        // Guardrail for white/bright pastel covers so soft-white lyrics and controls stay legible.
        val brightBoost = ((avgCoverLuma - 0.50f) / 0.50f).coerceIn(0f, 1f) * 0.36f
        canvas.save()
        canvas.scale(1.22f, 1.22f, sizeF * 0.5f, sizeF * 0.5f)
        canvas.drawBitmap(blurredCover, 0f, 0f, coverPaint)
        canvas.restore()
        blurredCover.recycle()

        // Single light legibility gradient keeps white lyrics/controls crisp without muting cover colors.
        val legibilityPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f,
                0f,
                0f,
                sizeF,
                intArrayOf(
                    android.graphics.Color.argb(((0.24f + brightBoost) * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0),
                    android.graphics.Color.argb(((0.18f + brightBoost) * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0),
                    android.graphics.Color.argb(((0.42f + brightBoost * 0.7f) * 255f).roundToInt().coerceIn(0, 255), 0, 0, 0),
                ),
                floatArrayOf(0f, 0.48f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, sizeF, sizeF, legibilityPaint)
        composite.asImageBitmap()
    }

private object PreblurredCoverCache {
    private val cache = LruCache<String, ImageBitmap>(24)
    fun get(key: String): ImageBitmap? = synchronized(cache) { cache.get(key) }
    fun put(key: String, bmp: ImageBitmap) = synchronized(cache) { cache.put(key, bmp) }
}

private val PreblurredCoverInFlight = ConcurrentHashMap<String, CompletableDeferred<ImageBitmap?>>()

private fun preblurredCoverKey(cover: String, targetSize: Int, radius: Int) = "$cover|$targetSize|$radius"

internal suspend fun loadPreblurredCoverBitmap(
    context: Context,
    coverUrl: String?,
    imageLoader: ImageLoader?,
    targetSize: Int = 64,
    radius: Int = 10,
): ImageBitmap? {
    val cover = coverUrl?.trim().orEmpty()
    if (cover.isBlank() || imageLoader == null) return null
    val cacheKey = preblurredCoverKey(cover, targetSize, radius)
    while (true) {
        PreblurredCoverCache.get(cacheKey)?.let { return it }
        val created = CompletableDeferred<ImageBitmap?>()
        val existing = PreblurredCoverInFlight.putIfAbsent(cacheKey, created)
        if (existing != null) {
            try {
                return existing.await()
            } catch (_: CancellationException) {
                // Only rethrow if THIS waiter was cancelled; if the leader was cancelled, loop to take over.
                currentCoroutineContext().ensureActive()
                continue
            }
        }
        val loaded = try {
            val request = ImageRequest.Builder(context)
                .data(cover)
                .size(targetSize)
                .allowHardware(false)
                .build()
            val result = imageLoader.execute(request)
            val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
            if (bmp != null) {
                withContext(Dispatchers.Default) {
                    stackBlurScaledCover(bmp, targetSize = targetSize, radius = radius).asImageBitmap()
                }.also { PreblurredCoverCache.put(cacheKey, it) }
            } else {
                null
            }
        } catch (cancelled: CancellationException) {
            PreblurredCoverInFlight.remove(cacheKey, created)
            created.cancel(cancelled)
            throw cancelled
        } catch (_: Throwable) {
            null
        }
        PreblurredCoverInFlight.remove(cacheKey, created)
        created.complete(loaded)
        return loaded
    }
}

@Composable
internal fun PreblurredCoverBackdrop(
    coverUrl: String?,
    imageLoader: ImageLoader?,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
    targetSize: Int = 64,
    radius: Int = 10,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val blurred by produceState(
        initialValue = if (imageLoader == null || coverUrl.isNullOrBlank()) null
        else PreblurredCoverCache.get(preblurredCoverKey(coverUrl.trim(), targetSize, radius)),
        coverUrl, imageLoader, targetSize, radius,
    ) {
        value = loadPreblurredCoverBitmap(
            context = context,
            coverUrl = coverUrl,
            imageLoader = imageLoader,
            targetSize = targetSize,
            radius = radius,
        )
    }
    Crossfade(
        targetState = blurred,
        animationSpec = if (animatorsEnabled) tween(280, easing = FlareMotion.StandardDecelerate) else snap(),
        modifier = modifier,
        label = "preblurred_cover_backdrop",
    ) { bmp ->
        if (bmp != null) {
            Image(
                bitmap = bmp,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                filterQuality = FilterQuality.Medium,
                alpha = alpha,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private data class CachedClassicBackdrop(
    val palette: ClassicBackdropPalette,
    val artwork: BackdropArtworkState,
)

private object ClassicBackdropCache {
    private val cache = LruCache<String, CachedClassicBackdrop>(8)
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<CachedClassicBackdrop?>>()

    fun get(coverUrl: String): CachedClassicBackdrop? =
        if (coverUrl.isBlank()) null else synchronized(cache) { cache.get(coverUrl) }

    fun put(coverUrl: String, entry: CachedClassicBackdrop) {
        if (coverUrl.isNotBlank()) synchronized(cache) { cache.put(coverUrl, entry) }
    }

    suspend fun getOrLoad(coverUrl: String, loader: suspend () -> CachedClassicBackdrop?): CachedClassicBackdrop? {
        if (coverUrl.isBlank()) return null
        while (true) {
            get(coverUrl)?.let { return it }
            val created = CompletableDeferred<CachedClassicBackdrop?>()
            val existing = inFlight.putIfAbsent(coverUrl, created)
            if (existing != null) {
                try {
                    return existing.await()
                } catch (_: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    continue
                }
            }
            val result = try {
                loader()?.also { put(coverUrl, it) }
            } catch (cancelled: CancellationException) {
                inFlight.remove(coverUrl, created)
                created.cancel(cancelled)
                throw cancelled
            } catch (_: Throwable) {
                null
            }
            inFlight.remove(coverUrl, created)
            created.complete(result)
            return result
        }
    }
}

internal suspend fun prewarmClassicPlayerBackdrop(
    context: Context,
    coverUrl: String?,
    imageLoader: ImageLoader?,
) {
    val cover = coverUrl.orEmpty()
    if (cover.isBlank() || imageLoader == null) return
    imageLoader.enqueue(
        buildCoverImageRequest(
            context = context,
            coverUrl = cover,
            targetPx = PlayerPrewarmArtworkPx,
            imageLoader = imageLoader,
        ),
    )
    ClassicBackdropCache.getOrLoad(cover) {
        val request = ImageRequest.Builder(context)
            .data(cover)
            .size(96)
            .allowHardware(false)
            .build()
        val result = imageLoader.execute(request)
        val bmp = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap ?: return@getOrLoad null
        val extracted = extractBackdropPalette(bmp)
        val blurred = createBlurredBackdropBitmap(bmp, extracted)
        CachedClassicBackdrop(extracted, BackdropArtworkState(cover, blurred))
    }
}

private data class RenderedClassicBackdrop(
    val atmospheric: Boolean,
    val palette: ClassicBackdropPalette,
    val artwork: BackdropArtworkState,
)

@Composable
internal fun ClassicPlayerBackdrop(
    song: Song,
    imageLoader: ImageLoader?,
    atmospheric: Boolean,
    animateBreath: Boolean = true,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val coverKey = song.coverUrl.orEmpty()
    val cachedInitial = remember(coverKey, atmospheric, imageLoader) {
        if (atmospheric && imageLoader != null) ClassicBackdropCache.get(coverKey) else null
    }
    // Retain the previous song's baked bitmap across uncached track changes until the new bitmap
    // finishes baking, producing a single clean crossfade instead of fading through a gray frame.
    var rendered by remember {
        mutableStateOf(
            RenderedClassicBackdrop(
                atmospheric = atmospheric,
                palette = cachedInitial?.palette ?: ClassicBackdropPalette.Default,
                artwork = cachedInitial?.artwork ?: BackdropArtworkState("", null),
            ),
        )
    }

    LaunchedEffect(song.id, coverKey, atmospheric, imageLoader) {
        if (!atmospheric || imageLoader == null || coverKey.isBlank()) {
            rendered = RenderedClassicBackdrop(
                atmospheric = false,
                palette = ClassicBackdropPalette.Default,
                artwork = BackdropArtworkState("", null),
            )
            return@LaunchedEffect
        }
        ClassicBackdropCache.get(coverKey)?.let { cached ->
            rendered = RenderedClassicBackdrop(
                atmospheric = true,
                palette = cached.palette,
                artwork = cached.artwork,
            )
            return@LaunchedEffect
        }
        prewarmClassicPlayerBackdrop(context, coverKey, imageLoader)
        val loaded = ClassicBackdropCache.get(coverKey)
        rendered = if (loaded != null) {
            RenderedClassicBackdrop(
                atmospheric = true,
                palette = loaded.palette,
                artwork = loaded.artwork,
            )
        } else {
            RenderedClassicBackdrop(
                atmospheric = true,
                palette = ClassicBackdropPalette.Default,
                artwork = BackdropArtworkState("", null),
            )
        }
    }

    val base by animateColorAsState(
        targetValue = if (atmospheric) FlareTokens.ClassicFallbackBase else FlareTokens.ClassicSolidBase,
        animationSpec = if (animatorsEnabled) tween(420, easing = FlareMotion.StandardDecelerate) else snap(),
        label = "backdrop_base_color",
    )
    val breathScale = if (animatorsEnabled && atmospheric && animateBreath) {
        val transition = rememberInfiniteTransition(label = "backdrop_breath")
        transition.animateFloat(
            initialValue = 1.04f,
            targetValue = 1.10f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 14_000, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "backdrop_breath_scale",
        ).value
    } else 1.0f

    Box(Modifier.fillMaxSize().clipToBounds().background(base)) {
        Crossfade(
            targetState = rendered,
            animationSpec = if (animatorsEnabled) tween(650, easing = FlareMotion.StandardDecelerate) else snap(),
            label = "backdrop_cover_crossfade",
        ) { state ->
            if (!state.atmospheric) {
                Box(Modifier.fillMaxSize().background(FlareTokens.ClassicSolidBase))
            } else if (state.artwork.imageBitmap != null) {
                Image(
                    bitmap = state.artwork.imageBitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    filterQuality = FilterQuality.Medium,
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        scaleX = breathScale
                        scaleY = breathScale
                    },
                )
            } else {
                Box(
                    Modifier.fillMaxSize().background(
                        Brush.linearGradient(
                            listOf(
                                state.palette.dominant.copy(alpha = 0.85f),
                                state.palette.secondary.copy(alpha = 0.65f),
                                state.palette.deep,
                            ),
                        ),
                    ),
                )
            }
        }
    }
}
