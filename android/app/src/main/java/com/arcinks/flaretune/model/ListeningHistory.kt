package com.arcinks.flaretune.model

private val historyObjectId = Regex("[a-zA-Z0-9_-]{1,256}")

private fun validOrigin(kind: String, id: String) = historyObjectId.matches(id) && when (kind) {
    "artist" -> id.startsWith("art_")
    "album" -> id.startsWith("alb_")
    "playlist" -> true
    else -> false
}

/** Only an explicit collection action with a registered object ID can supply an origin. */
data class ListeningOrigin(val kind: String, val id: String) {
    init { require(validOrigin(kind, id)) }
}

internal fun listeningOriginOf(kind: String, id: String?): ListeningOrigin? =
    id?.takeIf { validOrigin(kind, it) }?.let { ListeningOrigin(kind, it) }

internal fun Artist.listeningOrigin(): ListeningOrigin? = listeningOriginOf("artist", canonicalArtistId ?: id)

internal fun Album.listeningOrigin(): ListeningOrigin? = listeningOriginOf("album", id)

internal fun PlaylistSummary.listeningOrigin(): ListeningOrigin? = listeningOriginOf("playlist", id)

enum class ListeningMode(val wire: String) {
    MANUAL("manual"), AUTO("auto"), REPEAT("repeat")
}

data class ListeningRecord<T>(
    val item: T,
    val playedAt: Long,
    val playCount: Long,
    val manualCount: Long,
    val lastManualAt: Long?,
    val lastEventId: String,
)

data class ListeningCollection(
    val kind: String,
    val id: String,
    val title: String,
    val artist: String = "",
    val source: String? = null,
    val coverUrl: String? = null,
    val playlistKind: String? = null,
)

data class AccountHistory(
    val revision: Long,
    val tracks: List<ListeningRecord<Song>> = emptyList(),
    val artists: List<ListeningRecord<Artist>> = emptyList(),
    val collections: List<ListeningRecord<ListeningCollection>> = emptyList(),
)

enum class HistoryKind(val wire: String) {
    TRACK("track"), ARTIST("artist"), ALBUM("album"), PLAYLIST("playlist"), COLLECTION("collection"), ALL("all")
}
