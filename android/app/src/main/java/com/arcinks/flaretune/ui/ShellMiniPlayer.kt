package com.arcinks.flaretune.ui

import android.util.LruCache
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.model.LyricInterlude
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.LocalFlareBackdropState
import com.arcinks.flaretune.ui.theme.currentSurfaceStyle
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.hypot

private const val MINI_LYRIC_MIN_WINDOW_MS = 600L
private const val MINI_LYRIC_LONG_GAP_THRESHOLD_SEC = 12.0
private const val MINI_LYRIC_MIN_ESTIMATED_SEC = 2.5
private const val MINI_LYRIC_MAX_ESTIMATED_SEC = 10.0
private const val MINI_LYRIC_CHAR_RATE_SEC = 0.28
private const val MINI_LYRIC_BASE_HOLD_SEC = 1.5
private const val SINGLE_PASS_LEAD_IN_FRACTION = 0.08f
private const val SINGLE_PASS_TAIL_HOLD_FRACTION = 0.92f

internal enum class MiniPlayerPrimaryMode {
    WORD_LYRIC,
    LINE_LYRIC,
    METADATA,
}

internal enum class MiniPlayerSecondaryMode {
    TRANSLATION,
    NEXT_LYRIC,
    METADATA,
}

internal data class MiniPlayerLineWindow(
    val startMs: Long,
    val endMs: Long,
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(1L)

    fun progressAt(positionMs: Long): Float {
        if (endMs <= startMs) return 0f
        return ((positionMs - startMs).toFloat() / (endMs - startMs).toFloat()).coerceIn(0f, 1f)
    }
}

internal data class MiniPlayerLyricTarget(
    val songId: String,
    val line: LyricLine?,
    val primary: String,
    val secondary: String,
    val wordSynced: Boolean,
    val primaryMode: MiniPlayerPrimaryMode = if (wordSynced) MiniPlayerPrimaryMode.WORD_LYRIC else MiniPlayerPrimaryMode.METADATA,
    val secondaryMode: MiniPlayerSecondaryMode = MiniPlayerSecondaryMode.METADATA,
    val lineWindow: MiniPlayerLineWindow? = null,
)

internal fun estimateMiniPlayerLineDurationSec(text: String): Double {
    val nonWsChars = text.trim().count { !it.isWhitespace() }
    return (MINI_LYRIC_BASE_HOLD_SEC + nonWsChars * MINI_LYRIC_CHAR_RATE_SEC)
        .coerceIn(MINI_LYRIC_MIN_ESTIMATED_SEC, MINI_LYRIC_MAX_ESTIMATED_SEC)
}

internal fun resolveMiniPlayerLineWindow(
    lines: List<LyricLine>,
    activeIndex: Int,
    interludes: List<LyricInterlude> = emptyList(),
    songDurationMs: Long = 0L,
): MiniPlayerLineWindow? {
    val activeLine = lines.getOrNull(activeIndex) ?: return null
    val startSec = activeLine.timeSeconds?.takeIf { it.isFinite() && it >= 0.0 }
        ?: activeLine.words.firstOrNull()?.startTimeSeconds?.takeIf { it.isFinite() && it >= 0.0 }
        ?: return null
    val startMs = (startSec * 1000.0).toLong()

    val explicitEndSec = activeLine.endTimeSeconds
        ?.takeIf { it.isFinite() && it > startSec + 0.05 }
    if (explicitEndSec != null) {
        val endMs = maxOf(startMs + MINI_LYRIC_MIN_WINDOW_MS, (explicitEndSec * 1000.0).toLong())
        return MiniPlayerLineWindow(startMs = startMs, endMs = endMs)
    }

    val wordEndSec = activeLine.words.lastOrNull()?.endTimeSeconds
        ?.takeIf { it.isFinite() && it > startSec + 0.05 }
    if (wordEndSec != null) {
        val endMs = maxOf(startMs + MINI_LYRIC_MIN_WINDOW_MS, (wordEndSec * 1000.0).toLong())
        return MiniPlayerLineWindow(startMs = startMs, endMs = endMs)
    }

    val estimatedSec = estimateMiniPlayerLineDurationSec(activeLine.text)

    val nextStartSec = lines.drop(activeIndex + 1)
        .firstNotNullOfOrNull { line ->
            line.timeSeconds?.takeIf { it.isFinite() && it > startSec + 0.05 }
                ?: line.words.firstOrNull()?.startTimeSeconds?.takeIf { it.isFinite() && it > startSec + 0.05 }
        }
    if (nextStartSec != null) {
        val interludeStartSec = interludes
            .mapNotNull { it.timeSeconds.takeIf { t -> t.isFinite() && t > startSec + 0.05 && t < nextStartSec } }
            .minOrNull()
        val rawEndSec = interludeStartSec ?: nextStartSec
        val gapSec = rawEndSec - startSec
        val resolvedEndSec = if (gapSec > MINI_LYRIC_LONG_GAP_THRESHOLD_SEC) {
            minOf(rawEndSec, startSec + maxOf(estimatedSec, 8.0))
        } else {
            rawEndSec
        }
        val endMs = maxOf(startMs + MINI_LYRIC_MIN_WINDOW_MS, (resolvedEndSec * 1000.0).toLong())
        return MiniPlayerLineWindow(startMs = startMs, endMs = endMs)
    }

    val songDurationSec = if (songDurationMs > 0L) songDurationMs / 1000.0 else 0.0
    val fallbackEndSec = if (songDurationSec > startSec + 0.05) {
        val remainingSec = songDurationSec - startSec
        if (remainingSec <= MINI_LYRIC_LONG_GAP_THRESHOLD_SEC) {
            songDurationSec
        } else {
            minOf(songDurationSec, startSec + estimatedSec)
        }
    } else {
        startSec + estimatedSec
    }
    val endMs = maxOf(startMs + MINI_LYRIC_MIN_WINDOW_MS, (fallbackEndSec * 1000.0).toLong())
    return MiniPlayerLineWindow(startMs = startMs, endMs = endMs)
}

