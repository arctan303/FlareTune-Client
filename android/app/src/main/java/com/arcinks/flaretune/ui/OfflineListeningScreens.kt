package com.arcinks.flaretune.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.relatedAlbum
import com.arcinks.flaretune.offline.OfflineDownload
import com.arcinks.flaretune.offline.OfflineDownloadStatus
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.offline.OfflineLyricsStatus

@Composable
internal fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@Composable
internal fun CollectionDownloadButton(
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    FilledTonalIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp).testTag(tag),
    ) {
        Icon(ClientIcons.Download, stringResource(R.string.ft_offline_download))
    }
}

@Composable
internal fun LibraryDownloadEntry(onClick: () -> Unit) {
    SettingsActionRow(
        icon = ClientIcons.Download,
        title = stringResource(R.string.ft_offline_downloaded),
        tag = "library_downloads",
        onClick = onClick,
    )
}

@Composable
internal fun DownloadConfirmation(state: ClientUiState, actions: ClientActions) {
    val request = state.downloadPrompt ?: return
    val title = when (val target = request.target) {
        is DownloadTarget.Track -> target.song.title
        is DownloadTarget.Album -> target.album.title
        is DownloadTarget.Playlist -> target.playlist.name
        DownloadTarget.Favorites -> stringResource(R.string.ft_liked_songs)
    }
    val estimate = request.estimate
    val canDownload = !request.failed && estimate != null && estimate.downloadCount > 0 && estimate.hasEnoughSpace
    AlertDialog(
        onDismissRequest = { actions.dismissDownload(request.id) },
        modifier = Modifier.testTag("download_confirmation"),
        title = { Text(stringResource(R.string.ft_offline_download_title, title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                when {
                    request.failed -> Text(stringResource(R.string.ft_offline_estimate_failed))
                    estimate == null -> {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.ft_offline_estimating))
                    }
                    else -> {
                        if (estimate.downloadCount == 0) {
                            Text(stringResource(R.string.ft_offline_no_missing_downloads))
                        } else {
                            Text(pluralStringResource(R.plurals.ft_offline_download_count, estimate.downloadCount, estimate.downloadCount))
                            Text(stringResource(R.string.ft_offline_estimated_size, fileSize(estimate.totalBytes)))
                            Text(stringResource(R.string.ft_offline_available_space, fileSize(estimate.availableBytes)))
                            if (estimate.unknownSizeCount > 0) {
                                Text(pluralStringResource(R.plurals.ft_offline_unknown_sizes, estimate.unknownSizeCount, estimate.unknownSizeCount))
                            }
                            if (!estimate.hasEnoughSpace) {
                                Text(stringResource(R.string.ft_offline_status_no_space), color = MaterialTheme.colorScheme.error)
                            }
                        }
                        if (estimate.unsupportedCount > 0) {
                            Text(pluralStringResource(R.plurals.ft_offline_unsupported_count, estimate.unsupportedCount, estimate.unsupportedCount))
                        }
                        if (canDownload) Text(stringResource(R.string.ft_offline_wifi_policy))
                    }
                }
            }
        },
        confirmButton = {
            if (canDownload) Column(horizontalAlignment = Alignment.End) {
                TextButton(
                    onClick = { actions.confirmDownload(request.id, false) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("download_wifi"),
                ) { Text(stringResource(R.string.ft_offline_download_wifi)) }
                TextButton(
                    onClick = { actions.confirmDownload(request.id, true) },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("download_mobile_once"),
                ) { Text(stringResource(R.string.ft_offline_mobile_once)) }
            }
        },
        dismissButton = {
            TextButton(
                onClick = { actions.dismissDownload(request.id) },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(if (canDownload || estimate == null && !request.failed) R.string.ft_cancel else R.string.ft_close)) }
        },
    )
}

@Composable
internal fun OfflineHomePage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0 && state.offline.playableSongs.isNotEmpty()) listState.animateScrollToItem(0)
    }
    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("offline_home"),
        headerContent = {
            AccountAvatar(state, actions)
            Text(
                stringResource(R.string.ft_offline_on_device),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { topClearance ->
        val songs = state.offline.playableSongs
        OfflinePageBody {
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = topClearance, bottom = bottomInset),
            ) {
                if (songs.isEmpty()) item { OfflineEmpty(R.string.ft_offline_empty_local) }
                else item { OfflinePlayAll(songs, actions, Modifier.padding(horizontal = 16.dp)) }
                itemsIndexed(songs, key = { _, song -> song.id }) { index, _ ->
                    OfflineSongRow(songs, index, state, actions, loader)
                }
            }
        }
    }
}

