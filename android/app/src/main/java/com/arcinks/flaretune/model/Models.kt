package com.arcinks.flaretune.model

data class TrackCapabilities(
    val stream: Boolean = true,
    val seek: Boolean = true,
    val cacheable: Boolean = true,
    val offline: Boolean = true,
)

enum class AvailabilityStatus(val wire: String) {
    AVAILABLE("available"),
    SOURCE_DISABLED("source_disabled"),
    AUTH_EXPIRED("auth_expired"),
    TEMPORARILY_UNAVAILABLE("temporarily_unavailable"),
    DELETED("deleted");

    companion object {
        fun fromWire(value: String?): AvailabilityStatus = when (value) {
            null, "", "available" -> AVAILABLE
            "source_disabled" -> SOURCE_DISABLED
            "auth_expired" -> AUTH_EXPIRED
            "temporarily_unavailable" -> TEMPORARILY_UNAVAILABLE
            "deleted" -> DELETED
            else -> TEMPORARILY_UNAVAILABLE
        }
    }
}

data class TrackAvailability(
    val status: AvailabilityStatus = AvailabilityStatus.AVAILABLE,
    val reason: String? = null,
) {
    val isAvailable: Boolean get() = status == AvailabilityStatus.AVAILABLE
}

data class Song(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val durationSeconds: Double = 0.0,
    val audioUrl: String,
    val coverUrl: String? = null,
    val language: String? = null,
    val source: String? = null,
    val artists: List<SongArtist> = emptyList(),
    val artistId: String? = null,
    val albumId: String? = null,
    val mediaType: String = "audio",
    val recordingVersion: String? = null,
    val capabilities: TrackCapabilities = TrackCapabilities(),
    val availability: TrackAvailability = TrackAvailability(),
    val audioSizeBytes: Long? = null,
    val audioSha256: String? = null,
    val trackGainDb: Double? = null,
    val trackPeak: Double? = null,
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
) {
    /** Membership metadata can exist even when a source is temporarily unavailable or disabled. */
    val canPlay: Boolean get() = availability.isAvailable && capabilities.stream && audioUrl.isNotBlank()
}

data class SongPage(
    val songs: List<Song>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val partialSources: Boolean = false,
    val capped: Boolean = false,
    val retryContinuation: Boolean = false,
    val nextCursor: String? = null,
)
data class Account(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val avatarRevision: Long = 0L,
)
data class AuthSession(val account: Account, val csrfToken: String, val mustChangePassword: Boolean)
enum class ClientNotice {
    INVALID_URL, NOT_READY, NETWORK, INVALID_LOGIN, SESSION_EXPIRED, PASSWORD_CHANGED, CURRENT_PASSWORD_INCORRECT,
    REQUEST_FAILED, RATE_LIMITED, INVALID_RESPONSE, STORAGE_FAILED, PAGE_LIMIT,
    PLAYBACK_FAILED, SOME_SOURCES_UNAVAILABLE, FORBIDDEN,
    PLAYLIST_LIMIT, PLAYLIST_SONG_LIMIT, EXTERNAL_TRACK_BATCH_LIMIT, IMAGE_UPLOAD_LIMIT, IMAGE_TOO_LARGE,
    GOOGLE_UNAVAILABLE, GOOGLE_UNBOUND, GOOGLE_CANCELLED, GOOGLE_FAILED, GOOGLE_NO_BROWSER
}


data class Album(
    val id: String,
    val title: String,
    val artist: String,
    val coverUrl: String? = null,
    val trackCount: Int = 0,
    val knownTrackCount: Int? = trackCount,
    val source: String? = null,
    val artistId: String? = null,
)

data class AlbumPage(
    val albums: List<Album>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val capped: Boolean = false,
    val nextCursor: String? = null,
)

data class AlbumDetail(val album: Album, val songs: List<Song>)
