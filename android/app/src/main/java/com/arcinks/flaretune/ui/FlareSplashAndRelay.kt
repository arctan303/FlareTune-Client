package com.arcinks.flaretune.ui

import android.graphics.Matrix
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.R
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.sin

internal val FlareBrandTeal = Color(0xFF079B84)
internal val FlareBrandBlue = Color(0xFF2287B4)
internal val FlareBrandIndigo = Color(0xFF506FD7)
internal val FlareBrandGradientColors = listOf(FlareBrandTeal, FlareBrandBlue, FlareBrandIndigo)

internal val SplashBrandWhite = Color(0xFFFAFAFA)
internal val SplashBrandCharcoal = Color(0xFF18181B)

internal const val SPLASH_HOLD_MS = 160
internal const val SPLASH_THEME_BRIDGE_MS = 160
internal const val SPLASH_SYSTEM_REMOVAL_TIMEOUT_MS = 450L
internal const val SPLASH_HOME_READY_TIMEOUT_MS = 220L
internal const val SPLASH_BEAT_MS = 320
internal const val SPLASH_OPEN_MS = 480
private const val SPLASH_REDUCED_MOTION_OPEN_MS = 150
private const val SPLASH_ACCELERATED_FADE_MS = 180
private const val SPLASH_SLOW_FRAME_THRESHOLD_NS = 50_000_000L
private const val SPLASH_SLOW_FRAME_STREAK_LIMIT = 2

// Canonical 108x108 viewport constants shared pixel-for-pixel with ic_splash_brand.xml
private const val SPLASH_VIEWPORT = 108f
private const val DISC_RING_RADIUS = 25.5f
private const val DISC_RING_STROKE = 5.4f
private const val DISC_RING_END_STROKE = 2.2f
private const val DISC_RING_GAP_CENTER_DEG = -35f
private const val DISC_RING_GAP_REST_DEG = 28f
private const val DISC_GROOVE_RATIO = 20.5f / 25.5f
private const val DISC_GROOVE_STROKE = 1.4f
private const val DISC_GROOVE_START_DEG = 30f
private const val DISC_GROOVE_SWEEP_DEG = 205f
private const val NOTE_OFFSET_X = 1.5f
private const val NOTE_OFFSET_Y = 1.0f
private const val NOTE_BASE_SCALE = 0.62f

private data class CubicSegment(
    val x0: Float,
    val y0: Float,
    val cx1: Float,
    val cy1: Float,
    val cx2: Float,
    val cy2: Float,
    val x1: Float,
    val y1: Float,
)

// C1 geometric refinement in a 64x64 viewBox (retained for LoginAvatarBadge empty-username glyph).
private val Wave4Segments = listOf(
    CubicSegment(9f, 35.5f, 12.5f, 28.5f, 15.5f, 20f, 22.5f, 20f),
    CubicSegment(22.5f, 20f, 26.75f, 20f, 29.375f, 26f, 32f, 32f),
    CubicSegment(32f, 32f, 34.625f, 38f, 37.25f, 44f, 41.5f, 44f),
    CubicSegment(41.5f, 44f, 48.5f, 44f, 51.5f, 35.5f, 55f, 28.5f),
)

/**
 * Exact Android 12+ system SplashScreen icon view geometry so the Compose splash overlay
 * takes over pixel-for-pixel at the exact same location and size without any visual jump.
 */
@Immutable
data class SplashHandoffMetrics(
    val iconWidthPx: Int,
    val iconHeightPx: Int,
    val centerXInWindow: Float,
    val centerYInWindow: Float,
)

/**
 * Immutable frame snapshot for the MP-D04 Option 4 (White Disc + Single Eighth Note)
 * three-beat one-shot splash aperture animation.
 */
@Immutable
internal data class SplashApertureFrame(
    val ringRadiusPx: Float,
    val apertureHoleRadiusPx: Float,
    val scrimAlpha: Float,
    val ringRotationDeg: Float,
    val ringGapDeg: Float,
    val ringStrokeWidthPx: Float,
    val ringAlpha: Float,
    val innerGrooveAlpha: Float,
    val noteBounce: Float,
    val noteLiftPx: Float,
    val noteScale: Float,
    val noteHeadScale: Float,
    val noteAlpha: Float,
    val useApertureCutout: Boolean,
)

internal object SplashApertureMath {
    private fun smoothstep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private fun easeInOutSine(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return (-(cos(PI * c) - 1.0) / 2.0).toFloat()
    }

