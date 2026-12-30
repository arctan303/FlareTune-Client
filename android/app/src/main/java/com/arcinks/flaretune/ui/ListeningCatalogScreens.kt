package com.arcinks.flaretune.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.SearchEntity
import com.arcinks.flaretune.data.playlistSongView
import com.arcinks.flaretune.data.sortPlaylists
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.ui.theme.FlareBackdropBand
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.LocalBackdropFreezeProvider
import com.arcinks.flaretune.ui.theme.LocalFlareBackdropState
import com.arcinks.flaretune.ui.theme.flareBackdropSource
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.rememberFlareBackdropState
import kotlinx.coroutines.isActive
import java.text.DateFormat
import java.text.Collator
import java.util.Date
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
internal fun ListeningPageTitle(
    title: String,
    back: (() -> Unit)? = null,
    trailing: @Composable RowScope.() -> Unit = {},
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), back)
        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        trailing()
    }
}

@Composable
private fun ListeningRetry(notice: ClientNotice?, retry: () -> Unit, tag: String = "listening_retry") {
    if (notice != null) Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Notice(notice)
        TextButton(onClick = retry, modifier = Modifier.testTag(tag)) { Text(stringResource(R.string.ft_retry)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ListeningSectionHeader(
    title: String,
    canViewAll: Boolean = false,
    onAction: (() -> Unit)? = null,
    actionTag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val clickableAction = if (canViewAll) onAction else null
    val stackActions = LocalDensity.current.fontScale >= 1.35f && trailing != null
    if (stackActions) {
        Column(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 4.dp),
        ) {
            ClickableSectionTitle(
                title = title,
                onClick = clickableAction,
                tag = actionTag,
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                trailing.invoke()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 16.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                ClickableSectionTitle(
                    title = title,
                    onClick = clickableAction,
                    tag = actionTag,
                )
            }
            trailing?.invoke()
        }
    }
}

@Composable
internal fun ListeningAlbumTile(album: Album, loader: ImageLoader?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag("browse_album_" + album.id),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Artwork(Song("album:" + album.id, album.title, album.artist, audioUrl = "", coverUrl = album.coverUrl), loader, Modifier.size(60.dp), decodeSize = 60.dp)
        Column(Modifier.weight(1f)) {
            Text(album.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(album.artist, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            album.knownTrackCount?.let { Text(pluralStringResource(R.plurals.ft_listening_tracks_count, it, it), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        Icon(ClientIcons.ChevronRight, null)
    }
}

@Composable
private fun ListeningAlbumCard(album: Album, loader: ImageLoader?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .testTag("browse_album_" + album.id),
    ) {
        Artwork(
            Song("album:" + album.id, album.title, album.artist, audioUrl = "", coverUrl = album.coverUrl),
            loader,
            Modifier.fillMaxWidth().aspectRatio(1f),
            radius = 12.dp,
            placeholderSize = 36.dp,
        )
        Spacer(Modifier.height(8.dp))
        Text(album.title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(
            withMusicSource(album.artist.ifBlank { album.knownTrackCount?.let { pluralStringResource(R.plurals.ft_listening_tracks_count, it, it) }.orEmpty() }, album.source),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ArtistAvatar(artist: Artist, loader: ImageLoader?, modifier: Modifier, size: Dp, iconSize: Dp) {
    val artwork = listOfNotNull(artist.coverUrl, artist.photo?.url, artist.thumbnailUrl)
        .filter(String::isNotBlank).distinct()
    var failed by remember(artwork, loader) { mutableStateOf(emptySet<String>()) }
    val url = artwork.firstOrNull { it !in failed }
    val request = rememberCoverImageRequest(url, loader, size)
    Box(
        modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(ClientIcons.Artist, null, Modifier.size(iconSize), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loader != null && request != null && url != null) {
            SessionArtwork(
                model = request,
                imageLoader = loader,
                contentDescription = artist.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onError = { failed = failed + url },
            )
        }
    }
}

@Composable
internal fun rememberArtistCoversById(state: ClientUiState): Map<String, String> =
    remember(state.personalLibrary, state.visitedArtists, state.artists) {
        buildMap {
            state.visitedArtists.forEach { artist ->
                val id = artist.id ?: return@forEach
                artist.coverUrl?.takeIf(String::isNotBlank)?.let { put(id, it) }
            }
            state.personalLibrary?.items.orEmpty().filter { it.ref.kind == LibraryItemKind.ARTIST }.forEach { item ->
                if (item.ref.id !in this) item.coverUrl?.takeIf(String::isNotBlank)?.let { put(item.ref.id, it) }
            }
            state.artists.forEach { artist ->
                val id = artist.id ?: return@forEach
                val cover = listOfNotNull(artist.coverUrl, artist.photo?.url, artist.thumbnailUrl).firstOrNull(String::isNotBlank)
                if (id !in this && cover != null) put(id, cover)
            }
        }
    }

@Composable
private fun ListeningArtistTile(artist: Artist, loader: ImageLoader?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp).testTag("browse_artist_" + artist.name),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ArtistAvatar(artist, loader, Modifier.size(60.dp), 60.dp, 26.dp)
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            ArtistSourceLabel(artist)
        }
        Icon(ClientIcons.ChevronRight, null)
    }
}

@Composable
internal fun ListeningArtistCard(artist: Artist, loader: ImageLoader?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier
            .flarePressScale(pressedScale = 0.96f, interactionSource = cardInteraction)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = onClick,
            )
            .padding(horizontal = 6.dp, vertical = 8.dp).testTag("browse_artist_" + artist.name),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ArtistAvatar(artist, loader, Modifier.size(112.dp), 112.dp, 40.dp)
        Spacer(Modifier.height(8.dp))
        Text(
            artist.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
        ArtistSourceLabel(artist)
    }
}

@Composable
private fun ArtistSourceLabel(artist: Artist) {
    if (!LocalShowSourceBadges.current || artist.isMergedMultiSource) return
    val label = shortMusicSourceLabel(artist.canonicalSource ?: artist.source)
    if (label.isNotEmpty()) Text(
        label,
        style = MaterialTheme.typography.bodySmall,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun Song.normalizedSourceKey(): String? =
    source?.trim()?.takeIf(String::isNotEmpty) ?: sourceFromEntityId(id)

private fun Album.normalizedSourceKey(songSourcesByAlbumId: Map<String, String>): String? =
    source?.trim()?.takeIf(String::isNotEmpty) ?: sourceFromEntityId(id) ?: songSourcesByAlbumId[id]

@Composable
internal fun SubmittedCatalogSearchField(
    committed: String,
    label: String,
    modifier: Modifier,
    onSubmit: (String) -> Unit,
    clearTag: String? = null,
) {
    var draft by rememberSaveable(committed) { mutableStateOf(committed) }
    val focus = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val submit = {
        focus.clearFocus()
        keyboard?.hide()
        onSubmit(draft.trim())
    }
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        singleLine = true,
        shape = RoundedCornerShape(16.dp),
        label = { Text(label) },
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { submit() }),
        trailingIcon = {
            Row {
                if (draft.isNotEmpty()) {
                    ActionIcon(ClientIcons.Close, stringResource(R.string.ft_clear_search), {
                        draft = ""
                        if (committed.isNotBlank()) onSubmit("")
                    }, modifier = clearTag?.let { Modifier.testTag(it) } ?: Modifier)
                }
                ActionIcon(ClientIcons.Search, stringResource(R.string.ft_search_action), submit)
            }
        },
        modifier = modifier,
    )
}

@Composable
internal fun ArtistBrowsePage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
) {
    val listState = rememberLazyListState()
    var searchOpen by rememberSaveable { mutableStateOf(state.artistQuery.isNotBlank()) }
    var searchDraft by rememberSaveable(state.artistQuery) { mutableStateOf(state.artistQuery) }
    val searchRequester = remember { FocusRequester() }
    val focusManager = LocalFocusManager.current
    val enabledSources = remember(state.musicSources) {
        state.musicSources.filter { it.status != "disabled" }.map { it.id }
    }
    val filterSources = remember(enabledSources, state.artists, state.discoverSourceFilter) {
        catalogFilterSourceIds(
            enabledIds = enabledSources,
            selected = state.discoverSourceFilter,
            present = state.artists.flatMap { it.catalogSourceKeys() },
        )
    }
    val closeSearch: () -> Unit = {
        focusManager.clearFocus()
        searchOpen = false
        if (searchDraft.isNotEmpty() || state.artistQuery.isNotBlank()) {
            searchDraft = ""
            actions.refreshArtists("")
        }
    }
    LaunchedEffect(searchOpen) {
        if (searchOpen) searchRequester.requestFocus()
    }
    BackHandler(enabled = LocalSecondaryPageActive.current && searchOpen) {
        closeSearch()
    }
    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = topInset)
            .testTag("artists_page"),
    ) {
        AnimatedContent(
            targetState = searchOpen,
            transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
            label = "artists_topbar",
        ) { inSearch ->
            if (inSearch) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ActionIcon(
                        ClientIcons.ChevronLeft,
                        stringResource(R.string.ft_close),
                        closeSearch,
                        modifier = Modifier.testTag("artist_search_close"),
                    )
                    Box(
                        Modifier.weight(1f)
                            .heightIn(min = 42.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .padding(horizontal = 14.dp, vertical = 8.dp),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        if (searchDraft.isEmpty()) {
                            Text(
                                stringResource(R.string.ft_listening_search_artists),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = searchDraft,
                            onValueChange = { searchDraft = it.take(200) },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = {
                                focusManager.clearFocus()
                                actions.refreshArtists(searchDraft)
                            }),
                            modifier = Modifier.fillMaxWidth().focusRequester(searchRequester).testTag("artist_search"),
                        )
                    }
                    if (searchDraft.isNotEmpty()) {
                        ActionIcon(
                            ClientIcons.Close,
                            stringResource(R.string.ft_clear_search),
                            {
                                searchDraft = ""
                                if (state.artistQuery.isNotBlank()) actions.refreshArtists("")
                            },
                            modifier = Modifier.testTag("artist_search_clear"),
                        )
                    }
                    if (filterSources.size >= 2) {
                        SourceFilterMenuButton(
                            sourceIds = filterSources,
                            selectedSource = state.discoverSourceFilter,
                            onSelect = actions::selectDiscoverSourceFilter,
                            warnings = state.discoverSourceWarnings,
                            onRetry = { actions.refreshArtists(state.artistQuery) },
                            testTag = "artist_browse_source_filter",
                        )
                    }
                }
            } else {
                ListeningPageTitle(
                    title = stringResource(R.string.ft_listening_artists),
                    back = onBack,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            ActionIcon(
                                ClientIcons.Search,
                                stringResource(R.string.ft_listening_search_artists),
                                { searchOpen = true },
                                modifier = Modifier.testTag("artist_search_toggle"),
                            )
                            if (filterSources.size >= 2) {
                                SourceFilterMenuButton(
                                    sourceIds = filterSources,
                                    selectedSource = state.discoverSourceFilter,
                                    onSelect = actions::selectDiscoverSourceFilter,
                                    warnings = state.discoverSourceWarnings,
                                    onRetry = { actions.refreshArtists(state.artistQuery) },
                                    testTag = "artist_browse_source_filter",
                                )
                            }
                        }
                    },
                )
            }
        }
        ListeningRetry(state.artistsNotice.browseNotice(), { actions.refreshArtists(state.artistQuery) })
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxHeight().widthIn(max = 760.dp).fillMaxWidth(),
                contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
            ) {
                if (!state.artistsLoading && state.artists.isEmpty()) {
                    item {
                        EmptyContent(
                            message = stringResource(R.string.ft_listening_empty_artists),
                            retry = null,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                        )
                    }
                }
                items(state.artists, key = { it.id ?: ("local:" + it.name) }) { artist ->
                    ListeningArtistTile(artist, loader) {
                        actions.openArtist(artist)
                    }
                }
                if (state.artistsHasMore) item {
                    AutoLoadMore(
                        listState = listState,
                        hasMore = state.artistsHasMore,
                        loading = state.artistsLoading,
                        loadingMore = state.artistsLoadingMore,
                        failed = state.artistsNotice.blocksAutoLoadMore(),
                        load = actions::loadMoreArtists,
                    )
                }
            }
            if (state.artistsLoading) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            }
        }
    }
}

@Composable
internal fun ArtistBrowseSheet(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, close: () -> Unit) {
    val closeAndReset = {
        if (state.artistQuery.isNotBlank()) actions.refreshArtists("")
        close()
    }
    FlareModalSheet(onDismissRequest = closeAndReset) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).navigationBarsPadding().nestedScroll(absorbBottom).testTag("artists_sheet")) {
            FlareSheetHeader(
                title = stringResource(R.string.ft_listening_artists),
                onClose = closeAndReset,
            )
            SubmittedCatalogSearchField(
                committed = state.artistQuery,
                label = stringResource(R.string.ft_listening_search_artists),
                onSubmit = actions::refreshArtists,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("artist_search"),
            )
            ListeningRetry(state.artistsNotice.browseNotice(), { actions.refreshArtists(state.artistQuery) })
            val listState = rememberLazyListState()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    if (!state.artistsLoading && state.artists.isEmpty()) {
                        item {
                            EmptyContent(
                                message = stringResource(R.string.ft_listening_empty_artists),
                                retry = null,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            )
                        }
                    }
                    items(state.artists, key = { it.id ?: ("local:" + it.name) }) { artist ->
                        ListeningArtistTile(artist, loader) {
                            val finishOpen = { actions.openArtist(artist); closeAndReset() }
                            sheetDismiss?.invoke(finishOpen) ?: finishOpen()
                        }
                    }
                    if (state.artistsHasMore) item {
                        AutoLoadMore(
                            listState = listState,
                            hasMore = state.artistsHasMore,
                            loading = state.artistsLoading,
                            loadingMore = state.artistsLoadingMore,
                            failed = state.artistsNotice.blocksAutoLoadMore(),
                            load = actions::loadMoreArtists,
                        )
                    }
                }
                if (state.artistsLoading) {
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                }
            }
        }
    }
}

