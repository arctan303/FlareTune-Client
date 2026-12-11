package com.arcinks.flaretune.ui

import android.util.LruCache
import androidx.compose.animation.AnimatedContent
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
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.floatingDockSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.CancellationException
import kotlin.math.abs
import kotlin.math.hypot

internal data class MiniPlayerLyricTarget(
    val songId: String,
    val line: LyricLine?,
    val primary: String,
    val secondary: String,
    val wordSynced: Boolean,
)

@Composable
internal fun resolveMiniPlayerLyricTarget(
    song: Song,
    buffering: Boolean,
    lyricState: LyricState,
    translationEnabled: Boolean,
    syncedQueueSourceLabel: String? = null,
): MiniPlayerLyricTarget {
    if (syncedQueueSourceLabel != null && !buffering) {
        val source = syncedQueueSourceLabel.ifBlank { stringResource(R.string.ft_checkpoint_other_device) }
        return MiniPlayerLyricTarget(
            songId = song.id,
            line = null,
            primary = song.title,
            secondary = stringResource(R.string.ft_queue_synced_from, source),
            wordSynced = false,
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
    val line1 = when {
        buffering -> stringResource(R.string.ft_buffering)
        lyricState.status == LyricStatus.INSTRUMENTAL -> stringResource(R.string.ft_instrumental_lyrics)
        activeLine != null && activeLine.text.isNotBlank() -> activeLine.text
        else -> song.title
    }
    val line2 = when {
        buffering -> song.title
        lyricState.status == LyricStatus.INSTRUMENTAL -> "${song.title} · $fallbackArtist"
        activeLine != null && activeLine.text.isNotBlank() ->
            activeLine.translation?.takeIf { translationEnabled && it.isNotBlank() }
                ?: nextLyricText
                ?: "${song.title} · $fallbackArtist"
        else -> fallbackArtist
    }
    val wordSynced = !buffering &&
        lyricState.status == LyricStatus.READY &&
        lyricState.syncMode == "word" &&
        activeLine != null &&
        activeLine.words.isNotEmpty()
    return MiniPlayerLyricTarget(
        songId = song.id,
        line = activeLine,
        primary = line1,
        secondary = line2,
        wordSynced = wordSynced,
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
    Column(modifier.fillMaxWidth()) {
        if (lineSlot.wordSynced && lineSlot.line != null) {
            val livePositionMsState = rememberPlaybackPositionMsState(positionMs)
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
                positionMsState = livePositionMsState,
            )
        } else {
            MarqueeFadedText(
                text = lineSlot.primary,
                style = MaterialTheme.typography.titleMedium.let {
                    if (wideStyle) it.copy(fontSize = 16.sp, lineHeight = 21.sp) else it.copy(fontSize = 14.5.sp, lineHeight = 19.sp)
                },
                color = primaryColor,
                fontWeight = FontWeight.SemiBold,
                overflow = TextOverflow.Ellipsis,
                iterations = if (activeScroll) Int.MAX_VALUE else 0,
                initialDelayMillis = 800,
            )
        }
        MarqueeFadedText(
            text = lineSlot.secondary,
            style = MaterialTheme.typography.bodyMedium.let {
                if (wideStyle) it.copy(fontSize = 13.5.sp, lineHeight = 18.sp) else it.copy(fontSize = 12.5.sp, lineHeight = 16.sp)
            },
            color = secondaryColor,
            overflow = TextOverflow.Ellipsis,
            iterations = if (activeScroll) Int.MAX_VALUE else 0,
            initialDelayMillis = 1000,
        )
    }
}

/**
 * Docked/floating mini player bar aligned with the bottom navigation (compact mode renders as an
 * edge-to-edge solid strip docked directly above navigation; wide mode keeps a floating capsule):
 * - Play/Pause button only (no next button)
 * - Horizontal swipe gesture to skip Next (swipe left) / Previous (swipe right)
 * - Dual-line lyric/metadata slot ready for synced lyrics
 */
private data class MiniPlayerTrackCardState(
    val song: Song,
    val lyricTarget: MiniPlayerLyricTarget,
)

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
    )
    val currentCardSlot = MiniPlayerTrackCardState(song = song, lyricTarget = lyricTarget)

    val coverTones = if (wideStyle) remember(loader) { LruCache<String, Color>(24) } else null
    val currentCover = song.coverUrl?.trim().orEmpty()
    val latestCover by rememberUpdatedState(currentCover)
    var targetTone by remember(loader) { mutableStateOf(WideMiniPlayerFallbackTone) }
    val onCoverTone: (String, Color?) -> Unit = remember(coverTones) {
        { cover, tone ->
            if (tone != null) coverTones?.put(cover, tone)
            if (cover == latestCover) targetTone = tone ?: WideMiniPlayerFallbackTone
        }
    }
    if (coverTones != null) {
        LaunchedEffect(currentCover, coverTones) {
            // Keep the previous tone while the new artwork is loading.
            if (currentCover.isBlank() || loader == null) {
                targetTone = WideMiniPlayerFallbackTone
            } else {
                coverTones.get(currentCover)?.let { targetTone = it }
            }
        }
    }
    val miniCornerDp = if (wideStyle) 22.dp else 0.dp
    val compactShape = RoundedCornerShape(miniCornerDp)
    val miniSurfaceColor = if (wideStyle) {
        targetTone
    } else {
        MaterialTheme.colorScheme.surfaceContainer
    }
    val surfaceModifier = if (wideStyle) {
        Modifier.floatingDockSurface(shape = compactShape, dark = dark, elevation = 14.dp)
            .then(rememberWideMiniPlayerBackdrop(targetTone))
    } else {
        Modifier.background(miniSurfaceColor)
    }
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
        resolveAdjacentQueueSong(playback, +1)?.let { adj ->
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
                playback.repeatMode == 2 ||
                (playback.shuffle && playback.queue.size > 1)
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
    val miniArtCornerDp = if (wideStyle) 0.dp else 6.dp
    val miniArtShape = RoundedCornerShape(miniArtCornerDp)

    Box(
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .onGloballyPositioned { coords ->
                if (playerExpandProgress() <= 0.001f || playerTransitionRegistry?.miniBarBounds == null) {
                    playerTransitionRegistry?.updateMiniBar(coords, miniCornerDp, miniSurfaceColor)
                }
            }
            .graphicsLayer {
                if (wideStyle) {
                    val p = playerExpandProgress().coerceIn(0f, 1f)
                    alpha = (1f - (p / 0.24f)).coerceIn(0f, 1f)
                }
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
            .clickable(onClick = openPlayer)
            .testTag("mini_player"),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = if (wideStyle) 0.dp else 8.dp, end = if (wideStyle) 8.dp else 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Only the inner song slot scrolls horizontally between tracks; outer dock and controls stay anchored without an extra card frame.
            val cardArtSize = if (wideStyle) dockHeight else 48.dp
            val cardFontOverflowScale = if (density.fontScale > 1.3f) ((density.fontScale - 1f).coerceAtMost(1f)) else 0f
            val cardOuterVerticalPad = if (wideStyle) 0.dp else lerp(4f, 2f, cardFontOverflowScale).dp
            val cardInnerVerticalPad = if (wideStyle) 0.dp else lerp(4f, 2f, cardFontOverflowScale).dp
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
                contentAlignment = Alignment.CenterStart,
            ) { slot, isActiveSlot, _ ->
                key(slot.song.id) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = cardOuterVerticalPad)
                            .testTag(if (isActiveSlot) "mini_player_card_current" else "mini_player_card_preview_${slot.song.id}")
                            .padding(
                                horizontal = if (wideStyle) 0.dp else 8.dp,
                                vertical = cardInnerVerticalPad,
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
                                            if (playerExpandProgress() <= 0.001f || playerTransitionRegistry?.miniArtworkBounds == null) {
                                                playerTransitionRegistry?.updateMiniArtwork(coords, miniArtCornerDp)
                                            }
                                        }
                                    } else {
                                        Modifier
                                    },
                                )
                                .graphicsLayer {
                                    alpha = if (
                                        !wideStyle &&
                                        isActiveSlot &&
                                        playerTransitionRegistry?.shouldHideMiniArtwork(
                                            playerExpandProgress(),
                                            transitionActive = playerSheetMounted(),
                                        ) == true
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
                                    cachedTone = cover?.let { coverTones?.get(it) },
                                    onCoverTone = onCoverTone,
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
                            Spacer(Modifier.width(if (wideStyle) 12.dp else 10.dp))
                            // Two-line slot matching web PlayerBarLyricPreview (word karaoke / synced line / title+artist).
                            AnimatedContent(
                                targetState = slot.lyricTarget,
                                modifier = Modifier.weight(1f).graphicsLayer {
                                    if (!wideStyle && isActiveSlot) {
                                        val p = playerExpandProgress().coerceIn(0f, 1f)
                                        val fadeP = if (p <= 0.001f) 0f else (p / 0.30f).coerceIn(0f, 1f)
                                        alpha = 1f - fadeP
                                        if (fadeP > 0f) {
                                            translationY = 22.dp.toPx() * fadeP
                                        }
                                    }
                                },
                                transitionSpec = {
                                    (slideInVertically(tween(240)) { it / 2 } + fadeIn(tween(200))) togetherWith
                                        (slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(160)))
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
                                    coverTinted = wideStyle,
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.width(if (wideStyle) 4.dp else 2.dp))
            val playTint = if (wideStyle) Color.White else MaterialTheme.colorScheme.onSurface
            val playDesc = stringResource(if (playing) R.string.ft_pause else R.string.ft_play)
            IconButton(
                onClick = actions::togglePlay,
                modifier = Modifier
                    .size(if (wideStyle) 52.dp else 48.dp)
                    .graphicsLayer {
                        val p = playerExpandProgress().coerceIn(0f, 1f)
                        val fadeP = if (p <= 0.001f) 0f else (p / 0.30f).coerceIn(0f, 1f)
                        alpha = 1f - fadeP
                        if (fadeP > 0f) {
                            translationY = 22.dp.toPx() * fadeP
                        }
                    }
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
                        tint = playTint,
                    )
                }
            }
        }
        // Subtle hairline progress indicator flush inside the bottom edge (drawn without per-tick re-layout).
        val progressColor = if (wideStyle) Color.White else MaterialTheme.colorScheme.onSurface
        MiniPlayerProgressBar(
            fallbackPositionMs = playback.positionMs,
            durationMs = playback.durationMs,
            trackColor = progressColor.copy(alpha = 0.08f),
            fillColor = progressColor.copy(alpha = 0.58f),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.dp)
                .graphicsLayer {
                    val p = playerExpandProgress().coerceIn(0f, 1f)
                    alpha = if (p <= 0.001f) 1f else (1f - (p / 0.24f)).coerceIn(0f, 1f)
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