    fun computeMaxApertureRadiusPx(
        widthPx: Float,
        heightPx: Float,
        centerX: Float,
        centerY: Float,
        extraPaddingPx: Float,
    ): Float {
        val maxDx = max(centerX, widthPx - centerX).coerceAtLeast(0f)
        val maxDy = max(centerY, heightPx - centerY).coerceAtLeast(0f)
        return hypot(maxDx, maxDy) + extraPaddingPx
    }

    fun evaluate(
        beatProgress: Float,
        openProgress: Float,
        breatheScale: Float,
        unitScale: Float,
        maxApertureRadiusPx: Float,
        useApertureCutout: Boolean,
        acceleratedScrimFade: Float = 0f,
    ): SplashApertureFrame {
        val bt = beatProgress.coerceIn(0f, 1f)
        val ot = openProgress.coerceIn(0f, 1f)
        val safeUnit = unitScale.coerceAtLeast(0.01f)
        val baseRingRadiusPx = DISC_RING_RADIUS * safeUnit
        val targetMaxR = max(maxApertureRadiusPx, baseRingRadiusPx + 1f)

        val easedOpen = FlareMotion.SplashSmoothSCurve.transform(ot)
        val ringRadiusPx = lerp(baseRingRadiusPx, targetMaxR, easedOpen) * breatheScale
        // Smoothly bloom the center aperture hole from 0 -> inner ring edge over the first 22%
        // of Beat 3 so the center never pops open in a single frame.
        val holeReveal = smoothstep(ot / 0.22f)
        val apertureHoleRadiusPx = if (useApertureCutout && ot > 0f) {
            ((ringRadiusPx - 2f * safeUnit).coerceAtLeast(0f) * holeReveal)
        } else {
            0f
        }
        val scrimAlpha = if (useApertureCutout) {
            val baseAlpha = if (ot < 0.995f) 1f else 0f
            baseAlpha * (1f - smoothstep(acceleratedScrimFade))
        } else {
            1f - smoothstep((ot - 0.08f) / 0.78f)
        }

        // Beat 2: +80 deg smooth clockwise spin; Beat 3: +64 deg continuous follow-through.
        val beatSpinDeg = easeInOutSine(bt) * 80f
        val openSpinDeg = easedOpen * 64f
        val ringRotationDeg = beatSpinDeg + openSpinDeg

        // Micro-gap closes smoothly into a full aperture ring over the first ~42% of Beat 3.
        val ringGapDeg = lerp(DISC_RING_GAP_REST_DEG, 0f, (ot * 2.4f).coerceIn(0f, 1f))
        val ringStrokeWidthPx = lerp(DISC_RING_STROKE, DISC_RING_END_STROKE, easedOpen) * safeUnit
        val ringAlpha = 1f - smoothstep((ot - 0.25f) / 0.68f)

        val grooveShimmer = if (ot <= 0f) {
            0.36f + sin(bt * PI).toFloat() * 0.14f
        } else {
            0.36f * (1f - (ot / 0.40f).coerceIn(0f, 1f))
        }
        val innerGrooveAlpha = (ringAlpha * grooveShimmer).coerceIn(0f, 1f)

        val noteBounce = if (ot <= 0f) sin(bt * PI).toFloat() else 0f
        val noteOpenProgress = (ot / 0.36f).coerceIn(0f, 1f)
        val noteOpenEased = FlareMotion.StandardDecelerate.transform(noteOpenProgress)
        val noteLiftPx = (noteBounce * 3.5f + noteOpenEased * 8.0f) * safeUnit
        val noteScale = NOTE_BASE_SCALE * lerp(1f, 1.38f, noteOpenEased) * breatheScale
        val noteHeadScale = 1f + noteBounce * 0.08f
        val noteAlpha = 1f - smoothstep(noteOpenProgress)

        return SplashApertureFrame(
            ringRadiusPx = ringRadiusPx,
            apertureHoleRadiusPx = apertureHoleRadiusPx,
            scrimAlpha = scrimAlpha,
            ringRotationDeg = ringRotationDeg,
            ringGapDeg = ringGapDeg,
            ringStrokeWidthPx = ringStrokeWidthPx,
            ringAlpha = ringAlpha,
            innerGrooveAlpha = innerGrooveAlpha,
            noteBounce = noteBounce,
            noteLiftPx = noteLiftPx,
            noteScale = noteScale,
            noteHeadScale = noteHeadScale,
            noteAlpha = noteAlpha,
            useApertureCutout = useApertureCutout,
        )
    }
}

