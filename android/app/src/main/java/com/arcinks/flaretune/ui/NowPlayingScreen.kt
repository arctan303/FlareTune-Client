package com.arcinks.flaretune.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.LruCache
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.os.ConfigurationCompat
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.LyricWord
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

private enum class ClassicMobilePane { SONG, LYRICS }
private val ClassicTransportHeight = 68.dp
private val ClassicCompactTransportHeight = 56.dp
private val ClassicDragHeaderHeight = 36.dp

private data class ClassicPlayerMetrics(
    val contentWidth: Dp,
    val pageWidth: Dp,
    val lyricScale: Float,
    val controlScale: Float,
    val wideArtSize: Dp,
)

private fun resolveClassicPlayerMetrics(
    screenMaxWidth: Dp,
    screenMaxHeight: Dp,
    bodyHeight: Dp,
    twoColumns: Boolean,
    fontScale: Float,
): ClassicPlayerMetrics {
    val safeFontScale = fontScale.coerceAtLeast(1f)
    val fontHeadroom = if (safeFontScale > 1f) {
        (1f / safeFontScale.pow(0.45f)).coerceIn(0.68f, 1f)
    } else {
        1f
    }
    if (twoColumns) {
        val pageWidth = screenMaxWidth.coerceAtMost(1680.dp)
        val rawSpaceFactor = minOf(screenMaxWidth.value / 1200f, bodyHeight.value / 740f)
        val rawLyricScale = (1.15f + (rawSpaceFactor - 1f) * 0.55f).coerceIn(1.12f, 1.48f)
        val lyricScale = 1f + (rawLyricScale - 1f) * fontHeadroom
        val controlScale = (1f + (rawLyricScale - 1f) * 0.36f).coerceIn(1f, 1.22f)
        val controlsAllowance = (140.dp * controlScale) + (64.dp * controlScale * safeFontScale)
        val wideArtSize = minOf(
            screenMaxWidth * 0.34f,
            (bodyHeight - controlsAllowance).coerceAtLeast(160.dp),
        ).coerceIn(160.dp, 620.dp)
        return ClassicPlayerMetrics(
            contentWidth = pageWidth,
            pageWidth = pageWidth,
            lyricScale = lyricScale,
            controlScale = controlScale,
            wideArtSize = wideArtSize,
        )
    }

    // Preserve phone horizontal gutters (<= 484.dp) while proportionally expanding content on portrait tablets.
    val contentWidth = if (screenMaxWidth <= 484.dp) {
        (screenMaxWidth - 44.dp).coerceAtLeast(0.dp)
    } else {
        (screenMaxWidth * 0.84f).coerceIn(440.dp, 760.dp).coerceAtMost(screenMaxWidth - 48.dp)
    }
    val widthRatio = contentWidth.value / 344f
    val heightRatio = bodyHeight.value / 720f
    val rawFactor = minOf(widthRatio, heightRatio)
    val dampedFactor = if (rawFactor >= 1f) {
        (1f + (rawFactor - 1f) * 0.58f).coerceAtMost(1.45f)
    } else {
        (1f - (1f - rawFactor) * 0.35f).coerceAtLeast(0.86f)
    }
    val lyricScale = if (dampedFactor > 1f) {
        1f + (dampedFactor - 1f) * fontHeadroom
    } else {
        dampedFactor
    }
    val controlScale = if (dampedFactor >= 1f) {
        (1f + (dampedFactor - 1f) * 0.45f).coerceIn(1f, 1.22f)
    } else {
        (1f - (1f - dampedFactor) * 0.50f).coerceIn(0.90f, 1f)
    }
    return ClassicPlayerMetrics(
        contentWidth = contentWidth,
        pageWidth = contentWidth,
        lyricScale = lyricScale,
        controlScale = controlScale,
        wideArtSize = 320.dp,
    )
}

internal enum class UnifiedTranslationButtonMode {
    HIDDEN,
    LOADING,
    FAILED_RETRY,
    FAILED_READONLY,
    REQUEST,
    TOGGLE,
}

internal fun resolveUnifiedTranslationButtonMode(lyricState: LyricState): UnifiedTranslationButtonMode {
    if (lyricState.status != LyricStatus.READY ||
        lyricState.translationState == LyricTranslationStatus.NOT_NEEDED
    ) {
        return UnifiedTranslationButtonMode.HIDDEN
    }
    if (lyricState.translationState == LyricTranslationStatus.PENDING || lyricState.polling) {
        return UnifiedTranslationButtonMode.LOADING
    }
    val hasInlineTranslations = lyricState.lines.any { !it.translation.isNullOrBlank() }
    if (lyricState.translationState == LyricTranslationStatus.FAILED) {
        return if (lyricState.translationSupported || hasInlineTranslations) {
            UnifiedTranslationButtonMode.FAILED_RETRY
        } else {
            UnifiedTranslationButtonMode.FAILED_READONLY
        }
    }
    if (hasInlineTranslations) {
        return UnifiedTranslationButtonMode.TOGGLE
    }
    if (lyricState.translationSupported && lyricState.translationState == LyricTranslationStatus.IDLE) {
        return UnifiedTranslationButtonMode.REQUEST
    }
    return UnifiedTranslationButtonMode.HIDDEN
}

/**
 * Full-screen player modeled after the web classic player (`MobileClassicPlayer` / `ClassicDesktopLayout`):
 * - Always calm dark-ambient cover wash to preserve soft-white typography contrast
 * - Animated playing/paused cover scale & phone Song <-> Lyrics view toggle
 * - Streamlined dotless progress/volume tracks and 5-button transport row
 */