@Composable
internal fun OfflineNetworkRequiredPage(state: ClientUiState, actions: ClientActions, topInset: Dp, onBack: (() -> Unit)? = null) {
    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize(),
        headerContent = {
            if (onBack == null) AccountAvatar(state, actions)
            else ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), onBack)
        },
    ) { topClearance ->
        Column(Modifier.padding(top = topClearance)) { OfflineEmpty(R.string.ft_offline_needs_network) }
    }
}

@Composable
internal fun OfflinePlaylistDetailPage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit = actions::closePlaylist,
) {
    val selected = state.selectedPlaylist ?: return
    val detail = state.offline.playlists.firstOrNull { it.playlist.id == selected.id }
    val summary = detail?.playlist ?: selected
    val entries = detail?.entries.orEmpty()
    val localTracks = remember(state.offline.playableSongs, entries) {
        val byId = state.offline.playableSongs.associateBy { it.id }
        entries.map { entry -> entry.song to byId[entry.song.id] }
    }
    val playable = remember(localTracks) { localTracks.mapNotNull { it.second } }
    val offlineLabel = stringResource(R.string.ft_offline_needs_network)
    CollectionDetailScaffold(
        kindLabel = stringResource(R.string.ft_playlist_label),
        title = summary.name,
        subtitle = summary.description.takeIf(String::isNotBlank),
        metaLine = pluralStringResource(R.plurals.ft_track_count, entries.size, entries.size),
        coverUrl = summary.customCoverUrl,
        previewCovers = summary.previewCovers,
        isFavorite = summary.kind == "favorite",
        fallbackIcon = ClientIcons.Music,
        loader = loader,
        topInset = topInset,
        bottomInset = bottomInset,
        testTag = "offline_playlist",
        backTag = "library_playlist_back",
        onBack = onBack,
        primaryActions = { OfflinePlayAll(playable, actions) },
        emptyMessage = stringResource(if (detail == null) R.string.ft_offline_needs_network else R.string.ft_listening_empty_playlist),
        isEmpty = entries.isEmpty(),
        listTestTag = "offline_playlist_members",
    ) {
        items(count = localTracks.size, key = { it }) { index ->
            val (metadata, song) = localTracks[index]
            SongRow(
                song = song ?: metadata,
                imageLoader = loader,
                current = song != null && song.id == state.playback.current?.id,
                playing = state.playback.playing,
                buffering = state.playback.buffering,
                clickEnabled = song != null,
                subtitleOverride = if (song == null) listOf(offlineLabel, metadata.artist).filter(String::isNotBlank).joinToString(" · ") else null,
                showMenu = song != null,
                modifier = Modifier.testTag("offline_member_${metadata.id}").semantics {
                    if (song == null) stateDescription = offlineLabel
                },
            ) {
                if (song != null) actions.playSongs(playable, localTracks.take(index).count { it.second != null })
            }
        }
    }
}

internal enum class DownloadsTab(val label: Int) {
    SONGS(R.string.ft_offline_tab_songs),
    ALBUMS(R.string.ft_offline_tab_albums),
    PLAYLISTS(R.string.ft_offline_tab_playlists),
    QUEUE(R.string.ft_offline_tab_queue),
}

internal data class DownloadedGroup(val id: String, val name: String, val artist: String?, val songs: List<Song>)

internal fun downloadedAlbumGroups(songs: List<Song>): List<DownloadedGroup> = songs
    .filter { it.relatedAlbum() != null || it.album.isNotBlank() }
    .groupBy { song -> song.relatedAlbum()?.id ?: "legacy:${song.artist.length}:${song.artist}${song.album}" }
    .map { (id, tracks) ->
        val song = tracks.first()
        val album = song.relatedAlbum()
        DownloadedGroup(id, album?.title?.ifBlank { song.album } ?: song.album, album?.artist ?: song.artist, tracks)
    }

internal fun downloadedPlaylistGroups(playlists: List<PlaylistDetail>, songs: List<Song>): List<DownloadedGroup> {
    val downloadsById = songs.associateBy { it.id }
    return playlists.mapNotNull { detail ->
        val tracks = detail.entries.mapNotNull { downloadsById[it.song.id] }
        tracks.takeIf(List<Song>::isNotEmpty)?.let {
            DownloadedGroup(detail.playlist.id, detail.playlist.name, null, it)
        }
    }
}