/**
 * Determines whether the cold-open destination has its initial snapshot ready behind the splash
 * so the aperture reveal never exposes a transient blank home screen.
 */
internal fun isSplashDestinationReady(state: ClientUiState): Boolean {
    if (state.screen == ClientScreen.RESTORING) return false
    if (state.screen != ClientScreen.LIBRARY) return true
    val hasContent = state.homeLibrarySongs.isNotEmpty() ||
        state.continueListeningSongs.isNotEmpty() ||
        state.discoverySongs.isNotEmpty() ||
        state.songs.isNotEmpty() ||
        state.playlists.isNotEmpty() ||
        state.albums.isNotEmpty() ||
        state.playHistory.isNotEmpty() ||
        state.favoriteSongs.isNotEmpty()
    val initialLoadSettled = state.playbackReady &&
        !state.loading &&
        !state.homeLibraryLoading &&
        !state.discoveryLoading &&
        !state.playlistsLoading &&
        !state.albumsLoading &&
        !state.busy
    return hasContent || initialLoadSettled
}

private fun buildSingleNoteWingPath(): Path = Path().apply {
    moveTo(0f, -1.5f)
    cubicTo(10f, -1.5f, 20f, 3.2f, 22f, 13.5f)
    cubicTo(17.2f, 8.6f, 10.5f, 6.8f, 0f, 7.2f)
    close()
}

/**
 * Pre-unioned single eighth note path (stem + flowing tail wing + tilted notehead) in local note
 * coordinates so translucent fade-out during Beat 3 renders in one pass with zero overlap seam.
 */
private fun buildUnifiedSingleNotePath(): Path {
    val stem = Path().apply {
        addRoundRect(
            RoundRect(
                left = -1.5f,
                top = -24f,
                right = 6.1f,
                bottom = 12f,
                cornerRadius = CornerRadius(3.8f, 3.8f),
            ),
        )
    }
    val wing = buildSingleNoteWingPath().apply {
        translate(Offset(2.5f, -22f))
    }
    val headAndroid = android.graphics.Path().apply {
        addOval(-12.6f, -10.2f, 12.6f, 10.2f, android.graphics.Path.Direction.CW)
        val matrix = Matrix().apply {
            postRotate(-14.9f)
            postTranslate(-6.5f, 13.5f)
        }
        transform(matrix)
    }
    val head = headAndroid.asComposePath()
    val stemAndWing = Path.combine(PathOperation.Union, stem, wing)
    return Path.combine(PathOperation.Union, stemAndWing, head)
}

private fun DrawScope.drawArticulatedSingleNote(
    color: Color,
    wingPath: Path,
    headScale: Float,
    tailLift: Float,
) {
    // Rounded stem
    drawRoundRect(
        color = color,
        topLeft = Offset(-1.5f, -24f),
        size = Size(7.6f, 36f),
        cornerRadius = CornerRadius(3.8f, 3.8f),
    )
    // Flowing tail wing with slight upward perk on beat
    withTransform({
        translate(2.5f, -22f)
        rotate(tailLift * -8f, Offset.Zero)
    }) {
        drawPath(path = wingPath, color = color)
    }
    // Plump tilted elliptical notehead
    withTransform({
        translate(-6.5f, 13.5f)
        scale(headScale, headScale, Offset.Zero)
        rotate(-14.9f, Offset.Zero)
    }) {
        drawOval(
            color = color,
            topLeft = Offset(-12.6f, -10.2f),
            size = Size(25.2f, 20.4f),
        )
    }
}

/**
 * Crisp C1 wave brand emblem using normalized 64x64 cubic Beziers.
 */
@Composable
internal fun FlareFlowWaveMark(
    modifier: Modifier = Modifier,
    strokeFraction: Float = 7.2f / 64f,
    colors: List<Color> = FlareBrandGradientColors,
) {
    Canvas(modifier = modifier) {
        val scaleX = size.width / 64f
        val scaleY = size.height / 64f
        val path = Path().apply {
            moveTo(Wave4Segments[0].x0 * scaleX, Wave4Segments[0].y0 * scaleY)
            for (seg in Wave4Segments) {
                cubicTo(
                    seg.cx1 * scaleX,
                    seg.cy1 * scaleY,
                    seg.cx2 * scaleX,
                    seg.cy2 * scaleY,
                    seg.x1 * scaleX,
                    seg.y1 * scaleY,
                )
            }
        }
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = colors,
                start = Offset(9f * scaleX, 36f * scaleY),
                end = Offset(55f * scaleX, 28f * scaleY),
            ),
            style = Stroke(
                width = size.minDimension * strokeFraction,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round,
            ),
        )
    }
}