private enum class PlayerBottomMode { TRANSPORT, LYRIC_TIMELINE, LYRIC_WORKBENCH }

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
internal fun NowPlayingScreen(
    state: PlaybackSnapshot,
    lyricState: LyricState = LyricState(),
    translationEnabled: Boolean = false,
    translationNotice: ClientNotice? = null,
    keepScreenOnEnabled: Boolean = true,
    online: Boolean = true,
    actions: ClientActions,
    imageLoader: ImageLoader?,
    onClose: () -> Unit,
    onQueue: () -> Unit,
    modifier: Modifier = Modifier,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    isWideTransition: Boolean = false,
    onCollapseDragStart: (() -> Unit)? = null,
    onCollapseDragDelta: ((Float) -> Float)? = null,
    onCollapseDragEnd: ((Float) -> Unit)? = null,
    transitionRegistry: PlayerTransitionRegistry? = null,
    mobileLyricsMode: Boolean = false,
    onMobileLyricsModeChange: ((Boolean) -> Unit)? = null,
    sheetVisible: Boolean = true,
    lyricTimelineActive: Boolean = false,
    onDismissLyricTimeline: () -> Unit = {},
    onSavedLyricTimeline: (LyricTimelineSave) -> Unit = {},
    lyricWorkbenchActive: Boolean = false,
    onDismissLyricWorkbench: () -> Unit = {},
    onSavedLyricWorkbench: (Boolean) -> Unit = {},
) {
    val song = state.current ?: return
    val resolvedLyricState by rememberLyricState(lyricState)
    var lyricPreviewOffsetMs by remember(song.id, lyricTimelineActive) { mutableIntStateOf(0) }
    val activePreviewOffsetMs = if (lyricTimelineActive) lyricPreviewOffsetMs else 0
    var workbenchPreview by remember(song.id, lyricWorkbenchActive) {
        mutableStateOf<LyricWorkbenchPreviewState>(LyricWorkbenchPreviewState.None)
    }
    val activeWorkbenchPreview = if (lyricWorkbenchActive) workbenchPreview else LyricWorkbenchPreviewState.None
    var workbenchPreviewTranslationEnabled by remember(song.id, lyricWorkbenchActive) { mutableStateOf(true) }
    val effectiveLyricState = when (val preview = activeWorkbenchPreview) {
        LyricWorkbenchPreviewState.None -> resolvedLyricState
        is LyricWorkbenchPreviewState.Loading -> LyricState(
            songId = "${song.id}#wb:${preview.candidateKey}",
            status = LyricStatus.LOADING,
        )
        is LyricWorkbenchPreviewState.Failed -> LyricState(
            songId = "${song.id}#wb:${preview.candidateKey}",
            status = LyricStatus.FAILED,
        )
        is LyricWorkbenchPreviewState.Ready -> LyricState(
            songId = "${song.id}#wb:${preview.candidateKey}",
            status = if (preview.preview.lines.isEmpty()) LyricStatus.EMPTY else LyricStatus.READY,
            lines = preview.preview.lines,
            activeLyricIndex = -1,
            translationState = if (preview.preview.translationAvailable) {
                LyricTranslationStatus.READY
            } else {
                LyricTranslationStatus.UNAVAILABLE
            },
            translationSupported = false,
            syncMode = preview.preview.syncMode,
            translationLanguage = preview.preview.translationLanguage,
            translationTargetLanguage = resolvedLyricState.translationTargetLanguage,
            interludes = preview.preview.interludes,
        )
    }
    val isPreviewingCandidate = activeWorkbenchPreview is LyricWorkbenchPreviewState.Ready
    val effectiveTranslationEnabled = if (isPreviewingCandidate) {
        workbenchPreviewTranslationEnabled
    } else {
        translationEnabled
    }
    val effectiveTranslationNotice = if (activeWorkbenchPreview == LyricWorkbenchPreviewState.None) {
        translationNotice
    } else {
        null
    }
    val effectiveOnRetryLyrics: () -> Unit = when (val preview = activeWorkbenchPreview) {
        is LyricWorkbenchPreviewState.Failed -> preview.onRetry
        else -> actions::retryLyrics
    }
    val effectiveOnSetTranslationEnabled: (Boolean) -> Unit = if (isPreviewingCandidate) {
        { workbenchPreviewTranslationEnabled = it }
    } else {
        actions::setTranslationEnabled
    }
    var fallbackMobilePane by rememberSaveable { mutableStateOf(ClassicMobilePane.SONG) }
    val mobilePane = if (onMobileLyricsModeChange != null) {
        if (mobileLyricsMode) ClassicMobilePane.LYRICS else ClassicMobilePane.SONG
    } else {
        fallbackMobilePane
    }
    val setMobilePane: (ClassicMobilePane) -> Unit = { pane ->
        if (onMobileLyricsModeChange != null) {
            onMobileLyricsModeChange(pane == ClassicMobilePane.LYRICS)
        } else {
            fallbackMobilePane = pane
        }
    }
    val artworkAvailable = imageLoader != null && !song.coverUrl.isNullOrBlank()
    val atmospheric = artworkAvailable
    val scope = rememberCoroutineScope()
    val hostView = LocalView.current
    val unifiedMode = onCollapseDragDelta != null && onCollapseDragEnd != null
    val isMotionActive by remember(unifiedMode, sheetVisible, expandProgress) {
        derivedStateOf { !unifiedMode || sheetVisible || expandProgress() > 0.001f }
    }
    // The hidden player can warm its controls and artwork without shaping lyrics for an invisible rail.
    var wideLyricsMounted by remember { mutableStateOf(false) }
    val mountWideLyrics = isMotionActive || wideLyricsMounted
    LaunchedEffect(isMotionActive) {
        if (isMotionActive) wideLyricsMounted = true
    }
    val keepAwake = sheetVisible && state.playing && keepScreenOnEnabled
    DisposableEffect(hostView, keepAwake) {
        val previous = hostView.keepScreenOn
        hostView.keepScreenOn = keepAwake
        onDispose {
            hostView.keepScreenOn = previous
        }
    }
    val dismissDragY = remember { Animatable(0f) }
    var containerHeightPx by remember { mutableFloatStateOf(0f) }
    var draggingDismiss by remember { mutableStateOf(false) }
    var nestedCollapseActive by remember { mutableStateOf(false) }
    var closingSheet by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val scrollState = rememberScrollState()
    val maxDragThresholdPx = with(LocalDensity.current) { 148.dp.toPx() }
    val settleSpring = remember { spring<Float>(dampingRatio = 0.8f, stiffness = 308f) }
    val directionTracker = rememberTrackDirectionTracker(state)
    val trackDirection = directionTracker.peekDirection(state)
    val revealModifier = Modifier.playerContentReveal(expandProgress, isWideMode = isWideTransition)
    val headerRevealModifier = Modifier.playerHeaderReveal(expandProgress, isWideMode = isWideTransition, registry = transitionRegistry)

    val closeAnimated: () -> Unit = {
        if (unifiedMode) {
            onClose()
        } else if (!closingSheet) {
            closingSheet = true
            scope.launch {
                val target = containerHeightPx
                if (target > 1f) {
                    dismissDragY.animateTo(target, settleSpring)
                }
                onClose()
            }
        }
    }

    val settleSheet: (Float) -> Unit = { velocityY ->
        draggingDismiss = false
        nestedCollapseActive = false
        if (unifiedMode) {
            onCollapseDragEnd.invoke(velocityY)
        } else if (!closingSheet) {
            val height = containerHeightPx.coerceAtLeast(1f)
            val posThreshold = minOf(height * 0.26f, maxDragThresholdPx)
            val shouldClose = when {
                velocityY <= -1400f -> false
                velocityY >= 1500f -> true
                else -> dismissDragY.value >= posThreshold
            }
            if (shouldClose) {
                closeAnimated()
            } else {
                scope.launch { dismissDragY.animateTo(0f, settleSpring) }
            }
        }
    }

    val latestExpandProgress by rememberUpdatedState(expandProgress)
    val latestCollapseDragStart by rememberUpdatedState(onCollapseDragStart)
    val latestCollapseDragDelta by rememberUpdatedState(onCollapseDragDelta)
    val latestSettleSheet by rememberUpdatedState(settleSheet)
    LaunchedEffect(sheetVisible) {
        if (!sheetVisible && latestExpandProgress() <= 0.001f) {
            draggingDismiss = false
            nestedCollapseActive = false
        }
    }

    // Page-level vertical drag-to-dismiss hook (unified with single sheet expand progress when provided).
    val sheetNestedScroll = remember(unifiedMode) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || (!unifiedMode && closingSheet)) return Offset.Zero
                if (unifiedMode) {
                    if (nestedCollapseActive || (latestExpandProgress() < 0.96f && (available.y > 0f || scrollState.value == 0))) {
                        if (!nestedCollapseActive) {
                            nestedCollapseActive = true
                            draggingDismiss = true
                            latestCollapseDragStart?.invoke()
                        }
                        val consumedY = latestCollapseDragDelta?.invoke(available.y) ?: 0f
                        return Offset(0f, consumedY)
                    }
                    return Offset.Zero
                }
                val currentY = dismissDragY.value
                if (currentY > 0f) {
                    draggingDismiss = true
                    val maxH = containerHeightPx.coerceAtLeast(1f)
                    val next = (currentY + available.y).coerceIn(0f, maxH)
                    val consumedY = next - currentY
                    scope.launch { dismissDragY.snapTo(next) }
                    return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (source != NestedScrollSource.UserInput || (!unifiedMode && closingSheet)) return Offset.Zero
                if (scrollState.value == 0 && available.y > 0f) {
                    if (unifiedMode) {
                        if (!nestedCollapseActive) {
                            nestedCollapseActive = true
                            draggingDismiss = true
                            latestCollapseDragStart?.invoke()
                        }
                        val consumedY = latestCollapseDragDelta?.invoke(available.y) ?: 0f
                        return Offset(0f, consumedY)
                    }
                    draggingDismiss = true
                    val maxH = containerHeightPx.coerceAtLeast(1f)
                    val next = (dismissDragY.value + available.y).coerceIn(0f, maxH)
                    scope.launch { dismissDragY.snapTo(next) }
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity {
                if (unifiedMode) {
                    if (nestedCollapseActive || latestExpandProgress() < 0.96f) {
                        latestSettleSheet(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
                if (!closingSheet && dismissDragY.value > 0f) {
                    latestSettleSheet(available.y)
                    return available
                }
                return Velocity.Zero
            }

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity {
                val collapseFlingVelocityPx = with(density) { 520.dp.toPx() }
                if (unifiedMode) {
                    if (scrollState.value == 0 && (nestedCollapseActive || available.y >= collapseFlingVelocityPx)) {
                        latestSettleSheet(available.y)
                        return available
                    }
                    return Velocity.Zero
                }
                if (!closingSheet && scrollState.value == 0 && available.y > 220f) {
                    latestSettleSheet(available.y)
                    return available
                }
                return Velocity.Zero
            }
        }
    }

    Box(
        modifier.fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height.toFloat() }
            .then(if (unifiedMode) Modifier else Modifier.graphicsLayer { translationY = dismissDragY.value })
            .then(if (isMotionActive) Modifier.testTag("full_player") else Modifier),
    ) {
        // Layer solid mini-bar surface under the atmospheric backdrop through p = 0.22 so combined opacity is always 1.0 (zero bleed-through).
        if (unifiedMode && !isWideTransition) {
            val startSurface = transitionRegistry?.miniBarSurfaceColor ?: Color(0xFF232428)
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val p = expandProgress().coerceIn(0f, 1f)
                        alpha = if (p <= 0.22f) {
                            1f
                        } else {
                            (1f - (p - 0.22f) / 0.10f).coerceIn(0f, 1f)
                        }
                    }
                    .background(startSurface),
            )
        }
        Box(
            Modifier.fillMaxSize().graphicsLayer {
                alpha = if (!unifiedMode || isWideTransition) 1f else (expandProgress() / 0.22f).coerceIn(0f, 1f)
            },
        ) {
            ClassicPlayerBackdrop(song, imageLoader, atmospheric)
        }
        if (unifiedMode && !isWideTransition) {
            val peekVisible by remember(unifiedMode, sheetVisible, expandProgress) {
                derivedStateOf { isMotionActive && expandProgress() < 0.34f }
            }
            if (peekVisible) {
                MiniPlayerTransitionStrip(
                    song = song,
                    state = state,
                    lyricState = resolvedLyricState,
                    translationEnabled = translationEnabled,
                    transitionRegistry = transitionRegistry,
                    expandProgress = expandProgress,
                )
            }
        }
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
        ) {
            val screenMaxWidth = maxWidth
            val screenMaxHeight = maxHeight
            val twoColumns = screenMaxWidth >= 1000.dp || (screenMaxWidth >= 600.dp && screenMaxWidth > screenMaxHeight * 1.1f)
            LaunchedEffect(lyricTimelineActive, twoColumns) {
                if (lyricTimelineActive && !twoColumns) {
                    setMobilePane(ClassicMobilePane.LYRICS)
                }
            }
            BackHandler(enabled = sheetVisible && !lyricTimelineActive && !twoColumns && mobilePane == ClassicMobilePane.LYRICS) {
                setMobilePane(ClassicMobilePane.SONG)
            }
            val bodyHeight = (screenMaxHeight - ClassicDragHeaderHeight).coerceAtLeast(0.dp)
            val metrics = resolveClassicPlayerMetrics(
                screenMaxWidth = screenMaxWidth,
                screenMaxHeight = screenMaxHeight,
                bodyHeight = bodyHeight,
                twoColumns = twoColumns,
                fontScale = density.fontScale,
            )

            Column(
                Modifier.fillMaxSize()
                    .nestedScroll(sheetNestedScroll)
                    .verticalScroll(scrollState)
                    .testTag("player_scroll"),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                ClassicDragHandleHeader(
                    dragging = draggingDismiss,
                    closeClickable = sheetVisible,
                    onClose = closeAnimated,
                    onDragStart = {
                        draggingDismiss = true
                        if (unifiedMode) onCollapseDragStart?.invoke()
                    },
                    onDragDelta = { delta ->
                        if (unifiedMode) {
                            onCollapseDragDelta.invoke(delta)
                        } else if (!closingSheet) {
                            val maxH = containerHeightPx.coerceAtLeast(1f)
                            scope.launch {
                                val next = (dismissDragY.value + delta).coerceIn(0f, maxH)
                                dismissDragY.snapTo(next)
                            }
                        }
                    },
                    onDragEnd = settleSheet,
                    modifier = headerRevealModifier,
                )
                if (twoColumns) {
                    val stagePaddingH = (screenMaxWidth * 0.045f).coerceIn(28.dp, 68.dp)
                    val columnGap = (screenMaxWidth * 0.04f).coerceIn(28.dp, 56.dp)
                    val artSize = metrics.wideArtSize
                    val innerWidth = (metrics.pageWidth - stagePaddingH * 2 - columnGap).coerceAtLeast(0.dp)
                    val leftRailWidth = maxOf(
                        artSize,
                        (240.dp * metrics.controlScale).coerceAtMost(innerWidth * 0.42f),
                    )
                    val isWideExpanded by remember(unifiedMode, expandProgress) {
                        derivedStateOf { !unifiedMode || expandProgress() >= 0.999f }
                    }
                    // Single-pass layout measures the left cover+controls rail first so the right lyrics rail
                    // matches its exact height and bottom baseline with zero deferred resize pass.
                    Layout(
                        modifier = Modifier.width(metrics.pageWidth).height(bodyHeight)
                            .padding(start = stagePaddingH, end = stagePaddingH, bottom = 12.dp),
                        contents = listOf(
                            {
                                Column(
                                    Modifier.width(leftRailWidth)
                                        .heightIn(max = bodyHeight),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center,
                                ) {
                                    ClassicArtworkCarousel(
                                        state = state,
                                        actions = actions,
                                        directionTracker = directionTracker,
                                        trackDirection = trackDirection,
                                        artSize = artSize,
                                        imageLoader = imageLoader,
                                        onClick = null,
                                        transitionRegistry = transitionRegistry,
                                        expandProgress = expandProgress,
                                        sheetTranslationY = sheetTranslationY,
                                        unifiedMode = unifiedMode,
                                        modeKey = "wide",
                                        swipeEnabled = sheetVisible && isWideExpanded,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Spacer(Modifier.height(20.dp * metrics.controlScale))
                                    ClassicPlayerControls(
                                        state = state,
                                        actions = actions,
                                        onQueue = onQueue,
                                        showLyricsButton = false,
                                        onToggleLyrics = {},
                                        hideMetadata = false,
                                        controlScale = metrics.controlScale,
                                        interactionEnabled = sheetVisible,
                                        trackDirection = trackDirection,
                                        onTrackDirectionHint = directionTracker::notifyDirection,
                                        modifier = Modifier.fillMaxWidth().then(revealModifier),
                                    )
                                }
                            },
                            {
                                if (mountWideLyrics) ClassicLyricsViewport(
                                    song = song,
                                    lyricState = effectiveLyricState,
                                    translationEnabled = effectiveTranslationEnabled,
                                    translationNotice = effectiveTranslationNotice,
                                    playbackPositionMs = state.positionMs,
                                    playing = state.playing && isMotionActive,
                                    buffering = state.buffering,
                                    twoColumns = true,
                                    onSeekTo = actions::seekTo,
                                    onRetry = effectiveOnRetryLyrics,
                                    onSetTranslationEnabled = effectiveOnSetTranslationEnabled,
                                    onTranslate = actions::requestLyricTranslation,
                                    trackDirection = trackDirection,
                                    lyricScale = metrics.lyricScale,
                                    controlScale = metrics.controlScale,
                                    previewOffsetMs = activePreviewOffsetMs,
                                    computeActiveFromPosition = isPreviewingCandidate,
                                    modifier = Modifier
                                        .widthIn(max = (artSize * 1.38f).coerceAtLeast(440.dp))
                                        .fillMaxWidth()
                                        .fillMaxHeight(),
                                ) else Spacer(Modifier.fillMaxSize())
                            },
                        ),
                    ) { measurables, constraints ->
                        val gapPx = columnGap.roundToPx()
                        val availableWidth = (constraints.maxWidth - gapPx).coerceAtLeast(0)
                        val leftSlotWidth = (availableWidth * 0.42f).roundToInt()
                        val rightSlotWidth = (availableWidth - leftSlotWidth).coerceAtLeast(0)
                        val leftPlaceable = measurables[0].first().measure(
                            Constraints(
                                minWidth = 0,
                                maxWidth = leftSlotWidth,
                                minHeight = 0,
                                maxHeight = constraints.maxHeight,
                            ),
                        )
                        val railHeight = leftPlaceable.height.coerceAtLeast(0)
                        val rightPlaceable = measurables[1].first().measure(
                            Constraints(
                                minWidth = 0,
                                maxWidth = rightSlotWidth,
                                minHeight = railHeight,
                                maxHeight = railHeight,
                            ),
                        )
                        val layoutWidth = constraints.maxWidth
                        val layoutHeight = constraints.maxHeight
                        val topY = ((layoutHeight - railHeight) / 2).coerceAtLeast(0)
                        val leftX = ((leftSlotWidth - leftPlaceable.width) / 2).coerceAtLeast(0)
                        layout(layoutWidth, layoutHeight) {
                            leftPlaceable.placeRelative(leftX, topY)
                            rightPlaceable.placeRelative(leftSlotWidth + gapPx, topY)
                        }
                    }
                } else {
                    val translationMode = resolveUnifiedTranslationButtonMode(effectiveLyricState)
                    val useCompactTransport = bodyHeight < 400.dp
                    val stageMinCompactHeight = 260.dp
                    val bottomMode = when {
                        lyricWorkbenchActive -> PlayerBottomMode.LYRIC_WORKBENCH
                        lyricTimelineActive -> PlayerBottomMode.LYRIC_TIMELINE
                        else -> PlayerBottomMode.TRANSPORT
                    }
                    Layout(
                        modifier = Modifier.width(metrics.contentWidth),
                        contents = listOf(
                            {
                                SharedTransitionLayout(Modifier.fillMaxWidth()) {
                                    AnimatedContent(
                                        targetState = mobilePane,
                                        transitionSpec = {
                                            (fadeIn(tween(240)) togetherWith fadeOut(tween(180)))
                                                .using(SizeTransform(clip = false))
                                        },
                                        label = "classic_mobile_pane",
                                    ) { pane ->
                                        val sharedScope = this@SharedTransitionLayout
                                        val animatedScope = this@AnimatedContent
                                        if (pane == ClassicMobilePane.LYRICS) {
                                            ClassicMobileLyricsStage(
                                                song = song,
                                                lyricState = effectiveLyricState,
                                                translationEnabled = effectiveTranslationEnabled,
                                                translationNotice = effectiveTranslationNotice,
                                                translationMode = translationMode,
                                                playbackPositionMs = state.positionMs,
                                                playing = state.playing && isMotionActive,
                                                buffering = state.buffering,
                                                imageLoader = imageLoader,
                                                actions = actions,
                                                onRetryLyrics = effectiveOnRetryLyrics,
                                                onSetTranslationEnabled = effectiveOnSetTranslationEnabled,
                                                onBackToArtwork = { setMobilePane(ClassicMobilePane.SONG) },
                                                sharedTransitionScope = sharedScope,
                                                animatedVisibilityScope = animatedScope,
                                                revealModifier = revealModifier,
                                                transitionRegistry = transitionRegistry,
                                                expandProgress = expandProgress,
                                                sheetTranslationY = sheetTranslationY,
                                                unifiedMode = unifiedMode,
                                                trackDirection = trackDirection,
                                                lyricScale = metrics.lyricScale,
                                                controlScale = metrics.controlScale,
                                                interactionEnabled = sheetVisible,
                                                previewOffsetMs = activePreviewOffsetMs,
                                                computeActiveFromPosition = isPreviewingCandidate,
                                            )
                                        } else {
                                            ClassicMobileSongStage(
                                                state = state,
                                                actions = actions,
                                                directionTracker = directionTracker,
                                                trackDirection = trackDirection,
                                                imageLoader = imageLoader,
                                                onOpenLyrics = { setMobilePane(ClassicMobilePane.LYRICS) },
                                                sharedTransitionScope = sharedScope,
                                                animatedVisibilityScope = animatedScope,
                                                revealModifier = revealModifier,
                                                transitionRegistry = transitionRegistry,
                                                expandProgress = expandProgress,
                                                sheetTranslationY = sheetTranslationY,
                                                unifiedMode = unifiedMode,
                                                controlScale = metrics.controlScale,
                                                interactionEnabled = sheetVisible,
                                            )
                                        }
                                    }
                                }
                            },
                            {
                                AnimatedContent(
                                    targetState = bottomMode,
                                    transitionSpec = {
                                        (fadeIn(tween(180)) + slideInVertically(tween(220)) { it / 3 }) togetherWith
                                            (fadeOut(tween(140)) + slideOutVertically(tween(160)) { it / 3 })
                                    },
                                    label = "classic_mobile_bottom_slot",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (lyricWorkbenchActive) Modifier.imePadding() else Modifier)
                                        .then(revealModifier),
                                ) { mode ->
                                    when (mode) {
                                        PlayerBottomMode.LYRIC_WORKBENCH -> {
                                            LyricWorkbenchBar(
                                                song = song,
                                                online = online,
                                                playing = state.playing || state.buffering,
                                                onTogglePlay = actions::togglePlay,
                                                actions = actions,
                                                onPreviewStateChange = { workbenchPreview = it },
                                                onDismiss = onDismissLyricWorkbench,
                                                onSaved = onSavedLyricWorkbench,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        PlayerBottomMode.LYRIC_TIMELINE -> {
                                            LyricTimelineBar(
                                                song = song,
                                                playing = state.playing || state.buffering,
                                                onTogglePlay = actions::togglePlay,
                                                load = { actions.loadLyricTimeline(song) },
                                                save = { delta, etag -> actions.saveLyricTimeline(song, delta, etag) },
                                                onPreviewDeltaChange = { lyricPreviewOffsetMs = it },
                                                onDismiss = onDismissLyricTimeline,
                                                onSaved = onSavedLyricTimeline,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                        PlayerBottomMode.TRANSPORT -> {
                                            ClassicPlayerTransportPanel(
                                                state = state,
                                                actions = actions,
                                                onQueue = onQueue,
                                                compactVertical = useCompactTransport,
                                                controlScale = metrics.controlScale,
                                                onTrackDirectionHint = directionTracker::notifyDirection,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            },
                        ),
                    ) { measurables, constraints ->
                        val widthPx = constraints.maxWidth
                        val bodyPx = bodyHeight.roundToPx()
                        val bottomPadPx = 12.dp.roundToPx()
                        val widthConstraints = Constraints.fixedWidth(widthPx)
                        val transportPlaceable = measurables[1].first().measure(widthConstraints)
                        val minCompactPx = stageMinCompactHeight.roundToPx()
                        val remainingStagePx = (bodyPx - bottomPadPx - transportPlaceable.height)
                            .coerceAtLeast(minCompactPx)
                        val stagePlaceable = measurables[0].first().measure(
                            Constraints.fixed(widthPx, remainingStagePx),
                        )
                        val totalHeight = maxOf(bodyPx, stagePlaceable.height + transportPlaceable.height + bottomPadPx)
                        layout(widthPx, totalHeight) {
                            stagePlaceable.placeRelative(0, 0)
                            transportPlaceable.placeRelative(0, totalHeight - bottomPadPx - transportPlaceable.height)
                        }
                    }
                }
            }
            AnimatedVisibility(
                visible = twoColumns && lyricTimelineActive,
                enter = slideInVertically(tween(240, easing = FlareMotion.StandardDecelerate)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { it } + fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                label = "wide_lyric_timeline_bar",
            ) {
                LyricTimelineBar(
                    song = song,
                    playing = state.playing || state.buffering,
                    onTogglePlay = actions::togglePlay,
                    load = { actions.loadLyricTimeline(song) },
                    save = { delta, etag -> actions.saveLyricTimeline(song, delta, etag) },
                    onPreviewDeltaChange = { lyricPreviewOffsetMs = it },
                    onDismiss = onDismissLyricTimeline,
                    onSaved = onSavedLyricTimeline,
                )
            }
            AnimatedVisibility(
                visible = twoColumns && lyricWorkbenchActive,
                enter = slideInVertically(tween(240, easing = FlareMotion.StandardDecelerate)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { it } + fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .imePadding()
                    .padding(horizontal = 24.dp, vertical = 12.dp),
                label = "wide_lyric_workbench_bar",
            ) {
                LyricWorkbenchBar(
                    song = song,
                    online = online,
                    playing = state.playing || state.buffering,
                    onTogglePlay = actions::togglePlay,
                    actions = actions,
                    onPreviewStateChange = { workbenchPreview = it },
                    onDismiss = onDismissLyricWorkbench,
                    onSaved = onSavedLyricWorkbench,
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicMobileLyricsStage(
    song: Song,
    lyricState: LyricState,
    translationEnabled: Boolean,
    translationNotice: ClientNotice?,
    translationMode: UnifiedTranslationButtonMode,
    playbackPositionMs: Long,
    playing: Boolean,
    buffering: Boolean,
    imageLoader: ImageLoader?,
    actions: ClientActions,
    onRetryLyrics: () -> Unit = actions::retryLyrics,
    onSetTranslationEnabled: (Boolean) -> Unit = actions::setTranslationEnabled,
    onBackToArtwork: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    revealModifier: Modifier = Modifier,
    transitionRegistry: PlayerTransitionRegistry? = null,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    unifiedMode: Boolean = false,
    trackDirection: Int = 1,
    lyricScale: Float = 1f,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
    previewOffsetMs: Int = 0,
    computeActiveFromPosition: Boolean = false,
) {
    Column(Modifier.fillMaxSize()) {
        ClassicLyricsTopRow(
            song = song,
            imageLoader = imageLoader,
            onBackToArtwork = onBackToArtwork,
            translationMode = translationMode,
            translationEnabled = translationEnabled,
            targetLanguage = lyricState.translationTargetLanguage,
            onSetTranslationEnabled = onSetTranslationEnabled,
            onTranslate = actions::requestLyricTranslation,
            trackDirection = trackDirection,
            sharedTransitionScope = sharedTransitionScope,
            animatedVisibilityScope = animatedVisibilityScope,
            revealModifier = revealModifier,
            transitionRegistry = transitionRegistry,
            expandProgress = expandProgress,
            sheetTranslationY = sheetTranslationY,
            unifiedMode = unifiedMode,
            controlScale = controlScale,
            interactionEnabled = interactionEnabled,
        )
        ClassicLyricsViewport(
            song = song,
            lyricState = lyricState,
            translationEnabled = translationEnabled,
            translationNotice = translationNotice,
            playbackPositionMs = playbackPositionMs,
            playing = playing,
            buffering = buffering,
            twoColumns = false,
            onSeekTo = actions::seekTo,
            onRetry = onRetryLyrics,
            onSetTranslationEnabled = onSetTranslationEnabled,
            onTranslate = actions::requestLyricTranslation,
            showInlineTranslationToggle = false,
            trackDirection = trackDirection,
            lyricScale = lyricScale,
            controlScale = controlScale,
            previewOffsetMs = previewOffsetMs,
            computeActiveFromPosition = computeActiveFromPosition,
            modifier = Modifier.weight(1f).fillMaxWidth().then(revealModifier),
        )
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicMobileSongStage(
    state: PlaybackSnapshot,
    actions: ClientActions,
    directionTracker: TrackDirectionTracker,
    trackDirection: Int,
    imageLoader: ImageLoader?,
    onOpenLyrics: () -> Unit,
    sharedTransitionScope: SharedTransitionScope,
    animatedVisibilityScope: AnimatedVisibilityScope,
    revealModifier: Modifier = Modifier,
    transitionRegistry: PlayerTransitionRegistry? = null,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    unifiedMode: Boolean = false,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
) {
    val song = state.current ?: return
    val isMobileExpanded by remember(unifiedMode, expandProgress) {
        derivedStateOf { !unifiedMode || expandProgress() >= 0.999f }
    }
    Column(Modifier.fillMaxSize().padding(top = 4.dp)) {
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            val minArt = minOf(maxWidth, maxHeight, 136.dp)
            val artSize = minOf(maxWidth, maxHeight).coerceAtLeast(minArt)
            ClassicArtworkCarousel(
                state = state,
                actions = actions,
                directionTracker = directionTracker,
                trackDirection = trackDirection,
                artSize = artSize,
                imageLoader = imageLoader,
                onClick = if (interactionEnabled) onOpenLyrics else null,
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                transitionRegistry = transitionRegistry,
                expandProgress = expandProgress,
                sheetTranslationY = sheetTranslationY,
                unifiedMode = unifiedMode,
                modeKey = "mobile_song",
                swipeEnabled = interactionEnabled && isMobileExpanded,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(10.dp * controlScale))
        val metadataFollowModifier = with(animatedVisibilityScope) {
            Modifier.animateEnterExit(
                enter = slideInVertically(tween(260, easing = FlareMotion.StandardDecelerate)) { -(it * 0.28f).roundToInt() } +
                    fadeIn(tween(220, easing = FlareMotion.StandardDecelerate)),
                exit = slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { -(it * 0.22f).roundToInt() } +
                    fadeOut(tween(150)),
            )
        }
        Box(revealModifier.then(metadataFollowModifier)) {
            ClassicSongMetadataRow(
                song = song,
                showLyricsButton = true,
                onToggleLyrics = onOpenLyrics,
                trackDirection = trackDirection,
                controlScale = controlScale,
                interactionEnabled = interactionEnabled,
            )
        }
        Spacer(Modifier.height(10.dp * controlScale))
    }
}

@Composable
private fun ClassicDragHandleHeader(
    dragging: Boolean,
    onClose: () -> Unit,
    onDragStart: () -> Unit,
    onDragDelta: (Float) -> Unit,
    onDragEnd: (Float) -> Unit,
    modifier: Modifier = Modifier,
    closeClickable: Boolean = true,
) {
    val closeDescription = stringResource(R.string.ft_close)
    val velocityTracker = remember { VelocityTracker() }
    val latestOnDragStart by rememberUpdatedState(onDragStart)
    val latestOnDragDelta by rememberUpdatedState(onDragDelta)
    val latestOnDragEnd by rememberUpdatedState(onDragEnd)
    Box(
        modifier.fillMaxWidth()
            .height(ClassicDragHeaderHeight)
            .pointerInput(Unit) {
                var trackedY = 0f
                detectVerticalDragGestures(
                    onDragStart = {
                        trackedY = 0f
                        velocityTracker.resetTracking()
                        latestOnDragStart()
                    },
                    onVerticalDrag = { change, dragAmount ->
                        change.consume()
                        trackedY += dragAmount
                        velocityTracker.addPosition(change.uptimeMillis, Offset(0f, trackedY))
                        latestOnDragDelta(dragAmount)
                    },
                    onDragEnd = {
                        val velocityY = velocityTracker.calculateVelocity().y
                        latestOnDragEnd(velocityY)
                    },
                    onDragCancel = { latestOnDragEnd(0f) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        // Full 48dp x 48dp invisible collapse target with crisp 36dp x 4dp capsule pill inside 36dp visual header.
        Box(
            Modifier.requiredSize(48.dp)
                .clip(CircleShape)
                .then(if (closeClickable) Modifier.clickable(onClick = onClose) else Modifier)
                .testTag("player_close")
                .semantics { contentDescription = closeDescription },
            contentAlignment = Alignment.Center,
        ) {
            val handleAlpha by animateFloatAsState(
                targetValue = if (dragging) 0.72f else 0.42f,
                animationSpec = tween(150, easing = FlareMotion.StandardDecelerate),
                label = "drag_handle_alpha",
            )
            Box(
                Modifier.size(width = 36.dp, height = 4.dp)
                    .graphicsLayer { alpha = handleAlpha }
                    .clip(CircleShape)
                    .background(Color.White),
            )
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicArtworkCarousel(
    state: PlaybackSnapshot,
    actions: ClientActions,
    directionTracker: TrackDirectionTracker,
    trackDirection: Int,
    artSize: Dp,
    imageLoader: ImageLoader?,
    onClick: (() -> Unit)?,
    modifier: Modifier = Modifier,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    transitionRegistry: PlayerTransitionRegistry? = null,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    unifiedMode: Boolean = false,
    modeKey: String = "classic_artwork",
    swipeEnabled: Boolean = true,
) {
    val song = state.current ?: return
    val haptic = LocalHapticFeedback.current
    val livePositionMsState = rememberPlaybackPositionMsState(state.positionMs)
    val prevPreview = remember(state.queue, state.currentIndex, state.previousQueueIndex, state.repeatMode, state.shuffle) {
        resolveAdjacentQueueSong(state, -1)
    }
    val nextPreview = remember(state.queue, state.currentIndex, state.nextQueueIndex, state.repeatMode, state.shuffle) {
        resolveAdjacentQueueSong(state, +1)
    }
    val hasPreviousTrack = prevPreview != null
    fun canGoPreviousNow(): Boolean = hasPreviousTrack || livePositionMsState.value > 3000L
    val canGoNext = nextPreview != null || (
        state.nextQueueIndex == null && (
            state.currentIndex < state.queue.lastIndex ||
                state.repeatMode == 2 ||
                (state.shuffle && state.queue.size > 1)
            )
        )
    val activePlayback = state.playing || state.buffering
    val carouselController = rememberTrackCarouselController(
        songId = song.id,
        slot = song,
        slideGapDp = 12.dp,
        pausedSwitchMotion = true,
        isExpandedPlayback = { activePlayback },
        dragShrinkThresholdDp = 44.dp,
    )
    TrackCarouselViewport(
        controller = carouselController,
        songId = song.id,
        currentSlot = song,
        direction = trackDirection,
        previousPreviewSlot = prevPreview,
        nextPreviewSlot = nextPreview,
        slotKey = { it.id },
        modifier = modifier.horizontalTrackSwipe(
            enabled = swipeEnabled,
            controller = carouselController,
            directionTracker = directionTracker,
            canGoPrevious = { canGoPreviousNow() },
            canGoNext = { canGoNext },
            isPreviousRestartOnly = { !hasPreviousTrack && livePositionMsState.value > 3000L },
            onCommitHaptic = { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove) },
            onNext = actions::next,
            onPrevious = actions::previous,
        ),
        clipVerticalAllowance = 36.dp,
        clipHorizontalAllowance = if (modeKey == "mobile_song") 32.dp else 28.dp,
        clipWhenIdle = false,
        contentAlignment = Alignment.Center,
    ) { slotSong, isActiveSlot, isPreviewSlot ->
        val pausedSwitchHoldProvider = remember(carouselController, song.id, isActiveSlot, isPreviewSlot) {
            {
                val hasActiveSlide = carouselController.activeSlide != null ||
                    carouselController.committedSongId != song.id
                carouselController.pauseHoldForSlot(
                    hasActiveSlide = hasActiveSlide,
                    isActiveSlot = isActiveSlot,
                    isPreviewSlot = isPreviewSlot,
                )
            }
        }
        key(slotSong.id) {
            ClassicArtwork(
                song = slotSong,
                imageLoader = imageLoader,
                playing = state.playing,
                buffering = state.buffering,
                modifier = Modifier.size(artSize),
                pausedSwitchHold = pausedSwitchHoldProvider,
                onClick = if (isActiveSlot) onClick else null,
                sharedTransitionScope = sharedTransitionScope,
                animatedVisibilityScope = animatedVisibilityScope,
                transitionRegistry = transitionRegistry,
                expandProgress = expandProgress,
                sheetTranslationY = sheetTranslationY,
                unifiedMode = unifiedMode,
                modeKey = modeKey,
                isPrimarySlot = isActiveSlot,
            )
        }
    }
}

private val ClassicArtworkShape = RoundedCornerShape(FlareTokens.RadiusLg)
private val ClassicArtworkPlaceholderBrush = Brush.linearGradient(
    listOf(Color(0xFF1F2229), Color(0xFF14161B)),
)

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicArtwork(
    song: Song,
    imageLoader: ImageLoader?,
    playing: Boolean,
    buffering: Boolean,
    modifier: Modifier = Modifier,
    pausedSwitchHold: () -> Float = { 0f },
    onClick: (() -> Unit)? = null,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    transitionRegistry: PlayerTransitionRegistry? = null,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    unifiedMode: Boolean = false,
    modeKey: String = "classic_artwork",
    isPrimarySlot: Boolean = true,
) {
    val activePlaying = playing || buffering
    val targetRestScale = if (activePlaying) CLASSIC_PLAYING_ARTWORK_SCALE else CLASSIC_PAUSED_ARTWORK_SCALE
    val restingScaleState = animateFloatAsState(
        targetValue = targetRestScale,
        animationSpec = if (activePlaying) {
            spring(dampingRatio = 0.78f, stiffness = 220f)
        } else {
            spring(dampingRatio = 0.90f, stiffness = 260f)
        },
        label = "classic_cover_scale",
    )
    val restingAlphaState = animateFloatAsState(
        targetValue = if (activePlaying) CLASSIC_PLAYING_ARTWORK_ALPHA else CLASSIC_PAUSED_ARTWORK_ALPHA,
        animationSpec = tween(durationMillis = 300),
        label = "classic_cover_alpha",
    )
    fun resolveScale(): Float {
        val clampedHold = pausedSwitchHold().coerceIn(0f, 1f)
        return lerp(restingScaleState.value, CLASSIC_PAUSED_ARTWORK_SCALE, clampedHold)
    }
    fun resolveAlpha(): Float {
        val clampedHold = pausedSwitchHold().coerceIn(0f, 1f)
        val restingAlpha = restingAlphaState.value
        return lerp(restingAlpha, minOf(restingAlpha, CLASSIC_SWITCH_PAUSED_ALPHA), clampedHold)
    }
    val shape = ClassicArtworkShape
    val context = LocalContext.current
    val coverUrl = song.coverUrl
    val artworkRequest = remember(context, coverUrl, imageLoader) {
        if (coverUrl.isNullOrBlank()) null
        else buildCoverImageRequest(
            context = context,
            coverUrl = coverUrl,
            targetPx = PlayerPrewarmArtworkPx,
            imageLoader = imageLoader,
        )
    }
    val latestCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val latestExpandProgress by rememberUpdatedState(expandProgress)
    val latestSheetTranslationY by rememberUpdatedState(sheetTranslationY)
    val latestPausedSwitchHold by rememberUpdatedState(pausedSwitchHold)
    LaunchedEffect(transitionRegistry, isPrimarySlot, modeKey) {
        if (!isPrimarySlot || transitionRegistry == null) return@LaunchedEffect
        snapshotFlow {
            restingScaleState.value to restingAlphaState.value
        }.collect { (restScale, restAlpha) ->
            // Skip mid-swipe updates so horizontal drag translationX never pollutes resting fullArtworkBounds.
            if (latestPausedSwitchHold() > 0.001f) return@collect
            val coords = latestCoordsRef[0]?.takeIf { it.isAttached } ?: return@collect
            transitionRegistry.updateFullArtwork(
                coords = coords,
                cornerDp = FlareTokens.RadiusLg,
                scale = restScale,
                alpha = restAlpha,
                expandProgress = latestExpandProgress(),
                sheetTranslationY = latestSheetTranslationY(),
                modeKey = modeKey,
            )
        }
    }
    val sharedModifier = if (isPrimarySlot && sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) {
            Modifier.sharedElement(
                sharedContentState = rememberSharedContentState(key = "classic_album_artwork_${song.id}"),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = { _, _ -> spring(dampingRatio = 0.86f, stiffness = 360f) },
                clipInOverlayDuringTransition = OverlayClip(shape),
            )
        }
    } else {
        Modifier
    }
    // Outer Box stays at full artSize for PlayerTransitionRegistry while the inner sharedElement Box is laid out
    // at targetRestScale (0.96f playing / 0.80f paused) so SharedTransition Lookahead bounds match visual size
    // with zero jump; outer graphicsLayer applies only the transient animation ratio (1.0f at rest).
    Box(
        modifier
            .then(if (isPrimarySlot) Modifier.testTag("player_artwork") else Modifier)
            .then(
                if (isPrimarySlot) {
                    Modifier.onGloballyPositioned { coords ->
                        latestCoordsRef[0] = coords
                        if (latestPausedSwitchHold() <= 0.001f) {
                            transitionRegistry?.updateFullArtwork(
                                coords = coords,
                                cornerDp = FlareTokens.RadiusLg,
                                scale = resolveScale(),
                                alpha = resolveAlpha(),
                                expandProgress = expandProgress(),
                                sheetTranslationY = sheetTranslationY(),
                                modeKey = modeKey,
                            )
                        }
                    }
                } else {
                    Modifier
                },
            )
            .graphicsLayer {
                val ratio = (resolveScale() / targetRestScale).coerceAtLeast(0.01f)
                scaleX = ratio
                scaleY = ratio
                this.alpha = if (
                    modeKey != "wide" &&
                    isPrimarySlot &&
                    transitionRegistry?.isHandoffActive(expandProgress(), transitionActive = unifiedMode) == true
                ) {
                    0f
                } else {
                    resolveAlpha()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.fillMaxSize(targetRestScale)
                .then(sharedModifier)
                .shadow(24.dp, shape, ambientColor = Color.Black.copy(alpha = 0.6f), spotColor = Color.Black.copy(alpha = 0.7f))
                .clip(shape)
                .background(ClassicArtworkPlaceholderBrush)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .border(1.dp, Color.White.copy(alpha = 0.10f), shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ClientIcons.Music, null, Modifier.fillMaxSize(0.24f),
                tint = Color.White.copy(alpha = 0.42f),
            )
            if (imageLoader != null && artworkRequest != null) {
                SessionArtwork(
                    model = artworkRequest,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicLyricsTopRow(
    song: Song,
    imageLoader: ImageLoader?,
    onBackToArtwork: () -> Unit,
    translationMode: UnifiedTranslationButtonMode = UnifiedTranslationButtonMode.HIDDEN,
    translationEnabled: Boolean = false,
    targetLanguage: String? = null,
    onSetTranslationEnabled: (Boolean) -> Unit = {},
    onTranslate: () -> Unit = {},
    trackDirection: Int = 1,
    sharedTransitionScope: SharedTransitionScope? = null,
    animatedVisibilityScope: AnimatedVisibilityScope? = null,
    revealModifier: Modifier = Modifier,
    transitionRegistry: PlayerTransitionRegistry? = null,
    expandProgress: () -> Float = { 1f },
    sheetTranslationY: () -> Float = { 0f },
    unifiedMode: Boolean = false,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
) {
    val thumbShape = RoundedCornerShape(10.dp * controlScale)
    val thumbSize = 44.dp * controlScale
    val minRowHeight = (48.dp * controlScale).coerceAtLeast(48.dp)
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val sharedModifier = if (sharedTransitionScope != null && animatedVisibilityScope != null) {
        with(sharedTransitionScope) {
            Modifier.sharedElement(
                sharedContentState = rememberSharedContentState(key = "classic_album_artwork_${song.id}"),
                animatedVisibilityScope = animatedVisibilityScope,
                boundsTransform = { _, _ -> spring(dampingRatio = 0.86f, stiffness = 360f) },
                clipInOverlayDuringTransition = OverlayClip(thumbShape),
            )
        }
    } else {
        Modifier
    }
    val metadataFollowModifier = if (animatedVisibilityScope != null) {
        with(animatedVisibilityScope) {
            Modifier.animateEnterExit(
                enter = slideInVertically(tween(260, easing = FlareMotion.StandardDecelerate)) { (it * 0.28f).roundToInt() } +
                    fadeIn(tween(220, easing = FlareMotion.StandardDecelerate)),
                exit = slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { (it * 0.22f).roundToInt() } +
                    fadeOut(tween(150)),
            )
        }
    } else {
        Modifier
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp * controlScale),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp * controlScale),
    ) {
        Row(
            Modifier.weight(1f)
                .heightIn(min = minRowHeight)
                .clip(RoundedCornerShape(12.dp * controlScale))
                .then(if (interactionEnabled) Modifier.clickable(onClick = onBackToArtwork) else Modifier)
                .testTag("player_lyrics_top_row")
                .padding(end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp * controlScale),
        ) {
            Box(
                Modifier.size(thumbSize)
                    .then(sharedModifier)
                    .onGloballyPositioned { coords ->
                        transitionRegistry?.updateFullArtwork(
                            coords = coords,
                            cornerDp = 10.dp * controlScale,
                            scale = 1f,
                            alpha = 1f,
                            expandProgress = expandProgress(),
                            sheetTranslationY = sheetTranslationY(),
                            modeKey = "mobile_lyrics",
                        )
                    }
                    .graphicsLayer {
                        alpha = if (transitionRegistry?.isHandoffActive(expandProgress(), transitionActive = unifiedMode) == true) 0f else 1f
                    }
                    .clip(thumbShape)
                    .background(Color.White.copy(alpha = 0.10f))
                    .border(0.8.dp, Color.White.copy(alpha = 0.16f), thumbShape),
                contentAlignment = Alignment.Center,
            ) {
                val dir = if (trackDirection < 0) -1 else 1
                AnimatedContent(
                    targetState = song,
                    contentKey = { it.id },
                    transitionSpec = {
                        if (!animatorsEnabled) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            (slideInHorizontally(tween(280, easing = FlareMotion.StandardDecelerate)) { dir * it } +
                                fadeIn(tween(220, easing = FlareMotion.StandardDecelerate))) togetherWith
                                (slideOutHorizontally(tween(240, easing = FlareMotion.StandardDecelerate)) { -dir * it } +
                                    fadeOut(tween(180)))
                        }
                    },
                    label = "lyrics_top_thumb",
                ) { thumbSong ->
                    val thumbCover = thumbSong.coverUrl
                    val thumbRequest = remember(context, thumbCover, imageLoader) {
                        if (thumbCover.isNullOrBlank()) null
                        else buildCoverImageRequest(
                            context = context,
                            coverUrl = thumbCover,
                            targetPx = ThumbArtworkPx,
                            imageLoader = imageLoader,
                        )
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(ClientIcons.Music, null, Modifier.size(20.dp * controlScale), tint = FlareTokens.ClassicSubtitle)
                        if (imageLoader != null && thumbRequest != null) {
                            SessionArtwork(
                                model = thumbRequest,
                                imageLoader = imageLoader,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        }
                    }
                }
            }
            AnimatedTrackMetadata(
                song = song,
                direction = trackDirection,
                enterDurationMillis = 280,
                enterFadeDurationMillis = 220,
                enterDelayMillis = 0,
                exitDurationMillis = 240,
                exitFadeDurationMillis = 180,
                enterEasing = FlareMotion.StandardDecelerate,
                exitEasing = FlareMotion.StandardDecelerate,
                modifier = Modifier.weight(1f).clipToBounds().then(revealModifier).then(metadataFollowModifier),
            ) { displaySong ->
                Column(Modifier.fillMaxWidth()) {
                    MarqueeFadedText(
                        text = displaySong.title,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = 16.sp * controlScale,
                            lineHeight = 22.sp * controlScale,
                            fontWeight = FontWeight.Bold,
                        ),
                        color = FlareTokens.ClassicTitle,
                        iterations = Int.MAX_VALUE,
                    )
                    val meta = listOf(displaySong.artist.ifBlank { stringResource(R.string.ft_unknown_artist) }, displaySong.album)
                        .filter { it.isNotBlank() }
                        .joinToString(" — ")
                    MarqueeFadedText(
                        text = meta,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 14.sp * controlScale,
                            lineHeight = 20.sp * controlScale,
                        ),
                        color = FlareTokens.ClassicSubtitle,
                        iterations = Int.MAX_VALUE,
                    )
                }
            }
        }
        var lastVisibleMode by remember { mutableStateOf<UnifiedTranslationButtonMode?>(null) }
        if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
            lastVisibleMode = translationMode
        }
        AnimatedVisibility(
            visible = translationMode != UnifiedTranslationButtonMode.HIDDEN,
            enter = fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                scaleIn(tween(200, easing = FlareMotion.StandardDecelerate), initialScale = 0.85f),
            exit = fadeOut(tween(150)) + scaleOut(tween(160), targetScale = 0.85f),
            label = "lyrics_top_translate_visibility",
        ) {
            val activeMode = if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
                translationMode
            } else {
                lastVisibleMode ?: UnifiedTranslationButtonMode.HIDDEN
            }
            Box(revealModifier) {
                ClassicTranslationButton(
                    mode = activeMode,
                    translationEnabled = translationEnabled,
                    targetLanguage = targetLanguage,
                    onToggleDisplay = { onSetTranslationEnabled(!translationEnabled) },
                    onRequestOrRetry = {
                        if (!translationEnabled) onSetTranslationEnabled(true)
                        onTranslate()
                    },
                    controlScale = controlScale,
                    interactionEnabled = interactionEnabled,
                )
            }
        }
        Spacer(Modifier.width(4.dp * controlScale))
        Box(revealModifier) {
            PlayerMoreMenu(song = song, controlScale = controlScale, interactionEnabled = interactionEnabled)
        }
    }
}

private data class LyricsViewportScene(
    val trackKey: String,
    val song: Song,
    val lyricState: LyricState,
)

@Composable
private fun ClassicLyricsViewport(
    song: Song,
    lyricState: LyricState,
    translationEnabled: Boolean,
    translationNotice: ClientNotice?,
    playbackPositionMs: Long,
    playing: Boolean,
    buffering: Boolean,
    twoColumns: Boolean,
    onSeekTo: (Long) -> Unit,
    onRetry: () -> Unit,
    onSetTranslationEnabled: (Boolean) -> Unit,
    onTranslate: () -> Unit,
    modifier: Modifier = Modifier,
    showInlineTranslationToggle: Boolean = true,
    trackDirection: Int = 1,
    lyricScale: Float = 1f,
    controlScale: Float = 1f,
    previewOffsetMs: Int = 0,
    computeActiveFromPosition: Boolean = false,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val density = LocalDensity.current
    val primarySize = 26.sp * lyricScale
    val primaryLineHeight = 34.sp * lyricScale
    val secondarySize = 16.sp * lyricScale
    val secondaryLineHeight = 23.sp * lyricScale
    val lineSpacingPx = with(density) { (22.dp * lyricScale).toPx() }
    val fallbackHeightPx = with(density) { (46.dp * lyricScale).toPx() }

    val currentTrackKey = lyricState.songId?.takeIf { it.isNotBlank() } ?: song.id
    val currentScene = LyricsViewportScene(trackKey = currentTrackKey, song = song, lyricState = lyricState)
    val dir = if (trackDirection < 0) -1 else 1
    val translationMode = resolveUnifiedTranslationButtonMode(lyricState)
    val showBottomTranslationButton = showInlineTranslationToggle && translationMode != UnifiedTranslationButtonMode.HIDDEN

    // Direct floating lyrics viewport (borderless & cardless, solved via Musiver spring layout).
    Column(modifier = modifier) {
        Box(
            Modifier.weight(1f).fillMaxWidth().clipToBounds(),
            contentAlignment = if (twoColumns) Alignment.CenterStart else Alignment.Center,
        ) {
            AnimatedContent(
                targetState = currentScene,
                contentKey = { it.trackKey },
                transitionSpec = {
                    if (!animatorsEnabled) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        val enter = slideInHorizontally(
                            animationSpec = tween(durationMillis = 280, easing = FlareMotion.StandardDecelerate),
                        ) { width -> dir * (width * 0.22f).roundToInt() } +
                            fadeIn(tween(durationMillis = 220, easing = FlareMotion.StandardDecelerate))
                        val exit = slideOutHorizontally(
                            animationSpec = tween(durationMillis = 240, easing = FlareMotion.StandardDecelerate),
                        ) { width -> -dir * (width * 0.22f).roundToInt() } +
                            fadeOut(tween(durationMillis = 180))
                        enter togetherWith exit
                    }
                },
                label = "lyrics_viewport_track_slide",
            ) { scene ->
                ClassicLyricsSceneContent(
                    scene = scene,
                    isPrimaryScene = scene.trackKey == currentTrackKey,
                    translationEnabled = translationEnabled,
                    playbackPositionMs = playbackPositionMs,
                    playing = playing,
                    buffering = buffering,
                    twoColumns = twoColumns,
                    onSeekTo = onSeekTo,
                    onRetry = onRetry,
                    animatorsEnabled = animatorsEnabled,
                    primarySize = primarySize,
                    primaryLineHeight = primaryLineHeight,
                    secondarySize = secondarySize,
                    secondaryLineHeight = secondaryLineHeight,
                    lineSpacingPx = lineSpacingPx,
                    fallbackHeightPx = fallbackHeightPx,
                    lyricScale = lyricScale,
                    previewOffsetMs = if (scene.trackKey == currentTrackKey) previewOffsetMs else 0,
                    computeActiveFromPosition = computeActiveFromPosition && scene.trackKey == currentTrackKey,
                )
            }
        }

        // Unified bottom-left lyric translation control (for two-column view) or storage error notice.
        var lastVisibleBottomMode by remember { mutableStateOf<UnifiedTranslationButtonMode?>(null) }
        if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
            lastVisibleBottomMode = translationMode
        }
        val showBottomStrip = showBottomTranslationButton || translationNotice != null
        val stripModifier = if (twoColumns) {
            Modifier.fillMaxWidth().height(ClassicTransportHeight * controlScale).padding(start = 4.dp)
        } else {
            Modifier.fillMaxWidth().heightIn(min = (48.dp * controlScale).coerceAtLeast(48.dp))
                .padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
        }
        if (twoColumns) {
            Box(stripModifier, contentAlignment = Alignment.CenterStart) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AnimatedVisibility(
                        visible = showBottomTranslationButton,
                        enter = fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                            scaleIn(tween(200, easing = FlareMotion.StandardDecelerate), initialScale = 0.85f),
                        exit = fadeOut(tween(150)) + scaleOut(tween(160), targetScale = 0.85f),
                        label = "wide_translate_visibility",
                    ) {
                        val activeMode = if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
                            translationMode
                        } else {
                            lastVisibleBottomMode ?: UnifiedTranslationButtonMode.HIDDEN
                        }
                        ClassicTranslationButton(
                            mode = activeMode,
                            translationEnabled = translationEnabled,
                            targetLanguage = lyricState.translationTargetLanguage,
                            onToggleDisplay = { onSetTranslationEnabled(!translationEnabled) },
                            onRequestOrRetry = {
                                if (!translationEnabled) onSetTranslationEnabled(true)
                                onTranslate()
                            },
                            controlScale = controlScale,
                        )
                    }
                    AnimatedVisibility(
                        visible = translationNotice != null,
                        enter = fadeIn(tween(180)),
                        exit = fadeOut(tween(150)),
                        modifier = Modifier.weight(1f),
                        label = "wide_translate_notice_visibility",
                    ) {
                        Text(
                            text = stringResource(R.string.ft_notice_storage_failed),
                            style = MaterialTheme.typography.labelSmall,
                            color = FlareTokens.ClassicVibrantSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        } else {
            AnimatedVisibility(
                visible = showBottomStrip,
                enter = fadeIn(tween(180)) + expandVertically(tween(200, easing = FlareMotion.StandardDecelerate)),
                exit = fadeOut(tween(150)) + shrinkVertically(tween(180, easing = FlareMotion.StandardDecelerate)),
                label = "mobile_translate_strip_visibility",
            ) {
                Box(stripModifier, contentAlignment = Alignment.CenterStart) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (showBottomTranslationButton) {
                            ClassicTranslationButton(
                                mode = translationMode,
                                translationEnabled = translationEnabled,
                                targetLanguage = lyricState.translationTargetLanguage,
                                onToggleDisplay = { onSetTranslationEnabled(!translationEnabled) },
                                onRequestOrRetry = {
                                    if (!translationEnabled) onSetTranslationEnabled(true)
                                    onTranslate()
                                },
                                controlScale = controlScale,
                            )
                        }
                        AnimatedVisibility(
                            visible = translationNotice != null,
                            enter = fadeIn(tween(180)),
                            exit = fadeOut(tween(150)),
                            modifier = Modifier.weight(1f),
                            label = "mobile_translate_notice_visibility",
                        ) {
                            Text(
                                text = stringResource(R.string.ft_notice_storage_failed),
                                style = MaterialTheme.typography.labelSmall,
                                color = FlareTokens.ClassicVibrantSecondary,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class LyricsContentBucket { LOADING, INSTRUMENTAL, FAILED, READY_LINES, EMPTY }
private enum class InterludeExitMode { NATURAL, INTERRUPTED }

@Composable
private fun ClassicLyricsSceneContent(
    scene: LyricsViewportScene,
    isPrimaryScene: Boolean,
    translationEnabled: Boolean,
    playbackPositionMs: Long,
    playing: Boolean,
    buffering: Boolean,
    twoColumns: Boolean,
    onSeekTo: (Long) -> Unit,
    onRetry: () -> Unit,
    animatorsEnabled: Boolean,
    primarySize: androidx.compose.ui.unit.TextUnit,
    primaryLineHeight: androidx.compose.ui.unit.TextUnit,
    secondarySize: androidx.compose.ui.unit.TextUnit,
    secondaryLineHeight: androidx.compose.ui.unit.TextUnit,
    lineSpacingPx: Float,
    fallbackHeightPx: Float,
    lyricScale: Float,
    previewOffsetMs: Int = 0,
    computeActiveFromPosition: Boolean = false,
) {
    val song = scene.song
    val lyricState = scene.lyricState
    val controller = remember(scene.trackKey) { LyricsSpringLayoutController() }
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val horizontalPivotX = if (isRtl) 1f else 0f
    var userScrolling by remember(scene.trackKey) { mutableStateOf(false) }
    var pendingSeekTargetIdx by remember(scene.trackKey) { mutableStateOf<Int?>(null) }
    var lastBrowseScrollOffsetPx by remember(scene.trackKey) { mutableFloatStateOf(0f) }
    val interactionSource = remember(scene.trackKey) { MutableInteractionSource() }
    var scrollGeneration by remember(scene.trackKey) { mutableIntStateOf(0) }
    val rawLivePositionMsState = rememberPlaybackPositionMsState(playbackPositionMs)
    val livePositionMsState = remember(rawLivePositionMsState, previewOffsetMs) {
        if (previewOffsetMs == 0) {
            rawLivePositionMsState
        } else {
            derivedStateOf { (rawLivePositionMsState.value - previewOffsetMs).coerceAtLeast(0L) }
        }
    }
    val shiftedBasePositionMs = (playbackPositionMs - previewOffsetMs).coerceAtLeast(0L)

    class AnchorSnapshot(var key: Any? = null, var baselineY: Float? = null, var slotIdx: Int = 0)
    class SceneTracker(
        var activeIdx: Int = Int.MIN_VALUE,
        var hadIntro: Boolean = false,
        var translation: Boolean = false,
        var widthPx: Int = 0,
        var heightPx: Int = 0,
        var userScrolling: Boolean = false,
        var dragAnchorIdx: Int = -1,
    )

    val anchorSnapshot = remember(scene.trackKey) { AnchorSnapshot() }
    val sceneTracker = remember(scene.trackKey) {
        SceneTracker(translation = translationEnabled)
    }

    LaunchedEffect(controller) {
        controller.runAnimationLoop()
    }

    val scrollableState = rememberScrollableState { delta ->
        controller.applyScrollDelta(delta)
    }

    val activeIdx by remember(
        lyricState.status,
        lyricState.lines,
        lyricState.activeLyricIndex,
        previewOffsetMs,
        computeActiveFromPosition,
        livePositionMsState,
    ) {
        derivedStateOf {
            if ((previewOffsetMs != 0 || computeActiveFromPosition) &&
                lyricState.status == LyricStatus.READY &&
                lyricState.lines.isNotEmpty()
            ) {
                val sec = livePositionMsState.value / 1000.0
                lyricState.lines.indexOfLast { line ->
                    val t = line.timeSeconds
                    t != null && t <= sec
                }
            } else {
                lyricState.activeLyricIndex
            }
        }
    }
    LaunchedEffect(activeIdx, pendingSeekTargetIdx) {
        val target = pendingSeekTargetIdx ?: return@LaunchedEffect
        if (activeIdx == target) {
            pendingSeekTargetIdx = null
            return@LaunchedEffect
        }
        delay(900L)
        if (pendingSeekTargetIdx == target) {
            pendingSeekTargetIdx = null
        }
    }
    val effectiveActiveIdx = pendingSeekTargetIdx?.takeIf { it in lyricState.lines.indices } ?: activeIdx

    // Programmatic layout solves must never start the user's browsing pause or cancel themselves.
    LaunchedEffect(interactionSource, scrollableState) {
        var resume: Job? = null
        interactionSource.interactions.collect { interaction ->
            when (interaction) {
                is DragInteraction.Start -> {
                    resume?.cancel()
                    scrollGeneration++
                    pendingSeekTargetIdx = null
                    if (!userScrolling) {
                        sceneTracker.dragAnchorIdx = anchorSnapshot.slotIdx
                        controller.snapScrollToCurrentAnchor(
                            anchorKey = anchorSnapshot.key,
                            baselineAnchorY = anchorSnapshot.baselineY,
                        )
                        userScrolling = true
                    }
                }
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    val gen = ++scrollGeneration
                    resume?.cancel()
                    resume = launch {
                        snapshotFlow { scrollableState.isScrollInProgress }.first { !it }
                        delay(LyricMotionSpecs.USER_SCROLL_DEBOUNCE_MS)
                        if (scrollGeneration == gen) {
                            lastBrowseScrollOffsetPx = controller.currentScrollOffset()
                            sceneTracker.dragAnchorIdx = -1
                            controller.resetScrollOffset()
                            userScrolling = false
                        }
                    }
                }
            }
        }
    }

    val hasIntroInterlude by remember(
        lyricState.status,
        lyricState.lines,
        lyricState.interludes,
        effectiveActiveIdx,
        userScrolling,
        lyricState.syncMode,
        livePositionMsState,
    ) {
        derivedStateOf {
            if (lyricState.status == LyricStatus.READY && lyricState.lines.isNotEmpty() && effectiveActiveIdx <= 0) {
                computeInterludeUiState(
                    currentTimeSeconds = livePositionMsState.value / 1000.0,
                    lines = lyricState.lines,
                    activeIndex = effectiveActiveIdx,
                    lineIndex = 0,
                    userScrolling = userScrolling,
                    syncMode = lyricState.syncMode,
                    interludes = lyricState.interludes,
                ).let { it.isInterlude && it.window.kind == InterludeKind.INTRO }
            } else {
                false
            }
        }
    }

    val contentBucket = when (lyricState.status) {
        LyricStatus.LOADING -> LyricsContentBucket.LOADING
        LyricStatus.INSTRUMENTAL -> LyricsContentBucket.INSTRUMENTAL
        LyricStatus.FAILED -> LyricsContentBucket.FAILED
        LyricStatus.READY -> if (lyricState.lines.isNotEmpty()) LyricsContentBucket.READY_LINES else LyricsContentBucket.EMPTY
        else -> LyricsContentBucket.EMPTY
    }

    Box(
        Modifier.fillMaxSize(),
        contentAlignment = if (twoColumns) Alignment.CenterStart else Alignment.Center,
    ) {
        Crossfade(
            targetState = contentBucket,
            animationSpec = if (animatorsEnabled) tween(200, easing = FlareMotion.StandardDecelerate) else snap(),
            label = "lyrics_status_crossfade",
        ) { bucket ->
            when (bucket) {
                LyricsContentBucket.LOADING -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = FlareTokens.ClassicVibrantPrimary)
                    }
                }
                LyricsContentBucket.INSTRUMENTAL -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Text(
                            stringResource(R.string.ft_instrumental_lyrics),
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = if (twoColumns) 24.sp else 20.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = FlareTokens.ClassicVibrantPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                }
                LyricsContentBucket.FAILED -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            Modifier.padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(18.dp),
                        ) {
                            Text(
                                stringResource(R.string.ft_lyrics_failed),
                                style = MaterialTheme.typography.titleLarge.copy(fontSize = if (twoColumns) 24.sp else 20.sp),
                                fontWeight = FontWeight.SemiBold,
                                color = FlareTokens.ClassicVibrantPrimary,
                                textAlign = TextAlign.Center,
                            )
                            Row(
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .clip(CircleShape)
                                    .background(Color.White.copy(alpha = 0.14f))
                                    .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape)
                                    .clickable(role = Role.Button, onClick = onRetry)
                                    .padding(horizontal = 22.dp, vertical = 12.dp)
                                    .then(if (isPrimaryScene) Modifier.testTag("player_lyrics_retry") else Modifier),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Icon(
                                    ClientIcons.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = FlareTokens.ClassicVibrantPrimary,
                                )
                                Text(
                                    stringResource(R.string.ft_retry),
                                    style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                                    fontWeight = FontWeight.SemiBold,
                                    color = FlareTokens.ClassicVibrantPrimary,
                                )
                            }
                        }
                    }
                }
                LyricsContentBucket.READY_LINES -> if (lyricState.lines.isNotEmpty()) {
                    // Keep lyrics scroll gestures self-contained so scrolling lyrics does not pull the sheet.
                    val absorbLyricsOverscroll = remember {
                        object : NestedScrollConnection {
                            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                                Offset(0f, available.y)

                            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
                                Velocity(0f, available.y)
                        }
                    }
                    val lines = lyricState.lines
                    val totalSlots = lines.size
                    val slotKeys = remember(lyricState.songId, lines) {
                        ArrayList<Any>(totalSlots).apply {
                            lines.forEachIndexed { index, line ->
                                add("line:$index:${line.timeSeconds}:${line.text}")
                            }
                        }
                    }
                    val presentations = remember(effectiveActiveIdx, lines.size, userScrolling, hasIntroInterlude) {
                        ArrayList<LyricLinePresentation>(totalSlots).apply {
                            val resolvedActive = if (effectiveActiveIdx < 0 && hasIntroInterlude) 0 else effectiveActiveIdx
                            for (index in lines.indices) {
                                add(
                                    resolveLyricPresentation(
                                        index = index,
                                        activeIndex = resolvedActive,
                                        lineCount = lines.size,
                                        userScrolling = userScrolling,
                                    ),
                                )
                            }
                        }
                    }
                    val pushYPxList = remember(presentations, density) {
                        presentations.map { with(density) { it.verticalOffset.toPx() } }
                    }
                    val topEdgeFadePx = remember(density, lyricScale) {
                        with(density) { (24.dp * lyricScale).toPx() }
                    }
                    val bottomEdgeFadePx = remember(density, lyricScale) {
                        with(density) { (24.dp * lyricScale).toPx() }
                    }
                    val containerHeightState = remember(scene.trackKey) { mutableFloatStateOf(0f) }

                    SubcomposeLayout(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(if (isPrimaryScene) Modifier.testTag("player_lyrics_list") else Modifier)
                            .clipToBounds()
                            .nestedScroll(absorbLyricsOverscroll)
                            .scrollable(
                                state = scrollableState,
                                orientation = Orientation.Vertical,
                                reverseDirection = false,
                                flingBehavior = ScrollableDefaults.flingBehavior(),
                                interactionSource = interactionSource,
                            ),
                    ) { constraints ->
                        // Subscribe to manual drag/fling offset changes inside layout phase.
                        controller.readScrollInvalidation()

                        val viewportWidth = constraints.maxWidth
                        val viewportHeight = constraints.maxHeight
                        val containerHeight = viewportHeight.toFloat()
                        if (containerHeightState.floatValue != containerHeight) {
                            containerHeightState.floatValue = containerHeight
                        }

                        if (
                            sceneTracker.widthPx != 0 &&
                            (sceneTracker.widthPx != viewportWidth || sceneTracker.translation != translationEnabled)
                        ) {
                            controller.invalidateHeights()
                        }

                        val playbackAnchorIdx = if (effectiveActiveIdx >= 0) {
                            effectiveActiveIdx.coerceIn(0, totalSlots - 1)
                        } else {
                            0
                        }
                        val anchorIdx = if (userScrolling && sceneTracker.dragAnchorIdx in 0 until totalSlots) {
                            sceneTracker.dragAnchorIdx
                        } else {
                            playbackAnchorIdx
                        }
                        val itemConstraints = Constraints(
                            minWidth = viewportWidth,
                            maxWidth = viewportWidth,
                            minHeight = 0,
                            maxHeight = Constraints.Infinity,
                        )
                        val overscanPx = max(320f, containerHeight * 0.6f)
                        val measuredPlaceables = HashMap<Int, Placeable>()

                        fun buildItems(): List<LyricsSpringLayoutItem> =
                            ArrayList<LyricsSpringLayoutItem>(totalSlots).apply {
                                for (i in 0 until totalSlots) {
                                    add(
                                        LyricsSpringLayoutItem(
                                            index = i,
                                            height = controller.measuredHeightFor(slotKeys[i]) ?: fallbackHeightPx,
                                            presentation = presentations[i],
                                        ),
                                    )
                                }
                            }

                        fun measureSlot(slotIndex: Int) {
                            if (slotIndex in measuredPlaceables) return
                            val key = slotKeys[slotIndex]
                            val hadCachedHeight = controller.measuredHeightFor(key) != null
                            val measurables = subcompose(key) {
                                val lineIndex = slotIndex
                                val line = lines[lineIndex]
                                val isActive = lineIndex == effectiveActiveIdx
                                val isInterludeCandidate = isActive || (lineIndex == 0 && effectiveActiveIdx <= 0)
                                val interludeWindow by remember(
                                    isInterludeCandidate, lines, effectiveActiveIdx, lineIndex, userScrolling,
                                    lyricState.syncMode, lyricState.interludes,
                                ) {
                                    derivedStateOf {
                                        if (!isInterludeCandidate || userScrolling) {
                                            null
                                        } else {
                                            val sec = livePositionMsState.value / 1000.0
                                            val validTime = if (sec.isFinite() && sec >= 0.0) sec else 0.0
                                            val w = resolveInterludeWindow(
                                                validTime, lines, effectiveActiveIdx, lineIndex,
                                                lyricState.syncMode, lyricState.interludes,
                                            )
                                            val start = w.startSeconds
                                            val end = w.endSeconds
                                            if (w.active && start != null && end != null && validTime >= start && validTime < end) {
                                                w
                                            } else {
                                                null
                                            }
                                        }
                                    }
                                }
                                var lastActiveWindow by remember(key) { mutableStateOf<InterludeWindow?>(null) }
                                val lastInWindowSecRef = remember(key) { DoubleArray(1) }
                                var exitMode by remember(key) { mutableStateOf(InterludeExitMode.NATURAL) }
                                if (interludeWindow != null) {
                                    lastActiveWindow = interludeWindow
                                    lastInWindowSecRef[0] = livePositionMsState.value / 1000.0
                                } else if (lastActiveWindow != null) {
                                    val endSec = lastActiveWindow?.endSeconds
                                    val nowSec = livePositionMsState.value / 1000.0
                                    val natural = !userScrolling &&
                                        playing &&
                                        !buffering &&
                                        isInterludeCandidate &&
                                        pendingSeekTargetIdx == null &&
                                        endSec != null &&
                                        nowSec >= endSec - 0.02 &&
                                        nowSec <= endSec + 1.0
                                    exitMode = if (natural) InterludeExitMode.NATURAL else InterludeExitMode.INTERRUPTED
                                    lastActiveWindow = null
                                }
                                val isInterlude = interludeWindow != null
                                val interludeTransition = updateTransition(
                                    targetState = isInterlude,
                                    label = "interlude_host",
                                )
                                val dotsAlpha by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> tween(durationMillis = 450, easing = InterludeHostEasing)
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> keyframes {
                                                durationMillis = 850
                                                1f at 0
                                                1f at 580
                                                0f at 850 using InterludeExitCollapseEasing
                                            }
                                        }
                                    },
                                    label = "interlude_dots_alpha",
                                ) { active -> if (active) 1f else 0f }
                                val dotsScale by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> keyframes {
                                                durationMillis = 450
                                                0.94f at 0
                                                1f at 450 using InterludeHostEasing
                                            }
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> keyframes {
                                                durationMillis = 850
                                                1f at 0
                                                1.20f at 580 using InterludeExitSwellEasing
                                                0.50f at 850 using InterludeExitCollapseEasing
                                            }
                                        }
                                    },
                                    label = "interlude_dots_scale",
                                ) { active -> if (active) 1f else 0.50f }
                                val lyricRevealProgress by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> tween(durationMillis = 450, easing = InterludeHostEasing)
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> keyframes {
                                                durationMillis = 850
                                                0f at 0
                                                0f at 500
                                                1f at 850 using InterludeHostEasing
                                            }
                                        }
                                    },
                                    label = "interlude_lyric_reveal",
                                ) { active -> if (active) 0f else 1f }
                                var retainedWindow by remember(key) { mutableStateOf<InterludeWindow?>(null) }
                                if (interludeWindow != null) {
                                    retainedWindow = interludeWindow
                                } else if (dotsAlpha <= 0.01f) {
                                    retainedWindow = null
                                }

                                val clickableModifier = if (!isInterlude) {
                                    line.timeSeconds?.let { sec ->
                                        Modifier.clickable {
                                            scrollGeneration++
                                            lastBrowseScrollOffsetPx = controller.currentScrollOffset()
                                            sceneTracker.dragAnchorIdx = -1
                                            if (lineIndex != activeIdx) {
                                                pendingSeekTargetIdx = lineIndex
                                            } else {
                                                pendingSeekTargetIdx = null
                                            }
                                            controller.resetScrollOffset()
                                            userScrolling = false
                                            onSeekTo(((sec * 1000.0).toLong() + previewOffsetMs).coerceAtLeast(0L))
                                        }
                                    } ?: Modifier
                                } else {
                                    Modifier
                                }

                                val edgeFadeBrushCache = remember(key) { LyricsRowEdgeFadeCache() }
                                Box(
                                    Modifier.fillMaxWidth()
                                        .graphicsLayer {
                                            val liveState = controller.visualStateFor(key)
                                            val viewH = containerHeightState.floatValue
                                            val rawH = size.height
                                            val touchesEdge = if (liveState != null && viewH > 0f && rawH > 0f) {
                                                val liveY = liveState.displayY + liveState.displayPushYPx
                                                val scale = liveState.displayScale.coerceAtLeast(0.01f)
                                                val scaledH = rawH * scale
                                                val viewTop = liveY + (rawH - scaledH) * 0.5f
                                                shouldLyricsRowApplyEdgeFade(
                                                    viewTop = viewTop,
                                                    scaledHeight = scaledH,
                                                    containerHeight = viewH,
                                                    topFadePx = topEdgeFadePx,
                                                    bottomFadePx = bottomEdgeFadePx,
                                                    isFocusedActiveLine = isActive && !userScrolling,
                                                )
                                            } else {
                                                false
                                            }
                                            compositingStrategy = if (touchesEdge) {
                                                CompositingStrategy.Offscreen
                                            } else {
                                                CompositingStrategy.Auto
                                            }
                                        }
                                        .drawWithContent {
                                            drawContent()
                                            val liveState = controller.visualStateFor(key) ?: return@drawWithContent
                                            val viewH = containerHeightState.floatValue
                                            val rawH = size.height
                                            if (viewH <= 0f || rawH <= 0f || size.width <= 1f) return@drawWithContent
                                            val liveY = liveState.displayY + liveState.displayPushYPx
                                            val scale = liveState.displayScale.coerceAtLeast(0.01f)
                                            val scaledH = rawH * scale
                                            val viewTop = liveY + (rawH - scaledH) * 0.5f
                                            val brush = edgeFadeBrushCache.resolveBrush(
                                                viewTop = viewTop,
                                                scaledHeight = scaledH,
                                                containerHeight = viewH,
                                                topFadePx = topEdgeFadePx,
                                                bottomFadePx = bottomEdgeFadePx,
                                                isFocusedActiveLine = isActive && !userScrolling,
                                            ) ?: return@drawWithContent
                                            drawRect(
                                                brush = brush,
                                                blendMode = BlendMode.DstIn,
                                            )
                                        }
                                        .padding(start = 4.dp, end = 8.dp)
                                        .then(if (isPrimaryScene) Modifier.testTag("player_lyric_$lineIndex") else Modifier)
                                        .semantics { selected = isActive || (lineIndex == 0 && effectiveActiveIdx < 0 && isInterlude) }
                                        .then(clickableModifier),
                                ) {
                                    Column(
                                        Modifier.fillMaxWidth()
                                            .graphicsLayer {
                                                val reveal = lyricRevealProgress.coerceIn(0f, 1f)
                                                val hidden = 1f - reveal
                                                alpha = reveal
                                                val scale = 1f - 0.03f * hidden
                                                scaleX = scale
                                                scaleY = scale
                                                transformOrigin = TransformOrigin(horizontalPivotX, 0.5f)
                                            }
                                            .padding(vertical = 4.dp),
                                    ) {
                                        val wordSynced = isActive && lyricState.syncMode == "word" && line.words.isNotEmpty()
                                        val primaryColor = if (isActive) FlareTokens.ClassicVibrantPrimary else Color.White
                                        val primaryShadow: Shadow? = if (isActive) {
                                            Shadow(color = Color(0x66000000), offset = Offset(0f, 2f), blurRadius = 10f)
                                        } else {
                                            null
                                        }

                                        if (wordSynced) {
                                            KaraokeLyricText(
                                                line = line,
                                                basePositionMs = shiftedBasePositionMs,
                                                playing = playing && !buffering,
                                                fontSize = primarySize,
                                                lineHeight = primaryLineHeight,
                                                shadow = primaryShadow,
                                                positionMsState = livePositionMsState,
                                            )
                                        } else {
                                            Text(
                                                text = line.text.ifBlank { "…" },
                                                style = MaterialTheme.typography.headlineSmall.copy(
                                                    fontSize = primarySize,
                                                    lineHeight = primaryLineHeight,
                                                    fontWeight = FontWeight.Bold,
                                                    shadow = primaryShadow,
                                                ),
                                                color = primaryColor,
                                            )
                                        }

                                        val translation = if (translationEnabled) line.translation?.trim().orEmpty() else ""
                                        var retainedTranslation by remember(key) { mutableStateOf(translation) }
                                        if (translation.isNotBlank()) {
                                            retainedTranslation = translation
                                        }
                                        AnimatedVisibility(
                                            visible = translation.isNotBlank(),
                                            enter = fadeIn(tween(200, easing = FlareMotion.StandardDecelerate)) +
                                                expandVertically(tween(240, easing = FlareMotion.StandardDecelerate)),
                                            exit = fadeOut(tween(150)) +
                                                shrinkVertically(tween(200, easing = FlareMotion.StandardDecelerate)),
                                            label = "lyric_inline_translation",
                                        ) {
                                            val displayTranslation = translation.ifBlank { retainedTranslation }
                                            if (displayTranslation.isNotBlank()) {
                                                Text(
                                                    text = displayTranslation,
                                                    style = MaterialTheme.typography.titleMedium.copy(
                                                        fontSize = secondarySize,
                                                        lineHeight = secondaryLineHeight,
                                                        fontWeight = FontWeight.Normal,
                                                        shadow = primaryShadow,
                                                    ),
                                                    color = if (isActive) Color(0xCCFFFFFF) else Color(0x8CFFFFFF),
                                                    modifier = Modifier.padding(top = 5.dp),
                                                )
                                            }
                                        }
                                    }

                                    retainedWindow?.let { activeWindow ->
                                        if (isInterlude || dotsAlpha > 0.01f) {
                                            val displayInterlude = remember(activeWindow, isInterlude, exitMode) {
                                                if (isInterlude) {
                                                    InterludeUiState(isInterlude = true, window = activeWindow)
                                                } else if (exitMode == InterludeExitMode.INTERRUPTED) {
                                                    val snapshot = interludeUiFromWindow(lastInWindowSecRef[0], activeWindow)
                                                    snapshot.copy(isInterlude = true, window = activeWindow)
                                                } else {
                                                    InterludeUiState(
                                                        isInterlude = true,
                                                        dotFills = listOf(1f, 1f, 1f),
                                                        dotStates = List(3) { InterludeDotFillState.COMPLETE },
                                                        window = activeWindow,
                                                    )
                                                }
                                            }
                                            Box(
                                                Modifier.matchParentSize()
                                                    .graphicsLayer {
                                                        alpha = dotsAlpha.coerceIn(0f, 1f)
                                                        scaleX = dotsScale
                                                        scaleY = dotsScale
                                                        transformOrigin = TransformOrigin(horizontalPivotX, 0.5f)
                                                    },
                                                contentAlignment = Alignment.CenterStart,
                                            ) {
                                                InterludeDotsRow(
                                                    interludeState = displayInterlude,
                                                    playbackPositionMs = shiftedBasePositionMs,
                                                    active = isInterlude && playing && !buffering,
                                                    lyricScale = lyricScale,
                                                    interactive = isInterlude,
                                                    onSeekTo = onSeekTo,
                                                    positionMsState = livePositionMsState,
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            val placeable = measurables.first().measure(itemConstraints)
                            measuredPlaceables[slotIndex] = placeable
                            val measuredH = placeable.height.toFloat()
                            val prevRecorded = controller.recordMeasuredHeight(key, measuredH)
                            if (userScrolling && !hadCachedHeight && prevRecorded == null && slotIndex < anchorIdx) {
                                controller.compensateOffscreenHeightDelta(measuredH - fallbackHeightPx)
                            }
                        }

                        // Pass 1: estimate visible range and measure those rows + anchor.
                        if (containerHeight > 0f) {
                            val roughItems = buildItems()
                            val roughTargets = solveLyricsSpringLayout(
                                items = roughItems,
                                containerHeight = containerHeight,
                                alignOffset = anchorIdx,
                                scrollOffset = controller.currentScrollOffset(),
                                lineSpacing = lineSpacingPx,
                                staggerEnabled = false,
                            )
                            measureSlot(anchorIdx)
                            for (i in 0 until totalSlots) {
                                val t = roughTargets[i]
                                val bounds = controller.estimateRenderBoundsY(slotKeys[i], t.y, t.height)
                                if (bounds.endInclusive >= -overscanPx && bounds.start <= containerHeight + overscanPx) {
                                    measureSlot(i)
                                }
                            }

                            // Pass 2: if measured heights revealed additional rows inside overscan, measure them too.
                            val refinedItems = buildItems()
                            val refinedTargets = solveLyricsSpringLayout(
                                items = refinedItems,
                                containerHeight = containerHeight,
                                alignOffset = anchorIdx,
                                scrollOffset = controller.currentScrollOffset(),
                                lineSpacing = lineSpacingPx,
                                staggerEnabled = false,
                            )
                            var measuredExtra = false
                            for (i in 0 until totalSlots) {
                                if (i in measuredPlaceables) continue
                                val t = refinedTargets[i]
                                val bounds = controller.estimateRenderBoundsY(slotKeys[i], t.y, t.height)
                                if (bounds.endInclusive >= -overscanPx && bounds.start <= containerHeight + overscanPx) {
                                    measureSlot(i)
                                    measuredExtra = true
                                }
                            }

                            val finalItems = if (measuredExtra) buildItems() else refinedItems
                            val limits = computeLyricsScrollLimits(
                                items = finalItems,
                                containerHeight = containerHeight,
                                alignOffset = anchorIdx,
                                lineSpacing = lineSpacingPx,
                            )
                            controller.updateScrollLimits(limits)

                            val exitingUserScroll = sceneTracker.userScrolling && !userScrolling
                            val scene = when {
                                userScrolling -> LyricsMotionScene.USER_SCROLL
                                sceneTracker.widthPx != 0 && (
                                    sceneTracker.widthPx != viewportWidth ||
                                        sceneTracker.heightPx != viewportHeight ||
                                        sceneTracker.translation != translationEnabled
                                    ) -> LyricsMotionScene.CONTAINER_RESIZE
                                exitingUserScroll -> LyricsMotionScene.RETURN_SCROLL
                                sceneTracker.activeIdx == Int.MIN_VALUE -> LyricsMotionScene.INSTANT
                                sceneTracker.activeIdx != effectiveActiveIdx -> {
                                    val jump = if (
                                        sceneTracker.activeIdx < 0 &&
                                        effectiveActiveIdx in 0..2 &&
                                        (sceneTracker.hadIntro || effectiveActiveIdx <= 1)
                                    ) {
                                        effectiveActiveIdx - sceneTracker.activeIdx
                                    } else if (sceneTracker.activeIdx < 0 || effectiveActiveIdx < 0) {
                                        Int.MAX_VALUE
                                    } else {
                                        kotlin.math.abs(effectiveActiveIdx - sceneTracker.activeIdx)
                                    }
                                    if (jump in 1..4) LyricsMotionScene.LINE_ADVANCE else LyricsMotionScene.INSTANT
                                }
                                else -> LyricsMotionScene.SPRING
                            }

                            val staggerEnabled = scene == LyricsMotionScene.LINE_ADVANCE && animatorsEnabled
                            val finalTargets = solveLyricsSpringLayout(
                                items = finalItems,
                                containerHeight = containerHeight,
                                alignOffset = anchorIdx,
                                scrollOffset = controller.currentScrollOffset(),
                                lineSpacing = lineSpacingPx,
                                staggerEnabled = staggerEnabled,
                            )
                            val returnScrollTweenSpec = if (scene == LyricsMotionScene.RETURN_SCROLL) {
                                val anchorKey = slotKeys[anchorIdx]
                                val anchorTargetY = finalTargets[anchorIdx].y
                                val liveAnchorY = controller.visualStateFor(anchorKey)?.displayY
                                val returnDistance = if (liveAnchorY != null) {
                                    val rowDelta = abs(liveAnchorY - anchorTargetY)
                                    if (pendingSeekTargetIdx == null) maxOf(rowDelta, abs(lastBrowseScrollOffsetPx)) else rowDelta
                                } else {
                                    abs(lastBrowseScrollOffsetPx)
                                }
                                LyricMotionSpecs.returnScrollTween(returnDistance, containerHeight)
                            } else {
                                null
                            }

                            anchorSnapshot.key = slotKeys[anchorIdx]
                            anchorSnapshot.baselineY =
                                containerHeight * LyricMotionSpecs.ALIGN_POSITION - finalItems[anchorIdx].height / 2f
                            anchorSnapshot.slotIdx = anchorIdx

                            sceneTracker.activeIdx = effectiveActiveIdx
                            sceneTracker.hadIntro = hasIntroInterlude
                            sceneTracker.translation = translationEnabled
                            sceneTracker.widthPx = viewportWidth
                            sceneTracker.heightPx = viewportHeight
                            sceneTracker.userScrolling = userScrolling

                            controller.commitTargets(
                                keys = slotKeys,
                                targets = finalTargets,
                                presentations = presentations,
                                pushYPxList = pushYPxList,
                                scene = scene,
                                animatorsEnabled = animatorsEnabled,
                                visibleIndices = measuredPlaceables.keys,
                                returnScrollTweenSpec = returnScrollTweenSpec,
                            )
                        }

                        layout(viewportWidth, viewportHeight) {
                            val rowPivotX = if (layoutDirection == LayoutDirection.Rtl) 1f else 0f
                            measuredPlaceables.forEach { (slotIndex, placeable) ->
                                val key = slotKeys[slotIndex]
                                val rowState = controller.visualStateFor(key)
                                val targetY = (rowState?.displayY ?: 0f) + (rowState?.displayPushYPx ?: 0f)
                                val yInt = targetY.roundToInt()
                                val subPixelY = targetY - yInt
                                placeable.placeRelativeWithLayer(0, yInt) {
                                    val liveState = controller.visualStateFor(key)
                                    if (liveState != null) {
                                        val liveY = liveState.displayY + liveState.displayPushYPx
                                        translationY = liveY - yInt
                                        scaleX = liveState.displayScale
                                        scaleY = liveState.displayScale
                                        alpha = liveState.displayOpacity
                                        transformOrigin = TransformOrigin(rowPivotX, 0.5f)
                                    } else {
                                        translationY = subPixelY
                                    }
                                }
                            }
                        }
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        ClassicLyricsEmptyPlaceholder(twoColumns)
                    }
                }
                LyricsContentBucket.EMPTY -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    ClassicLyricsEmptyPlaceholder(twoColumns)
                }
            }
        }
    }
}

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

private class LyricsRowEdgeFadeCache {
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
    modifier: Modifier = Modifier,
) {
    val fullText = remember(line) {
        if (line.words.isNotEmpty()) line.words.joinToString(separator = "") { it.text } else line.text
    }
    val latestBasePositionMs by rememberUpdatedState(basePositionMs)
    val displayPosMsState = remember(line) { mutableLongStateOf(positionMsState?.value ?: basePositionMs) }
    val endMs = remember(line) {
        ((line.endTimeSeconds ?: line.words.lastOrNull()?.endTimeSeconds ?: 0.0) * 1000.0).toLong() + 300L
    }
    LaunchedEffect(line, playing, positionMsState) {
        var anchorPos = positionMsState?.value ?: latestBasePositionMs
        displayPosMsState.longValue = anchorPos
        if (!playing) {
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
                    if (kotlin.math.abs(external - displayPosMsState.longValue) > 350L) {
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
        val focusChar = computeKaraokeFocusCharOffset(line.words, displayPosMsState.longValue / 1000.0)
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
        val focusChar = computeKaraokeFocusCharOffset(line.words, displayPosMsState.longValue / 1000.0)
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
                            val edgePx = 14.dp.toPx().coerceAtMost(size.width * 0.16f)
                            val edgeFrac = (edgePx / size.width.coerceAtLeast(1f)).coerceIn(0.01f, 0.25f)
                            val currentScroll = scrollOffsetState.floatValue
                            val leftFaded = currentScroll > 1f
                            val rightFaded = currentScroll < maxScrollPx - 1f
                            drawRect(
                                brush = Brush.horizontalGradient(
                                    0f to Color.Black.copy(alpha = if (leftFaded) 0f else 1f),
                                    edgeFrac to Color.Black,
                                    (1f - edgeFrac) to Color.Black,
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

internal fun systemAnimatorsEnabled(context: Context): Boolean =
    if (Build.VERSION.SDK_INT >= 26) {
        ValueAnimator.areAnimatorsEnabled()
    } else {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
    }

private val InterludeHostEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val InterludeDotFillEasing = CubicBezierEasing(0f, 0.5f, 1f, 0.6f)
private val InterludeExitSwellEasing = CubicBezierEasing(0.5f, 0.1f, 0.5f, 1.0f)
private val InterludeExitCollapseEasing = CubicBezierEasing(0.5f, 0f, 1f, 0.2f)

@Composable
private fun InterludeDotsRow(
    interludeState: InterludeUiState,
    playbackPositionMs: Long,
    active: Boolean,
    lyricScale: Float = 1f,
    interactive: Boolean = true,
    onSeekTo: (Long) -> Unit,
    positionMsState: State<Long>? = null,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val window = interludeState.window
    val startMs = remember(window) { ((window.startSeconds ?: 0.0) * 1000.0).toLong() }
    val endMs = remember(window) { ((window.endSeconds ?: 0.0) * 1000.0).toLong() }
    val latestPlaybackPositionMs by rememberUpdatedState(playbackPositionMs)
    val displayPosMsState = remember(window) { mutableLongStateOf(positionMsState?.value ?: playbackPositionMs) }

    LaunchedEffect(window, active, animatorsEnabled, positionMsState) {
        var anchorPos = positionMsState?.value ?: latestPlaybackPositionMs
        displayPosMsState.longValue = anchorPos.coerceAtMost(endMs)
        if (!active || !animatorsEnabled || !window.active) {
            if (window.active) {
                snapshotFlow { positionMsState?.value ?: latestPlaybackPositionMs }.collect { latest ->
                    displayPosMsState.longValue = latest.coerceAtMost(endMs)
                }
            }
            return@LaunchedEffect
        }
        while (isActive) {
            var startWall = SystemClock.uptimeMillis()
            while (isActive && displayPosMsState.longValue < endMs) {
                withFrameNanos {
                    val external = positionMsState?.value ?: latestPlaybackPositionMs
                    if (kotlin.math.abs(external - displayPosMsState.longValue) > 350L) {
                        anchorPos = external
                        startWall = SystemClock.uptimeMillis()
                    }
                    displayPosMsState.longValue = (anchorPos + (SystemClock.uptimeMillis() - startWall)).coerceAtMost(endMs)
                }
            }
            if (!isActive) break
            val rewound = snapshotFlow { positionMsState?.value ?: latestPlaybackPositionMs }.first { it < endMs }
            anchorPos = rewound
            displayPosMsState.longValue = rewound.coerceAtMost(endMs)
        }
    }

    val holdSnapshot = !interactive || (!active && interludeState.dotStates.all { it == InterludeDotFillState.COMPLETE })
    val dotTargetsSec = remember(window, interludeState) {
        interludeUiFromWindow((window.startSeconds ?: 0.0), window).dotTimesSeconds
            ?: interludeState.dotTimesSeconds
    }
    // Only recomposes semantics at the 3 discrete stage boundaries, never per frame.
    val semanticStage by remember(window, holdSnapshot, interludeState) {
        derivedStateOf {
            if (holdSnapshot) {
                interludeState.stage
            } else {
                val computed = interludeUiFromWindow(displayPosMsState.longValue / 1000.0, window)
                if (computed.isInterlude) computed.stage else interludeState.stage
            }
        }
    }

    // Apple-inspired whole-row ~4s breath aligned cleanly before the final stage-3 completion tail.
    val totalWindowMs = remember(window, startMs, endMs) { (endMs - startMs).coerceAtLeast(1L) }
    val breatheSpanMs = remember(totalWindowMs) {
        val tailLeadMs = (InterludeConfig.STAGE_3_LEAD_SECONDS * 1000.0).toLong()
        (totalWindowMs - tailLeadMs).coerceAtLeast(totalWindowMs / 2L).coerceAtLeast(1L)
    }
    val breatheCycles = remember(breatheSpanMs) {
        max(1, (breatheSpanMs / 4000.0).roundToInt())
    }

    val dotSize = 14.dp * lyricScale
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rowPivotX = if (isRtl) 1f else 0f
    val breathAmplitude by animateFloatAsState(
        targetValue = if (active && animatorsEnabled && window.active) 1f else 0f,
        animationSpec = if (animatorsEnabled) tween(220, easing = FlareMotion.StandardDecelerate) else snap(),
        label = "interlude_breath_amplitude",
    )
    val containerLabel = stringResource(R.string.ft_interlude_progress, semanticStage)
    val dotLabel0 = stringResource(R.string.ft_interlude_dot_stage_1)
    val dotLabel1 = stringResource(R.string.ft_interlude_dot_stage_2)
    val dotLabel2 = stringResource(R.string.ft_interlude_dot_stage_3)
    val dotLabels = remember(dotLabel0, dotLabel1, dotLabel2) { listOf(dotLabel0, dotLabel1, dotLabel2) }

    Row(
        Modifier.padding(vertical = 6.dp)
            .graphicsLayer {
                val amp = breathAmplitude
                val rowBreathScale = if (amp > 0.001f && window.active) {
                    val elapsedMs = (displayPosMsState.longValue - startMs).coerceAtLeast(0L)
                    if (elapsedMs < breatheSpanMs) {
                        val cycleMs = breatheSpanMs.toFloat() / breatheCycles
                        val u = ((elapsedMs % cycleMs) / cycleMs).coerceIn(0f, 1f)
                        val swell = sin(PI * u).toFloat().coerceIn(0f, 1f).pow(1.6f)
                        1f + 0.16f * swell * amp
                    } else {
                        1f
                    }
                } else {
                    1f
                }
                scaleX = rowBreathScale
                scaleY = rowBreathScale
                transformOrigin = TransformOrigin(rowPivotX, 0.5f)
            }
            .then(if (interactive) Modifier.testTag("player_interlude_dots") else Modifier)
            .semantics { if (interactive) contentDescription = containerLabel },
        horizontalArrangement = Arrangement.spacedBy(26.dp * lyricScale),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(3) { index ->
            val targetSec = dotTargetsSec?.getOrNull(index)
            val dotCompleted = semanticStage > index

            Box(
                Modifier.size(dotSize),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    Modifier.requiredSize(38.dp)
                        .then(if (interactive) Modifier.testTag("interlude_dot_$index") else Modifier)
                        .drawWithCache {
                            val dotRadiusPx = dotSize.toPx() * 0.5f
                            val borderStrokePx = 1.25.dp.toPx()
                            val borderRadiusPx = (dotRadiusPx - borderStrokePx * 0.5f).coerceAtLeast(0f)
                            val borderStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = borderStrokePx)
                            val maxHaloRadius = dotRadiusPx * 1.58f
                            val dotCenter = Offset(size.width * 0.5f, size.height * 0.5f)
                            val haloBrush = Brush.radialGradient(
                                0f to Color.White,
                                0.52f to Color.White.copy(alpha = 0.35f),
                                1f to Color.Transparent,
                                center = dotCenter,
                                radius = maxHaloRadius,
                            )
                            onDrawBehind {
                                val live = if (holdSnapshot) {
                                    interludeState
                                } else {
                                    val computed = interludeUiFromWindow(displayPosMsState.longValue / 1000.0, window)
                                    if (computed.isInterlude) computed else interludeState
                                }
                                val dotState = live.dotStates.getOrElse(index) { InterludeDotFillState.PENDING }
                                val dotFill = live.dotFills.getOrElse(index) { 0f }.coerceIn(0f, 1f)
                                val easedFill = InterludeDotFillEasing.transform(dotFill)
                                val fillAlpha = when (dotState) {
                                    InterludeDotFillState.PENDING -> 0.06f
                                    InterludeDotFillState.FILLING -> 0.24f + 0.76f * easedFill
                                    InterludeDotFillState.COMPLETE -> 1.0f
                                }
                                val borderAlpha = when (dotState) {
                                    InterludeDotFillState.PENDING -> 0.30f
                                    InterludeDotFillState.FILLING -> 0.50f + 0.46f * easedFill
                                    InterludeDotFillState.COMPLETE -> 0.96f
                                }
                                val glowAlpha = when (dotState) {
                                    InterludeDotFillState.PENDING -> 0f
                                    InterludeDotFillState.FILLING -> 0.26f * easedFill
                                    InterludeDotFillState.COMPLETE -> 0.32f
                                }
                                if (glowAlpha > 0.01f) {
                                    val haloRadius = dotRadiusPx * if (dotState == InterludeDotFillState.COMPLETE) {
                                        1.58f
                                    } else {
                                        1.36f + 0.22f * easedFill
                                    }
                                    drawCircle(
                                        brush = haloBrush,
                                        radius = haloRadius,
                                        alpha = glowAlpha,
                                    )
                                }
                                drawCircle(
                                    color = Color.White.copy(alpha = fillAlpha),
                                    radius = dotRadiusPx,
                                )
                                drawCircle(
                                    color = Color.White.copy(alpha = borderAlpha),
                                    radius = borderRadiusPx,
                                    style = borderStroke,
                                )
                            }
                        }
                        .clip(CircleShape)
                        .clickable(
                            enabled = interactive && targetSec != null,
                            role = Role.Button,
                            onClickLabel = dotLabels[index],
                        ) {
                            targetSec?.let { onSeekTo((it * 1000.0).toLong().coerceAtLeast(0L)) }
                        }
                        .semantics {
                            if (interactive) {
                                contentDescription = dotLabels[index]
                                selected = dotCompleted
                            }
                        },
                )
            }
        }
    }
}

@Composable
private fun ClassicTranslationButton(
    mode: UnifiedTranslationButtonMode,
    translationEnabled: Boolean,
    targetLanguage: String?,
    onToggleDisplay: () -> Unit,
    onRequestOrRetry: () -> Unit,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
) {
    if (mode == UnifiedTranslationButtonMode.HIDDEN) return
    val buttonSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    val displayLocale = ConfigurationCompat.getLocales(LocalConfiguration.current)[0] ?: java.util.Locale.ROOT
    val targetName = remember(targetLanguage, displayLocale) {
        targetLanguage?.replace('_', '-')?.let(java.util.Locale::forLanguageTag)
            ?.takeIf { it.language in java.util.Locale.getISOLanguages() }
            ?.getDisplayName(displayLocale)
            ?.takeIf(String::isNotBlank)
    }
    val description = when (mode) {
        UnifiedTranslationButtonMode.LOADING -> stringResource(R.string.ft_translating_lyrics)
        UnifiedTranslationButtonMode.FAILED_RETRY,
        UnifiedTranslationButtonMode.FAILED_READONLY -> stringResource(R.string.ft_lyric_translation_failed)
        UnifiedTranslationButtonMode.REQUEST -> if (targetName != null) {
            stringResource(R.string.ft_translate_to_language, targetName)
        } else {
            stringResource(R.string.ft_request_translation)
        }
        UnifiedTranslationButtonMode.TOGGLE -> stringResource(R.string.ft_translate_lyrics)
        UnifiedTranslationButtonMode.HIDDEN -> ""
    }
    val breatheWeight by animateFloatAsState(
        targetValue = if (mode == UnifiedTranslationButtonMode.LOADING) 1f else 0f,
        animationSpec = tween(220, easing = FlareMotion.StandardDecelerate),
        label = "translationLoadingBreatheWeight",
    )
    val breatheProgress = if (mode == UnifiedTranslationButtonMode.LOADING || breatheWeight > 0.001f) {
        val transition = rememberInfiniteTransition(label = "translationLoadingBreathe")
        transition.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1150, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "breathePhase",
        ).value
    } else {
        1f
    }
    val iconModifier = if (breatheWeight > 0.001f) {
        Modifier
            .graphicsLayer {
                val w = breatheWeight
                alpha = lerp(1f, 0.36f + 0.58f * breatheProgress, w)
                val s = lerp(1f, 0.94f + 0.06f * breatheProgress, w)
                scaleX = s
                scaleY = s
            }
            .testTag("player_translate_button")
    } else {
        Modifier.testTag("player_translate_button")
    }
    val selected = mode == UnifiedTranslationButtonMode.TOGGLE && translationEnabled
    val clickable = when (mode) {
        UnifiedTranslationButtonMode.LOADING,
        UnifiedTranslationButtonMode.FAILED_READONLY,
        UnifiedTranslationButtonMode.HIDDEN -> false
        UnifiedTranslationButtonMode.FAILED_RETRY,
        UnifiedTranslationButtonMode.REQUEST,
        UnifiedTranslationButtonMode.TOGGLE -> interactionEnabled
    }
    val onClick: () -> Unit = when (mode) {
        UnifiedTranslationButtonMode.TOGGLE -> onToggleDisplay
        UnifiedTranslationButtonMode.FAILED_RETRY,
        UnifiedTranslationButtonMode.REQUEST -> onRequestOrRetry
        UnifiedTranslationButtonMode.LOADING,
        UnifiedTranslationButtonMode.FAILED_READONLY,
        UnifiedTranslationButtonMode.HIDDEN -> ({})
    }

    Box(Modifier.size(buttonSize), contentAlignment = Alignment.Center) {
        ClassicGlyphButton(
            icon = ClientIcons.Translate,
            description = description,
            onClick = onClick,
            interactive = clickable,
            selected = selected,
            iconSize = 22.dp * controlScale,
            buttonSize = buttonSize,
            modifier = iconModifier,
        )
        AnimatedVisibility(
            visible = mode == UnifiedTranslationButtonMode.FAILED_RETRY || mode == UnifiedTranslationButtonMode.FAILED_READONLY,
            enter = fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                scaleIn(tween(200, easing = FlareMotion.StandardDecelerate), initialScale = 0.7f),
            exit = fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.7f),
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 7.dp * controlScale, end = 7.dp * controlScale),
            label = "translate_failed_badge_visibility",
        ) {
            TranslationFailedExclamationBadge(
                badgeSize = 10.dp * controlScale,
                modifier = Modifier.testTag("player_translate_failed_badge"),
            )
        }
    }
}

@Composable
private fun TranslationFailedExclamationBadge(
    badgeSize: Dp = 10.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.size(badgeSize)) {
        val radius = size.minDimension * 0.5f
        val cx = size.width * 0.5f
        drawCircle(
            color = Color.Black.copy(alpha = 0.34f),
            radius = radius,
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.22f),
            radius = radius,
            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 0.7.dp.toPx()),
        )
        val markColor = Color(0xFFFCA5A5).copy(alpha = 0.94f)
        drawLine(
            color = markColor,
            start = Offset(cx, size.height * 0.26f),
            end = Offset(cx, size.height * 0.56f),
            strokeWidth = (size.minDimension * 0.14f).coerceAtLeast(1.2.dp.toPx()),
            cap = StrokeCap.Round,
        )
        drawCircle(
            color = markColor,
            radius = (size.minDimension * 0.085f).coerceAtLeast(0.75.dp.toPx()),
            center = Offset(cx, size.height * 0.75f),
        )
    }
}

@Composable
private fun ClassicLyricsEmptyPlaceholder(twoColumns: Boolean) {
    Text(
        stringResource(R.string.ft_lyrics_unavailable),
        style = MaterialTheme.typography.titleLarge.copy(fontSize = if (twoColumns) 24.sp else 20.sp),
        fontWeight = FontWeight.SemiBold,
        color = FlareTokens.ClassicVibrantPrimary,
        textAlign = TextAlign.Center,
        modifier = Modifier.padding(24.dp),
    )
}

@Composable
private fun ClassicSongMetadataRow(
    song: Song,
    showLyricsButton: Boolean,
    onToggleLyrics: () -> Unit,
    lyricsActive: Boolean = false,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
    trackDirection: Int = 1,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        AnimatedTrackMetadata(
            song = song,
            direction = trackDirection,
            modifier = Modifier.weight(1f).clipToBounds().padding(end = 10.dp * controlScale),
        ) { displaySong ->
            Column(Modifier.fillMaxWidth()) {
                MarqueeFadedText(
                    text = displaySong.title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = 21.sp * controlScale,
                        lineHeight = 27.sp * controlScale,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = FlareTokens.ClassicTitle,
                    iterations = Int.MAX_VALUE,
                )
                val meta = listOf(
                    displaySong.artist.ifBlank { stringResource(R.string.ft_unknown_artist) },
                    displaySong.album,
                ).filter { it.isNotBlank() }.joinToString(" — ")
                MarqueeFadedText(
                    text = meta,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 14.sp * controlScale,
                        lineHeight = 20.sp * controlScale,
                    ),
                    color = FlareTokens.ClassicSubtitle,
                    iterations = Int.MAX_VALUE,
                    modifier = Modifier.padding(top = 3.dp * controlScale),
                )
            }
        }
        if (showLyricsButton) {
            val touchSize = (48.dp * controlScale).coerceAtLeast(48.dp)
            ClassicGlyphButton(
                icon = ClientIcons.Lyrics,
                description = stringResource(R.string.ft_lyrics),
                onClick = onToggleLyrics,
                interactive = interactionEnabled,
                selected = lyricsActive,
                iconSize = 22.dp * controlScale,
                buttonSize = touchSize,
                modifier = Modifier.testTag("player_lyrics_toggle"),
            )
            Spacer(Modifier.width(maxOf(12.dp * controlScale, (touchSize - 24.dp * controlScale) / 2)))
        }
        PlayerMoreMenu(song = song, controlScale = controlScale, interactionEnabled = interactionEnabled)
    }
}

@Composable
private fun ClassicPlayerTransportPanel(
    state: PlaybackSnapshot,
    actions: ClientActions,
    onQueue: () -> Unit,
    compactVertical: Boolean = false,
    controlScale: Float = 1f,
    onTrackDirectionHint: (Int) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val song = state.current ?: return
    val duration = state.durationMs.coerceAtLeast(0)

    Column(modifier) {
        AnimatedVisibility(
            visible = state.failed,
            enter = fadeIn(tween(200, easing = FlareMotion.StandardDecelerate)) +
                expandVertically(tween(220, easing = FlareMotion.StandardDecelerate)),
            exit = fadeOut(tween(150)) + shrinkVertically(tween(180, easing = FlareMotion.StandardDecelerate)),
            label = "playback_error_banner",
        ) {
            Column {
                Text(
                    stringResource(R.string.ft_playback_error),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFFCA5A5),
                    modifier = Modifier.padding(top = 10.dp),
                )
                TextButton(
                    onClick = actions::retryPlayback,
                    colors = ButtonDefaults.textButtonColors(contentColor = FlareTokens.ClassicIconActive),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("playback_retry"),
                ) { Text(stringResource(R.string.ft_retry)) }
            }
        }

        ClassicPlayerTimelineRow(
            songId = song.id,
            positionMs = state.positionMs,
            duration = duration,
            controlScale = controlScale,
            onSeekTo = actions::seekTo,
        )

        if (!compactVertical) {
            Spacer(Modifier.height(6.dp * controlScale))
        }
        ClassicTransportRow(
            state = state,
            actions = actions,
            onQueue = onQueue,
            compact = compactVertical,
            controlScale = controlScale,
            onTrackDirectionHint = onTrackDirectionHint,
        )
    }
}

@Composable
private fun ClassicPlayerTimelineRow(
    songId: String,
    positionMs: Long,
    duration: Long,
    controlScale: Float,
    onSeekTo: (Long) -> Unit,
) {
    var dragging by remember(songId) { mutableStateOf<Float?>(null) }
    var pendingSeekMs by remember(songId) { mutableStateOf<Long?>(null) }
    var pendingSeekOriginMs by remember(songId) { mutableLongStateOf(0L) }
    var pendingSeekNonce by remember(songId) { mutableIntStateOf(0) }
    val livePositionMsState = rememberPlaybackPositionMsState(positionMs)
    LaunchedEffect(duration) {
        if (duration <= 0) {
            dragging = null
            pendingSeekMs = null
        }
    }
    LaunchedEffect(pendingSeekMs, pendingSeekNonce) {
        val target = pendingSeekMs ?: return@LaunchedEffect
        val origin = pendingSeekOriginMs
        val delta = abs(origin - target)
        val shortSeek = delta <= 750L
        val shortTolerance = minOf(180L, (delta / 2L).coerceAtLeast(60L))
        withTimeoutOrNull(if (shortSeek) 650L else 1200L) {
            snapshotFlow { livePositionMsState.value }.first { live ->
                if (shortSeek) {
                    live != origin && abs(live - target) <= shortTolerance
                } else {
                    abs(live - target) <= 750L
                }
            }
        }
        if (pendingSeekMs == target) {
            pendingSeekMs = null
        }
    }
    val displaySec by remember(songId, duration, livePositionMsState) {
        derivedStateOf {
            val pos = (dragging?.toLong() ?: pendingSeekMs ?: livePositionMsState.value).coerceIn(0, duration)
            pos / 1000L
        }
    }
    val valueProvider = remember(songId, duration, livePositionMsState) {
        { (dragging?.toLong() ?: pendingSeekMs ?: livePositionMsState.value).coerceIn(0, duration).toFloat() }
    }
    // Inline left-time / streamlined dotless track / right-time matching web classic-controls__timeline
    val timeStyle = MaterialTheme.typography.labelMedium.copy(
        fontSize = 12.sp * controlScale,
        lineHeight = 16.sp * controlScale,
        fontFeatureSettings = "tnum",
    )
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp * controlScale),
    ) {
        Text(playerTime(displaySec * 1000L), style = timeStyle, color = FlareTokens.ClassicTime)
        StreamlinedTrackBar(
            valueProvider = valueProvider,
            range = 0f..duration.coerceAtLeast(1).toFloat(),
            enabled = duration > 0,
            description = stringResource(R.string.ft_seek_position),
            onChange = { dragging = it },
            onFinished = { target ->
                val clamped = target.toLong().coerceIn(0, duration)
                pendingSeekOriginMs = livePositionMsState.value
                pendingSeekMs = clamped
                pendingSeekNonce++
                dragging = null
                onSeekTo(clamped)
            },
            onCancel = { dragging = null },
            controlScale = controlScale,
            modifier = Modifier.weight(1f).testTag("player_seek"),
        )
        Text(playerTime(duration), style = timeStyle, color = FlareTokens.ClassicTime)
    }
}

@Composable
private fun ClassicPlayerControls(
    state: PlaybackSnapshot,
    actions: ClientActions,
    onQueue: () -> Unit,
    showLyricsButton: Boolean,
    onToggleLyrics: () -> Unit,
    hideMetadata: Boolean,
    modifier: Modifier = Modifier,
    lyricsActive: Boolean = false,
    compactVertical: Boolean = false,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
    trackDirection: Int = 1,
    onTrackDirectionHint: (Int) -> Unit = {},
) {
    val song = state.current ?: return
    Column(modifier) {
        if (!hideMetadata) {
            ClassicSongMetadataRow(
                song = song,
                showLyricsButton = showLyricsButton,
                onToggleLyrics = onToggleLyrics,
                lyricsActive = lyricsActive,
                controlScale = controlScale,
                interactionEnabled = interactionEnabled,
                trackDirection = trackDirection,
            )
            Spacer(Modifier.height(10.dp * controlScale))
        }
        ClassicPlayerTransportPanel(
            state = state,
            actions = actions,
            onQueue = onQueue,
            compactVertical = compactVertical,
            controlScale = controlScale,
            onTrackDirectionHint = onTrackDirectionHint,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private enum class ClassicPlaybackMode { SEQUENCE, LOOP, SINGLE, RANDOM }

private fun currentPlaybackMode(state: PlaybackSnapshot): ClassicPlaybackMode = when {
    state.shuffle -> ClassicPlaybackMode.RANDOM
    state.repeatMode == 2 -> ClassicPlaybackMode.LOOP
    state.repeatMode == 1 -> ClassicPlaybackMode.SINGLE
    else -> ClassicPlaybackMode.SEQUENCE
}

private fun nextPlaybackMode(mode: ClassicPlaybackMode): ClassicPlaybackMode = when (mode) {
    ClassicPlaybackMode.SEQUENCE -> ClassicPlaybackMode.LOOP
    ClassicPlaybackMode.LOOP -> ClassicPlaybackMode.SINGLE
    ClassicPlaybackMode.SINGLE -> ClassicPlaybackMode.RANDOM
    ClassicPlaybackMode.RANDOM -> ClassicPlaybackMode.SEQUENCE
}

private fun playbackModeLabelRes(mode: ClassicPlaybackMode): Int = when (mode) {
    ClassicPlaybackMode.SEQUENCE -> R.string.ft_mode_sequence
    ClassicPlaybackMode.LOOP -> R.string.ft_repeat_all
    ClassicPlaybackMode.SINGLE -> R.string.ft_repeat_one
    ClassicPlaybackMode.RANDOM -> R.string.ft_shuffle_on
}

private fun advancePlaybackMode(state: PlaybackSnapshot, actions: ClientActions): ClassicPlaybackMode {
    val next = nextPlaybackMode(currentPlaybackMode(state))
    val (targetShuffle, targetRepeat) = when (next) {
        ClassicPlaybackMode.SEQUENCE -> false to 0
        ClassicPlaybackMode.LOOP -> false to 2
        ClassicPlaybackMode.SINGLE -> false to 1
        ClassicPlaybackMode.RANDOM -> true to 0
    }
    actions.setPlaybackMode(
        shuffle = targetShuffle,
        repeatMode = targetRepeat,
        currentShuffle = state.shuffle,
        currentRepeatMode = state.repeatMode,
    )
    return next
}

@Composable
private fun ClassicTransportRow(
    state: PlaybackSnapshot,
    actions: ClientActions,
    onQueue: () -> Unit,
    compact: Boolean = false,
    controlScale: Float = 1f,
    onTrackDirectionHint: (Int) -> Unit = {},
) {
    val haptic = LocalHapticFeedback.current
    val listeningInteractions = LocalListeningInteractions.current
    val playing = state.playing || state.buffering
    val playState = stringResource(
        when {
            state.buffering -> R.string.ft_buffering
            state.playing -> R.string.ft_playing
            else -> R.string.ft_paused
        },
    )
    val mode = currentPlaybackMode(state)
    val nextMode = nextPlaybackMode(mode)
    val modeDescription = stringResource(playbackModeLabelRes(mode))
    val nextModeDescription = stringResource(playbackModeLabelRes(nextMode))

    val rowHeight = if (compact) ClassicCompactTransportHeight else ClassicTransportHeight * controlScale
    val playButtonSize = if (compact) 56.dp else (64.dp * controlScale).coerceAtLeast(56.dp)
    val playIconSize = if (compact) 32.dp else 38.dp * controlScale
    val skipButtonSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    val skipIconSize = if (compact) 28.dp else 30.dp * controlScale
    val edgeSlotWidth = 24.dp * controlScale
    val edgeTouchSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    val sideIconSize = 24.dp * controlScale

    Row(
        Modifier.fillMaxWidth().heightIn(min = rowHeight),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val modeActive = mode != ClassicPlaybackMode.SEQUENCE
        val modeTint by animateColorAsState(
            targetValue = if (modeActive) FlareTokens.ClassicIconActive else FlareTokens.ClassicIcon,
            animationSpec = tween(180, easing = FlareMotion.StandardDecelerate),
            label = "player_mode_tint",
        )
        val modeDotProgress by animateFloatAsState(
            targetValue = if (modeActive) 1f else 0f,
            animationSpec = spring(dampingRatio = 0.75f, stiffness = 460f),
            label = "player_mode_dot",
        )
        EdgeSlotIconButton(
            slotWidth = edgeSlotWidth,
            slotHeight = edgeTouchSize,
            touchSize = edgeTouchSize,
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                advancePlaybackMode(state, actions)
                listeningInteractions?.feedback?.invoke(nextModeDescription)
            },
            contentDescription = modeDescription,
            selected = modeActive,
            modifier = Modifier.testTag("player_mode")
                .semantics {
                    stateDescription = modeDescription
                    contentDescription = modeDescription
                },
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                AnimatedContent(
                    targetState = mode,
                    transitionSpec = {
                        (scaleIn(spring(dampingRatio = 0.74f, stiffness = 500f), initialScale = 0.76f) +
                            fadeIn(tween(150))) togetherWith
                            (scaleOut(tween(120), targetScale = 0.82f) + fadeOut(tween(120)))
                    },
                    label = "player_mode_icon",
                ) { currentMode ->
                    val icon = when (currentMode) {
                        ClassicPlaybackMode.SEQUENCE -> ClientIcons.Sequence
                        ClassicPlaybackMode.LOOP -> ClientIcons.Repeat
                        ClassicPlaybackMode.SINGLE -> ClientIcons.RepeatOne
                        ClassicPlaybackMode.RANDOM -> ClientIcons.Shuffle
                    }
                    Icon(icon, null, Modifier.size(sideIconSize), tint = modeTint)
                }
                if (modeDotProgress > 0.01f) {
                    Box(
                        Modifier.align(Alignment.BottomCenter)
                            .padding(bottom = 6.dp)
                            .graphicsLayer {
                                alpha = modeDotProgress
                                scaleX = modeDotProgress
                                scaleY = modeDotProgress
                            }
                            .size(4.dp)
                            .background(FlareTokens.ClassicIconActive, CircleShape),
                    )
                }
            }
        }
        val livePositionMsState = rememberPlaybackPositionMsState(state.positionMs)
        val pastRestartThreshold by remember(livePositionMsState) {
            derivedStateOf { livePositionMsState.value > 3000L }
        }
        ClassicGlyphButton(
            icon = ClientIcons.Previous,
            description = stringResource(R.string.ft_previous),
            onClick = {
                onTrackDirectionHint(-1)
                actions.previous()
            },
            enabled = state.currentIndex > 0 || pastRestartThreshold ||
                state.repeatMode == 2 || (state.shuffle && state.queue.size > 1),
            iconSize = skipIconSize,
            buttonSize = skipButtonSize,
            modifier = Modifier.testTag("player_previous"),
        )
        // Web classic player: pure solid rounded play/pause glyph without heavy circular background
        val playInteraction = remember { MutableInteractionSource() }
        val activePlayGlyphSize by animateDpAsState(
            targetValue = if (state.buffering) (28.dp * controlScale) else playIconSize,
            animationSpec = tween(180, easing = FlareMotion.StandardDecelerate),
            label = "player_play_glyph_size",
        )
        IconButton(
            onClick = actions::togglePlay,
            interactionSource = playInteraction,
            modifier = Modifier
                .size(playButtonSize)
                .flarePressScale(interactionSource = playInteraction, pressedScale = 0.90f)
                .testTag("player_play")
                .semantics { stateDescription = playState },
        ) {
            Box(contentAlignment = Alignment.Center) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = state.buffering,
                    enter = fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                        scaleIn(tween(200, easing = FlareMotion.StandardDecelerate), initialScale = 0.84f),
                    exit = fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.88f),
                    label = "player_buffering_ring",
                ) {
                    CircularProgressIndicator(
                        Modifier.size(44.dp * controlScale),
                        strokeWidth = 2.dp,
                        color = Color.White.copy(alpha = 0.45f),
                    )
                }
                AnimatedContent(
                    targetState = playing,
                    transitionSpec = {
                        (scaleIn(tween(180, easing = FlareMotion.StandardDecelerate), initialScale = 0.80f) +
                            fadeIn(tween(160))) togetherWith
                            (scaleOut(tween(130), targetScale = 0.82f) + fadeOut(tween(120)))
                    },
                    label = "player_play_pause_glyph",
                ) { isPlaying ->
                    Icon(
                        if (isPlaying) ClientIcons.Pause else ClientIcons.Play,
                        stringResource(if (isPlaying) R.string.ft_pause else R.string.ft_play),
                        modifier = Modifier.size(activePlayGlyphSize),
                        tint = FlareTokens.ClassicPlayGlyph,
                    )
                }
            }
        }
        ClassicGlyphButton(
            icon = ClientIcons.Next,
            description = stringResource(R.string.ft_next),
            onClick = {
                onTrackDirectionHint(1)
                actions.next()
            },
            enabled = state.currentIndex < state.queue.lastIndex || state.repeatMode == 2 ||
                (state.shuffle && state.queue.size > 1),
            iconSize = skipIconSize,
            buttonSize = skipButtonSize,
            modifier = Modifier.testTag("player_next"),
        )
        EdgeSlotIconButton(
            slotWidth = edgeSlotWidth,
            slotHeight = edgeTouchSize,
            touchSize = edgeTouchSize,
            onClick = onQueue,
            contentDescription = stringResource(R.string.ft_queue),
            modifier = Modifier.testTag("open_queue"),
        ) {
            Icon(
                ClientIcons.Queue, stringResource(R.string.ft_queue),
                Modifier.size(sideIconSize), tint = FlareTokens.ClassicIcon,
            )
        }
    }
}

@Composable
private fun PlayerMoreMenu(
    song: Song,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
) {
    val listeningInteractions = LocalListeningInteractions.current
    val touchSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    EdgeSlotIconButton(
        slotWidth = 24.dp * controlScale,
        slotHeight = touchSize,
        touchSize = touchSize,
        enabled = interactionEnabled && listeningInteractions != null,
        onClick = { listeningInteractions?.songInContext?.invoke(song, SongMenuSource.Player) },
        contentDescription = stringResource(R.string.ft_listening_song_actions),
        modifier = Modifier.testTag("player_more"),
    ) {
        Icon(
            ClientIcons.More,
            stringResource(R.string.ft_listening_song_actions),
            modifier = Modifier.size(24.dp * controlScale),
            tint = FlareTokens.ClassicIcon,
        )
    }
}

/**
 * Keeps a 48dp circular touch target while aligning the visible icon slot flush with outer column edges.
 */
@Composable
private fun EdgeSlotIconButton(
    slotWidth: Dp,
    slotHeight: Dp,
    touchSize: Dp,
    onClick: () -> Unit,
    contentDescription: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    content: @Composable BoxScope.() -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier.size(width = slotWidth, height = slotHeight),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = modifier
                .requiredSize(touchSize)
                .flarePressScale(enabled = enabled, pressedScale = 0.92f, interactionSource = interactionSource)
                .clip(CircleShape)
                .clickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.foundation.LocalIndication.current,
                    enabled = enabled,
                    role = Role.Button,
                    onClickLabel = contentDescription,
                    onClick = onClick,
                )
                .semantics {
                    this.selected = selected
                },
            contentAlignment = Alignment.Center,
            content = content,
        )
    }
}

