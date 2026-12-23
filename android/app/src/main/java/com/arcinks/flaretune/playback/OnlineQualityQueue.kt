package com.arcinks.flaretune.playback

import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.isNetworkMediaUrl
import com.arcinks.flaretune.model.stripOnlineAudioQuality
import com.arcinks.flaretune.model.withOnlineAudioQuality

/** Applies the new tier to one queued item while keeping the stored `audio_url` clean. */
internal fun MediaItem.withOnlineQuality(quality: OnlineAudioQuality): MediaItem? {
    val song = song()
    val currentUri = localConfiguration?.uri?.toString() ?: return null
    if (!isNetworkMediaUrl(currentUri)) return null
    val clean = stripOnlineAudioQuality(song.audioUrl.ifBlank { currentUri })
    val next = withOnlineAudioQuality(clean, song, quality)
    if (next == currentUri) return null
    return buildUpon().setUri(next).build()
}

/**
 * Rewrites only unplayed queue entries (everything except `currentMediaItemIndex`), so the
 * active track keeps its source, position and Range seeks while the next track picks up the
 * newly selected tier immediately.
 */
internal fun rewriteQueuedMediaItems(player: Player, quality: OnlineAudioQuality): Int {
    val current = player.currentMediaItemIndex
    var changed = 0
    for (index in 0 until player.mediaItemCount) {
        if (index == current) continue
        val updated = player.getMediaItemAt(index).withOnlineQuality(quality) ?: continue
        player.replaceMediaItem(index, updated)
        changed++
    }
    return changed
}
