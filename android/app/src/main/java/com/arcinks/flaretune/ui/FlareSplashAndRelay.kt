package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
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
import androidx.compose.foundation.Image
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
import androidx.compose.runtime.MutableFloatState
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.arcinks.flaretune.R
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale

internal val FlareBrandTeal = Color(0xFF079B84)
internal val FlareBrandBlue = Color(0xFF2287B4)
internal val FlareBrandIndigo = Color(0xFF506FD7)
internal val FlareBrandGradientColors = listOf(FlareBrandTeal, FlareBrandBlue, FlareBrandIndigo)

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

// C1 geometric refinement in a 64x64 viewBox (matched to launcher & splash mark).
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

private val SplashPushInEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * One-shot GPU-composited cold-open & account-switch splash overlay:
 * 1) Takes over from Android 12+'s centered splash emblem at identical pixel geometry.
 * 2) If `ClientScreen.RESTORING` is active, holds with a subtle breath and delayed status label.
 * 3) Waits 3 settled frames after the destination mounts underneath so heavy first-frame layout
 *    never hitches the transition, then executes a clean single-beat push-in dissolve into content.
 */
@Composable
internal fun ColdOpenSplashOverlay(
    state: ClientUiState,
    handoff: SplashHandoffMetrics?,
    revealProgress: MutableFloatState,
    onFinished: () -> Unit,
) {
    val density = LocalDensity.current
    val revealAnim = remember { Animatable(0f) }
    val breatheAnim = remember { Animatable(1f) }
    val restoringLabelAlpha = remember { Animatable(0f) }

    val latestDestination by rememberUpdatedState(state.screen)
    val latestOnFinished by rememberUpdatedState(onFinished)

    var rootWindowOrigin by remember { mutableStateOf(Offset.Zero) }

    LaunchedEffect(Unit) {
        try {
            revealProgress.floatValue = 0f
            // Let cold-open frame 0 settle before ticking animation clocks.
            withFrameNanos { }

            if (latestDestination == ClientScreen.RESTORING) {
                coroutineScope {
                    val breatheJob = launch {
                        while (true) {
                            breatheAnim.animateTo(1.045f, tween(650, easing = FastOutSlowInEasing))
                            breatheAnim.animateTo(1.0f, tween(650, easing = FastOutSlowInEasing))
                        }
                    }
                    val labelJob = launch {
                        delay(240)
                        restoringLabelAlpha.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
                    }
                    snapshotFlow { latestDestination }.first { it != ClientScreen.RESTORING }
                    breatheJob.cancel()
                    labelJob.cancel()
                }
                coroutineScope {
                    launch { breatheAnim.animateTo(1f, tween(110, easing = FastOutSlowInEasing)) }
                    launch { restoringLabelAlpha.animateTo(0f, tween(90, easing = FastOutSlowInEasing)) }
                }
            } else {
                // Brief poised beat so the brand medallion reads calmly before pushing in.
                delay(120)
            }

            // Let destination compose, measure, layout and upload RenderNodes behind opaque splash.
            repeat(3) { withFrameNanos { } }

            revealAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 360, easing = SplashPushInEasing),
            ) {
                revealProgress.floatValue = value
            }
        } finally {
            revealProgress.floatValue = 1f
            latestOnFinished()
        }
    }

    val scrimColor = MaterialTheme.colorScheme.background
    val fallbackEmblemPx = with(density) { 288.dp.toPx() }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .onGloballyPositioned { rootWindowOrigin = it.positionInWindow() }
            .testTag("cold_open_splash")
            .clearAndSetSemantics { },
    ) {
        val rootW = constraints.maxWidth.toFloat()
        val rootH = constraints.maxHeight.toFloat()
        val emblemWidthPx = handoff?.iconWidthPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
        val emblemHeightPx = handoff?.iconHeightPx?.takeIf { it > 0 }?.toFloat() ?: fallbackEmblemPx
        val emblemCenterX = handoff?.let { it.centerXInWindow - rootWindowOrigin.x } ?: (rootW / 2f)
        val emblemCenterY = handoff?.let { it.centerYInWindow - rootWindowOrigin.y } ?: (rootH / 2f)
        val emblemWidthDp = with(density) { emblemWidthPx.toDp() }
        val emblemHeightDp = with(density) { emblemHeightPx.toDp() }
        val discBottomOffsetPx = emblemHeightPx * (20f / 108f) + with(density) { 28.dp.toPx() }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val t = revealAnim.value.coerceIn(0f, 1f)
                    val fade = ((t - 0.06f) / 0.76f).coerceIn(0f, 1f)
                    val backdropAlpha = 1f - fade * fade * (3f - 2f * fade)
                    if (backdropAlpha > 0.005f) {
                        drawRect(scrimColor, alpha = backdropAlpha)
                    }
                },
        )

        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .size(width = emblemWidthDp, height = emblemHeightDp)
                .graphicsLayer {
                    val t = revealAnim.value.coerceIn(0f, 1f)
                    val fade = (t / 0.66f).coerceIn(0f, 1f)
                    val emblemAlpha = 1f - fade * fade * (3f - 2f * fade)
                    val s = lerp(1f, 1.38f, t) * breatheAnim.value
                    translationX = emblemCenterX - size.width / 2f
                    translationY = emblemCenterY - size.height / 2f
                    scaleX = s
                    scaleY = s
                    alpha = emblemAlpha
                },
            contentAlignment = Alignment.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_splash_brand),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }

        if (state.screen == ClientScreen.RESTORING || restoringLabelAlpha.value > 0.005f) {
            Text(
                text = stringResource(R.string.ft_restoring),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .graphicsLayer {
                        val t = revealAnim.value.coerceIn(0f, 1f)
                        val labelFadeOut = 1f - (t / 0.35f).coerceIn(0f, 1f)
                        alpha = restoringLabelAlpha.value.coerceIn(0f, 1f) * labelFadeOut
                        translationX = emblemCenterX - size.width / 2f
                        translationY = emblemCenterY + discBottomOffsetPx
                    },
            )
        }
    }
}