@Composable
private fun ClassicGlyphButton(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactive: Boolean = true,
    selected: Boolean = false,
    iconSize: Dp = 22.dp,
    buttonSize: Dp = 48.dp,
) {
    val contentTint by animateColorAsState(
        targetValue = when {
            !enabled -> Color.White.copy(alpha = 0.25f)
            selected -> FlareTokens.ClassicIconActive
            else -> FlareTokens.ClassicIcon
        },
        animationSpec = tween(180, easing = FlareMotion.StandardDecelerate),
        label = "classic_glyph_tint",
    )
    val selectedDotProgress by animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = 460f),
        label = "classic_glyph_dot",
    )
    if (!interactive) {
        Box(
            modifier = modifier.size(buttonSize).semantics { this.selected = selected },
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, description, Modifier.size(iconSize), tint = contentTint)
            if (selectedDotProgress > 0.01f) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp)
                        .graphicsLayer {
                            alpha = selectedDotProgress
                            scaleX = selectedDotProgress
                            scaleY = selectedDotProgress
                        }
                        .size(4.dp).background(FlareTokens.ClassicIconActive, CircleShape),
                )
            }
        }
        return
    }
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = onClick,
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(buttonSize)
            .flarePressScale(enabled = enabled, pressedScale = 0.92f, interactionSource = interactionSource)
            .semantics { this.selected = selected },
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = contentTint,
            disabledContentColor = Color.White.copy(alpha = 0.25f),
        ),
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(iconSize))
            if (selectedDotProgress > 0.01f) {
                Box(
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 7.dp)
                        .graphicsLayer {
                            alpha = selectedDotProgress
                            scaleX = selectedDotProgress
                            scaleY = selectedDotProgress
                        }
                        .size(4.dp).background(FlareTokens.ClassicIconActive, CircleShape),
                )
            }
        }
    }
}

