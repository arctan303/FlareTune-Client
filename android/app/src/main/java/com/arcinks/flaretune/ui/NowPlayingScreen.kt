package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareBackdropBand
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.LocalFlareBackdropState
import com.arcinks.flaretune.ui.theme.flareBackdropSource
import com.arcinks.flaretune.ui.theme.rememberFlareBackdropState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlin.math.pow
import kotlin.math.roundToInt

private enum class ClassicMobilePane { SONG, LYRICS }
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
        val lyricScale = (1f + (rawLyricScale - 1f) * fontHeadroom).coerceAtMost(1.25f)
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
        (1f + (dampedFactor - 1f) * fontHeadroom).coerceAtMost(1.25f)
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
    onSavedLyricWorkbench: () -> Unit = {},
    showLyricInterludes: Boolean = true,
    onExitLandscape: (() -> Unit)? = null,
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
    val isSheetSettled by remember(unifiedMode, sheetVisible, expandProgress) {
        derivedStateOf { !unifiedMode || (sheetVisible && expandProgress() >= 0.99f) }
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
    val lyricsRevealModifier = Modifier.playerContentReveal(expandProgress, isWideMode = isWideTransition, modulateAlpha = true)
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

    val lyricToolActive = lyricTimelineActive || lyricWorkbenchActive
    var lyricToolRetained by remember { mutableStateOf(lyricToolActive) }
    LaunchedEffect(lyricToolActive) {
        if (lyricToolActive) {
            lyricToolRetained = true
        } else {
            delay(260L)
            lyricToolRetained = false
        }
    }
    val playerToolBackdropEnabled = lyricToolActive || lyricToolRetained
    val playerToolBackdrop = rememberFlareBackdropState(dark = true)
    val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val layoutDirection = LocalLayoutDirection.current
    Box(
        modifier.fillMaxSize()
            .onSizeChanged { containerHeightPx = it.height.toFloat() }
            .then(if (unifiedMode) Modifier else Modifier.graphicsLayer { translationY = dismissDragY.value })
            .then(if (isMotionActive) Modifier.testTag("full_player") else Modifier),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val insetPadding = safeInsets.asPaddingValues()
            val screenMaxWidth = (maxWidth - insetPadding.calculateStartPadding(layoutDirection) - insetPadding.calculateEndPadding(layoutDirection))
                .coerceAtLeast(0.dp)
            val screenMaxHeight = (maxHeight - insetPadding.calculateTopPadding() - insetPadding.calculateBottomPadding())
                .coerceAtLeast(0.dp)
            val shortSide = minOf(maxWidth, maxHeight)
            val isPhoneLandscape = shortSide < 600.dp && maxWidth > maxHeight
            val twoColumns = !isPhoneLandscape && (screenMaxWidth >= 1000.dp || (screenMaxWidth >= 600.dp && screenMaxWidth > screenMaxHeight * 1.1f))
            val toolBandHeight = (maxHeight * 0.56f).coerceAtLeast(360.dp)
            val toolBackdropSourceModifier = Modifier.fillMaxSize().flareBackdropSource(
                state = playerToolBackdrop,
                bandHeight = toolBandHeight,
                band = FlareBackdropBand.BOTTOM,
                enabled = playerToolBackdropEnabled,
                freeze = { !isSheetSettled },
            )
            LaunchedEffect(lyricTimelineActive, twoColumns, isPhoneLandscape) {
                if (lyricTimelineActive && !twoColumns && !isPhoneLandscape) {
                    setMobilePane(ClassicMobilePane.LYRICS)
                }
            }
            val bodyHeight = (screenMaxHeight - ClassicDragHeaderHeight).coerceAtLeast(0.dp)
            val metrics = resolveClassicPlayerMetrics(
                screenMaxWidth = screenMaxWidth,
                screenMaxHeight = screenMaxHeight,
                bodyHeight = bodyHeight,
                twoColumns = twoColumns,
                fontScale = density.fontScale,
            )

            val mainPlayerColumn: @Composable () -> Unit = {
            Column(
                Modifier.fillMaxSize()
                    .windowInsetsPadding(safeInsets)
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
                                    showLyricInterludes = showLyricInterludes,
                                    lyricState = effectiveLyricState,
                                    translationEnabled = effectiveTranslationEnabled,
                                    translationNotice = effectiveTranslationNotice,
                                    playbackPositionMs = state.positionMs,
                                    playing = state.playing && isSheetSettled,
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
                                    val paneContext = LocalContext.current
                                    val paneAnimatorsEnabled = remember(paneContext) { systemAnimatorsEnabled(paneContext) }
                                    AnimatedContent(
                                        targetState = mobilePane,
                                        transitionSpec = {
                                            if (!paneAnimatorsEnabled) {
                                                (fadeIn(snap()) togetherWith fadeOut(snap()))
                                                    .using(SizeTransform(clip = false))
                                            } else {
                                                (fadeIn(tween(240, easing = FlareMotion.StandardDecelerate)) togetherWith
                                                    fadeOut(tween(180, easing = FlareMotion.StandardDecelerate)))
                                                    .using(SizeTransform(clip = false))
                                            }
                                        },
                                        label = "classic_mobile_pane",
                                    ) { pane ->
                                        val sharedScope = this@SharedTransitionLayout
                                        val animatedScope = this@AnimatedContent
                                        if (pane == ClassicMobilePane.LYRICS) {
                                            ClassicMobileLyricsStage(
                                                song = song,
                                                showLyricInterludes = showLyricInterludes,
                                                lyricState = effectiveLyricState,
                                                translationEnabled = effectiveTranslationEnabled,
                                                translationNotice = effectiveTranslationNotice,
                                                translationMode = translationMode,
                                                playbackPositionMs = state.positionMs,
                                                playing = state.playing && isSheetSettled,
                                                buffering = state.buffering,
                                                imageLoader = imageLoader,
                                                actions = actions,
                                                onRetryLyrics = effectiveOnRetryLyrics,
                                                onSetTranslationEnabled = effectiveOnSetTranslationEnabled,
                                                onBackToArtwork = { setMobilePane(ClassicMobilePane.SONG) },
                                                sharedTransitionScope = sharedScope,
                                                animatedVisibilityScope = animatedScope,
                                                revealModifier = revealModifier,
                                                lyricsRevealModifier = lyricsRevealModifier,
                                                marqueeActive = isSheetSettled,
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
                                val bottomContext = LocalContext.current
                                val bottomAnimatorsEnabled = remember(bottomContext) { systemAnimatorsEnabled(bottomContext) }
                                AnimatedContent(
                                    targetState = bottomMode,
                                    transitionSpec = {
                                        if (!bottomAnimatorsEnabled) {
                                            fadeIn(snap()) togetherWith fadeOut(snap())
                                        } else {
                                            (fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                                                slideInVertically(tween(220, easing = FlareMotion.StandardDecelerate)) { it / 3 }) togetherWith
                                                (fadeOut(tween(140)) +
                                                    slideOutVertically(tween(160, easing = FlareMotion.StandardDecelerate)) { it / 3 })
                                        }
                                    },
                                    label = "classic_mobile_bottom_slot",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (lyricWorkbenchActive) Modifier.imePadding() else Modifier)
                                        .then(revealModifier),
                                ) { mode ->
                                    when (mode) {
                                        PlayerBottomMode.LYRIC_WORKBENCH -> {
                                            CompositionLocalProvider(LocalFlareBackdropState provides playerToolBackdrop) {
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
                                        }
                                        PlayerBottomMode.LYRIC_TIMELINE -> {
                                            CompositionLocalProvider(LocalFlareBackdropState provides playerToolBackdrop) {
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
            }
            if (isPhoneLandscape) {
                val landscapeContext = LocalContext.current
                val landscapeAnimatorsEnabled = remember(landscapeContext) { systemAnimatorsEnabled(landscapeContext) }
                val translationMode = resolveUnifiedTranslationButtonMode(effectiveLyricState)
                val landscapeControlScale = (screenMaxHeight.value / 390f).coerceIn(0.84f, 0.96f)
                val landscapeLyricScale = (screenMaxHeight.value / 390f).coerceIn(0.76f, 0.90f)
                val landscapeButtonSize = (48.dp * landscapeControlScale).coerceAtLeast(48.dp)
                val landscapeTranslateSlotWidth = 36.dp * landscapeControlScale
                val landscapeMoreSlotWidth = 24.dp * landscapeControlScale
                val landscapeTrailingGap = (landscapeButtonSize - (landscapeTranslateSlotWidth + landscapeMoreSlotWidth) / 2f)
                    .coerceAtLeast(10.dp * landscapeControlScale)
                val artSize = minOf(
                    (screenMaxHeight - 28.dp).coerceAtLeast(160.dp),
                    ((screenMaxWidth - 76.dp) * 0.40f).coerceAtLeast(160.dp),
                ).coerceIn(160.dp, 320.dp)
                val isPhoneLandscapeExpanded by remember(unifiedMode, expandProgress) {
                    derivedStateOf { !unifiedMode || expandProgress() >= 0.999f }
                }
                val landscapeBottomMode = when {
                    lyricWorkbenchActive -> PlayerBottomMode.LYRIC_WORKBENCH
                    lyricTimelineActive -> PlayerBottomMode.LYRIC_TIMELINE
                    else -> PlayerBottomMode.TRANSPORT
                }
                Box(toolBackdropSourceModifier) {
                    ClassicPlayerBackdrop(
                        song = song,
                        imageLoader = imageLoader,
                        atmospheric = atmospheric,
                        animateBreath = isSheetSettled,
                        landscapeFlameActive = true,
                        playing = state.playing && isSheetSettled,
                    )
                    Box(
                        Modifier.fillMaxSize()
                            .windowInsetsPadding(safeInsets)
                            .padding(start = 12.dp, end = 22.dp, top = 10.dp, bottom = 10.dp),
                    ) {
                        Row(
                            Modifier.fillMaxSize().padding(start = 52.dp),
                            horizontalArrangement = Arrangement.spacedBy(24.dp),
                            verticalAlignment = Alignment.CenterVertically,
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
                                modeKey = "phone_landscape",
                                swipeEnabled = sheetVisible && isPhoneLandscapeExpanded,
                                modifier = Modifier.size(artSize),
                            )
                            Column(
                                Modifier.weight(1f)
                                    .fillMaxHeight()
                                    .widthIn(max = 500.dp)
                                    .padding(top = 4.dp, bottom = 2.dp),
                            ) {
                                // Fixed top metadata row (never shifts on instrumental/no-lyrics tracks).
                                Row(
                                    Modifier.fillMaxWidth().then(revealModifier),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    AnimatedTrackMetadata(
                                        song = song,
                                        direction = trackDirection,
                                        modifier = Modifier.weight(1f).clipToBounds().padding(end = 8.dp),
                                    ) { displaySong ->
                                        Column(Modifier.fillMaxWidth()) {
                                            MarqueeFadedText(
                                                text = displaySong.title,
                                                style = MaterialTheme.typography.titleLarge.copy(
                                                    fontSize = 20.sp * landscapeControlScale,
                                                    lineHeight = 25.sp * landscapeControlScale,
                                                    fontWeight = FontWeight.Bold,
                                                ),
                                                color = FlareTokens.ClassicTitle,
                                                iterations = if (isSheetSettled) Int.MAX_VALUE else 0,
                                            )
                                            val artistText = displaySong.artist.ifBlank {
                                                stringResource(R.string.ft_unknown_artist)
                                            }
                                            MarqueeFadedText(
                                                text = artistText,
                                                style = MaterialTheme.typography.bodyMedium.copy(
                                                    fontSize = 13.sp * landscapeControlScale,
                                                    lineHeight = 18.sp * landscapeControlScale,
                                                ),
                                                color = FlareTokens.ClassicSubtitle,
                                                iterations = if (isSheetSettled) Int.MAX_VALUE else 0,
                                                modifier = Modifier.padding(top = 2.dp),
                                            )
                                        }
                                    }
                                    var lastVisibleMode by remember { mutableStateOf<UnifiedTranslationButtonMode?>(null) }
                                    if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
                                        lastVisibleMode = translationMode
                                    }
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(landscapeTrailingGap),
                                    ) {
                                        AnimatedVisibility(
                                            visible = translationMode != UnifiedTranslationButtonMode.HIDDEN,
                                            enter = if (landscapeAnimatorsEnabled) {
                                                fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                                                    scaleIn(tween(200, easing = FlareMotion.StandardDecelerate), initialScale = 0.85f)
                                            } else {
                                                fadeIn(snap())
                                            },
                                            exit = if (landscapeAnimatorsEnabled) {
                                                fadeOut(tween(150)) + scaleOut(tween(160), targetScale = 0.85f)
                                            } else {
                                                fadeOut(snap())
                                            },
                                            label = "landscape_translate_visibility",
                                        ) {
                                            val activeMode = if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
                                                translationMode
                                            } else {
                                                lastVisibleMode ?: UnifiedTranslationButtonMode.HIDDEN
                                            }
                                            ClassicTranslationButton(
                                                mode = activeMode,
                                                translationEnabled = effectiveTranslationEnabled,
                                                targetLanguage = effectiveLyricState.translationTargetLanguage,
                                                onToggleDisplay = { effectiveOnSetTranslationEnabled(!effectiveTranslationEnabled) },
                                                onRequestOrRetry = {
                                                    if (!effectiveTranslationEnabled) effectiveOnSetTranslationEnabled(true)
                                                    actions.requestLyricTranslation()
                                                },
                                                controlScale = landscapeControlScale,
                                                interactionEnabled = sheetVisible,
                                                slotWidth = landscapeTranslateSlotWidth,
                                            )
                                        }
                                        PlayerMoreMenu(
                                            song = song,
                                            controlScale = landscapeControlScale,
                                            interactionEnabled = sheetVisible,
                                        )
                                    }
                                }
                                // Fixed-flex middle lyrics slot.
                                ClassicLyricsViewport(
                                    song = song,
                                    showLyricInterludes = showLyricInterludes,
                                    lyricState = effectiveLyricState,
                                    translationEnabled = effectiveTranslationEnabled,
                                    translationNotice = effectiveTranslationNotice,
                                    playbackPositionMs = state.positionMs,
                                    playing = state.playing && isSheetSettled,
                                    buffering = state.buffering,
                                    twoColumns = true,
                                    showInlineTranslationToggle = false,
                                    onSeekTo = actions::seekTo,
                                    onRetry = effectiveOnRetryLyrics,
                                    onSetTranslationEnabled = effectiveOnSetTranslationEnabled,
                                    onTranslate = actions::requestLyricTranslation,
                                    trackDirection = trackDirection,
                                    lyricScale = landscapeLyricScale,
                                    controlScale = landscapeControlScale,
                                    previewOffsetMs = activePreviewOffsetMs,
                                    computeActiveFromPosition = isPreviewingCandidate,
                                    modifier = Modifier.weight(1f).fillMaxWidth().then(lyricsRevealModifier),
                                )
                                // Fixed bottom controls / lyric tool bar.
                                AnimatedContent(
                                    targetState = landscapeBottomMode,
                                    transitionSpec = {
                                        if (!landscapeAnimatorsEnabled) {
                                            fadeIn(snap()) togetherWith fadeOut(snap())
                                        } else {
                                            (fadeIn(tween(180, easing = FlareMotion.StandardDecelerate)) +
                                                slideInVertically(tween(220, easing = FlareMotion.StandardDecelerate)) { it / 3 }) togetherWith
                                                (fadeOut(tween(140)) +
                                                    slideOutVertically(tween(160, easing = FlareMotion.StandardDecelerate)) { it / 3 })
                                        }
                                    },
                                    label = "landscape_bottom_slot",
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .then(if (lyricWorkbenchActive) Modifier.imePadding() else Modifier)
                                        .then(revealModifier),
                                ) { mode ->
                                    when (mode) {
                                        PlayerBottomMode.LYRIC_WORKBENCH -> {
                                            CompositionLocalProvider(LocalFlareBackdropState provides playerToolBackdrop) {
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
                                        }
                                        PlayerBottomMode.LYRIC_TIMELINE -> {
                                            CompositionLocalProvider(LocalFlareBackdropState provides playerToolBackdrop) {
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
                                        }
                                        PlayerBottomMode.TRANSPORT -> {
                                            ClassicPlayerTransportPanel(
                                                state = state,
                                                actions = actions,
                                                onQueue = onQueue,
                                                compactVertical = true,
                                                controlScale = landscapeControlScale,
                                                onTrackDirectionHint = directionTracker::notifyDirection,
                                                modifier = Modifier.fillMaxWidth(),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        ClassicGlyphButton(
                            icon = ClientIcons.ChevronLeft,
                            description = stringResource(
                                if (onExitLandscape != null) R.string.ft_player_exit_landscape else R.string.ft_close,
                            ),
                            onClick = { onExitLandscape?.invoke() ?: closeAnimated() },
                            interactive = sheetVisible,
                            iconSize = 22.dp,
                            buttonSize = 48.dp,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .then(headerRevealModifier)
                                .testTag("player_landscape_back"),
                        )
                    }
                }
            } else if (twoColumns) {
                Box(toolBackdropSourceModifier) {
                    ClassicPlayerBackdrop(song, imageLoader, atmospheric, animateBreath = isSheetSettled)
                    mainPlayerColumn()
                }
            } else {
                Box(toolBackdropSourceModifier) {
                    ClassicPlayerBackdrop(song, imageLoader, atmospheric, animateBreath = isSheetSettled)
                }
                mainPlayerColumn()
            }
            CompositionLocalProvider(LocalFlareBackdropState provides playerToolBackdrop) {
            AnimatedVisibility(
                visible = twoColumns && lyricTimelineActive,
                enter = slideInVertically(tween(240, easing = FlareMotion.StandardDecelerate)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180, easing = FlareMotion.StandardDecelerate)) { it } + fadeOut(tween(140)),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(safeInsets)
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
                    .align(Alignment.BottomEnd)
                    .windowInsetsPadding(safeInsets)
                    .fillMaxWidth(0.56f)
                    .widthIn(max = 680.dp)
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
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
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun ClassicMobileLyricsStage(
    song: Song,
    showLyricInterludes: Boolean,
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
    lyricsRevealModifier: Modifier = revealModifier,
    marqueeActive: Boolean = true,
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
            marqueeActive = marqueeActive,
            transitionRegistry = transitionRegistry,
            expandProgress = expandProgress,
            sheetTranslationY = sheetTranslationY,
            unifiedMode = unifiedMode,
            controlScale = controlScale,
            interactionEnabled = interactionEnabled,
        )
        ClassicLyricsViewport(
            song = song,
            showLyricInterludes = showLyricInterludes,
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
            modifier = Modifier.weight(1f).fillMaxWidth().then(lyricsRevealModifier),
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
    val canGoNext = nextPreview != null || state.queue.size > 1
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
            FlareMotion.HeroSpring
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
            var loadFailed by remember(artworkRequest) { mutableStateOf(false) }
            if (imageLoader == null || artworkRequest == null || loadFailed) {
                DefaultAlbumCover(Modifier.fillMaxSize(), dark = true)
            }
            if (imageLoader != null && artworkRequest != null) {
                SessionArtwork(
                    model = artworkRequest,
                    imageLoader = imageLoader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                    onSuccess = { loadFailed = false },
                    onError = { loadFailed = true },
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
    marqueeActive: Boolean = true,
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
    val buttonSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    val translateSlotWidth = 36.dp * controlScale
    val moreSlotWidth = 24.dp * controlScale
    val trailingButtonGap = (buttonSize - (translateSlotWidth + moreSlotWidth) / 2f).coerceAtLeast(10.dp * controlScale)
    val leftActionGap = ((buttonSize - translateSlotWidth) / 2f).coerceAtLeast(6.dp * controlScale)
    Row(
        Modifier.fillMaxWidth().padding(top = 2.dp, bottom = 6.dp * controlScale),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(leftActionGap),
    ) {
        Row(
            Modifier.weight(1f)
                .heightIn(min = minRowHeight)
                .clip(RoundedCornerShape(12.dp * controlScale))
                .then(if (interactionEnabled) Modifier.clickable(onClick = onBackToArtwork) else Modifier)
                .testTag("player_lyrics_top_row"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp * controlScale),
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
                            (slideInHorizontally(tween(300, easing = FlareMotion.StandardDecelerate)) { (dir * it * 0.35f).roundToInt() } +
                                fadeIn(tween(240, easing = FlareMotion.StandardDecelerate))) togetherWith
                                (slideOutHorizontally(tween(220, easing = FlareMotion.StandardDecelerate)) { (-dir * it * 0.35f).roundToInt() } +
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
                        iterations = if (marqueeActive) Int.MAX_VALUE else 0,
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
                        iterations = if (marqueeActive) Int.MAX_VALUE else 0,
                    )
                }
            }
        }
        var lastVisibleMode by remember { mutableStateOf<UnifiedTranslationButtonMode?>(null) }
        if (translationMode != UnifiedTranslationButtonMode.HIDDEN) {
            lastVisibleMode = translationMode
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(trailingButtonGap),
        ) {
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
                        slotWidth = translateSlotWidth,
                    )
                }
            }
            Box(revealModifier) {
                PlayerMoreMenu(song = song, controlScale = controlScale, interactionEnabled = interactionEnabled)
            }
        }
    }
}
