package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected as semanticSelected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.compose.ui.util.lerp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.PlayedCollectionType
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.preferredArtistCover
import com.arcinks.flaretune.model.validOpaqueEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    openHistory: () -> Unit,
    openQueue: () -> Unit,
    openAllSongs: () -> Unit,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
) {
    val listeningInteractions = LocalListeningInteractions.current
    val scrollState = rememberScrollState()
    val pullState = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    val homeSongs = state.homeLibrarySongs.ifEmpty { state.songs }
    val homeLoading = state.homeLibraryLoading || (state.loading && homeSongs.isEmpty())
    val catalogNotice = state.notice.browseNotice()
    val hasDiscoverySection = state.discoverySongs.isNotEmpty() || state.discoveryLoading || state.discoveryNotice.browseNotice() != null

    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) scrollState.animateScrollTo(0)
    }

    BoxWithConstraints(Modifier.fillMaxSize().testTag("home_page")) {
        val shelfAvailableWidth = maxWidth
        val continueShelfLayout = remember(shelfAvailableWidth) { resolveContinueListeningShelfLayout(shelfAvailableWidth) }
        val heroCorner = remember(continueShelfLayout.itemWidth) {
            resolveContinueListeningTileMetrics(continueShelfLayout.itemWidth).cornerRadius
        }
        val isCompactPhone = maxWidth < 600.dp
        val cardWidth = ((maxWidth - 48.dp) / 2.15f).coerceIn(148.dp, 208.dp)
        val quickCardWidth = when {
            maxWidth >= 840.dp -> ((maxWidth - 48.dp) * 0.34f).coerceIn(328.dp, 376.dp)
            maxWidth >= 600.dp -> ((maxWidth - 44.dp) * 0.50f).coerceIn(300.dp, 360.dp)
            else -> (maxWidth - 32.dp).coerceAtLeast(292.dp)
        }
        val quickCardHeight = when {
            maxWidth >= 840.dp -> (quickCardWidth * 0.58f).coerceIn(190.dp, 214.dp)
            maxWidth >= 600.dp -> (quickCardWidth * 0.58f).coerceIn(174.dp, 208.dp)
            else -> (quickCardWidth * 0.54f).coerceIn(176.dp, 204.dp)
        }
        val favoritePlaylist = state.playlists.firstOrNull { it.kind == "favorite" }
        val toFavorites = remember(actions, favoritePlaylist) {
            {
                actions.navigate(MainDestination.LIBRARY)
                if (favoritePlaylist != null) {
                    actions.openPlaylist(favoritePlaylist)
                } else {
                    actions.selectTab(LibraryTab.FAVORITES)
                }
            }
        }
        // Keep the mixed shelf stable while live history, favorites and search results change.
        val continueListeningItems = remember(state.navigationIdentity, state.homeListeningSnapshotRevision, state.continueListeningSongs, state.artistLinks) {
            buildContinueListeningCardItems(state)
        }
        val continueArtistCovers = rememberArtistCoversById(state)

        PullToRefreshBox(
            isRefreshing = state.homeRefreshing,
            onRefresh = actions::refreshHome,
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = state.homeRefreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
                )
            },
        ) {
            // Home has a fixed number of sections. Keep their compositions mounted while
            // scrolling vertically, and let each shelf virtualize its horizontal content.
            Column(
                modifier = Modifier.fillMaxSize()
                    .testTag("home_feed")
                    .verticalScroll(scrollState)
                    .padding(bottom = bottomInset),
            ) {
                ShellTopHeaderRow(topInset = topInset, modifier = Modifier.padding(bottom = 2.dp)) {
                    AccountAvatar(state, actions)
                }

                val favoriteCount = state.favoriteSongs.size.takeIf { it > 0 } ?: favoritePlaylist?.songCount ?: 0
                val favoriteSubtitle = if (favoriteCount > 0) {
                    pluralStringResource(R.plurals.ft_track_count, favoriteCount, favoriteCount)
                } else {
                    stringResource(R.string.ft_favorites)
                }
                val libraryCoverPool = remember(state.songs) {
                    state.songs.mapNotNull { it.coverUrl?.trim()?.takeIf(String::isNotEmpty) }
                        .distinct()
                        .take(8)
                }
                val favoriteCovers = remember(
                    state.latestFavoriteCoverUrl,
                    favoritePlaylist?.customCoverUrl,
                    favoritePlaylist?.previewCovers,
                    state.favoriteSongs,
                    libraryCoverPool,
                ) {
                    (listOfNotNull(
                        state.latestFavoriteCoverUrl?.trim()?.takeIf(String::isNotEmpty),
                        favoritePlaylist?.customCoverUrl?.trim()?.takeIf(String::isNotEmpty),
                    ) +
                        favoritePlaylist?.previewCovers.orEmpty().mapNotNull { it.trim().takeIf(String::isNotEmpty) } +
                        state.favoriteSongs.mapNotNull { it.coverUrl?.trim()?.takeIf(String::isNotEmpty) } +
                        libraryCoverPool)
                        .distinct()
                        .take(8)
                }
                val historyCoverSong = state.homeHistoryPreviewSong ?: state.playHistory.firstOrNull()
                val historyCovers = remember(state.navigationIdentity, historyCoverSong, state.homeListeningSnapshotRevision) {
                    (listOfNotNull(historyCoverSong?.coverUrl?.trim()?.takeIf(String::isNotEmpty)) +
                        state.playHistory.mapNotNull { it.coverUrl?.trim()?.takeIf(String::isNotEmpty) })
                        .distinct()
                        .take(4)
                }
                val queueCoverSong = state.playback.current ?: state.playback.queue.firstOrNull()
                val queueCovers = remember(queueCoverSong?.coverUrl, state.playback.queue) {
                    (listOfNotNull(queueCoverSong?.coverUrl?.trim()?.takeIf(String::isNotEmpty)) +
                        state.playback.queue.mapNotNull { it.coverUrl?.trim()?.takeIf(String::isNotEmpty) })
                        .distinct()
                        .take(4)
                }
                val queueSubtitle = state.playback.current?.title
                    ?: if (state.playback.queue.isNotEmpty()) {
                        pluralStringResource(R.plurals.ft_track_count, state.playback.queue.size, state.playback.queue.size)
                    } else {
                        stringResource(R.string.ft_queue_empty)
                    }
                val topPlayed = state.playStats?.songs?.firstOrNull()
                val totalPlays = state.playStats?.totalPlays ?: 0L
                val statsSubtitle = topPlayed?.song?.title ?: if (totalPlays > 0L) {
                    pluralStringResource(R.plurals.ft_listening_play_count, totalPlays.toInt(), totalPlays.toInt())
                } else {
                    stringResource(R.string.ft_listening_empty_stats)
                }
                val statsCovers = remember(topPlayed?.song?.coverUrl, state.playStats) {
                    (listOfNotNull(topPlayed?.song?.coverUrl?.trim()?.takeIf(String::isNotEmpty)) +
                        state.playStats?.songs?.mapNotNull { it.song.coverUrl?.trim()?.takeIf(String::isNotEmpty) }.orEmpty())
                        .distinct()
                        .take(4)
                }

                // Order: 1. Favorites -> 2. Queue -> 3. History -> 4. Stats
                val heroCardSpecs = listOf(
                    HomeHeroCardSpec(
                        key = "card-favorites",
                        tag = "home_favorites",
                        title = stringResource(R.string.ft_liked_songs),
                        subtitle = favoriteSubtitle,
                        icon = ClientIcons.StarFilled,
                        accentColor = Color(0xFFEF3150),
                        coverUrls = favoriteCovers,
                        backdropCoverUrl = favoriteCovers.firstOrNull(),
                        showFavoriteStarCover = true,
                        onClick = toFavorites,
                        quickActionIcon = ClientIcons.Play,
                        quickActionDescription = stringResource(R.string.ft_play_favorites),
                        quickActionTag = "home_favorites_play",
                        onQuickAction = actions::playFavorites,
                        quickActionContainerColor = Color.White,
                        quickActionContentColor = Color(0xFFEF3150),
                    ),
                    HomeHeroCardSpec(
                        key = "card-queue",
                        tag = "home_queue_card",
                        title = stringResource(R.string.ft_queue),
                        subtitle = queueSubtitle,
                        icon = ClientIcons.Queue,
                        accentColor = Color(0xFF14B8A6),
                        coverUrls = queueCovers,
                        backdropCoverUrl = queueCovers.firstOrNull() ?: libraryCoverPool.firstOrNull(),
                        onClick = openQueue,
                    ),
                    HomeHeroCardSpec(
                        key = "card-history",
                        tag = "home_history",
                        title = stringResource(R.string.ft_play_history),
                        subtitle = historyCoverSong?.title ?: stringResource(R.string.ft_continue_listening),
                        icon = ClientIcons.History,
                        accentColor = Color(0xFF38BDF8),
                        coverUrls = historyCovers,
                        backdropCoverUrl = historyCovers.firstOrNull() ?: libraryCoverPool.firstOrNull(),
                        onClick = openHistory,
                    ),
                    HomeHeroCardSpec(
                        key = "card-stats",
                        tag = "home_stats_card",
                        title = stringResource(R.string.ft_listening_statistics),
                        subtitle = statsSubtitle,
                        icon = ClientIcons.Stats,
                        accentColor = Color(0xFFA855F7),
                        coverUrls = statsCovers,
                        backdropCoverUrl = statsCovers.firstOrNull() ?: libraryCoverPool.firstOrNull(),
                        onClick = { listeningInteractions?.statistics?.invoke() },
                    ),
                )

                if (isCompactPhone) {
                    val pagerState = rememberPagerState(pageCount = { heroCardSpecs.size })
                    Column(Modifier.fillMaxWidth()) {
                        HorizontalPager(
                            state = pagerState,
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            pageSpacing = 12.dp,
                            key = { heroCardSpecs[it].key },
                            modifier = Modifier.fillMaxWidth().testTag("home_featured_cards"),
                        ) { page ->
                            val spec = heroCardSpecs[page]
                            FeaturedHeroCard(
                                spec = spec,
                                loader = loader,
                                width = quickCardWidth,
                                height = quickCardHeight,
                                cornerSize = heroCorner,
                                modifier = Modifier.testTag(spec.tag),
                            )
                        }
                        HomeFeaturedPagerDots(
                            pagerState = pagerState,
                            pageCount = heroCardSpecs.size,
                            onSelectPage = { target -> scope.launch { pagerState.animateScrollToPage(target) } },
                        )
                    }
                } else {
                    LazyRow(
                        Modifier.fillMaxWidth().testTag("home_featured_cards"),
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(heroCardSpecs, key = { it.key }) { spec ->
                            FeaturedHeroCard(
                                spec = spec,
                                loader = loader,
                                width = quickCardWidth,
                                height = quickCardHeight,
                                cornerSize = heroCorner,
                                modifier = Modifier.testTag(spec.tag),
                            )
                        }
                    }
                }

                catalogNotice?.let { notice ->
                    InlineNotice(notice, actions::refresh)
                }
                state.homeRefreshNotice.browseNotice()?.let { notice ->
                    InlineNotice(notice, actions::refreshHome, tag = "home_refresh_retry")
                }
                if (continueListeningItems.isNotEmpty()) {
                    ShelfHeading(stringResource(R.string.ft_continue_listening))
                    ContinueListeningMixedShelf(
                        items = continueListeningItems,
                        artistCovers = continueArtistCovers,
                        currentSongId = state.playback.current?.id,
                        loader = loader,
                        layout = continueShelfLayout,
                        onPlaySong = { indexInContinue ->
                            actions.playSongs(state.continueListeningSongs, indexInContinue)
                        },
                        onOpenPlaylist = actions::openPlaylist,
                        onOpenArtist = actions::openArtist,
                        onOpenAlbum = actions::openAlbum,
                    )
                }
                if (hasDiscoverySection) {
                    ListeningDiscoverySection(state, actions, loader, availableWidth = shelfAvailableWidth)
                }
                if (homeSongs.isNotEmpty() || homeLoading) {
                    ShelfHeading(
                        title = stringResource(R.string.ft_from_your_library),
                        showAll = openAllSongs,
                        actionTag = "home_all_songs",
                        playAll = if (homeSongs.isNotEmpty()) {{ actions.playSongs(homeSongs, 0) }} else null,
                        playAllTag = "home_library_play_all",
                    )
                    Crossfade(
                        targetState = homeLoading && homeSongs.isEmpty(),
                        animationSpec = FlareMotion.standardTween(),
                        label = "home_songs_skeleton_crossfade",
                    ) { loadingEmpty ->
                        when {
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SONG_ROWS)
                            homeSongs.isEmpty() -> EmptyContent(
                                message = stringResource(R.string.ft_empty_catalog),
                                retry = null,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                            )
                            else -> UnifiedSongSectionList(
                                songs = homeSongs,
                                currentSongId = state.playback.current?.id,
                                playing = state.playback.playing,
                                buffering = state.playback.buffering,
                                loader = loader,
                                limit = 16,
                                tagPrefix = "home_song_",
                                availableWidth = shelfAvailableWidth,
                            ) { song, _ ->
                                actions.playSingleAsNext(song)
                            }
                        }
                    }
                }
                if (!homeLoading && !state.discoveryLoading && state.continueListeningSongs.isEmpty() &&
                    state.discoverySongs.isEmpty() && homeSongs.isEmpty()
                ) {
                    EmptyContent(
                        message = stringResource(if (catalogNotice != null) R.string.ft_unavailable else R.string.ft_empty_catalog),
                        retry = if (catalogNotice != null) actions::refresh else null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
                    )
                }
            }
        }
    }
}