@Composable
internal fun DownloadsPage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
    initialTab: DownloadsTab = DownloadsTab.SONGS,
) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    var groupId by rememberSaveable { mutableStateOf<String?>(null) }
    val songs = state.offline.downloadedSongs
    val groups = remember(tab, songs, state.offline.playlists) {
        when (tab) {
            DownloadsTab.ALBUMS -> downloadedAlbumGroups(songs)
            DownloadsTab.PLAYLISTS -> downloadedPlaylistGroups(state.offline.playlists, songs)
            else -> emptyList()
        }
    }
    val group = groups.firstOrNull { it.id == groupId }
    val goBack = { if (groupId != null) groupId = null else onBack() }
    BackHandler(enabled = LocalSecondaryPageActive.current && groupId != null) { groupId = null }

    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("downloads_page"),
        headerContent = {
            ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), goBack, modifier = Modifier.testTag("downloads_back"))
            Text(
                group?.name ?: stringResource(R.string.ft_offline_downloaded),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { topClearance ->
        OfflinePageBody {
            DownloadContents(tab, topClearance, bottomInset, group, groups, state, actions, loader,
                onChangeTab = {
                    tab = it
                    groupId = null
                },
                onSelectGroup = { groupId = it },
            )
        }
    }
}

@Composable
private fun OfflinePageBody(content: @Composable () -> Unit) {
    Box(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
        contentAlignment = Alignment.TopCenter,
    ) { content() }
}

@Composable
private fun DownloadContents(
    tab: DownloadsTab,
    topClearance: Dp,
    bottomInset: Dp,
    group: DownloadedGroup?,
    groups: List<DownloadedGroup>,
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    onChangeTab: (DownloadsTab) -> Unit,
    onSelectGroup: (String) -> Unit,
) {
    LazyColumn(
        Modifier.widthIn(max = 720.dp).fillMaxSize(),
        contentPadding = PaddingValues(top = topClearance, bottom = bottomInset),
    ) {
        item("downloads_controls") {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.ft_offline_download_usage, fileSize(state.offline.downloadBytes)))
                state.offlineNotice?.let { Notice(it) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadsTab.entries.forEach { option ->
                        FilterChip(
                            selected = tab == option,
                            onClick = { onChangeTab(option) },
                            label = { Text(stringResource(option.label)) },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("downloads_${option.name.lowercase()}"),
                        )
                    }
                }
                if (tab == DownloadsTab.QUEUE && state.offline.downloads.any { it.lyricsStatus == OfflineLyricsStatus.PAUSED }) {
                    TextButton(
                        onClick = actions::retryOfflineLyrics,
                        enabled = state.offline.connected,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("download_retry_lyrics"),
                    ) { Text(stringResource(R.string.ft_offline_retry_lyrics)) }
                }
            }
        }
        when {
            tab == DownloadsTab.QUEUE -> {
                if (state.offline.downloads.isEmpty()) item { OfflineEmpty(R.string.ft_offline_empty_queue) }
                items(state.offline.downloads, key = { it.song.id }) { entry -> DownloadQueueRow(entry, actions) }
            }
            group != null || tab == DownloadsTab.SONGS -> {
                val visible = group?.songs ?: state.offline.downloadedSongs
                if (visible.isEmpty()) item { OfflineEmpty(R.string.ft_offline_empty_downloads) }
                if (visible.isNotEmpty()) {
                    item("downloaded_play_all") { OfflinePlayAll(visible, actions, Modifier.padding(horizontal = 16.dp)) }
                }
                itemsIndexed(visible, key = { _, song -> song.id }) { index, _ ->
                    OfflineSongRow(visible, index, state, actions, loader)
                }
            }
            else -> {
                if (groups.isEmpty()) item { OfflineEmpty(R.string.ft_offline_empty_downloads) }
                items(groups, key = { it.id }) { item ->
                    SettingsActionRow(
                        icon = if (tab == DownloadsTab.ALBUMS) ClientIcons.Disc else ClientIcons.Library,
                        title = item.name,
                        subtitle = item.artist?.takeIf(String::isNotBlank)
                            ?: pluralStringResource(R.plurals.ft_track_count, item.songs.size, item.songs.size),
                        tag = "downloaded_group_${item.id}",
                        titleMaxLines = 2,
                        onClick = { onSelectGroup(item.id) },
                    )
                }
            }
        }
    }
}

@Composable
private fun OfflineEmpty(label: Int) {
    Text(stringResource(label), Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun OfflinePlayAll(songs: List<Song>, actions: ClientActions, modifier: Modifier = Modifier) {
    Button(onClick = { actions.playSongs(songs) }, enabled = songs.isNotEmpty(), modifier = modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.ft_play_all))
    }
}

@Composable
private fun OfflineSongRow(songs: List<Song>, index: Int, state: ClientUiState, actions: ClientActions, loader: ImageLoader?) {
    val song = songs[index]
    SongRow(
        song = song,
        imageLoader = loader,
        current = state.playback.current?.id == song.id,
        playing = state.playback.playing,
        buffering = state.playback.buffering,
        modifier = Modifier.testTag("offline_song_${song.id}"),
    ) { actions.playSongs(songs, index) }
}