/**
 * Streamlined dotless track bar modeled after Apple Music classic controls:
 * 6dp resting height -> 9dp immediately on touch-down & while scrubbing (proportionally scaled),
 * 48dp touch height, full semantics SetProgress support.
 */
@Composable
private fun StreamlinedTrackBar(
    valueProvider: () -> Float,
    range: ClosedFloatingPointRange<Float>,
    enabled: Boolean,
    description: String,
    onChange: (Float) -> Unit,
    onFinished: (Float) -> Unit,
    onCancel: () -> Unit = {},
    modifier: Modifier = Modifier,
    controlScale: Float = 1f,
) {
    val span = (range.endInclusive - range.start).coerceAtLeast(1e-4f)
    var trackWidthPx by remember { mutableFloatStateOf(1f) }
    var activePress by remember { mutableStateOf(false) }
    val haptic = LocalHapticFeedback.current
    val restingHeight = 6.dp * controlScale
    val dragHeight = 9.dp * controlScale
    val trackHeight by animateDpAsState(
        targetValue = if (activePress) dragHeight else restingHeight,
        animationSpec = tween(150, easing = FlareMotion.StandardDecelerate),
        label = "track_height",
    )
    val latestRange by rememberUpdatedState(range)
    val latestOnChange by rememberUpdatedState(onChange)
    val latestOnFinished by rememberUpdatedState(onFinished)
    val latestOnCancel by rememberUpdatedState(onCancel)

    fun valueForOffset(x: Float): Float {
        val currentRange = latestRange
        val currentSpan = (currentRange.endInclusive - currentRange.start).coerceAtLeast(1e-4f)
        val ratio = (x / trackWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        return currentRange.start + ratio * currentSpan
    }

    Box(
        modifier
            .heightIn(min = 48.dp)
            .onSizeChanged { trackWidthPx = it.width.toFloat().coerceAtLeast(1f) }
            .semantics {
                contentDescription = description
                setProgress { target ->
                    if (!enabled) return@setProgress false
                    val next = target.coerceIn(range.start, range.endInclusive)
                    onChange(next)
                    onFinished(next)
                    true
                }
            }
            .then(
                if (enabled) {
                    Modifier.pointerInput(Unit) {
                        val touchSlop = viewConfiguration.touchSlop
                        awaitEachGesture {
                            val down = awaitFirstDown(requireUnconsumed = false)
                            val startPos = down.position
                            var dragging = false
                            var finished = false
                            var lastValue = valueForOffset(startPos.x)
                            activePress = true
                            try {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Main)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) {
                                        activePress = false
                                        finished = true
                                        if (dragging) {
                                            change.consume()
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            latestOnFinished(lastValue)
                                        } else if (!change.isConsumed) {
                                            change.consume()
                                            val tapValue = valueForOffset(change.position.x)
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            latestOnChange(tapValue)
                                            latestOnFinished(tapValue)
                                        }
                                        break
                                    }
                                    val totalDx = change.position.x - startPos.x
                                    val totalDy = change.position.y - startPos.y
                                    if (!dragging) {
                                        if (hypot(totalDx, totalDy) > touchSlop) {
                                            if (abs(totalDx) >= abs(totalDy)) {
                                                dragging = true
                                                change.consume()
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                lastValue = valueForOffset(change.position.x)
                                                latestOnChange(lastValue)
                                            } else {
                                                activePress = false
                                                break
                                            }
                                        }
                                    } else {
                                        change.consume()
                                        lastValue = valueForOffset(change.position.x)
                                        latestOnChange(lastValue)
                                    }
                                }
                            } finally {
                                activePress = false
                                if (dragging && !finished) {
                                    latestOnCancel()
                                }
                            }
                        }
                    }
                } else Modifier,
            ),
        contentAlignment = Alignment.Center,
    ) {
        val activeColor = if (enabled) FlareTokens.ClassicTrackActive else FlareTokens.ClassicTrackActive.copy(alpha = 0.35f)
        Box(
            Modifier.fillMaxWidth().height(trackHeight).drawBehind {
                val clamped = valueProvider().coerceIn(range.start, range.endInclusive)
                val fraction = ((clamped - range.start) / span).coerceIn(0f, 1f)
                val radius = size.height / 2f
                val corner = CornerRadius(radius, radius)
                drawRoundRect(
                    color = FlareTokens.ClassicTrackInactive,
                    cornerRadius = corner,
                )
                if (fraction > 0f) {
                    drawRoundRect(
                        color = activeColor,
                        size = Size(size.width * fraction, size.height),
                        cornerRadius = corner,
                    )
                }
            },
        )
    }
}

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
        val domR = (if (bestR >= 0f) bestR else avgR).roundToInt().coerceIn(0, 255)
        val domG = (if (bestG >= 0f) bestG else avgG).roundToInt().coerceIn(0, 255)
        val domB = (if (bestB >= 0f) bestB else avgB).roundToInt().coerceIn(0, 255)
        val secR = (avgR * 1.18f).roundToInt().coerceIn(0, 255)
        val secG = (avgG * 1.18f).roundToInt().coerceIn(0, 255)
        val secB = (avgB * 1.18f).roundToInt().coerceIn(0, 255)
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
        val blurredCover = stackBlurScaledCover(bitmap, targetSize = targetSize, radius = 14)
        val composite = Bitmap.createBitmap(targetSize, targetSize, Bitmap.Config.ARGB_8888)
        val canvas = android.graphics.Canvas(composite)
        val sizeF = targetSize.toFloat()

        // Bake the multi-layer backdrop (base, palette sweep, saturated 1.18x blurred cover,
        // readability scrim, and vertical vignette) once on Dispatchers.Default so runtime renders 1 layer.
        canvas.drawColor(FlareTokens.ClassicFallbackBase.toArgb())
        val basePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f,
                0f,
                sizeF,
                sizeF,
                intArrayOf(
                    palette.dominant.copy(alpha = 0.85f).toArgb(),
                    palette.secondary.copy(alpha = 0.65f).toArgb(),
                    palette.deep.toArgb(),
                ),
                floatArrayOf(0f, 0.5f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, sizeF, sizeF, basePaint)

        val satMatrix = android.graphics.ColorMatrix().apply { setSaturation(2.0f) }
        val coverPaint = android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG).apply {
            alpha = (0.66f * 255f).roundToInt()
            colorFilter = android.graphics.ColorMatrixColorFilter(satMatrix)
        }
        canvas.save()
        canvas.scale(1.18f, 1.18f, sizeF * 0.5f, sizeF * 0.5f)
        canvas.drawBitmap(blurredCover, 0f, 0f, coverPaint)
        canvas.restore()
        blurredCover.recycle()

        canvas.drawColor(FlareTokens.ClassicLegibilityScrim.copy(alpha = 0.42f).toArgb())
        val vignettePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(
                0f,
                0f,
                0f,
                sizeF,
                intArrayOf(
                    palette.deep.copy(alpha = 0.34f).toArgb(),
                    android.graphics.Color.argb((0.28f * 255f).roundToInt(), 0, 0, 0),
                    palette.deep.copy(alpha = 0.72f).toArgb(),
                ),
                floatArrayOf(0f, 0.45f, 1f),
                android.graphics.Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, sizeF, sizeF, vignettePaint)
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
private fun ClassicPlayerBackdrop(song: Song, imageLoader: ImageLoader?, atmospheric: Boolean) {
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
    Box(Modifier.fillMaxSize().clipToBounds().background(base)) {
        Crossfade(
            targetState = rendered,
            animationSpec = if (animatorsEnabled) tween(600, easing = FlareMotion.StandardDecelerate) else snap(),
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
                    modifier = Modifier.fillMaxSize(),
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

@Composable
private fun MiniPlayerTransitionStrip(
    song: Song,
    state: PlaybackSnapshot,
    lyricState: LyricState,
    translationEnabled: Boolean,
    transitionRegistry: PlayerTransitionRegistry?,
    expandProgress: () -> Float,
) {
    val density = LocalDensity.current
    val dark = isFlareDarkTheme()
    val barBounds = transitionRegistry?.miniBarBounds
    val barHeightDp = with(density) {
        (barBounds?.height ?: FlareTokens.CompactMiniPlayerHeight.toPx())
            .coerceAtLeast(48.dp.toPx())
            .toDp()
    }
    val lyricTarget = resolveMiniPlayerLyricTarget(
        song = song,
        buffering = state.buffering,
        lyricState = lyricState,
        translationEnabled = translationEnabled,
    )
    val startGapDp = 44.dp + 10.dp
    val playTouchSize = 48.dp

    Box(
        Modifier
            .fillMaxWidth()
            .height(barHeightDp)
            .clipToBounds()
            .testTag("player_mini_transition_strip"),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Spacer(Modifier.width(startGapDp))
            MiniPlayerLyricSlotContent(
                lineSlot = lyricTarget,
                positionMs = state.positionMs,
                playing = state.playing,
                buffering = state.buffering,
                miniPlayerActive = { false },
                wideStyle = false,
                dark = dark,
                modifier = Modifier
                    .weight(1f)
                    .graphicsLayer {
                        val p = expandProgress().coerceIn(0f, 1f)
                        val fadeP = ((p - 0.08f) / 0.24f).coerceIn(0f, 1f)
                        alpha = 1f - fadeP
                        translationY = 22.dp.toPx() * fadeP
                    },
            )
            Box(
                Modifier
                    .size(playTouchSize)
                    .graphicsLayer {
                        val p = expandProgress().coerceIn(0f, 1f)
                        val fadeP = ((p - 0.08f) / 0.24f).coerceIn(0f, 1f)
                        alpha = 1f - fadeP
                        translationY = 22.dp.toPx() * fadeP
                    },
                contentAlignment = Alignment.Center,
            ) {
                if (state.buffering) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(22.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                    )
                } else {
                    Icon(
                        imageVector = if (state.playing) ClientIcons.Pause else ClientIcons.Play,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
        MiniPlayerProgressBar(
            fallbackPositionMs = state.positionMs,
            durationMs = state.durationMs,
            trackColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
            fillColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.58f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.dp)
                .graphicsLayer {
                    val p = expandProgress().coerceIn(0f, 1f)
                    alpha = 1f - ((p - 0.08f) / 0.20f).coerceIn(0f, 1f)
                },
        )
    }
}

private fun playerTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    return "${minutes}:${(seconds % 60).toString().padStart(2, '0')}"
}
