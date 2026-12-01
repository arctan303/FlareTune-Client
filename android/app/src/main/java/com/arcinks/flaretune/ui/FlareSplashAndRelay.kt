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
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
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
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.R
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

internal val FlareBrandTeal = Color(0xFF079B84)
internal val FlareBrandBlue = Color(0xFF2287B4)
internal val FlareBrandIndigo = Color(0xFF506FD7)
internal val FlareBrandGradientColors = listOf(FlareBrandTeal, FlareBrandBlue, FlareBrandIndigo)

internal val SplashBrandWhite = Color(0xFFFAFAFA)
internal val SplashBrandCharcoal = Color(0xFF18181B)

internal const val SPLASH_THEME_BRIDGE_MS = 160
internal const val SPLASH_SYSTEM_REMOVAL_TIMEOUT_MS = 180L
internal const val SPLASH_EXIT_MS = 360
private const val SPLASH_REDUCED_MOTION_EXIT_MS = 150
private const val SPLASH_SETTLE_FRAME_MAX_NS = 45_000_000L
private const val SPLASH_SETTLE_BUDGET_NS = 320_000_000L
private const val SPLASH_SETTLE_MAX_FRAMES = 24
private const val SPLASH_EXIT_TARGET_SCALE = 1.32f
private const val SPLASH_EXIT_ROTATION_DEG = 36f

// Canonical 108x108 viewport constants shared pixel-for-pixel with ic_splash_brand.xml
private const val SPLASH_VIEWPORT = 108f
private const val DISC_RING_RADIUS = 25.5f
private const val DISC_RING_STROKE = 5.4f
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
 * Immutable GPU-layer transform snapshot for the cold-open & account-switch splash exit.
 * Drives pure `graphicsLayer` scale, rotation, and alpha with zero per-frame Path tessellation
 * or EvenOdd cutout overdraw, keeping high-refresh-rate tablets locked at 120fps.
 */
@Immutable
internal data class SplashExitFrame(
    val scrimAlpha: Float,
    val emblemAlpha: Float,
    val emblemScale: Float,
    val emblemRotationDeg: Float,
)

