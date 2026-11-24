package com.arcinks.flaretune.ui

import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.relatedAlbum
import com.arcinks.flaretune.offline.OfflineDownload
import com.arcinks.flaretune.offline.OfflineDownloadStatus
import com.arcinks.flaretune.offline.OfflineLyricsStatus
import com.arcinks.flaretune.ui.theme.FlareTokens

@Composable
internal fun fileSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DownloadConfirmation(state: ClientUiState, actions: ClientActions) {
    val request = state.downloadPrompt ?: return
    val targetTitle = when (val target = request.target) {
        is DownloadTarget.Track -> target.song.title
        is DownloadTarget.Album -> target.album.title
        is DownloadTarget.Playlist -> target.playlist.displayName()
        DownloadTarget.Favorites -> stringResource(R.string.ft_liked_songs)
    }
    val estimate = request.estimate
    val canDownload = !request.failed && estimate != null && estimate.downloadCount > 0 && estimate.hasEnoughSpace
    val onWifi = state.offline.wifi
    val dismiss = { actions.dismissDownload(request.id) }

    BasicAlertDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 24.dp),
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().testTag("download_confirmation"),
        ) {
            Column(
                Modifier.padding(FlareTokens.SpaceXl),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(40.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            ClientIcons.Download,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Text(
                        text = stringResource(R.string.ft_offline_download_title, targetTitle),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }

                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when {
                        request.failed -> {
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    stringResource(R.string.ft_offline_estimate_failed),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        estimate == null -> {
                            LinearProgressIndicator(Modifier.fillMaxWidth().clip(CircleShape))
                            Text(
                                stringResource(R.string.ft_offline_estimating),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        else -> {
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = MaterialTheme.colorScheme.surfaceContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    if (estimate.downloadCount == 0) {
                                        Text(
                                            stringResource(R.string.ft_offline_no_missing_downloads),
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    } else {
                                        Text(
                                            pluralStringResource(
                                                R.plurals.ft_offline_download_count,
                                                estimate.downloadCount,
                                                estimate.downloadCount,
                                            ),
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                        Text(
                                            stringResource(R.string.ft_offline_estimated_size, fileSize(estimate.totalBytes)),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            stringResource(R.string.ft_offline_available_space, fileSize(estimate.availableBytes)),
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = if (estimate.hasEnoughSpace) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                        )
                                    }
                                    if (estimate.unknownSizeCount > 0) {
                                        Text(
                                            pluralStringResource(
                                                R.plurals.ft_offline_unknown_sizes,
                                                estimate.unknownSizeCount,
                                                estimate.unknownSizeCount,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (estimate.unsupportedCount > 0) {
                                        Text(
                                            pluralStringResource(
                                                R.plurals.ft_offline_unsupported_count,
                                                estimate.unsupportedCount,
                                                estimate.unsupportedCount,
                                            ),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }
                            }
                            if (estimate.downloadCount > 0 && !estimate.hasEnoughSpace) {
                                Text(
                                    stringResource(R.string.ft_offline_status_no_space),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            }
                            if (canDownload) {
                                Text(
                                    stringResource(if (onWifi) R.string.ft_offline_wifi_ready else R.string.ft_offline_mobile_policy),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (canDownload) {
                    if (onWifi) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TextButton(
                                onClick = dismiss,
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                            ) {
                                Text(stringResource(R.string.ft_cancel))
                            }
                            Button(
                                onClick = { actions.confirmDownload(request.id, false) },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("download_wifi"),
                            ) {
                                Text(stringResource(R.string.ft_offline_download_start))
                            }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = { actions.confirmDownload(request.id, false) },
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag("download_wifi"),
                            ) {
                                Text(stringResource(R.string.ft_offline_download_wifi))
                            }
                            OutlinedButton(
                                onClick = { actions.confirmDownload(request.id, true) },
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag("download_mobile_once"),
                            ) {
                                Text(stringResource(R.string.ft_offline_mobile_once))
                            }
                            TextButton(
                                onClick = dismiss,
                                modifier = Modifier.align(Alignment.End).heightIn(min = FlareTokens.TouchTargetMin),
                            ) {
                                Text(stringResource(R.string.ft_cancel))
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(
                            onClick = dismiss,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                        ) {
                            Text(stringResource(if (estimate == null && !request.failed) R.string.ft_cancel else R.string.ft_close))
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun OfflineHomePage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
    onOpenDownloads: (() -> Unit)? = null,
) {
    val listState = rememberLazyListState()
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) listState.animateScrollToItem(0)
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
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
    ) { topClearance ->
        val songs = state.offline.playableSongs
        val cachedPlaylists = state.offline.playlists
        OfflinePageBody {
            LazyColumn(
                state = listState,
                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                contentPadding = PaddingValues(top = topClearance + 4.dp, bottom = bottomInset),
            ) {
                item(key = "offline_banner") {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Column(
                            Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    ClientIcons.Offline,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    stringResource(R.string.ft_offline_mode_banner),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (onOpenDownloads != null) {
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = onOpenDownloads,
                                        shape = CircleShape,
                                        modifier = Modifier.heightIn(min = 40.dp),
                                    ) {
                                        Text(stringResource(R.string.ft_offline_open_downloads))
                                    }
                                    TextButton(
                                        onClick = actions::refresh,
                                        modifier = Modifier.heightIn(min = 40.dp),
                                    ) {
                                        Text(stringResource(R.string.ft_retry))
                                    }
                                }
                            }
                        }
                    }
                }
                if (cachedPlaylists.isNotEmpty()) {
                    item(key = "offline_cached_playlists_heading") {
                        Text(
                            stringResource(R.string.ft_offline_cached_playlists),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 8.dp),
                        )
                    }
                    item(key = "offline_cached_playlists") {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(cachedPlaylists, key = { it.playlist.id }) { detail ->
                                val pl = detail.playlist
                                val name = pl.displayName()
                                Column(
                                    Modifier.width(124.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { actions.openPlaylist(pl) }
                                        .padding(4.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    PlaylistCoverArt(
                                        name = name,
                                        customCoverUrl = pl.customCoverUrl,
                                        previewCovers = pl.previewCovers,
                                        isFavorite = pl.kind == "favorite",
                                        loader = loader,
                                        modifier = Modifier.size(116.dp),
                                        radius = 12.dp,
                                    )
                                    Text(
                                        name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                if (songs.isEmpty()) {
                    item(key = "offline_empty") {
                        OfflineEmpty(R.string.ft_offline_empty_local)
                    }
                } else {
                    item(key = "offline_play_all") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = { actions.playSongs(songs) },
                                shape = CircleShape,
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                            ) {
                                Icon(ClientIcons.Play, null, Modifier.size(18.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(R.string.ft_play_all))
                            }
                            if (songs.size > 1) {
                                FilledTonalIconButton(
                                    onClick = { actions.playSongs(songs, shuffle = true) },
                                    modifier = Modifier.size(FlareTokens.TouchTargetMin),
                                ) {
                                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(20.dp))
                                }
                            }
                        }
                    }
                }
                itemsIndexed(songs, key = { _, song -> song.id }) { index, _ ->
                    OfflineSongRow(songs, index, state, actions, loader)
                }
            }
        }
    }
}

@Composable
internal fun OfflineNetworkRequiredPage(
    state: ClientUiState,
    actions: ClientActions,
    topInset: Dp,
    bottomInset: Dp = 0.dp,
    title: String? = null,
    onOpenDownloads: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
) {
    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize(),
        headerContent = {
            if (onBack == null) AccountAvatar(state, actions)
            else ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), onBack)
            if (!title.isNullOrBlank()) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        },
    ) { topClearance ->
        Box(
            Modifier.fillMaxSize()
                .padding(top = topClearance, bottom = bottomInset, start = 24.dp, end = 24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.widthIn(max = 380.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Box(
                    Modifier.size(64.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ClientIcons.Offline,
                        contentDescription = null,
                        modifier = Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    stringResource(R.string.ft_offline_needs_network),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                )
                Text(
                    stringResource(R.string.ft_offline_network_browse_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedButton(
                        onClick = actions::refresh,
                        shape = CircleShape,
                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                    ) {
                        Text(stringResource(R.string.ft_retry))
                    }
                    if (onOpenDownloads != null) {
                        Button(
                            onClick = onOpenDownloads,
                            shape = CircleShape,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                        ) {
                            Text(stringResource(R.string.ft_offline_open_downloads))
                        }
                    }
                }
            }
        }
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
    val entries = detail?.entries ?: state.selectedPlaylistEntries.map { it.copy(song = it.song.copy(audioUrl = "")) }
    val playable = remember(entries) { entries.filter { it.canPlay }.map { it.song } }
    val offlineLabel = stringResource(R.string.ft_offline_needs_network)
    CollectionDetailScaffold(
        kindLabel = stringResource(R.string.ft_playlist_label),
        title = summary.displayName(),
        subtitle = summary.description.takeIf(String::isNotBlank),
        metaLine = pluralStringResource(R.plurals.ft_track_count, entries.size, entries.size),
        coverUrl = summary.customCoverUrl,
        previewCovers = summary.previewCovers,
        isFavorite = summary.kind == "favorite",
        fallbackIcon = if (summary.kind == "favorite") ClientIcons.Heart else ClientIcons.Music,
        loader = loader,
        topInset = topInset,
        bottomInset = bottomInset,
        testTag = "offline_playlist",
        backTag = "library_playlist_back",
        onBack = onBack,
        primaryActions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconButton(
                    onClick = { actions.playSongs(playable) },
                    enabled = playable.isNotEmpty(),
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp).testTag("playlist_play"),
                ) {
                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                }
                FilledTonalIconButton(
                    onClick = { actions.playSongs(playable, shuffle = true) },
                    enabled = playable.size > 1,
                    shape = CircleShape,
                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_shuffle"),
                ) {
                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                }
            }
        },
        emptyMessage = stringResource(if (detail == null) R.string.ft_offline_needs_network else R.string.ft_listening_empty_playlist),
        isEmpty = entries.isEmpty(),
        listTestTag = "offline_playlist_members",
    ) {
        items(count = entries.size, key = { it }) { index ->
            val entry = entries[index]
            val song = entry.song
            SongRow(
                song = song,
                imageLoader = loader,
                current = entry.canPlay && state.playback.current?.let {
                    song.id == it.id && song.audioVersion == it.audioVersion
                } == true,
                playing = state.playback.playing,
                buffering = state.playback.buffering,
                clickEnabled = entry.canPlay,
                subtitleOverride = if (!entry.canPlay) {
                    listOf(song.artist, offlineLabel).filter(String::isNotBlank).joinToString(" · ")
                } else null,
                showMenu = entry.canPlay,
                modifier = Modifier.testTag("offline_member_${song.id}").semantics {
                    if (!entry.canPlay) stateDescription = offlineLabel
                },
            ) {
                if (entry.canPlay) actions.playSongs(playable, entries.take(index).count { it.canPlay })
            }
        }
    }
}

internal enum class DownloadsTab(val label: Int) {
    SONGS(R.string.ft_offline_tab_songs),
    QUEUE(R.string.ft_offline_tab_queue),
}

internal data class DownloadedGroup(
    val id: String,
    val name: String,
    val artist: String?,
    val songs: List<Song>,
    val coverUrl: String? = songs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl,
    val previewCovers: List<String> = emptyList(),
    val isFavorite: Boolean = false,
)

internal fun downloadedPlaylistGroups(playlists: List<PlaylistDetail>, songs: List<Song>): List<DownloadedGroup> {
    val downloadsByVersion = songs.associateBy { it.id to it.audioVersion }
    return playlists.mapNotNull { detail ->
        val tracks = detail.songs.mapNotNull { downloadsByVersion[it.id to it.audioVersion] }
        tracks.takeIf(List<Song>::isNotEmpty)?.let {
            DownloadedGroup(
                id = detail.playlist.id,
                name = detail.playlist.name,
                artist = null,
                songs = it,
                coverUrl = detail.playlist.customCoverUrl,
                previewCovers = detail.playlist.previewCovers.ifEmpty {
                    it.mapNotNull { track -> track.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
                },
                isFavorite = detail.playlist.kind == "favorite",
            )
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
    var tab by rememberSaveable(initialTab) { mutableStateOf(initialTab) }
    val songs = state.offline.downloadedSongs
    val activeQueueCount = remember(state.offline.downloads) {
        state.offline.downloads.count {
            it.status != OfflineDownloadStatus.COMPLETE ||
                it.lyricsStatus == OfflineLyricsStatus.PAUSED ||
                it.lyricsStatus == OfflineLyricsStatus.PENDING
        }
    }
    val returnToSongsOnBack = initialTab == DownloadsTab.SONGS
    BackHandler(enabled = LocalSecondaryPageActive.current && returnToSongsOnBack && tab == DownloadsTab.QUEUE) {
        tab = DownloadsTab.SONGS
    }

    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds()) {
        val density = LocalDensity.current
        val forwardSign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val offsetPx = with(density) { (if (maxWidth >= 840.dp) 72.dp else 52.dp).roundToPx() } * forwardSign

        AnimatedContent(
            targetState = tab,
            modifier = Modifier.fillMaxSize(),
            transitionSpec = {
                secondaryPageTransition(
                    forward = targetState == DownloadsTab.QUEUE,
                    offsetPx = offsetPx,
                )
            },
            label = "downloads_tab_transition",
        ) { activeTab ->
            if (activeTab == DownloadsTab.SONGS) {
                val metaLine = listOfNotNull(
                    pluralStringResource(R.plurals.ft_listening_tracks_count, songs.size, songs.size),
                    fileSize(state.offline.downloadBytes).takeIf { state.offline.downloadBytes > 0L },
                ).joinToString(" · ")
                CollectionDetailScaffold(
                    kindLabel = stringResource(R.string.ft_offline_on_device),
                    title = stringResource(R.string.ft_offline_downloaded),
                    subtitle = null,
                    metaLine = metaLine,
                    isDownloaded = true,
                    loader = loader,
                    topInset = topInset,
                    bottomInset = bottomInset,
                    testTag = "downloads_page",
                    backTag = "downloads_back",
                    onBack = onBack,
                    headerExtraActions = {
                        TextButton(
                            onClick = { tab = DownloadsTab.QUEUE },
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("downloads_queue"),
                        ) {
                            Text(
                                if (activeQueueCount > 0) {
                                    "${stringResource(R.string.ft_offline_tab_queue)} ($activeQueueCount)"
                                } else {
                                    stringResource(R.string.ft_offline_tab_queue)
                                },
                                maxLines = 1,
                            )
                        }
                    },
                    primaryActions = {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FilledIconButton(
                                onClick = { actions.playSongs(songs) },
                                enabled = songs.isNotEmpty(),
                                shape = CircleShape,
                                modifier = Modifier.size(64.dp).testTag("downloads_play_all"),
                            ) {
                                Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                            }
                            FilledTonalIconButton(
                                onClick = { actions.playSongs(songs, shuffle = true) },
                                enabled = songs.size > 1,
                                shape = CircleShape,
                                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("downloads_shuffle"),
                            ) {
                                Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                            }
                        }
                    },
                    secondaryNotice = state.offlineNotice,
                    emptyMessage = stringResource(R.string.ft_offline_empty_downloads),
                    isEmpty = songs.isEmpty(),
                    listTestTag = "downloads_song_list",
                ) {
                    itemsIndexed(songs, key = { _, song -> "${song.id}:${song.audioVersion}" }) { index, _ ->
                        OfflineSongRow(songs, index, state, actions, loader)
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxSize()
                        .background(MaterialTheme.colorScheme.background)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .testTag("downloads_page"),
                ) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(top = topInset + 4.dp, start = 8.dp, end = 12.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ActionIcon(
                            ClientIcons.ChevronLeft,
                            stringResource(R.string.ft_back),
                            { if (returnToSongsOnBack) tab = DownloadsTab.SONGS else onBack() },
                            modifier = Modifier.testTag("downloads_back"),
                        )
                        Text(
                            stringResource(R.string.ft_offline_tab_queue),
                            modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        TextButton(
                            onClick = { tab = DownloadsTab.SONGS },
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("downloads_songs"),
                        ) {
                            Text(stringResource(R.string.ft_offline_downloaded), maxLines = 1)
                        }
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        LazyColumn(
                            modifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                            contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset + 8.dp),
                        ) {
                            item(key = "downloads_usage") {
                                Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                                    DownloadsUsageSummaryCard(state)
                                }
                            }
                            if (state.offline.downloads.any { it.lyricsStatus == OfflineLyricsStatus.PAUSED }) {
                                item(key = "downloads_retry_lyrics") {
                                    OutlinedButton(
                                        onClick = actions::retryOfflineLyrics,
                                        enabled = state.offline.connected,
                                        shape = CircleShape,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp, vertical = 6.dp)
                                            .heightIn(min = FlareTokens.TouchTargetMin)
                                            .testTag("download_retry_lyrics"),
                                    ) { Text(stringResource(R.string.ft_offline_retry_lyrics)) }
                                }
                            }
                            state.offlineNotice?.let { notice ->
                                item(key = "downloads_notice") {
                                    Notice(notice, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                                }
                            }
                            if (state.offline.downloads.isEmpty()) {
                                item { OfflineEmpty(R.string.ft_offline_empty_queue) }
                            }
                            itemsIndexed(state.offline.downloads, key = { _, item -> item.song.id }) { _, entry ->
                                DownloadQueueRow(entry, loader, actions)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadsUsageSummaryCard(state: ClientUiState) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                ClientIcons.Storage,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
            Text(
                stringResource(R.string.ft_offline_download_usage, fileSize(state.offline.downloadBytes)),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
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
private fun OfflineEmpty(label: Int) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 32.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            stringResource(label),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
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
private fun DownloadQueueRow(entry: OfflineDownload, loader: ImageLoader?, actions: ClientActions) {
    val status = entry.status
    val total = entry.totalBytes?.takeIf { it > 0 }
    var pendingDelete by rememberSaveable(entry.song.id) { mutableStateOf(false) }
    val sizeText = when {
        status == OfflineDownloadStatus.COMPLETE && (total != null || entry.downloadedBytes > 0) ->
            fileSize(total ?: entry.downloadedBytes)
        entry.downloadedBytes > 0 || total != null -> {
            val completed = fileSize(entry.downloadedBytes)
            if (total == null) completed else stringResource(R.string.ft_offline_progress_size, completed, fileSize(total))
        }
        else -> null
    }
    val metaLine = listOfNotNull(
        entry.song.artist.takeIf(String::isNotBlank),
        sizeText,
    ).joinToString(" · ")
    val audioBadgeBg = when (status) {
        OfflineDownloadStatus.COMPLETE -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        OfflineDownloadStatus.FAILED, OfflineDownloadStatus.NO_SPACE -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
        else -> MaterialTheme.colorScheme.surfaceContainerHighest
    }
    val audioBadgeFg = when (status) {
        OfflineDownloadStatus.COMPLETE -> MaterialTheme.colorScheme.primary
        OfflineDownloadStatus.FAILED, OfflineDownloadStatus.NO_SPACE -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 5.dp)
            .testTag("download_queue_${entry.song.id}"),
    ) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Artwork(
                    song = entry.song,
                    loader = loader,
                    modifier = Modifier.size(52.dp),
                    radius = 10.dp,
                    placeholderSize = 22.dp,
                    decodeSize = 52.dp,
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        entry.song.title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (metaLine.isNotBlank()) {
                        Text(
                            metaLine,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        DownloadStatusPill(
                            text = stringResource(R.string.ft_offline_audio_status, stringResource(downloadStatusLabel(status))),
                            containerColor = audioBadgeBg,
                            contentColor = audioBadgeFg,
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        )
                        DownloadStatusPill(
                            text = stringResource(R.string.ft_offline_lyric_status, stringResource(lyricsStatusLabel(entry.lyricsStatus))),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    when (status) {
                        OfflineDownloadStatus.QUEUED, OfflineDownloadStatus.WAITING_WIFI,
                        OfflineDownloadStatus.WAITING_NETWORK, OfflineDownloadStatus.DOWNLOADING -> {
                            ActionIcon(
                                icon = ClientIcons.Pause,
                                description = stringResource(R.string.ft_pause),
                                onClick = { actions.pauseDownload(entry.song.id) },
                                modifier = Modifier.testTag("download_pause"),
                            )
                            ActionIcon(
                                icon = ClientIcons.Close,
                                description = stringResource(R.string.ft_offline_cancel_download),
                                onClick = { actions.cancelDownload(entry.song.id) },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download_cancel"),
                            )
                        }
                        OfflineDownloadStatus.PAUSED, OfflineDownloadStatus.FAILED, OfflineDownloadStatus.NO_SPACE -> {
                            ActionIcon(
                                icon = ClientIcons.Refresh,
                                description = stringResource(R.string.ft_retry),
                                onClick = { actions.retryDownload(entry.song.id) },
                                modifier = Modifier.testTag("download_retry"),
                            )
                            ActionIcon(
                                icon = ClientIcons.Close,
                                description = stringResource(R.string.ft_offline_cancel_download),
                                onClick = { actions.cancelDownload(entry.song.id) },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download_cancel"),
                            )
                        }
                        OfflineDownloadStatus.COMPLETE -> {
                            ActionIcon(
                                icon = ClientIcons.Trash,
                                description = stringResource(R.string.ft_offline_delete_download),
                                onClick = { pendingDelete = true },
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("download_delete"),
                            )
                        }
                    }
                }
            }
            if (status == OfflineDownloadStatus.DOWNLOADING) {
                if (total == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape))
                } else {
                    LinearProgressIndicator(
                        progress = { (entry.downloadedBytes.toDouble() / total).coerceIn(0.0, 1.0).toFloat() },
                        modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    )
                }
            }
            if (status == OfflineDownloadStatus.WAITING_WIFI) {
                OutlinedButton(
                    onClick = { actions.retryDownload(entry.song.id, true) },
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.heightIn(min = 40.dp).testTag("download_retry_mobile"),
                ) {
                    Text(stringResource(R.string.ft_offline_mobile_once), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
    if (pendingDelete && status == OfflineDownloadStatus.COMPLETE) {
        OfflineDeleteDownloadDialog(entry.song, onDismiss = { pendingDelete = false }) { actions.deleteDownload(entry.song.id) }
    }
}

@Composable
private fun DownloadStatusPill(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    Surface(
        shape = RoundedCornerShape(6.dp),
        color = containerColor,
        modifier = modifier,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
        )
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