/**
 * Login header avatar badge with subtle acoustic halo and animated initial symbol.
 */
@Composable
internal fun LoginAvatarBadge(
    username: String,
    busy: Boolean,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val initial = remember(username) { username.trim().take(1).uppercase(Locale.ROOT) }
    val pulseTransition = rememberInfiniteTransition(label = "login_avatar_busy")
    val pulse by pulseTransition.animateFloat(
        initialValue = 1f,
        targetValue = 1.07f,
        animationSpec = infiniteRepeatable(
            animation = tween(720, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "login_avatar_ring_scale",
    )

    val ringSize = size + 10.dp

    Box(
        modifier = modifier
            .size(ringSize)
            .testTag("login_avatar_badge"),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val s = if (busy) pulse else 1f
                    scaleX = s
                    scaleY = s
                    alpha = if (busy) 0.88f else 0.48f
                },
        ) {
            val stroke = 2.dp.toPx()
            drawCircle(
                brush = Brush.linearGradient(FlareBrandGradientColors),
                radius = (this.size.minDimension - stroke) / 2f,
                style = Stroke(width = stroke),
            )
        }

        Box(
            modifier = Modifier
                .size(size)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = initial,
                transitionSpec = {
                    (fadeIn(tween(180)) + scaleIn(tween(180), initialScale = 0.82f)) togetherWith
                        (fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.82f))
                },
                label = "login_avatar_symbol",
            ) { currentInitial ->
                if (currentInitial.isNotBlank()) {
                    Text(
                        text = currentInitial,
                        fontSize = (size.value * 0.44f).sp,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    FlareFlowWaveMark(
                        modifier = Modifier.size(size * 0.60f),
                        colors = listOf(
                            MaterialTheme.colorScheme.onPrimary,
                            MaterialTheme.colorScheme.onPrimary,
                        ),
                    )
                }
            }
        }
    }
}

@Composable
private fun RestoringSplashLabel(
    colorProvider: () -> Color,
    alphaProvider: () -> Float,
    translationProvider: (Size) -> Offset,
    modifier: Modifier = Modifier,
) {
    Text(
        text = stringResource(R.string.ft_restoring),
        style = MaterialTheme.typography.bodySmall,
        color = colorProvider(),
        textAlign = TextAlign.Center,
        modifier = modifier
            .padding(horizontal = 24.dp)
            .graphicsLayer {
                alpha = alphaProvider()
                val offset = translationProvider(size)
                translationX = offset.x
                translationY = offset.y
            },
    )
}

/**
 * Pure-GPU single-pass one-shot cold-open & account-switch splash overlay (MP-D04 Option 4):
 * 1) Pixel-locked handoff from Android 12+ system splash with zero-race first-frame draw callback
 *    and system-removal synchronized 160ms system-theme -> App-theme color bridge (no flash).
 * 2) Bounded (<= 220ms) local home cache readiness wait during Beat 1 poise (or soft breathing +
 *    delayed status label while `ClientScreen.RESTORING` is active).
 * 3) Beat 2 (~320ms): outer vinyl ring smoothly rotates +80 deg clockwise while the center eighth
 *    note subtly perks; frame deltas are sampled here so slow GPUs select non-clipped fallback
 *    before Beat 3 opens.
 * 4) Beat 3 (~480ms): ring micro-gap closes and center aperture blooms smoothly from 0 to full
 *    viewport via single-pass `PathFillType.EvenOdd` (zero Offscreen / BlendMode.Clear / blur),
 *    revealing static Home behind; mid-flight jank smoothly accelerates border fade without ever
 *    re-covering the revealed center.
 */
