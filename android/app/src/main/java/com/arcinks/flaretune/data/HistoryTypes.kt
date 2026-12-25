package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongRelations

data class HistoryIdentity(val origin: String, val accountId: String) {
    /** All per-account comparisons and disk keys use this canonical identity. */
    fun normalized(): HistoryIdentity {
        val canonical = InstanceAddress.parse(origin).origin
        if (!accountId.matches(Regex("[A-Za-z0-9_-]{1,128}"))) throw ApiFailure(Failure.STORAGE)
        return if (canonical == origin) this else copy(origin = canonical)
    }
}

/** Metadata only: transient media URLs and authentication never enter this type. */
data class HistoryEntry(
    val id: String,
    val title: String,
    val artist: String,
    val album: String,
    val durationSeconds: Double,
    val language: String? = null,
    val playedAt: Long,
    val relations: SongRelations = SongRelations(),
) {
    /** The caller must resolve current media through the active account before playing. */
    fun toSong(): Song = Song(
        id = id, title = title, artist = artist, album = album,
        durationSeconds = durationSeconds, language = language, audioUrl = "",
        source = relations.source, artists = relations.artists, artistId = relations.artistId, albumId = relations.albumId,
    )
}

/** Implementations must complete writes/removals before returning, or throw. */
interface HistoryStorage {
    fun read(key: String): String?
    fun write(key: String, value: String)
    fun remove(key: String)
}
