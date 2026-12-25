package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.AccountHistory
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlayStats
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song

internal data class CatalogSlice(
    val revision: Long? = null,
    val nextCursor: String? = null,
    val nextOffset: Int = 0,
    val capped: Boolean = false,
)

internal const val PERSONAL_CATALOG = "personal"
internal fun playlistCatalogKey(id: String) = "playlist:$id"

/** Pure in-memory session cache for tab/language switching and sync-revision diffing (never written to disk). */
internal data class SessionBrowsingCache(
    val songsByLanguage: Map<String, List<Song>> = emptyMap(),
    val albumsByLanguage: Map<String, List<Album>> = emptyMap(),
    val artistsByLanguage: Map<String, List<Artist>> = emptyMap(),
    val playlists: List<PlaylistSummary>? = null,
    val playlistShelf: PlaylistShelf? = null,
    val personalLibrary: PersonalLibrary? = null,
    val personalLibraryUnsupported: Boolean = false,
    val playlistDetails: List<PlaylistDetail> = emptyList(),
    val albumDetails: Map<String, AlbumDetail> = emptyMap(),
    val artistDetails: Map<String, ArtistDetail> = emptyMap(),
    val homeLibrarySongs: List<Song> = emptyList(),
    val discoverySongs: List<Song> = emptyList(),
    val continueListeningSongs: List<Song> = emptyList(),
    val continueListeningPlaylists: List<PlaylistSummary> = emptyList(),
    val continueListeningArtists: List<Artist> = emptyList(),
    val continueListeningUpdatedAtMs: Long? = null,
    val homePlayStats: PlayStats? = null,
    val playStats: PlayStats? = null,
    val accountHistory: AccountHistory? = null,
    val historyCatalogRevision: Long? = null,
    val observedSync: AccountSyncState? = null,
    val syncCheckedAtMs: Long? = null,
    val appliedLibraryRevision: Long? = null,
    val artistGroups: List<ArtistGroup> = emptyList(),
    val artistGroupsRevision: Long? = null,
    val catalogSlices: Map<String, CatalogSlice> = emptyMap(),
) {
    fun hasRecentContinueListening(nowMs: Long, ttlMs: Long = 24L * 60 * 60 * 1000L): Boolean {
        val updated = continueListeningUpdatedAtMs ?: return false
        return nowMs >= updated && nowMs - updated < ttlMs &&
            (continueListeningSongs.isNotEmpty() || continueListeningPlaylists.isNotEmpty() || continueListeningArtists.isNotEmpty())
    }
}
