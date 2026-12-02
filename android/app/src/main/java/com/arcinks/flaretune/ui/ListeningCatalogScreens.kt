package com.arcinks.flaretune.ui

import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import coil.compose.AsyncImage
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.SearchEntity
import com.arcinks.flaretune.data.sortPlaylistEntries
import com.arcinks.flaretune.data.sortPlaylists
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.DateFormat
import java.text.Collator
import java.util.Date

@Composable
internal fun ListeningPageTitle(title: String, back: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), back)
        Text(title, Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.headlineMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
    actionTag: String? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val stackActions = LocalDensity.current.fontScale >= 1.35f && (trailing != null || (onAction != null && actionLabel != null))
    val seeAllButton: @Composable () -> Unit = {
        if (onAction != null && actionLabel != null) {
            TextButton(
                onClick = onAction,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant),
                modifier = (if (actionTag != null) Modifier.testTag(actionTag) else Modifier).heightIn(min = 48.dp),
            ) {
                Text(actionLabel, style = MaterialTheme.typography.labelLarge)
                Icon(ClientIcons.ChevronRight, null, Modifier.size(16.dp))
            }
        }
    }
    if (stackActions) {
        Column(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 18.dp, bottom = 6.dp),
        ) {
            Text(
                title,
                Modifier.fillMaxWidth(),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                trailing?.invoke()
                seeAllButton()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 12.dp, top = 18.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            trailing?.invoke()
            seeAllButton()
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
            album.artist.ifBlank { album.knownTrackCount?.let { pluralStringResource(R.plurals.ft_listening_tracks_count, it, it) }.orEmpty() },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
        Artwork(
            Song("artist:" + artist.name, artist.name, audioUrl = "", coverUrl = artist.photoUrl ?: artist.coverUrl),
            loader,
            Modifier.size(60.dp).clip(CircleShape),
            radius = 30.dp,
        )
        Column(Modifier.weight(1f)) {
            Text(artist.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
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
        val imageUrl = artist.photoUrl ?: artist.coverUrl
        val artistImageReq = rememberCoverImageRequest(imageUrl, loader, 112.dp)
        Box(
            Modifier.size(112.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(ClientIcons.Artist, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (loader != null && artistImageReq != null) {
                AsyncImage(
                    model = artistImageReq,
                    imageLoader = loader,
                    contentDescription = artist.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            artist.name,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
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
            OutlinedTextField(
                value = state.artistQuery,
                onValueChange = actions::refreshArtists,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.ft_listening_search_artists)) },
                trailingIcon = if (state.artistQuery.isNotEmpty()) {
                    {
                        ActionIcon(
                            icon = ClientIcons.Close,
                            description = stringResource(R.string.ft_clear_search),
                            onClick = { actions.refreshArtists("") },
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("artist_search"),
            )
            ListeningRetry(state.artistsNotice.browseNotice(), { actions.refreshArtists(state.artistQuery) })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize()) {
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
                        LoadMore(
                            loading = state.artistsLoadingMore,
                            enabled = !state.artistsLoading,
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
            OutlinedTextField(
                value = state.albumSearchQuery,
                onValueChange = actions::searchAlbums,
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                label = { Text(stringResource(R.string.ft_listening_search_albums)) },
                trailingIcon = if (state.albumSearchQuery.isNotEmpty()) {
                    {
                        ActionIcon(
                            icon = ClientIcons.Close,
                            description = stringResource(R.string.ft_clear_search),
                            onClick = { actions.searchAlbums("") },
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).testTag("album_search_query"),
            )
            ListeningRetry(state.albumSearchNotice.browseNotice(), { actions.searchAlbums(state.albumSearchQuery) })
            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize()) {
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
                        LoadMore(
                            loading = state.albumSearchLoadingMore,
                            enabled = !state.albumSearchLoading,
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
    val libraryRef = artist.libraryRef()
    val saved = state.personalLibrary?.hasItem(libraryRef)
    val tracksNotice = state.artistNotice.browseNotice()
    val albumsNotice = state.artistAlbumsNotice.browseNotice()
    var subview by rememberSaveable(artist.name, artist.id) { mutableStateOf("overview") }
    BackHandler(enabled = LocalSecondaryPageActive.current && subview != "overview") { subview = "overview" }
    val interaction = LocalListeningInteractions.current
    val listState = rememberLazyListState()
    val scrolledPastHero by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 260 }
    }
    val topBarAlphaState = animateFloatAsState(
        targetValue = if (scrolledPastHero) 0.94f else 0f,
        animationSpec = FlareMotion.fastTween(),
        label = "artist_bar_alpha",
    )
    val bgColor = MaterialTheme.colorScheme.background
    val photoAttribution = artist.photoAttribution?.takeIf { artist.coverUrl != null }
    val heroImageUrl = artist.coverUrl.takeIf { photoAttribution != null }
        ?: artist.photoUrl
        ?: artist.coverUrl
        ?: state.artistSongs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
        ?: state.artistAlbums.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl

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
                    Column(Modifier.fillMaxSize().padding(top = topInset)) {
                        ListeningPageTitle(
                            title = artist.name + " · " + stringResource(R.string.ft_songs),
                            back = { subview = "overview" },
                        )
                        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                            val splitPane = maxWidth >= 840.dp
                            @Composable
                            fun ArtistSongsList(listModifier: Modifier) {
                                LazyColumn(listModifier, contentPadding = PaddingValues(bottom = bottomInset)) {
                                    if (!splitPane) {
                                        item(key = "artist-songs-notice") {
                                            ListeningRetry(tracksNotice, { actions.openArtist(artist) })
                                        }
                                    }
                                    itemsIndexed(state.artistSongs, key = { _, song -> song.id }) { index, song ->
                                        val canClick = song.canPlay || !state.offline.connected
                                        val unplayableSub = if (canClick) null else song.unavailableSubtitle()
                                        SongRow(
                                            song, loader, song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                                            modifier = Modifier.testTag("artist_song_" + song.id),
                                            clickEnabled = canClick,
                                            subtitleOverride = unplayableSub,
                                        ) { actions.playSongs(state.artistSongs, index) }
                                    }
                                    if (state.artistHasMore) item {
                                        LoadMore(
                                            loading = state.artistLoadingMore,
                                            enabled = !state.artistLoading,
                                            load = actions::loadMoreArtistSongs,
                                        )
                                    }
                                }
                            }
                            if (splitPane) {
                                Column(Modifier.fillMaxSize()) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        thickness = 0.8.dp,
                                    )
                                    Row(Modifier.fillMaxSize()) {
                                        Column(
                                            Modifier.width(308.dp)
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                                .padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = bottomInset + 16.dp)
                                                .testTag("artist_songs_split_left"),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Box(
                                                Modifier.size(116.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(ClientIcons.Artist, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                val splitHeroReq = rememberCoverImageRequest(heroImageUrl, loader, 116.dp)
                                                if (loader != null && splitHeroReq != null) {
                                                    AsyncImage(
                                                        model = splitHeroReq,
                                                        imageLoader = loader,
                                                        contentDescription = artist.name,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                            Text(
                                                artist.name,
                                                style = MaterialTheme.typography.titleLarge,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                textAlign = TextAlign.Center,
                                            )
                                            if (photoAttribution != null) ArtistPhotoCredit(photoAttribution)
                                            if (state.artistSongs.isNotEmpty()) {
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Button(
                                                        onClick = { actions.playSongs(state.artistSongs) },
                                                        shape = CircleShape,
                                                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                                                    ) {
                                                        Icon(ClientIcons.Play, null, Modifier.size(18.dp))
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(stringResource(R.string.ft_play))
                                                    }
                                                    FilledTonalButton(
                                                        onClick = { actions.playSongs(state.artistSongs, 0, shuffle = true) },
                                                        shape = CircleShape,
                                                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                                                    ) {
                                                        Icon(ClientIcons.Shuffle, null, Modifier.size(18.dp))
                                                        Spacer(Modifier.width(6.dp))
                                                        Text(stringResource(R.string.ft_quick_shuffle))
                                                    }
                                                }
                                            }
                                            ListeningRetry(tracksNotice, { actions.openArtist(artist) })
                                        }
                                        VerticalDivider(
                                            modifier = Modifier.fillMaxHeight(),
                                            thickness = 0.8.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        )
                                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                                            ArtistSongsList(Modifier.widthIn(max = 720.dp).fillMaxSize())
                                        }
                                    }
                                }
                            } else {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
                                    val listModifier = if (this@BoxWithConstraints.maxWidth >= 600.dp) {
                                        Modifier.widthIn(max = 680.dp).fillMaxSize()
                                    } else {
                                        Modifier.fillMaxSize()
                                    }
                                    ArtistSongsList(listModifier)
                                }
                            }
                            if (state.artistLoading) {
                                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                            }
                        }
                    }
                }
                "albums" -> {
                    Column(Modifier.fillMaxSize().padding(top = topInset)) {
                        ListeningPageTitle(
                            title = artist.name + " · " + stringResource(R.string.ft_albums),
                            back = { subview = "overview" },
                        )
                        ListeningRetry(albumsNotice, { actions.openArtist(artist) })
                        Box(Modifier.weight(1f).fillMaxWidth()) {
                            LazyVerticalGrid(
                                columns = GridCells.Adaptive(152.dp),
                                modifier = Modifier.fillMaxSize(),
                                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
                                horizontalArrangement = Arrangement.spacedBy(14.dp),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                items(state.artistAlbums, key = { it.id }) { album ->
                                    ListeningAlbumCard(album, loader, Modifier.fillMaxWidth()) { actions.openAlbum(album) }
                                }
                                if (state.artistAlbumsHasMore) {
                                    item(span = { GridItemSpan(maxLineSpan) }) {
                                        LoadMore(
                                            loading = state.artistAlbumsLoadingMore,
                                            enabled = !state.artistAlbumsLoading,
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
                    Box(Modifier.fillMaxSize()) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = bottomInset),
                        ) {
                        item(key = "artist-hero") {
                            Box(Modifier.fillMaxWidth().height(316.dp + topInset)) {
                                val heroCoverReq = rememberCoverImageRequestPx(heroImageUrl, loader, PlayerPrewarmArtworkPx)
                                if (loader != null && heroCoverReq != null) {
                                    AsyncImage(
                                        model = heroCoverReq,
                                        imageLoader = loader,
                                        contentDescription = artist.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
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
                                    Text(
                                        stringResource(R.string.ft_artist_label),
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
                                    Row(
                                        Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Button(
                                            onClick = { actions.playSongs(state.artistSongs) },
                                            enabled = state.artistSongs.isNotEmpty(),
                                            shape = CircleShape,
                                            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Color.Black),
                                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 10.dp),
                                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_play"),
                                        ) {
                                            Icon(ClientIcons.Play, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.ft_play))
                                        }
                                        FilledTonalButton(
                                            onClick = { actions.playSongs(state.artistSongs, 0, shuffle = true) },
                                            enabled = state.artistSongs.isNotEmpty(),
                                            shape = CircleShape,
                                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_shuffle"),
                                        ) {
                                            Icon(ClientIcons.Shuffle, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.ft_quick_shuffle))
                                        }
                                        FilledTonalIconButton(
                                            onClick = { actions.enqueue(state.artistSongs) },
                                            enabled = state.artistSongs.isNotEmpty(),
                                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_enqueue"),
                                        ) {
                                            Icon(
                                                ClientIcons.Queue,
                                                stringResource(R.string.ft_listening_enqueue),
                                                Modifier.size(20.dp),
                                            )
                                        }
                                        if (interaction != null && state.artistSongs.isNotEmpty()) {
                                            FilledTonalIconButton(
                                                onClick = { interaction.addToPlaylists(state.artistSongs) },
                                                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_add_to_playlist"),
                                            ) {
                                                Icon(ClientIcons.Plus, stringResource(R.string.ft_listening_add_to_playlist), Modifier.size(20.dp))
                                            }
                                        }
                                        if (saved != null) {
                                            val label = stringResource(if (saved) R.string.ft_personal_library_remove else R.string.ft_personal_library_add)
                                            FilledTonalIconButton(
                                                onClick = { actions.setLibraryItemSaved(libraryRef, !saved) },
                                                enabled = state.offline.connected && !state.libraryMutationBusy,
                                                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("artist_toggle_library")
                                                    .semantics { selected = saved },
                                            ) { Icon(if (saved) ClientIcons.StarFilled else ClientIcons.Star, label) }
                                        }
                                    }
                                }
                            }
                        }
                        if (photoAttribution != null) item(key = "artist-photo-credit") {
                            ArtistPhotoCredit(photoAttribution, Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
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
                                actionLabel = if (state.artistSongs.size > 16 || state.artistHasMore) stringResource(R.string.ft_see_all) else null,
                                onAction = if (state.artistSongs.isNotEmpty()) {{ subview = "songs" }} else null,
                            )
                            if (!state.artistLoading && state.artistSongs.isEmpty()) {
                                Text(stringResource(R.string.ft_empty_search), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                UnifiedSongSectionList(
                                    songs = state.artistSongs,
                                    currentSongId = state.playback.current?.id,
                                    playing = state.playback.playing,
                                    buffering = state.playback.buffering,
                                    loader = loader,
                                    limit = 16,
                                    tagPrefix = "artist_song_",
                                ) { _, index -> actions.playSongs(state.artistSongs, index) }
                            }
                        }

                        item(key = "artist-albums-section") {
                            ListeningSectionHeader(
                                title = stringResource(R.string.ft_albums),
                                actionLabel = if (state.artistAlbums.size > 3 || state.artistAlbumsHasMore) stringResource(R.string.ft_see_all) else null,
                                onAction = if (state.artistAlbums.isNotEmpty()) {{ subview = "albums" }} else null,
                            )
                            if (!state.artistAlbumsLoading && state.artistAlbums.isEmpty()) {
                                Text(stringResource(R.string.ft_listening_empty_albums), Modifier.padding(horizontal = 16.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                LazyRow(
                                    Modifier.fillMaxWidth(),
                                    contentPadding = PaddingValues(horizontal = 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    items(state.artistAlbums.take(12), key = { it.id }) { album ->
                                        ListeningAlbumCard(album, loader, Modifier.width(152.dp)) { actions.openAlbum(album) }
                                    }
                                }
                            }
                        }
                    }

                    // Overlay floating/sticky bar over hero
                    Row(
                        Modifier.fillMaxWidth()
                            .drawBehind {
                                val alpha = topBarAlphaState.value
                                if (alpha > 0.001f) {
                                    drawRect(bgColor.copy(alpha = alpha))
                                }
                            }
                            .padding(top = topInset + 4.dp, start = 8.dp, end = 8.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val iconSurface by animateColorAsState(
                            targetValue = if (scrolledPastHero) Color.Transparent else Color.Black.copy(alpha = 0.36f),
                            animationSpec = FlareMotion.fastTween(),
                            label = "artist_back_bg",
                        )
                        val iconTint by animateColorAsState(
                            targetValue = if (scrolledPastHero) MaterialTheme.colorScheme.onSurface else Color.White,
                            animationSpec = FlareMotion.fastTween(),
                            label = "artist_back_tint",
                        )
                        Surface(
                            color = iconSurface,
                            shape = CircleShape,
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
                                Text(
                                    artist.name,
                                    style = MaterialTheme.typography.titleLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 8.dp),
                                )
                            }
                        }
                    }
                    if (state.artistLoading || state.artistAlbumsLoading) {
                        LinearProgressIndicator(
                            Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(top = topInset + 56.dp),
                        )
                    }
                    }
                }
            }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ArtistPhotoCredit(attribution: ArtistPhotoAttribution, modifier: Modifier = Modifier) {
    val uriHandler = LocalUriHandler.current
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Column(modifier.fillMaxWidth()) {
        attribution.credit?.let { credit ->
            Text(stringResource(R.string.ft_artist_photo_credit, credit), style = MaterialTheme.typography.labelMedium, color = labelColor)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { runCatching { uriHandler.openUri(attribution.pageUrl) } },
                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_original"),
            ) { Text(stringResource(R.string.ft_artist_photo_original)) }
            val license = stringResource(R.string.ft_artist_photo_license, attribution.license)
            if (attribution.licenseUrl != null) {
                TextButton(
                    onClick = { runCatching { uriHandler.openUri(attribution.licenseUrl) } },
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_license"),
                ) { Text(license) }
            } else {
                Text(license, style = MaterialTheme.typography.labelMedium, color = labelColor)
            }
        }
    }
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
    val artists = remember(ranked) {
        ranked.flatMap { rankedSong -> listeningArtistNames(rankedSong.song.artist).map { it to rankedSong.playCount } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.sum() }
            .entries
            .sortedByDescending { it.value }
    }
    val artistLinks = remember(ranked) {
        ranked.flatMap { it.song.relatedArtists() }.filter { it.id != null }
            .groupBy { it.name }.mapValues { (_, matches) -> matches.distinctBy { it.id }.singleOrNull() }
    }
    val totalPlays = state.playStats?.totalPlays ?: ranked.sumOf { it.playCount }
    val leadSong = ranked.firstOrNull { !it.song.coverUrl.isNullOrBlank() }?.song ?: ranked.firstOrNull()?.song

    Column(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .padding(top = topInset)
            .testTag("listening_stats"),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(
                icon = ClientIcons.ChevronLeft,
                description = stringResource(R.string.ft_back),
                onClick = onBack,
                modifier = Modifier.testTag("stats_close"),
            )
            Text(
                text = stringResource(R.string.ft_listening_statistics),
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        @Composable
        fun StatsListBody(showArtists: Boolean, contentModifier: Modifier, showCompactPlayAll: Boolean) {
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
                            Button(
                                onClick = { actions.playSongs(ranked.map { it.song }, 0) },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("stats_play_all"),
                            ) {
                                Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.ft_play_all))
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
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .then(artistLinks[artist.key]?.let { linked ->
                                    Modifier.clickable { actions.openArtist(linked) }
                                } ?: Modifier)
                                .padding(horizontal = 20.dp, vertical = 14.dp)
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
                        ) {
                            actions.playSongs(ranked.map { it.song }, index)
                        }
                    }
                }
            }
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
            val splitPane = maxWidth >= 840.dp
            if (splitPane) {
                Column(Modifier.fillMaxSize()) {
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        thickness = 0.8.dp,
                    )
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.width(308.dp)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = bottomInset + 16.dp)
                                .testTag("stats_split_left"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (leadSong != null) {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    Artwork(
                                        song = leadSong,
                                        loader = loader,
                                        modifier = Modifier.size(164.dp),
                                        radius = 16.dp,
                                        placeholderSize = 42.dp,
                                        decodeSize = 164.dp,
                                    )
                                }
                            }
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
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                )
                            }
                            HorizontalDivider(
                                Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                            )
                            listOf(
                                Triple(false, R.string.ft_songs, "stats_tab_songs"),
                                Triple(true, R.string.ft_listening_artists, "stats_tab_artists"),
                            ).forEach { (isArtists, labelRes, tag) ->
                                val active = artistsTab == isArtists
                                val tabBg by animateColorAsState(
                                    targetValue = if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
                                    animationSpec = FlareMotion.fastTween(),
                                    label = "stats_tab_bg",
                                )
                                val tabFg by animateColorAsState(
                                    targetValue = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    animationSpec = FlareMotion.fastTween(),
                                    label = "stats_tab_fg",
                                )
                                Row(
                                    Modifier.fillMaxWidth()
                                        .heightIn(min = 50.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(tabBg)
                                        .clickable { artistsTab = isArtists }
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                        .testTag(tag)
                                        .semantics { selected = active },
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        stringResource(labelRes),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                        color = tabFg,
                                        maxLines = 1,
                                    )
                                }
                            }
                            if (!artistsTab && ranked.isNotEmpty()) {
                                Spacer(Modifier.height(4.dp))
                                Button(
                                    onClick = { actions.playSongs(ranked.map { it.song }, 0) },
                                    shape = CircleShape,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag("stats_play_all"),
                                ) {
                                    Icon(ClientIcons.Play, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.ft_play_all))
                                }
                            }
                            ListeningRetry(state.statsNotice, actions::refreshPlayStats)
                        }
                        VerticalDivider(
                            modifier = Modifier.fillMaxHeight(),
                            thickness = 0.8.dp,
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                        )
                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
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
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FilterChip(
                            selected = !artistsTab,
                            onClick = { artistsTab = false },
                            label = { Text(stringResource(R.string.ft_songs)) },
                            modifier = Modifier.testTag("stats_tab_songs"),
                        )
                        FilterChip(
                            selected = artistsTab,
                            onClick = { artistsTab = true },
                            label = { Text(stringResource(R.string.ft_listening_artists)) },
                            modifier = Modifier.testTag("stats_tab_artists"),
                        )
                    }
                    ListeningRetry(state.statsNotice, actions::refreshPlayStats)
                    val listModifier = if (this@BoxWithConstraints.maxWidth >= 600.dp) {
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
            }
            if (state.statsLoading) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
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
) {
    var query by rememberSaveable { mutableStateOf(state.query) }
    var submittedQuery by rememberSaveable { mutableStateOf(state.query.trim()) }
    var sectionDetail by rememberSaveable(submittedQuery) { mutableStateOf("overview") }
    val preSearchListState = rememberLazyListState()
    val overviewListState = rememberLazyListState()
    val artistsDetailListState = rememberLazyListState()
    val songsDetailListState = rememberLazyListState()
    val albumsDetailGridState = rememberLazyGridState()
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
    LaunchedEffect(submittedQuery) { multiSelect.exit() }
    LaunchedEffect(isActiveTab) {
        if (!isActiveTab && multiSelect.active) multiSelect.exit()
    }
    LaunchedEffect(state.songs) { multiSelect.prune(state.songs.map { it.id }.toSet()) }
    BackHandler(enabled = isActiveTab && sectionDetail != "overview") { sectionDetail = "overview" }
    BackHandler(enabled = isActiveTab && multiSelect.active) { multiSelect.exit() }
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
    LaunchedEffect(query) {
        val cleaned = query.trim()
        if (cleaned.isEmpty() || cleaned == submittedQuery) return@LaunchedEffect
        delay(350)
        if (cleaned == submittedQuery) return@LaunchedEffect
        submittedQuery = cleaned
        sectionDetail = "overview"
        actions.search(cleaned)
    }

    val activeSearching = submittedQuery.isNotBlank()
    val waitingForQuery = query.isNotBlank() &&
        (query.trim() != submittedQuery || submittedQuery != state.query.trim())
    val songNotice = state.notice.browseNotice()
    val artistNotice = state.artistsNotice.browseNotice()
    val albumNotice = state.albumSearchNotice.browseNotice()
    val songCoverLookup = remember(activeSearching, state.songs, state.discoverySongs, state.playHistory) {
        if (activeSearching) {
            emptyMap()
        } else {
            (state.songs + state.discoverySongs + state.playHistory)
                .filter { !it.coverUrl.isNullOrBlank() }
                .associate { it.id to it.coverUrl!! }
        }
    }
    val artistCoverLookup = remember(activeSearching, state.artists, state.spotlightArtist) {
        if (activeSearching) {
            emptyMap()
        } else {
            buildMap {
                state.artists.forEach { a ->
                    val url = a.photoUrl ?: a.coverUrl
                    if (!url.isNullOrBlank()) put(a.name.lowercase(), url)
                }
                state.spotlightArtist?.let { s ->
                    val url = s.photoUrl ?: s.coverUrl
                    if (!url.isNullOrBlank()) put(s.artist.lowercase(), url)
                }
            }
        }
    }

    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("search_page"),
        headerContent = {
            AnimatedContent(
                targetState = multiSelect.active,
                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                modifier = Modifier.weight(1f),
                label = "search_topbar",
            ) { inMultiSelect ->
                if (inMultiSelect) {
                    MultiSelectTopBar(
                        selectedCount = multiSelect.selectedIds.size,
                        allSelected = multiSelect.allSelected(state.songs.map { it.id }),
                        tagPrefix = "search",
                        onSelectAllToggle = { multiSelect.toggleSelectAll(state.songs.map { it.id }) },
                        onExit = multiSelect::exit,
                        modifier = Modifier.fillMaxWidth(),
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        AccountAvatar(state, actions)
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.weight(1f)
                                .height(48.dp)
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null,
                                ) { searchFocusRequester.requestFocus() },
                        ) {
                Row(
                    Modifier.fillMaxSize().padding(start = 2.dp, end = if (query.isEmpty()) 14.dp else 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (query.isBlank()) {
                                searchFocusRequester.requestFocus()
                                keyboard?.show()
                            } else {
                                submitSearch()
                            }
                        },
                        modifier = Modifier.size(48.dp).testTag("search_submit"),
                    ) {
                        Icon(
                            ClientIcons.Search,
                            stringResource(R.string.ft_search_action),
                            Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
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
                            modifier = Modifier.size(48.dp),
                        ) {
                            Icon(
                                ClientIcons.Close,
                                stringResource(R.string.ft_clear_search),
                                Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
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
            state.loading || state.artistsLoading || state.albumSearchLoading
        } else {
            state.loading && songNotice == null
        }
        val searchDensity = LocalDensity.current
        val searchForwardSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
        val searchOffsetPx = with(searchDensity) { 52.dp.roundToPx() } * searchForwardSign
        Box(Modifier.fillMaxSize()) {
            if (waitingForQuery) return@Box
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
                                        icon = ClientIcons.Trash,
                                        description = stringResource(R.string.ft_listening_clear),
                                        onClick = actions::clearRecentSearchHistory,
                                        modifier = Modifier.testTag("recent_searches_clear"),
                                    )
                                }
                                if (state.recentSearchTerms.isNotEmpty()) {
                                    FlowRow(
                                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        state.recentSearchTerms.forEach { term ->
                                            key("term:" + term) {
                                                RecentSearchTermChip(
                                                    term = term,
                                                    onSelect = { submitSearch(term) },
                                                    onRemove = { actions.removeRecentSearchTerm(term) },
                                                )
                                            }
                                        }
                                    }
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
                                                    artistCoverLookup[entry.name.lowercase()]
                                                } else {
                                                    songCoverLookup[entry.id]
                                                },
                                                loader = loader,
                                                onOpen = {
                                                    actions.openRecentSearch(entry)
                                                },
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
                            val splitPane = maxWidth >= 840.dp
                            @Composable
                            fun SearchArtistsList(listModifier: Modifier) {
                                LazyColumn(
                                    state = artistsDetailListState,
                                    modifier = listModifier.testTag("catalog_list"),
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
                                        LoadMore(
                                            loading = state.artistsLoadingMore,
                                            enabled = !state.artistsLoading,
                                            load = actions::loadMoreArtists,
                                        )
                                    }
                                }
                            }
                            if (splitPane) {
                                Column(Modifier.fillMaxSize()) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        thickness = 0.8.dp,
                                    )
                                    Row(Modifier.fillMaxSize()) {
                                        Column(
                                            Modifier.width(308.dp)
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                                .testTag("search_split_left"),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            TextButton(
                                                onClick = { sectionDetail = "overview" },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                            ) {
                                                Icon(ClientIcons.ChevronLeft, null, Modifier.size(18.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.ft_back))
                                            }
                                            Text(
                                                stringResource(R.string.ft_listening_artists),
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                            )
                                            ListeningRetry(notice = artistNotice, retry = actions::retrySearchArtists, tag = "search_artists_retry")
                                        }
                                        VerticalDivider(
                                            modifier = Modifier.fillMaxHeight(),
                                            thickness = 0.8.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        )
                                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                                            SearchArtistsList(Modifier.widthIn(max = 720.dp).fillMaxSize())
                                        }
                                    }
                                }
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    ListeningRetry(notice = artistNotice, retry = actions::retrySearchArtists, tag = "search_artists_retry")
                                    SearchSubviewBackBar(
                                        label = stringResource(R.string.ft_listening_artists),
                                        onBack = { sectionDetail = "overview" },
                                    )
                                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                        SearchArtistsList(
                                            if (this@BoxWithConstraints.maxWidth >= 600.dp) Modifier.widthIn(max = 680.dp).fillMaxSize()
                                            else Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "songs" -> {
                        BoxWithConstraints(Modifier.fillMaxSize().padding(top = topClearance)) {
                            val splitPane = maxWidth >= 840.dp
                            @Composable
                            fun SearchSongsList(listModifier: Modifier) {
                                LazyColumn(
                                    state = songsDetailListState,
                                    modifier = listModifier.testTag("catalog_list"),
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
                                        SongRow(
                                            song, loader, song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                                            selectionActive = multiSelect.active,
                                            selected = song.id in multiSelect.selectedIds,
                                            onLongClick = { multiSelect.enter(song.id) },
                                            modifier = Modifier.testTag("song_" + song.id),
                                        ) {
                                            if (multiSelect.active) multiSelect.toggle(song.id)
                                            else actions.playSingleAsNext(song, fromSearch = true)
                                        }
                                    }
                                    if (state.hasMore) item {
                                        LoadMore(
                                            loading = state.loadingMore,
                                            enabled = !state.loading,
                                            load = actions::loadMore,
                                        )
                                    }
                                }
                            }
                            if (splitPane) {
                                Column(Modifier.fillMaxSize()) {
                                    HorizontalDivider(
                                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        thickness = 0.8.dp,
                                    )
                                    Row(Modifier.fillMaxSize()) {
                                        Column(
                                            Modifier.width(308.dp)
                                                .fillMaxHeight()
                                                .verticalScroll(rememberScrollState())
                                                .padding(horizontal = 16.dp, vertical = 12.dp)
                                                .testTag("search_split_left"),
                                            verticalArrangement = Arrangement.spacedBy(10.dp),
                                        ) {
                                            TextButton(
                                                onClick = { sectionDetail = "overview" },
                                                modifier = Modifier.heightIn(min = 48.dp),
                                            ) {
                                                Icon(ClientIcons.ChevronLeft, null, Modifier.size(18.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.ft_back))
                                            }
                                            Text(
                                                stringResource(R.string.ft_songs),
                                                style = MaterialTheme.typography.headlineSmall,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 8.dp),
                                            )
                                            if (state.songs.isNotEmpty()) {
                                                FlowRow(
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                                ) {
                                                    Button(
                                                        onClick = { actions.playSongs(state.songs, 0) },
                                                        shape = CircleShape,
                                                        modifier = Modifier.heightIn(min = 48.dp).testTag("search_detail_play_all"),
                                                    ) {
                                                        Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(stringResource(R.string.ft_play_all))
                                                    }
                                                    if (!multiSelect.active) {
                                                        OutlinedButton(
                                                            onClick = { multiSelect.enter() },
                                                            shape = CircleShape,
                                                            modifier = Modifier.heightIn(min = 48.dp).testTag("search_detail_multiselect"),
                                                        ) {
                                                            Text(stringResource(R.string.ft_multiselect))
                                                        }
                                                    }
                                                }
                                            }
                                            ListeningRetry(notice = songNotice, retry = actions::retrySearchSongs, tag = "search_songs_retry")
                                        }
                                        VerticalDivider(
                                            modifier = Modifier.fillMaxHeight(),
                                            thickness = 0.8.dp,
                                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                                        )
                                        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                                            SearchSongsList(Modifier.widthIn(max = 720.dp).fillMaxSize())
                                        }
                                    }
                                }
                            } else {
                                Column(Modifier.fillMaxSize()) {
                                    ListeningRetry(notice = songNotice, retry = actions::retrySearchSongs, tag = "search_songs_retry")
                                    SearchSubviewBackBar(
                                        label = stringResource(R.string.ft_songs),
                                        onBack = { sectionDetail = "overview" },
                                        trailing = if (state.songs.isNotEmpty()) {
                                            {
                                                Row(
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    if (!multiSelect.active) {
                                                        TextButton(
                                                            onClick = { multiSelect.enter() },
                                                            modifier = Modifier.heightIn(min = 48.dp).testTag("search_detail_multiselect"),
                                                        ) {
                                                            Text(stringResource(R.string.ft_multiselect))
                                                        }
                                                    }
                                                    TextButton(
                                                        onClick = { actions.playSongs(state.songs, 0) },
                                                        modifier = Modifier.heightIn(min = 48.dp).testTag("search_detail_play_all"),
                                                    ) {
                                                        Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                                        Spacer(Modifier.width(4.dp))
                                                        Text(stringResource(R.string.ft_play_all))
                                                    }
                                                }
                                            }
                                        } else null,
                                    )
                                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                                        SearchSongsList(
                                            if (this@BoxWithConstraints.maxWidth >= 600.dp) Modifier.widthIn(max = 680.dp).fillMaxSize()
                                            else Modifier.fillMaxSize(),
                                        )
                                    }
                                }
                            }
                        }
                    }
                    "albums" -> {
                        Column(Modifier.fillMaxSize().padding(top = topClearance)) {
                            ListeningRetry(notice = albumNotice, retry = actions::retrySearchAlbums, tag = "search_albums_retry")
                            SearchSubviewBackBar(
                                label = stringResource(R.string.ft_albums),
                                onBack = { sectionDetail = "overview" },
                            )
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
                                        LoadMore(
                                            loading = state.albumSearchLoadingMore,
                                            enabled = !state.albumSearchLoading,
                                            load = actions::loadMoreSearchAlbums,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        val nothingFound = !anyLoading &&
                            state.artists.isEmpty() &&
                            state.songs.isEmpty() &&
                            state.searchAlbums.isEmpty() &&
                            state.searchPlaylists.isEmpty() &&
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
                            if (state.artists.isNotEmpty() || artistNotice != null) {
                                item(key = "search-artists-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_listening_artists),
                                        actionLabel = if (state.artists.size > 4 || state.artistsHasMore) stringResource(R.string.ft_see_all) else null,
                                        onAction = if (state.artists.isNotEmpty()) {{ sectionDetail = "artists" }} else null,
                                    )
                                    ListeningRetry(artistNotice, actions::retrySearchArtists, tag = "search_artists_retry")
                                    LazyRow(
                                        Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        items(state.artists.take(12), key = { it.id ?: ("local:" + it.name) }) { artist ->
                                            ListeningArtistCard(artist, loader, Modifier.width(128.dp)) { actions.openArtist(artist) }
                                        }
                                    }
                                }
                            }
                            if (state.searchPlaylists.isNotEmpty()) {
                                item(key = "search-playlists-section") {
                                    ListeningSectionHeader(title = stringResource(R.string.ft_custom_playlists))
                                    LazyRow(
                                        Modifier.fillMaxWidth().testTag("search_playlist_shelf"),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        items(state.searchPlaylists, key = { it.id }) { playlist ->
                                            val item = LibraryRowModel(
                                                key = playlist.id,
                                                name = playlist.displayName(),
                                                subtitle = pluralStringResourceText(playlist.songCount),
                                                customCoverUrl = state.offline.playlistCover(playlist.customCoverUrl),
                                                previewCovers = playlist.previewCovers.mapNotNull(state.offline::playlistCover),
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
                            if (state.songs.isNotEmpty() || songNotice != null) {
                                item(key = "search-songs-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_songs),
                                        actionLabel = if (state.songs.size > 16 || state.hasMore) stringResource(R.string.ft_see_all) else null,
                                        onAction = if (state.songs.isNotEmpty()) {{ sectionDetail = "songs" }} else null,
                                        trailing = {
                                            if (state.songs.isNotEmpty()) Row(
                                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                if (!multiSelect.active) {
                                                    TextButton(
                                                        onClick = { multiSelect.enter() },
                                                        modifier = Modifier.heightIn(min = 48.dp).testTag("search_overview_multiselect"),
                                                    ) {
                                                        Text(stringResource(R.string.ft_multiselect))
                                                    }
                                                }
                                                TextButton(
                                                    onClick = { actions.playSongs(state.songs, 0) },
                                                    modifier = Modifier.heightIn(min = 48.dp).testTag("search_play_all"),
                                                ) {
                                                    Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                                    Spacer(Modifier.width(4.dp))
                                                    Text(stringResource(R.string.ft_play_all))
                                                }
                                            }
                                        },
                                    )
                                    ListeningRetry(songNotice, actions::retrySearchSongs, tag = "search_songs_retry")
                                    UnifiedSongSectionList(
                                        songs = state.songs,
                                        currentSongId = state.playback.current?.id,
                                        playing = state.playback.playing,
                                        buffering = state.playback.buffering,
                                        loader = loader,
                                        limit = 16,
                                        tagPrefix = "song_",
                                        selectionActive = multiSelect.active,
                                        selectedIds = multiSelect.selectedIds,
                                        onLongSelect = { multiSelect.enter(it.id) },
                                    ) { song, _ ->
                                        if (multiSelect.active) multiSelect.toggle(song.id)
                                        else actions.playSingleAsNext(song, fromSearch = true)
                                    }
                                }
                            }
                            if (state.searchAlbums.isNotEmpty() || albumNotice != null) {
                                item(key = "search-albums-section") {
                                    ListeningSectionHeader(
                                        title = stringResource(R.string.ft_albums),
                                        actionLabel = if (state.searchAlbums.size > 4 || state.albumSearchHasMore) stringResource(R.string.ft_see_all) else null,
                                        onAction = if (state.searchAlbums.isNotEmpty()) {{ sectionDetail = "albums" }} else null,
                                    )
                                    ListeningRetry(albumNotice, actions::retrySearchAlbums, tag = "search_albums_retry")
                                    LazyRow(
                                        Modifier.fillMaxWidth(),
                                        contentPadding = PaddingValues(horizontal = 16.dp),
                                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    ) {
                                        items(state.searchAlbums.take(12), key = { it.id }) { album ->
                                            ListeningAlbumCard(album, loader, Modifier.width(152.dp)) { actions.openAlbum(album) }
                                        }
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SearchSubviewBackBar(
    label: String,
    onBack: () -> Unit,
    trailing: @Composable (() -> Unit)? = null,
) {
    val stack = LocalDensity.current.fontScale >= 1.35f && trailing != null
    if (stack) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                    Icon(ClientIcons.ChevronLeft, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.ft_back))
                }
                Text(
                    label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(start = 6.dp),
                )
            }
                FlowRow(
                Modifier.fillMaxWidth().padding(start = 8.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                trailing()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(onClick = onBack, modifier = Modifier.heightIn(min = 48.dp)) {
                Icon(ClientIcons.ChevronLeft, null, Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.ft_back))
            }
            Text(
                label,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 6.dp),
            )
            trailing?.invoke()
        }
    }
}

@Composable
private fun RecentSearchEntityCard(
    entry: SearchEntity,
    coverUrl: String?,
    loader: ImageLoader?,
    onOpen: () -> Unit,
    onRemove: () -> Unit,
) {
    val isArtist = entry.type == "artist"
    val subtitle = when (entry.type) {
        "artist" -> stringResource(R.string.ft_artist_label)
        "album" -> entry.artist.ifBlank { stringResource(R.string.ft_album_label) }
        "playlist" -> stringResource(R.string.ft_playlist_label)
        else -> entry.artist.ifBlank { stringResource(R.string.ft_songs) }
    }
    Column(
        modifier = Modifier.width(96.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(88.dp)) {
            Box(
                Modifier.size(80.dp)
                    .align(Alignment.Center)
                    .clip(if (isArtist) CircleShape else RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    when (entry.type) {
                        "artist" -> ClientIcons.Artist
                        "album" -> ClientIcons.Disc
                        else -> ClientIcons.Music
                    },
                    null,
                    Modifier.size(30.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val entityCoverReq = rememberCoverImageRequest(coverUrl, loader, 80.dp)
                if (loader != null && entityCoverReq != null) {
                    AsyncImage(
                        model = entityCoverReq,
                        imageLoader = loader,
                        contentDescription = entry.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
            Box(
                Modifier.align(Alignment.TopEnd)
                    .size(48.dp)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        role = Role.Button,
                        onClick = onRemove,
                    ),
                contentAlignment = Alignment.TopEnd,
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surface,
                    shadowElevation = 2.dp,
                    modifier = Modifier.size(22.dp),
                ) {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Icon(ClientIcons.Close, stringResource(R.string.ft_listening_remove_search), Modifier.size(13.dp))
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
private fun RecentSearchTermChip(term: String, onSelect: () -> Unit, onRemove: () -> Unit) {
    Surface(
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 3.dp,
        tonalElevation = 1.dp,
        modifier = Modifier.border(0.6.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f), CircleShape),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.heightIn(min = 48.dp)
                    .clickable(onClick = onSelect)
                    .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    term,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.widthIn(max = 180.dp),
                )
            }
            Box(
                Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                    .clickable(onClick = onRemove)
                    .padding(start = 6.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ClientIcons.Close,
                    stringResource(R.string.ft_listening_remove_search),
                    Modifier.size(14.dp),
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ListeningSongSortRow(
    state: ClientUiState,
    actions: ClientActions,
    modifier: Modifier = Modifier,
    wrap: Boolean = false,
) {
    AnimatedVisibility(
        visible = state.songLanguage != "all" && state.query.isBlank(),
        enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
    ) {
        val chips: @Composable () -> Unit = {
            FilterChip(state.songSort == "desc", { actions.selectSongSort("desc") }, label = { Text(stringResource(R.string.ft_listening_sort_newest)) }, modifier = Modifier.testTag("song_sort_desc"))
            FilterChip(state.songSort == "asc", { actions.selectSongSort("asc") }, label = { Text(stringResource(R.string.ft_listening_sort_oldest)) }, modifier = Modifier.testTag("song_sort_asc"))
        }
        if (wrap) {
            FlowRow(
                modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) { chips() }
        } else {
            Row(modifier.fillMaxWidth().padding(horizontal = 16.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips()
            }
        }
    }
}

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
)

private enum class PersonalLibrarySort(val label: Int) {
    CUSTOM(R.string.ft_playlist_sort_custom),
    NAME(R.string.ft_playlist_sort_name),
    ADDED(R.string.ft_personal_library_recently_added),
}

private data class LibraryOrderRow(
    val key: String,
    val name: String,
    val playlist: PlaylistSummary? = null,
    val addedAt: Long? = null,
)

@Composable
internal fun ListeningLibraryOverview(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
    onOpenDownloads: () -> Unit = {},
) {
    val interaction = LocalListeningInteractions.current
    var editShelf by remember(state.instanceUrl, state.username) { mutableStateOf(false) }
    var filter by rememberSaveable(state.instanceUrl, state.username) { mutableStateOf<LibraryItemKind?>(null) }
    var personalSort by rememberSaveable(state.instanceUrl, state.username) { mutableStateOf(PersonalLibrarySort.CUSTOM) }
    val listState = rememberLazyListState()
    val gridState = rememberLazyGridState()
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce <= 0) return@LaunchedEffect
        listState.animateScrollToItem(0)
        gridState.animateScrollToItem(0)
    }
    val customPlaylists = remember(state.playlists, state.playlistShelf) {
        sortPlaylists(state.playlists, PlaylistSortMode.CUSTOM, state.playlistShelf)
    }
    val playlists = remember(state.playlists, state.playlistSortMode, state.playlistShelf) {
        sortPlaylists(state.playlists, state.playlistSortMode, state.playlistShelf)
    }
    var sortMenuOpen by remember { mutableStateOf(false) }
    val mixed = state.personalLibrary
    val playlistsNotice = state.playlistsNotice.browseNotice()
    val personalLibraryNotice = state.personalLibraryNotice.browseNotice()
    val networkRequired = stringResource(R.string.ft_offline_needs_network)
    val useMixedSort = mixed != null && filter != LibraryItemKind.PLAYLIST
    val downloadsTitle = stringResource(R.string.ft_offline_downloaded)
    val downloadsSubtitle = pluralStringResource(
        R.plurals.ft_listening_tracks_count,
        state.offline.downloadedSongs.size,
        state.offline.downloadedSongs.size,
    )
    val downloadsEntry = remember(downloadsTitle, downloadsSubtitle, onOpenDownloads) {
        LibraryRowModel(
            key = "downloads-entry",
            name = downloadsTitle,
            subtitle = downloadsSubtitle,
            customCoverUrl = null,
            previewCovers = emptyList(),
            isFavorite = false,
            isDownloaded = true,
            cardTag = "library_downloads",
            moreTag = null,
            onOpen = onOpenDownloads,
            onMore = null,
        )
    }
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
        state.offline.playlistCoverFiles,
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
                        customCoverUrl = state.offline.playlistCover(playlist.customCoverUrl),
                        previewCovers = playlist.previewCovers.mapNotNull(state.offline::playlistCover),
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
        state.offline.playlistCoverFiles,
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
            if (knownPlaylist != null) knownPlaylist.copy(key = ref.key)
            else LibraryRowModel(
                key = ref.key,
                name = title,
                subtitle = listOfNotNull(kindLabel, item.subtitle).joinToString(" · "),
                customCoverUrl = if (ref.kind == LibraryItemKind.PLAYLIST) state.offline.playlistCover(item.coverUrl) else item.coverUrl,
                previewCovers = emptyList(),
                isFavorite = false,
                cardTag = "library_item_${ref.key}",
                moreTag = null,
                onOpen = {
                    when (ref.kind) {
                        LibraryItemKind.PLAYLIST -> actions.openPlaylist(PlaylistSummary(ref.id, title, "regular"))
                        LibraryItemKind.ALBUM -> actions.openAlbum(Album(ref.id, title, item.subtitle.orEmpty(), item.coverUrl, knownTrackCount = null, source = ref.source))
                        LibraryItemKind.ARTIST -> actions.openArtist(Artist(
                            title,
                            photoUrl = item.coverUrl, id = ref.id, source = ref.source,
                            knownSongCount = null, knownAlbumCount = null,
                        ))
                    }
                },
                onMore = null,
                kind = ref.kind,
            )
        }
    }
    val contentEntries = remember(mixed, filter, personalSort, playlistRows, mixedEntries) {
        if (mixed == null || filter == LibraryItemKind.PLAYLIST) {
            playlistRows
        } else {
            val visible = mixedEntries.filter { filter == null || it.kind == filter }
            when (personalSort) {
                PersonalLibrarySort.CUSTOM -> visible
                PersonalLibrarySort.NAME -> {
                    val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
                    visible.sortedWith { left, right -> collator.compare(left.name, right.name) }
                }
                PersonalLibrarySort.ADDED -> {
                    val addedAt = mixed.items.associate { it.ref.key to it.addedAt }
                    visible.sortedByDescending { addedAt[it.key] ?: 0 }
                }
            }
        }
    }
    val libraryEntries = remember(mixed, filter, contentEntries, downloadsEntry) {
        if (mixed != null && filter in setOf(LibraryItemKind.ALBUM, LibraryItemKind.ARTIST)) {
            contentEntries
        } else {
            contentEntries + downloadsEntry
        }
    }

    FrostedHeaderScaffold(
        topInset = topInset,
        modifier = Modifier.fillMaxSize().testTag("library_page"),
        headerContent = {
            AccountAvatar(state, actions)
            LazyRow(
                Modifier.weight(1f).testTag("library_header_pills"),
                contentPadding = PaddingValues(horizontal = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "library_heading_pill") {
                    Box(
                        Modifier.heightIn(min = 48.dp)
                            .semantics { heading() }
                            .testTag("library_heading_pill"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.heightIn(min = 32.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(if (mixed == null) R.string.ft_personal_library else R.string.ft_mixed_personal_library),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimary,
                                maxLines = 1,
                            )
                        }
                    }
                }
                if (mixed != null) item(key = "library_filter_pill") {
                    LibraryKindFilter(filter) { filter = it }
                }
                item(key = "library_create_pill") {
                    Box(
                        Modifier.heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button) {
                                if (state.offline.connected) interaction?.createPlaylist?.invoke(emptyList())
                                else interaction?.feedback?.invoke(networkRequired)
                            }
                            .testTag("create_playlist"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Row(
                            Modifier.heightIn(min = 32.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(ClientIcons.Plus, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurface)
                            Text(
                                stringResource(R.string.ft_listening_create_playlist),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
                item(key = "library_order_pill") {
                    val orderEnabled = (mixed?.items?.isNotEmpty() ?: (state.playlistShelf != null && playlists.isNotEmpty())) &&
                        !state.libraryMutationBusy
                    Box(
                        Modifier.heightIn(min = 48.dp)
                            .clip(CircleShape)
                            .clickable(enabled = orderEnabled, role = Role.Button) {
                                if (state.offline.connected) {
                                    actions.dismissLibraryMutationNotice()
                                    editShelf = true
                                } else {
                                    interaction?.feedback?.invoke(networkRequired)
                                }
                            }
                            .testTag("edit_shelf"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            Modifier.heightIn(min = 32.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = if (orderEnabled) 1f else 0.45f))
                                .padding(horizontal = 14.dp, vertical = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                stringResource(R.string.ft_listening_shelf_order),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (orderEnabled) 1f else 0.42f),
                                maxLines = 1,
                            )
                        }
                    }
                }
                item(key = "library_sort_pill") {
                    val sortLabel = stringResource(
                        if (useMixedSort) personalSort.label else when (state.playlistSortMode) {
                            PlaylistSortMode.CUSTOM -> R.string.ft_playlist_sort_custom
                            PlaylistSortMode.RECENTLY_UPDATED -> R.string.ft_playlist_sort_recent
                            PlaylistSortMode.NAME -> R.string.ft_playlist_sort_name
                            PlaylistSortMode.TRACK_COUNT -> R.string.ft_playlist_sort_count
                        },
                    )
                    Box {
                        Box(
                            Modifier.heightIn(min = 48.dp)
                                .clip(CircleShape)
                                .clickable(role = Role.Button) { sortMenuOpen = true }
                                .testTag("library_sort_button"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                Modifier.heightIn(min = 32.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    stringResource(R.string.ft_sort_label) + ": " + sortLabel,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                )
                                Icon(ClientIcons.ChevronDown, null, Modifier.size(15.dp), tint = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        DropdownMenu(
                            expanded = sortMenuOpen,
                            onDismissRequest = { sortMenuOpen = false },
                        ) {
                            if (useMixedSort) {
                                PersonalLibrarySort.entries.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(option.label)) },
                                        trailingIcon = if (option == personalSort) ({ Icon(ClientIcons.Check, null) }) else null,
                                        onClick = { personalSort = option; sortMenuOpen = false },
                                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                                            .testTag("library_sort_option_${option.name}"),
                                    )
                                }
                            } else {
                                val options = listOf(
                                    PlaylistSortMode.CUSTOM to R.string.ft_playlist_sort_custom,
                                    PlaylistSortMode.RECENTLY_UPDATED to R.string.ft_playlist_sort_recent,
                                    PlaylistSortMode.NAME to R.string.ft_playlist_sort_name,
                                    PlaylistSortMode.TRACK_COUNT to R.string.ft_playlist_sort_count,
                                )
                                options.forEach { (mode, labelRes) ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(labelRes)) },
                                        trailingIcon = if (state.playlistSortMode == mode) {
                                            { Icon(ClientIcons.Check, null, Modifier.size(18.dp)) }
                                        } else null,
                                        onClick = {
                                            actions.selectPlaylistSort(mode)
                                            sortMenuOpen = false
                                        },
                                        modifier = Modifier.heightIn(min = 48.dp).testTag("library_sort_option_${mode.name}"),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
    ) { topClearance ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val useListLayout = maxWidth < 600.dp
            val showEmptyHint = !state.playlistsLoading &&
                if (useMixedSort) contentEntries.none { !it.isFavorite } else playlists.none { it.kind != "favorite" }
            val emptyHint = stringResource(if (useMixedSort) R.string.ft_personal_library_empty else R.string.ft_empty_playlists)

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
    if (editShelf && state.offline.connected) {
        if (mixed != null) {
            val refsByKey = mixed.items.associate { it.ref.key to it.ref }
            val addedAt = mixed.items.associate { it.ref.key to it.addedAt }
            ListeningShelfOrderSheet(
                state, mixedEntries.map { LibraryOrderRow(it.key, it.name, addedAt = addedAt[it.key]) }, mixed.revision,
                mixed = true,
                onSave = { keys, revision ->
                    if (revision != null) actions.replacePersonalLibraryOrder(keys.map { refsByKey.getValue(it) }, revision)
                },
                close = { editShelf = false },
            )
        } else ListeningShelfOrderSheet(
            state, customPlaylists.map { LibraryOrderRow(it.id, it.displayName(), playlist = it) }, state.playlistShelf?.revision,
            onSave = { keys, _ -> actions.replacePlaylistShelfOrder(keys) },
            close = { editShelf = false },
        )
    }
}

@Composable
private fun LibraryKindFilter(filter: LibraryItemKind?, select: (LibraryItemKind?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val options = listOf(
        null to R.string.ft_all,
        LibraryItemKind.PLAYLIST to R.string.ft_library_page,
        LibraryItemKind.ALBUM to R.string.ft_albums,
        LibraryItemKind.ARTIST to R.string.ft_listening_artists,
    )
    val active = filter != null
    val pillBg by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = FlareMotion.fastTween(),
        label = "library_filter_bg",
    )
    val pillFg by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
        animationSpec = FlareMotion.fastTween(),
        label = "library_filter_fg",
    )
    Box {
        Box(
            Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                .clip(CircleShape)
                .clickable(role = Role.Button) { open = true }
                .semantics { selected = active }
                .testTag("library_filter_button"),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                Modifier.heightIn(min = 32.dp)
                    .clip(CircleShape)
                    .background(pillBg)
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    stringResource(options.first { it.first == filter }.second),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = pillFg,
                    maxLines = 1,
                )
                Icon(ClientIcons.ChevronDown, null, Modifier.size(15.dp), tint = pillFg)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (kind, label) ->
                DropdownMenuItem(
                    text = { Text(stringResource(label)) },
                    trailingIcon = if (filter == kind) ({ Icon(ClientIcons.Check, null) }) else null,
                    onClick = { select(kind); open = false },
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                        .testTag("library_filter_${kind?.wire ?: "all"}"),
                )
            }
        }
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
        PlaylistCoverArt(
            name = item.name,
            customCoverUrl = item.customCoverUrl,
            previewCovers = item.previewCovers,
            isFavorite = item.isFavorite,
            isDownloaded = item.isDownloaded,
            loader = loader,
            modifier = Modifier.size(58.dp),
            radius = if (item.kind == LibraryItemKind.ARTIST) 29.dp else 10.dp,
            fallbackIcon = libraryItemIcon(item.kind),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                item.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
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
            PlaylistCoverArt(
                name = item.name,
                customCoverUrl = item.customCoverUrl,
                previewCovers = item.previewCovers,
                isFavorite = item.isFavorite,
                isDownloaded = item.isDownloaded,
                loader = loader,
                modifier = Modifier.fillMaxSize(),
                radius = if (item.kind == LibraryItemKind.ARTIST) 240.dp else 14.dp,
                fallbackIcon = libraryItemIcon(item.kind),
            )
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
            fontWeight = FontWeight.SemiBold,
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
    val reorder = rememberListReorderState(
        listState = listState,
        keys = { draft },
        onMove = { from, to -> draft = draft.toMutableList().apply { add(to, removeAt(from)) } },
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
    ) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        val maxSheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.84f).coerceIn(360.dp, 680.dp)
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
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val quickEnabled = canEdit && draggedId == null && draft.size > 1
                fun applyQuickSort(mode: PlaylistSortMode) {
                    if (mixed) {
                        val collator = Collator.getInstance().apply { strength = Collator.SECONDARY }
                        draft = when (mode) {
                            PlaylistSortMode.NAME -> draft.sortedWith { left, right ->
                                collator.compare(rowsByKey[left]?.name.orEmpty(), rowsByKey[right]?.name.orEmpty())
                            }
                            PlaylistSortMode.RECENTLY_UPDATED -> draft.sortedByDescending { rowsByKey[it]?.addedAt ?: 0 }
                            else -> draft
                        }
                    } else {
                        val currentItems = draft.mapNotNull { rowsByKey[it]?.playlist }
                        draft = sortPlaylists(currentItems, mode, state.playlistShelf).map { it.id }
                    }
                }
                OutlinedButton(
                    onClick = { applyQuickSort(PlaylistSortMode.NAME) },
                    enabled = quickEnabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_quick_name"),
                ) { Text(stringResource(R.string.ft_quick_sort_by_name), maxLines = 1) }
                if (!mixed) OutlinedButton(
                    onClick = { applyQuickSort(PlaylistSortMode.TRACK_COUNT) },
                    enabled = quickEnabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_quick_count"),
                ) { Text(stringResource(R.string.ft_quick_sort_by_count), maxLines = 1) }
                OutlinedButton(
                    onClick = { applyQuickSort(PlaylistSortMode.RECENTLY_UPDATED) },
                    enabled = quickEnabled,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_quick_recent"),
                ) { Text(stringResource(if (mixed) R.string.ft_personal_library_recently_added else R.string.ft_quick_sort_by_recent), maxLines = 1) }
            }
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
                                TextButton(
                                    enabled = index > 0 && canEdit && draggedId == null,
                                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_up_" + id),
                                    onClick = { draft = draft.toMutableList().apply { add(index - 1, removeAt(index)) } },
                                ) { Text(stringResource(R.string.ft_listening_up)) }
                                TextButton(
                                    enabled = index < draft.lastIndex && canEdit && draggedId == null,
                                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("shelf_down_" + id),
                                    onClick = { draft = draft.toMutableList().apply { add(index + 1, removeAt(index)) } },
                                ) { Text(stringResource(R.string.ft_listening_down)) }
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
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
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
                ) { Text(stringResource(R.string.ft_listening_save)) }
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
internal fun ListeningPlaylistDetailPage(state: ClientUiState, actions: ClientActions, loader: ImageLoader?, topInset: Dp, bottomInset: Dp) {
    val playlist = state.selectedPlaylist ?: return
    val pageActive = LocalSecondaryPageActive.current
    val interaction = LocalListeningInteractions.current
    val isFav = playlist.kind == "favorite"
    val multiSelect = rememberSongMultiSelectState()
    var sortMenuOpen by remember(playlist.id) { mutableStateOf(false) }

    val sortedEntries = remember(state.selectedPlaylistEntries, state.playlistSongSort) {
        sortPlaylistEntries(state.selectedPlaylistEntries, state.playlistSongSort)
    }
    val checkAudioOnPlay = state.playlistFromCache || !state.offline.connected
    val sortedSongs = remember(sortedEntries, checkAudioOnPlay) {
        sortedEntries.mapNotNull { entry -> entry.song.takeIf { checkAudioOnPlay || entry.canPlay } }
    }
    LaunchedEffect(playlist.id) { multiSelect.exit() }
    LaunchedEffect(sortedEntries) { multiSelect.prune(sortedEntries.map { it.song.id }.toSet()) }
    LaunchedEffect(interaction?.pendingPlaylistMultiSelect?.value, playlist.id, pageActive) {
        val pending = interaction?.pendingPlaylistMultiSelect?.value
        if (pageActive && pending != null && pending.first == playlist.id) {
            multiSelect.enter()
            interaction.clearPendingPlaylistMultiSelect()
        }
    }
    BackHandler(enabled = pageActive && multiSelect.active) { multiSelect.exit() }
    BindBatchSongActions(
        ownerKey = "playlist:${playlist.id}",
        visible = multiSelect.active,
        selectedSongs = multiSelect.selectedSongs(sortedEntries.map { it.song }),
        state = state,
        actions = actions,
        removeMode = if (isFav) BatchRemoveMode.FAVORITE else BatchRemoveMode.PLAYLIST,
        playlistId = playlist.id,
        onExitMultiSelect = multiSelect::exit,
    )

    val previewCovers = remember(playlist, state.selectedPlaylistEntries, state.offline.playlistCoverFiles) {
        playlist.previewCovers.ifEmpty {
            state.selectedPlaylistEntries.mapNotNull { it.song.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
        }.mapNotNull(state.offline::playlistCover)
    }
    val unplayableLabel = stringResource(R.string.ft_listening_unplayable)

    CollectionDetailScaffold(
        kindLabel = stringResource(R.string.ft_playlist_label),
        title = playlist.displayName(),
        subtitle = playlist.description.takeIf { it.isNotBlank() },
        metaLine = pluralStringResource(R.plurals.ft_listening_tracks_count, playlist.songCount, playlist.songCount),
        coverUrl = state.offline.playlistCover(playlist.customCoverUrl) ?: previewCovers.firstOrNull()?.takeIf { previewCovers.size < 4 },
        previewCovers = previewCovers,
        isFavorite = isFav,
        fallbackIcon = if (isFav) ClientIcons.Heart else ClientIcons.Music,
        loader = loader,
        topInset = topInset,
        bottomInset = bottomInset,
        testTag = "library_page",
        backTag = "library_playlist_back",
        onBack = actions::closePlaylist,
        topBarOverride = if (multiSelect.active) {
            {
                MultiSelectTopBar(
                    selectedCount = multiSelect.selectedIds.size,
                    allSelected = multiSelect.allSelected(sortedEntries.map { it.song.id }),
                    tagPrefix = "playlist",
                    onSelectAllToggle = { multiSelect.toggleSelectAll(sortedEntries.map { it.song.id }) },
                    onExit = multiSelect::exit,
                )
            }
        } else null,
        headerExtraActions = {
            PlaylistTrackSortButton(
                selected = state.playlistSongSort,
                enabled = sortedEntries.size > 1,
                expanded = sortMenuOpen,
                onExpand = { sortMenuOpen = true },
                onDismiss = { sortMenuOpen = false },
                onSelect = actions::selectPlaylistSongSort,
            )
            ActionIcon(
                ClientIcons.More,
                stringResource(R.string.ft_more_options),
                { interaction?.playlist?.invoke(playlist) },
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
                        if (checkAudioOnPlay || state.playlistSongSort == PlaylistSongSortMode.DEFAULT) {
                            actions.playPlaylist(playlist)
                        } else {
                            actions.playPlaylistSongs(playlist.id, sortedSongs)
                        }
                    },
                    enabled = sortedSongs.isNotEmpty(),
                    shape = CircleShape,
                    modifier = Modifier.size(64.dp).testTag("playlist_play"),
                ) {
                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                }
                FilledTonalIconButton(
                    onClick = { actions.playPlaylist(playlist, shuffle = true) },
                    enabled = sortedSongs.size > 1,
                    shape = CircleShape,
                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_shuffle"),
                ) {
                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_listening_shuffle_playlist), Modifier.size(24.dp))
                }
            }
        },
        loading = (state.playlistLoading && sortedEntries.isEmpty()) || state.libraryMutationBusy,
        notice = state.playlistNotice.browseNotice(),
        noticeTag = "playlist_retry",
        onRetry = actions::refreshPlaylist,
        secondaryNotice = state.libraryMutationNotice,
        emptyMessage = stringResource(R.string.ft_listening_empty_playlist),
        isEmpty = !state.playlistLoading && sortedEntries.isEmpty(),
        listTestTag = "playlist_detail_tracks",
    ) {
        itemsIndexed(sortedEntries, key = { index, entry -> "${index}:${entry.song.id}" }) { _, entry ->
            val canClick = entry.canPlay || checkAudioOnPlay
            val unplayableSub = if (canClick) null else entry.song.unavailableSubtitle()
            SongRow(
                entry.song, loader, entry.song.id == state.playback.current?.id, state.playback.playing, state.playback.buffering,
                modifier = Modifier.testTag("playlist_song_" + entry.song.id),
                menuSource = SongMenuSource.Playlist(playlist.id),
                clickEnabled = canClick,
                selectionActive = multiSelect.active,
                selected = entry.song.id in multiSelect.selectedIds,
                onLongClick = { multiSelect.enter(entry.song.id) },
                subtitleOverride = unplayableSub,
            ) {
                if (multiSelect.active) {
                    multiSelect.toggle(entry.song.id)
                } else if (state.playlistSongSort == PlaylistSongSortMode.DEFAULT) {
                    actions.playPlaylistSong(playlist.id, entry.song)
                } else {
                    val idx = sortedSongs.indexOfFirst { it.id == entry.song.id }
                    if (idx >= 0) actions.playPlaylistSongs(playlist.id, sortedSongs, idx)
                }
            }
        }
    }
}

private val playlistTrackSortLabels = mapOf(
    PlaylistSongSortMode.DEFAULT to R.string.ft_song_sort_default,
    PlaylistSongSortMode.TITLE to R.string.ft_song_sort_title,
    PlaylistSongSortMode.ARTIST to R.string.ft_song_sort_artist,
    PlaylistSongSortMode.DURATION to R.string.ft_song_sort_duration,
    PlaylistSongSortMode.REVERSED to R.string.ft_song_sort_reversed,
)

@Composable
private fun PlaylistTrackSortButton(
    selected: PlaylistSongSortMode,
    enabled: Boolean,
    expanded: Boolean,
    onExpand: () -> Unit,
    onDismiss: () -> Unit,
    onSelect: (PlaylistSongSortMode) -> Unit,
) {
    val currentSortLabel = stringResource(playlistTrackSortLabels.getValue(selected))
    Box {
        ActionIcon(
            ClientIcons.Sort,
            stringResource(R.string.ft_sort_label),
            onExpand,
            modifier = Modifier.testTag("playlist_sort_button").semantics { stateDescription = currentSortLabel },
            enabled = enabled,
            selected = selected != PlaylistSongSortMode.DEFAULT,
        )
        DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
            playlistTrackSortLabels.forEach { (mode, labelRes) ->
                DropdownMenuItem(
                    text = { Text(stringResource(labelRes)) },
                    trailingIcon = if (selected == mode) {
                        { Icon(ClientIcons.Check, null, Modifier.size(18.dp)) }
                    } else null,
                    onClick = {
                        onSelect(mode)
                        onDismiss()
                    },
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                        .testTag("playlist_sort_option_${mode.name}")
                        .semantics { this.selected = selected == mode },
                )
            }
        }
    }
}

@Composable
internal fun ListeningDiscoverySection(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    availableWidth: Dp = Dp.Unspecified,
) {
    val notice = state.discoveryNotice.browseNotice()
    if (state.discoverySongs.isEmpty() && !state.discoveryLoading && notice == null) return
    Column(Modifier.fillMaxWidth().testTag("home_discovery")) {
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 16.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.ft_listening_random),
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
            )
            ActionIcon(
                ClientIcons.Refresh,
                stringResource(R.string.ft_random_change_batch),
                actions::refreshDiscovery,
                enabled = !state.discoveryLoading,
                modifier = Modifier.testTag("discovery_refresh"),
            )
        }
        Box(Modifier.fillMaxWidth()) {
            Column(Modifier.fillMaxWidth()) {
                notice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                if (state.discoverySongs.isNotEmpty()) {
                    UnifiedSongSectionList(
                        songs = state.discoverySongs,
                        currentSongId = state.playback.current?.id,
                        playing = state.playback.playing,
                        buffering = state.playback.buffering,
                        loader = loader,
                        limit = 16,
                        tagPrefix = "discovery_song_",
                        availableWidth = availableWidth,
                    ) { _, index -> actions.playSongs(state.discoverySongs, index) }
                }
            }
            if (state.discoveryLoading) {
                LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
            }
        }
    }
}
