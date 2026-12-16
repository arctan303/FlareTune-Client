package com.arcinks.flaretune

import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.mergeRevisions

internal fun PersonalLibrary.withoutPlaylists(ids: Set<String>): PersonalLibrary = copy(
    items = items.filterNot { it.ref.kind == LibraryItemKind.PLAYLIST && it.ref.id in ids },
)

internal fun PlaylistDetail.mergeDetail(incoming: PlaylistDetail): PlaylistDetail {
    val members = if (incoming.playlist.revision >= playlist.revision) incoming else this
    return members.copy(playlist = playlist.mergeRevisions(incoming.playlist))
}

internal fun Exception.isBrowsingUnavailable(): Boolean = this is ApiFailure && (
    failure == Failure.NETWORK || failure == Failure.NOT_READY ||
        (failure == Failure.REQUEST && httpStatus in setOf(502, 503, 504) && code != "phase_not_ready")
    )

internal class BrowsePages<T, K>(private val key: (T) -> K) {
    private val received = linkedMapOf<K, T>()

    fun clear() = received.clear()

    fun merge(current: List<T>, page: List<T>, reset: Boolean, preserveCached: Boolean): List<T> {
        if (reset) clear()
        page.distinctBy(key).forEach { received[key(it)] = it }
        val fresh = received.values.toList()
        return if (preserveCached) (fresh + current).distinctBy(key) else fresh
    }
}

internal fun PlaylistDetail.latestFavoriteCoverUrl(): String? =
    entries.maxWithOrNull(compareBy<PlaylistSong> { it.addedAt }.thenBy { it.sortOrder })?.song?.coverUrl