internal fun computeSinglePassScrollOffsetPx(
    progress: Float,
    maxScrollPx: Int,
    leadInFraction: Float = SINGLE_PASS_LEAD_IN_FRACTION,
    tailHoldFraction: Float = SINGLE_PASS_TAIL_HOLD_FRACTION,
): Float {
    if (maxScrollPx <= 0) return 0f
    val clampedProgress = progress.coerceIn(0f, 1f)
    val span = (tailHoldFraction - leadInFraction).coerceAtLeast(0.01f)
    val scrollFraction = ((clampedProgress - leadInFraction) / span).coerceIn(0f, 1f)
    return scrollFraction * maxScrollPx.toFloat()
}

@Composable
internal fun ProgressSyncedLyricText(
    resetKey: Any?,
    text: String,
    style: TextStyle,
    color: Color,
    progressProvider: () -> Float,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    onOverflowChanged: ((Boolean) -> Unit)? = null,
) {
    var overflowMetrics by remember(resetKey, text) { mutableStateOf(0 to 0) }
    val containerW = overflowMetrics.first
    val textW = overflowMetrics.second
    val maxScrollPx = (textW - containerW).coerceAtLeast(0)
    val scrollOffsetState = remember(resetKey, text) { mutableFloatStateOf(0f) }

    val latestOnOverflowChanged by rememberUpdatedState(onOverflowChanged)
    LaunchedEffect(resetKey, text, maxScrollPx > 0) {
        latestOnOverflowChanged?.invoke(maxScrollPx > 0)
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
                        val targetScroll = computeSinglePassScrollOffsetPx(
                            progress = progressProvider(),
                            maxScrollPx = maxScrollPx,
                        )
                        scrollOffsetState.floatValue = targetScroll
                        translationX = -targetScroll
                    } else {
                        scrollOffsetState.floatValue = 0f
                    }
                },
            ) {
                Text(
                    text = text,
                    style = style,
                    color = color,
                    fontWeight = fontWeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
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
            textPlaceable.placeRelative(0, 0)
        }
    }
}

@Composable
internal fun resolveMiniPlayerLyricTarget(
    song: Song,
    buffering: Boolean,
    lyricState: LyricState,
    translationEnabled: Boolean,
    syncedQueueSourceLabel: String? = null,
    songDurationMs: Long = 0L,
): MiniPlayerLyricTarget {
    if (syncedQueueSourceLabel != null && !buffering) {
        val source = syncedQueueSourceLabel.ifBlank { stringResource(R.string.ft_checkpoint_other_device) }
        return MiniPlayerLyricTarget(
            songId = song.id,
            line = null,
            primary = song.title,
            secondary = stringResource(R.string.ft_queue_synced_from, source),
            wordSynced = false,
            primaryMode = MiniPlayerPrimaryMode.METADATA,
            secondaryMode = MiniPlayerSecondaryMode.METADATA,
            lineWindow = null,
        )
    }
    val unknownArtistLabel = stringResource(R.string.ft_unknown_artist)
    val fallbackArtist = song.artist.ifBlank { unknownArtistLabel }
    val activeLine = if (lyricState.status == LyricStatus.READY) {
        lyricState.lines.getOrNull(lyricState.activeLyricIndex)
    } else null
    val nextLyricText = if (lyricState.status == LyricStatus.READY && lyricState.activeLyricIndex >= 0) {
        lyricState.lines.getOrNull(lyricState.activeLyricIndex + 1)?.text?.takeIf { it.isNotBlank() }
    } else null
    val isActiveLyricLine = !buffering &&
        lyricState.status == LyricStatus.READY &&
        activeLine != null &&
        activeLine.text.isNotBlank()
    val line1 = when {
        buffering -> stringResource(R.string.ft_buffering)
        lyricState.status == LyricStatus.INSTRUMENTAL -> stringResource(R.string.ft_instrumental_lyrics)
        isActiveLyricLine -> activeLine!!.text
        else -> song.title
    }
    val translationText = if (isActiveLyricLine) {
        activeLine!!.translation?.takeIf { translationEnabled && it.isNotBlank() }
    } else null
    val secondaryMode = when {
        !isActiveLyricLine -> MiniPlayerSecondaryMode.METADATA
        translationText != null -> MiniPlayerSecondaryMode.TRANSLATION
        nextLyricText != null -> MiniPlayerSecondaryMode.NEXT_LYRIC
        else -> MiniPlayerSecondaryMode.METADATA
    }
    val line2 = when {
        buffering -> song.title
        lyricState.status == LyricStatus.INSTRUMENTAL -> "${song.title} · $fallbackArtist"
        isActiveLyricLine -> translationText ?: nextLyricText ?: "${song.title} · $fallbackArtist"
        else -> fallbackArtist
    }
    val wordSynced = isActiveLyricLine &&
        lyricState.syncMode == "word" &&
        activeLine!!.words.isNotEmpty()
    val primaryMode = when {
        wordSynced -> MiniPlayerPrimaryMode.WORD_LYRIC
        isActiveLyricLine -> MiniPlayerPrimaryMode.LINE_LYRIC
        else -> MiniPlayerPrimaryMode.METADATA
    }
    val lineWindow = if (isActiveLyricLine) {
        resolveMiniPlayerLineWindow(
            lines = lyricState.lines,
            activeIndex = lyricState.activeLyricIndex,
            interludes = lyricState.interludes,
            songDurationMs = songDurationMs,
        )
    } else null
    return MiniPlayerLyricTarget(
        songId = song.id,
        line = activeLine,
        primary = line1,
        secondary = line2,
        wordSynced = wordSynced,
        primaryMode = primaryMode,
        secondaryMode = secondaryMode,
        lineWindow = lineWindow,
    )
}

