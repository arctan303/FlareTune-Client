package com.arcinks.flaretune.ui

import android.os.SystemClock
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.foundation.gestures.rememberScrollableState
import androidx.compose.foundation.gestures.scrollable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.core.os.ConfigurationCompat
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.collect
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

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

private data class LyricsViewportScene(
    val trackKey: String,
    val song: Song,
    val lyricState: LyricState,
)

@Composable
internal fun ClassicLyricsViewport(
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
    showLyricInterludes: Boolean = true,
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

    val currentTrackKey = lyricState.songId
        ?.takeIf { it.isNotBlank() && (it == song.id || it.startsWith("${song.id}#")) }
        ?: song.id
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
                            animationSpec = tween(
                                durationMillis = 340,
                                delayMillis = 30,
                                easing = FlareMotion.StandardDecelerate,
                            ),
                        ) { width -> dir * (width * 0.14f).roundToInt() } +
                            fadeIn(
                                tween(
                                    durationMillis = 260,
                                    delayMillis = 30,
                                    easing = FlareMotion.StandardDecelerate,
                                ),
                            )
                        val exit = slideOutHorizontally(
                            animationSpec = tween(durationMillis = 220, easing = FlareMotion.StandardDecelerate),
                        ) { width -> -dir * (width * 0.14f).roundToInt() } +
                            fadeOut(tween(durationMillis = 180))
                        enter togetherWith exit
                    }
                },
                label = "lyrics_viewport_track_slide",
            ) { scene ->
                ClassicLyricsSceneContent(
                    scene = scene,
                    showLyricInterludes = showLyricInterludes,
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
        if (twoColumns && (showInlineTranslationToggle || translationNotice != null)) {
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
    showLyricInterludes: Boolean,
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
    val haptic = LocalHapticFeedback.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val horizontalPivotX = if (isRtl) 1f else 0f
    var userScrolling by remember(scene.trackKey) { mutableStateOf(false) }
    var pendingSeekTargetIdx by remember(scene.trackKey) { mutableStateOf<Int?>(null) }
    var lastBrowseScrollOffsetPx by remember(scene.trackKey) { mutableFloatStateOf(0f) }
    val interactionSource = remember(scene.trackKey) { MutableInteractionSource() }
    var scrollGeneration by remember(scene.trackKey) { mutableIntStateOf(0) }
    // Freeze the outgoing track's playback position while it slides out so new-track 0ms resets don't flicker it.
    var frozenPositionMs by remember(scene.trackKey) { mutableLongStateOf(playbackPositionMs) }
    val rawLivePositionMsState = rememberPlaybackPositionMsState(playbackPositionMs)
    if (isPrimaryScene) {
        frozenPositionMs = rawLivePositionMsState.value
    }
    val effectivePlaying = playing && isPrimaryScene
    val effectivePlaybackPositionMs = if (isPrimaryScene) playbackPositionMs else frozenPositionMs
    val livePositionMsState = remember(scene.trackKey, isPrimaryScene, rawLivePositionMsState, previewOffsetMs) {
        if (!isPrimaryScene) {
            mutableLongStateOf((frozenPositionMs - previewOffsetMs).coerceAtLeast(0L))
        } else if (previewOffsetMs == 0) {
            rawLivePositionMsState
        } else {
            derivedStateOf { (rawLivePositionMsState.value - previewOffsetMs).coerceAtLeast(0L) }
        }
    }
    val shiftedBasePositionMs = (effectivePlaybackPositionMs - previewOffsetMs).coerceAtLeast(0L)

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
                    var showSpinner by remember(scene.trackKey) { mutableStateOf(false) }
                    LaunchedEffect(scene.trackKey) {
                        delay(180L)
                        showSpinner = true
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        AnimatedVisibility(
                            visible = showSpinner,
                            enter = fadeIn(if (animatorsEnabled) tween(160, easing = FlareMotion.StandardDecelerate) else snap()),
                            exit = fadeOut(snap()),
                            label = "lyrics_loading_spinner",
                        ) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp, color = FlareTokens.ClassicVibrantPrimary)
                        }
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
                                val isInterludeCandidate = showLyricInterludes &&
                                    (isActive || (lineIndex == 0 && effectiveActiveIdx <= 0))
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
                                val interludeTracker = remember(key) {
                                    object {
                                        var lastActiveWindow: InterludeWindow? = null
                                        var lastInWindowSec: Double = 0.0
                                        var exitMode: InterludeExitMode = InterludeExitMode.NATURAL
                                    }
                                }
                                if (interludeWindow != null) {
                                    interludeTracker.lastActiveWindow = interludeWindow
                                } else if (interludeTracker.lastActiveWindow != null) {
                                    val endSec = interludeTracker.lastActiveWindow?.endSeconds
                                    val nowSec = androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation {
                                        livePositionMsState.value / 1000.0
                                    }
                                    interludeTracker.lastInWindowSec = nowSec
                                    val natural = !userScrolling &&
                                        playing &&
                                        !buffering &&
                                        isInterludeCandidate &&
                                        pendingSeekTargetIdx == null &&
                                        endSec != null &&
                                        nowSec >= endSec - 0.02 &&
                                        nowSec <= endSec + 1.0
                                    interludeTracker.exitMode = if (natural) InterludeExitMode.NATURAL else InterludeExitMode.INTERRUPTED
                                    interludeTracker.lastActiveWindow = null
                                }
                                val exitMode = interludeTracker.exitMode
                                val isInterlude = interludeWindow != null
                                val interludeTransition = updateTransition(
                                    targetState = isInterlude,
                                    label = "interlude_host",
                                )
                                val dotsAlpha by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                        }
                                    },
                                    label = "interlude_dots_alpha",
                                ) { active -> if (active) 1f else 0f }
                                val dotsScale by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                        }
                                    },
                                    label = "interlude_dots_scale",
                                ) { active -> if (active) 1f else 0.94f }
                                val lyricRevealProgress by interludeTransition.animateFloat(
                                    transitionSpec = {
                                        when {
                                            !animatorsEnabled -> snap()
                                            targetState -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                            exitMode == InterludeExitMode.INTERRUPTED ->
                                                tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate)
                                            else -> tween(durationMillis = 420, easing = InterludeHostEasing)
                                        }
                                    },
                                    label = "interlude_lyric_reveal",
                                ) { active -> if (active) 0f else 1f }
                                var retainedWindow by remember(key) { mutableStateOf<InterludeWindow?>(null) }
                                androidx.compose.runtime.SideEffect {
                                    if (interludeWindow != null) {
                                        if (retainedWindow != interludeWindow) retainedWindow = interludeWindow
                                    } else if (dotsAlpha <= 0.01f && retainedWindow != null) {
                                        retainedWindow = null
                                    }
                                }
                                val activeOverlayWindow = interludeWindow ?: retainedWindow

                                val clickableModifier = if (!isInterlude) {
                                    line.timeSeconds?.let { sec ->
                                        Modifier.clickable {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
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
                                                playing = effectivePlaying && !buffering,
                                                fontSize = primarySize,
                                                lineHeight = primaryLineHeight,
                                                shadow = primaryShadow,
                                                unsungColor = Color(0xB3FFFFFF),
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

                                    activeOverlayWindow?.let { activeWindow ->
                                        if (isInterlude || dotsAlpha > 0.01f) {
                                            val displayInterlude = remember(activeWindow, isInterlude, exitMode) {
                                                if (isInterlude) {
                                                    InterludeUiState(isInterlude = true, window = activeWindow)
                                                } else if (exitMode == InterludeExitMode.INTERRUPTED) {
                                                    val snapshot = interludeUiFromWindow(interludeTracker.lastInWindowSec, activeWindow)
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
                                                    active = isInterlude && effectivePlaying && !buffering,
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
                            val containerChanged = sceneTracker.widthPx != 0 && (
                                sceneTracker.widthPx != viewportWidth ||
                                    sceneTracker.heightPx != viewportHeight ||
                                    sceneTracker.translation != translationEnabled
                                )
                            val scene = resolveLyricsMotionScene(
                                userScrolling = userScrolling,
                                exitingUserScroll = exitingUserScroll,
                                containerChanged = containerChanged,
                                previousActiveIdx = sceneTracker.activeIdx,
                                effectiveActiveIdx = effectiveActiveIdx,
                                hadIntro = sceneTracker.hadIntro,
                            )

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
                                    ?: controller.lastSolvedYFor(anchorKey)
                                val returnDistance = if (liveAnchorY != null) {
                                    val rowDelta = abs(liveAnchorY - anchorTargetY)
                                    if (exitingUserScroll && pendingSeekTargetIdx == null) {
                                        maxOf(rowDelta, abs(lastBrowseScrollOffsetPx))
                                    } else {
                                        rowDelta
                                    }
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

private val InterludeHostEasing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)
private val InterludeDotFillEasing = CubicBezierEasing(0f, 0.5f, 1f, 0.6f)
private const val INTERLUDE_BREATH_CYCLE_MS = 4000f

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
    val endMs = remember(window) { ((window.endSeconds ?: 0.0) * 1000.0).toLong() }
    val latestPlaybackPositionMs by rememberUpdatedState(playbackPositionMs)
    val fallbackPosMsState = remember(window) { mutableLongStateOf(playbackPositionMs) }
    val breathPhaseState = remember(window) { mutableFloatStateOf(0f) }

    LaunchedEffect(window, active, animatorsEnabled, positionMsState) {
        if (positionMsState == null) {
            var anchorPos = latestPlaybackPositionMs
            fallbackPosMsState.longValue = anchorPos.coerceAtMost(endMs)
            if (!active || !animatorsEnabled || !window.active) {
                if (window.active) {
                    snapshotFlow { latestPlaybackPositionMs }.collect { latest ->
                        fallbackPosMsState.longValue = latest.coerceAtMost(endMs)
                    }
                }
                return@LaunchedEffect
            }
            var startWall = SystemClock.uptimeMillis()
            while (isActive) {
                withFrameNanos {
                    val external = latestPlaybackPositionMs
                    if (kotlin.math.abs(external - fallbackPosMsState.longValue) > 350L) {
                        anchorPos = external
                        startWall = SystemClock.uptimeMillis()
                    }
                    fallbackPosMsState.longValue = (anchorPos + (SystemClock.uptimeMillis() - startWall)).coerceAtMost(endMs)
                }
            }
        }
    }

    // Monotonic frame-delta breathing phase decoupled from audio clock resyncs to prevent scale twitches.
    LaunchedEffect(window, active, animatorsEnabled) {
        if (!active || !animatorsEnabled || !window.active) return@LaunchedEffect
        var lastFrameNanos = 0L
        while (isActive) {
            withFrameNanos { frameNanos ->
                if (lastFrameNanos != 0L) {
                    val dtMs = ((frameNanos - lastFrameNanos) / 1_000_000f).coerceIn(0f, 50f)
                    breathPhaseState.floatValue = (breathPhaseState.floatValue + dtMs / INTERLUDE_BREATH_CYCLE_MS) % 1f
                }
                lastFrameNanos = frameNanos
            }
        }
    }

    val livePosState: State<Long> = positionMsState ?: fallbackPosMsState
    val holdSnapshot = !interactive || (!active && interludeState.dotStates.all { it == InterludeDotFillState.COMPLETE })
    val dotTargetsSec = remember(window, interludeState) {
        interludeUiFromWindow((window.startSeconds ?: 0.0), window).dotTimesSeconds
            ?: interludeState.dotTimesSeconds
    }
    // Only recomposes semantics at the 3 discrete stage boundaries, never per frame.
    val semanticStage by remember(window, holdSnapshot, interludeState, livePosState) {
        derivedStateOf {
            if (holdSnapshot) {
                interludeState.stage
            } else {
                val computed = interludeUiFromWindow(livePosState.value.coerceAtMost(endMs) / 1000.0, window)
                if (computed.isInterlude) computed.stage else interludeState.stage
            }
        }
    }

    val dotSize = 14.dp * lyricScale
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val rowPivotX = if (isRtl) 1f else 0f
    val breathAmplitude by animateFloatAsState(
        targetValue = if (active && animatorsEnabled && window.active) 1f else 0f,
        animationSpec = if (animatorsEnabled) tween(260, easing = FlareMotion.StandardDecelerate) else snap(),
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
                    val phase = breathPhaseState.floatValue
                    val swell = (0.5f * (1f - kotlin.math.cos(2.0 * PI * phase).toFloat())).coerceIn(0f, 1f)
                    1f + 0.05f * swell * amp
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
                                    val computed = interludeUiFromWindow(livePosState.value.coerceAtMost(endMs) / 1000.0, window)
                                    if (computed.isInterlude) computed else interludeState
                                }
                                val dotState = live.dotStates.getOrElse(index) { InterludeDotFillState.PENDING }
                                val dotFill = when (dotState) {
                                    InterludeDotFillState.PENDING -> 0f
                                    InterludeDotFillState.FILLING -> live.dotFills.getOrElse(index) { 0f }.coerceIn(0f, 1f)
                                    InterludeDotFillState.COMPLETE -> 1f
                                }
                                val easedFill = InterludeDotFillEasing.transform(dotFill)
                                val fillAlpha = 0.08f + 0.92f * easedFill
                                val borderAlpha = 0.30f + 0.66f * easedFill
                                val glowAlpha = 0.32f * easedFill
                                if (glowAlpha > 0.01f) {
                                    val haloRadius = dotRadiusPx * (1.36f + 0.22f * easedFill)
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
internal fun ClassicTranslationButton(
    mode: UnifiedTranslationButtonMode,
    translationEnabled: Boolean,
    targetLanguage: String?,
    onToggleDisplay: () -> Unit,
    onRequestOrRetry: () -> Unit,
    controlScale: Float = 1f,
    interactionEnabled: Boolean = true,
    slotWidth: Dp = Dp.Unspecified,
) {
    if (mode == UnifiedTranslationButtonMode.HIDDEN) return
    val buttonSize = (48.dp * controlScale).coerceAtLeast(48.dp)
    val resolvedSlotWidth = if (slotWidth == Dp.Unspecified) buttonSize else slotWidth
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

    Box(Modifier.size(width = resolvedSlotWidth, height = buttonSize), contentAlignment = Alignment.Center) {
        Box(Modifier.requiredSize(buttonSize), contentAlignment = Alignment.Center) {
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
