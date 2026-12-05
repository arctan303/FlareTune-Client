package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.libraryRef
import com.arcinks.flaretune.model.mergeRevisions
import com.arcinks.flaretune.offline.OfflineBrowsingSnapshot
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.offline.OfflineMediaRepository
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.DownloadTarget

internal fun OfflineLibraryState.withoutActiveCatalog() = OfflineLibraryState(
    connected = connected, wifi = wifi, cacheEnabled = cacheEnabled, cacheLimitBytes = cacheLimitBytes, retained = retained,
)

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

internal fun ClientUiState.showCachedPlaylist(detail: PlaylistDetail): ClientUiState = copy(
    selectedPlaylist = detail.playlist,
    playlistSongs = detail.entries.map { it.song },
    selectedPlaylistEntries = detail.entries,
    playlistFromCache = true,
    playlistLoading = false,
    playlistNotice = null,
)

internal fun ClientUiState.withSavedBrowsing(saved: OfflineBrowsingSnapshot, connected: Boolean): ClientUiState {
    val favorite = saved.playlistDetails.firstOrNull { it.playlist.kind == "favorite" }
    val album = selectedAlbum?.let { saved.albumDetails[it.id] }
    val artist = selectedArtist?.let { saved.artistDetails[it.libraryRef().key] }
    val playlist = selectedPlaylist?.let { selected -> saved.playlistDetails.firstOrNull { it.playlist.id == selected.id } }
    val state = copy(
        playlists = saved.playlists ?: saved.playlistDetails.map { it.playlist },
        playlistShelf = saved.playlistShelf,
        personalLibrary = saved.personalLibrary.takeUnless { saved.personalLibraryUnsupported && connected },
        favoriteSongIds = favorite?.songIds.orEmpty().toSet(),
        favoriteSongs = favorite?.entries.orEmpty().map { it.song },
        latestFavoriteCoverUrl = favorite?.latestFavoriteCoverUrl(),
        songs = if (query.isBlank()) saved.songsByLanguage[songLanguage].orEmpty() else emptyList(),
        albums = saved.albumsByLanguage[albumLanguage].orEmpty(),
        artists = if (query.isBlank()) saved.artistsByLanguage[discoverLanguage].orEmpty() else emptyList(),
        homeLibrarySongs = saved.homeLibrarySongs,
        continueListeningSongs = saved.continueListeningSongs,
        discoverySongs = saved.discoverySongs,
        spotlightArtist = saved.spotlightArtist,
        languageCounts = saved.languageCounts,
        playStats = saved.homePlayStats,
        homePlayStats = saved.homePlayStats,
        artistLinks = saved.artistLinks,
        selectedAlbum = album?.album ?: selectedAlbum.takeIf { connected }, albumSongs = album?.songs.orEmpty(),
        albumLoading = connected && selectedAlbum != null && album == null,
        selectedArtist = artist?.artist ?: selectedArtist.takeIf { connected }, artistSongs = artist?.songs.orEmpty(),
        artistAliases = artist?.artistAliases.orEmpty(),
        artistAlbums = artist?.albums.orEmpty(), artistLoading = connected && selectedArtist != null && artist == null,
        selectedPlaylist = playlist?.playlist ?: selectedPlaylist.takeIf { connected },
        playlistLoading = connected && selectedPlaylist != null && playlist == null,
    )
    return if (playlist == null) state else state.showCachedPlaylist(playlist)
}

internal fun resolveDownloadTarget(
    target: DownloadTarget,
    owner: ActiveConnection,
    ui: ClientUiState,
    connected: Boolean,
): List<Song> = when (target) {
    is DownloadTarget.Track -> listOf(
        if (connected && OfflineMediaRepository.supportsOffline(target.song)) owner.api.song(target.song.id) else target.song,
    )
    is DownloadTarget.Album -> if (connected) owner.api.album(target.album.id).songs else ui.offline.playableSongs.filter { song ->
        if (song.albumId != null) song.albumId == target.album.id else song.album == target.album.title && song.artist == target.album.artist
    }
    is DownloadTarget.Playlist -> if (connected) owner.api.playlist(target.playlist.id).entries.map { it.song }
        else ui.offline.playlists.firstOrNull { it.playlist.id == target.playlist.id }?.entries.orEmpty().map { it.song }
    DownloadTarget.Favorites -> if (connected) {
        val favorite = ui.playlists.firstOrNull { it.kind == "favorite" }
            ?: owner.api.playlists().firstOrNull { it.kind == "favorite" }
        favorite?.let { owner.api.playlist(it.id).entries }.orEmpty().map { it.song }
    } else ui.offline.playlists.firstOrNull { it.playlist.kind == "favorite" }?.entries.orEmpty().map { it.song }
}