@Composable
internal fun DiscoverScreen(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    openAllSongs: () -> Unit,
    openAllAlbums: () -> Unit,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
) {
    val listeningInteractions = LocalListeningInteractions.current
    val listState = rememberLazyListState()
    val songNotice = state.notice.browseNotice()
    val artistNotice = state.artistsNotice.browseNotice()
    val albumNotice = state.albumsNotice.browseNotice()
    val hasFailure = songNotice != null || artistNotice != null || albumNotice != null
    LaunchedEffect(scrollToTopNonce) {
        if (scrollToTopNonce > 0) {
            if (listState.firstVisibleItemIndex > 4) {
                listState.scrollToItem(3)
            }
            listState.animateScrollToItem(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("discover_page")) {
        val discoverAvailableWidth = maxWidth
        val cardWidth = ((maxWidth - 48.dp) / 2.15f).coerceIn(148.dp, 208.dp)

        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize().testTag("discover_feed"),
            contentPadding = PaddingValues(bottom = bottomInset),
        ) {
            item(key = "discover-header") {
                ShellTopHeaderRow(topInset = topInset, modifier = Modifier.padding(bottom = 2.dp)) {
                    LanguageFilterRow(
                        selected = state.discoverLanguage,
                        tagPrefix = "discover_lang",
                        counts = state.languageCounts,
                        onSelect = actions::selectDiscoverLanguage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        primaryHighlight = true,
                        showCounts = false,
                    )
                }
            }
            songNotice?.let { notice ->
                item(key = "discover-song-notice") { InlineNotice(notice, actions::refresh) }
            }
            artistNotice?.let { notice ->
                item(key = "discover-artist-notice") { InlineNotice(notice, actions::refresh) }
            }
            albumNotice?.let { notice ->
                item(key = "discover-album-notice") { InlineNotice(notice, actions::refresh) }
            }
            if (state.artists.isNotEmpty() || state.artistsLoading) {
                item(key = "discover-artists-title") {
                    ShelfHeading(
                        stringResource(R.string.ft_listening_artists),
                        showAll = listeningInteractions?.artists,
                        actionTag = "discover_all_artists",
                    )
                }
                item(key = "discover-artists-shelf") {
                    Crossfade(
                        targetState = state.artistsLoading && state.artists.isEmpty(),
                        animationSpec = FlareMotion.standardTween(),
                        label = "discover_artists_skeleton_crossfade",
                    ) { loadingEmpty ->
                        when {
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.ARTIST_CIRCLES)
                            state.artists.isNotEmpty() -> LazyRow(
                                Modifier.fillMaxWidth().testTag("discover_artist_shelf"),
                                contentPadding = PaddingValues(horizontal = 12.dp),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                items(state.artists.take(12), key = { it.id ?: ("local:" + it.name) }) { artist ->
                                    ListeningArtistCard(artist, loader, Modifier.width(128.dp)) { actions.openArtist(artist) }
                                }
                            }
                        }
                    }
                }
            }
            if (state.albums.isNotEmpty() || state.albumsLoading) {
                item(key = "discover-albums-title") {
                    ShelfHeading(
                        stringResource(R.string.ft_your_albums),
                        showAll = openAllAlbums,
                        actionTag = "discover_all_albums",
                    )
                }
                item(key = "discover-albums-shelf") {
                    Crossfade(
                        targetState = state.albumsLoading && state.albums.isEmpty(),
                        animationSpec = FlareMotion.standardTween(),
                        label = "discover_albums_skeleton_crossfade",
                    ) { loadingEmpty ->
                        when {
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SQUARE_CARDS)
                            state.albums.isNotEmpty() -> LazyRow(
                                Modifier.fillMaxWidth().testTag("discover_album_shelf"),
                                contentPadding = PaddingValues(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                items(state.albums.take(12), key = { it.id }) { album ->
                                    AlbumCard(album, loader, Modifier.width(cardWidth).testTag("album_" + album.id)) { actions.openAlbum(album) }
                                }
                            }
                        }
                    }
                }
            }
            if (state.songs.isNotEmpty() || state.loading) {
                item(key = "discover-songs-title") {
                    ShelfHeading(
                        stringResource(R.string.ft_from_your_library),
                        showAll = openAllSongs,
                        actionTag = "discover_all_songs",
                    )
                }
                item(key = "discover-songs-shelf") {
                    Crossfade(
                        targetState = state.loading && state.songs.isEmpty(),
                        animationSpec = FlareMotion.standardTween(),
                        label = "discover_songs_skeleton_crossfade",
                    ) { loadingEmpty ->
                        when {
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SONG_ROWS)
                            state.songs.isNotEmpty() -> UnifiedSongSectionList(
                                songs = state.songs,
                                currentSongId = state.playback.current?.id,
                                playing = state.playback.playing,
                                buffering = state.playback.buffering,
                                loader = loader,
                                limit = 16,
                                tagPrefix = "discover_song_",
                                availableWidth = discoverAvailableWidth,
                            ) { _, index -> actions.playSongs(state.songs, index) }
                        }
                    }
                }
            }
            if (!state.loading && !state.albumsLoading && !state.artistsLoading &&
                state.artists.isEmpty() && state.albums.isEmpty() && state.songs.isEmpty()
            ) {
                item(key = "discover-empty") {
                    EmptyContent(
                        message = stringResource(if (hasFailure) R.string.ft_unavailable else R.string.ft_empty_catalog),
                        retry = if (hasFailure) actions::refresh else null,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 200.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanguageFilterRow(
    selected: String,
    tagPrefix: String,
    onSelect: (String) -> Unit,
    counts: Map<String, Int> = emptyMap(),
    modifier: Modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    primaryHighlight: Boolean = false,
    showCounts: Boolean = true,
    wrap: Boolean = false,
) {
    val allLabel = stringResource(R.string.ft_all)
    val zhLabel = stringResource(R.string.ft_lang_zh)
    val enLabel = stringResource(R.string.ft_lang_en)
    val jaLabel = stringResource(R.string.ft_lang_ja)
    val koLabel = stringResource(R.string.ft_lang_ko)
    val instrumentalLabel = stringResource(R.string.ft_lang_instrumental)
    val otherLabel = stringResource(R.string.ft_lang_other)
    val categories = buildList {
        add("all" to allLabel)
        add("zh" to zhLabel)
        add("en" to enLabel)
        add("ja" to jaLabel)
        if ((counts["ko"] ?: 0) > 0 || selected == "ko") add("ko" to koLabel)
        add("instrumental" to instrumentalLabel)
        if ((counts["other"] ?: 0) > 0 || selected == "other") add("other" to otherLabel)
    }
    @Composable
    fun CategoryPillItem(key: String, baseLabel: String) {
        val count = if (showCounts) {
            when {
                counts.isEmpty() -> null
                key == "all" -> counts["all"] ?: counts.values.sum().takeIf { it > 0 }
                else -> counts[key]
            }
        } else {
            null
        }
        val label = if (count != null && count > 0) {
            stringResource(R.string.ft_lang_count_label, baseLabel, count)
        } else {
            baseLabel
        }
        CompactCategoryPill(
            label = label,
            selected = selected == key,
            primaryHighlight = primaryHighlight,
            modifier = Modifier.testTag("${tagPrefix}_$key"),
            onClick = { onSelect(key) },
        )
    }
    if (wrap) {
        FlowRow(
            modifier.padding(contentPadding),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            categories.forEach { (key, baseLabel) ->
                key("${tagPrefix}_$key") {
                    CategoryPillItem(key, baseLabel)
                }
            }
        }
    } else {
        LazyRow(
            modifier,
            contentPadding = contentPadding,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(categories, key = { "${tagPrefix}_${it.first}" }) { (key, baseLabel) ->
                CategoryPillItem(key, baseLabel)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HomeAllSongsScreen(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
) {
    val multiSelect = rememberSongMultiSelectState()
    LaunchedEffect(state.songs) { multiSelect.prune(state.songs.map { it.id }.toSet()) }
    BackHandler(enabled = LocalSecondaryPageActive.current && multiSelect.active) { multiSelect.exit() }
    BindBatchSongActions(
        ownerKey = "all_songs",
        visible = multiSelect.active,
        selectedSongs = multiSelect.selectedSongs(state.songs),
        state = state,
        actions = actions,
        removeMode = BatchRemoveMode.NONE,
        onExitMultiSelect = multiSelect::exit,
    )

    BoxWithConstraints(Modifier.fillMaxSize().padding(top = topInset).testTag("home_all_songs_page")) {
        val splitPane = maxWidth >= 840.dp
        val mediumWide = maxWidth >= 600.dp
        Column(Modifier.fillMaxSize()) {
            AnimatedContent(
                targetState = multiSelect.active,
                transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                label = "all_songs_topbar",
            ) { inMultiSelect ->
                if (inMultiSelect) {
                    MultiSelectTopBar(
                        selectedCount = multiSelect.selectedIds.size,
                        allSelected = multiSelect.allSelected(state.songs.map { it.id }),
                        tagPrefix = "all_songs",
                        onSelectAllToggle = { multiSelect.toggleSelectAll(state.songs.map { it.id }) },
                        onExit = multiSelect::exit,
                    )
                } else {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 58.dp).padding(horizontal = 8.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), onBack)
                        Text(stringResource(R.string.ft_all_songs), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (!splitPane && state.songs.isNotEmpty()) {
                            TextButton(
                                onClick = { multiSelect.enter() },
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("all_songs_multiselect"),
                            ) {
                                Text(stringResource(R.string.ft_multiselect))
                            }
                            TextButton(
                                onClick = { actions.playSongs(state.songs, 0) },
                                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("all_songs_play_all"),
                            ) {
                                Text(stringResource(R.string.ft_play_all))
                            }
                        }
                    }
                }
            }
            if (splitPane) {
                HorizontalDivider(
                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    thickness = 0.8.dp,
                )
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier.width(308.dp)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 12.dp, bottom = bottomInset + 16.dp)
                            .testTag("all_songs_split_left"),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (state.songs.isNotEmpty()) {
                            FlowRow(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = { actions.playSongs(state.songs, 0) },
                                    shape = CircleShape,
                                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("all_songs_play_all"),
                                ) {
                                    Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(stringResource(R.string.ft_play_all))
                                }
                                if (!multiSelect.active) {
                                    OutlinedButton(
                                        onClick = { multiSelect.enter() },
                                        shape = CircleShape,
                                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("all_songs_multiselect"),
                                    ) {
                                        Text(stringResource(R.string.ft_multiselect))
                                    }
                                }
                            }
                        }
                        LanguageFilterRow(
                            selected = state.songLanguage,
                            tagPrefix = "all_songs_lang",
                            onSelect = actions::selectSongLanguage,
                            counts = state.languageCounts,
                            modifier = Modifier.fillMaxWidth(),
                            wrap = true,
                        )
                        ListeningSongSortRow(state, actions, wrap = true)
                        state.notice.browseNotice()?.let { InlineNotice(it, actions::refresh, "list_retry") }
                    }
                    VerticalDivider(
                        modifier = Modifier.fillMaxHeight(),
                        thickness = 0.8.dp,
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
                    )
                    SongFeed(
                        state = state,
                        actions = actions,
                        loader = loader,
                        bottomInset = bottomInset,
                        modifier = Modifier.weight(1f).fillMaxHeight(),
                        selectionActive = multiSelect.active,
                        selectedIds = multiSelect.selectedIds,
                        onLongSelect = { multiSelect.enter(it.id) },
                        onToggleSelect = { multiSelect.toggle(it.id) },
                        listMaxWidth = 720.dp,
                    )
                }
            } else {
                LanguageFilterRow(
                    selected = state.songLanguage,
                    tagPrefix = "all_songs_lang",
                    onSelect = actions::selectSongLanguage,
                    counts = state.languageCounts,
                )
                ListeningSongSortRow(state, actions)
                state.notice.browseNotice()?.let { InlineNotice(it, actions::refresh, "list_retry") }
                SongFeed(
                    state = state,
                    actions = actions,
                    loader = loader,
                    bottomInset = bottomInset,
                    modifier = Modifier.weight(1f),
                    selectionActive = multiSelect.active,
                    selectedIds = multiSelect.selectedIds,
                    onLongSelect = { multiSelect.enter(it.id) },
                    onToggleSelect = { multiSelect.toggle(it.id) },
                    listMaxWidth = if (mediumWide) 680.dp else Dp.Unspecified,
                )
            }
        }
    }
}

@Composable
internal fun HomeAllAlbumsScreen(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxSize().padding(top = topInset).testTag("home_all_albums_page")) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ActionIcon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back), onBack)
            Text(
                stringResource(R.string.ft_your_albums),
                Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        LanguageFilterRow(
            selected = state.albumLanguage,
            tagPrefix = "all_albums_lang",
            onSelect = actions::selectAlbumLanguage,
            counts = state.languageCounts,
        )
        AlbumGrid(state = state, actions = actions, loader = loader, bottomInset = bottomInset, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun CompactCategoryPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    primaryHighlight: Boolean = false,
    onClick: () -> Unit,
) {
    val activeBg = if (primaryHighlight) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    val activeFg = if (primaryHighlight) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.surface
    val bgState = animateColorAsState(
        targetValue = if (selected) activeBg else MaterialTheme.colorScheme.surfaceVariant,
        animationSpec = tween(180),
        label = "pill_bg",
    )
    val fgState = animateColorAsState(
        targetValue = if (selected) activeFg else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(180),
        label = "pill_fg",
    )
    val baseLabelStyle = MaterialTheme.typography.labelMedium
    val labelStyle = remember(baseLabelStyle) {
        baseLabelStyle.copy(fontWeight = FontWeight.SemiBold)
    }
    val pillInteraction = remember { MutableInteractionSource() }
    Box(
        modifier
            .heightIn(min = 48.dp)
            .flarePressScale(pressedScale = 0.95f, hapticOnTap = true, interactionSource = pillInteraction)
            .clip(CircleShape)
            .semantics { semanticSelected = selected }
            .clickable(
                interactionSource = pillInteraction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.heightIn(min = 32.dp)
                .clip(CircleShape)
                .drawBehind { drawRect(bgState.value) }
                .padding(horizontal = 14.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            BasicText(
                text = label,
                style = labelStyle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = ColorProducer { fgState.value },
            )
        }
    }
}

private data class HomeHeroCardSpec(
    val key: String,
    val tag: String,
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accentColor: Color,
    val coverUrls: List<String>,
    val backdropCoverUrl: String? = null,
    val showFavoriteStarCover: Boolean = false,
    val onClick: () -> Unit,
    val quickActionIcon: ImageVector? = null,
    val quickActionDescription: String? = null,
    val quickActionTag: String? = null,
    val onQuickAction: (() -> Unit)? = null,
    val quickActionContainerColor: Color? = null,
    val quickActionContentColor: Color? = null,
)

internal fun resolvePagerIndicatorDotFraction(
    pageCount: Int,
    currentPage: Int,
    currentPageOffsetFraction: Float,
    index: Int,
): Float {
    if (pageCount <= 0) return 0f
    val fractionalPage = (currentPage + currentPageOffsetFraction)
        .coerceIn(0f, (pageCount - 1).coerceAtLeast(0).toFloat())
    return (1f - abs(fractionalPage - index)).coerceIn(0f, 1f)
}

@Composable
private fun HomeFeaturedPagerDots(
    pagerState: PagerState,
    pageCount: Int,
    onSelectPage: (Int) -> Unit,
) = PagerIndicatorDots(
    pagerState = pagerState,
    pageCount = pageCount,
    onSelectPage = onSelectPage,
    containerTag = "home_featured_dots",
    dotTagPrefix = "home_featured_dot_",
    topPadding = 2.dp,
)

@Composable
private fun PagerIndicatorDots(
    pagerState: PagerState,
    pageCount: Int,
    onSelectPage: (Int) -> Unit,
    containerTag: String,
    dotTagPrefix: String,
    topPadding: Dp = 0.dp,
) {
    val activeColor = MaterialTheme.colorScheme.primary
    val inactiveColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.28f)
    val currentPage = pagerState.currentPage
    val pageOffsetFraction = pagerState.currentPageOffsetFraction
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = topPadding)
            .testTag(containerTag),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(pageCount) { index ->
            val weight = resolvePagerIndicatorDotFraction(
                pageCount = pageCount,
                currentPage = currentPage,
                currentPageOffsetFraction = pageOffsetFraction,
                index = index,
            )
            val dotWidth = lerp(6.dp, 20.dp, weight)
            val dotColor = lerp(inactiveColor, activeColor, weight)
            Box(
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                    ) { onSelectPage(index) }
                    .semantics { semanticSelected = currentPage == index }
                    .padding(horizontal = 3.dp, vertical = 10.dp)
                    .testTag("$dotTagPrefix$index"),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .height(6.dp)
                        .width(dotWidth)
                        .clip(CircleShape)
                        .background(dotColor),
                )
            }
        }
    }
}