@Composable
internal fun ColdOpenSplashOverlay(
    state: ClientUiState,
    handoff: SplashHandoffMetrics?,
    systemSplashRemoved: Boolean = true,
    onFirstFrameDrawn: (Boolean) -> Unit = {},
    onFinished: () -> Unit,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hostView = LocalView.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }

    val isColdOpen = state.splashNonce == 0
    val targetDark = isFlareDarkTheme()
    val targetScrimColor = MaterialTheme.colorScheme.background
    val targetEmblemColor = if (targetDark) SplashBrandWhite else SplashBrandCharcoal

    // Cold-open frame 0 matches Android's system splash resources to avoid any light/dark flash
    // when the user forces an in-app theme different from the system theme.
    val initialScrimColor = remember(isColdOpen, context) {
        if (isColdOpen) {
            runCatching { Color(ContextCompat.getColor(context, R.color.page_background)) }
                .getOrDefault(targetScrimColor)
        } else {
            targetScrimColor
        }
    }
    val initialEmblemColor = remember(isColdOpen, context) {
        if (isColdOpen) {
            runCatching { Color(ContextCompat.getColor(context, R.color.splash_brand_fg)) }
                .getOrDefault(targetEmblemColor)
        } else {
            targetEmblemColor
        }
    }

    var bridgeFromScrim by remember { mutableStateOf(initialScrimColor) }
    var bridgeToScrim by remember { mutableStateOf(initialScrimColor) }
    var bridgeFromEmblem by remember { mutableStateOf(initialEmblemColor) }
    var bridgeToEmblem by remember { mutableStateOf(initialEmblemColor) }
    val themeBridgeAnim = remember { Animatable(1f) }
    var handoffGateReleased by remember { mutableStateOf(!isColdOpen || systemSplashRemoved) }

    val beatAnim = remember { Animatable(0f) }
    val openAnim = remember { Animatable(0f) }
    val acceleratedFadeAnim = remember { Animatable(0f) }
    val breatheAnim = remember { Animatable(1f) }
    val restoringLabelAlpha = remember { Animatable(0f) }
    var useApertureCutout by remember { mutableStateOf(animatorsEnabled) }

    val latestState by rememberUpdatedState(state)
    val latestSystemSplashRemoved by rememberUpdatedState(systemSplashRemoved)
    val latestOnFirstFrameDrawn by rememberUpdatedState(onFirstFrameDrawn)
    val latestOnFinished by rememberUpdatedState(onFinished)

    // Synchronous initial window origin avoids a 1-frame jump in split-screen / freeform windows.
    var rootWindowOrigin by remember(hostView) {
        val loc = IntArray(2)
        hostView.getLocationInWindow(loc)
        mutableStateOf(Offset(loc[0].toFloat(), loc[1].toFloat()))
    }
    var rootSize by remember { mutableStateOf(IntSize.Zero) }

    val notifiedDraws = remember { BooleanArray(2) }
    val scrimPath = remember { Path().apply { fillType = PathFillType.EvenOdd } }
    val noteWingPath = remember { buildSingleNoteWingPath() }
    val unifiedNotePath = remember { buildUnifiedSingleNotePath() }

    // Reactive cross-theme color bridge: stays locked to exact system splash colors until the
    // Android 12+ SplashScreenView is removed (or gate timeout), then smoothly bridges in 160ms
    // and also smoothly handles any late themeMode changes.
    LaunchedEffect(isColdOpen, handoffGateReleased, targetScrimColor, targetEmblemColor) {
        if (isColdOpen && !handoffGateReleased) return@LaunchedEffect
        if (bridgeToScrim == targetScrimColor && bridgeToEmblem == targetEmblemColor) return@LaunchedEffect
        val currentT = themeBridgeAnim.value.coerceIn(0f, 1f)
        bridgeFromScrim = lerpColor(bridgeFromScrim, bridgeToScrim, currentT)
        bridgeFromEmblem = lerpColor(bridgeFromEmblem, bridgeToEmblem, currentT)
        bridgeToScrim = targetScrimColor
        bridgeToEmblem = targetEmblemColor
        themeBridgeAnim.snapTo(0f)
        themeBridgeAnim.animateTo(
            targetValue = 1f,
            animationSpec = tween(
                durationMillis = SPLASH_THEME_BRIDGE_MS,
                easing = FlareMotion.StandardDecelerate,
            ),
        )
    }

    LaunchedEffect(Unit) {
        try {
            // Frame 0 draws pixel-locked system splash geometry & colors before any clock advances.
            withFrameNanos { }

            // Wait for Android 12+ SplashScreenView removal before starting color bridge & Beat 1
            // so the system splash never lifts onto an already-shifted color or rotated ring.
            if (isColdOpen && !latestSystemSplashRemoved) {
                withTimeoutOrNull(SPLASH_SYSTEM_REMOVAL_TIMEOUT_MS) {
                    snapshotFlow { latestSystemSplashRemoved }.first { it }
                }
            }
            handoffGateReleased = true

            val enteredViaRestoring = latestState.screen == ClientScreen.RESTORING
            if (enteredViaRestoring) {
                coroutineScope {
                    val breatheJob = if (animatorsEnabled) {
                        launch {
                            while (true) {
                                breatheAnim.animateTo(1.045f, tween(650, easing = FastOutSlowInEasing))
                                breatheAnim.animateTo(1.0f, tween(650, easing = FastOutSlowInEasing))
                            }
                        }
                    } else {
                        null
                    }
                    val labelJob = launch {
                        delay(240)
                        restoringLabelAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
                    }
                    snapshotFlow { latestState.screen }.first { it != ClientScreen.RESTORING }
                    breatheJob?.cancel()
                    labelJob.cancel()
                }
                coroutineScope {
                    launch { breatheAnim.animateTo(1f, tween(80, easing = FastOutSlowInEasing)) }
                    launch { restoringLabelAlpha.animateTo(0f, tween(80, easing = FastOutSlowInEasing)) }
                    launch {
                        withTimeoutOrNull(SPLASH_HOME_READY_TIMEOUT_MS) {
                            snapshotFlow { isSplashDestinationReady(latestState) }.first { it }
                        }
                    }
                }
                // Let newly mounted destination compose, measure, and upload RenderNodes behind scrim.
                repeat(3) { withFrameNanos { } }
            } else {
                // Beat 1: calm poise while waiting for bounded local home cache readiness (<= 220ms).
                coroutineScope {
                    launch { delay(SPLASH_HOLD_MS.toLong()) }
                    launch {
                        withTimeoutOrNull(SPLASH_HOME_READY_TIMEOUT_MS) {
                            snapshotFlow { isSplashDestinationReady(latestState) }.first { it }
                        }
                    }
                }
                repeat(2) { withFrameNanos { } }
            }

            if (!animatorsEnabled) {
                useApertureCutout = false
                openAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = SPLASH_REDUCED_MOTION_OPEN_MS,
                        easing = FlareMotion.StandardDecelerate,
                    ),
                )
            } else {
                // Beat 2: outer vinyl ring clockwise spin (+80 deg) + subtle single-note perk.
                // Sample frame deltas here so heavily burdened GPUs select non-clipped fallback
                // before Beat 3 ever opens an aperture hole.
                var lastBeatWallNanos = 0L
                var beatSlowStreak = 0
                beatAnim.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = SPLASH_BEAT_MS,
                        easing = LinearEasing,
                    ),
                ) {
                    if (useApertureCutout) {
                        val nowNanos = System.nanoTime()
                        if (lastBeatWallNanos != 0L) {
                            if (nowNanos - lastBeatWallNanos > SPLASH_SLOW_FRAME_THRESHOLD_NS) {
                                beatSlowStreak++
                                if (beatSlowStreak >= SPLASH_SLOW_FRAME_STREAK_LIMIT) {
                                    useApertureCutout = false
                                }
                            } else {
                                beatSlowStreak = 0
                            }
                        }
                        lastBeatWallNanos = nowNanos
                    }
                }

                // Beat 3: micro-gap closes into full ring and opens via EvenOdd aperture.
                // If jank occurs after the aperture is already open, smoothly accelerate the
                // remaining border fade instead of closing the opened center back up.
                coroutineScope {
                    var lastOpenWallNanos = 0L
                    var openSlowStreak = 0
                    var acceleratedFadeStarted = false
                    openAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = SPLASH_OPEN_MS,
                            easing = LinearEasing,
                        ),
                    ) {
                        if (useApertureCutout && !acceleratedFadeStarted) {
                            val nowNanos = System.nanoTime()
                            if (lastOpenWallNanos != 0L) {
                                if (nowNanos - lastOpenWallNanos > SPLASH_SLOW_FRAME_THRESHOLD_NS) {
                                    openSlowStreak++
                                    if (openSlowStreak >= SPLASH_SLOW_FRAME_STREAK_LIMIT) {
                                        if (value <= 0.02f) {
                                            useApertureCutout = false
                                        } else {
                                            acceleratedFadeStarted = true
                                            launch {
                                                acceleratedFadeAnim.animateTo(
                                                    targetValue = 1f,
                                                    animationSpec = tween(
                                                        durationMillis = SPLASH_ACCELERATED_FADE_MS,
                                                        easing = FlareMotion.StandardDecelerate,
                                                    ),
                                                )
                                            }
                                        }
                                    }
                                } else {
                                    openSlowStreak = 0
                                }
                            }
                            lastOpenWallNanos = nowNanos
                        }
                    }
                }
            }
        } finally {
            latestOnFinished()
        }
    }

    val fallbackEmblemBasePx = with(density) { 288.dp.toPx() }
    val apertureExtraPadPx = with(density) { 28.dp.toPx() }
    val labelGapBelowRingPx = with(density) { 28.dp.toPx() }
    val blockUnderlyingInput by remember { derivedStateOf { openAnim.value < 0.05f } }
    val showRestoringLabel by remember {
        derivedStateOf { latestState.screen == ClientScreen.RESTORING || restoringLabelAlpha.value > 0.005f }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (blockUnderlyingInput) {
                    Modifier.pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) {
                                awaitPointerEvent().changes.forEach { it.consume() }
                            }
                        }
                    }
                } else {
                    Modifier
                },
            )
            .onGloballyPositioned { coords ->
                rootWindowOrigin = coords.positionInWindow()
                rootSize = coords.size
            }
            .drawWithContent {
                drawContent()
                if (size.width > 0f && size.height > 0f) {
                    val handoffApplied = handoff != null
                    val slot = if (handoffApplied) 1 else 0
                    if (!notifiedDraws[slot]) {
                        notifiedDraws[slot] = true
                        latestOnFirstFrameDrawn(handoffApplied)
                    }
                }
            }
            .testTag("cold_open_splash")
            .clearAndSetSemantics { },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val rootW = size.width
            val rootH = size.height
            if (rootW <= 0f || rootH <= 0f) return@Canvas

            val fallbackEmblemPx = minOf(fallbackEmblemBasePx, minOf(rootW, rootH) * 0.80f)
                .coerceAtLeast(1f)
            val emblemWidthPx = handoff?.iconWidthPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
            val emblemHeightPx = handoff?.iconHeightPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
            val emblemCenterX = handoff?.let { it.centerXInWindow - rootWindowOrigin.x } ?: (rootW / 2f)
            val emblemCenterY = handoff?.let { it.centerYInWindow - rootWindowOrigin.y } ?: (rootH / 2f)
            val unitScale = minOf(emblemWidthPx, emblemHeightPx) / SPLASH_VIEWPORT

            val maxApertureR = SplashApertureMath.computeMaxApertureRadiusPx(
                widthPx = rootW,
                heightPx = rootH,
                centerX = emblemCenterX,
                centerY = emblemCenterY,
                extraPaddingPx = apertureExtraPadPx,
            )

            val frame = SplashApertureMath.evaluate(
                beatProgress = beatAnim.value,
                openProgress = openAnim.value,
                breatheScale = breatheAnim.value,
                unitScale = unitScale,
                maxApertureRadiusPx = maxApertureR,
                useApertureCutout = useApertureCutout,
                acceleratedScrimFade = acceleratedFadeAnim.value,
            )

            val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
            val scrimColor = lerpColor(bridgeFromScrim, bridgeToScrim, bridgeT)
            val emblemColor = lerpColor(bridgeFromEmblem, bridgeToEmblem, bridgeT)

            // 1) Pure-GPU single-pass EvenOdd aperture scrim (or fallback non-clipped fade)
            if (frame.scrimAlpha > 0.005f) {
                if (frame.useApertureCutout && frame.apertureHoleRadiusPx > 0.5f) {
                    scrimPath.rewind()
                    scrimPath.fillType = PathFillType.EvenOdd
                    scrimPath.addRect(Rect(0f, 0f, rootW, rootH))
                    scrimPath.addOval(
                        Rect(
                            left = emblemCenterX - frame.apertureHoleRadiusPx,
                            top = emblemCenterY - frame.apertureHoleRadiusPx,
                            right = emblemCenterX + frame.apertureHoleRadiusPx,
                            bottom = emblemCenterY + frame.apertureHoleRadiusPx,
                        ),
                    )
                    drawPath(path = scrimPath, color = scrimColor, alpha = frame.scrimAlpha)
                } else {
                    drawRect(color = scrimColor, alpha = frame.scrimAlpha)
                }
            }

            // 2) Outer vinyl ring + inner fine groove arc
            if (frame.ringAlpha > 0.005f) {
                withTransform({
                    translate(emblemCenterX, emblemCenterY)
                    rotate(frame.ringRotationDeg, Offset.Zero)
                }) {
                    val ringStroke = Stroke(
                        width = frame.ringStrokeWidthPx,
                        cap = StrokeCap.Round,
                    )
                    if (frame.ringGapDeg <= 0.1f) {
                        drawCircle(
                            color = emblemColor,
                            radius = frame.ringRadiusPx,
                            center = Offset.Zero,
                            alpha = frame.ringAlpha,
                            style = ringStroke,
                        )
                    } else {
                        val r = frame.ringRadiusPx
                        drawArc(
                            color = emblemColor,
                            startAngle = DISC_RING_GAP_CENTER_DEG + frame.ringGapDeg / 2f,
                            sweepAngle = 360f - frame.ringGapDeg,
                            useCenter = false,
                            topLeft = Offset(-r, -r),
                            size = Size(r * 2f, r * 2f),
                            alpha = frame.ringAlpha,
                            style = ringStroke,
                        )
                    }

                    if (frame.innerGrooveAlpha > 0.005f) {
                        val grooveR = frame.ringRadiusPx * DISC_GROOVE_RATIO
                        drawArc(
                            color = emblemColor,
                            startAngle = DISC_GROOVE_START_DEG,
                            sweepAngle = DISC_GROOVE_SWEEP_DEG,
                            useCenter = false,
                            topLeft = Offset(-grooveR, -grooveR),
                            size = Size(grooveR * 2f, grooveR * 2f),
                            alpha = frame.innerGrooveAlpha,
                            style = Stroke(
                                width = DISC_GROOVE_STROKE * unitScale,
                                cap = StrokeCap.Round,
                            ),
                        )
                    }
                }
            }

            // 3) Centered sculpted single eighth note
            if (frame.noteAlpha > 0.005f) {
                val noteCenterX = emblemCenterX + NOTE_OFFSET_X * unitScale
                val noteCenterY = emblemCenterY + NOTE_OFFSET_Y * unitScale - frame.noteLiftPx
                val totalNoteScale = frame.noteScale * unitScale
                withTransform({
                    translate(noteCenterX, noteCenterY)
                    scale(totalNoteScale, totalNoteScale, Offset.Zero)
                }) {
                    if (frame.noteBounce > 0.001f) {
                        drawArticulatedSingleNote(
                            color = emblemColor.copy(alpha = frame.noteAlpha),
                            wingPath = noteWingPath,
                            headScale = frame.noteHeadScale,
                            tailLift = frame.noteBounce,
                        )
                    } else {
                        drawPath(
                            path = unifiedNotePath,
                            color = emblemColor,
                            alpha = frame.noteAlpha,
                        )
                    }
                }
            }
        }

        if (showRestoringLabel) {
            RestoringSplashLabel(
                colorProvider = {
                    val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
                    lerpColor(bridgeFromEmblem, bridgeToEmblem, bridgeT).copy(alpha = 0.68f)
                },
                alphaProvider = {
                    val t = openAnim.value.coerceIn(0f, 1f)
                    val labelFadeOut = 1f - (t / 0.35f).coerceIn(0f, 1f)
                    restoringLabelAlpha.value.coerceIn(0f, 1f) * labelFadeOut
                },
                translationProvider = { labelSize ->
                    val rootW = rootSize.width.toFloat()
                    val rootH = rootSize.height.toFloat()
                    val fallbackEmblemPx = if (rootW > 0f && rootH > 0f) {
                        minOf(fallbackEmblemBasePx, minOf(rootW, rootH) * 0.80f).coerceAtLeast(1f)
                    } else {
                        fallbackEmblemBasePx
                    }
                    val emblemHeightPx = handoff?.iconHeightPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
                    val emblemCenterX = handoff?.let { it.centerXInWindow - rootWindowOrigin.x } ?: (rootW / 2f)
                    val emblemCenterY = handoff?.let { it.centerYInWindow - rootWindowOrigin.y } ?: (rootH / 2f)
                    val ringBottomOffsetPx = emblemHeightPx * (DISC_RING_RADIUS / SPLASH_VIEWPORT) + labelGapBelowRingPx
                    Offset(
                        x = (emblemCenterX - labelSize.width / 2f).coerceIn(0f, (rootW - labelSize.width).coerceAtLeast(0f)),
                        y = emblemCenterY + ringBottomOffsetPx,
                    )
                },
                modifier = Modifier.align(Alignment.TopStart),
            )
        }
    }
}
