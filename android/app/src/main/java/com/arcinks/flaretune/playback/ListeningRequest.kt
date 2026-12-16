package com.arcinks.flaretune.playback

import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import com.arcinks.flaretune.model.ListeningMode
import com.arcinks.flaretune.model.ListeningOrigin
import java.util.UUID

/** One token per explicit playback action. Every original queue member carries it,
 * so a skipped first track cannot lose the action and an insertion cannot inherit it. */
internal data class ListeningRequest(
    val origin: ListeningOrigin? = null,
    val token: String = UUID.randomUUID().toString(),
)

private const val KEY_REQUEST = "listening_request"
private const val KEY_KIND = "listening_origin_kind"
private const val KEY_ID = "listening_origin_id"

internal fun MediaItem.withListeningRequest(request: ListeningRequest?): MediaItem {
    if (request == null) return this
    val extras = mediaMetadata.extras?.let { Bundle(it) } ?: Bundle()
    extras.putString(KEY_REQUEST, request.token)
    request.origin?.let {
        extras.putString(KEY_KIND, it.kind)
        extras.putString(KEY_ID, it.id)
    }
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(extras).build()).build()
}

internal fun MediaItem.listeningRequest(): ListeningRequest? {
    val extras = mediaMetadata.extras ?: return null
    val token = extras.getString(KEY_REQUEST)?.takeIf { it.length in 1..64 } ?: return null
    val kind = extras.getString(KEY_KIND)
    val id = extras.getString(KEY_ID)
    val origin = if (kind == null || id == null) null else runCatching { ListeningOrigin(kind, id) }.getOrNull()
    return ListeningRequest(origin, token)
}

/** Consume a manual action at the qualification threshold, never on a page view or a seek. */
internal class ListeningAttribution {
    private val consumed = mutableSetOf<String>()
    private var repeat = false

    fun transition(reason: Int, activeRequests: (() -> Set<String>)? = null) {
        repeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
        if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED && activeRequests != null) {
            consumed.retainAll(activeRequests())
        }
    }

    fun qualified(request: ListeningRequest?): ListeningMode = when {
        request != null && consumed.add(request.token) -> ListeningMode.MANUAL
        repeat -> ListeningMode.REPEAT
        else -> ListeningMode.AUTO
    }
}
