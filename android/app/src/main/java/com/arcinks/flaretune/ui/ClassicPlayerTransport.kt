package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.hypot

internal val ClassicTransportHeight = 68.dp
private val ClassicCompactTransportHeight = 56.dp

@Composable
internal fun ClassicSongMetadataRow(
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
internal fun ClassicPlayerTransportPanel(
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
    val elapsedTimeColor by animateColorAsState(
        targetValue = if (dragging != null) FlareTokens.ClassicTitle else FlareTokens.ClassicTime,
        animationSpec = tween(150, easing = FlareMotion.StandardDecelerate),
        label = "player_elapsed_time_color",
    )
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp * controlScale),
    ) {
        Text(playerTime(displaySec * 1000L), style = timeStyle, color = elapsedTimeColor)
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
internal fun ClassicPlayerControls(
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
        ClassicSkipGlyphButton(
            direction = -1,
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
            onClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                actions.togglePlay()
            },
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
        ClassicSkipGlyphButton(
            direction = 1,
            description = stringResource(R.string.ft_next),
            onClick = {
                onTrackDirectionHint(1)
                actions.next()
            },
            enabled = state.queue.isNotEmpty(),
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
internal fun PlayerMoreMenu(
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

private val SkipImpactEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.2f)

private fun skipSegmentLerp(t: Float, start: Float, end: Float, from: Float, to: Float): Float {
    val fraction = ((t - start) / (end - start)).coerceIn(0f, 1f)
    return from + (to - from) * SkipImpactEasing.transform(fraction)
}

@Composable
private fun ClassicSkipGlyphButton(
    direction: Int,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconSize: Dp = 22.dp,
    buttonSize: Dp = 48.dp,
) {
    val dir = if (direction >= 0) 1f else -1f
    val arrowIcon = if (direction >= 0) ClientIcons.NextArrow else ClientIcons.PreviousArrow
    val barIcon = if (direction >= 0) ClientIcons.NextBar else ClientIcons.PreviousBar
    val haptic = LocalHapticFeedback.current
    var pulseToken by remember { mutableIntStateOf(0) }
    val pulseProgress = remember { Animatable(0f) }

    LaunchedEffect(pulseToken) {
        if (pulseToken == 0) return@LaunchedEffect
        pulseProgress.snapTo(0f)
        pulseProgress.animateTo(
            targetValue = 1f,
            animationSpec = tween(durationMillis = 480, easing = LinearEasing),
        )
        pulseProgress.snapTo(0f)
    }

    val contentTint by animateColorAsState(
        targetValue = if (!enabled) Color.White.copy(alpha = 0.25f) else FlareTokens.ClassicIcon,
        animationSpec = tween(180, easing = FlareMotion.StandardDecelerate),
        label = "classic_skip_tint",
    )
    val interactionSource = remember { MutableInteractionSource() }
    IconButton(
        onClick = {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            pulseToken += 1
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        modifier = modifier
            .size(buttonSize)
            .flarePressScale(enabled = enabled, pressedScale = 0.92f, interactionSource = interactionSource),
        colors = IconButtonDefaults.iconButtonColors(
            contentColor = contentTint,
            disabledContentColor = Color.White.copy(alpha = 0.25f),
        ),
    ) {
        Box(Modifier.size(iconSize), contentAlignment = Alignment.Center) {
            Icon(
                arrowIcon,
                description,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = pulseProgress.value
                        if (t <= 0f || t >= 1f) return@graphicsLayer
                        transformOrigin = TransformOrigin.Center
                        val unitPx = size.width / 24f
                        val txUnit = when {
                            t < 0.35f -> skipSegmentLerp(t, 0f, 0.35f, 0f, 4f)
                            t < 0.65f -> skipSegmentLerp(t, 0.35f, 0.65f, 4f, -1f)
                            t < 0.85f -> skipSegmentLerp(t, 0.65f, 0.85f, -1f, 0.4f)
                            else -> skipSegmentLerp(t, 0.85f, 1f, 0.4f, 0f)
                        }
                        val sx = when {
                            t < 0.35f -> skipSegmentLerp(t, 0f, 0.35f, 1f, 0.62f)
                            t < 0.65f -> skipSegmentLerp(t, 0.35f, 0.65f, 0.62f, 1.08f)
                            t < 0.85f -> skipSegmentLerp(t, 0.65f, 0.85f, 1.08f, 0.98f)
                            else -> skipSegmentLerp(t, 0.85f, 1f, 0.98f, 1f)
                        }
                        translationX = txUnit * unitPx * dir
                        scaleX = sx
                    },
            )
            Icon(
                barIcon,
                contentDescription = null,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val t = pulseProgress.value
                        if (t <= 0f || t >= 1f) return@graphicsLayer
                        transformOrigin = TransformOrigin.Center
                        val unitPx = size.width / 24f
                        val txUnit = when {
                            t < 0.35f -> skipSegmentLerp(t, 0f, 0.35f, 0f, 2f)
                            t < 0.65f -> skipSegmentLerp(t, 0.35f, 0.65f, 2f, -0.5f)
                            else -> skipSegmentLerp(t, 0.65f, 1f, -0.5f, 0f)
                        }
                        translationX = txUnit * unitPx * dir
                    },
            )
        }
    }
}

@Composable
internal fun ClassicGlyphButton(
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

private fun playerTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    val minutes = seconds / 60
    return "${minutes}:${(seconds % 60).toString().padStart(2, '0')}"
}