/**
 * Editorial featured card for the Home top shelf with layered cover backdrop,
 * 3D fanned artwork stack, directional cinema scrim, and crisp typography.
 */
@Composable
private fun FeaturedHeroCard(
    spec: HomeHeroCardSpec,
    loader: ImageLoader?,
    width: Dp,
    height: Dp,
    cornerSize: Dp,
    modifier: Modifier = Modifier,
) {
    val largeCard = width >= 272.dp
    val innerPad = if (largeCard) 16.dp else 14.dp
    val actionBtnSize = 48.dp
    val shape = RoundedCornerShape(cornerSize)
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        modifier
            .width(width)
            .height(height)
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .shadow(6.dp, shape, ambientColor = Color.Black.copy(alpha = 0.20f), spotColor = Color.Black.copy(alpha = 0.20f))
            .clip(shape)
            .background(Color(0xFF0B1016))
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = spec.onClick,
            ),
    ) {
        // Layer A: Deep editorial base + subtle upper-right radial accent glow
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val baseBrush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF121820), Color(0xFF0B1016)),
                    )
                    val glowBrush = Brush.radialGradient(
                        colors = listOf(spec.accentColor.copy(alpha = 0.32f), Color.Transparent),
                        center = Offset(size.width * 0.78f, size.height * 0.22f),
                        radius = size.maxDimension.coerceAtLeast(1f) * 0.85f,
                    )
                    onDrawBehind {
                        drawRect(brush = baseBrush)
                        drawRect(brush = glowBrush)
                    }
                },
        )

        // Layer B: Pre-blurred 64x64 ambient cover backdrop (scaled softly instead of live GPU blur)
        if (loader != null && !spec.backdropCoverUrl.isNullOrBlank()) {
            PreblurredCoverBackdrop(
                coverUrl = spec.backdropCoverUrl,
                imageLoader = loader,
                alpha = 0.50f,
                targetSize = 64,
                radius = 12,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = 1.35f
                        scaleY = 1.35f
                    },
            )
        }

        // Layer C: Card-specific artwork stage
        if (spec.showFavoriteStarCover) {
            if (spec.coverUrls.size >= 3) {
                HeroCardPhotoWallBackdrop(
                    coverUrls = spec.coverUrls,
                    loader = loader,
                    modifier = Modifier.fillMaxSize(),
                )
            }
            HeroCardFavoritesStack(
                coverUrls = spec.coverUrls,
                loader = loader,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 18.dp, end = 18.dp),
            )
        } else if (spec.coverUrls.isNotEmpty()) {
            HeroCardFanoutArtworkStack(
                coverUrls = spec.coverUrls,
                loader = loader,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 16.dp),
            )
        } else {
            HeroCardEmptyEmblem(
                icon = spec.icon,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 16.dp, end = 20.dp),
            )
        }

        // Layer D: Directional dark editorial scrim for foreground typography contrast
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val horizScrim = Brush.horizontalGradient(
                        0f to Color(0xFF090E14).copy(alpha = 0.86f),
                        0.52f to Color(0xFF090E14).copy(alpha = 0.46f),
                        0.88f to Color.Transparent,
                    )
                    val vertScrim = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.35f to Color(0xFF080D13).copy(alpha = 0.28f),
                        0.68f to Color(0xFF080D13).copy(alpha = 0.76f),
                        1f to Color(0xFF080D13).copy(alpha = 0.95f),
                    )
                    onDrawBehind {
                        drawRect(brush = horizScrim)
                        drawRect(brush = vertScrim)
                    }
                },
        )

        // Outer glass highlight border
        Box(
            Modifier
                .fillMaxSize()
                .border(1.dp, Color.White.copy(alpha = 0.14f), shape),
        )

        Icon(
            spec.icon,
            contentDescription = null,
            modifier = Modifier.align(Alignment.TopStart).padding(innerPad).size(26.dp),
            tint = Color.White,
        )

        // Bottom title/subtitle + action/chevron anchor
        Row(
            Modifier
                .fillMaxWidth()
                .align(Alignment.BottomStart)
                .padding(start = innerPad, end = innerPad, bottom = innerPad),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    spec.title,
                    style = MaterialTheme.typography.titleLarge.copy(
                        fontSize = if (largeCard) 22.sp else 20.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = Color.White,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    spec.subtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = if (largeCard) 14.sp else 13.sp),
                    color = Color.White.copy(alpha = 0.84f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
            if (spec.quickActionIcon != null && spec.onQuickAction != null) {
                FilledIconButton(
                    onClick = spec.onQuickAction,
                    shape = CircleShape,
                    colors = IconButtonDefaults.filledIconButtonColors(
                        containerColor = spec.quickActionContainerColor ?: Color.White,
                        contentColor = spec.quickActionContentColor ?: spec.accentColor,
                    ),
                    modifier = Modifier
                        .size(actionBtnSize)
                        .then(if (spec.quickActionTag != null) Modifier.testTag(spec.quickActionTag) else Modifier)
                        .semantics { if (spec.quickActionDescription != null) contentDescription = spec.quickActionDescription },
                ) {
                    Icon(spec.quickActionIcon, null, Modifier.size(if (largeCard) 22.dp else 20.dp))
                }
            } else {
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.16f))
                        .border(0.7.dp, Color.White.copy(alpha = 0.24f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ClientIcons.ChevronRight, null, Modifier.size(18.dp), tint = Color.White)
                }
            }
        }
    }
}

