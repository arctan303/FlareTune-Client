package com.arcinks.flaretune.playback

import android.content.Context
import androidx.media3.common.AudioAttributes
import androidx.media3.common.Player
import androidx.media3.common.audio.AudioFocusManager
import androidx.media3.common.util.UnstableApi

/** Owns one Media3 focus request across both renderers and swaps. */
@androidx.annotation.OptIn(markerClass = [UnstableApi::class])
internal class PlaybackAudioFocus(
    context: Context,
    attributes: AudioAttributes,
    private val transport: PersistentTransportPlayer,
    private val onDuck: (Float) -> Unit,
    private val cancelTransition: () -> Unit,
) : AudioFocusManager.PlayerControl, AutoCloseable {
    private val manager = AudioFocusManager(context, transport.applicationLooper, this).apply {
        setAudioAttributes(attributes)
    }
    var suspended = false
        private set
    private var wantsPlayback = false

    fun request(play: Boolean) {
        val primary = transport.delegateExoPlayer ?: return
        wantsPlayback = play
        if (!play || primary.currentMediaItem == null) {
            suspended = false
            if (!play) manager.updateAudioFocus(false, primary.playbackState)
            primary.playWhenReady = play
            return
        }
        val state = primary.playbackState.takeUnless { it == Player.STATE_IDLE } ?: Player.STATE_BUFFERING
        executePlayerCommand(manager.updateAudioFocus(true, state))
    }

    override fun setVolumeMultiplier(volumeMultiplier: Float) = onDuck(volumeMultiplier)

    override fun executePlayerCommand(playerCommand: Int) {
        val primary = transport.delegateExoPlayer ?: return
        if (!wantsPlayback) return
        suspended = playerCommand == AudioFocusManager.PLAYER_COMMAND_WAIT_FOR_CALLBACK
        if (playerCommand == AudioFocusManager.PLAYER_COMMAND_PLAY_WHEN_READY) {
            if (primary.currentMediaItem != null && primary.playbackState == Player.STATE_IDLE) primary.prepare()
            primary.play()
        } else {
            if (!suspended) wantsPlayback = false
            cancelTransition()
            primary.pause()
        }
        transport.invalidateSystemMetadata()
    }

    fun stopped() {
        wantsPlayback = false
        suspended = false
        manager.updateAudioFocus(false, Player.STATE_IDLE)
    }

    override fun close() {
        wantsPlayback = false
        suspended = false
        manager.release()
    }
}
