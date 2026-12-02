package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp as lerpColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.R
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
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
internal const val SPLASH_ENTER_MS = 150
internal const val SPLASH_EXIT_MS = 220
private const val SPLASH_REDUCED_MOTION_EXIT_MS = 150
private const val SPLASH_RESTORING_LABEL_DELAY_MS = 240L
private const val SPLASH_SETTLE_FRAME_MAX_NS = 45_000_000L
private const val SPLASH_SETTLE_BUDGET_NS = 320_000_000L
private const val SPLASH_SETTLE_MAX_FRAMES = 24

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
 * Pure alpha fade-out snapshot for cold-open and account-switch splash exit.
 */
@Immutable
internal data class SplashExitFrame(
    val scrimAlpha: Float,
    val emblemAlpha: Float,
)

internal object SplashExitMath {
    fun evaluate(progress: Float): SplashExitFrame {
        val t = progress.coerceIn(0f, 1f)
        val eased = FastOutSlowInEasing.transform(t)
        val alpha = (1f - eased).coerceIn(0f, 1f)
        return SplashExitFrame(
            scrimAlpha = alpha,
            emblemAlpha = alpha,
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

/**
 * Lightweight hardware-composited cold-open & account-switch splash overlay:
 * 1) Pixel-locked handoff from Android 12+ system splash using `ic_splash_brand` directly,
 *    with system-removal synchronized 160ms system-theme -> App-theme color bridge.
 * 2) For account switches (`splashNonce > 0`), softly fades in (`150ms`) and reveals
 *    `R.string.ft_restoring` below the emblem if restoration exceeds `240ms`.
 * 3) Plays a pure alpha fade-out (`220ms`, or `150ms` under reduced motion) with zero scaling or
 *    rotation once destination layout settles.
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

    val enterAnim = remember(isColdOpen, animatorsEnabled) {
        Animatable(if (!isColdOpen && animatorsEnabled) 0f else 1f)
    }
    val exitAnim = remember { Animatable(0f) }
    var showRestoringLabel by remember { mutableStateOf(false) }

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

    LaunchedEffect(isColdOpen, state.screen) {
        if (!isColdOpen && state.screen == ClientScreen.RESTORING) {
            delay(SPLASH_RESTORING_LABEL_DELAY_MS)
            showRestoringLabel = true
        }
    }

    LaunchedEffect(Unit) {
        try {
            // Frame 0 draws pixel-locked system splash geometry & colors before any clock advances.
            withFrameNanos { }

            val enterJob = if (!isColdOpen && animatorsEnabled) {
                launch {
                    enterAnim.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(
                            durationMillis = SPLASH_ENTER_MS,
                            easing = FlareMotion.StandardDecelerate,
                        ),
                    )
                }
            } else {
                null
            }

            // Wait for Android 12+ SplashScreenView removal before starting color bridge & exit
            // so the system splash never lifts onto an already-shifted color or fading emblem.
            if (isColdOpen && !latestSystemSplashRemoved) {
                withTimeoutOrNull(SPLASH_SYSTEM_REMOVAL_TIMEOUT_MS) {
                    snapshotFlow { latestSystemSplashRemoved }.first { it }
                }
            }
            handoffGateReleased = true

            // Keep splash calm behind the scrim while session restore finishes, then let the
            // newly mounted destination complete its heavy first layout pass before fading out.
            if (latestState.screen == ClientScreen.RESTORING) {
                snapshotFlow { latestState.screen }.first { it != ClientScreen.RESTORING }
            }
            enterJob?.join()

            // Bounded settle barrier: wait for 2 consecutive clean frames (<= 45ms) so first-frame
            // composition/layout spikes never collide with the exit fade.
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
    val showEmblem = !isColdOpen || handoff != null || handoffGateReleased
    val restoringLabelAlpha by animateFloatAsState(
        targetValue = if (!isColdOpen && showRestoringLabel) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (animatorsEnabled) 180 else 0,
            easing = FlareMotion.StandardDecelerate,
        ),
        label = "splash_restoring_label_alpha",
    )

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
        // 1) Pure RenderNode scrim layer.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val enterAlpha = enterAnim.value.coerceIn(0f, 1f)
                    val exitFrame = SplashExitMath.evaluate(exitAnim.value)
                    alpha = enterAlpha * exitFrame.scrimAlpha
                }
                .drawBehind {
                    val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
                    drawRect(color = lerpColor(bridgeFromScrim, bridgeToScrim, bridgeT))
                },
        )

        // 2) Fixed-size pixel-locked brand emblem rendered directly from ic_splash_brand.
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
            val bridgeT = themeBridgeAnim.value.coerceIn(0f, 1f)
            val emblemColor = lerpColor(bridgeFromEmblem, bridgeToEmblem, bridgeT)

            Image(
                painter = painterResource(R.drawable.ic_splash_brand),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                colorFilter = ColorFilter.tint(emblemColor),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .size(width = emblemWidthDp, height = emblemHeightDp)
                    .graphicsLayer {
                        val enterAlpha = enterAnim.value.coerceIn(0f, 1f)
                        val exitFrame = SplashExitMath.evaluate(exitAnim.value)
                        translationX = emblemCenterX - emblemWidthPx / 2f
                        translationY = emblemCenterY - emblemHeightPx / 2f
                        alpha = enterAlpha * exitFrame.emblemAlpha
                    },
            )

            if (!isColdOpen && restoringLabelAlpha > 0f) {
                val labelTopPx = emblemCenterY + emblemHeightPx * 0.34f
                Text(
                    text = stringResource(R.string.ft_restoring),
                    style = MaterialTheme.typography.bodyMedium,
                    color = emblemColor.copy(alpha = 0.72f),
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .padding(horizontal = 24.dp)
                        .graphicsLayer {
                            val exitFrame = SplashExitMath.evaluate(exitAnim.value)
                            translationY = labelTopPx
                            alpha = restoringLabelAlpha * exitFrame.emblemAlpha
                        },
                )
            }
        }
    }
}
