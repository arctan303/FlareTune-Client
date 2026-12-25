package com.arcinks.flaretune.model

data class TrackCapabilities(
    val stream: Boolean = true,
    val seek: Boolean = true,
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
    val cataloged: Boolean? = null,
) {
    /** Membership metadata can exist even when a source is temporarily unavailable or disabled. */
    val canPlay: Boolean get() = availability.isAvailable && capabilities.stream && audioUrl.isNotBlank()

    val isLocalCatalogTrack: Boolean get() = id.startsWith("trk_loc_")

    /** Matches Web `canEditCatalogSong`: local tracks or any cataloged external track. */
    val canAdminEditCatalog: Boolean get() = id.startsWith("trk_loc_") || (cataloged == true && id.startsWith("trk_"))
}

data class SourceWarning(
    val source: String,
    val code: String? = null,
    val reason: String? = null,
    val message: String? = null,
) {
    val isTimeout: Boolean
        get() = listOfNotNull(code, reason, message).any {
            it.contains("timeout", ignoreCase = true) ||
                it.contains("timed out", ignoreCase = true) ||
                it.contains("超时")
        }
}

data class SongPage(
    val songs: List<Song>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val partialSources: Boolean = false,
    val capped: Boolean = false,
    val retryContinuation: Boolean = false,
    val nextCursor: String? = null,
    val sourceWarnings: List<SourceWarning> = emptyList(),
)
data class Account(
    val id: String,
    val username: String,
    val displayName: String,
    val avatarUrl: String? = null,
    val avatarRevision: Long = 0L,
    val role: String = "member",
) {
    val isAdmin: Boolean get() = role == "admin"
}

data class CatalogArtistDetail(
    val id: String,
    val originalName: String,
    val displayName: String,
    val updatedAt: String,
    val source: String? = null,
)

data class CatalogTrackDetail(
    val id: String,
    val title: String,
    val artist: String = "",
    val album: String = "",
    val language: String? = null,
    val updatedAt: String,
    val source: String? = null,
    val cataloged: Boolean = false,
    val coverUrl: String? = null,
    val customCover: Boolean = false,
    val artists: List<SongArtist> = emptyList(),
    val artistId: String? = null,
    val albumId: String? = null,
) {
    val isLocal: Boolean get() = id.startsWith("trk_loc_")
    val canEditRelations: Boolean get() = isLocal || cataloged
}

data class CatalogArtistCredit(val id: String? = null, val keepIndex: Int? = null)

data class CatalogTrackPatch(
    val title: String? = null,
    val artist: String? = null,
    val artistIds: List<String>? = null,
    val artistCredits: List<CatalogArtistCredit>? = null,
    val album: String? = null,
    val albumId: String? = null,
    val updateAlbumId: Boolean = false,
    val language: String? = null,
    val updateLanguage: Boolean = false,
    val coverRef: String? = null,
    val updateCoverRef: Boolean = false,
    val expectedUpdatedAt: String,
)

data class CatalogEntityCandidate(
    val id: String,
    val name: String,
    val subtitle: String? = null,
    val source: String = "local",
    val keepIndex: Int? = null,
)
data class AuthSession(val account: Account, val mustChangePassword: Boolean)
enum class ClientNotice {
    INVALID_URL, NOT_READY, SERVER_UPGRADE_REQUIRED, SERVER_INCOMPATIBLE, CLIENT_UPDATE_REQUIRED,
    NETWORK, INVALID_LOGIN, SESSION_EXPIRED, ACCOUNT_DISABLED, ACCOUNT_DELETED,
    PASSWORD_CHANGED, CURRENT_PASSWORD_INCORRECT,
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
    val sourceWarnings: List<SourceWarning> = emptyList(),
)

data class AlbumDetail(val album: Album, val songs: List<Song>)
