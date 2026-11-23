package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.max
import coil.ImageLoader
import coil.compose.AsyncImage
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.isCurrentAlbumTrack
import com.arcinks.flaretune.model.libraryRef
import com.arcinks.flaretune.ui.theme.FlareTokens

@Composable
internal fun CatalogScreen(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
) {
    val searchPage = state.destination == MainDestination.SEARCH
    val selectedPlaylist = if (!searchPage) state.selectedPlaylist else null
    val inFavoritesDetail = !searchPage && selectedPlaylist == null && state.tab == LibraryTab.FAVORITES
    val inPlaylistDetail = selectedPlaylist != null

    if (inFavoritesDetail) {
        if (!state.offline.connected) {
            val cached = state.offline.playlists.firstOrNull { it.playlist.kind == "favorite" }
            if (cached != null) {
                OfflinePlaylistDetailPage(state.copy(selectedPlaylist = cached.playlist), actions, loader, topInset, bottomInset) {
                    actions.selectTab(LibraryTab.CATALOG)
                }
            } else {
                OfflineNetworkRequiredPage(state, actions, topInset) { actions.selectTab(LibraryTab.CATALOG) }
            }
            return
        }
        val favLeadCover = state.latestFavoriteCoverUrl
            ?: state.favoriteSongs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
        val previewCovers = remember(state.favoriteSongs) {
            state.favoriteSongs.mapNotNull { it.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
        }
        var favMenuOpen by rememberSaveable { mutableStateOf(false) }
        val favMenuDismiss = remember { FlareSheetDismissHandle() }
        CollectionDetailScaffold(
            kindLabel = stringResource(R.string.ft_playlist_label),
            title = stringResource(R.string.ft_liked_songs),
            metaLine = pluralStringResource(R.plurals.ft_track_count, state.favoriteSongs.size, state.favoriteSongs.size),
            coverUrl = if (previewCovers.size >= 4) null else favLeadCover,
            previewCovers = previewCovers,
            isFavorite = true,
            fallbackIcon = ClientIcons.Heart,
            loader = loader,
            topInset = topInset,
            bottomInset = bottomInset,
            testTag = "library_page",
            backTag = "library_tab_catalog",
            onBack = { actions.selectTab(LibraryTab.CATALOG) },
            headerExtraActions = {
                ActionIcon(
                    ClientIcons.More,
                    stringResource(R.string.ft_more_options),
                    { favMenuOpen = true },
                    modifier = Modifier.testTag("favorites_more"),
                )
            },
            primaryActions = {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FilledIconButton(
                        onClick = actions::playFavorites,
                        enabled = state.favoriteSongs.isNotEmpty() && !state.favoritesLoading,
                        shape = CircleShape,
                        modifier = Modifier.size(64.dp).testTag("favorites_play_all"),
                    ) {
                        Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                    }
                    FilledTonalIconButton(
                        onClick = { actions.playSongs(state.favoriteSongs, 0, shuffle = true) },
                        enabled = state.favoriteSongs.size > 1 && !state.favoritesLoading,
                        shape = CircleShape,
                        modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("favorites_shuffle"),
                    ) {
                        Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                    }
                }
            },
            loading = state.favoritesLoading && state.favoriteSongs.isEmpty(),
            notice = state.favoritesNotice,
            noticeTag = "list_retry",
            onRetry = actions::refreshFavorites,
            emptyMessage = stringResource(if (state.favoritesNotice != null) R.string.ft_unavailable else R.string.ft_empty_catalog),
            isEmpty = state.favoriteSongs.isEmpty(),
            listTestTag = "favorites_song_list",
        ) {
            itemsIndexed(state.favoriteSongs, key = { index, song -> "$index:${song.id}" }) { _, song ->
                SongRow(
                    song = song,
                    imageLoader = loader,
                    current = song.id == state.playback.current?.id,
                    playing = state.playback.playing,
                    buffering = state.playback.buffering,
                    modifier = Modifier.testTag("song_" + song.id),
                ) { actions.playSong(song) }
            }
        }
        if (favMenuOpen) {
            FavoritesActionsSheet(
                trackCount = state.favoriteSongs.size,
                previewCovers = previewCovers,
                leadCover = favLeadCover,
                loading = state.favoritesLoading,
                online = state.offline.connected,
                loader = loader,
                onDownload = {
                    favMenuDismiss.dismiss {
                        favMenuOpen = false
                        actions.requestDownload(DownloadTarget.Favorites)
                    }
                },
                onEnqueue = {
                    actions.enqueue(state.favoriteSongs)
                    favMenuDismiss.dismiss { favMenuOpen = false }
                },
                onDismiss = { favMenuOpen = false },
                dismissHandle = favMenuDismiss,
            )
        }
        return
    }

    Column(Modifier.fillMaxSize().padding(top = topInset).testTag(if (searchPage) "search_page" else "library_page")) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                inPlaylistDetail -> ActionIcon(
                    ClientIcons.ChevronLeft,
                    stringResource(R.string.ft_back),
                    actions::closePlaylist,
                    modifier = Modifier.testTag("library_playlist_back"),
                )
                inFavoritesDetail -> ActionIcon(
                    ClientIcons.ChevronLeft,
                    stringResource(R.string.ft_back),
                    { actions.selectTab(LibraryTab.CATALOG) },
                    modifier = Modifier.testTag("library_tab_catalog"),
                )
                else -> AccountAvatar(state, actions)
            }
            val headerTitle = when {
                searchPage -> stringResource(R.string.ft_search_page)
                inPlaylistDetail -> selectedPlaylist.name
                inFavoritesDetail -> stringResource(R.string.ft_liked_songs)
                else -> stringResource(R.string.ft_library_page)
            }
            Text(
                headerTitle,
                Modifier.weight(1f).padding(start = 6.dp),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (searchPage) {
            SearchField(state, actions)
            state.notice?.let { InlineNotice(it, actions::refresh, "list_retry") }
            if (state.query.isBlank() && state.songs.isNotEmpty()) {
                Text(
                    stringResource(R.string.ft_from_your_library),
                    Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
            }
            key(state.destination, state.tab) {
                SongFeed(
                    state = state,
                    actions = actions,
                    loader = loader,
                    bottomInset = bottomInset,
                    modifier = Modifier.weight(1f),
                )
            }
        } else if (inPlaylistDetail) {
            val playlist = selectedPlaylist
            state.playlistNotice?.let { InlineNotice(it, actions::refreshPlaylist, "playlist_retry") }
            when {
                state.playlistLoading && state.playlistSongs.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.playlistSongs.isEmpty() -> {
                    EmptyContent(
                        message = stringResource(if (state.playlistNotice != null) R.string.ft_unavailable else R.string.ft_empty_catalog),
                        retry = if (state.playlistNotice != null) actions::refreshPlaylist else null,
                        modifier = Modifier.fillMaxWidth().weight(1f),
                    )
                }
                else -> {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f).testTag("library_playlist_songs"),
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        item(key = "playlist-detail-header") {
                            PlaylistDetailHeader(
                                playlist = playlist,
                                songs = state.playlistSongs,
                                loader = loader,
                                onPlayAll = {
                                    state.playlistSongs.firstOrNull()?.let(actions::playSong)
                                },
                            )
                        }
                        itemsIndexed(state.playlistSongs, key = { index, song -> "$index:${song.id}" }) { _, song ->
                            SongRow(
                                song = song,
                                imageLoader = loader,
                                current = song.id == state.playback.current?.id,
                                playing = state.playback.playing,
                                buffering = state.playback.buffering,
                            ) { actions.playSong(song) }
                        }
                    }
                }
            }
        } else if (inFavoritesDetail) {
            state.favoritesNotice?.let { InlineNotice(it, actions::refreshFavorites, "list_retry") }
            when {
                state.favoritesLoading && state.favoriteSongs.isEmpty() -> {
                    Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                state.favoriteSongs.isNotEmpty() -> {
                    LazyColumn(
                        Modifier.fillMaxWidth().weight(1f),
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        itemsIndexed(state.favoriteSongs, key = { index, song -> "$index:${song.id}" }) { _, song ->
                            SongRow(
                                song = song,
                                imageLoader = loader,
                                current = song.id == state.playback.current?.id,
                                playing = state.playback.playing,
                                buffering = state.playback.buffering,
                            ) { actions.playSong(song) }
                        }
                    }
                }
                else -> {
                    key(state.destination, state.tab) {
                        SongFeed(
                            state = state,
                            actions = actions,
                            loader = loader,
                            bottomInset = bottomInset,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        } else {
            // 资料库: personal account playlists page (Favorites first, then user-created playlists).
            val favoritePlaylist = state.playlists.firstOrNull { it.kind == "favorite" }
            val customPlaylists = state.playlists.filter { it.kind != "favorite" }
            val favoriteCount = favoritePlaylist?.songCount?.takeIf { it > 0 } ?: state.favoriteSongs.size
            val favoriteSubtitle = if (favoriteCount > 0) {
                pluralStringResource(R.plurals.ft_track_count, favoriteCount, favoriteCount)
            } else {
                stringResource(R.string.ft_favorites)
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f).testTag("library_playlists"),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                state.playlistsNotice?.let { notice ->
                    item(key = "library-playlists-notice") {
                        InlineNotice(notice, actions::refreshPlaylists, "library_playlists_retry")
                    }
                }
                item(key = "library-favorites") {
                    Surface(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable {
                                if (favoritePlaylist != null) {
                                    actions.openPlaylist(favoritePlaylist)
                                } else {
                                    actions.selectTab(LibraryTab.FAVORITES)
                                }
                            }
                            .testTag("library_tab_favorites"),
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Row(
                            Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            Box(
                                Modifier.size(64.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .border(0.7.dp, Color(0x14000000), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                FavoriteHeartCover(Modifier.fillMaxSize())
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    favoritePlaylist?.name ?: stringResource(R.string.ft_liked_songs),
                                    style = MaterialTheme.typography.titleLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    favoriteSubtitle,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp),
                                )
                            }
                            if (favoriteCount > 0 || state.favoriteSongs.isNotEmpty()) {
                                FilledIconButton(
                                    onClick = actions::playFavorites,
                                    shape = CircleShape,
                                    modifier = Modifier.size(40.dp).testTag("library_favorites_play"),
                                ) {
                                    Icon(
                                        ClientIcons.Play,
                                        contentDescription = stringResource(R.string.ft_play_favorites),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                            }
                        }
                    }
                }
                item(key = "library-playlists-heading") {
                    Text(
                        stringResource(R.string.ft_custom_playlists),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(top = 12.dp),
                    )
                }
                when {
                    state.playlistsLoading && state.playlists.isEmpty() -> {
                        item(key = "library-playlists-loading") {
                            Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                    customPlaylists.isEmpty() -> {
                        item(key = "library-playlists-empty") {
                            Surface(
                                Modifier.fillMaxWidth(),
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth().padding(18.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Icon(
                                        ClientIcons.Music,
                                        null,
                                        Modifier.size(24.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        stringResource(R.string.ft_empty_playlists),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        items(customPlaylists, key = { it.id }) { playlist ->
                            PlaylistRow(
                                playlist = playlist,
                                loader = loader,
                                onClick = { actions.openPlaylist(playlist) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    playlist: PlaylistSummary,
    loader: ImageLoader?,
    onClick: () -> Unit,
) {
    val coverUrl = playlist.customCoverUrl ?: playlist.previewCovers.firstOrNull()
    Surface(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag("playlist_${playlist.id}"),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Box(
                Modifier.size(56.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainer),
                contentAlignment = Alignment.Center,
            ) {
                if (loader != null && !coverUrl.isNullOrBlank()) {
                    AsyncImage(
                        model = coverUrl,
                        imageLoader = loader,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(ClientIcons.Music, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(
                    playlist.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = playlist.description.ifBlank {
                    pluralStringResource(R.plurals.ft_track_count, playlist.songCount, playlist.songCount)
                }
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            Icon(
                ClientIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun PlaylistDetailHeader(
    playlist: PlaylistSummary,
    songs: List<Song>,
    loader: ImageLoader?,
    onPlayAll: () -> Unit,
) {
    val coverUrl = playlist.customCoverUrl ?: playlist.previewCovers.firstOrNull() ?: songs.firstOrNull()?.coverUrl
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(72.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (playlist.kind == "favorite") {
                FavoriteHeartCover(Modifier.fillMaxSize())
            } else if (loader != null && !coverUrl.isNullOrBlank()) {
                AsyncImage(
                    model = coverUrl,
                    imageLoader = loader,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    ClientIcons.Music,
                    null,
                    Modifier.size(28.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            if (playlist.description.isNotBlank()) {
                Text(
                    playlist.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                pluralStringResource(R.plurals.ft_track_count, songs.size, songs.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        val playLabel = stringResource(R.string.ft_play)
        FilledIconButton(
            onClick = onPlayAll,
            enabled = songs.isNotEmpty(),
            shape = CircleShape,
            modifier = Modifier.size(48.dp).testTag("playlist_play_all").semantics { contentDescription = playLabel },
        ) { Icon(ClientIcons.Play, null, Modifier.size(22.dp)) }
    }
}

@Composable
private fun SearchField(state: ClientUiState, actions: ClientActions) {
    var query by rememberSaveable(state.query, state.destination) { mutableStateOf(state.query) }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = { focusManager.clearFocus(); keyboard?.hide(); actions.search(query.trim()) }
    OutlinedTextField(
        value = query,
        onValueChange = { query = it },
        placeholder = { Text(stringResource(R.string.ft_search_hint)) },
        singleLine = true,
        leadingIcon = { Icon(ClientIcons.Search, null, Modifier.size(22.dp)) },
        trailingIcon = {
            ActionIcon(
                ClientIcons.Search,
                stringResource(R.string.ft_search_action),
                submit,
                modifier = Modifier.testTag("search_submit"),
            )
        },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        shape = RoundedCornerShape(24.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            unfocusedContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            focusedBorderColor = MaterialTheme.colorScheme.outline,
            unfocusedBorderColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("search_field"),
    )
}

@Composable
internal fun SongFeed(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    bottomInset: Dp,
    modifier: Modifier,
    selectionActive: Boolean = false,
    selectedIds: Set<String> = emptySet(),
    onLongSelect: ((Song) -> Unit)? = null,
    onToggleSelect: ((Song) -> Unit)? = null,
    bottomExtraPadding: Dp = 0.dp,
    listMaxWidth: Dp = Dp.Unspecified,
    headerContent: (@Composable () -> Unit)? = null,
) {
    when {
        state.loading && state.songs.isEmpty() -> LoadingContent(modifier.testTag("catalog_loading"))
        state.songs.isEmpty() -> Column(modifier) {
            headerContent?.invoke()
            EmptyContent(
                message = stringResource(
                    when {
                        state.notice != null -> R.string.ft_unavailable
                        state.query.isNotBlank() -> R.string.ft_empty_search
                        state.destination == MainDestination.SEARCH -> R.string.ft_search_intro
                        state.tab == LibraryTab.FAVORITES -> R.string.ft_empty_favorites
                        else -> R.string.ft_empty_catalog
                    },
                ),
                retry = if (state.notice != null) actions::refresh else null,
                modifier = Modifier.weight(1f).testTag("catalog_empty"),
            )
        }
        else -> Column(modifier) {
            if (state.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                val listModifier = if (listMaxWidth.isSpecified) {
                    Modifier.widthIn(max = listMaxWidth).fillMaxSize()
                } else {
                    Modifier.fillMaxSize()
                }
                LazyColumn(
                    listModifier.testTag("song_list"),
                    contentPadding = PaddingValues(bottom = bottomInset + bottomExtraPadding),
                ) {
                    if (headerContent != null) {
                        item(key = "library-shortcuts") { headerContent() }
                    }
                    items(state.songs, key = { it.id }) { song ->
                        SongRow(
                            song = song,
                            imageLoader = loader,
                            current = song.id == state.playback.current?.id,
                            playing = state.playback.playing,
                            buffering = state.playback.buffering,
                            selectionActive = selectionActive,
                            selected = song.id in selectedIds,
                            onLongClick = onLongSelect?.let { { it(song) } },
                            modifier = Modifier.testTag("song_" + song.id),
                        ) {
                            if (selectionActive && onToggleSelect != null) onToggleSelect(song)
                            else actions.playSong(song)
                        }
                    }
                    if (state.hasMore) {
                        item(key = "more") { LoadMore(state.loadingMore, !state.loading, actions::loadMore, "load_more") }
                    }
                }
            }
        }
    }
}

@Composable
internal fun AlbumGrid(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    bottomInset: Dp,
    modifier: Modifier,
) {
    Column(modifier) {
        state.albumsNotice?.let { InlineNotice(it, actions::refresh, "albums_retry") }
        when {
            state.albumsLoading && state.albums.isEmpty() -> LoadingContent(Modifier.fillMaxSize())
            state.albums.isEmpty() -> EmptyContent(
                stringResource(if (state.albumsNotice != null) R.string.ft_unavailable else R.string.ft_empty_catalog),
                if (state.albumsNotice != null) actions::refresh else null,
                Modifier.fillMaxSize().testTag("albums_empty"),
            )
            else -> {
                if (state.albumsLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(148.dp),
                    modifier = Modifier.fillMaxSize().testTag("album_grid"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 12.dp, bottom = bottomInset),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    gridItems(state.albums, key = { it.id }) { album ->
                        AlbumCard(album, loader, Modifier.testTag("album_" + album.id)) { actions.openAlbum(album) }
                    }
                    if (state.albumsHasMore) item(span = { GridItemSpan(maxLineSpan) }) {
                        LoadMore(state.albumsLoadingMore, !state.albumsLoading, actions::loadMoreAlbums, "albums_load_more")
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AlbumScreen(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, topInset: Dp, bottomInset: Dp) {
    val album = state.selectedAlbum ?: return
    val libraryRef = album.libraryRef()
    val saved = state.personalLibrary?.hasItem(libraryRef)
    val interaction = LocalListeningInteractions.current
    val multiSelect = rememberSongMultiSelectState()
    var albumMenuOpen by rememberSaveable(album.id) { mutableStateOf(false) }
    val albumMenuDismiss = remember { FlareSheetDismissHandle() }
    LaunchedEffect(album.id) { multiSelect.exit(); albumMenuOpen = false }
    LaunchedEffect(state.albumSongs) { multiSelect.prune(state.albumSongs.map { it.id }.toSet()) }
    BackHandler(enabled = LocalSecondaryPageActive.current && multiSelect.active) { multiSelect.exit() }
    BindBatchSongActions(
        ownerKey = "album:${album.id}",
        visible = multiSelect.active,
        selectedSongs = multiSelect.selectedSongs(state.albumSongs),
        state = state,
        actions = actions,
        removeMode = BatchRemoveMode.NONE,
        onExitMultiSelect = multiSelect::exit,
    )

    val playLabel = stringResource(R.string.ft_play_album)
    val trackCount = state.albumSongs.size.takeIf { it > 0 } ?: (album.knownTrackCount ?: 0)
    CollectionDetailScaffold(
        kindLabel = stringResource(R.string.ft_album),
        title = album.title,
        subtitle = album.artist.ifBlank { stringResource(R.string.ft_unknown_artist) },
        onSubtitleClick = if (album.artist.isNotBlank()) {
            { actions.openArtist(Artist(album.artist)) }
        } else {
            null
        },
        metaLine = album.knownTrackCount?.let { pluralStringResource(R.plurals.ft_track_count, it, it) }.orEmpty(),
        coverUrl = album.coverUrl ?: state.albumSongs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl,
        fallbackIcon = ClientIcons.Disc,
        loader = loader,
        topInset = topInset,
        bottomInset = bottomInset,
        testTag = "album_detail",
        backTag = "album_back",
        onBack = actions::closeAlbum,
        topBarOverride = if (multiSelect.active) {
            {
                MultiSelectTopBar(
                    selectedCount = multiSelect.selectedIds.size,
                    allSelected = multiSelect.allSelected(state.albumSongs.map { it.id }),
                    tagPrefix = "album",
                    onSelectAllToggle = { multiSelect.toggleSelectAll(state.albumSongs.map { it.id }) },
                    onExit = multiSelect::exit,
                )
            }
        } else null,
        headerExtraActions = {
            ActionIcon(
                ClientIcons.More,
                stringResource(R.string.ft_more_options),
                { albumMenuOpen = true },
                modifier = Modifier.testTag("album_more_" + album.id),
            )
        },
        primaryActions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconButton(
                    onClick = { state.albumSongs.firstOrNull()?.let(actions::playSong) },
                    enabled = state.albumSongs.isNotEmpty() && !state.albumLoading,
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp).testTag("album_play").semantics { contentDescription = playLabel },
                ) {
                    Icon(ClientIcons.Play, playLabel, Modifier.size(30.dp))
                }
                FilledTonalIconButton(
                    onClick = { actions.playSongs(state.albumSongs, 0, shuffle = true) },
                    enabled = state.albumSongs.size > 1 && !state.albumLoading,
                    shape = CircleShape,
                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("album_shuffle"),
                ) {
                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                }
            }
        },
        loading = state.albumLoading,
        notice = state.albumNotice,
        noticeTag = "album_retry",
        onRetry = { actions.openAlbum(album) },
        emptyMessage = stringResource(R.string.ft_album_empty),
        isEmpty = !state.albumLoading && state.albumNotice == null && state.albumSongs.isEmpty(),
        listTestTag = "album_song_list",
    ) {
        items(state.albumSongs, key = { it.id }) { song ->
            SongRow(
                song = song,
                imageLoader = loader,
                current = song.isCurrentAlbumTrack(state.playback.current, album.id),
                playing = state.playback.playing,
                buffering = state.playback.buffering,
                selectionActive = multiSelect.active,
                selected = song.id in multiSelect.selectedIds,
                onLongClick = { multiSelect.enter(song.id) },
                modifier = Modifier.testTag("song_" + song.id),
            ) {
                if (multiSelect.active) multiSelect.toggle(song.id)
                else actions.playSong(song)
            }
        }
    }
    if (albumMenuOpen) {
        AlbumActionsSheet(
            album = album,
            coverSong = state.albumSongs.firstOrNull(),
            trackCount = trackCount,
            loading = state.albumLoading,
            online = state.offline.connected,
            loader = loader,
            onEnqueue = {
                actions.enqueue(state.albumSongs)
                albumMenuDismiss.dismiss { albumMenuOpen = false }
            },
            onDownload = if (!album.id.startsWith("yt:")) {
                {
                    albumMenuDismiss.dismiss {
                        albumMenuOpen = false
                        actions.requestDownload(DownloadTarget.Album(album))
                    }
                }
            } else null,
            downloadUnsupported = album.id.startsWith("yt:"),
            savedToLibrary = saved,
            saveToLibraryEnabled = state.offline.connected && !state.libraryMutationBusy,
            onToggleLibrary = { if (saved != null) actions.setLibraryItemSaved(libraryRef, !saved) },
            saveLibraryNotice = state.libraryMutationNotice.takeIf { state.libraryItemMutationRef?.key == libraryRef.key },
            onMultiSelect = {
                albumMenuDismiss.dismiss {
                    albumMenuOpen = false
                    multiSelect.enter()
                }
            },
            onAddToPlaylist = interaction?.let { host ->
                {
                    albumMenuDismiss.dismiss {
                        albumMenuOpen = false
                        host.addToPlaylists(state.albumSongs)
                    }
                }
            },
            onDismiss = { albumMenuOpen = false },
            dismissHandle = albumMenuDismiss,
        )
    }
}

@Composable
internal fun InlineNotice(notice: ClientNotice, retry: () -> Unit, tag: String = "home_retry") {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Notice(notice)
        if (notice != ClientNotice.PAGE_LIMIT) {
            TextButton(onClick = retry, modifier = Modifier.testTag(tag)) {
                Text(stringResource(R.string.ft_retry))
            }
        }
    }
}

@Composable
internal fun EmptyContent(message: String, retry: (() -> Unit)?, modifier: Modifier = Modifier) {
    Column(
        modifier.fillMaxWidth().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(ClientIcons.Music, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (retry != null) {
            TextButton(
                onClick = retry,
                modifier = Modifier.padding(top = 8.dp).heightIn(min = 48.dp).testTag("catalog_retry"),
            ) {
                Text(stringResource(R.string.ft_retry))
            }
        }
    }
}

@Composable
private fun LoadingContent(modifier: Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
    }
}

@Composable
private fun LoadMore(loading: Boolean, enabled: Boolean, load: () -> Unit, tag: String) {
    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
        TextButton(
            onClick = load,
            enabled = enabled && !loading,
            modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
        ) {
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(8.dp))
            }
            Text(stringResource(if (loading) R.string.ft_loading_more else R.string.ft_load_more))
        }
    }
}
