package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.offline.OfflineMediaRepository
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.DownloadTarget

internal fun OfflineLibraryState.withoutActiveCatalog() = OfflineLibraryState(
    connected = connected, wifi = wifi, cacheEnabled = cacheEnabled, cacheLimitBytes = cacheLimitBytes, retained = retained,
)

internal fun ClientUiState.showCachedPlaylist(playlist: PlaylistSummary, offline: OfflineLibraryState): ClientUiState {
    val detail = offline.playlists.firstOrNull { it.playlist.id == playlist.id }
    val previousEntries = if (detail == null && selectedPlaylist?.id == playlist.id) {
        selectedPlaylistEntries.map { it.copy(song = it.song.copy(audioUrl = "")) }
    } else emptyList()
    return copy(
        selectedPlaylist = detail?.playlist ?: playlist,
        playlistSongs = detail?.songs.orEmpty(),
        selectedPlaylistEntries = detail?.entries ?: previousEntries,
        playlistLoading = false,
        playlistNotice = if (detail == null) ClientNotice.NETWORK else null,
    )
}

internal fun resolveDownloadTarget(
    target: DownloadTarget,
    owner: ActiveConnection,
    ui: ClientUiState,
    connected: Boolean,
): List<Song> = when (target) {
    is DownloadTarget.Track -> listOf(
        if (connected && OfflineMediaRepository.isSelfHosted(target.song)) owner.api.song(target.song.id) else target.song,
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
