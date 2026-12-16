package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.AccountHistory
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ListeningCollection
import com.arcinks.flaretune.model.ListeningMode
import com.arcinks.flaretune.model.ListeningOrigin
import com.arcinks.flaretune.model.ListeningRecord
import com.arcinks.flaretune.model.PlayEvent
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.listeningOrigin
import com.arcinks.flaretune.model.relations

internal data class QualifiedPlay(val owner: HistoryIdentity, val event: PlayEvent, val song: Song)

internal fun AccountHistory.historyEntries(): List<HistoryEntry> = tracks.map { record ->
    val song = record.item
    HistoryEntry(song.id, song.title, song.artist, song.album, song.durationSeconds, song.language,
        record.playedAt, song.relations)
}

internal fun AccountHistory.artistEntries(): List<VisitedArtistEntry> = artists.map { record ->
    val artist = record.item
    VisitedArtistEntry(artist.id, artist.name, artist.source ?: "local", record.playedAt)
}

internal fun AccountHistory.collectionEntries(playlists: List<PlaylistSummary>): List<PlayedCollectionEntry> {
    val byId = playlists.associateBy { it.id }
    return collections.map { record ->
        val item = record.item
        val playlist = if (item.kind == "playlist") byId[item.id] else null
        PlayedCollectionEntry(
            if (item.kind == "playlist") PlayedCollectionType.PLAYLIST else PlayedCollectionType.ALBUM,
            item.id, playlist?.name ?: item.title, item.artist, playlist?.songCount ?: 0,
            item.source ?: "local", playlist?.kind ?: item.playlistKind ?: "regular", record.playedAt,
        )
    }
}

/**
 * Metadata captured at the explicit play command. A later page change or a single inserted
 * song cannot attribute the qualification to a different artist, album or playlist.
 */
internal class PlayingOrigin {
    private var artist: Artist? = null
    private var collection: ListeningCollection? = null

    fun capture(origin: ListeningOrigin?, person: Artist? = null, album: Album? = null, playlist: PlaylistSummary? = null) {
        if (origin == null) return
        artist = person?.takeIf { it.listeningOrigin() == origin }?.copy(id = origin.id)
        collection = when {
            album != null && origin == album.listeningOrigin() ->
                ListeningCollection("album", origin.id, album.title, album.artist, album.source, album.coverUrl)
            playlist != null && origin == playlist.listeningOrigin() ->
                ListeningCollection("playlist", origin.id, playlist.name, coverUrl = playlist.customCoverUrl, playlistKind = playlist.kind)
            else -> null
        }
    }

    /** The next authoritative server snapshot supersedes this in-memory view in full. */
    fun preview(history: AccountHistory, play: QualifiedPlay): AccountHistory {
        val event = play.event
        val origin = event.origin
        val person = artist?.takeIf { origin != null && it.listeningOrigin() == origin }
        val group = collection?.takeIf { origin?.kind == it.kind && origin.id == it.id }
        return history.copy(
            tracks = history.tracks.withPlay(play.song, event, 100) { it.id },
            artists = if (person == null) history.artists else history.artists.withPlay(person, event, 40) { it.id },
            collections = if (group == null) history.collections else history.collections.withPlay(group, event, 40) {
                it.kind to it.id
            },
        )
    }

    private fun <T> List<ListeningRecord<T>>.withPlay(
        item: T, event: PlayEvent, limit: Int, key: (T) -> Any?,
    ): List<ListeningRecord<T>> {
        val old = firstOrNull { key(it.item) == key(item) }
        if (old?.lastEventId == event.eventId || (old != null && old.playedAt > event.playedAt)) return this
        val manual = event.mode == ListeningMode.MANUAL
        val row = ListeningRecord(
            item, event.playedAt, (old?.playCount ?: 0L) + 1, (old?.manualCount ?: 0L) + if (manual) 1 else 0,
            if (manual) event.playedAt else old?.lastManualAt, event.eventId,
        )
        return (listOf(row) + filterNot { it === old }).take(limit)
    }
}