@Composable
internal fun MiniPlayerLyricSlotContent(
    lineSlot: MiniPlayerLyricTarget,
    positionMs: Long,
    playing: Boolean,
    buffering: Boolean,
    miniPlayerActive: () -> Boolean,
    wideStyle: Boolean,
    dark: Boolean,
    modifier: Modifier = Modifier,
    coverTinted: Boolean = false,
) {
    val activeScroll = playing && !buffering && miniPlayerActive()
    val primaryColor = if (coverTinted) Color.White else MaterialTheme.colorScheme.onSurface
    val secondaryColor = if (coverTinted) Color.White.copy(alpha = 0.83f) else MaterialTheme.colorScheme.onSurfaceVariant
    val primaryStyle = MaterialTheme.typography.titleMedium.let {
        if (wideStyle) it.copy(fontSize = 16.sp, lineHeight = 21.sp) else it.copy(fontSize = 14.5.sp, lineHeight = 19.sp)
    }
    val secondaryStyle = MaterialTheme.typography.bodyMedium.let {
        if (wideStyle) it.copy(fontSize = 13.5.sp, lineHeight = 18.sp) else it.copy(fontSize = 12.5.sp, lineHeight = 16.sp)
    }

    val primaryNeedsProgress = lineSlot.primaryMode == MiniPlayerPrimaryMode.WORD_LYRIC ||
        lineSlot.primaryMode == MiniPlayerPrimaryMode.LINE_LYRIC
    val secondaryNeedsProgress = lineSlot.secondaryMode == MiniPlayerSecondaryMode.TRANSLATION && primaryNeedsProgress

    var primaryOverflows by remember(lineSlot) { mutableStateOf(false) }
    var secondaryOverflows by remember(lineSlot) { mutableStateOf(false) }

    val smoothClockEndMs = remember(lineSlot) {
        when {
            lineSlot.wordSynced && lineSlot.line != null ->
                ((lineSlot.line.endTimeSeconds ?: lineSlot.line.words.lastOrNull()?.endTimeSeconds ?: 0.0) * 1000.0).toLong() + 300L
            lineSlot.lineWindow != null ->
                lineSlot.lineWindow.endMs + 300L
            else -> 0L
        }
    }
    val needsSmoothClock = primaryNeedsProgress && (
        lineSlot.wordSynced ||
            (lineSlot.lineWindow != null && (primaryOverflows || (secondaryNeedsProgress && secondaryOverflows)))
        )
    val sharedPositionMsState: State<Long>? = if (primaryNeedsProgress) {
        val livePositionMsState = rememberPlaybackPositionMsState(positionMs)
        rememberSmoothPlaybackPositionMsState(
            key = lineSlot,
            basePositionMs = positionMs,
            playing = activeScroll,
            endMs = smoothClockEndMs,
            positionMsState = livePositionMsState,
            enabled = needsSmoothClock,
        )
    } else {
        null
    }
    val primaryProgressProvider: () -> Float = {
        val posMs = sharedPositionMsState?.value ?: positionMs
        when {
            lineSlot.wordSynced && lineSlot.line != null ->
                computeKaraokeLineProgress(lineSlot.line, posMs / 1000.0)
            lineSlot.lineWindow != null ->
                lineSlot.lineWindow.progressAt(posMs)
            else -> 0f
        }
    }

    Column(modifier.fillMaxWidth()) {
        when {
            lineSlot.primaryMode == MiniPlayerPrimaryMode.WORD_LYRIC && lineSlot.line != null -> {
                KaraokeLyricText(
                    line = lineSlot.line,
                    basePositionMs = positionMs,
                    playing = activeScroll,
                    fontSize = if (wideStyle) 16.sp else 14.5.sp,
                    lineHeight = if (wideStyle) 21.sp else 19.sp,
                    sungColor = primaryColor,
                    unsungColor = primaryColor.copy(alpha = if (coverTinted) 0.80f else if (dark) 0.46f else 0.60f),
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    textAlign = TextAlign.Start,
                    trackHorizontalFocus = true,
                    positionMsState = sharedPositionMsState,
                    externalClockDriven = sharedPositionMsState != null,
                    modifier = Modifier.testTag("mini_player_lyric_word"),
                )
            }
            lineSlot.primaryMode == MiniPlayerPrimaryMode.LINE_LYRIC -> {
                ProgressSyncedLyricText(
                    resetKey = lineSlot,
                    text = lineSlot.primary,
                    style = primaryStyle,
                    color = primaryColor,
                    fontWeight = FontWeight.SemiBold,
                    progressProvider = primaryProgressProvider,
                    onOverflowChanged = { primaryOverflows = it },
                    modifier = Modifier.testTag("mini_player_lyric_line"),
                )
            }
            else -> {
                MarqueeFadedText(
                    text = lineSlot.primary,
                    style = primaryStyle,
                    color = primaryColor,
                    fontWeight = FontWeight.SemiBold,
                    overflow = TextOverflow.Ellipsis,
                    iterations = if (activeScroll) Int.MAX_VALUE else 0,
                    initialDelayMillis = 800,
                    leftFade = 14.dp,
                    rightFade = 22.dp,
                )
            }
        }
        when (lineSlot.secondaryMode) {
            MiniPlayerSecondaryMode.TRANSLATION -> {
                ProgressSyncedLyricText(
                    resetKey = lineSlot,
                    text = lineSlot.secondary,
                    style = secondaryStyle,
                    color = secondaryColor,
                    progressProvider = primaryProgressProvider,
                    onOverflowChanged = { secondaryOverflows = it },
                    modifier = Modifier.testTag("mini_player_lyric_translation"),
                )
            }
            MiniPlayerSecondaryMode.NEXT_LYRIC -> {
                Text(
                    text = lineSlot.secondary,
                    style = secondaryStyle,
                    color = secondaryColor,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("mini_player_lyric_next"),
                )
            }
            MiniPlayerSecondaryMode.METADATA -> {
                MarqueeFadedText(
                    text = lineSlot.secondary,
                    style = secondaryStyle,
                    color = secondaryColor,
                    overflow = TextOverflow.Ellipsis,
                    iterations = if (activeScroll) Int.MAX_VALUE else 0,
                    initialDelayMillis = 1000,
                    leftFade = 14.dp,
                    rightFade = 22.dp,
                )
            }
        }
    }
}

/**
 * Docked/floating mini player bar aligned with the bottom navigation (compact mode renders as an
 * edge-to-edge solid strip docked directly above navigation; wide mode keeps a floating capsule):
 * - Progressive button disclosure guaranteeing >= 160.dp lyric slot:
 *   - Compact (~88dp overhead): <344dp Play; 344–391dp Play+Next; >=392dp Prev+Play+Next
 *   - Wide (~96dp overhead): <352dp Play; 352–399dp Play+Next; >=400dp Prev+Play+Next
 * - Horizontal swipe gesture to skip Next (swipe left) / Previous (swipe right)
 * - Dual-line lyric/metadata slot ready for synced lyrics
 */
private data class MiniPlayerTrackCardState(
    val song: Song,
    val lyricTarget: MiniPlayerLyricTarget,
)