@Composable
private fun HeroCardPhotoWallBackdrop(
    coverUrls: List<String>,
    loader: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    if (coverUrls.isEmpty()) return
    val tileShape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .graphicsLayer {
                rotationZ = -7f
                scaleX = 1.12f
                scaleY = 1.12f
                alpha = 0.42f
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier.wrapContentWidth(unbounded = true),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            repeat(2) { rowIdx ->
                val rowOffset = if (rowIdx == 0) 0 else coverUrls.size / 2
                Row(
                    modifier = Modifier
                        .offset(x = if (rowIdx == 1) (-26).dp else 0.dp)
                        .wrapContentWidth(unbounded = true),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    repeat(6) { colIdx ->
                        val url = coverUrls[(rowOffset + colIdx) % coverUrls.size]
                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(tileShape)
                                .background(Color(0xFF1E2631)),
                        ) {
                            if (loader != null) {
                                SessionArtwork(
                                    model = buildCoverImageRequest(LocalContext.current, url, ThumbArtworkPx, loader),
                                    imageLoader = loader,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HeroCardCoverTile(
    url: String,
    loader: ImageLoader?,
    tileSize: Dp,
    cornerRadius: Dp,
    topOffset: Dp,
    endOffset: Dp,
    scale: Float,
    rotationDegrees: Float,
    tileAlpha: Float,
    borderAlpha: Float,
    shadowElevation: Dp,
    shadowAlpha: Float,
) {
    val tileShape = RoundedCornerShape(cornerRadius)
    Box(
        Modifier
            .padding(top = topOffset, end = endOffset)
            .size(tileSize)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                rotationZ = rotationDegrees
                alpha = tileAlpha
            }
            .shadow(
                shadowElevation,
                tileShape,
                ambientColor = Color.Black.copy(alpha = shadowAlpha),
                spotColor = Color.Black.copy(alpha = shadowAlpha),
            )
            .clip(tileShape)
            .background(Color(0xFF1F2A36))
            .border(1.dp, Color.White.copy(alpha = borderAlpha), tileShape),
    ) {
        val coverReq = rememberCoverImageRequest(url, loader, tileSize)
        if (loader != null && coverReq != null) {
            SessionArtwork(
                model = coverReq,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

@Composable
private fun HeroCardFavoritesStack(
    coverUrls: List<String>,
    loader: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    val frontShape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier.size(width = 152.dp, height = 104.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        coverUrls.getOrNull(1)?.let { backUrl ->
            HeroCardCoverTile(
                url = backUrl,
                loader = loader,
                tileSize = 88.dp,
                cornerRadius = 18.dp,
                topOffset = 12.dp,
                endOffset = 52.dp,
                scale = 0.82f,
                rotationDegrees = -14f,
                tileAlpha = 0.72f,
                borderAlpha = 0.22f,
                shadowElevation = 10.dp,
                shadowAlpha = 0.36f,
            )
        }
        coverUrls.getOrNull(0)?.let { midUrl ->
            HeroCardCoverTile(
                url = midUrl,
                loader = loader,
                tileSize = 88.dp,
                cornerRadius = 18.dp,
                topOffset = 6.dp,
                endOffset = 26.dp,
                scale = 0.90f,
                rotationDegrees = -6f,
                tileAlpha = 0.88f,
                borderAlpha = 0.26f,
                shadowElevation = 12.dp,
                shadowAlpha = 0.38f,
            )
        }

        Box(
            Modifier
                .size(88.dp)
                .graphicsLayer { rotationZ = 4f }
                .shadow(14.dp, frontShape, ambientColor = Color.Black.copy(alpha = 0.42f), spotColor = Color.Black.copy(alpha = 0.42f))
                .clip(frontShape)
                .border(1.dp, Color.White.copy(alpha = 0.30f), frontShape),
        ) {
            FavoriteHeartCover(modifier = Modifier.fillMaxSize())
        }
    }
}

@Composable
private fun HeroCardFanoutArtworkStack(
    coverUrls: List<String>,
    loader: ImageLoader?,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(width = 186.dp, height = 116.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        coverUrls.getOrNull(2)?.let { backUrl ->
            HeroCardCoverTile(
                url = backUrl,
                loader = loader,
                tileSize = 96.dp,
                cornerRadius = 18.dp,
                topOffset = 14.dp,
                endOffset = 68.dp,
                scale = 0.80f,
                rotationDegrees = -18f,
                tileAlpha = 0.58f,
                borderAlpha = 0.22f,
                shadowElevation = 14.dp,
                shadowAlpha = 0.40f,
            )
        }
        coverUrls.getOrNull(1)?.let { midUrl ->
            HeroCardCoverTile(
                url = midUrl,
                loader = loader,
                tileSize = 96.dp,
                cornerRadius = 18.dp,
                topOffset = 8.dp,
                endOffset = 36.dp,
                scale = 0.90f,
                rotationDegrees = -8f,
                tileAlpha = 0.82f,
                borderAlpha = 0.22f,
                shadowElevation = 14.dp,
                shadowAlpha = 0.42f,
            )
        }
        coverUrls.getOrNull(0)?.let { frontUrl ->
            HeroCardCoverTile(
                url = frontUrl,
                loader = loader,
                tileSize = 96.dp,
                cornerRadius = 18.dp,
                topOffset = 2.dp,
                endOffset = 6.dp,
                scale = 1.0f,
                rotationDegrees = 5f,
                tileAlpha = 1.0f,
                borderAlpha = 0.22f,
                shadowElevation = 14.dp,
                shadowAlpha = 0.48f,
            )
        }
    }
}

@Composable
private fun HeroCardEmptyEmblem(
    icon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(104.dp)
            .clip(CircleShape)
            .background(Color.White.copy(alpha = 0.04f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(76.dp)
                .clip(CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .border(1.dp, Color.White.copy(alpha = 0.08f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier
                        .size(24.dp)
                        .graphicsLayer { rotationZ = -10f },
                    tint = Color.White.copy(alpha = 0.62f),
                )
            }
        }
    }
}

private sealed interface ContinueListeningCardItem {
    val testTag: String

    data class SongCard(val song: Song, val indexInContinue: Int) : ContinueListeningCardItem {
        override val testTag: String = "home_continue_song_${song.id}"
    }

    data class PlaylistCard(val playlist: PlaylistSummary) : ContinueListeningCardItem {
        override val testTag: String = "home_continue_playlist_${playlist.id}"
    }

    data class ArtistCard(val artist: Artist) : ContinueListeningCardItem {
        override val testTag: String = "home_continue_artist_${artist.id}"
    }

    data class AlbumCard(val album: Album) : ContinueListeningCardItem {
        override val testTag: String = "home_continue_album_${album.id}"
    }
}

private fun buildContinueListeningCardItems(state: ClientUiState): List<ContinueListeningCardItem> {
    if (state.continueListeningSongs.isEmpty()) return emptyList()

    val songs = state.continueListeningSongs.mapIndexed { index, song ->
        ContinueListeningCardItem.SongCard(song, indexInContinue = index)
    }

    val playlists = state.playlists
        .filter { it.kind != "favorite" && it.songCount > 0 }
        .sortedByDescending { it.updatedAt.coerceAtLeast(it.createdAt) }
        .distinctBy { it.id }
        .take(5)
        .map { ContinueListeningCardItem.PlaylistCard(it) }

    val relatedTracks = state.continueListeningSongs + state.playHistory + state.favoriteSongs +
        state.playStats?.songs.orEmpty().map { it.song }
    val artistsById = state.artists.associateBy { it.id }
    val coversByArtistId = relatedTracks.flatMap { song ->
        val cover = song.coverUrl?.takeIf(String::isNotBlank) ?: return@flatMap emptyList()
        (song.artists.mapNotNull { it.id } + listOfNotNull(song.artistId)).map { it to cover }
    }.distinctBy { it.first }.toMap()
    val artistGroups = mutableMapOf<String, Int>()
    val artists = mutableListOf<ContinueListeningCardItem.ArtistCard>()
    fun addArtistCandidate(artist: Artist) {
        val id = artist.id?.takeIf { it.length <= 256 && validOpaqueEntityId(it) } ?: return
        if (artist.name.isBlank()) return
        val resolved = artistsById[id] ?: artist
        val groupId = state.artistLinks[id] ?: id
        val cover = resolved.preferredArtistCover() ?: artist.preferredArtistCover() ?: coversByArtistId[id]
        val existingIndex = artistGroups[groupId]
        if (existingIndex != null) {
            val existing = artists[existingIndex].artist
            if (existing.preferredArtistCover() == null && cover != null) {
                artists[existingIndex] = ContinueListeningCardItem.ArtistCard(existing.copy(coverUrl = cover))
            }
            return
        }
        if (artists.size >= 4) return
        artistGroups[groupId] = artists.size
        artists += ContinueListeningCardItem.ArtistCard(resolved.copy(
            coverUrl = cover,
            source = resolved.source ?: artist.source,
        ))
    }

    state.visitedArtists.forEach { entry -> addArtistCandidate(entry.toArtist().copy(source = entry.source)) }
    state.recentSearches.filter { it.type == "artist" && it.id != it.name }.forEach { entity ->
        addArtistCandidate(Artist(name = entity.name, id = entity.id, source = entity.relations.source))
    }
    relatedTracks.forEach { song ->
        val primary = song.artists.firstOrNull { it.id != null && it.name.isNotBlank() }
        addArtistCandidate(Artist(name = primary?.name ?: song.artist, id = primary?.id ?: song.artistId, source = song.source))
    }
    state.artists.forEach(::addArtistCandidate)

    val albumsById = (state.albums + state.searchAlbums + state.artistAlbums).associateBy { it.id }
    val seenAlbums = HashSet<String>()
    val albums = mutableListOf<ContinueListeningCardItem.AlbumCard>()
    fun addAlbumCandidate(album: Album) {
        if (albums.size >= 4 || album.title.isBlank() || !validOpaqueEntityId(album.id) || !seenAlbums.add(album.id)) return
        val resolved = albumsById[album.id] ?: album
        albums += ContinueListeningCardItem.AlbumCard(resolved.copy(
            coverUrl = resolved.coverUrl?.takeIf(String::isNotBlank) ?: album.coverUrl,
            source = resolved.source ?: album.source,
        ))
    }
    state.playedCollections.filter { it.type == PlayedCollectionType.ALBUM }.forEach { collection ->
        addAlbumCandidate(Album(collection.id, collection.title, collection.subtitle, collection.coverUrl,
            trackCount = collection.trackCount, source = collection.source))
    }
    relatedTracks.forEach { song ->
        song.albumId?.let { id ->
            addAlbumCandidate(Album(id, song.album, song.artist, song.coverUrl, knownTrackCount = null,
                source = song.source, artistId = song.artistId))
        }
    }

    val result = mutableListOf<ContinueListeningCardItem>()
    var songCursor = 0
    var playlistCursor = 0
    var artistCursor = 0
    var albumCursor = 0

    // Interleave collections and artists among songs, capping at 27 items (3 pages of 3x3 on phone).
    while (result.size < 27 && (songCursor < songs.size || playlistCursor < playlists.size ||
            artistCursor < artists.size || albumCursor < albums.size)) {
        repeat(2) {
            if (result.size < 27 && songCursor < songs.size) result += songs[songCursor++]
        }
        if (result.size < 27 && playlistCursor < playlists.size) result += playlists[playlistCursor++]
        if (result.size < 27 && songCursor < songs.size) result += songs[songCursor++]
        if (result.size < 27 && artistCursor < artists.size) result += artists[artistCursor++]
        if (result.size < 27 && albumCursor < albums.size) result += albums[albumCursor++]
    }
    return result
}

@OptIn(ExperimentalFoundationApi::class)
private data class ContinueListeningShelfLayout(
    val columns: Int,
    val rows: Int,
    val pageMargin: Dp,
    val spacing: Dp,
    val itemWidth: Dp,
)

private fun resolveContinueListeningShelfLayout(availableWidth: Dp): ContinueListeningShelfLayout {
    val cols = when {
        availableWidth >= 900.dp -> 6
        availableWidth >= 600.dp -> 4
        else -> 3
    }
    val rows = if (availableWidth >= 600.dp) 2 else 3
    val pageMargin = 16.dp
    val spacing = when {
        availableWidth >= 900.dp -> 10.dp
        availableWidth >= 600.dp -> 8.dp
        else -> 6.dp
    }
    val itemWidth = ((availableWidth - pageMargin * 2 - spacing * (cols - 1)) / cols).coerceAtLeast(88.dp)
    return ContinueListeningShelfLayout(cols, rows, pageMargin, spacing, itemWidth)
}

@Composable
private fun ContinueListeningMixedShelf(
    items: List<ContinueListeningCardItem>,
    artistCovers: Map<String, String>,
    currentSongId: String?,
    loader: ImageLoader?,
    layout: ContinueListeningShelfLayout,
    onPlaySong: (Int) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenArtist: (Artist) -> Unit,
    onOpenAlbum: (Album) -> Unit,
) {
    val (cols, rows, pageMargin, spacing, itemWidth) = layout
    val itemsPerPage = cols * rows
    val pages = remember(items, itemsPerPage) { items.chunked(itemsPerPage) }
    val pagerState = rememberPagerState(pageCount = { pages.size })
    val scope = rememberCoroutineScope()

    Column(Modifier.fillMaxWidth()) {
        HorizontalPager(
            state = pagerState,
            key = { pageIdx -> "continue_page_$pageIdx" },
            contentPadding = PaddingValues(horizontal = pageMargin),
            pageSpacing = 12.dp,
            verticalAlignment = Alignment.Top,
            modifier = Modifier.fillMaxWidth().testTag("home_continue_shelf"),
        ) { pageIdx ->
            val pageRows = remember(pages, pageIdx, cols) { pages[pageIdx].chunked(cols) }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                pageRows.forEach { rowItems ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        rowItems.forEach { item ->
                            when (item) {
                                is ContinueListeningCardItem.SongCard -> {
                                    val isCurrent = item.song.id == currentSongId
                                    ContinueListeningGridTile(
                                        title = item.song.title,
                                        showChevron = false,
                                        highlighted = isCurrent,
                                        size = itemWidth,
                                        onClick = { onPlaySong(item.indexInContinue) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            val songCoverReq = rememberCoverImageRequest(item.song.coverUrl, loader, itemWidth)
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(ClientIcons.Music, null, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (loader != null && songCoverReq != null) {
                                                    SessionArtwork(
                                                        model = songCoverReq,
                                                        imageLoader = loader,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }

                                is ContinueListeningCardItem.PlaylistCard -> {
                                    ContinueListeningGridTile(
                                        title = item.playlist.name,
                                        showChevron = true,
                                        highlighted = false,
                                        size = itemWidth,
                                        onClick = { onOpenPlaylist(item.playlist) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            PlaylistCoverArt(
                                                name = item.playlist.name,
                                                customCoverUrl = item.playlist.customCoverUrl,
                                                previewCovers = item.playlist.previewCovers,
                                                isFavorite = false,
                                                loader = loader,
                                                modifier = Modifier.fillMaxSize(),
                                                radius = 8.dp,
                                            )
                                        },
                                    )
                                }

                                is ContinueListeningCardItem.ArtistCard -> {
                                    val artist = item.artist.copy(coverUrl = item.artist.id?.let(artistCovers::get)
                                        ?: item.artist.coverUrl)
                                    val artistCover = rememberArtistPhoto(artist)?.url ?: artist.photoUrl?.takeIf(String::isNotBlank)
                                        ?: artist.coverUrl?.takeIf(String::isNotBlank) ?: artist.thumbnailUrl?.takeIf(String::isNotBlank)
                                    ContinueListeningGridTile(
                                        title = item.artist.name,
                                        showChevron = true,
                                        highlighted = false,
                                        size = itemWidth,
                                        onClick = { onOpenArtist(item.artist) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            val artistCoverReq = rememberCoverImageRequest(artistCover, loader, itemWidth)
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(
                                                        Brush.linearGradient(
                                                            listOf(
                                                                MaterialTheme.colorScheme.secondaryContainer,
                                                                MaterialTheme.colorScheme.surfaceContainerHigh,
                                                            ),
                                                        ),
                                                    ),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Icon(ClientIcons.Artist, null, Modifier.size(36.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                if (loader != null && artistCoverReq != null) {
                                                    SessionArtwork(
                                                        model = artistCoverReq,
                                                        imageLoader = loader,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }

                                is ContinueListeningCardItem.AlbumCard -> {
                                    ContinueListeningGridTile(
                                        title = item.album.title,
                                        showChevron = true,
                                        highlighted = false,
                                        size = itemWidth,
                                        onClick = { onOpenAlbum(item.album) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            AlbumArtwork(item.album, loader, Modifier.fillMaxSize(), radius = 8.dp)
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (pages.size > 1) {
            PagerIndicatorDots(
                pagerState = pagerState,
                pageCount = pages.size,
                onSelectPage = { target -> scope.launch { pagerState.animateScrollToPage(target) } },
                containerTag = "home_continue_dots",
                dotTagPrefix = "home_continue_dot_",
                topPadding = 4.dp,
            )
        }
    }
}

internal data class ContinueListeningTileMetrics(
    val fontSize: TextUnit,
    val lineHeight: TextUnit,
    val horizontalPadding: Dp,
    val verticalPadding: Dp,
    val chevronSize: Dp,
    val chevronSpacing: Dp,
    val cornerRadius: Dp,
    val scrimStartFraction: Float,
    val maxLines: Int,
)

internal fun resolveContinueListeningTileMetrics(tileSize: Dp): ContinueListeningTileMetrics {
    val sizeDp = tileSize.value.coerceAtLeast(80f)
    val t = ((sizeDp - 96f) / (196f - 96f)).coerceIn(0f, 1f)
    val fontSp = lerp(11.5f, 16.0f, t)
    return ContinueListeningTileMetrics(
        fontSize = fontSp.sp,
        lineHeight = (fontSp * 1.25f).sp,
        horizontalPadding = lerp(6f, 12f, t).dp,
        verticalPadding = lerp(5f, 10f, t).dp,
        chevronSize = lerp(12f, 17f, t).dp,
        chevronSpacing = lerp(2f, 4f, t).dp,
        cornerRadius = lerp(8f, 12f, t).dp,
        scrimStartFraction = lerp(0.46f, 0.36f, t),
        maxLines = if (sizeDp >= 148f) 2 else 1,
    )
}

@Composable
internal fun ContinueListeningGridTile(
    title: String,
    showChevron: Boolean,
    highlighted: Boolean,
    size: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    artwork: @Composable () -> Unit,
) {
    val metrics = remember(size) { resolveContinueListeningTileMetrics(size) }
    val shape = RoundedCornerShape(metrics.cornerRadius)
    val tileInteraction = remember { MutableInteractionSource() }
    Box(
        modifier
            .size(size)
            .flarePressScale(pressedScale = 0.97f, interactionSource = tileInteraction)
            .clip(shape)
            .border(0.6.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f), shape)
            .clickable(
                interactionSource = tileInteraction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
    ) {
        artwork()
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        metrics.scrimStartFraction to Color.Transparent,
                        ((metrics.scrimStartFraction + 1f) * 0.5f) to Color.Black.copy(alpha = 0.42f),
                        1f to Color.Black.copy(alpha = 0.84f),
                    ),
                ),
        )
        Row(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = metrics.horizontalPadding, vertical = metrics.verticalPadding),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = metrics.fontSize,
                    lineHeight = metrics.lineHeight,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = if (highlighted) Color(0xFF4ADE80) else Color.White,
                maxLines = metrics.maxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (showChevron) {
                Icon(
                    ClientIcons.ChevronRight,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(start = metrics.chevronSpacing)
                        .size(metrics.chevronSize),
                    tint = Color.White.copy(alpha = 0.90f),
                )
            }
        }
    }
}

@Composable
internal fun ClickableSectionTitle(
    title: String,
    onClick: (() -> Unit)?,
    tag: String? = null,
    modifier: Modifier = Modifier,
) {
    val seeAllDesc = stringResource(R.string.ft_see_all)
    if (onClick != null) {
        val interaction = remember { MutableInteractionSource() }
        Row(
            modifier = modifier
                .heightIn(min = FlareTokens.TouchTargetMin)
                .flarePressScale(pressedScale = 0.98f, interactionSource = interaction)
                .clip(RoundedCornerShape(10.dp))
                .clickable(
                    interactionSource = interaction,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { contentDescription = "$title, $seeAllDesc" }
                .then(if (tag != null) Modifier.testTag(tag) else Modifier)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(
                imageVector = ClientIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            )
        }
    } else {
        Text(
            text = title,
            modifier = modifier.padding(horizontal = 4.dp, vertical = 6.dp),
            style = MaterialTheme.typography.headlineMedium.copy(fontSize = 21.sp, fontWeight = FontWeight.Bold),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ShelfHeading(
    title: String,
    showAll: (() -> Unit)? = null,
    actionTag: String? = null,
    playAll: (() -> Unit)? = null,
    playAllTag: String? = null,
) {
    val stackActions = LocalDensity.current.fontScale >= 1.35f && playAll != null
    val playAllButton: @Composable () -> Unit = {
        if (playAll != null) {
            TextButton(
                onClick = playAll,
                modifier = (if (playAllTag != null) Modifier.testTag(playAllTag) else Modifier)
                    .heightIn(min = 48.dp),
            ) {
                Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.ft_play_all), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    if (stackActions) {
        Column(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 14.dp, bottom = 4.dp),
        ) {
            ClickableSectionTitle(
                title = title,
                onClick = showAll,
                tag = actionTag,
            )
            FlowRow(
                Modifier.fillMaxWidth().padding(start = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                playAllButton()
            }
        }
    } else {
        Row(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 14.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                ClickableSectionTitle(
                    title = title,
                    onClick = showAll,
                    tag = actionTag,
                )
            }
            playAllButton()
        }
    }
}

@Composable
internal fun AlbumCard(album: Album, loader: ImageLoader?, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val cardInteraction = remember { MutableInteractionSource() }
    Column(
        modifier
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .clip(RoundedCornerShape(14.dp))
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = onClick,
            ),
    ) {
        AlbumArtwork(album, loader, Modifier.fillMaxWidth().aspectRatio(1f))
        Spacer(Modifier.height(8.dp))
        Text(
            album.title,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            album.artist,
            Modifier.padding(top = 2.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun AlbumArtwork(album: Album, loader: ImageLoader?, modifier: Modifier, radius: Dp = 12.dp) {
    val coverReq = rememberCoverImageRequestPx(album.coverUrl, loader, PlayerPrewarmArtworkPx)
    Box(
        modifier.clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        Icon(ClientIcons.Music, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (loader != null && coverReq != null) {
            SessionArtwork(
                model = coverReq,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}

private enum class ShelfSkeletonKind { ARTIST_CIRCLES, SQUARE_CARDS, SONG_ROWS }

@Composable
private fun rememberSkeletonPulseAlphaState(): State<Float> {
    val transition = rememberInfiniteTransition(label = "skeleton_pulse")
    return transition.animateFloat(
        initialValue = 0.42f,
        targetValue = 0.78f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1100, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "skeleton_alpha",
    )
}

@Composable
private fun ShelfLoading(width: Dp, kind: ShelfSkeletonKind = ShelfSkeletonKind.SQUARE_CARDS) {
    val pulseAlphaState = rememberSkeletonPulseAlphaState()
    val baseTone = MaterialTheme.colorScheme.surfaceVariant
    val subTone = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    val pulseLayer = Modifier.graphicsLayer { alpha = pulseAlphaState.value }
    when (kind) {
        ShelfSkeletonKind.ARTIST_CIRCLES -> {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).then(pulseLayer).testTag("home_loading"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(3) {
                    Column(
                        Modifier.width(104.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(Modifier.size(96.dp).clip(CircleShape).background(baseTone))
                        Box(Modifier.width(72.dp).height(12.dp).clip(CircleShape).background(subTone))
                    }
                }
            }
        }
        ShelfSkeletonKind.SONG_ROWS -> {
            Column(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).then(pulseLayer).testTag("home_loading"),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                repeat(4) {
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(baseTone))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.fillMaxWidth(0.62f).height(14.dp).clip(CircleShape).background(baseTone))
                            Box(Modifier.fillMaxWidth(0.38f).height(11.dp).clip(CircleShape).background(subTone))
                        }
                    }
                }
            }
        }
        ShelfSkeletonKind.SQUARE_CARDS -> {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).then(pulseLayer).testTag("home_loading"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(2) {
                    Column(Modifier.width(width), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(12.dp)).background(baseTone))
                        Box(Modifier.fillMaxWidth(0.76f).height(14.dp).clip(CircleShape).background(baseTone))
                        Box(Modifier.fillMaxWidth(0.48f).height(11.dp).clip(CircleShape).background(subTone))
                    }
                }
            }
        }
    }
}