@Composable
internal fun ListeningAlbumSearchSheet(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, close: () -> Unit) {
    FlareModalSheet(onDismissRequest = close) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        Column(Modifier.fillMaxWidth().fillMaxHeight(.9f).navigationBarsPadding().nestedScroll(absorbBottom).testTag("album_search_sheet")) {
            FlareSheetHeader(
                title = stringResource(R.string.ft_albums),
                onClose = close,
            )
            SubmittedCatalogSearchField(
                committed = state.albumSearchQuery,
                label = stringResource(R.string.ft_listening_search_albums),
                onSubmit = actions::searchAlbums,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("album_search_query"),
            )
            ListeningRetry(state.albumSearchNotice.browseNotice(), { actions.searchAlbums(state.albumSearchQuery) })
            val listState = rememberLazyListState()
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState) {
                    if (!state.albumSearchLoading && state.searchAlbums.isEmpty()) {
                        item {
                            EmptyContent(
                                message = stringResource(R.string.ft_listening_empty_albums),
                                retry = null,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            )
                        }
                    }
                    items(state.searchAlbums, key = { it.id }) { album ->
                        ListeningAlbumTile(album, loader) {
                            val finishOpen = { actions.openAlbum(album); close() }
                            sheetDismiss?.invoke(finishOpen) ?: finishOpen()
                        }
                    }
                    if (state.albumSearchHasMore) item {
                        AutoLoadMore(
                            listState = listState,
                            hasMore = state.albumSearchHasMore,
                            loading = state.albumSearchLoading,
                            loadingMore = state.albumSearchLoadingMore,
                            failed = state.albumSearchNotice.blocksAutoLoadMore(),
                            load = actions::loadMoreSearchAlbums,
                        )
                    }
                }
                if (state.albumSearchLoading) {
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningArtistPage(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, topInset: Dp, bottomInset: Dp) {
    val artist = state.selectedArtist ?: return
    val libraryRef = artistPageLibraryRef(artist, state.artistGroup, state.artistSourceFilter, state.personalLibrary)
    val saved = state.personalLibrary?.hasItem(libraryRef)
    val tracksNotice = state.artistNotice.browseNotice()
    val albumsNotice = state.artistAlbumsNotice.browseNotice()
    var subview by rememberSaveable(artist.name, artist.id) { mutableStateOf("overview") }
    var artistMenuOpen by remember(artist.id, artist.name) { mutableStateOf(false) }
    val artistMenuDismiss = remember { FlareSheetDismissHandle() }
    var manageArtistOpen by remember(state.navigationIdentity) { mutableStateOf(false) }
    val canManageArtist = artist.id?.let(::validOpaqueEntityId) == true
    val artistNameSavedFeedback = stringResource(R.string.ft_catalog_artist_name_saved)
    val interaction = LocalListeningInteractions.current
    var selectedSource by remember(artist.id, artist.name) { mutableStateOf(state.artistSourceFilter) }
    LaunchedEffect(state.artistSourceFilter, artist.id) { selectedSource = state.artistSourceFilter }
    val songSourcesByAlbumId = remember(state.artistSongs) {
        buildMap<String, String> {
            state.artistSongs.forEach { song ->
                val albumId = song.albumId?.takeIf(String::isNotBlank) ?: return@forEach
                val src = song.normalizedSourceKey() ?: return@forEach
                // java.util.Map.putIfAbsent needs API 24; this app still supports Android 6 (API 23).
                if (!containsKey(albumId)) put(albumId, src)
            }
        }
    }
    val groupMemberSources = state.artistGroup?.members.orEmpty().mapNotNull { it.source }
    val availableSources = remember(state.artistSongs, state.artistAlbums, songSourcesByAlbumId, artist.sources, groupMemberSources) {
        (artist.sources + groupMemberSources +
            state.artistSongs.mapNotNull { it.normalizedSourceKey() } +
            state.artistAlbums.mapNotNull { it.normalizedSourceKey(songSourcesByAlbumId) }).distinct()
    }
    val effectiveSource = if (availableSources.size >= 2 && selectedSource in availableSources) selectedSource else ""
    val displayedSongs = remember(state.artistSongs, effectiveSource) {
        if (effectiveSource.isEmpty()) state.artistSongs
        else state.artistSongs.filter { it.normalizedSourceKey() == effectiveSource }
    }
    val displayedAlbums = remember(state.artistAlbums, effectiveSource, songSourcesByAlbumId) {
        if (effectiveSource.isEmpty()) state.artistAlbums
        else state.artistAlbums.filter { it.normalizedSourceKey(songSourcesByAlbumId) == effectiveSource }
    }
    if (manageArtistOpen) {
        ArtistManagerDialog(
            artist = artist,
            groupHint = state.artistGroup,
            isAdmin = state.isAdmin,
            actions = actions,
            loader = loader,
            onSaved = { interaction?.feedback?.invoke(artistNameSavedFeedback) },
            onDismiss = { manageArtistOpen = false },
        )
    }
    BackHandler(enabled = LocalSecondaryPageActive.current && subview != "overview") { subview = "overview" }
    val listState = rememberLazyListState()
    val scrolledPastHero by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 260 }
    }
    val bgColor = MaterialTheme.colorScheme.background
    val heroArtwork = listOfNotNull(
        artist.coverUrl,
        artist.photo?.url,
        artist.thumbnailUrl,
        state.artistSongs.firstNotNullOfOrNull { it.coverUrl?.takeIf(String::isNotBlank) },
        state.artistAlbums.firstNotNullOfOrNull { it.coverUrl?.takeIf(String::isNotBlank) },
    ).filter(String::isNotBlank).distinct()
    var failedHero by remember(heroArtwork, loader, state.navigationIdentity) {
        mutableStateOf(emptySet<String>())
    }
    val heroImageUrl = heroArtwork.firstOrNull { it !in failedHero }

    val density = LocalDensity.current
    val forwardSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
    val subviewOffsetPx = with(density) { 52.dp.roundToPx() } * forwardSign

    Box(Modifier.fillMaxSize().background(bgColor).testTag("artist_detail")) {
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = subview,
                transitionSpec = {
                    secondaryPageTransition(
                        forward = targetState != "overview",
                        offsetPx = subviewOffsetPx,
                    )
                },
                modifier = Modifier.fillMaxSize(),
                label = "artist_subview",
            ) { activeSubview ->
            when (activeSubview) {
                "songs" -> {
                    val songsListState = rememberLazyListState()
                    Column(Modifier.fillMaxSize().padding(top = topInset)) {
                        ListeningPageTitle(
                            title = artist.name + " · " + stringResource(R.string.ft_songs),
                            back = { subview = "overview" },
                            trailing = {
                                if (displayedSongs.isNotEmpty()) {
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        FilledIconButton(
                                            onClick = { actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs) },
                                            shape = CircleShape,
                                            colors = FlareTokens.primaryActionIconColors(),
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_songs_play"),
                                        ) {
                                            Icon(ClientIcons.Play, stringResource(R.string.ft_play), Modifier.size(22.dp))
                                        }
                                        FilledTonalIconButton(
                                            onClick = { actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs, 0, shuffle = true) },
                                            shape = CircleShape,
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_songs_shuffle"),
                                        ) {
                                            Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(20.dp))
                                        }
                                    }
                                }
                            },
                        )
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val listModifier = if (maxWidth >= 600.dp) {
                                Modifier.widthIn(max = 760.dp).fillMaxSize()
                            } else {
                                Modifier.fillMaxSize()
                            }
                            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                LazyColumn(state = songsListState, modifier = listModifier, contentPadding = PaddingValues(bottom = bottomInset)) {
                                    item(key = "artist-songs-notice") {
                                        ListeningRetry(tracksNotice, { actions.openArtist(artist) })
                                    }
                                    itemsIndexed(displayedSongs, key = { _, song -> song.id }) { index, song ->
                                        val canClick = song.canPlay
                                        val unavailableReason = if (canClick) null else song.unavailableReason()
                                        SongRow(
                                            song, loader, song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                                            modifier = Modifier.testTag("artist_song_" + song.id),
                                            clickEnabled = canClick,
                                            unavailableReason = unavailableReason,
                                            menuSource = SongMenuSource.Collection(artist.listeningOrigin(), displayedSongs, index),
                                        ) { actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs, index) }
                                    }
                                    if (state.artistHasMore) item {
                                        AutoLoadMore(
                                            listState = songsListState,
                                            hasMore = state.artistHasMore,
                                            loading = state.artistLoading,
                                            loadingMore = state.artistLoadingMore,
                                            failed = state.artistNotice.blocksAutoLoadMore(),
                                            load = actions::loadMoreArtistSongs,
                                        )
                                    }
                                }
                            }
                            if (state.artistLoading) {
                                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                            }
                        }
                    }
                }
                "albums" -> {
                    val albumsGridState = rememberLazyGridState()
                    Column(Modifier.fillMaxSize().padding(top = topInset)) {
                        ListeningPageTitle(
                            title = artist.name + " · " + stringResource(R.string.ft_albums),
                            back = { subview = "overview" },
                        )
                        ListeningRetry(albumsNotice, { actions.openArtist(artist) })
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(152.dp),
                                state = albumsGridState,
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                items(displayedAlbums, key = { it.id }) { album ->
                                    ListeningAlbumCard(album, loader, Modifier.fillMaxWidth().testTag("artist_album_" + album.id)) {
                                        actions.openAlbum(album)
                                    }
                                }
                                if (state.artistAlbumsHasMore) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        AutoLoadMore(
                                            gridState = albumsGridState,
                                            hasMore = state.artistAlbumsHasMore,
                                            loading = state.artistAlbumsLoading,
                                            loadingMore = state.artistAlbumsLoadingMore,
                                            failed = state.artistAlbumsNotice.blocksAutoLoadMore(),
                                            load = actions::loadMoreArtistAlbums,
                                        )
                                    }
                                }
                            }
                            if (state.artistAlbumsLoading) {
                                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                            }
                        }
                    }
                }
                else -> {
                    val topBackdrop = rememberFlareBackdropState()
                    val freezeBackdrop = LocalBackdropFreezeProvider.current
                    val pageActive = LocalSecondaryPageActive.current
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize().flareBackdropSource(
                                state = topBackdrop,
                                bandHeight = topInset + 104.dp,
                                band = FlareBackdropBand.TOP,
                                enabled = pageActive,
                                freeze = freezeBackdrop,
                            ),
                            contentPadding = PaddingValues(bottom = bottomInset),
                        ) {
                        item(key = "artist-hero") {
                            Box(Modifier.fillMaxWidth().height(316.dp + topInset)) {
                                val heroCoverReq = rememberCoverImageRequestPx(heroImageUrl, loader, PlayerPrewarmArtworkPx)
                                if (loader != null && heroCoverReq != null && heroImageUrl != null) {
                                    SessionArtwork(
                                        model = heroCoverReq,
                                        imageLoader = loader,
                                        contentDescription = artist.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                        onError = { failedHero = failedHero + heroImageUrl },
                                    )
                                } else {
                                    Box(
                                        Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(
                                                listOf(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.colorScheme.background),
                                            ),
                                        ),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(ClientIcons.Artist, null, Modifier.size(96.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.25f))
                                    }
                                }
                                // Independent dark cinema scrim guarantees >= 4.5:1 white text contrast in both light and dark themes
                                // including light/white fallback artwork, two-line artist names, and 200% font scale.
                                Box(
                                    Modifier.fillMaxSize().background(
                                        Brush.verticalGradient(
                                            0f to Color.Black.copy(alpha = 0.24f),
                                            0.30f to Color.Black.copy(alpha = 0.48f),
                                            0.56f to Color.Black.copy(alpha = 0.72f),
                                            1f to Color.Black.copy(alpha = 0.88f),
                                        ),
                                    ),
                                )
                                Column(
                                    Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 20.dp, vertical = 18.dp),
                                ) {
                                    val artistHeroLabel = if (artist.isMergedMultiSource || availableSources.size >= 2) {
                                        stringResource(R.string.ft_artist_label)
                                    } else {
                                        withMusicSource(stringResource(R.string.ft_artist_label), artist.canonicalSource ?: artist.source)
                                    }
                                    Text(
                                        artistHeroLabel,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        style = MaterialTheme.typography.labelLarge,
                                        color = Color.White.copy(alpha = 0.90f),
                                    )
                                    Text(
                                        artist.name,
                                        style = MaterialTheme.typography.displaySmall,
                                        fontWeight = FontWeight.Bold,
                                        color = Color.White,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Spacer(Modifier.height(14.dp))
                                    val heroActionColors = IconButtonDefaults.filledTonalIconButtonColors(
                                        containerColor = Color.White.copy(alpha = 0.18f),
                                        contentColor = Color.White,
                                        disabledContainerColor = Color.White.copy(alpha = 0.08f),
                                        disabledContentColor = Color.White.copy(alpha = 0.38f),
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        FilledIconButton(
                                            onClick = { actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs) },
                                            enabled = displayedSongs.isNotEmpty(),
                                            shape = CircleShape,
                                            colors = IconButtonDefaults.filledIconButtonColors(
                                                containerColor = Color(0xFF18181B).copy(alpha = 0.88f),
                                                contentColor = Color.White,
                                                disabledContainerColor = Color(0xFF18181B).copy(alpha = 0.36f),
                                                disabledContentColor = Color.White.copy(alpha = 0.38f),
                                            ),
                                            modifier = Modifier.size(56.dp).testTag("artist_play"),
                                        ) {
                                            Icon(ClientIcons.Play, stringResource(R.string.ft_play), Modifier.size(26.dp))
                                        }
                                        FilledTonalIconButton(
                                            onClick = { actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs, 0, shuffle = true) },
                                            enabled = displayedSongs.isNotEmpty(),
                                            shape = CircleShape,
                                            colors = heroActionColors,
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_shuffle"),
                                        ) {
                                            Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(22.dp))
                                        }
                                    }
                                }
                            }
                        }
                        if (state.artistSourceWarnings.isNotEmpty()) item(key = "artist-source-warnings") {
                            SourceWarningsBanner(
                                warnings = state.artistSourceWarnings,
                                musicSources = state.musicSources,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                                onRetry = { actions.openArtist(artist) },
                            )
                        }
                        if (state.libraryItemMutationRef?.key == libraryRef.key && state.libraryMutationNotice != null) {
                            item(key = "artist_library_notice") { Notice(state.libraryMutationNotice, Modifier.padding(horizontal = 16.dp)) }
                        }

                        val notice = tracksNotice ?: albumsNotice
                        if (notice != null) {
                            item(key = "artist-notice") {
                                ListeningRetry(notice, { actions.openArtist(artist) })
                            }
                        }

                        item(key = "artist-songs-section") {
                            ListeningSectionHeader(
                                title = stringResource(R.string.ft_songs),
                                canViewAll = displayedSongs.size > 16 || state.artistHasMore,
                                onAction = if (displayedSongs.isNotEmpty()) {{ subview = "songs" }} else null,
                                actionTag = "artist_all_songs",
                            )
                            if (state.artistLoading && displayedSongs.isEmpty()) {
                                LinearProgressIndicator(
                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                                )
                            } else if (!state.artistLoading && displayedSongs.isEmpty()) {
                                Text(stringResource(R.string.ft_empty_search), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                UnifiedSongSectionList(
                                    songs = displayedSongs,
                                    currentSongId = state.playback.current?.id,
                                    playing = state.playback.playing,
                                    buffering = state.playback.buffering,
                                    loader = loader,
                                    limit = 16,
                                    tagPrefix = "artist_song_",
                                    menuSourceFor = { _, index ->
                                        SongMenuSource.Collection(artist.listeningOrigin(), displayedSongs, index)
                                    },
                                ) { _, index -> actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs, index) }
                            }
                        }

                        item(key = "artist-albums-section") {
                            ListeningSectionHeader(
                                title = stringResource(R.string.ft_albums),
                                canViewAll = displayedAlbums.size > 3 || state.artistAlbumsHasMore,
                                onAction = if (displayedAlbums.isNotEmpty()) {{ subview = "albums" }} else null,
                                actionTag = "artist_all_albums",
                            )
                            if (!state.artistLoading && !state.artistAlbumsLoading && displayedAlbums.isEmpty()) {
                                Text(stringResource(R.string.ft_listening_empty_albums), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                LazyRow(
                                    Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(displayedAlbums.take(12), key = { it.id }) { album ->
                                        ListeningAlbumCard(album, loader, Modifier.width(152.dp).testTag("artist_album_" + album.id)) {
                                            actions.openAlbum(album)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    // Overlay floating glass controls over hero & scrolled content
                    CompositionLocalProvider(LocalFlareBackdropState provides topBackdrop) {
                    Row(
                        Modifier.fillMaxWidth()
                            .padding(top = topInset + 4.dp, start = 12.dp, end = 12.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val iconTint = MaterialTheme.colorScheme.onSurface
                        Box(
                            Modifier
                                .size(FlareTokens.TouchTargetMin)
                                .flareGlassSurface(shape = CircleShape, elevation = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconButton(onClick = actions::closeArtist) {
                                Icon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), tint = iconTint)
                            }
                        }
                        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                            androidx.compose.animation.AnimatedVisibility(
                                visible = scrolledPastHero,
                                enter = fadeIn(tween(180)),
                                exit = fadeOut(tween(150)),
                            ) {
                                Box(
                                    Modifier
                                        .padding(horizontal = 8.dp)
                                        .flareGlassSurface(shape = CircleShape, elevation = 8.dp)
                                        .padding(horizontal = 16.dp, vertical = 9.dp),
                                ) {
                                    Text(
                                        artist.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        if (availableSources.size >= 2) {
                            SourceFilterMenuButton(
                                sourceIds = availableSources,
                                selectedSource = effectiveSource,
                                onSelect = { src ->
                                    selectedSource = src
                                    actions.selectArtistSourceFilter(src)
                                },
                                testTag = "artist_source_filter",
                                onHero = false,
                                glassTrigger = true,
                                idleSurfaceColor = Color.Transparent,
                                idleIconTint = iconTint,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                        }
                        Box(
                            Modifier
                                .size(FlareTokens.TouchTargetMin)
                                .flareGlassSurface(shape = CircleShape, elevation = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            IconButton(
                                onClick = { artistMenuOpen = true },
                                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_more"),
                            ) {
                                Icon(ClientIcons.More, stringResource(R.string.ft_more_options), tint = iconTint)
                            }
                        }
                    }
                    }
                    }
                }
            }
            }
        }
        if (artistMenuOpen) {
            ArtistActionsSheet(
                artist = artist,
                avatarUrl = heroImageUrl,
                hasSongs = displayedSongs.isNotEmpty(),
                loading = state.artistLoading,
                online = true,
                loader = loader,
                onPlay = {
                    artistMenuDismiss.dismiss {
                        artistMenuOpen = false
                        actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs)
                    }
                },
                onShuffle = {
                    artistMenuDismiss.dismiss {
                        artistMenuOpen = false
                        actions.playCollectionSongs(artist.listeningOrigin(), displayedSongs, 0, shuffle = true)
                    }
                },
                onEnqueue = {
                    actions.enqueue(displayedSongs)
                    artistMenuDismiss.dismiss { artistMenuOpen = false }
                },
                onAddToPlaylist = interaction?.let { host ->
                    {
                        artistMenuDismiss.dismiss {
                            artistMenuOpen = false
                            host.addToPlaylists(displayedSongs)
                        }
                    }
                },
                savedToLibrary = saved,
                saveToLibraryEnabled = !state.libraryMutationBusy,
                onToggleLibrary = { if (saved != null) actions.setLibraryItemSaved(libraryRef, !saved) },
                saveLibraryNotice = state.libraryMutationNotice.takeIf { state.libraryItemMutationRef?.key == libraryRef.key },
                onMergeArtist = if (canManageArtist) {
                    {
                        artistMenuDismiss.dismiss {
                            artistMenuOpen = false
                            manageArtistOpen = true
                        }
                    }
                } else null,
                onDismiss = { artistMenuOpen = false },
                dismissHandle = artistMenuDismiss,
            )
        }
    }
}

@Composable
private fun SourceWarningsBanner(
    warnings: List<SourceWarning>,
    musicSources: List<MusicSource>,
    modifier: Modifier = Modifier,
    onRetry: () -> Unit,
) {
    val namesById = remember(musicSources) { musicSources.associate { it.id to it.displayName } }
    val sourceLabels = warnings.map { namesById[it.source]?.takeIf(String::isNotBlank) ?: musicSourceName(it.source) }.distinct()
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
        modifier = modifier.fillMaxWidth().testTag("artist_source_warnings"),
    ) {
        Row(
            Modifier.padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = listOf(stringResource(R.string.ft_notice_partial_sources), sourceLabels.joinToString(" · "))
                    .filter(String::isNotBlank)
                    .joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onRetry, modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin)) {
                Text(stringResource(R.string.ft_retry))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ArtistPhotoCredit(attribution: ArtistPhotoAttribution, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val safePageUrl = safeExternalHttpsUrl(attribution.pageUrl)
    val safeLicenseUrl = safeExternalHttpsUrl(attribution.licenseUrl)
    val hasPageUrl = safePageUrl != null
    val hasLicense = attribution.license.isNotBlank()
    val isKugou = safePageUrl?.contains("kugou", ignoreCase = true) == true ||
        attribution.credit?.equals("KuGou", ignoreCase = true) == true
    if (attribution.credit.isNullOrBlank() && !hasPageUrl && !hasLicense) return
    Column(modifier.fillMaxWidth()) {
        attribution.credit?.takeIf(String::isNotBlank)?.let { credit ->
            Text(stringResource(R.string.ft_artist_photo_credit, credit), style = MaterialTheme.typography.labelMedium, color = labelColor)
        }
        if (hasPageUrl || hasLicense) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                if (safePageUrl != null) {
                    TextButton(
                        onClick = { runCatching { uriHandler.openUri(safePageUrl) } },
                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_original"),
                    ) {
                        Text(
                            stringResource(
                                if (isKugou) R.string.ft_artist_photo_original_kugou
                                else R.string.ft_artist_photo_original,
                            ),
                        )
                    }
                }
                if (hasLicense) {
                    val license = stringResource(R.string.ft_artist_photo_license, attribution.license)
                    if (safeLicenseUrl != null) {
                        TextButton(
                            onClick = { runCatching { uriHandler.openUri(safeLicenseUrl) } },
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_license"),
                        ) { Text(license) }
                    } else {
                        Text(license, style = MaterialTheme.typography.labelMedium, color = labelColor)
                    }
                }
            }
        }
    }
}

internal fun safeExternalHttpsUrl(raw: String?): String? {
    val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 1200 } ?: return null
    val parsed = trimmed.toHttpUrlOrNull() ?: return null
    if (!parsed.isHttps || parsed.username.isNotEmpty() || parsed.password.isNotEmpty()) return null
    return parsed.toString()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningStatsPage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
) {
    var artistsTab by remember { mutableStateOf(false) }
    val songsListState = rememberLazyListState()
    val artistsListState = rememberLazyListState()
    val ranked = state.playStats?.songs.orEmpty()
    val totalPlays = state.playStats?.totalPlays ?: ranked.sumOf { it.playCount }
    val leadSong = ranked.firstOrNull { !it.song.coverUrl.isNullOrBlank() }?.song ?: ranked.firstOrNull()?.song

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("listening_stats"),
    ) {
        val splitPane = maxWidth >= 840.dp
        val outerMaxWidth = maxWidth
        DetailAmbientBackdrop(coverUrl = leadSong?.coverUrl, loader = loader, topInset = topInset)

        Column(Modifier.fillMaxSize().padding(top = topInset)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp).heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(
                icon = ClientIcons.ChevronLeft,
                description = stringResource(R.string.ft_back),
                onClick = onBack,
                modifier = Modifier.testTag("stats_close"),
            )
            if (splitPane) {
                Spacer(Modifier.weight(1f))
            } else {
                Text(
                    text = stringResource(R.string.ft_listening_statistics),
                    modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                    style = MaterialTheme.typography.headlineMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        @Composable
        fun StatsListBody(showArtists: Boolean, contentModifier: Modifier, showCompactPlayAll: Boolean) {
            val artists = if (showArtists) {
                remember(ranked) {
                    ranked.flatMap { rankedSong ->
                        listeningArtistNames(rankedSong.song.artist).map { it to rankedSong.playCount }
                    }
                        .groupBy({ it.first }, { it.second })
                        .mapValues { it.value.sum() }
                        .entries
                        .sortedByDescending { it.value }
                }
            } else emptyList()
            val artistLinks = if (showArtists) {
                remember(ranked) {
                    ranked.flatMap { it.song.relatedArtists() }.filter { it.id != null }
                        .groupBy { it.name }.mapValues { (_, matches) -> matches.distinctBy { it.id }.singleOrNull() }
                }
            } else emptyMap()
            val artistCoversById = rememberArtistCoversById(state)
            val artistFallbackCovers = if (showArtists) {
                remember(ranked) {
                    buildMap<String, String> {
                        ranked.forEach { row ->
                            val url = row.song.coverUrl?.takeIf(String::isNotBlank) ?: return@forEach
                            listeningArtistNames(row.song.artist).forEach { name ->
                                val key = name.lowercase()
                                if (!containsKey(key)) put(key, url)
                            }
                        }
                    }
                }
            } else emptyMap()
            LazyColumn(
                state = if (showArtists) artistsListState else songsListState,
                modifier = contentModifier,
                contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
            ) {
                if (showCompactPlayAll && !showArtists && ranked.isNotEmpty()) {
                    item(key = "stats-compact-header") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                pluralStringResource(R.plurals.ft_listening_play_count, totalPlays.toInt(), totalPlays.toInt()),
                                Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            FilledIconButton(
                                onClick = { actions.playSongs(ranked.map { it.song }, 0) },
                                shape = CircleShape,
                                colors = FlareTokens.primaryActionIconColors(),
                                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("stats_play_all"),
                            ) {
                                Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(22.dp))
                            }
                        }
                    }
                }
                val empty = if (showArtists) artists.isEmpty() else ranked.isEmpty()
                if (!state.statsLoading && empty) {
                    item {
                        EmptyContent(
                            message = stringResource(R.string.ft_listening_empty_stats),
                            retry = null,
                            modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
                        )
                    }
                }
                if (showArtists) {
                    itemsIndexed(artists, key = { _, artist -> artist.key }) { index, artist ->
                        val rank = index + 1
                        val linked = artistLinks[artist.key]
                        val coverUrl = linked?.id?.let { artistCoversById[it] }
                            ?: linked?.coverUrl?.takeIf(String::isNotBlank)
                            ?: linked?.photo?.url?.takeIf(String::isNotBlank)
                            ?: artistFallbackCovers[artist.key.lowercase()]
                        val avatarArtist = linked?.copy(coverUrl = linked.coverUrl ?: coverUrl)
                            ?: Artist(name = artist.key, coverUrl = coverUrl)
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 64.dp)
                                .then(linked?.let {
                                    Modifier.clickable { actions.openArtist(it) }
                                } ?: Modifier)
                                .padding(horizontal = 20.dp, vertical = 10.dp)
                                .testTag("stats_artist_${artist.key}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                rank.toString(),
                                style = MaterialTheme.typography.titleSmall.copy(
                                    fontFeatureSettings = "tnum",
                                    fontWeight = if (rank <= 3) FontWeight.Bold else FontWeight.Medium,
                                ),
                                color = if (rank <= 3) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.widthIn(min = 24.dp),
                            )
                            ArtistAvatar(
                                artist = avatarArtist,
                                loader = loader,
                                modifier = Modifier.size(48.dp),
                                size = 48.dp,
                                iconSize = 22.dp,
                            )
                            Text(artist.key, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                pluralStringResource(R.plurals.ft_listening_play_count, artist.value.toInt(), artist.value.toInt()),
                                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                            )
                        }
                    }
                } else {
                    itemsIndexed(ranked, key = { _, row -> row.song.id }) { index, row ->
                        SongRow(
                            song = row.song,
                            imageLoader = loader,
                            current = row.song.id == state.playback.current?.id,
                            playing = state.playback.playing,
                            buffering = row.song.id == state.playback.current?.id && state.playback.buffering,
                            leadingRank = index + 1,
                            trailingMeta = pluralStringResource(R.plurals.ft_listening_play_count, row.playCount.toInt(), row.playCount.toInt()),
                            modifier = Modifier.testTag("stats_song_${row.song.id}"),
                            menuSource = SongMenuSource.Collection(null, ranked.map { it.song }, index),
                        ) {
                            actions.playSongs(ranked.map { it.song }, index)
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            val statsTabsRow: @Composable (Modifier) -> Unit = { rowMod ->
                Row(
                    rowMod,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(
                        Triple(false, R.string.ft_songs, "stats_tab_songs"),
                        Triple(true, R.string.ft_listening_artists, "stats_tab_artists"),
                    ).forEach { (isArtists, labelRes, tag) ->
                        val active = artistsTab == isArtists
                        LibraryFilterPill(
                            label = stringResource(labelRes),
                            selected = active,
                            tag = tag,
                            onClick = { artistsTab = isArtists },
                        )
                    }
                }
            }
            if (splitPane) {
                val leftPaneWidth = (outerMaxWidth * 0.38f).coerceIn(320.dp, 420.dp)
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.width(leftPaneWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 28.dp, end = 24.dp, top = 12.dp, bottom = bottomInset + 16.dp)
                            .testTag("stats_split_left"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (leadSong != null) {
                            Artwork(
                                song = leadSong,
                                loader = loader,
                                modifier = Modifier.widthIn(max = 248.dp).fillMaxWidth().aspectRatio(1f),
                                radius = 16.dp,
                                placeholderSize = 48.dp,
                                decodeSize = 248.dp,
                            )
                            Spacer(Modifier.height(18.dp))
                        }
                        Text(
                            stringResource(R.string.ft_listening_statistics),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        if (totalPlays > 0 || ranked.isNotEmpty()) {
                            Text(
                                listOfNotNull(
                                    totalPlays.takeIf { it > 0 }?.let {
                                        pluralStringResource(R.plurals.ft_listening_play_count, it.toInt(), it.toInt())
                                    },
                                    ranked.size.takeIf { it > 0 }?.let {
                                        pluralStringResource(R.plurals.ft_listening_tracks_count, it, it)
                                    },
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            )
                        }
                        if (!artistsTab && ranked.isNotEmpty()) {
                            Spacer(Modifier.height(18.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledIconButton(
                                    onClick = { actions.playSongs(ranked.map { it.song }, 0) },
                                    shape = CircleShape,
                                    colors = FlareTokens.primaryActionIconColors(),
                                    modifier = Modifier.size(64.dp).testTag("stats_play_all"),
                                ) {
                                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                                }
                                FilledTonalIconButton(
                                    onClick = { actions.playSongs(ranked.map { it.song }, 0, shuffle = true) },
                                    enabled = ranked.size > 1,
                                    shape = CircleShape,
                                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("stats_shuffle"),
                                ) {
                                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                                }
                            }
                        }
                        ListeningRetry(state.statsNotice, actions::refreshPlayStats)
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        statsTabsRow(
                            Modifier.widthIn(max = 720.dp)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                        )
                        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                            AnimatedContent(
                                targetState = artistsTab,
                                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                                label = "stats_split_tab",
                            ) { showArtists ->
                                StatsListBody(
                                    showArtists = showArtists,
                                    contentModifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                                    showCompactPlayAll = false,
                                )
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    statsTabsRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                    ListeningRetry(state.statsNotice, actions::refreshPlayStats)
                    val listModifier = if (outerMaxWidth >= 600.dp) {
                        Modifier.widthIn(max = 680.dp).fillMaxSize()
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        AnimatedContent(
                            targetState = artistsTab,
                            transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                            label = "stats_compact_tab",
                        ) { showArtists ->
                            StatsListBody(
                                showArtists = showArtists,
                                contentModifier = listModifier,
                                showCompactPlayAll = true,
                            )
                        }
                    }
                }
            }
            if (state.statsLoading) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            }
        }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningSearchPage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
    isActiveTab: Boolean = true,
    backdropActive: Boolean = state.destination == MainDestination.SEARCH,
) {
    var query by rememberSaveable { mutableStateOf(state.query) }
    var submittedQuery by rememberSaveable { mutableStateOf(state.query.trim()) }
    var sectionDetail by rememberSaveable(submittedQuery) { mutableStateOf("overview") }
    val preSearchListState = rememberLazyListState()
    val overviewListState = rememberLazyListState()
    val artistsDetailListState = rememberLazyListState()
    val songsDetailListState = rememberLazyListState()
    val albumsDetailGridState = rememberLazyGridState()
    var submitNonce by remember { mutableIntStateOf(0) }
    LaunchedEffect(submittedQuery, submitNonce) {
        overviewListState.scrollToItem(0)
        artistsDetailListState.scrollToItem(0)
        songsDetailListState.scrollToItem(0)
        albumsDetailGridState.scrollToItem(0)
    }
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce <= 0) return@LaunchedEffect
        if (submittedQuery.isBlank()) {
            preSearchListState.animateScrollToItem(0)
        } else {
            when (sectionDetail) {
                "artists" -> artistsDetailListState.animateScrollToItem(0)
                "songs" -> songsDetailListState.animateScrollToItem(0)
                "albums" -> albumsDetailGridState.animateScrollToItem(0)
                else -> overviewListState.animateScrollToItem(0)
            }
        }
    }
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val searchFocusRequester = remember { FocusRequester() }
    val multiSelect = rememberSongMultiSelectState()
    var editingRecent by remember { mutableStateOf(false) }
    val hasRecentItems = state.recentSearchTerms.isNotEmpty() || state.recentSearches.isNotEmpty()
    LaunchedEffect(submittedQuery) {
        multiSelect.exit()
        editingRecent = false
    }
    LaunchedEffect(isActiveTab) {
        if (!isActiveTab) {
            if (multiSelect.active) multiSelect.exit()
            editingRecent = false
        }
    }
    LaunchedEffect(hasRecentItems) {
        if (!hasRecentItems) editingRecent = false
    }
    LaunchedEffect(state.songs) { multiSelect.prune(state.songs.map { it.id }.toSet()) }
    BackHandler(enabled = isActiveTab && sectionDetail != "overview") { sectionDetail = "overview" }
    BackHandler(enabled = isActiveTab && multiSelect.active) { multiSelect.exit() }
    BackHandler(enabled = isActiveTab && submittedQuery.isBlank() && editingRecent) { editingRecent = false }
    BindBatchSongActions(
        ownerKey = "search",
        visible = multiSelect.active && isActiveTab,
        selectedSongs = multiSelect.selectedSongs(state.songs),
        state = state,
        actions = actions,
        removeMode = BatchRemoveMode.NONE,
        onExitMultiSelect = multiSelect::exit,
    )

    fun submitSearch(target: String = query) {
        val cleaned = target.trim()
        query = target
        submittedQuery = cleaned
        sectionDetail = "overview"
        submitNonce++
        focusManager.clearFocus()
        keyboard?.hide()
        actions.search(cleaned)
    }

    LaunchedEffect(state.query) {
        val cleaned = state.query.trim()
        if (cleaned != submittedQuery) {
            query = state.query
            submittedQuery = cleaned
            sectionDetail = "overview"
        }
    }
    val activeSearching = submittedQuery.isNotBlank()
    val waitingForQuery = activeSearching && submittedQuery != state.query.trim()
    val songNotice = state.notice.browseNotice()
    val artistNotice = state.artistsNotice.browseNotice()
    val albumNotice = state.albumSearchNotice.browseNotice()
    val enabledSearchSources = remember(state.musicSources) { state.musicSources.filter { it.status != "disabled" } }
    val searchSourceIds = remember(enabledSearchSources, state.songs, state.artists, state.searchAlbums, state.searchSourceFilter, submittedQuery) {
        catalogFilterSourceIds(
            enabledIds = enabledSearchSources.map { it.id },
            selected = state.searchSourceFilter,
            present = if (submittedQuery.isBlank()) {
                emptyList()
            } else {
                state.songs.mapNotNull { it.catalogSourceKey() } +
                    state.artists.flatMap { it.catalogSourceKeys() } +
                    state.searchAlbums.mapNotNull { it.catalogSourceKey() }
            },
        )
    }
    LaunchedEffect(state.musicSources.isEmpty()) {
        if (state.musicSources.isEmpty()) actions.refreshMusicSources()
    }
    val hasPartialSourceWarning = songNotice == ClientNotice.SOME_SOURCES_UNAVAILABLE ||
        artistNotice == ClientNotice.SOME_SOURCES_UNAVAILABLE ||
        albumNotice == ClientNotice.SOME_SOURCES_UNAVAILABLE
    val isSearchBusy = activeSearching && (waitingForQuery || state.loading || state.artistsLoading || state.albumSearchLoading)
    val hasAnySearchResults = state.songs.isNotEmpty() || state.artists.isNotEmpty() ||
        state.searchAlbums.isNotEmpty() || state.searchPlaylists.isNotEmpty()
    val suppressPartialBanner = state.searchSourceFilter.isEmpty() && hasAnySearchResults
    val visibleSongNotice = songNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val visibleArtistNotice = artistNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val visibleAlbumNotice = albumNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val songCoverLookup = remember(activeSearching, state.recentSearches, state.songs, state.discoverySongs, state.playHistory) {
        if (activeSearching || state.recentSearches.isEmpty()) {
            emptyMap()
        } else {
            val wantedIds = state.recentSearches.mapNotNullTo(HashSet()) { entry ->
                entry.id.takeIf { entry.type != "artist" }
            }
            if (wantedIds.isEmpty()) {
                emptyMap()
            } else {
                buildMap(wantedIds.size) {
                    fun scan(list: List<Song>) {
                        for (item in list) {
                            val url = item.coverUrl
                            if (item.id in wantedIds && !url.isNullOrBlank()) {
                                put(item.id, url)
                            }
                        }
                    }
                    scan(state.songs)
                    scan(state.discoverySongs)
                    scan(state.playHistory)
                }
            }
        }
    }
    val artistCoversById = rememberArtistCoversById(state)

    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("search_page"),
        glassHeader = true,
        backdropActive = backdropActive,
        headerContent = {
            val topBarMode = when {
                multiSelect.active -> "multiselect"
                activeSearching && sectionDetail != "overview" -> "subview:$sectionDetail"
                else -> "search"
            }
            AnimatedContent(
                targetState = topBarMode,
                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                modifier = Modifier.weight(1f),
                label = "search_topbar",
            ) { mode ->
                when {
                    mode == "multiselect" -> {
                        Box(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .flareGlassSurface(shape = RoundedCornerShape(24.dp), elevation = 10.dp),
                        ) {
                            MultiSelectTopBar(
                                selectedCount = multiSelect.selectedIds.size,
                                allSelected = multiSelect.allSelected(state.songs.map { it.id }),
                                tagPrefix = "search",
                                onSelectAllToggle = { multiSelect.toggleSelectAll(state.songs.map { it.id }) },
                                onExit = multiSelect::exit,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    mode.startsWith("subview:") -> {
                        val subview = mode.removePrefix("subview:")
                        val titleRes = when (subview) {
                            "artists" -> R.string.ft_listening_artists
                            "songs" -> R.string.ft_songs
                            else -> R.string.ft_albums
                        }
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .flareGlassSurface(shape = RoundedCornerShape(24.dp), elevation = 10.dp)
                                .padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            ActionIcon(
                                icon = ClientIcons.ChevronLeft,
                                description = stringResource(R.string.ft_back),
                                onClick = { sectionDetail = "overview" },
                                modifier = Modifier.testTag("search_subview_back"),
                            )
                            Text(
                                text = stringResource(titleRes),
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                            )
                            if (subview == "songs" && state.songs.isNotEmpty()) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ActionIcon(
                                        icon = ClientIcons.MultiSelect,
                                        description = stringResource(R.string.ft_multiselect),
                                        onClick = { multiSelect.enter() },
                                        modifier = Modifier.testTag("search_detail_multiselect"),
                                    )
                                    ActionIcon(
                                        icon = ClientIcons.Play,
                                        description = stringResource(R.string.ft_play_all),
                                        onClick = { actions.playSongs(state.songs, 0) },
                                        modifier = Modifier.testTag("search_detail_play_all"),
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Box(
                                modifier = Modifier.weight(1f)
                                    .height(48.dp)
                                    .flareGlassSurface(shape = CircleShape, elevation = 10.dp)
                                    .clickable(
                                        interactionSource = remember { MutableInteractionSource() },
                                        indication = null,
                                    ) { searchFocusRequester.requestFocus() },
                            ) {
                    Row(
                        Modifier.fillMaxSize().padding(start = 16.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    stringResource(R.string.ft_search_hint),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            BasicTextField(
                                value = query,
                                onValueChange = { next ->
                                    query = next
                                    if (next.isEmpty() && submittedQuery.isNotEmpty()) {
                                        submittedQuery = ""
                                        sectionDetail = "overview"
                                        actions.search("")
                                    }
                                },
                                singleLine = true,
                                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { submitSearch() }),
                                modifier = Modifier.fillMaxWidth().focusRequester(searchFocusRequester).testTag("search_field"),
                            )
                        }
                        AnimatedVisibility(
                            visible = query.isNotEmpty(),
                            enter = fadeIn(FlareMotion.fastTween()) + scaleIn(FlareMotion.fastTween(), initialScale = 0.8f),
                            exit = fadeOut(FlareMotion.fastTween()) + scaleOut(FlareMotion.fastTween(), targetScale = 0.8f),
                        ) {
                            IconButton(
                                onClick = {
                                    query = ""
                                    submittedQuery = ""
                                    sectionDetail = "overview"
                                    actions.search("")
                                },
                                modifier = Modifier.size(40.dp),
                            ) {
                                Icon(
                                    ClientIcons.Close,
                                    stringResource(R.string.ft_clear_search),
                                    Modifier.size(16.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        if (searchSourceIds.size >= 2) {
                            SourceFilterMenuButton(
                                sourceIds = searchSourceIds,
                                selectedSource = state.searchSourceFilter,
                                onSelect = actions::selectSearchSourceFilter,
                                warnings = state.searchSourceWarnings,
                                onRetry = {
                                    actions.retrySearchSongs()
                                    actions.retrySearchArtists()
                                    actions.retrySearchAlbums()
                                },
                                testTag = "search_source_filter",
                                compact = true,
                            )
                        }
                        IconButton(
                            onClick = {
                                if (query.isBlank()) {
                                    searchFocusRequester.requestFocus()
                                    keyboard?.show()
                                } else {
                                    submitSearch()
                                }
                            },
                            enabled = !isSearchBusy,
                            modifier = Modifier.size(44.dp).testTag("search_submit"),
                        ) {
                            if (isSearchBusy) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            } else {
                                Icon(
                                    ClientIcons.Search,
                                    stringResource(R.string.ft_search_action),
                                    Modifier.size(18.dp),
                                    tint = if (query.isNotBlank()) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
                        }
                    }
                }
            }
        },
    ) { topClearance ->
        val anyLoading = if (activeSearching) {
            waitingForQuery || state.loading || state.artistsLoading || state.albumSearchLoading
        } else {
            state.loading && songNotice == null
        }
        val searchDensity = LocalDensity.current
        val searchForwardSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
        val searchOffsetPx = with(searchDensity) { 52.dp.roundToPx() } * searchForwardSign
        Box(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = activeSearching,
                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                label = "search_mode_transition",
            ) { isSearching ->
            if (!isSearching) {
                // PRE-SEARCH: Single "Recent searches" section cleanly split by whitespace into
                // 1) Text search history pills (removable individually) and
                // 2) Direct picks (opened songs / artists / albums / playlists, no nested card backgrounds).
                LazyColumn(
                    state = preSearchListState,
                    modifier = Modifier.fillMaxSize().testTag("search_home_feed"),
                    contentPadding = PaddingValues(top = topClearance + 4.dp, bottom = bottomInset),
                ) {
                    state.searchHistoryNotice?.let { notice ->
                        item(key = "search-history-notice") {
                            Notice(notice, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        }
                    }
                    if (state.recentSearchTerms.isNotEmpty() || state.recentSearches.isNotEmpty()) {
                        item(key = "recent-searches") {
                            Column(Modifier.fillMaxWidth().testTag("recent_searches")) {
                                Row(
                                    Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 4.dp, bottom = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(R.string.ft_listening_recent_searches),
                                        Modifier.weight(1f),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    ActionIcon(
                                        icon = if (editingRecent) ClientIcons.Check else ClientIcons.Edit,
                                        description = stringResource(if (editingRecent) R.string.ft_done else R.string.ft_edit),
                                        onClick = { editingRecent = !editingRecent },
                                        selected = editingRecent,
                                        modifier = Modifier.testTag("recent_searches_edit"),
                                    )
                                    ActionIcon(
                                        icon = ClientIcons.Trash,
                                        description = stringResource(R.string.ft_listening_clear),
                                        onClick = {
                                            editingRecent = false
                                            actions.clearRecentSearchHistory()
                                        },
                                        modifier = Modifier.testTag("recent_searches_clear"),
                                    )
                                }
                                if (state.recentSearchTerms.isNotEmpty()) {
                                    var termsExpanded by rememberSaveable { mutableStateOf(false) }
                                    RecentSearchTermsFlow(
                                        terms = state.recentSearchTerms,
                                        expanded = termsExpanded,
                                        editing = editingRecent,
                                        onToggleExpanded = { termsExpanded = !termsExpanded },
                                        onSelect = { term -> submitSearch(term) },
                                        onEnterEdit = { editingRecent = true },
                                        onRemove = actions::removeRecentSearchTerm,
                                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                                    )
                                }
                                if (state.recentSearchTerms.isNotEmpty() && state.recentSearches.isNotEmpty()) {
                                    Spacer(Modifier.height(22.dp))
                                }
                                if (state.recentSearches.isNotEmpty()) {
                                    LazyRow(
                                        Modifier.fillMaxWidth().padding(top = 2.dp),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                                    ) {
                                        items(state.recentSearches, key = { it.type + ":" + it.id }) { entry ->
                                            RecentSearchEntityCard(
                                                entry = entry,
                                                coverUrl = if (entry.type == "artist") {
                                                    artistCoversById[entry.id]
                                                } else {
                                                    songCoverLookup[entry.id]
                                                },
                                                loader = loader,
                                                editing = editingRecent,
                                                onOpen = {
                                                    actions.openRecentSearch(entry)
                                                },
                                                onEnterEdit = { editingRecent = true },
                                                onRemove = { actions.removeRecentSearch(entry) },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        item(key = "search-empty-recent") {
                            Box(
                                Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    stringResource(R.string.ft_search_intro),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                        }
                    }
                }
            } else {
                // POST-SEARCH: Web-aligned horizontal multi-section overview + View All subviews.
                CompositionLocalProvider(LocalShowSourceBadges provides true) {
                AnimatedContent(
                    targetState = sectionDetail,
                    transitionSpec = {
                        secondaryPageTransition(
                            forward = targetState != "overview",
                            offsetPx = searchOffsetPx,
                        )
                    },
                    modifier = Modifier.fillMaxSize(),
                    label = "search_section_detail",
                ) { activeSectionDetail ->
                when (activeSectionDetail) {
                    "artists" -> {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(top = topClearance)) {
                            Column(Modifier.fillMaxSize()) {
                                ListeningRetry(notice = visibleArtistNotice, retry = actions::retrySearchArtists, tag = "search_artists_retry")
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                    LazyColumn(
                                        state = artistsDetailListState,
                                        modifier = (
                                            if (this@BoxWithConstraints.maxWidth >= 600.dp) Modifier.widthIn(max = 720.dp).fillMaxSize()
                                            else Modifier.fillMaxSize()
                                        ).testTag("catalog_list"),
                                        contentPadding = PaddingValues(bottom = bottomInset),
                                    ) {
                                        if (!state.artistsLoading && artistNotice == null && state.artists.isEmpty()) {
                                            item {
                                                EmptyContent(
                                                    message = stringResource(R.string.ft_listening_empty_artists),
                                                    retry = null,
                                                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                                )
                                            }
                                        }
                                        items(state.artists, key = { it.id ?: ("local:" + it.name) }) { artist ->
                                            ListeningArtistTile(artist, loader) { actions.openArtist(artist) }
                                        }
                                        if (state.artistsHasMore) item {
                                            AutoLoadMore(
                                                listState = artistsDetailListState,
                                                hasMore = state.artistsHasMore,
                                                loading = state.artistsLoading,
                                                loadingMore = state.artistsLoadingMore,
                                                failed = state.artistsNotice.blocksAutoLoadMore(),
                                                load = actions::loadMoreArtists,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "songs" -> {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(top = topClearance)) {
                            Column(Modifier.fillMaxSize()) {
                                ListeningRetry(notice = visibleSongNotice, retry = actions::retrySearchSongs, tag = "search_songs_retry")
                                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                    LazyColumn(
                                        state = songsDetailListState,
                                        modifier = (
                                            if (this@BoxWithConstraints.maxWidth >= 600.dp) Modifier.widthIn(max = 720.dp).fillMaxSize()
                                            else Modifier.fillMaxSize()
                                        ).testTag("catalog_list"),
                                        contentPadding = PaddingValues(bottom = bottomInset),
                                    ) {
                                        if (!state.loading && songNotice == null && state.songs.isEmpty()) {
                                            item {
                                                EmptyContent(
                                                    message = stringResource(R.string.ft_empty_search),
                                                    retry = null,
                                                    modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                                )
                                            }
                                        }
                                        itemsIndexed(state.songs, key = { _, song -> song.id }) { _, song ->
                                            val unavailableReason = if (song.canPlay) null else song.unavailableReason()
                                            SongRow(
                                                song, loader, song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                                                clickEnabled = song.canPlay,
                                                unavailableReason = unavailableReason,
                                                selectionActive = multiSelect.active,
                                                selected = song.id in multiSelect.selectedIds,
                                                onLongClick = { multiSelect.enter(song.id) },
                                                menuSource = SongMenuSource.Feed(fromSearch = true),
                                                modifier = Modifier.testTag("song_" + song.id),
                                            ) {
                                                if (multiSelect.active) multiSelect.toggle(song.id)
                                                else actions.playFromDiscovery(song, state.songs, fromSearch = true)
                                            }
                                        }
                                        if (state.hasMore) item {
                                            AutoLoadMore(
                                                listState = songsDetailListState,
                                                hasMore = state.hasMore,
                                                loading = state.loading,
                                                loadingMore = state.loadingMore,
                                                failed = state.notice.blocksAutoLoadMore(),
                                                load = actions::loadMore,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                    "albums" -> {
                        Column(Modifier.fillMaxSize().padding(top = topClearance)) {
                            ListeningRetry(notice = visibleAlbumNotice, retry = actions::retrySearchAlbums, tag = "search_albums_retry")
                            LazyVerticalGrid(
                                state = albumsDetailGridState,
                                columns = GridCells.Adaptive(152.dp),
                                modifier = Modifier.weight(1f).fillMaxWidth().testTag("catalog_list"),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                if (!state.albumSearchLoading && albumNotice == null && state.searchAlbums.isEmpty()) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        EmptyContent(
                                            message = stringResource(R.string.ft_listening_empty_albums),
                                            retry = null,
                                            modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                                        )
                                    }
                                }
                                items(state.searchAlbums, key = { it.id }) { album ->
                                    ListeningAlbumCard(album, loader, Modifier.fillMaxWidth()) { actions.openAlbum(album) }
                                }
                                if (state.albumSearchHasMore) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        AutoLoadMore(
                                            gridState = albumsDetailGridState,
                                            hasMore = state.albumSearchHasMore,
                                            loading = state.albumSearchLoading,
                                            loadingMore = state.albumSearchLoadingMore,
                                            failed = state.albumSearchNotice.blocksAutoLoadMore(),
                                            load = actions::loadMoreSearchAlbums,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val pending = waitingForQuery
                        val overviewArtists = if (pending) emptyList() else state.artists
                        val overviewSongs = if (pending) emptyList() else state.songs
                        val overviewAlbums = if (pending) emptyList() else state.searchAlbums
                        val overviewPlaylists = if (pending) emptyList() else state.searchPlaylists
                        val overviewArtistsLoading = activeSearching && (pending || state.artistsLoading)
                        val overviewSongsLoading = activeSearching && (pending || state.loading)
                        val overviewAlbumsLoading = activeSearching && (pending || state.albumSearchLoading)
                        val artistsSkeleton = overviewArtistsLoading && overviewArtists.isEmpty() && artistNotice == null
                        val songsSkeleton = overviewSongsLoading && overviewSongs.isEmpty() && songNotice == null
                        val albumsSkeleton = overviewAlbumsLoading && overviewAlbums.isEmpty() && albumNotice == null
                        val nothingFound = !overviewArtistsLoading && !overviewSongsLoading && !overviewAlbumsLoading &&
                            overviewArtists.isEmpty() &&
                            overviewSongs.isEmpty() &&
                            overviewAlbums.isEmpty() &&
                            overviewPlaylists.isEmpty() &&
                            songNotice == null && artistNotice == null && albumNotice == null

                        LazyColumn(
                            state = overviewListState,
                            modifier = Modifier.fillMaxSize().testTag("catalog_list"),
                            contentPadding = PaddingValues(top = topClearance + 2.dp, bottom = bottomInset),
                        ) {
                            if (nothingFound) {
                                item(key = "search-empty") {
                                    Text(
                                        stringResource(R.string.ft_empty_search),
                                        Modifier.padding(24.dp),
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                            if (overviewArtists.isNotEmpty() || artistNotice != null) {
                                item(key = "search-artists-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_listening_artists),
                                        canViewAll = overviewArtists.size > 4 || state.artistsHasMore,
                                        onAction = if (overviewArtists.isNotEmpty()) {{ sectionDetail = "artists" }} else null,
                                        actionTag = "search_all_artists",
                                    )
                                    ListeningRetry(visibleArtistNotice, actions::retrySearchArtists, tag = "search_artists_retry")
                                    LazyRow(
                                        Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        items(overviewArtists.take(12), key = { it.id ?: ("local:" + it.name) }) { artist ->
                                            ListeningArtistCard(artist, loader, Modifier.width(128.dp)) { actions.openArtist(artist) }
                                        }
                                    }
                                }
                            } else if (artistsSkeleton) {
                                item(key = "search-artists-skeleton") {
                                    SearchArtistsSkeletonSection()
                                }
                            }
                            if (overviewPlaylists.isNotEmpty()) {
                                item(key = "search-playlists-section") {
                                    ListeningSectionHeader(title = stringResource(R.string.ft_custom_playlists))
                                    LazyRow(
                                        Modifier.fillMaxWidth().testTag("search_playlist_shelf"),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        items(overviewPlaylists, key = { it.id }) { playlist ->
                                            val item = LibraryRowModel(
                                                key = playlist.id,
                                                name = playlist.displayName(),
                                                subtitle = pluralStringResourceText(playlist.songCount),
                                                customCoverUrl = playlist.customCoverUrl,
                                                previewCovers = playlist.previewCovers,
                                                isFavorite = playlist.kind == "favorite",
                                                cardTag = "search_playlist_${playlist.id}",
                                                moreTag = null,
                                                onOpen = { actions.openPlaylist(playlist) },
                                                onMore = null,
                                            )
                                            Box(Modifier.width(152.dp)) { PlaylistGridCard(item, loader) }
                                        }
                                    }
                                }
                            }
                            if (overviewSongs.isNotEmpty() || songNotice != null) {
                                item(key = "search-songs-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_songs),
                                        canViewAll = overviewSongs.size > 16 || state.hasMore,
                                        onAction = if (overviewSongs.isNotEmpty()) {{ sectionDetail = "songs" }} else null,
                                        actionTag = "search_all_songs",
                                        trailing = {
                                            if (overviewSongs.isNotEmpty()) Row(
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (!multiSelect.active) {
                                                    ActionIcon(
                                                        icon = ClientIcons.MultiSelect,
                                                        description = stringResource(R.string.ft_multiselect),
                                                        onClick = { multiSelect.enter() },
                                                        modifier = Modifier.testTag("search_overview_multiselect"),
                                                    )
                                                }
                                                ActionIcon(
                                                    icon = ClientIcons.Play,
                                                    description = stringResource(R.string.ft_play_all),
                                                    onClick = { actions.playSongs(overviewSongs, 0) },
                                                    modifier = Modifier.testTag("search_play_all"),
                                                )
                                            }
                                        },
                                    )
                                    ListeningRetry(visibleSongNotice, actions::retrySearchSongs, tag = "search_songs_retry")
                                    UnifiedSongSectionList(
                                        songs = overviewSongs,
                                        currentSongId = state.playback.current?.id,
                                        playing = state.playback.playing,
                                        buffering = state.playback.buffering,
                                        loader = loader,
                                        limit = 16,
                                        tagPrefix = "song_",
                                        selectionActive = multiSelect.active,
                                        selectedIds = multiSelect.selectedIds,
                                        onLongSelect = { multiSelect.enter(it.id) },
                                        menuSourceFor = { _, _ -> SongMenuSource.Feed(fromSearch = true) },
                                    ) { song, _ ->
                                        if (multiSelect.active) multiSelect.toggle(song.id)
                                        else actions.playFromDiscovery(song, overviewSongs, fromSearch = true)
                                    }
                                }
                            } else if (songsSkeleton) {
                                item(key = "search-songs-skeleton") {
                                    SearchSongsSkeletonSection()
                                }
                            }
                            if (overviewAlbums.isNotEmpty() || albumNotice != null) {
                                item(key = "search-albums-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_albums),
                                        canViewAll = overviewAlbums.size > 4 || state.albumSearchHasMore,
                                        onAction = if (overviewAlbums.isNotEmpty()) {{ sectionDetail = "albums" }} else null,
                                        actionTag = "search_all_albums",
                                    )
                                    ListeningRetry(visibleAlbumNotice, actions::retrySearchAlbums, tag = "search_albums_retry")
                                    LazyRow(
                                        Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        items(overviewAlbums.take(12), key = { it.id }) { album ->
                                            ListeningAlbumCard(album, loader, Modifier.width(152.dp)) { actions.openAlbum(album) }
                                        }
                                    }
                                }
                            } else if (albumsSkeleton) {
                                item(key = "search-albums-skeleton") {
                                    SearchAlbumsSkeletonSection()
                                }
                            }
                        }
                    }
                }
                }
                }
            }
            }
            if (anyLoading) {
                LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = topClearance))
            }
        }
    }
}

@Composable
private fun rememberSearchSkeletonPulse(): Float {
    val transition = rememberInfiniteTransition(label = "search_skeleton")
    val pulse by transition.animateFloat(
        initialValue = 0.55f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 900, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "search_skeleton_pulse",
    )
    return pulse
}

@Composable
private fun SearchSkeletonBlock(
    modifier: Modifier,
    corner: Dp,
    pulse: Float,
) {
    Box(
        modifier
            .clip(RoundedCornerShape(corner))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.09f * pulse)),
    )
}

@Composable
private fun SearchArtistsSkeletonSection() {
    val pulse = rememberSearchSkeletonPulse()
    Column(Modifier.fillMaxWidth().testTag("search_skeleton_artists")) {
        ListeningSectionHeader(title = stringResource(R.string.ft_listening_artists))
        LazyRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            userScrollEnabled = false,
        ) {
            items(8) {
                Column(
                    Modifier.width(128.dp).padding(horizontal = 6.dp, vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    SearchSkeletonBlock(Modifier.size(112.dp), corner = 56.dp, pulse = pulse)
                    Spacer(Modifier.height(10.dp))
                    SearchSkeletonBlock(Modifier.width(78.dp).height(13.dp), corner = 6.dp, pulse = pulse)
                    Spacer(Modifier.height(6.dp))
                    SearchSkeletonBlock(Modifier.width(42.dp).height(11.dp), corner = 6.dp, pulse = pulse)
                }
            }
        }
    }
}

@Composable
private fun SearchSongsSkeletonSection() {
    val pulse = rememberSearchSkeletonPulse()
    Column(Modifier.fillMaxWidth().testTag("search_skeleton_songs")) {
        ListeningSectionHeader(title = stringResource(R.string.ft_songs))
        repeat(4) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SearchSkeletonBlock(Modifier.size(48.dp), corner = 10.dp, pulse = pulse)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SearchSkeletonBlock(Modifier.fillMaxWidth(0.5f).height(14.dp), corner = 6.dp, pulse = pulse)
                    SearchSkeletonBlock(Modifier.fillMaxWidth(0.32f).height(11.dp), corner = 6.dp, pulse = pulse)
                }
            }
        }
    }
}

@Composable
private fun SearchAlbumsSkeletonSection() {
    val pulse = rememberSearchSkeletonPulse()
    Column(Modifier.fillMaxWidth().testTag("search_skeleton_albums")) {
        ListeningSectionHeader(title = stringResource(R.string.ft_albums))
        LazyRow(
            Modifier.fillMaxWidth(),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            userScrollEnabled = false,
        ) {
            items(8) {
                Column(Modifier.width(152.dp)) {
                    SearchSkeletonBlock(Modifier.fillMaxWidth().aspectRatio(1f), corner = 12.dp, pulse = pulse)
                    Spacer(Modifier.height(10.dp))
                    SearchSkeletonBlock(Modifier.fillMaxWidth(0.82f).height(13.dp), corner = 6.dp, pulse = pulse)
                    Spacer(Modifier.height(6.dp))
                    SearchSkeletonBlock(Modifier.fillMaxWidth(0.48f).height(11.dp), corner = 6.dp, pulse = pulse)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentSearchEntityCard(
    entry: SearchEntity,
    coverUrl: String?,
    loader: ImageLoader?,
    editing: Boolean,
    onOpen: () -> Unit,
    onEnterEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val editLabel = stringResource(R.string.ft_edit)
    val isArtist = entry.type == "artist"
    val subtitle = when (entry.type) {
        "artist" -> stringResource(R.string.ft_artist_label)
        "album" -> entry.artist.ifBlank { stringResource(R.string.ft_album_label) }
        "playlist" -> stringResource(R.string.ft_playlist_label)
        else -> entry.artist.ifBlank { stringResource(R.string.ft_songs) }
    }
    Column(
        modifier = Modifier.width(88.dp)
            .clip(RoundedCornerShape(12.dp))
            .combinedClickable(
                onClick = if (editing) onRemove else onOpen,
                onLongClickLabel = if (editing) null else editLabel,
                onLongClick = if (editing) {
                    null
                } else {
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEnterEdit()
                    }
                },
            )
            .padding(horizontal = 4.dp, vertical = 4.dp)
            .testTag("recent_search_entity_${entry.type}_${entry.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(80.dp), contentAlignment = Alignment.Center) {
            if (isArtist) {
                val artist = Artist(entry.name, id = entry.id.takeIf { it != entry.name },
                    source = entry.relations.source, coverUrl = coverUrl)
                ArtistAvatar(artist, loader, Modifier.size(80.dp), 80.dp, 30.dp)
            } else {
                Box(
                    Modifier.size(80.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (entry.type == "album") ClientIcons.Disc else ClientIcons.Music,
                        null,
                        Modifier.size(30.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val entityCoverReq = rememberCoverImageRequest(coverUrl, loader, 80.dp)
                    if (loader != null && entityCoverReq != null) {
                        SessionArtwork(
                            model = entityCoverReq,
                            imageLoader = loader,
                            contentDescription = entry.name,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }
            if (editing) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(2.dp)
                        .size(20.dp)
                        .testTag("recent_search_entity_remove_${entry.type}_${entry.id}"),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(
                            ClientIcons.Close,
                            contentDescription = stringResource(R.string.ft_listening_remove_search),
                            modifier = Modifier.size(12.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            entry.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Text(
            subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun RecentSearchTermsFlow(
    terms: List<String>,
    expanded: Boolean,
    editing: Boolean,
    onToggleExpanded: () -> Unit,
    onSelect: (String) -> Unit,
    onEnterEdit: () -> Unit,
    onRemove: (String) -> Unit,
    modifier: Modifier = Modifier,
    maxCollapsedRows: Int = 2,
) {
    val toggleLabel = stringResource(if (expanded) R.string.ft_collapse else R.string.ft_expand)
    Layout(
        modifier = modifier,
        content = {
            terms.forEach { term ->
                key("term:$term") {
                    RecentSearchTermChip(
                        term = term,
                        editing = editing,
                        onSelect = { onSelect(term) },
                        onEnterEdit = onEnterEdit,
                        onRemove = { onRemove(term) },
                    )
                }
            }
            Box(
                Modifier.heightIn(min = 32.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
                    .clickable(role = Role.Button, onClick = onToggleExpanded)
                    .padding(horizontal = 12.dp, vertical = 6.dp)
                    .testTag("recent_searches_toggle"),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        toggleLabel,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                    Icon(
                        ClientIcons.ChevronDown,
                        contentDescription = null,
                        modifier = Modifier.size(14.dp).rotate(if (expanded) 180f else 0f),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        },
    ) { measurables, constraints ->
        val maxW = if (constraints.maxWidth == Constraints.Infinity) Int.MAX_VALUE else constraints.maxWidth
        val hGap = 8.dp.roundToPx()
        val vGap = 8.dp.roundToPx()
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val termCount = (measurables.size - 1).coerceAtLeast(0)
        val termPlaceables = (0 until termCount).map { measurables[it].measure(looseConstraints) }
        val togglePlaceable = measurables.last().measure(looseConstraints)

        // Check whether all terms fit within maxCollapsedRows without needing a toggle.
        var simX = 0
        var simRow = 0
        var simRowH = 0
        for (p in termPlaceables) {
            if (simX > 0 && simX + hGap + p.width > maxW) {
                simRow++
                simX = p.width
                simRowH = p.height
            } else {
                simX = if (simX == 0) p.width else simX + hGap + p.width
                simRowH = maxOf(simRowH, p.height)
            }
        }
        val overflows = termPlaceables.isNotEmpty() && (simRow + 1) > maxCollapsedRows

        val placements = mutableListOf<Triple<androidx.compose.ui.layout.Placeable, Int, Int>>()
        var curX = 0
        var curY = 0
        var curRow = 0
        var curRowH = 0

        if (!overflows || expanded) {
            for (p in termPlaceables) {
                if (curX > 0 && curX + hGap + p.width > maxW) {
                    curY += curRowH + vGap
                    curX = 0
                    curRow++
                    curRowH = 0
                }
                placements.add(Triple(p, curX, curY))
                curX += (if (curX == 0) 0 else hGap) + p.width
                curRowH = maxOf(curRowH, p.height)
            }
            if (overflows) {
                if (curX > 0 && curX + hGap + togglePlaceable.width > maxW) {
                    curY += curRowH + vGap
                    curX = 0
                    curRowH = 0
                }
                placements.add(Triple(togglePlaceable, curX, curY))
                curRowH = maxOf(curRowH, togglePlaceable.height)
            }
        } else {
            val lastRow = (maxCollapsedRows - 1).coerceAtLeast(0)
            for (p in termPlaceables) {
                if (curRow < lastRow) {
                    if (curX > 0 && curX + hGap + p.width > maxW) {
                        curY += curRowH + vGap
                        curX = 0
                        curRow++
                        curRowH = 0
                        if (curRow == lastRow) {
                            if (p.width + hGap + togglePlaceable.width > maxW) break
                        }
                    }
                    placements.add(Triple(p, curX, curY))
                    curX += (if (curX == 0) 0 else hGap) + p.width
                    curRowH = maxOf(curRowH, p.height)
                } else {
                    val needed = (if (curX == 0) 0 else hGap) + p.width + hGap + togglePlaceable.width
                    if (curX + needed > maxW) break
                    val startX = if (curX == 0) 0 else curX + hGap
                    placements.add(Triple(p, startX, curY))
                    curX = startX + p.width
                    curRowH = maxOf(curRowH, p.height)
                }
            }
            val toggleX = if (curX == 0) 0 else curX + hGap
            placements.add(Triple(togglePlaceable, toggleX, curY))
            curRowH = maxOf(curRowH, togglePlaceable.height)
        }

        val totalHeight = if (placements.isEmpty()) 0 else curY + curRowH
        val layoutWidth = if (maxW == Int.MAX_VALUE) {
            placements.maxOfOrNull { it.second + it.first.width } ?: 0
        } else {
            maxW
        }
        layout(layoutWidth, totalHeight) {
            placements.forEach { (p, x, y) -> p.placeRelative(x, y) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecentSearchTermChip(
    term: String,
    editing: Boolean,
    onSelect: () -> Unit,
    onEnterEdit: () -> Unit,
    onRemove: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val editLabel = stringResource(R.string.ft_edit)
    Box(
        modifier = Modifier
            .heightIn(min = 32.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f))
            .combinedClickable(
                onClick = if (editing) onRemove else onSelect,
                onLongClickLabel = if (editing) null else editLabel,
                onLongClick = if (editing) {
                    null
                } else {
                    {
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        onEnterEdit()
                    }
                },
            )
            .padding(start = 12.dp, end = if (editing) 9.dp else 12.dp, top = 6.dp, bottom = 6.dp)
            .testTag("recent_search_term_$term"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                term,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 160.dp),
            )
            if (editing) {
                Icon(
                    ClientIcons.Close,
                    contentDescription = stringResource(R.string.ft_listening_remove_search),
                    modifier = Modifier.size(12.dp).testTag("recent_search_term_remove_$term"),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

/** Locale of the interface language, so dates and times follow the app language, not the device one. */
@Composable
internal fun appLocale(): java.util.Locale =
    com.arcinks.flaretune.data.AppLocale.current(LocalContext.current)

internal fun listeningTime(playedAt: Long?, locale: java.util.Locale = java.util.Locale.getDefault()): String =
    if (playedAt == null || playedAt <= 0) ""
    else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT, locale).format(Date(playedAt))

private data class LibraryRowModel(
    val key: String,
    val name: String,
    val subtitle: String,
    val customCoverUrl: String?,
    val previewCovers: List<String>,
    val isFavorite: Boolean,
    val isDownloaded: Boolean = false,
    val cardTag: String,
    val moreTag: String?,
    val onOpen: () -> Unit,
    val onMore: (() -> Unit)?,
    val kind: LibraryItemKind = LibraryItemKind.PLAYLIST,
    val artist: Artist? = null,
)

private enum class PersonalLibrarySort(val label: Int) {
    CUSTOM(R.string.ft_playlist_sort_custom),
    NAME(R.string.ft_playlist_sort_name),
    ADDED(R.string.ft_personal_library_recently_added),
}

private enum class ShelfQuickSortOption {
    NAME_ASC,
    NAME_DESC,
    ADDED_DESC,
    ADDED_ASC,
    BY_TYPE,
    TRACK_COUNT,
}

private data class LibraryOrderRow(
    val key: String,
    val name: String,
    val playlist: PlaylistSummary? = null,
    val addedAt: Long? = null,
    val kind: LibraryItemKind = LibraryItemKind.PLAYLIST,
    val isFavorite: Boolean = false,
)

@Composable
internal fun ListeningLibraryOverview(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
) {
    val interaction = LocalListeningInteractions.current
    var editShelf by remember(state.instanceUrl, state.username) { mutableStateOf(false) }
    var filter by rememberSaveable(state.instanceUrl, state.username) { mutableStateOf<LibraryItemKind?>(null) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce <= 0) return@LaunchedEffect
        listState.animateScrollToItem(0)
        gridState.animateScrollToItem(0)
    }
    val customPlaylists = remember(state.playlists, state.personalLibrary) {
        sortPlaylists(state.playlists, PlaylistSortMode.CUSTOM, state.personalLibrary)
    }
    val playlists = customPlaylists
    val mixed = state.personalLibrary
    val playlistsNotice = state.playlistsNotice.browseNotice()
    val personalLibraryNotice = state.personalLibraryNotice.browseNotice()
    val useMixedView = mixed != null && filter != LibraryItemKind.PLAYLIST
    val likedSongsTitle = stringResource(R.string.ft_liked_songs)
    val favoriteEntrySubtitle = pluralStringResourceText(state.favoriteSongs.size)
    val playlistLabels = playlists.map { playlist ->
        playlist.displayName() to pluralStringResource(
            R.plurals.ft_listening_tracks_count,
            playlist.songCount,
            playlist.songCount,
        )
    }
    val playlistRows = remember(
        playlists,
        playlistLabels,
        likedSongsTitle,
        favoriteEntrySubtitle,
        state.favoriteSongs,
        state.latestFavoriteCoverUrl,
        actions,
        interaction,
    ) {
        buildList {
            if (playlists.none { it.kind == "favorite" }) {
                add(
                    LibraryRowModel(
                        key = "favorite-entry",
                        name = likedSongsTitle,
                        subtitle = favoriteEntrySubtitle,
                        customCoverUrl = state.latestFavoriteCoverUrl,
                        previewCovers = state.favoriteSongs.mapNotNull { it.coverUrl }.distinct().take(4),
                        isFavorite = true,
                        cardTag = "library_tab_favorites",
                        moreTag = null,
                        onOpen = { actions.selectTab(LibraryTab.FAVORITES) },
                        onMore = null,
                    ),
                )
            }
            playlists.forEachIndexed { index, playlist ->
                val (displayName, subtitle) = playlistLabels[index]
                add(
                    LibraryRowModel(
                        key = playlist.id,
                        name = displayName,
                        subtitle = subtitle,
                        customCoverUrl = playlist.customCoverUrl,
                        previewCovers = playlist.previewCovers,
                        isFavorite = playlist.kind == "favorite",
                        cardTag = if (playlist.kind == "favorite") "library_tab_favorites" else "library_playlist_" + playlist.id,
                        moreTag = "playlist_more_" + playlist.id,
                        onOpen = { actions.openPlaylist(playlist) },
                        onMore = { interaction?.playlist?.invoke(playlist) },
                    ),
                )
            }
        }
    }

    val playlistRowsById = remember(playlistRows) { playlistRows.associateBy { it.key } }
    val playlistKindLabel = stringResource(R.string.ft_playlist_label)
    val albumKindLabel = stringResource(R.string.ft_album_label)
    val artistKindLabel = stringResource(R.string.ft_artist_label)
    val mixedEntries = remember(
        mixed,
        playlistRowsById,
        playlistKindLabel,
        albumKindLabel,
        artistKindLabel,
        actions,
    ) {
        mixed?.items.orEmpty().map { item ->
            val ref = item.ref
            val kindLabel = when (ref.kind) {
                LibraryItemKind.PLAYLIST -> playlistKindLabel
                LibraryItemKind.ALBUM -> albumKindLabel
                LibraryItemKind.ARTIST -> artistKindLabel
            }
            val knownPlaylist = if (ref.kind == LibraryItemKind.PLAYLIST) playlistRowsById[ref.id] else null
            val title = item.title ?: ref.id
            val artist = if (ref.kind == LibraryItemKind.ARTIST) Artist(
                title, coverUrl = item.coverUrl, id = ref.id, source = ref.source,
                knownSongCount = null, knownAlbumCount = null,
            ) else null
            if (knownPlaylist != null) knownPlaylist.copy(key = ref.key)
            else LibraryRowModel(
                key = ref.key,
                name = title,
                subtitle = listOfNotNull(kindLabel, item.subtitle).joinToString(" · "),
                customCoverUrl = item.coverUrl,
                previewCovers = emptyList(),
                isFavorite = false,
                cardTag = "library_item_${ref.key}",
                moreTag = null,
                onOpen = {
                    when (ref.kind) {
                        LibraryItemKind.PLAYLIST -> actions.openPlaylist(PlaylistSummary(ref.id, title, "regular"))
                        LibraryItemKind.ALBUM -> actions.openAlbum(Album(ref.id, title, item.subtitle.orEmpty(), item.coverUrl, knownTrackCount = null, source = ref.source))
                        LibraryItemKind.ARTIST -> artist?.let(actions::openArtist)
                    }
                },
                onMore = null,
                kind = ref.kind,
                artist = artist,
            )
        }
    }
    val contentEntries = remember(mixed, filter, playlistRows, mixedEntries) {
        if (mixed == null || filter == LibraryItemKind.PLAYLIST) {
            playlistRows
        } else {
            mixedEntries.filter { filter == null || it.kind == filter }
        }
    }
    val libraryEntries = contentEntries

    val filterOptions = remember(mixed != null) {
        if (mixed != null) {
            listOf(
                null to R.string.ft_all,
                LibraryItemKind.PLAYLIST to R.string.ft_library_page,
                LibraryItemKind.ARTIST to R.string.ft_listening_artists,
                LibraryItemKind.ALBUM to R.string.ft_albums,
            )
        } else {
            listOf(null to R.string.ft_all)
        }
    }
    val orderEnabled = (mixed?.items?.isNotEmpty() == true) && !state.libraryMutationBusy

    val showCreatePlaylistCard = filter == null || filter == LibraryItemKind.PLAYLIST
    val onCreatePlaylist: () -> Unit = {
        interaction?.createPlaylist?.invoke(emptyList())
    }

    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("library_page"),
        headerContent = {
            val pillsRowState = rememberLazyListState()
            LazyRow(
                state = pillsRowState,
                modifier = Modifier.weight(1f)
                    .horizontalFadingEdge(
                        fadeLeft = pillsRowState.canScrollBackward,
                        fadeRight = pillsRowState.canScrollForward,
                    )
                    .testTag("library_header_pills"),
                contentPadding = PaddingValues(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                items(filterOptions, key = { (kind, _) -> "library_filter_${kind?.wire ?: "all"}" }) { (kind, labelRes) ->
                    LibraryFilterPill(
                        label = stringResource(labelRes),
                        selected = filter == kind,
                        tag = "library_filter_${kind?.wire ?: "all"}",
                        onClick = { filter = kind },
                    )
                }
            }
            ActionIcon(
                icon = ClientIcons.Sort,
                description = stringResource(R.string.ft_listening_shelf_order),
                onClick = {
                    actions.dismissLibraryMutationNotice()
                    editShelf = true
                },
                modifier = Modifier.testTag("edit_shelf"),
                enabled = orderEnabled,
            )
        },
    ) { topClearance ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val useListLayout = maxWidth < 600.dp
            val showEmptyHint = !state.playlistsLoading &&
                if (useMixedView) contentEntries.none { !it.isFavorite } else playlists.none { it.kind != "favorite" }
            val emptyHint = stringResource(if (useMixedView) R.string.ft_personal_library_empty else R.string.ft_empty_playlists)

            if (useListLayout) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize().testTag("library_playlists"),
                    contentPadding = PaddingValues(top = topClearance + 2.dp, bottom = bottomInset),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (playlistsNotice != null) {
                        item(key = "library-playlists-retry") {
                            ListeningRetry(playlistsNotice, actions::refreshPlaylists)
                        }
                    }
                    if (personalLibraryNotice != null) {
                        item(key = "personal-library-retry") {
                            ListeningRetry(personalLibraryNotice, actions::refreshPersonalLibrary, "personal_library_retry")
                        }
                    }
                    state.libraryMutationNotice?.let { notice ->
                        item(key = "library-mutation-notice") {
                            Notice(notice, Modifier.padding(horizontal = 16.dp))
                        }
                    }
                    if (showCreatePlaylistCard) {
                        item(key = "library-create-playlist") {
                            CreatePlaylistListRow(onClick = onCreatePlaylist)
                        }
                    }
                    items(libraryEntries, key = { it.key }) { item ->
                        PlaylistListRow(item = item, loader = loader)
                    }
                    if (showEmptyHint) {
                        item(key = "library-empty-hint") {
                            Text(
                                emptyHint,
                                Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    state = gridState,
                    columns = GridCells.Adaptive(154.dp),
                    modifier = Modifier.fillMaxSize().testTag("library_playlists"),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = topClearance + 6.dp, bottom = bottomInset),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (playlistsNotice != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "library-playlists-retry") {
                            ListeningRetry(playlistsNotice, actions::refreshPlaylists)
                        }
                    }
                    if (personalLibraryNotice != null) {
                        item(span = { GridItemSpan(maxLineSpan) }, key = "personal-library-retry") {
                            ListeningRetry(personalLibraryNotice, actions::refreshPersonalLibrary, "personal_library_retry")
                        }
                    }
                    state.libraryMutationNotice?.let { notice ->
                        item(span = { GridItemSpan(maxLineSpan) }, key = "library-mutation-notice") {
                            Notice(notice)
                        }
                    }
                    items(libraryEntries, key = { it.key }) { item ->
                        PlaylistGridCard(item = item, loader = loader)
                    }
                    if (showCreatePlaylistCard) {
                        item(key = "library-create-playlist") {
                            CreatePlaylistGridCard(onClick = onCreatePlaylist)
                        }
                    }
                    if (showEmptyHint) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Text(
                                emptyHint,
                                Modifier.padding(vertical = 12.dp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }

            if ((state.playlistsLoading && state.playlists.isEmpty() && mixed == null) || state.libraryMutationBusy) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = topClearance))
            }
        }
    }
    if (editShelf) {
        if (mixed != null) {
            val refsByKey = mixed.items.associate { it.ref.key to it.ref }
            val addedAt = mixed.items.associate { it.ref.key to it.addedAt }
            val playlistsById = state.playlists.associateBy { it.id }
            ListeningShelfOrderSheet(
                state,
                mixedEntries.map {
                    val ref = refsByKey[it.key]
                    LibraryOrderRow(
                        key = it.key,
                        name = it.name,
                        playlist = if (ref?.kind == LibraryItemKind.PLAYLIST) playlistsById[ref.id] else null,
                        addedAt = addedAt[it.key],
                        kind = it.kind,
                        isFavorite = it.isFavorite,
                    )
                },
                mixed.revision,
                mixed = true,
                onSave = { keys, revision ->
                    if (revision != null) actions.replacePersonalLibraryOrder(keys.map { refsByKey.getValue(it) }, revision)
                },
                close = { editShelf = false },
            )
        }
    }
}

@Composable
internal fun LibraryFilterPill(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val pillBg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
        animationSpec = FlareMotion.fastTween(),
        label = "library_filter_bg",
    )
    val pillFg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
        animationSpec = FlareMotion.fastTween(),
        label = "library_filter_fg",
    )
    Box(
        Modifier.heightIn(min = FlareTokens.TouchTargetMin)
            .clip(CircleShape)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { this.selected = selected }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 34.dp)
                .clip(CircleShape)
                .background(pillBg)
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = pillFg,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CreatePlaylistListRow(onClick: () -> Unit) {
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val fillColor = MaterialTheme.colorScheme.surfaceContainer
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 72.dp)
            .flarePressScale(pressedScale = 0.98f, interactionSource = rowInteraction)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("create_playlist")
            .padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(fillColor)
                .drawBehind {
                    val strokePx = 1.2.dp.toPx()
                    val radiusPx = 8.dp.toPx()
                    drawRoundRect(
                        color = borderColor,
                        topLeft = Offset(strokePx / 2f, strokePx / 2f),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(
                            width = strokePx,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f), 0f),
                        ),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ClientIcons.Plus,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(R.string.ft_listening_create_playlist),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun CreatePlaylistGridCard(onClick: () -> Unit) {
    val borderColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.22f)
    val fillColor = MaterialTheme.colorScheme.surfaceContainer
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        Modifier.fillMaxWidth()
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .clickable(
                interactionSource = cardInteraction,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("create_playlist"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(fillColor)
                .drawBehind {
                    val strokePx = 1.4.dp.toPx()
                    val radiusPx = 8.dp.toPx()
                    drawRoundRect(
                        color = borderColor,
                        topLeft = Offset(strokePx / 2f, strokePx / 2f),
                        size = Size(size.width - strokePx, size.height - strokePx),
                        cornerRadius = CornerRadius(radiusPx, radiusPx),
                        style = Stroke(
                            width = strokePx,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(16f, 10f), 0f),
                        ),
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(44.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ClientIcons.Plus,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            text = stringResource(R.string.ft_listening_create_playlist),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PlaylistListRow(
    item: LibraryRowModel,
    loader: ImageLoader?,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 72.dp)
            .clickable(onClick = item.onOpen)
            .testTag(item.cardTag)
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LibraryRowArtwork(item, loader, Modifier.size(56.dp), 56.dp, 8.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (item.onMore != null && item.moreTag != null) {
            IconButton(
                onClick = item.onMore,
                modifier = Modifier.size(48.dp).testTag(item.moreTag),
            ) {
                Icon(
                    ClientIcons.More,
                    stringResource(R.string.ft_more_options),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun pluralStringResourceText(count: Int): String =
    pluralStringResource(R.plurals.ft_listening_tracks_count, count, count)

@Composable
private fun PlaylistGridCard(
    item: LibraryRowModel,
    loader: ImageLoader?,
) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        Modifier.fillMaxWidth()
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .clickable(
                interactionSource = cardInteraction,
                indication = null,
                onClick = item.onOpen,
            )
            .testTag(item.cardTag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f)) {
            LibraryRowArtwork(item, loader, Modifier.fillMaxSize(), 152.dp, 8.dp)
            if (item.onMore != null && item.moreTag != null) {
                IconButton(
                    onClick = item.onMore,
                    modifier = Modifier.align(Alignment.TopEnd).size(48.dp).testTag(item.moreTag),
                ) {
                    Box(
                        Modifier.size(32.dp)
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            ClientIcons.More,
                            stringResource(R.string.ft_more_options),
                            tint = Color.White,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            item.name,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
        Text(
            item.subtitle,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun LibraryRowArtwork(item: LibraryRowModel, loader: ImageLoader?, modifier: Modifier, size: Dp, radius: Dp) {
    if (item.artist != null) {
        ArtistAvatar(item.artist, loader, modifier, size, 34.dp)
    } else {
        PlaylistCoverArt(
            name = item.name,
            customCoverUrl = item.customCoverUrl,
            previewCovers = item.previewCovers,
            isFavorite = item.isFavorite,
            isDownloaded = item.isDownloaded,
            loader = loader,
            modifier = modifier,
            radius = radius,
            fallbackIcon = libraryItemIcon(item.kind),
        )
    }
}

@Composable
private fun ListeningShelfOrderSheet(
    state: ClientUiState,
    rows: List<LibraryOrderRow>,
    revision: Long?,
    mixed: Boolean = false,
    onSave: (List<String>, Long?) -> Unit,
    close: () -> Unit,
) {
    val original = remember { rows.map { it.key } }
    val baseRevision = remember { revision }
    var draft by remember { mutableStateOf(original) }
    var submitted by remember { mutableStateOf<Long?>(null) }
    val dismissHandle = remember { FlareSheetDismissHandle() }
    val stale = revision != baseRevision || rows.map { it.key }.toSet() != original.toSet() || state.libraryMutationConflict
    var draggedId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    val rowsByKey = remember(rows) { rows.associateBy { it.key } }
    val canEdit = !state.libraryMutationBusy && !stale
    var quickSortSubpage by remember { mutableStateOf(false) }
    var lastQuickSort by remember { mutableStateOf<ShelfQuickSortOption?>(null) }
    val reorder = rememberListReorderState(
        listState = listState,
        keys = { draft },
        onMove = { from, to ->
            lastQuickSort = null
            draft = draft.toMutableList().apply { add(to, removeAt(from)) }
        },
        onStart = { draggedId = it },
        onFinish = { _, before, commit ->
            if (!commit) draft = before
            draggedId = null
        },
    )

    LaunchedEffect(state.libraryMutationVersion) {
        if (submitted != null && state.libraryMutationVersion > submitted!!) {
            dismissHandle.dismiss(close)
        }
    }

    FlareModalSheet(
        onDismissRequest = { if (!state.libraryMutationBusy) close() },
        sheetGesturesEnabled = !state.libraryMutationBusy && draggedId == null,
        dismissHandle = dismissHandle,
        onNavigateBack = if (quickSortSubpage) ({ quickSortSubpage = false }) else null,
    ) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        val maxSheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.84f).coerceIn(360.dp, 680.dp)
        val collator = remember { Collator.getInstance().apply { strength = Collator.SECONDARY } }
        val quickSortOptions = remember(mixed) {
            buildList {
                add(Triple(ShelfQuickSortOption.NAME_ASC, R.string.ft_shelf_sort_name_asc, "shelf_quick_name"))
                add(Triple(ShelfQuickSortOption.NAME_DESC, R.string.ft_shelf_sort_name_desc, "shelf_quick_name_desc"))
                add(Triple(ShelfQuickSortOption.ADDED_DESC, R.string.ft_personal_library_recently_added, "shelf_quick_recent"))
                add(Triple(ShelfQuickSortOption.ADDED_ASC, R.string.ft_shelf_sort_oldest_added, "shelf_quick_oldest"))
                if (mixed) {
                    add(Triple(ShelfQuickSortOption.BY_TYPE, R.string.ft_shelf_sort_by_type, "shelf_quick_type"))
                } else {
                    add(Triple(ShelfQuickSortOption.TRACK_COUNT, R.string.ft_quick_sort_by_count, "shelf_quick_count"))
                }
            }
        }
        fun typeSortOrder(row: LibraryOrderRow?): Int = when {
            row == null -> 4
            row.isFavorite -> 0
            row.kind == LibraryItemKind.PLAYLIST -> 1
            row.kind == LibraryItemKind.ARTIST -> 2
            row.kind == LibraryItemKind.ALBUM -> 3
            else -> 4
        }
        fun applyQuickSort(option: ShelfQuickSortOption) {
            draft = when (option) {
                ShelfQuickSortOption.NAME_ASC -> draft.sortedWith { left, right ->
                    collator.compare(rowsByKey[left]?.name.orEmpty(), rowsByKey[right]?.name.orEmpty())
                }
                ShelfQuickSortOption.NAME_DESC -> draft.sortedWith { left, right ->
                    collator.compare(rowsByKey[right]?.name.orEmpty(), rowsByKey[left]?.name.orEmpty())
                }
                ShelfQuickSortOption.ADDED_DESC -> if (mixed) {
                    draft.sortedByDescending { rowsByKey[it]?.addedAt ?: 0L }
                } else {
                    val currentItems = draft.mapNotNull { rowsByKey[it]?.playlist }
                    sortPlaylists(currentItems, PlaylistSortMode.RECENTLY_UPDATED, state.personalLibrary).map { it.id }
                }
                ShelfQuickSortOption.ADDED_ASC -> if (mixed) {
                    draft.sortedBy { rowsByKey[it]?.addedAt ?: Long.MAX_VALUE }
                } else {
                    val currentItems = draft.mapNotNull { rowsByKey[it]?.playlist }
                    sortPlaylists(currentItems, PlaylistSortMode.RECENTLY_UPDATED, state.personalLibrary).asReversed().map { it.id }
                }
                ShelfQuickSortOption.BY_TYPE -> draft.sortedWith { left, right ->
                    val typeCmp = typeSortOrder(rowsByKey[left]).compareTo(typeSortOrder(rowsByKey[right]))
                    if (typeCmp != 0) typeCmp
                    else collator.compare(rowsByKey[left]?.name.orEmpty(), rowsByKey[right]?.name.orEmpty())
                }
                ShelfQuickSortOption.TRACK_COUNT -> {
                    val currentItems = draft.mapNotNull { rowsByKey[it]?.playlist }
                    sortPlaylists(currentItems, PlaylistSortMode.TRACK_COUNT, state.personalLibrary).map { it.id }
                }
            }
        }
        val quickEnabled = canEdit && draggedId == null && draft.size > 1
        val lastQuickSortLabel = lastQuickSort?.let { selectedOpt ->
            quickSortOptions.firstOrNull { it.first == selectedOpt }?.let { stringResource(it.second) }
        }
        AnimatedContent(
            targetState = quickSortSubpage,
            transitionSpec = {
                if (targetState) {
                    (slideInHorizontally(tween(200)) { it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { -it / 6 } + fadeOut(tween(140)))
                } else {
                    (slideInHorizontally(tween(200)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { it / 6 } + fadeOut(tween(140)))
                }
            },
            label = "shelf_order_subpage",
        ) { inQuickSort ->
            if (inQuickSort) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = maxSheetHeight)
                        .navigationBarsPadding()
                        .nestedScroll(absorbBottom)
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 12.dp),
                ) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(start = 8.dp, end = 8.dp, top = 4.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        ActionIcon(
                            icon = ClientIcons.ChevronLeft,
                            description = stringResource(R.string.ft_back),
                            onClick = { quickSortSubpage = false },
                            enabled = !state.libraryMutationBusy,
                            modifier = Modifier.testTag("shelf_quick_sort_back"),
                        )
                        Text(
                            text = stringResource(R.string.ft_shelf_quick_sort),
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        ActionIcon(
                            icon = ClientIcons.Close,
                            description = stringResource(R.string.ft_close),
                            onClick = { sheetDismiss?.invoke(close) ?: close() },
                            enabled = !state.libraryMutationBusy,
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = FlareTokens.dividerColor(),
                    )
                    Spacer(Modifier.height(6.dp))
                    quickSortOptions.forEach { (option, labelRes, tag) ->
                        val isSelected = lastQuickSort == option
                        val rowInteraction = remember { MutableInteractionSource() }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = FlareTokens.TouchTargetMin)
                                .flarePressScale(enabled = quickEnabled, pressedScale = 0.98f, interactionSource = rowInteraction)
                                .clickable(
                                    interactionSource = rowInteraction,
                                    indication = LocalIndication.current,
                                    enabled = quickEnabled,
                                    role = Role.Button,
                                    onClick = {
                                        applyQuickSort(option)
                                        lastQuickSort = option
                                        quickSortSubpage = false
                                    },
                                )
                                .padding(horizontal = 20.dp, vertical = 12.dp)
                                .testTag(tag),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                            if (isSelected) {
                                Icon(
                                    ClientIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).navigationBarsPadding().nestedScroll(absorbBottom)) {
                    FlareSheetHeader(
                        title = stringResource(R.string.ft_listening_shelf_order),
                        subtitle = if (mixed) null else pluralStringResource(R.plurals.ft_listening_playlists_count, draft.size, draft.size),
                        onClose = close,
                        closeEnabled = !state.libraryMutationBusy,
                    )
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        if (stale) Text(stringResource(R.string.ft_listening_order_conflict), color = MaterialTheme.colorScheme.error)
                        state.libraryMutationNotice?.let { Notice(it) }
                    }
                    val quickRowInteraction = remember { MutableInteractionSource() }
                    val quickTintAlpha = if (quickEnabled) 1f else 0.38f
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = FlareTokens.TouchTargetMin)
                            .flarePressScale(enabled = quickEnabled, pressedScale = 0.98f, interactionSource = quickRowInteraction)
                            .clickable(
                                interactionSource = quickRowInteraction,
                                indication = LocalIndication.current,
                                enabled = quickEnabled,
                                role = Role.Button,
                                onClick = { quickSortSubpage = true },
                            )
                            .padding(horizontal = 20.dp, vertical = 10.dp)
                            .testTag("shelf_quick_sort_button"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Icon(
                            ClientIcons.Sort,
                            contentDescription = null,
                            modifier = Modifier.size(24.dp),
                            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = quickTintAlpha),
                        )
                        Text(
                            text = stringResource(R.string.ft_shelf_quick_sort),
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = quickTintAlpha),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        if (lastQuickSortLabel != null) {
                            Text(
                                text = lastQuickSortLabel,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = quickTintAlpha),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Icon(
                            ClientIcons.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = quickTintAlpha),
                        )
                    }
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 20.dp),
                        color = FlareTokens.dividerColor(),
                    )
                    val haptic = LocalHapticFeedback.current
                    LazyColumn(
                        state = listState,
                        userScrollEnabled = draggedId == null,
                        modifier = Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = 20.dp)
                            .reorderListInput(reorder, canEdit)
                            .testTag("shelf_order_list"),
                    ) {
                        itemsIndexed(draft, key = { _, id -> id }) { index, id ->
                            val name = rowsByKey[id]?.name.orEmpty()
                            val dragging = draggedId == id
                            Box(Modifier.fillMaxWidth()
                                .animateItem(fadeInSpec = null, fadeOutSpec = null,
                                    placementSpec = if (dragging) null else spring(stiffness = Spring.StiffnessMediumLow))
                                .reorderItem(reorder, id)) {
                                Column(
                                    Modifier.fillMaxWidth()
                                        .then(if (dragging) Modifier.background(MaterialTheme.colorScheme.surfaceContainer) else Modifier),
                                ) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        IconButton(
                                            enabled = index > 0 && canEdit && draggedId == null,
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("shelf_up_" + id),
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                lastQuickSort = null
                                                draft = draft.toMutableList().apply { add(index - 1, removeAt(index)) }
                                            },
                                        ) {
                                            Icon(
                                                ClientIcons.ChevronDown,
                                                contentDescription = stringResource(R.string.ft_listening_up),
                                                modifier = Modifier.rotate(180f),
                                            )
                                        }
                                        IconButton(
                                            enabled = index < draft.lastIndex && canEdit && draggedId == null,
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("shelf_down_" + id),
                                            onClick = {
                                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                lastQuickSort = null
                                                draft = draft.toMutableList().apply { add(index + 1, removeAt(index)) }
                                            },
                                        ) {
                                            Icon(
                                                ClientIcons.ChevronDown,
                                                contentDescription = stringResource(R.string.ft_listening_down),
                                            )
                                        }
                                        val dragLabel = stringResource(if (mixed) R.string.ft_personal_library_drag_item else R.string.ft_listening_drag_playlist, name)
                                        Box(
                                            Modifier.size(FlareTokens.TouchTargetMin).testTag("shelf_drag_" + id)
                                                .semantics { contentDescription = dragLabel; if (!canEdit) disabled() }
                                                .reorderHandle(reorder, id, canEdit),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(ClientIcons.DragHandle, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    HorizontalDivider(color = FlareTokens.dividerColor())
                                }
                            }
                        }
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        TextButton(
                            onClick = { sheetDismiss?.invoke(close) ?: close() },
                            enabled = !state.libraryMutationBusy,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                        ) {
                            Text(stringResource(R.string.ft_library_cancel))
                        }
                        Button(
                            enabled = canEdit && draggedId == null && draft != original,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_order_save"),
                            onClick = {
                                submitted = state.libraryMutationVersion
                                onSave(draft, baseRevision)
                            },
                        ) {
                            InlineBusyButtonContent(
                                busy = state.libraryMutationBusy,
                                label = stringResource(R.string.ft_listening_save),
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun libraryItemIcon(kind: LibraryItemKind) = when (kind) {
    LibraryItemKind.PLAYLIST -> ClientIcons.Music
    LibraryItemKind.ALBUM -> ClientIcons.Disc
    LibraryItemKind.ARTIST -> ClientIcons.Artist
}

@Composable
private fun PlaylistSearchTopBar(
    query: String,
    onQuery: (String) -> Unit,
    onClose: () -> Unit,
    moreTag: String? = null,
    onMore: (() -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    val requester = remember { FocusRequester() }
    LaunchedEffect(Unit) { requester.requestFocus() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        ActionIcon(
            ClientIcons.ChevronLeft,
            stringResource(R.string.ft_close),
            {
                focus.clearFocus()
                onClose()
            },
            modifier = Modifier.testTag("playlist_search_close"),
        )
        Box(
            Modifier.weight(1f)
                .heightIn(min = 42.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 14.dp, vertical = 8.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (query.isEmpty()) {
                Text(
                    stringResource(R.string.ft_playlist_search),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = query,
                onValueChange = onQuery,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }),
                modifier = Modifier.fillMaxWidth().focusRequester(requester).testTag("playlist_search"),
            )
        }
        if (query.isNotEmpty()) {
            ActionIcon(
                ClientIcons.Close,
                stringResource(R.string.ft_clear_search),
                { onQuery("") },
                modifier = Modifier.testTag("playlist_search_clear"),
            )
        }
        if (moreTag != null && onMore != null) {
            ActionIcon(
                ClientIcons.More,
                stringResource(R.string.ft_more_options),
                onMore,
                modifier = Modifier.testTag(moreTag),
            )
        }
    }
}

@Composable
internal fun ListeningPlaylistDetailPage(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, topInset: Dp, bottomInset: Dp) {
    val playlist = state.selectedPlaylist ?: return
    val interaction = LocalListeningInteractions.current
    val isFav = playlist.kind == "favorite"
    val multiSelect = rememberSongMultiSelectState()
    val pendingMultiSelect = interaction?.pendingPlaylistMultiSelect?.value
    val hasPendingMultiSelect = pendingMultiSelect?.first == playlist.id
    val pageSelectionActive = (hasPendingMultiSelect || multiSelect.active) && LocalSecondaryPageActive.current
    var query by remember(state.navigationIdentity, playlist.id) { mutableStateOf("") }
    var searchOpen by remember(state.navigationIdentity, playlist.id) { mutableStateOf(false) }
    var source by remember(state.navigationIdentity, playlist.id) { mutableStateOf("") }
    val filtered = query.isNotBlank() || source.isNotEmpty()
    val view = remember(state.selectedPlaylistEntries, state.playlistSongSort, source, query) {
        playlistSongView(state.selectedPlaylistEntries, state.playlistSongSort, source, query)
    }
    val sortedEntries = view.visible
    val selectedSongs = multiSelect.selectedSongs(sortedEntries.map { it.song })
    val sortedSongs = remember(sortedEntries) {
        sortedEntries.mapNotNull { entry -> entry.song.takeIf { entry.canPlay } }
    }
    LaunchedEffect(playlist.id) { multiSelect.exit() }
    LaunchedEffect(sortedEntries) { multiSelect.prune(sortedEntries.map { it.song.id }.toSet()) }
    LaunchedEffect(pendingMultiSelect, playlist.id, pageSelectionActive) {
        if (pageSelectionActive && hasPendingMultiSelect) {
            multiSelect.enter()
            interaction?.clearPendingPlaylistMultiSelect()
        }
    }
    BackHandler(enabled = pageSelectionActive && !multiSelect.active && searchOpen) {
        query = ""
        searchOpen = false
    }
    BackHandler(enabled = pageSelectionActive && multiSelect.active) { multiSelect.exit() }
    BindBatchSongActions(
        ownerKey = "playlist:${playlist.id}",
        visible = multiSelect.active,
        selectedSongs = selectedSongs,
        state = state,
        actions = actions,
        removeMode = if (isFav) BatchRemoveMode.FAVORITE else BatchRemoveMode.PLAYLIST,
        playlistId = playlist.id,
        onExitMultiSelect = multiSelect::exit,
    )

    val previewCovers = remember(playlist, state.selectedPlaylistEntries) {
        playlist.previewCovers.ifEmpty {
            state.selectedPlaylistEntries.mapNotNull { it.song.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
        }
    }

    CollectionDetailScaffold(
        kindLabel = stringResource(R.string.ft_playlist_label),
        title = playlist.displayName(),
        subtitle = playlist.description.takeIf { it.isNotBlank() },
        metaLine = pluralStringResource(R.plurals.ft_listening_tracks_count, playlist.songCount, playlist.songCount),
        coverUrl = playlist.customCoverUrl ?: previewCovers.firstOrNull()?.takeIf { previewCovers.size < 4 },
        previewCovers = previewCovers,
        isFavorite = isFav,
        fallbackIcon = if (isFav) ClientIcons.Heart else ClientIcons.Music,
        loader = loader,
        topInset = topInset,
        bottomInset = bottomInset,
        testTag = "library_page",
        backTag = "library_playlist_back",
        onBack = actions::closePlaylist,
        topBarOverride = when {
            multiSelect.active -> {
                {
                    MultiSelectTopBar(
                        selectedCount = selectedSongs.size,
                        allSelected = multiSelect.allSelected(sortedEntries.map { it.song.id }),
                        tagPrefix = "playlist",
                        onSelectAllToggle = { multiSelect.toggleSelectAll(sortedEntries.map { it.song.id }) },
                        onExit = multiSelect::exit,
                    )
                }
            }
            searchOpen -> {
                {
                    PlaylistSearchTopBar(
                        query = query,
                        onQuery = { query = it },
                        onClose = {
                            query = ""
                            searchOpen = false
                        },
                        moreTag = "playlist_more_" + playlist.id,
                        onMore = { interaction?.playlistView?.invoke(playlist, sortedEntries, view.sources, source) { source = it } },
                    )
                }
            }
            else -> null
        },
        headerExtraActions = {
            if (state.selectedPlaylistEntries.isNotEmpty()) {
                ActionIcon(
                    ClientIcons.Search,
                    stringResource(R.string.ft_playlist_search),
                    { searchOpen = true },
                    modifier = Modifier.testTag("playlist_search_toggle"),
                )
            }
            ActionIcon(
                ClientIcons.More,
                stringResource(R.string.ft_more_options),
                { interaction?.playlistView?.invoke(playlist, sortedEntries, view.sources, source) { source = it } },
                modifier = Modifier.testTag("playlist_more_" + playlist.id),
            )
        },
        primaryActions = {
            Row(
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FilledIconButton(
                    onClick = {
                        if (filtered) {
                            actions.playPlaylistView(playlist, sortedSongs)
                        } else if (state.playlistSongSort == PlaylistSongSortMode.DEFAULT) {
                            actions.playPlaylist(playlist)
                        } else {
                            actions.playPlaylistSongs(playlist.id, sortedSongs)
                        }
                    },
                    enabled = sortedSongs.isNotEmpty(),
                    shape = CircleShape,
                    colors = FlareTokens.primaryActionIconColors(),
                    modifier = Modifier.size(64.dp).testTag("playlist_play"),
                ) {
                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                }
                FilledTonalIconButton(
                    onClick = {
                        if (filtered) actions.playPlaylistView(playlist, sortedSongs, shuffle = true)
                        else actions.playPlaylist(playlist, shuffle = true)
                    },
                    enabled = sortedSongs.size > 1,
                    shape = CircleShape,
                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_shuffle"),
                ) {
                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_listening_shuffle_playlist), Modifier.size(24.dp))
                }
            }
        },
        loading = (state.playlistLoading && state.selectedPlaylistEntries.isEmpty()) || state.libraryMutationBusy,
        notice = state.playlistNotice.browseNotice(),
        noticeTag = "playlist_retry",
        onRetry = actions::refreshPlaylist,
        secondaryNotice = state.libraryMutationNotice,
        listHeader = if (source.isEmpty()) null else {
            {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        Modifier.heightIn(min = 32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceVariant)
                            .clickable(role = Role.Button) { source = "" }
                            .padding(start = 12.dp, end = 8.dp, top = 6.dp, bottom = 6.dp)
                            .testTag("playlist_active_source_chip"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            musicSourceName(source),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Icon(ClientIcons.Close, stringResource(R.string.ft_clear_search), Modifier.size(14.dp))
                    }
                }
            }
        },
        emptyMessage = stringResource(
            if (filtered && state.selectedPlaylistEntries.isNotEmpty()) R.string.ft_playlist_empty_view
            else R.string.ft_listening_empty_playlist,
        ),
        isEmpty = !state.playlistLoading && sortedEntries.isEmpty(),
        listTestTag = "playlist_detail_tracks",
    ) {
        itemsIndexed(sortedEntries, key = { index, entry -> "${index}:${entry.song.id}" }) { _, entry ->
            val canClick = entry.canPlay
            val unavailableReason = if (canClick) null else entry.song.unavailableReason()
            val playableIndex = sortedSongs.indexOfFirst { it.id == entry.song.id }
            SongRow(
                entry.song, loader, entry.song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                modifier = Modifier.testTag("playlist_song_" + entry.song.id),
                menuSource = SongMenuSource.Playlist(playlist.id, sortedSongs, playableIndex),
                clickEnabled = canClick || multiSelect.active,
                selectionActive = multiSelect.active,
                selected = entry.song.id in multiSelect.selectedIds,
                onLongClick = { multiSelect.enter(entry.song.id) },
                unavailableReason = unavailableReason,
            ) {
                if (multiSelect.active) {
                    multiSelect.toggle(entry.song.id)
                } else if (!filtered && state.playlistSongSort == PlaylistSongSortMode.DEFAULT) {
                    actions.playPlaylistSong(playlist.id, entry.song)
                } else {
                    val idx = sortedSongs.indexOfFirst { it.id == entry.song.id }
                    if (idx >= 0) actions.playPlaylistSongs(playlist.id, sortedSongs, idx)
                }
            }
        }
    }
}

internal val playlistTrackSortLabels = mapOf(
    PlaylistSongSortMode.DEFAULT to R.string.ft_song_sort_default,
    PlaylistSongSortMode.TITLE to R.string.ft_song_sort_title,
    PlaylistSongSortMode.ARTIST to R.string.ft_song_sort_artist,
    PlaylistSongSortMode.DURATION to R.string.ft_song_sort_duration,
    PlaylistSongSortMode.REVERSED to R.string.ft_song_sort_reversed,
)

@Composable
internal fun ListeningDiscoverySection(
    state: HomeDiscoveryUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    currentSongId: String?,
    playing: Boolean,
    buffering: Boolean,
    availableWidth: Dp = Dp.Unspecified,
) {
    if (!state.visible) return
    val fallbackCardWidth = if (availableWidth != Dp.Unspecified) {
        ((availableWidth - 48.dp) / 2.15f).coerceIn(148.dp, 208.dp)
    } else {
        168.dp
    }
    Column(Modifier.fillMaxWidth().testTag("home_discovery")) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ft_listening_random),
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium,
            )
            ActionIcon(
                ClientIcons.Refresh,
                stringResource(R.string.ft_random_change_batch),
                actions::refreshDiscovery,
                enabled = !state.loading,
                modifier = Modifier.testTag("discovery_refresh"),
            )
        }
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                state.notice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                Crossfade(
                    targetState = state.showSkeleton,
                    animationSpec = tween(durationMillis = 300, easing = FlareMotion.StandardDecelerate),
                    label = "discovery_songs_skeleton_crossfade",
                ) { showSkeleton ->
                    if (showSkeleton) {
                        ShelfLoading(
                            width = fallbackCardWidth,
                            kind = ShelfSkeletonKind.SONG_ROWS,
                            availableWidth = availableWidth,
                        )
                    } else if (state.songs.isNotEmpty()) {
                        UnifiedSongSectionList(
                            songs = state.songs,
                            currentSongId = currentSongId,
                            playing = playing,
                            buffering = buffering,
                            loader = loader,
                            limit = 16,
                            tagPrefix = "discovery_song_",
                            availableWidth = availableWidth,
                            menuSourceFor = { _, index -> SongMenuSource.Collection(null, state.songs, index) },
                        ) { _, index -> actions.playSongs(state.songs, index) }
                    }
                }
            }
            if (state.loading && state.songs.isNotEmpty()) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            }
        }
    }
}
