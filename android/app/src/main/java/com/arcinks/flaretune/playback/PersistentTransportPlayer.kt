package com.arcinks.flaretune.playback

import androidx.media3.common.C
import androidx.media3.common.ForwardingSimpleBasePlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer.State
import androidx.media3.common.Timeline
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Keeps the system's standard previous/next controls present at music queue boundaries and
 * optionally transforms system-published [MediaMetadata] without mutating underlying [MediaItem]s.
 *
 * State and seeks use the same forwarding player, so MediaSession observes the same commands its
 * listeners receive. Queue order, shuffle/repeat and controller authorization remain unchanged.
 */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PersistentTransportPlayer(player: Player) : ForwardingSimpleBasePlayer(player) {
    internal val delegateExoPlayer: ExoPlayer? get() = getPlayer() as? ExoPlayer
    var recovery: PlaybackRecovery? = null
    var crossfade: PlaybackCrossfade? = null
    var focus: PlaybackAudioFocus? = null
    private var systemMetadataTransform: ((MediaItem?, MediaMetadata, Boolean) -> MediaMetadata)? = null

    fun setSystemMetadataTransform(transform: ((MediaItem?, MediaMetadata, Boolean) -> MediaMetadata)?) {
        systemMetadataTransform = transform
        invalidateState()
    }

    fun invalidateSystemMetadata() {
        invalidateState()
    }

    fun adoptPlayer(next: ExoPlayer) { setPlayer(next) }

    override fun getState(): State {
        val state = super.getState()
        val delegate = getPlayer()
        val commands = state.availableCommands.buildUpon()
        if (state.timeline.isEmpty) {
            commands.remove(Player.COMMAND_SEEK_TO_PREVIOUS).remove(Player.COMMAND_SEEK_TO_NEXT)
                .remove(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM).remove(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        } else {
            val index = state.currentMediaItemIndex.takeIf { it in 0 until state.timeline.windowCount } ?: 0
            val window = state.timeline.getWindow(index, Timeline.Window())
            // A newly selected finite audio item initially has a non-seekable placeholder timeline.
            // Exo still allows an indexed seek, so keep transport stable while its source resolves.
            val pendingFiniteAudio = window.isPlaceholder &&
                state.availableCommands.contains(Player.COMMAND_SEEK_TO_MEDIA_ITEM)
            if (!window.isLive && !delegate.isPlayingAd && (pendingFiniteAudio ||
                    state.availableCommands.contains(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM))) {
                // Advertise standard actions without inventing a previous/next item index.
                commands.add(Player.COMMAND_SEEK_TO_PREVIOUS).add(Player.COMMAND_SEEK_TO_NEXT)
            }
        }
        val builder = state.buildUpon().setAvailableCommands(commands.build())
        if (crossfade != null) builder.setVolume(1f)
        val resolvingSource = state.playerError.isPendingPlaybackSource()
        val waitingToPlay = state.playWhenReady && !state.timeline.isEmpty &&
            (resolvingSource || recovery?.isWaitingForNetwork == true)
        if (resolvingSource || waitingToPlay) builder.setPlayerError(null)
        if (waitingToPlay) builder.setPlaybackState(Player.STATE_BUFFERING)
        if (focus?.suspended == true && !state.timeline.isEmpty) {
            builder.setPlayWhenReady(true, Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS)
                .setPlaybackSuppressionReason(Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS)
        }
        val mappedMetadata = systemMetadataTransform?.invoke(
            delegate.currentMediaItem,
            state.currentMetadata,
            delegate.isPlaying,
        )
        if (mappedMetadata != null && mappedMetadata != state.currentMetadata) {
            builder.setPlaylist(state.timeline, state.currentTracks, mappedMetadata)
        }
        return builder.build()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        val delegate = getPlayer()
        recovery?.cancel()
        val pending = crossfade?.pendingManualIndex?.takeIf { it in 0 until delegate.currentTimeline.windowCount }
        val repeat = delegate.repeatMode.takeUnless { it == Player.REPEAT_MODE_ONE } ?: Player.REPEAT_MODE_OFF
        val adjacent = seekCommand in setOf(Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        val target = when (seekCommand) {
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> if (pending == null) {
                delegate.previousMediaItemIndex
            } else delegate.currentTimeline.getPreviousWindowIndex(pending, repeat, delegate.shuffleModeEnabled)
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> if (pending == null) {
                delegate.nextMediaItemIndex
            } else delegate.currentTimeline.getNextWindowIndex(pending, repeat, delegate.shuffleModeEnabled)
            else -> mediaItemIndex
        }
        if (pending != null && adjacent && target == C.INDEX_UNSET) return Futures.immediateVoidFuture()
        if (crossfade?.manualSeek(target, positionMs) == true) return Futures.immediateVoidFuture()
        crossfade?.invalidate()
        if (pending != null && adjacent) {
            delegate.seekToDefaultPosition(target)
        } else when (seekCommand) {
            Player.COMMAND_SEEK_TO_PREVIOUS, Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> {
                if (!delegate.currentTimeline.isEmpty && !delegate.isPlayingAd) {
                    if (delegate.hasPreviousMediaItem() || delegate.isCommandAvailable(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)) {
                        previousTrack(delegate)
                    } else if (delegate.isCommandAvailable(Player.COMMAND_SEEK_TO_MEDIA_ITEM)) {
                        delegate.seekTo(delegate.currentMediaItemIndex, 0)
                    }
                }
            }
            Player.COMMAND_SEEK_TO_NEXT, Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM -> {
                // Native navigation already applies shuffle and repeat-all. At the end, keep the
                // item/position/mode intact instead of silently wrapping or enabling repeat.
                if (!delegate.isPlayingAd && delegate.hasNextMediaItem()) delegate.seekToNextMediaItem()
            }
            else -> super.handleSeek(mediaItemIndex, positionMs, seekCommand)
        }
        if (delegate.playWhenReady && delegate.currentMediaItem != null && delegate.playbackState == Player.STATE_IDLE) {
            delegate.prepare()
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (!playWhenReady) {
            recovery?.cancel()
            crossfade?.invalidate()
        }
        val delegate = getPlayer()
        if (playWhenReady && delegate.currentMediaItem != null && delegate.playbackState == Player.STATE_IDLE) {
            recovery?.cancel()
            delegate.prepare()
        }
        val focus = focus ?: return super.handleSetPlayWhenReady(playWhenReady)
        focus.request(playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handlePrepare(): ListenableFuture<*> {
        recovery?.cancel()
        val delegate = getPlayer()
        if (!delegate.playWhenReady && delegate.currentMediaItem?.song()?.isPendingMedia() == true) {
            return Futures.immediateVoidFuture()
        }
        return super.handlePrepare()
    }

    override fun handleStop(): ListenableFuture<*> {
        recovery?.cancel()
        crossfade?.invalidate()
        focus?.stopped()
        return super.handleStop()
    }

    override fun handleSetMediaItems(items: List<MediaItem>, startIndex: Int, startPositionMs: Long): ListenableFuture<*> {
        recovery?.cancel()
        crossfade?.invalidate()
        return super.handleSetMediaItems(items, startIndex, startPositionMs)
    }
}
