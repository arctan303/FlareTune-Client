package com.arcinks.flaretune.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricWord
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

internal fun computeKaraokeFocusCharOffset(words: List<LyricWord>, currentSec: Double): Float {
    var cursor = 0
    for (word in words) {
        val len = word.text.length
        if (currentSec <= word.startTimeSeconds) return cursor.toFloat()
        if (currentSec < word.endTimeSeconds) {
            val span = (word.endTimeSeconds - word.startTimeSeconds).coerceAtLeast(0.05)
            val fraction = ((currentSec - word.startTimeSeconds) / span).toFloat().coerceIn(0f, 1f)
            return cursor + fraction * len
        }
        cursor += len
    }
    return cursor.toFloat()
}

internal fun computeKaraokeLineProgress(line: LyricLine, currentSec: Double): Float {
    if (line.words.isEmpty()) return 0f
    val totalChars = line.words.sumOf { it.text.length }
    if (totalChars <= 0) return 0f
    return (computeKaraokeFocusCharOffset(line.words, currentSec) / totalChars.toFloat()).coerceIn(0f, 1f)
}

@Composable
internal fun rememberSmoothPlaybackPositionMsState(
    key: Any?,
    basePositionMs: Long,
    playing: Boolean,
    endMs: Long,
    positionMsState: State<Long>? = null,
    enabled: Boolean = true,
): State<Long> {
    val latestBasePositionMs by rememberUpdatedState(basePositionMs)
    val displayPosMsState = remember(key) { mutableLongStateOf(positionMsState?.value ?: basePositionMs) }
    LaunchedEffect(key, playing, positionMsState, enabled, endMs) {
        var anchorPos = positionMsState?.value ?: latestBasePositionMs
        displayPosMsState.longValue = anchorPos
        if (!playing || !enabled) {
            snapshotFlow { positionMsState?.value ?: latestBasePositionMs }.collect { latest ->
                displayPosMsState.longValue = latest
            }
            return@LaunchedEffect
        }
        while (isActive) {
            var startWall = SystemClock.uptimeMillis()
            while (isActive && displayPosMsState.longValue < endMs) {
                withFrameNanos {
                    val external = positionMsState?.value ?: latestBasePositionMs
                    if (abs(external - displayPosMsState.longValue) > 350L) {
                        anchorPos = external
                        startWall = SystemClock.uptimeMillis()
                    }
                    displayPosMsState.longValue = anchorPos + (SystemClock.uptimeMillis() - startWall)
                }
            }
            if (!isActive) break
            val rewound = snapshotFlow { positionMsState?.value ?: latestBasePositionMs }.first { it < endMs }
            anchorPos = rewound
            displayPosMsState.longValue = rewound
        }
    }
    return displayPosMsState
}

internal class LyricsRowEdgeFadeCache {
    private var lastViewTop = Float.NaN
    private var lastScaledHeight = Float.NaN
    private var lastContainerHeight = Float.NaN
    private var lastTopFadePx = Float.NaN
    private var lastBottomFadePx = Float.NaN
    private var lastFocused = false
    private var cachedBrush: Brush? = null

    fun resolveBrush(
        viewTop: Float,
        scaledHeight: Float,
        containerHeight: Float,
        topFadePx: Float,
        bottomFadePx: Float,
        isFocusedActiveLine: Boolean,
    ): Brush? {
        if (
            !lastViewTop.isNaN() &&
            kotlin.math.abs(viewTop - lastViewTop) < 0.25f &&
            kotlin.math.abs(scaledHeight - lastScaledHeight) < 0.25f &&
            containerHeight == lastContainerHeight &&
            topFadePx == lastTopFadePx &&
            bottomFadePx == lastBottomFadePx &&
            isFocusedActiveLine == lastFocused
        ) {
            return cachedBrush
        }
        lastViewTop = viewTop
        lastScaledHeight = scaledHeight
        lastContainerHeight = containerHeight
        lastTopFadePx = topFadePx
        lastBottomFadePx = bottomFadePx
        lastFocused = isFocusedActiveLine
        val stops = computeLyricsRowEdgeFadeStops(
            viewTop = viewTop,
            scaledHeight = scaledHeight,
            containerHeight = containerHeight,
            topFadePx = topFadePx,
            bottomFadePx = bottomFadePx,
            isFocusedActiveLine = isFocusedActiveLine,
        )
        cachedBrush = stops?.let {
            Brush.verticalGradient(
                colorStops = Array(it.size) { idx ->
                    it[idx].first to Color.Black.copy(alpha = it[idx].second)
                },
            )
        }
        return cachedBrush
    }
}