internal object SplashExitMath {
    private fun smoothstep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    fun evaluate(
        progress: Float,
        reducedMotion: Boolean = false,
    ): SplashExitFrame {
        val t = progress.coerceIn(0f, 1f)
        val eased = FlareMotion.EmphasizedDecelerate.transform(t)
        val scrimAlpha = 1f - smoothstep((t - 0.04f) / 0.88f)
        val emblemAlpha = 1f - smoothstep((t - 0.04f) / 0.72f)
        val emblemScale = if (reducedMotion) 1f else lerp(1f, SPLASH_EXIT_TARGET_SCALE, eased)
        val emblemRotationDeg = if (reducedMotion) 0f else lerp(0f, SPLASH_EXIT_ROTATION_DEG, eased)
        return SplashExitFrame(
            scrimAlpha = scrimAlpha,
            emblemAlpha = emblemAlpha,
            emblemScale = emblemScale,
            emblemRotationDeg = emblemRotationDeg,
        )
    }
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

/**
 * Hardware-composited one-shot cold-open & account-switch splash overlay (MP-D04 Option 4):
 * 1) Pixel-locked handoff from Android 12+ system splash with zero-race first-frame draw callback
 *    and system-removal synchronized 160ms system-theme -> App-theme color bridge (no flash, no
 *    pre-handoff size jump/shrink).
 * 2) Stays calm behind the opaque scrim while session restoration and Home's first layout pass
 *    finish, waiting briefly for 2 settled frames (<= 320ms cap) so the exit animation never
 *    collides with cold-start first-composition spikes.
 * 3) Plays a pure-`graphicsLayer` exit (~360ms): subtle clockwise vinyl turn (+36 deg), gentle
 *    monotone scale-up (1.0x -> 1.32x, never shrinking), and smooth alpha dissolve of emblem &
 *    scrim with zero per-frame Path tessellation or EvenOdd cutout overdraw.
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

    val exitAnim = remember { Animatable(0f) }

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

    val notifiedDraws = remember { BooleanArray(2) }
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

            // Wait for Android 12+ SplashScreenView removal before starting color bridge & exit
            // so the system splash never lifts onto an already-shifted color or moving emblem.
            if (isColdOpen && !latestSystemSplashRemoved) {
                withTimeoutOrNull(SPLASH_SYSTEM_REMOVAL_TIMEOUT_MS) {
                    snapshotFlow { latestSystemSplashRemoved }.first { it }
                }
            }
            handoffGateReleased = true

            // Keep splash calm behind the opaque scrim while session restore finishes, then let
            // the newly mounted destination complete its heavy first layout pass before animating.
            val waitedForRestore = latestState.screen == ClientScreen.RESTORING
            if (waitedForRestore) {
                snapshotFlow { latestState.screen }.first { it != ClientScreen.RESTORING }
            }

            // Bounded settle barrier: wait for 2 consecutive clean frames (<= 45ms) so first-frame
            // composition/layout spikes never collide with the visible GPU exit animation.
            var settleStartNanos = 0L
            var prevFrameNanos = 0L
            var cleanFrames = 0
            var totalFrames = 0
            while (cleanFrames < 2 && totalFrames < SPLASH_SETTLE_MAX_FRAMES) {
                withFrameNanos { frameNanos ->
                    if (settleStartNanos == 0L) {
                        settleStartNanos = frameNanos
                    } else {
                        val dt = frameNanos - prevFrameNanos
                        if (dt in 1L..SPLASH_SETTLE_FRAME_MAX_NS) {
                            cleanFrames++
                        } else {
                            cleanFrames = 0
                        }
                    }
                    prevFrameNanos = frameNanos
                    totalFrames++
                }
                if (settleStartNanos != 0L && prevFrameNanos - settleStartNanos >= SPLASH_SETTLE_BUDGET_NS) {
                    break
                }
            }

            exitAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(
                    durationMillis = if (animatorsEnabled) SPLASH_EXIT_MS else SPLASH_REDUCED_MOTION_EXIT_MS,
                    easing = LinearEasing,
                ),
            )
        } finally {
            latestOnFinished()
        }
    }

    // Matches AOSP's 240dp non-adaptive splash icon box (no background circle) so fallback
    // handoff never oversizes and then shrinks when real SplashScreenView metrics arrive.
    val fallbackEmblemBasePx = with(density) { 240.dp.toPx() }
    val blockUnderlyingInput by remember { derivedStateOf { exitAnim.value < 0.08f } }
    val reducedMotion = !animatorsEnabled
    val showEmblem = !isColdOpen || handoff != null || handoffGateReleased

    BoxWithConstraints(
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
        // 1) Pure RenderNode scrim layer: zero Path allocation or EvenOdd cutout overdraw.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = SplashExitMath.evaluate(exitAnim.value, reducedMotion).scrimAlpha
                }
                .drawBehind {
                    val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
                    drawRect(color = lerpColor(bridgeFromScrim, bridgeToScrim, bridgeT))
                },
        )

        // 2) Fixed-size pixel-locked brand emblem transformed purely via GPU graphicsLayer.
        if (showEmblem) {
            val rootW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
            val rootH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
            val fallbackEmblemPx = minOf(fallbackEmblemBasePx, minOf(rootW, rootH) * 0.80f)
                .coerceAtLeast(1f)
            val emblemWidthPx = handoff?.iconWidthPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
            val emblemHeightPx = handoff?.iconHeightPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
            val emblemCenterX = handoff?.let { it.centerXInWindow - rootWindowOrigin.x } ?: (rootW / 2f)
            val emblemCenterY = handoff?.let { it.centerYInWindow - rootWindowOrigin.y } ?: (rootH / 2f)
            val emblemWidthDp = with(density) { emblemWidthPx.toDp() }
            val emblemHeightDp = with(density) { emblemHeightPx.toDp() }

            Canvas(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(width = emblemWidthDp, height = emblemHeightDp)
                    .graphicsLayer {
                        val frame = SplashExitMath.evaluate(exitAnim.value, reducedMotion)
                        translationX = emblemCenterX - emblemWidthPx / 2f
                        translationY = emblemCenterY - emblemHeightPx / 2f
                        scaleX = frame.emblemScale
                        scaleY = frame.emblemScale
                        rotationZ = frame.emblemRotationDeg
                        alpha = frame.emblemAlpha
                    },
            ) {
                val unitScale = minOf(size.width, size.height) / SPLASH_VIEWPORT
                if (unitScale <= 0f) return@Canvas
                val cx = size.width / 2f
                val cy = size.height / 2f
                val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
                val emblemColor = lerpColor(bridgeFromEmblem, bridgeToEmblem, bridgeT)

                // Outer vinyl ring + subtle inner groove arc (exact parity with ic_splash_brand.xml)
                val r = DISC_RING_RADIUS * unitScale
                drawArc(
                    color = emblemColor,
                    startAngle = DISC_RING_GAP_CENTER_DEG + DISC_RING_GAP_REST_DEG / 2f,
                    sweepAngle = 360f - DISC_RING_GAP_REST_DEG,
                    useCenter = false,
                    topLeft = Offset(cx - r, cy - r),
                    size = Size(r * 2f, r * 2f),
                    style = Stroke(
                        width = DISC_RING_STROKE * unitScale,
                        cap = StrokeCap.Round,
                    ),
                )
                val grooveR = r * DISC_GROOVE_RATIO
                drawArc(
                    color = emblemColor,
                    startAngle = DISC_GROOVE_START_DEG,
                    sweepAngle = DISC_GROOVE_SWEEP_DEG,
                    useCenter = false,
                    topLeft = Offset(cx - grooveR, cy - grooveR),
                    size = Size(grooveR * 2f, grooveR * 2f),
                    alpha = 0.36f,
                    style = Stroke(
                        width = DISC_GROOVE_STROKE * unitScale,
                        cap = StrokeCap.Round,
                    ),
                )

                // Centered sculpted single eighth note (pre-unioned path = zero alpha seam)
                val noteScale = NOTE_BASE_SCALE * unitScale
                withTransform({
                    translate(cx + NOTE_OFFSET_X * unitScale, cy + NOTE_OFFSET_Y * unitScale)
                    scale(noteScale, noteScale, Offset.Zero)
                }) {
                    drawPath(
                        path = unifiedNotePath,
                        color = emblemColor,
                    )
                }
            }
        }
    }
}