@Composable
private fun DownloadQueueRow(entry: OfflineDownload, actions: ClientActions) {
    val status = entry.status
    val total = entry.totalBytes?.takeIf { it > 0 }
    var pendingDelete by rememberSaveable(entry.song.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("download_queue_${entry.song.id}"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(entry.song.title, style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.ft_offline_audio_status, stringResource(downloadStatusLabel(status))),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        if (status == OfflineDownloadStatus.DOWNLOADING) {
            if (total == null) LinearProgressIndicator(Modifier.fillMaxWidth())
            else LinearProgressIndicator(progress = { (entry.downloadedBytes.toDouble() / total).coerceIn(0.0, 1.0).toFloat() }, modifier = Modifier.fillMaxWidth())
        }
        if (entry.downloadedBytes > 0 || total != null) {
            val completed = fileSize(entry.downloadedBytes)
            val size = if (total == null) completed else stringResource(R.string.ft_offline_progress_size, completed, fileSize(total))
            Text(size, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(
            stringResource(R.string.ft_offline_lyric_status, stringResource(lyricsStatusLabel(entry.lyricsStatus))),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            when (status) {
                OfflineDownloadStatus.QUEUED, OfflineDownloadStatus.WAITING_WIFI,
                OfflineDownloadStatus.WAITING_NETWORK, OfflineDownloadStatus.DOWNLOADING -> {
                    DownloadQueueAction(R.string.ft_pause, "download_pause") { actions.pauseDownload(entry.song.id) }
                    if (status == OfflineDownloadStatus.WAITING_WIFI) {
                        DownloadQueueAction(R.string.ft_offline_mobile_once, "download_retry_mobile") { actions.retryDownload(entry.song.id, true) }
                    }
                }
                OfflineDownloadStatus.PAUSED, OfflineDownloadStatus.FAILED, OfflineDownloadStatus.NO_SPACE -> {
                    DownloadQueueAction(R.string.ft_retry, "download_retry") { actions.retryDownload(entry.song.id) }
                }
                OfflineDownloadStatus.COMPLETE -> Unit
            }
            if (status == OfflineDownloadStatus.COMPLETE) {
                DownloadQueueAction(R.string.ft_offline_delete_download, "download_delete") { pendingDelete = true }
            } else {
                DownloadQueueAction(R.string.ft_offline_cancel_download, "download_cancel") { actions.cancelDownload(entry.song.id) }
            }
        }
    }
    if (pendingDelete && status == OfflineDownloadStatus.COMPLETE) {
        OfflineDeleteDownloadDialog(entry.song, onDismiss = { pendingDelete = false }) { actions.deleteDownload(entry.song.id) }
    }
}

@Composable
internal fun OfflineDeleteDownloadDialog(song: Song, onDismiss: () -> Unit, onDelete: () -> Unit) {
    OfflineStorageConfirmation(
        title = stringResource(R.string.ft_offline_delete_download),
        description = stringResource(R.string.ft_offline_delete_download_body, song.title),
        confirmLabel = stringResource(R.string.ft_offline_delete_download),
        tag = "confirm_download_delete",
        onDismiss = onDismiss,
        onConfirm = onDelete,
    )
}

@Composable
private fun DownloadQueueAction(label: Int, tag: String, action: () -> Unit) {
    TextButton(onClick = action, modifier = Modifier.heightIn(min = 48.dp).testTag(tag)) { Text(stringResource(label)) }
}

internal fun downloadStatusLabel(status: OfflineDownloadStatus): Int = when (status) {
    OfflineDownloadStatus.QUEUED -> R.string.ft_offline_status_queued
    OfflineDownloadStatus.WAITING_WIFI -> R.string.ft_offline_status_waiting_wifi
    OfflineDownloadStatus.WAITING_NETWORK -> R.string.ft_offline_status_waiting_network
    OfflineDownloadStatus.DOWNLOADING -> R.string.ft_offline_status_downloading
    OfflineDownloadStatus.PAUSED -> R.string.ft_paused
    OfflineDownloadStatus.FAILED -> R.string.ft_offline_status_failed
    OfflineDownloadStatus.NO_SPACE -> R.string.ft_offline_status_no_space
    OfflineDownloadStatus.COMPLETE -> R.string.ft_offline_status_complete
}

internal fun lyricsStatusLabel(status: OfflineLyricsStatus): Int = when (status) {
    OfflineLyricsStatus.QUEUED -> R.string.ft_offline_status_queued
    OfflineLyricsStatus.PENDING -> R.string.ft_offline_lyrics_pending
    OfflineLyricsStatus.PAUSED -> R.string.ft_paused
    OfflineLyricsStatus.COMPLETE -> R.string.ft_offline_lyrics_complete
    OfflineLyricsStatus.FAILED -> R.string.ft_offline_lyrics_failed
}