@Composable
internal fun KaraokeLyricText(
    line: LyricLine,
    basePositionMs: Long,
    playing: Boolean,
    fontSize: androidx.compose.ui.unit.TextUnit,
    lineHeight: androidx.compose.ui.unit.TextUnit,
    shadow: Shadow? = null,
    sungColor: Color = FlareTokens.ClassicVibrantPrimary,
    unsungColor: Color = Color(0x99FFFFFF),
    fontWeight: FontWeight = FontWeight.Bold,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
    textAlign: TextAlign? = null,
    trackHorizontalFocus: Boolean = false,
    positionMsState: State<Long>? = null,
    externalClockDriven: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val fullText = remember(line) {
        if (line.words.isNotEmpty()) line.words.joinToString(separator = "") { it.text } else line.text
    }
    val endMs = remember(line) {
        ((line.endTimeSeconds ?: line.words.lastOrNull()?.endTimeSeconds ?: 0.0) * 1000.0).toLong() + 300L
    }
    val displayPosMsState: State<Long> = if (externalClockDriven && positionMsState != null) {
        positionMsState
    } else {
        rememberSmoothPlaybackPositionMsState(
            key = line,
            basePositionMs = basePositionMs,
            playing = playing,
            endMs = endMs,
            positionMsState = positionMsState,
        )
    }

    val baseTextStyle = MaterialTheme.typography.headlineSmall.copy(
        fontSize = fontSize,
        lineHeight = lineHeight,
        fontWeight = fontWeight,
        shadow = shadow,
    )
    // Keep shadow strictly on the unclipped unsung base layer so sweeping never double-renders or slices blur edges.
    val sungTextStyle = baseTextStyle.copy(shadow = null)
    var textLayout by remember(line) { mutableStateOf<TextLayoutResult?>(null) }

    // Draw-layer word-by-word sweep: overlays a static sung Text above a static unsung Text
    // and clips per visual line using TextLayoutResult, eliminating AnnotatedString rebuilds.
    val sungSweepModifier = Modifier.drawWithContent {
        val layout = textLayout
        val totalChars = fullText.length
        if (layout == null || totalChars == 0 || line.words.isEmpty()) {
            drawContent()
            return@drawWithContent
        }
        val focusChar = computeKaraokeFocusCharOffset(line.words, displayPosMsState.value / 1000.0)
            .coerceIn(0f, totalChars.toFloat())
        if (focusChar <= 0.001f) return@drawWithContent
        if (focusChar >= totalChars - 0.001f) {
            drawContent()
            return@drawWithContent
        }
        val lowIdx = floor(focusChar).toInt().coerceIn(0, totalChars)
        val highIdx = ceil(focusChar).toInt().coerceIn(0, totalChars)
        val activeVisualLine = layout.getLineForOffset(lowIdx).coerceIn(0, layout.lineCount - 1)
        val horizPad = 12f
        val topPad = 12f
        val bottomPad = 14f
        if (activeVisualLine > 0) {
            clipRect(
                left = -horizPad,
                top = layout.getLineTop(0) - topPad,
                right = size.width + horizPad,
                bottom = layout.getLineBottom(activeVisualLine - 1),
            ) {
                this@drawWithContent.drawContent()
            }
        }
        val isRtl = layout.getParagraphDirection(activeVisualLine) == ResolvedTextDirection.Rtl
        val lineLeft = layout.getLineLeft(activeVisualLine)
        val lineRight = layout.getLineRight(activeVisualLine)
        val lowX = layout.getHorizontalPosition(lowIdx, usePrimaryDirection = true)
        val highX = if (layout.getLineForOffset(highIdx) == activeVisualLine) {
            layout.getHorizontalPosition(highIdx, usePrimaryDirection = true)
        } else if (isRtl) {
            lineLeft
        } else {
            lineRight
        }
        val sweepX = lowX + (highX - lowX) * (focusChar - lowIdx)
        val lineTop = layout.getLineTop(activeVisualLine) - if (activeVisualLine == 0) topPad else 0f
        val lineBottom = layout.getLineBottom(activeVisualLine) +
            if (activeVisualLine == layout.lineCount - 1) bottomPad else 0f
        if (isRtl) {
            clipRect(left = sweepX, top = lineTop, right = size.width + horizPad, bottom = lineBottom) {
                this@drawWithContent.drawContent()
            }
        } else {
            clipRect(left = -horizPad, top = lineTop, right = sweepX, bottom = lineBottom) {
                this@drawWithContent.drawContent()
            }
        }
    }

    if (!trackHorizontalFocus) {
        Box(modifier) {
            Text(
                text = fullText,
                style = baseTextStyle,
                color = unsungColor,
                maxLines = maxLines,
                overflow = overflow,
                textAlign = textAlign,
                modifier = Modifier.clearAndSetSemantics {},
            )
            Text(
                text = fullText,
                style = sungTextStyle,
                color = sungColor,
                maxLines = maxLines,
                overflow = overflow,
                textAlign = textAlign,
                onTextLayout = { textLayout = it },
                modifier = sungSweepModifier,
            )
        }
        return
    }

    var overflowMetrics by remember(line) { mutableStateOf(0 to 0) }
    val containerW = overflowMetrics.first
    val textW = overflowMetrics.second
    val maxScrollPx = (textW - containerW).coerceAtLeast(0)
    val scrollOffsetState = remember(line) { mutableFloatStateOf(0f) }

    fun resolveHorizontalScroll(): Float {
        val layout = textLayout
        if (layout == null || maxScrollPx <= 0) return 0f
        val totalChars = fullText.length
        if (totalChars <= 0) return 0f
        val focusChar = computeKaraokeFocusCharOffset(line.words, displayPosMsState.value / 1000.0)
            .coerceIn(0f, totalChars.toFloat())
        val lowIdx = floor(focusChar).toInt().coerceIn(0, totalChars)
        val highIdx = ceil(focusChar).toInt().coerceIn(0, totalChars)
        val lowX = layout.getHorizontalPosition(lowIdx, usePrimaryDirection = true)
        val highX = layout.getHorizontalPosition(highIdx, usePrimaryDirection = true)
        val focusX = lowX + (highX - lowX) * (focusChar - lowIdx)
        return (focusX - containerW / 2f).coerceIn(0f, maxScrollPx.toFloat())
    }

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .then(
                if (maxScrollPx > 0) {
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            val leftEdgePx = 18.dp.toPx().coerceAtMost(size.width * 0.20f)
                            val rightEdgePx = 24.dp.toPx().coerceAtMost(size.width * 0.26f)
                            val safeW = size.width.coerceAtLeast(1f)
                            val leftFrac = (leftEdgePx / safeW).coerceIn(0.01f, 0.22f)
                            val rightFrac = (rightEdgePx / safeW).coerceIn(0.01f, 0.28f)
                            val currentScroll = scrollOffsetState.floatValue
                            val leftFaded = currentScroll > 1f
                            val rightFaded = currentScroll < maxScrollPx - 1f
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Black.copy(alpha = if (leftFaded) 0f else 1f),
                                    (leftFrac * 0.35f) to Color.Black.copy(alpha = if (leftFaded) 0.22f else 1f),
                                    (leftFrac * 0.72f) to Color.Black.copy(alpha = if (leftFaded) 0.72f else 1f),
                                    leftFrac to Color.Black,
                                    (1f - rightFrac) to Color.Black,
                                    (1f - rightFrac * 0.72f) to Color.Black.copy(alpha = if (rightFaded) 0.72f else 1f),
                                    (1f - rightFrac * 0.35f) to Color.Black.copy(alpha = if (rightFaded) 0.22f else 1f),
                                    1f to Color.Black.copy(alpha = if (rightFaded) 0f else 1f),
                                ),
                                blendMode = BlendMode.DstIn,
                            )
                        }
                } else {
                    Modifier
                },
            ),
        content = {
            Box(
                Modifier.graphicsLayer {
                    if (maxScrollPx > 0) {
                        val targetScroll = resolveHorizontalScroll()
                        scrollOffsetState.floatValue = targetScroll
                        translationX = -targetScroll
                    } else {
                        scrollOffsetState.floatValue = 0f
                    }
                },
            ) {
                Text(
                    text = fullText,
                    style = baseTextStyle,
                    color = unsungColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.clearAndSetSemantics {},
                )
                Text(
                    text = fullText,
                    style = sungTextStyle,
                    color = sungColor,
                    maxLines = 1,
                    softWrap = false,
                    onTextLayout = { textLayout = it },
                    modifier = sungSweepModifier,
                )
            }
        },
    ) { measurables, constraints ->
        val textPlaceable = measurables.first().measure(
            constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity),
        )
        val viewportW = if (constraints.maxWidth == Constraints.Infinity) {
            textPlaceable.width
        } else {
            constraints.maxWidth
        }
        if (overflowMetrics.first != viewportW || overflowMetrics.second != textPlaceable.width) {
            overflowMetrics = viewportW to textPlaceable.width
        }
        layout(viewportW, textPlaceable.height) {
            val xOffset = if (textPlaceable.width <= viewportW && textAlign == TextAlign.Center) {
                (viewportW - textPlaceable.width) / 2
            } else {
                0
            }
            textPlaceable.place(xOffset, 0)
        }
    }
}