internal fun morphSmoothstep(e0: Float, e1: Float, x: Float): Float {
    if (e1 <= e0) return if (x >= e1) 1f else 0f
    val t = ((x - e0) / (e1 - e0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

@Composable
internal fun ShellMiniPlayer(
    playback: PlaybackSnapshot,
    lyricState: LyricState = LyricState(),
    translationEnabled: Boolean,
    actions: ClientActions,
    loader: ImageLoader?,
    openPlayer: () -> Unit,
    modifier: Modifier = Modifier,
    dockHeight: Dp = FlareTokens.DockHeight,
    wideStyle: Boolean = false,
    miniPlayerActive: () -> Boolean = { true },
    playerTransitionRegistry: PlayerTransitionRegistry? = null,
    playerExpandProgress: () -> Float = { 0f },
    playerSheetMounted: () -> Boolean = { false },
    onExpandDragStart: () -> Unit = {},
    onExpandDragDelta: (Float) -> Float = { 0f },
    onExpandDragEnd: (Float) -> Unit = {},
    syncedQueueSourceLabel: String? = null,
    searchMorphProgress: () -> Float = { 0f },
    searchMorphDropDistance: Dp = 0.dp,
    searchMorphDiscAngleProvider: () -> Float = { 0f },
    searchMorphOrbSize: Dp = FlareTokens.CompactNavHeight,
) {
    val song = playback.current ?: return
    val playing = playback.playing || playback.buffering
    val dark = isFlareDarkTheme()
    val density = LocalDensity.current
    val swipeThresholdPx = with(density) { 56.dp.toPx() }
    val maxOffsetPx = with(density) { 44.dp.toPx() }
    val flingVelocityPx = with(density) { 620.dp.toPx() }
    val unknownArtistLabel = stringResource(R.string.ft_unknown_artist)
    val resolvedLyricState by rememberLyricState(lyricState)
    val lyricTarget = resolveMiniPlayerLyricTarget(
        song = song,
        buffering = playback.buffering,
        lyricState = resolvedLyricState,
        translationEnabled = translationEnabled,
        syncedQueueSourceLabel = syncedQueueSourceLabel,
        songDurationMs = playback.durationMs,
    )
    val currentCardSlot = MiniPlayerTrackCardState(song = song, lyricTarget = lyricTarget)

    val coverPalettes = if (wideStyle) remember(loader) { LruCache<String, MiniPlayerColorPalette>(24) } else null
    val currentCover = song.coverUrl?.trim().orEmpty()
    val latestCover by rememberUpdatedState(currentCover)
    var targetPalette by remember(loader) { mutableStateOf(MiniPlayerColorPalette.Default) }
    val onCoverPalette: (String, MiniPlayerColorPalette?) -> Unit = remember(coverPalettes) {
        { cover, palette ->
            if (palette != null) coverPalettes?.put(cover, palette)
            if (cover == latestCover) targetPalette = palette ?: MiniPlayerColorPalette.Default
        }
    }
    if (coverPalettes != null) {
        LaunchedEffect(currentCover, coverPalettes, loader) {
            if (currentCover.isBlank() || loader == null) {
                targetPalette = MiniPlayerColorPalette.Default
            } else {
                coverPalettes.get(currentCover)?.let { targetPalette = it }
            }
        }
    }
    val useCoverTint = wideStyle
    val surfaceStyle = currentSurfaceStyle()
    val backdropState = LocalFlareBackdropState.current
    val liveBlurActive = backdropState?.active == true
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val miniCornerDp = if (wideStyle) FlareTokens.WideDockRadius else FlareTokens.CompactMiniRadius
    val compactShape = remember(miniCornerDp) { RoundedCornerShape(miniCornerDp) }
    val dropDistancePx = with(density) { searchMorphDropDistance.toPx() }
    val orbSizePx = with(density) { searchMorphOrbSize.toPx() }
    val restCornerPx = with(density) { FlareTokens.CompactMiniRadius.toPx() }
    val compactMorphShape = remember(searchMorphProgress, orbSizePx, restCornerPx) {
        object : Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
                val p = searchMorphProgress().coerceIn(0f, 1f)
                if (p <= 0.001f) {
                    return Outline.Rounded(
                        RoundRect(0f, 0f, size.width, size.height, CornerRadius(restCornerPx, restCornerPx)),
                    )
                }
                val widthEase = morphSmoothstep(0.04f, 0.80f, p)
                val radiusEase = morphSmoothstep(0.06f, 0.84f, p)
                val curW = lerp(size.width, orbSizePx, widthEase).coerceIn(1f, size.width.coerceAtLeast(1f))
                val curH = lerp(size.height, orbSizePx, widthEase).coerceIn(1f, size.height.coerceAtLeast(1f))
                val curCorner = lerp(restCornerPx, orbSizePx * 0.5f, radiusEase)
                val left = if (layoutDirection == LayoutDirection.Rtl) 0f else (size.width - curW)
                val top = size.height - curH
                return Outline.Rounded(
                    RoundRect(
                        left = left,
                        top = top,
                        right = left + curW,
                        bottom = size.height,
                        cornerRadius = CornerRadius(curCorner, curCorner),
                    ),
                )
            }
        }
    }
    var restingRootOffset by remember { mutableStateOf(Offset.Zero) }
    var miniBarCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var miniArtCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    val restingInteractive by remember(wideStyle, searchMorphProgress) {
        derivedStateOf { wideStyle || searchMorphProgress() <= 0.03f }
    }
    val latestSearchMorphProgress by rememberUpdatedState(searchMorphProgress)
    val latestIsRtl by rememberUpdatedState(isRtl)
    val surfaceShape: Shape = if (wideStyle) compactShape else compactMorphShape
    val miniSurfaceColor = if (wideStyle) {
        targetPalette.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val wideCoverTintAlpha = when {
        !liveBlurActive -> 1f
        surfaceStyle == AppSurfaceStyle.CLEAR -> 0.50f
        else -> 0.72f
    }
    val rootOffsetProvider: (() -> Offset)? = if (wideStyle) {
        null
    } else {
        remember(searchMorphProgress, dropDistancePx) {
            {
                val p = searchMorphProgress().coerceIn(0f, 1f)
                val dy = dropDistancePx * morphSmoothstep(0.14f, 0.92f, p)
                Offset(restingRootOffset.x, restingRootOffset.y + dy)
            }
        }
    }
    val refractionStrengthProvider: () -> Float = remember(searchMorphProgress) {
        {
            val p = searchMorphProgress().coerceIn(0f, 1f)
            1f - morphSmoothstep(0.01f, 0.14f, p)
        }
    }
    val surfaceModifier = if (wideStyle) {
        Modifier.flareGlassSurface(
            shape = surfaceShape,
            style = surfaceStyle,
            dark = dark,
            elevation = 14.dp,
            backdrop = backdropState,
            useSolidTint = false,
        ).then(rememberMiniPlayerAuroraBackdrop(targetPalette, alpha = wideCoverTintAlpha, backdrop = backdropState))
    } else {
        Modifier.flareGlassSurface(
            shape = surfaceShape,
            style = surfaceStyle,
            dark = dark,
            elevation = 12.dp,
            backdrop = backdropState,
            rootOffsetProvider = rootOffsetProvider,
            refractionStrength = refractionStrengthProvider,
        )
    }
    val miniArtCornerDp = if (wideStyle) 0.dp else 12.dp
    val miniArtShape = RoundedCornerShape(miniArtCornerDp)
    LaunchedEffect(restingInteractive, miniBarCoords, miniArtCoords, miniSurfaceColor, song.id, playerTransitionRegistry) {
        if (restingInteractive && playerExpandProgress() <= 0.001f) {
            miniBarCoords?.takeIf { it.isAttached }?.let { coords ->
                playerTransitionRegistry?.updateMiniBar(coords, miniCornerDp, miniSurfaceColor)
            }
            miniArtCoords?.takeIf { it.isAttached }?.let { coords ->
                playerTransitionRegistry?.updateMiniArtwork(coords, miniArtCornerDp, isCircularDisc = false)
            }
        }
    }
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val haptic = LocalHapticFeedback.current
    val livePositionMsState = rememberPlaybackPositionMsState(playback.positionMs)
    val prevPreviewSlot = remember(
        playback.queue,
        playback.currentIndex,
        playback.previousQueueIndex,
        playback.repeatMode,
        playback.shuffle,
        unknownArtistLabel,
    ) {
        resolveAdjacentQueueSong(playback, -1)?.let { adj ->
            val artist = adj.artist.ifBlank { unknownArtistLabel }
            MiniPlayerTrackCardState(
                song = adj,
                lyricTarget = MiniPlayerLyricTarget(adj.id, null, adj.title, artist, false),
            )
        }
    }
    val nextPreviewSlot = remember(
        playback.queue,
        playback.currentIndex,
        playback.nextQueueIndex,
        playback.repeatMode,
        playback.shuffle,
        unknownArtistLabel,
    ) {
        val nextSong = resolveAdjacentQueueSong(playback, +1)
            ?: playback.queue.firstOrNull()?.takeIf { playback.queue.size > 1 }
        nextSong?.let { adj ->
            val artist = adj.artist.ifBlank { unknownArtistLabel }
            MiniPlayerTrackCardState(
                song = adj,
                lyricTarget = MiniPlayerLyricTarget(adj.id, null, adj.title, artist, false),
            )
        }
    }
    val hasPreviousTrack = prevPreviewSlot != null
    fun canGoPreviousNow(): Boolean = hasPreviousTrack || livePositionMsState.value > 3000L
    val canGoNext = nextPreviewSlot != null || (
        playback.nextQueueIndex == null && (
            playback.currentIndex < playback.queue.lastIndex ||
                playback.queue.size > 1 ||
                playback.repeatMode == 2
            )
        )
    val directionTracker = rememberTrackDirectionTracker(playback)
    val trackDirection = directionTracker.peekDirection(playback)
    val trackCarousel = rememberTrackCarouselController(
        songId = song.id,
        slot = currentCardSlot,
        slideGapDp = 8.dp,
    )

    val latestActions by rememberUpdatedState(actions)
    val latestWideStyle by rememberUpdatedState(wideStyle)
    val latestCanGoNext by rememberUpdatedState(canGoNext)
    val latestCanGoPrev by rememberUpdatedState { canGoPreviousNow() }
    val latestRestartOnly by rememberUpdatedState { !hasPreviousTrack && livePositionMsState.value > 3000L }
    val latestOnExpandStart by rememberUpdatedState(onExpandDragStart)
    val latestOnExpandDelta by rememberUpdatedState(onExpandDragDelta)
    val latestOnExpandEnd by rememberUpdatedState(onExpandDragEnd)

    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    miniBarCoords = coords
                    restingRootOffset = coords.positionInRoot()
                    if (restingInteractive && (playerExpandProgress() <= 0.001f || playerTransitionRegistry?.miniBarBounds == null)) {
                        playerTransitionRegistry?.updateMiniBar(coords, miniCornerDp, miniSurfaceColor)
                    }
                }
            }
            .graphicsLayer {
                val p = playerExpandProgress().coerceIn(0f, 1f)
                val pMorph = if (wideStyle) 0f else searchMorphProgress().coerceIn(0f, 1f)
                val expandAlpha = if (wideStyle) {
                    (1f - (p / 0.24f)).coerceIn(0f, 1f)
                } else {
                    (1f - ((p - 0.10f) / 0.12f)).coerceIn(0f, 1f)
                }
                // Keep morphing cover crisp above the Search orb until landing, then reveal identical opaque disc underneath.
                val morphFade = if (!wideStyle && pMorph > 0.001f) {
                    1f - morphSmoothstep(0.90f, 0.97f, pMorph)
                } else {
                    1f
                }
                translationY = if (!wideStyle && pMorph > 0.001f) {
                    dropDistancePx * morphSmoothstep(0.12f, 0.88f, pMorph)
                } else {
                    0f
                }
                alpha = expandAlpha * morphFade
            }
            .then(surfaceModifier)
            .pointerInput(
                trackCarousel,
                swipeThresholdPx,
                maxOffsetPx,
                flingVelocityPx,
            ) {
                val touchSlop = viewConfiguration.touchSlop
                val velocityTracker = VelocityTracker()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    if (!latestWideStyle && latestSearchMorphProgress() > 0.03f) return@awaitEachGesture
                    val startPos = down.position
                            var mode = 0 // 0 = undecided, 1 = horizontal track swipe, 2 = vertical expand drag
                            var lastPos = startPos
                            velocityTracker.resetTracking()
                            velocityTracker.addPosition(down.uptimeMillis, startPos)
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        if (mode == 1) {
                                            change.consume()
                                            val velX = velocityTracker.calculateVelocity().x
                                            val commitDist = minOf(swipeThresholdPx, trackCarousel.spanPx * 0.25f)
                                            trackCarousel.finishHorizontalDrag(
                                                velocityX = velX,
                                                canGoPrevious = latestCanGoPrev(),
                                                canGoNext = latestCanGoNext,
                                                isPreviousRestartOnly = latestRestartOnly(),
                                                commitDistancePx = commitDist,
                                                flingVelocityPx = flingVelocityPx,
                                                directionTracker = directionTracker,
                                                onCommitHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
                                                onNext = { latestActions.next() },
                                                onPrevious = { latestActions.previous() },
                                            )
                                        } else if (mode == 2) {
                                            change.consume()
                                            val velY = velocityTracker.calculateVelocity().y
                                            latestOnExpandEnd(velY)
                                        }
                                        break
                                    }
                                    val curPos = change.position
                                    val dx = curPos.x - lastPos.x
                                    val dy = curPos.y - lastPos.y
                                    lastPos = curPos
                                    velocityTracker.addPosition(change.uptimeMillis, curPos)

                                    if (mode == 0) {
                                        val totalDx = curPos.x - startPos.x
                                        val totalDy = curPos.y - startPos.y
                                        val dist = hypot(totalDx, totalDy)
                                        if (dist > touchSlop) {
                                            // YTM §4.3 directional angle lock (±45°..±135°): vertical drag never fights track swipes.
                                            if (abs(totalDy) >= abs(totalDx)) {
                                                if (!latestWideStyle && totalDy < 0f) {
                                                    mode = 2
                                                    change.consume()
                                                    latestOnExpandStart()
                                                    latestOnExpandDelta(totalDy)
                                                } else {
                                                    break
                                                }
                                            } else {
                                                mode = 1
                                                change.consume()
                                                trackCarousel.startHorizontalDrag()
                                                trackCarousel.dragHorizontalBy(
                                                    dx = totalDx,
                                                    canGoPrevious = latestCanGoPrev(),
                                                    canGoNext = latestCanGoNext,
                                                    edgeResistanceLimitPx = maxOffsetPx,
                                                )
                                            }
                                        }
                                    } else if (mode == 1) {
                                        change.consume()
                                        trackCarousel.dragHorizontalBy(
                                            dx = dx,
                                            canGoPrevious = latestCanGoPrev(),
                                            canGoNext = latestCanGoNext,
                                            edgeResistanceLimitPx = maxOffsetPx,
                                        )
                                    } else {
                                        change.consume()
                                        latestOnExpandDelta(dy)
                                    }
                                }
                            } catch (cancelled: CancellationException) {
                                if (mode == 1) {
                                    trackCarousel.cancelHorizontalDrag()
                                } else if (mode == 2) {
                                    latestOnExpandEnd(0f)
                                }
                                throw cancelled
                            }
                        }
                    }
                    .clickable(enabled = restingInteractive, onClick = openPlayer)
            .testTag("mini_player"),
    ) {
        val showNextButton = if (wideStyle) maxWidth >= 336.dp else maxWidth >= 344.dp
        val showPreviousButton = if (wideStyle) maxWidth >= 384.dp else maxWidth >= 392.dp
        val controlTint = if (useCoverTint) Color.White else MaterialTheme.colorScheme.onSurface
        val playDesc = stringResource(if (playing) R.string.ft_pause else R.string.ft_play)
        val progressColor = if (useCoverTint) Color.White else MaterialTheme.colorScheme.onSurface
        Row(
            Modifier.fillMaxSize().padding(
                start = 0.dp,
                end = if (wideStyle) 4.dp else 6.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Only the inner song slot scrolls horizontally between tracks; outer dock and controls stay anchored without an extra card frame.
            val cardArtSize = if (wideStyle) dockHeight else 48.dp
            val cardOuterVerticalPad = 0.dp
            val cardInnerVerticalPad = 0.dp
            TrackCarouselViewport(
                controller = trackCarousel,
                songId = song.id,
                currentSlot = currentCardSlot,
                direction = trackDirection,
                previousPreviewSlot = prevPreviewSlot,
                nextPreviewSlot = nextPreviewSlot,
                slotKey = { it.song.id },
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                clipVerticalAllowance = 3.dp,
                clipWhenIdle = true,
                edgeFadeStart = if (wideStyle) 16.dp else 18.dp,
                edgeFadeEnd = 24.dp,
                contentAlignment = Alignment.CenterStart,
            ) { slot, isActiveSlot, _ ->
                key(slot.song.id) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = cardOuterVerticalPad)
                            .testTag(if (isActiveSlot) "mini_player_card_current" else "mini_player_card_preview_${slot.song.id}")
                            .padding(
                                start = if (wideStyle) 0.dp else 10.dp,
                                end = if (wideStyle) 4.dp else 6.dp,
                                top = cardInnerVerticalPad,
                                bottom = cardInnerVerticalPad,
                            ),
                    ) {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            val artworkBounds = Modifier.size(cardArtSize)
                                .then(
                                    if (isActiveSlot) {
                                        Modifier.onGloballyPositioned { coords ->
                                            if (coords.isAttached) {
                                                miniArtCoords = coords
                                                if (restingInteractive && (playerExpandProgress() <= 0.001f || playerTransitionRegistry?.miniArtworkBounds == null)) {
                                                    playerTransitionRegistry?.updateMiniArtwork(coords, miniArtCornerDp)
                                                }
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .graphicsLayer {
                                    val hideForSearchMorph = !wideStyle && isActiveSlot && searchMorphProgress() > 0.001f
                                    alpha = if (
                                        hideForSearchMorph || (
                                            !wideStyle &&
                                                isActiveSlot &&
                                                playerTransitionRegistry?.shouldHideMiniArtwork(
                                                    playerExpandProgress(),
                                                    transitionActive = playerSheetMounted(),
                                                ) == true
                                            )
                                    ) {
                                        0f
                                    } else {
                                        1f
                                    }
                                }
                            if (wideStyle) {
                                val cover = slot.song.coverUrl?.trim()
                                WideMiniPlayerArtwork(
                                    coverUrl = cover,
                                    loader = loader,
                                    artworkSize = cardArtSize,
                                    cachedPalette = cover?.let { coverPalettes?.get(it) },
                                    onCoverPalette = onCoverPalette,
                                    modifier = artworkBounds.testTag("mini_player_wide_cover"),
                                )
                            } else {
                                Artwork(
                                    slot.song,
                                    loader,
                                    artworkBounds.clip(miniArtShape),
                                    radius = miniArtCornerDp,
                                    placeholderSize = 20.dp,
                                    decodeSize = cardArtSize,
                                )
                            }
                            Spacer(Modifier.width(if (wideStyle) 10.dp else 10.dp))
                            // Two-line slot matching web PlayerBarLyricPreview (word karaoke / synced line / title+artist).
                            AnimatedContent(
                                targetState = slot.lyricTarget,
                                modifier = Modifier.weight(1f).graphicsLayer {
                                    if (!wideStyle && isActiveSlot) {
                                        val p = playerExpandProgress().coerceIn(0f, 1f)
                                        val fadeP = if (p <= 0.02f) 0f else ((p - 0.02f) / 0.16f).coerceIn(0f, 1f)
                                        val pMorph = searchMorphProgress().coerceIn(0f, 1f)
                                        val bodyT = if (pMorph > 0.001f) morphSmoothstep(0f, 0.28f, pMorph) else 0f
                                        alpha = (1f - fadeP) * (1f - bodyT)
                                        if (fadeP > 0f) {
                                            translationY = 22.dp.toPx() * fadeP
                                        }
                                        if (bodyT > 0f) {
                                            translationX = (if (latestIsRtl) 10.dp.toPx() else -10.dp.toPx()) * bodyT
                                            val sc = lerp(1f, 0.94f, bodyT)
                                            scaleX = sc
                                            scaleY = sc
                                        } else {
                                            translationX = 0f
                                            scaleX = 1f
                                            scaleY = 1f
                                        }
                                    }
                                },
                                transitionSpec = {
                                    if (!animatorsEnabled) {
                                        fadeIn(snap()) togetherWith fadeOut(snap())
                                    } else {
                                        val prevTime = initialState.line?.timeSeconds
                                        val nextTime = targetState.line?.timeSeconds
                                        val dir = if (
                                            initialState.songId == targetState.songId &&
                                            prevTime != null &&
                                            nextTime != null &&
                                            nextTime < prevTime - 0.05
                                        ) {
                                            -1
                                        } else {
                                            1
                                        }
                                        (slideInVertically(tween(240, easing = FlareMotion.StandardDecelerate)) { dir * (it / 2) } +
                                            fadeIn(tween(200, easing = FlareMotion.StandardDecelerate))) togetherWith
                                            (slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { -dir * (it / 2) } +
                                                fadeOut(tween(160)))
                                    }
                                },
                                label = "mini_player_lines",
                            ) { lineSlot ->
                                MiniPlayerLyricSlotContent(
                                    lineSlot = lineSlot,
                                    positionMs = playback.positionMs,
                                    playing = playback.playing,
                                    buffering = playback.buffering,
                                    miniPlayerActive = miniPlayerActive,
                                    wideStyle = wideStyle,
                                    dark = dark,
                                    coverTinted = useCoverTint,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(if (wideStyle) 2.dp else 2.dp))
            val controlsCollapseModifier = Modifier.graphicsLayer {
                val p = playerExpandProgress().coerceIn(0f, 1f)
                val fadeP = if (p <= 0.02f) 0f else ((p - 0.02f) / 0.16f).coerceIn(0f, 1f)
                val pMorph = if (wideStyle) 0f else searchMorphProgress().coerceIn(0f, 1f)
                val bodyT = if (pMorph > 0.001f) morphSmoothstep(0f, 0.28f, pMorph) else 0f
                alpha = (1f - fadeP) * (1f - bodyT)
                if (fadeP > 0f) {
                    translationY = 22.dp.toPx() * fadeP
                }
                if (bodyT > 0f) {
                    translationX = (if (latestIsRtl) 10.dp.toPx() else -10.dp.toPx()) * bodyT
                    val sc = lerp(1f, 0.94f, bodyT)
                    scaleX = sc
                    scaleY = sc
                } else {
                    translationX = 0f
                    scaleX = 1f
                    scaleY = 1f
                }
            }
            if (showPreviousButton) {
                val prevDesc = stringResource(R.string.ft_previous)
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        actions.previous()
                    },
                    enabled = restingInteractive,
                    modifier = Modifier
                        .size(FlareTokens.TouchTargetMin)
                        .then(controlsCollapseModifier)
                        .testTag("mini_previous"),
                ) {
                    Icon(
                        ClientIcons.Previous,
                        contentDescription = prevDesc,
                        modifier = Modifier.size(24.dp),
                        tint = controlTint,
                    )
                }
            }
            IconButton(
                onClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    actions.togglePlay()
                },
                enabled = restingInteractive,
                modifier = Modifier
                    .size(FlareTokens.TouchTargetMin)
                    .then(controlsCollapseModifier)
                    .testTag("mini_play"),
            ) {
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = {
                        (fadeIn(FlareMotion.fastTween()) + scaleIn(FlareMotion.fastTween(), initialScale = 0.82f)) togetherWith
                            (fadeOut(FlareMotion.fastTween()) + scaleOut(FlareMotion.fastTween(), targetScale = 0.82f))
                    },
                    label = "mini_play_icon",
                ) { isPlaying ->
                    Icon(
                        if (isPlaying) ClientIcons.Pause else ClientIcons.Play,
                        contentDescription = playDesc,
                        modifier = Modifier.size(24.dp),
                        tint = controlTint,
                    )
                }
            }
            if (showNextButton) {
                val nextDesc = stringResource(R.string.ft_next)
                IconButton(
                    onClick = {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        actions.next()
                    },
                    enabled = restingInteractive && canGoNext,
                    modifier = Modifier
                        .size(FlareTokens.TouchTargetMin)
                        .then(controlsCollapseModifier)
                        .testTag("mini_next"),
                ) {
                    Icon(
                        ClientIcons.Next,
                        contentDescription = nextDesc,
                        modifier = Modifier.size(24.dp),
                        tint = controlTint.copy(alpha = if (canGoNext) 1f else 0.38f),
                    )
                }
            }
        }
        if (!wideStyle) {
            val fullWidthPx = with(density) { maxWidth.toPx() }
            val fullHeightPx = with(density) { maxHeight.toPx() }
            val baseCoverPx = with(density) { 48.dp.toPx() }
            val targetDiscDp = (searchMorphOrbSize - 10.dp).coerceAtLeast(36.dp)
            val targetDiscPx = with(density) { targetDiscDp.toPx() }
            val restStartPadPx = with(density) { 10.dp.toPx() }
            val coverEndPadPx = with(density) { ((searchMorphOrbSize - targetDiscDp) / 2).coerceAtLeast(4.dp).toPx() }
            val restCoverCornerPx = with(density) { 12.dp.toPx() }
            val targetCoverCornerPx = targetDiscPx * 0.5f
            val coverMorphShape = remember(searchMorphProgress, baseCoverPx, targetDiscPx, restCoverCornerPx, targetCoverCornerPx) {
                object : Shape {
                    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
                        val p = searchMorphProgress().coerceIn(0f, 1f)
                        val coverT = morphSmoothstep(0.06f, 0.86f, p)
                        val curCoverPx = lerp(baseCoverPx, targetDiscPx, coverT)
                        val curScale = (curCoverPx / baseCoverPx).coerceAtLeast(0.05f)
                        val r = lerp(restCoverCornerPx, targetCoverCornerPx, morphSmoothstep(0.08f, 0.86f, p)) / curScale
                        return Outline.Rounded(
                            RoundRect(0f, 0f, size.width, size.height, CornerRadius(r, r)),
                        )
                    }
                }
            }
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .padding(start = 10.dp)
                    .size(48.dp)
                    .graphicsLayer {
                        val p = searchMorphProgress().coerceIn(0f, 1f)
                        if (p <= 0.001f) {
                            alpha = 0f
                            return@graphicsLayer
                        }
                        val widthEase = morphSmoothstep(0.04f, 0.80f, p)
                        val coverT = morphSmoothstep(0.06f, 0.86f, p)
                        val curW = lerp(fullWidthPx, orbSizePx, widthEase)
                        val curH = lerp(fullHeightPx, orbSizePx, widthEase)
                        val curCoverPx = lerp(baseCoverPx, targetDiscPx, coverT)
                        val curScale = curCoverPx / baseCoverPx
                        val curStartPadPx = lerp(restStartPadPx, coverEndPadPx, coverT)
                        val restCenterX = if (latestIsRtl) {
                            fullWidthPx - restStartPadPx - baseCoverPx * 0.5f
                        } else {
                            restStartPadPx + baseCoverPx * 0.5f
                        }
                        val restCenterY = fullHeightPx * 0.5f
                        val targetCenterX = if (latestIsRtl) {
                            curW - curStartPadPx - curCoverPx * 0.5f
                        } else {
                            (fullWidthPx - curW) + curStartPadPx + curCoverPx * 0.5f
                        }
                        val targetCenterY = fullHeightPx - curH * 0.5f
                        translationX = targetCenterX - restCenterX
                        translationY = targetCenterY - restCenterY
                        scaleX = curScale
                        scaleY = curScale
                        val angle = searchMorphDiscAngleProvider()
                        val rem = ((angle % 360f) + 360f) % 360f
                        val signedAngle = if (rem > 180f) rem - 360f else rem
                        rotationZ = signedAngle * morphSmoothstep(0.58f, 0.88f, p)
                        alpha = 1f
                    },
                contentAlignment = Alignment.Center,
            ) {
                Artwork(
                    song,
                    loader,
                    Modifier.fillMaxSize().graphicsLayer {
                        shape = coverMorphShape
                        clip = true
                    },
                    radius = 0.dp,
                    placeholderSize = 20.dp,
                    decodeSize = 48.dp,
                )
                Box(
                    Modifier
                        .size(9.25.dp)
                        .graphicsLayer {
                            val p = searchMorphProgress().coerceIn(0f, 1f)
                            val holeT = morphSmoothstep(0.56f, 0.92f, p)
                            alpha = holeT
                            val sc = lerp(0.2f, 1f, holeT)
                            scaleX = sc
                            scaleY = sc
                        }
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                )
            }
        }
        // Subtle hairline progress indicator inside the bottom edge (drawn without per-tick re-layout).
        MiniPlayerProgressBar(
            fallbackPositionMs = playback.positionMs,
            durationMs = playback.durationMs,
            trackColor = progressColor.copy(alpha = 0.12f),
            fillColor = progressColor.copy(alpha = 0.62f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .then(
                    if (wideStyle) {
                        Modifier.height(2.dp)
                    } else {
                        Modifier
                            .padding(start = 22.dp, end = 22.dp, bottom = 2.dp)
                            .height(2.dp)
                            .clip(RoundedCornerShape(1.dp))
                    },
                )
                .graphicsLayer {
                    val p = playerExpandProgress().coerceIn(0f, 1f)
                    val expandAlpha = if (p <= 0.001f) 1f else (1f - (p / 0.24f)).coerceIn(0f, 1f)
                    val pMorph = if (wideStyle) 0f else searchMorphProgress().coerceIn(0f, 1f)
                    val progressT = if (pMorph > 0.001f) morphSmoothstep(0f, 0.28f, pMorph) else 0f
                    alpha = expandAlpha * (1f - progressT)
                    scaleX = (1f - progressT).coerceAtLeast(0.001f)
                },
        )
    }
}

@Composable
internal fun MiniPlayerProgressBar(
    fallbackPositionMs: Long,
    durationMs: Long,
    trackColor: Color,
    fillColor: Color,
    modifier: Modifier = Modifier,
) {
    val livePositionMsState = rememberPlaybackPositionMsState(fallbackPositionMs)
    Box(
        modifier.drawBehind {
            drawRect(color = trackColor)
            val progress = if (durationMs > 0) {
                (livePositionMsState.value.toFloat() / durationMs).coerceIn(0f, 1f)
            } else 0f
            if (progress > 0f) {
                drawRect(color = fillColor, size = Size(size.width * progress, size.height))
            }
        },
    )
}
