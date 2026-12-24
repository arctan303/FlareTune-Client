package com.arcinks.flaretune.model

/** Host listening DTOs. Revisions, image-slot revisions and server acknowledgements stay distinct. */
data class ShelfItem(val id: String, val kind: String = "member")
data class PlaylistShelf(val revision: Long, val updatedAt: Long = 0, val items: List<ShelfItem> = emptyList())

enum class LibraryItemKind(val wire: String) {
    PLAYLIST("playlist"), ALBUM("album"), ARTIST("artist"),
}

data class LibraryItemRef(val kind: LibraryItemKind, val id: String, val source: String? = null) {
    val key: String get() = "${kind.wire}:$id"
}

data class LibraryItem(
    val ref: LibraryItemRef,
    val title: String?,
    val subtitle: String?,
    val coverUrl: String?,
    val addedAt: Long?,
)

data class PersonalLibrary(val revision: Long, val items: List<LibraryItem>) {
    fun hasItem(ref: LibraryItemRef) = items.any { it.ref.key == ref.key }
}

internal fun Album.libraryRef() = LibraryItemRef(LibraryItemKind.ALBUM, id, source)

internal fun Artist.libraryRef(): LibraryItemRef {
    val target = canonicalArtistId ?: id ?: name
    val resolvedSource = if (isGroupArtistId(target)) null else canonicalSource ?: source
    return LibraryItemRef(LibraryItemKind.ARTIST, target, resolvedSource)
}
data class PlaylistTarget(val playlistId: String, val expectedRevision: Long)
data class PlaylistMutationResult(
    val playlist: PlaylistSummary,
    val detail: PlaylistDetail? = null,
    val shelf: PlaylistShelf? = null,
    val outcome: String = "applied",
)
data class PlaylistDeleteResult(val outcome: String, val deletedPlaylistId: String, val shelf: PlaylistShelf)
data class PlaylistTargetResult(
    val playlistId: String,
    val outcome: String,
    val addedSongIds: List<String> = emptyList(),
    val noopSongIds: List<String> = emptyList(),
    val revision: Long? = null,
    val error: String? = null,
)
data class PlaylistAddResult(val outcome: String, val results: List<PlaylistTargetResult>, val affectedPlaylistIds: List<String>)
data class ShelfMutationResult(val outcome: String, val shelf: PlaylistShelf)
data class MusicFailureDetails(
    val playlist: PlaylistSummary? = null,
    val shelf: PlaylistShelf? = null,
    val missingSongIds: List<String> = emptyList(),
)
data class FavoriteMembership(val favorite: PlaylistSummary, val songIds: Set<String>)

data class ArtistPhotoAttribution(val credit: String?, val license: String, val licenseUrl: String?, val pageUrl: String)

data class Artist(
    val name: String,
    val songCount: Int = 0,
    val albumCount: Int = 0,
    val photoUrl: String? = null,
    val coverUrl: String? = null,
    val id: String? = null,
    val knownSongCount: Int? = songCount,
    val knownAlbumCount: Int? = albumCount,
    val source: String? = null,
    val photoAttribution: ArtistPhotoAttribution? = null,
    val thumbnailUrl: String? = null,
    val canonicalArtistId: String? = null,
    val canonicalSource: String? = null,
    val merged: Boolean = false,
    val sources: List<String> = emptyList(),
) {
    val isMergedMultiSource: Boolean get() = merged || sources.distinct().size > 1
}

/** A legacy detail response echoes the requested ID, even when the visible artist has changed. */
internal fun Artist.canonicalDisplay(aliases: List<Artist> = emptyList()): Artist {
    val target = canonicalArtistId?.takeIf(::validOpaqueEntityId) ?: return this
    val resolvedSource = canonicalSource ?: aliases.firstOrNull { it.id == target }?.source
    return copy(id = target, source = if (isGroupArtistId(target)) null else resolvedSource ?: source)
}

private val localArtistPhotoIdPattern = Regex("art_loc_[A-Za-z0-9_-]{1,120}")
private val opaqueArtistIdPattern = Regex("art_[A-Za-z0-9_-]{1,252}")

internal fun String.isLocalArtistPhotoId(): Boolean = localArtistPhotoIdPattern.matches(this)

/** Any registered non-local, non-group artist ID (`art_<source>_...`). */
internal fun String.isExternalArtistId(): Boolean =
    opaqueArtistIdPattern.matches(this) && !startsWith("art_loc_") && !isGroupArtistId(this)

internal fun Artist.localPhotoId(): String? = id?.takeIf { it.isLocalArtistPhotoId() }

internal fun Artist.preferredArtistCover(): String? =
    photoUrl?.takeIf(String::isNotBlank) ?: coverUrl?.takeIf(String::isNotBlank) ?: thumbnailUrl?.takeIf(String::isNotBlank)

data class ArtistPage(
    val artists: List<Artist>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val total: Int = 0,
    val capped: Boolean = false,
    val nextCursor: String? = null,
    val sourceWarnings: List<SourceWarning> = emptyList(),
)
data class ArtistDetail(
    val artist: Artist,
    val songs: List<Song>,
    val nextOffset: Int,
    val hasMore: Boolean,
    val capped: Boolean = false,
    val albums: List<Album> = emptyList(),
    val nextCursor: String? = null,
    val artistAliases: List<Artist> = emptyList(),
    val group: ArtistGroup? = null,
)
data class ArtistLinkIndex(
    val revision: Long,
    val links: Map<String, String>,
    val artists: List<Artist> = emptyList(),
    val groups: Map<String, ArtistGroup> = emptyMap(),
)
data class SpotlightArtist(val artist: String, val songCount: Int, val songs: List<Song>, val photoUrl: String? = null, val coverUrl: String? = null)
data class RankedSong(val song: Song, val playCount: Long, val lastPlayedAt: Long)
data class PlayStatsWindow(val days: Int, val fromMs: Long, val toMs: Long)

data class PlayStats(
    val songs: List<RankedSong> = emptyList(),
    val playCounts: Map<String, Long>? = null,
    val totalPlays: Long? = null,
    val totalUniqueSongs: Int? = null,
    val summaryOnly: Boolean = false,
    val window: PlayStatsWindow? = null,
)
data class PlayEvent(
    val eventId: String,
    val songId: String,
    val playedAt: Long,
    val mode: ListeningMode? = null,
    val origin: ListeningOrigin? = null,
)
data class PlayEventReceipt(
    val recorded: Int,
    val acceptedEventIds: List<String>,
    val deferredEventIds: List<String> = emptyList(),
    val rejectedEventIds: List<String> = emptyList(),
    val historyRevision: Long? = null,
)

data class UserImage(val id: String, val url: String, val width: Int, val height: Int, val byteSize: Int)
data class ImageSlot(val imageId: String? = null, val url: String? = null, val revision: Long = 0)

data class ArtistPhoto(val url: String, val artistName: String? = null, val type: String? = null, val label: String? = null,
    val source: String? = null, val sourceName: String? = null, val width: Int? = null, val height: Int? = null,
    val isRealArtist: Boolean? = null, val is169: Boolean? = null, val attribution: ArtistPhotoAttribution? = null)
data class ArtistPhotos(val artist: String, val artistNames: List<String>, val primary: String?, val photos: List<ArtistPhoto>)
