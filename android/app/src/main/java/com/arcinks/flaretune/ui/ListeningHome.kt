package com.arcinks.flaretune.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as BitmapCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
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
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ColorProducer
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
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
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import androidx.compose.ui.util.lerp
import coil.ImageLoader
import coil.request.SuccessResult
import androidx.core.graphics.drawable.toBitmap
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.preferredArtistCover
import com.arcinks.flaretune.model.validOpaqueEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

private const val HOME_QUICK_ART_STAGE = 3
private const val HOME_WALL_ART_STAGE = 4
private const val HOME_ARTWORK_WAVE_MS = 90L
private const val HOME_WALL_WIDTH = 512
private const val HOME_WALL_HEIGHT = 158

@Immutable
internal data class HomeFeedUiState(
    val account: AccountAvatarUiState,
    val songs: List<Song>,
    val loading: Boolean,
    val catalogNotice: ClientNotice?,
    val discovery: HomeDiscoveryUiState,
    val continueSongs: List<Song>,
    val continueItems: List<ContinueListeningCardItem>,
    val continueArtistCovers: Map<String, String>,
    val continueLoading: Boolean,
    val refreshing: Boolean,
    val refreshNotice: ClientNotice?,
    val favoritePlaylist: PlaylistSummary?,
    val favoriteCount: Int,
    val favoriteCovers: List<String>,
    val fallbackCover: String?,
    val historyTitle: String?,
    val historyCovers: List<String>,
    val queueTitle: String?,
    val queueSize: Int,
    val queueCovers: List<String>,
    val statsTitle: String?,
    val totalPlays: Long,
    val statsCovers: List<String>,
    val currentSongId: String?,
    val playing: Boolean,
    val buffering: Boolean,
)

@Immutable
internal data class HomeDiscoveryUiState(
    val songs: List<Song>,
    val loading: Boolean,
    val showSkeleton: Boolean,
    val notice: ClientNotice?,
) {
    val visible: Boolean get() = songs.isNotEmpty() || showSkeleton || notice != null
}

@Composable
internal fun rememberHomeFeedUiState(state: ClientUiState): HomeFeedUiState {
    val songs = state.homeLibrarySongs
    val loading = state.homeLibraryLoading || (songs.isEmpty() && state.homeHydrating)
    val favoritePlaylist = remember(state.playlists) { state.playlists.firstOrNull { it.kind == "favorite" } }
    val fallbackCovers = remember(songs) {
        songs.asSequence().mapNotNull { it.coverUrl.cleanCoverUrl() }.distinct().take(8).toList()
    }
    val favoriteCovers = remember(state.latestFavoriteCoverUrl, favoritePlaylist, state.favoriteSongs, fallbackCovers) {
        (sequenceOf(state.latestFavoriteCoverUrl, favoritePlaylist?.customCoverUrl) +
            favoritePlaylist?.previewCovers.orEmpty().asSequence() +
            state.favoriteSongs.asSequence().map { it.coverUrl } +
            fallbackCovers.asSequence())
            .mapNotNull { it.cleanCoverUrl() }.distinct().take(8).toList()
    }
    val historySong = state.homeHistoryPreviewSong ?: state.playHistory.firstOrNull()
    val historyCovers = remember(state.navigationIdentity, historySong, state.homeListeningSnapshotRevision) {
        (sequenceOf(historySong?.coverUrl) + state.playHistory.asSequence().map { it.coverUrl })
            .mapNotNull { it.cleanCoverUrl() }.distinct().take(4).toList()
    }
    val queue = state.playback.queue
    val currentSong = state.playback.current
    val queueCover = (currentSong ?: queue.firstOrNull())?.coverUrl
    val queueCovers = remember(queueCover, queue) {
        (sequenceOf(queueCover) + queue.asSequence().map { it.coverUrl })
            .mapNotNull { it.cleanCoverUrl() }.distinct().take(4).toList()
    }
    val previewStats = state.homePlayStats ?: state.playStats
    val topPlayed = previewStats?.songs?.firstOrNull()?.song
    val statsCovers = remember(previewStats) {
        previewStats?.songs.orEmpty().asSequence().mapNotNull { it.song.coverUrl.cleanCoverUrl() }
            .distinct().take(4).toList()
    }
    // A successful refresh replaces the snapshot. Other reference data can enrich its artwork
    // without rebuilding its cards or taking the reader back to the first page.
    val continueItems = remember(state.navigationIdentity, state.homeListeningSnapshotRevision,
        state.continueListeningSongs, state.continueListeningArtists, state.continueListeningPlaylists) {
        buildContinueListeningCardItems(state)
    }
    val artistCovers = rememberArtistCoversById(state)
    val continueArtistCovers = remember(continueItems, artistCovers) {
        continueItems.filterIsInstance<ContinueListeningCardItem.ArtistCard>().mapNotNull { item ->
            val id = item.artist.id ?: return@mapNotNull null
            artistCovers[id]?.let { id to it }
        }.toMap()
    }
    val projection = HomeFeedUiState(
        account = state.accountAvatarUiState(),
        songs = songs,
        loading = loading,
        catalogNotice = state.homeLibraryNotice.browseNotice(),
        discovery = HomeDiscoveryUiState(
            songs = state.discoverySongs,
            loading = state.discoveryLoading,
            showSkeleton = state.discoverySongs.isEmpty() && (state.discoveryLoading || state.homeHydrating),
            notice = state.discoveryNotice.browseNotice(),
        ),
        continueSongs = state.continueListeningSongs,
        continueItems = continueItems,
        continueArtistCovers = continueArtistCovers,
        continueLoading = continueItems.isEmpty() &&
            (state.statsLoading || state.favoritesLoading || state.homeRefreshing || state.homeHydrating),
        refreshing = state.homeRefreshing,
        refreshNotice = state.homeRefreshNotice.browseNotice(),
        favoritePlaylist = favoritePlaylist,
        favoriteCount = state.favoriteSongs.size.takeIf { it > 0 } ?: favoritePlaylist?.songCount ?: 0,
        favoriteCovers = favoriteCovers,
        fallbackCover = fallbackCovers.firstOrNull(),
        historyTitle = historySong?.title,
        historyCovers = historyCovers,
        queueTitle = currentSong?.title,
        queueSize = queue.size,
        queueCovers = queueCovers,
        statsTitle = topPlayed?.title,
        totalPlays = previewStats?.totalPlays ?: 0L,
        statsCovers = statsCovers,
        currentSongId = currentSong?.id,
        playing = state.playback.playing,
        buffering = state.playback.buffering,
    )
    return remember(projection) { projection }
}

private fun String?.cleanCoverUrl(): String? = this?.trim()?.takeIf(String::isNotEmpty)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HomeScreen(
    state: HomeFeedUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    openFavoritesFallback: () -> Unit,
    openHistory: () -> Unit,
    openQueue: () -> Unit = {},
    openAllSongs: () -> Unit,
    topInset: Dp,
    bottomInset: Dp,
    scrollToTopNonce: Int = 0,
) {
    val listeningInteractions = LocalListeningInteractions.current
    val revealFinished = LocalColdHomeRevealFinished.current
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    var artworkStage by remember { mutableIntStateOf(if (revealFinished) HOME_WALL_ART_STAGE else 0) }
    LaunchedEffect(revealFinished) {
        if (!revealFinished || artworkStage == HOME_WALL_ART_STAGE) return@LaunchedEffect
        // Submit one visible row at a time, then mount the decorative collage separately.
        for (wave in 1..HOME_WALL_ART_STAGE) {
            if (wave > 1) delay(HOME_ARTWORK_WAVE_MS)
            withFrameNanos { }
            artworkStage = wave
        }
    }
    val scrollState = rememberScrollState()
    val photoWall = remember(loader, state.account.instanceUrl, state.account.username) { HomePhotoWallCache() }
    val pullState = rememberPullToRefreshState()
    val scope = rememberCoroutineScope()
    val homeSongs = state.songs
    val homeLoading = state.loading
    val catalogNotice = state.catalogNotice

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
        val quickCardWidth = when {
            maxWidth >= 840.dp -> ((maxWidth - 48.dp) * 0.34f).coerceIn(300.dp, 360.dp)
            maxWidth >= 600.dp -> ((maxWidth - 44.dp) * 0.48f).coerceIn(280.dp, 340.dp)
            else -> (maxWidth - 32.dp).coerceAtLeast(292.dp)
        }
        val quickCardHeight = when {
            maxWidth >= 840.dp -> 148.dp
            maxWidth >= 600.dp -> 142.dp
            else -> 146.dp
        }
        val cardWidth = ((maxWidth - 48.dp) / 2.15f).coerceIn(148.dp, 208.dp)
        val favoritePlaylist = state.favoritePlaylist
        val toFavorites = remember(actions, favoritePlaylist, openFavoritesFallback) {
            {
                if (favoritePlaylist != null) {
                    actions.openPlaylist(favoritePlaylist)
                } else {
                    openFavoritesFallback()
                }
            }
        }
        val continueListeningItems = state.continueItems
        val continueLoading = state.continueLoading
        val hasContinueSection = continueListeningItems.isNotEmpty() || continueLoading
        val favoriteCount = state.favoriteCount
        val favoriteSubtitle = if (favoriteCount > 0) {
            pluralStringResource(R.plurals.ft_track_count, favoriteCount, favoriteCount)
        } else {
            stringResource(R.string.ft_favorites)
        }
        val queueSubtitle = state.queueTitle
            ?: if (state.queueSize > 0) {
                pluralStringResource(R.plurals.ft_track_count, state.queueSize, state.queueSize)
            } else {
                stringResource(R.string.ft_queue_empty)
            }
        val statsSubtitle = state.statsTitle ?: if (state.totalPlays > 0L) {
            pluralStringResource(R.plurals.ft_listening_play_count, state.totalPlays.toInt(), state.totalPlays.toInt())
        } else {
            stringResource(R.string.ft_listening_empty_stats)
        }
        val openStatistics: () -> Unit = remember(listeningInteractions) {
            { listeningInteractions?.statistics?.invoke() }
        }

        // Order: 1. Favorites -> 2. Queue -> 3. History -> 4. Stats
        val neutralHeroAccent = Color(0xFFFFFFFF)
        val heroCardSpecs = listOf(
            HomeHeroCardSpec(
                key = "card-favorites",
                tag = "home_favorites",
                title = stringResource(R.string.ft_liked_songs),
                subtitle = favoriteSubtitle,
                icon = ClientIcons.StarFilled,
                accentColor = neutralHeroAccent,
                coverUrls = state.favoriteCovers,
                backdropCoverUrl = state.favoriteCovers.firstOrNull(),
                showFavoriteStarCover = true,
                onClick = toFavorites,
                quickActionIcon = ClientIcons.Play,
                quickActionDescription = stringResource(R.string.ft_play_favorites),
                quickActionTag = "home_favorites_play",
                onQuickAction = actions::playFavorites,
                quickActionContainerColor = Color(0xFF18181B).copy(alpha = 0.88f),
                quickActionContentColor = Color.White,
            ),
            HomeHeroCardSpec(
                key = "card-queue",
                tag = "home_queue_card",
                title = stringResource(R.string.ft_queue),
                subtitle = queueSubtitle,
                icon = ClientIcons.Queue,
                accentColor = neutralHeroAccent,
                coverUrls = state.queueCovers,
                backdropCoverUrl = state.queueCovers.firstOrNull() ?: state.fallbackCover,
                onClick = openQueue,
            ),
            HomeHeroCardSpec(
                key = "card-history",
                tag = "home_history",
                title = stringResource(R.string.ft_play_history),
                subtitle = state.historyTitle ?: stringResource(R.string.ft_continue_listening),
                icon = ClientIcons.History,
                accentColor = neutralHeroAccent,
                coverUrls = state.historyCovers,
                backdropCoverUrl = state.historyCovers.firstOrNull() ?: state.fallbackCover,
                onClick = openHistory,
            ),
            HomeHeroCardSpec(
                key = "card-stats",
                tag = "home_stats_card",
                title = stringResource(R.string.ft_listening_statistics),
                subtitle = statsSubtitle,
                icon = ClientIcons.Stats,
                accentColor = neutralHeroAccent,
                coverUrls = state.statsCovers,
                backdropCoverUrl = state.statsCovers.firstOrNull() ?: state.fallbackCover,
                onClick = openStatistics,
            ),
        )

        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = actions::refreshHome,
            state = pullState,
            modifier = Modifier.fillMaxSize(),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pullState,
                    isRefreshing = state.refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
                )
            },
        ) {
            // Home has a fixed number of sections. Keep them composed vertically while
            // each shelf arranges and virtualizes its own horizontal content.
            Column(
                modifier = Modifier.fillMaxSize()
                    .testTag("home_feed")
                    .verticalScroll(scrollState)
                    .padding(bottom = bottomInset),
            ) {
                ShellTopHeaderRow(topInset = topInset, modifier = Modifier.padding(bottom = 6.dp)) {
                    AccountAvatar(state.account, actions)
                }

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
                                width = Dp.Unspecified,
                                height = quickCardHeight,
                                cornerSize = heroCorner,
                                animateChanges = animatorsEnabled && revealFinished && artworkStage >= HOME_WALL_ART_STAGE,
                                showDecorativeArtwork = artworkStage >= HOME_QUICK_ART_STAGE,
                                showCoverWall = artworkStage >= HOME_WALL_ART_STAGE,
                                photoWall = photoWall,
                                modifier = Modifier.fillMaxWidth().testTag(spec.tag),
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
                        modifier = Modifier.fillMaxWidth().testTag("home_featured_cards"),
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
                                animateChanges = animatorsEnabled && revealFinished && artworkStage >= HOME_WALL_ART_STAGE,
                                showDecorativeArtwork = artworkStage >= HOME_QUICK_ART_STAGE,
                                showCoverWall = artworkStage >= HOME_WALL_ART_STAGE,
                                photoWall = photoWall,
                                modifier = Modifier.testTag(spec.tag),
                            )
                        }
                    }
                }

                catalogNotice?.let { notice ->
                    InlineNotice(notice, actions::refreshHome)
                }
                state.refreshNotice?.let { notice ->
                    InlineNotice(notice, actions::refreshHome, tag = "home_refresh_retry")
                }

                if (hasContinueSection) {
                    Column(
                        Modifier
                            .fillMaxWidth(),
                    ) {
                        ShelfHeading(stringResource(R.string.ft_continue_listening))
                        Crossfade(
                            targetState = continueLoading,
                            animationSpec = if (animatorsEnabled && revealFinished) {
                                tween(durationMillis = 300, easing = FlareMotion.StandardDecelerate)
                            } else snap(),
                            label = "home_continue_skeleton_crossfade",
                        ) { loadingEmpty ->
                            if (loadingEmpty) {
                                ContinueListeningSkeleton(continueShelfLayout)
                            } else if (continueListeningItems.isNotEmpty()) {
                                ContinueListeningMixedShelf(
                                    items = continueListeningItems,
                                    artistCovers = state.continueArtistCovers,
                                    currentSongId = state.currentSongId,
                                    playing = state.playing,
                                    buffering = state.buffering,
                                    loader = loader,
                                    artworkStage = artworkStage,
                                    layout = continueShelfLayout,
                                    onPlaySong = { indexInContinue ->
                                        actions.playSongs(state.continueSongs, indexInContinue)
                                    },
                                    onOpenPlaylist = actions::openPlaylist,
                                    onOpenArtist = actions::openArtist,
                                )
                            }
                        }
                    }
                }

                if (state.discovery.visible) {
                    Box(
                        Modifier
                            .fillMaxWidth(),
                    ) {
                        ListeningDiscoverySection(
                            state.discovery, actions, loader, state.currentSongId, state.playing, state.buffering,
                            availableWidth = shelfAvailableWidth,
                        )
                    }
                }

                if (homeSongs.isNotEmpty() || homeLoading) {
                    Column(
                        Modifier
                            .fillMaxWidth(),
                    ) {
                        ShelfHeading(
                            title = stringResource(R.string.ft_from_your_library),
                            showAll = openAllSongs,
                            actionTag = "home_all_songs",
                            playAll = if (homeSongs.isNotEmpty()) {{ actions.playSongs(homeSongs, 0) }} else null,
                            playAllTag = "home_library_play_all",
                        )
                        Crossfade(
                            targetState = homeLoading && homeSongs.isEmpty(),
                            animationSpec = if (animatorsEnabled && revealFinished) {
                                tween(durationMillis = 300, easing = FlareMotion.StandardDecelerate)
                            } else snap(),
                            label = "home_songs_skeleton_crossfade",
                        ) { loadingEmpty ->
                            when {
                                loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SONG_ROWS, availableWidth = shelfAvailableWidth)
                                homeSongs.isEmpty() -> EmptyContent(
                                    message = stringResource(R.string.ft_empty_catalog),
                                    retry = null,
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                                )
                                else -> UnifiedSongSectionList(
                                    songs = homeSongs,
                                    currentSongId = state.currentSongId,
                                    playing = state.playing,
                                    buffering = state.buffering,
                                    loader = loader,
                                    limit = 16,
                                    tagPrefix = "home_song_",
                                    availableWidth = shelfAvailableWidth,
                                ) { song, _ ->
                                    actions.playFromDiscovery(song, homeSongs)
                                }
                            }
                        }
                    }
                }

                if (!homeLoading && !state.discovery.showSkeleton && !continueLoading && state.continueSongs.isEmpty() &&
                    state.discovery.songs.isEmpty() && homeSongs.isEmpty()
                ) {
                    EmptyContent(
                        message = stringResource(if (catalogNotice != null) R.string.ft_unavailable else R.string.ft_empty_catalog),
                        retry = if (catalogNotice != null) actions::refreshHome else null,
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 200.dp),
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
    val enabledSources = remember(state.musicSources) { state.musicSources.filter { it.status != "disabled" }.map { it.id } }
    val filterSources = remember(enabledSources, state.songs, state.artists, state.albums, state.discoverSourceFilter) {
        catalogFilterSourceIds(
            enabledIds = enabledSources,
            selected = state.discoverSourceFilter,
            present = state.songs.mapNotNull { it.catalogSourceKey() } +
                state.artists.flatMap { it.catalogSourceKeys() } +
                state.albums.mapNotNull { it.catalogSourceKey() },
        )
    }
    LaunchedEffect(state.musicSources.isEmpty()) {
        if (state.musicSources.isEmpty()) actions.refreshMusicSources()
    }
    val hasDiscoverContent = state.artists.isNotEmpty() || state.albums.isNotEmpty() || state.songs.isNotEmpty()
    val suppressPartialBanner = state.discoverSourceFilter.isEmpty() && hasDiscoverContent
    val visibleSongNotice = songNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val visibleArtistNotice = artistNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val visibleAlbumNotice = albumNotice.takeUnless { suppressPartialBanner && it == ClientNotice.SOME_SOURCES_UNAVAILABLE }
    val hasFailure = visibleSongNotice != null || visibleArtistNotice != null || visibleAlbumNotice != null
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
                        onSelect = actions::selectDiscoverLanguage,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 2.dp),
                        primaryHighlight = false,
                    )
                    if (filterSources.size >= 2) {
                        SourceFilterMenuButton(
                            sourceIds = filterSources,
                            selectedSource = state.discoverSourceFilter,
                            onSelect = actions::selectDiscoverSourceFilter,
                            warnings = state.discoverSourceWarnings,
                            onRetry = actions::refresh,
                            testTag = "discover_source_filter",
                            modifier = Modifier.padding(start = 2.dp),
                        )
                    }
                }
            }
            visibleSongNotice?.let { notice ->
                item(key = "discover-song-notice") { InlineNotice(notice, actions::refresh) }
            }
            visibleArtistNotice?.let { notice ->
                item(key = "discover-artist-notice") { InlineNotice(notice, actions::refresh) }
            }
            visibleAlbumNotice?.let { notice ->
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
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.ARTIST_CIRCLES, availableWidth = discoverAvailableWidth)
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
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SQUARE_CARDS, availableWidth = discoverAvailableWidth)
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
                            loadingEmpty -> ShelfLoading(cardWidth, ShelfSkeletonKind.SONG_ROWS, availableWidth = discoverAvailableWidth)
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
    modifier: Modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp),
    primaryHighlight: Boolean = false,
    wrap: Boolean = false,
) {
    val allLabel = stringResource(R.string.ft_all)
    val zhLabel = stringResource(R.string.ft_lang_zh)
    val enLabel = stringResource(R.string.ft_lang_en)
    val jaLabel = stringResource(R.string.ft_lang_ja)
    val koLabel = stringResource(R.string.ft_lang_ko)
    val instrumentalLabel = stringResource(R.string.ft_lang_instrumental)
    val otherLabel = stringResource(R.string.ft_lang_other)
    val categories = listOf("all" to allLabel, "zh" to zhLabel, "en" to enLabel,
        "ja" to jaLabel, "ko" to koLabel, "instrumental" to instrumentalLabel, "other" to otherLabel)
    @Composable
    fun CategoryPillItem(key: String, label: String) {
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
        val rowState = rememberLazyListState()
        LazyRow(
            state = rowState,
            modifier = modifier.horizontalFadingEdge(
                fadeLeft = rowState.canScrollBackward,
                fadeRight = rowState.canScrollForward,
            ),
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
    var actionsSheetOpen by rememberSaveable { mutableStateOf(false) }
    val actionsSheetDismiss = remember { FlareSheetDismissHandle() }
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

    val enabledSources = remember(state.musicSources) {
        state.musicSources.filter { it.status != "disabled" }.map { it.id }
    }
    val filterSources = remember(enabledSources, state.songs, state.discoverSourceFilter) {
        catalogFilterSourceIds(
            enabledIds = enabledSources,
            selected = state.discoverSourceFilter,
            present = state.songs.mapNotNull { it.catalogSourceKey() },
        )
    }
    LaunchedEffect(state.musicSources.isEmpty()) {
        if (state.musicSources.isEmpty()) actions.refreshMusicSources()
    }

    val currentLead = state.songs.firstOrNull { !it.coverUrl.isNullOrBlank() } ?: state.songs.firstOrNull()
    var lastLeadSong by remember { mutableStateOf<Song?>(null) }
    var lastTrackCount by remember { mutableIntStateOf(0) }
    LaunchedEffect(currentLead, state.songs.size) {
        if (currentLead != null) lastLeadSong = currentLead
        if (state.songs.isNotEmpty()) lastTrackCount = state.songs.size
    }
    // Keep the previous cover and count mounted while a language/sort/source switch reloads.
    val keepPrevious = state.loading && state.songs.isEmpty()
    val leadSong = currentLead ?: lastLeadSong.takeIf { keepPrevious }
    val trackCount = state.songs.size.takeIf { it > 0 } ?: lastTrackCount.takeIf { keepPrevious } ?: 0
    val canPlay = state.songs.any { it.canPlay }

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("home_all_songs_page"),
    ) {
        val splitPane = maxWidth >= 840.dp
        val mediumWide = maxWidth >= 600.dp
        DetailAmbientBackdrop(coverUrl = leadSong?.coverUrl, loader = loader, topInset = topInset)
        Column(Modifier.fillMaxSize().padding(top = topInset)) {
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
                        if (splitPane) {
                            Spacer(Modifier.weight(1f))
                        } else {
                            Text(stringResource(R.string.ft_all_songs), Modifier.weight(1f), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        ActionIcon(
                            icon = ClientIcons.More,
                            description = stringResource(R.string.ft_more_options),
                            onClick = { actionsSheetOpen = true },
                            modifier = Modifier.testTag("all_songs_more"),
                        )
                    }
                }
            }
            if (splitPane) {
                val leftPaneWidth = (this@BoxWithConstraints.maxWidth * 0.38f).coerceIn(320.dp, 420.dp)
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    Column(
                        Modifier.width(leftPaneWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 28.dp, end = 24.dp, top = 12.dp, bottom = bottomInset + 16.dp)
                            .testTag("all_songs_split_left"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(
                            Modifier.widthIn(max = 248.dp).fillMaxWidth().aspectRatio(1f)
                                .testTag("all_songs_split_cover"),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (leadSong != null) {
                                Artwork(
                                    song = leadSong,
                                    loader = loader,
                                    modifier = Modifier.fillMaxSize(),
                                    radius = 16.dp,
                                    placeholderSize = 48.dp,
                                    decodeSize = 248.dp,
                                )
                            } else {
                                Box(
                                    Modifier.fillMaxSize().clip(RoundedCornerShape(16.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                ) {
                                    DefaultAlbumCover(Modifier.fillMaxSize())
                                }
                            }
                        }
                        Spacer(Modifier.height(18.dp))
                        Text(
                            stringResource(R.string.ft_all_songs),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                        )
                        if (trackCount > 0) {
                            Text(
                                pluralStringResource(R.plurals.ft_listening_tracks_count, trackCount, trackCount),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                            Spacer(Modifier.height(18.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledIconButton(
                                    onClick = { actions.playSongs(state.songs, 0) },
                                    enabled = state.songs.isNotEmpty() && !state.loading,
                                    shape = CircleShape,
                                    colors = FlareTokens.primaryActionIconColors(),
                                    modifier = Modifier.size(64.dp).testTag("all_songs_play_all"),
                                ) {
                                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                                }
                                androidx.compose.material3.FilledTonalIconButton(
                                    onClick = { actions.playSongs(state.songs, 0, shuffle = true) },
                                    enabled = state.songs.size > 1 && !state.loading,
                                    shape = CircleShape,
                                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("all_songs_shuffle"),
                                ) {
                                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                                }
                            }
                        }
                        state.notice.browseNotice()?.let {
                            Spacer(Modifier.height(12.dp))
                            InlineNotice(it, actions::refresh, "list_retry")
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Column(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                            LanguageFilterRow(
                                selected = state.songLanguage,
                                tagPrefix = "all_songs_lang",
                                onSelect = actions::selectSongLanguage,
                                modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp),
                            )
                        }
                        SongFeed(
                            state = state,
                            actions = actions,
                            loader = loader,
                            bottomInset = bottomInset,
                            modifier = Modifier.weight(1f).fillMaxWidth(),
                            selectionActive = multiSelect.active,
                            selectedIds = multiSelect.selectedIds,
                            onLongSelect = { multiSelect.enter(it.id) },
                            onToggleSelect = { multiSelect.toggle(it.id) },
                            listMaxWidth = 720.dp,
                        )
                    }
                }
            } else {
                LanguageFilterRow(
                    selected = state.songLanguage,
                    tagPrefix = "all_songs_lang",
                    onSelect = actions::selectSongLanguage,
                )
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
    if (actionsSheetOpen) {
        AllSongsActionsSheet(
            leadSong = leadSong,
            trackCount = trackCount,
            canPlay = canPlay,
            loading = state.loading,
            loader = loader,
            sort = state.songSort,
            onSelectSort = { sort ->
                actions.selectSongSort(sort)
                actionsSheetDismiss.dismiss { actionsSheetOpen = false }
            },
            sources = filterSources,
            selectedSource = state.discoverSourceFilter,
            onSelectSource = { source ->
                actions.selectDiscoverSourceFilter(source)
                actionsSheetDismiss.dismiss { actionsSheetOpen = false }
            },
            onPlayAll = {
                actionsSheetDismiss.dismiss {
                    actionsSheetOpen = false
                    actions.playSongs(state.songs, 0)
                }
            },
            onShuffle = {
                actionsSheetDismiss.dismiss {
                    actionsSheetOpen = false
                    actions.playSongs(state.songs, 0, shuffle = true)
                }
            },
            onEnqueue = {
                actions.enqueue(state.songs)
                actionsSheetDismiss.dismiss { actionsSheetOpen = false }
            },
            onMultiSelect = {
                actionsSheetDismiss.dismiss {
                    actionsSheetOpen = false
                    multiSelect.enter()
                }
            },
            onDismiss = { actionsSheetOpen = false },
            dismissHandle = actionsSheetDismiss,
        )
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
    val inactiveBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)
    val bgState = animateColorAsState(
        targetValue = if (selected) activeBg else inactiveBg,
        animationSpec = tween(180),
        label = "pill_bg",
    )
    val fgState = animateColorAsState(
        targetValue = if (selected) activeFg else MaterialTheme.colorScheme.onSurface,
        animationSpec = tween(180),
        label = "pill_fg",
    )
    val baseLabelStyle = MaterialTheme.typography.labelLarge
    val labelStyle = remember(baseLabelStyle, selected) {
        baseLabelStyle.copy(fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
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
            Modifier.heightIn(min = 34.dp)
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

@Immutable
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
    animateChanges: Boolean,
    showDecorativeArtwork: Boolean,
    showCoverWall: Boolean,
    photoWall: HomePhotoWallCache,
    modifier: Modifier = Modifier,
) {
    val compactHeight = height <= 160.dp
    val largeCard = !compactHeight && (width == Dp.Unspecified || width >= 272.dp)
    val innerPad = if (compactHeight) 14.dp else if (largeCard) 16.dp else 14.dp
    val actionBtnSize = if (compactHeight) 42.dp else 48.dp
    val stackScale = if (compactHeight) 0.78f else 1f
    val shape = RoundedCornerShape(cornerSize)
    val cardInteraction = remember { MutableInteractionSource() }
    Box(
        modifier
            .then(if (width != Dp.Unspecified) Modifier.width(width) else Modifier)
            .height(height)
            .flarePressScale(pressedScale = 0.97f, interactionSource = cardInteraction)
            .clip(shape)
            .background(Color(0xFF181818))
            .clickable(
                interactionSource = cardInteraction,
                indication = LocalIndication.current,
                onClick = spec.onClick,
            ),
    ) {
        // Layer A: Restrained neutral charcoal base (no rainbow glow or hardcoded blue-black)
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val baseBrush = Brush.verticalGradient(
                        colors = listOf(Color(0xFF1E1E1E), Color(0xFF141414)),
                    )
                    onDrawBehind {
                        drawRect(brush = baseBrush)
                    }
                },
        )

        // Layer B: Subtle pre-blurred 64x64 ambient cover backdrop
        // Keep decorative image decoding and layout clear of the first home frame.
        if (showDecorativeArtwork && loader != null && !spec.backdropCoverUrl.isNullOrBlank()) {
            PreblurredCoverBackdrop(
                coverUrl = spec.backdropCoverUrl,
                imageLoader = loader,
                alpha = 0.34f,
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

        // Layer C: Card-specific artwork stage with smooth empty -> populated crossfade
        Crossfade(
            targetState = spec.showFavoriteStarCover || spec.coverUrls.isNotEmpty(),
            animationSpec = if (animateChanges) {
                tween(durationMillis = 280, easing = FlareMotion.StandardDecelerate)
            } else snap(),
            modifier = Modifier.fillMaxSize(),
            label = "hero_card_stage_crossfade",
        ) { hasArtworkStage ->
            Box(Modifier.fillMaxSize()) {
                if (spec.showFavoriteStarCover) {
                    if (showCoverWall && spec.coverUrls.size >= 3 && loader != null) {
                        HeroCardPhotoWallBackdrop(
                            coverUrls = spec.coverUrls,
                            loader = loader,
                            cache = photoWall,
                            animatorsEnabled = animateChanges,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    HeroCardFavoritesStack(
                        coverUrls = spec.coverUrls,
                        loader = loader,
                        showRearTiles = showDecorativeArtwork,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = if (compactHeight) 12.dp else 18.dp, end = if (compactHeight) 14.dp else 18.dp)
                            .graphicsLayer {
                                scaleX = stackScale
                                scaleY = stackScale
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
                            },
                    )
                } else if (hasArtworkStage && spec.coverUrls.isNotEmpty()) {
                    HeroCardFanoutArtworkStack(
                        coverUrls = spec.coverUrls,
                        loader = loader,
                        showRearTiles = showDecorativeArtwork,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = if (compactHeight) 12.dp else 16.dp, end = if (compactHeight) 14.dp else 16.dp)
                            .graphicsLayer {
                                scaleX = stackScale
                                scaleY = stackScale
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
                            },
                    )
                } else {
                    HeroCardEmptyEmblem(
                        icon = spec.icon,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(top = if (compactHeight) 12.dp else 16.dp, end = if (compactHeight) 16.dp else 20.dp)
                            .graphicsLayer {
                                scaleX = stackScale
                                scaleY = stackScale
                                transformOrigin = androidx.compose.ui.graphics.TransformOrigin(1f, 0f)
                            },
                    )
                }
            }
        }

        // Layer D: Clean neutral black scrim for foreground typography contrast
        Box(
            Modifier
                .fillMaxSize()
                .drawWithCache {
                    val horizScrim = Brush.horizontalGradient(
                        0f to Color.Black.copy(alpha = 0.76f),
                        0.52f to Color.Black.copy(alpha = 0.38f),
                        0.88f to Color.Transparent,
                    )
                    val vertScrim = Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.38f to Color.Black.copy(alpha = 0.24f),
                        0.72f to Color.Black.copy(alpha = 0.70f),
                        1f to Color.Black.copy(alpha = 0.90f),
                    )
                    onDrawBehind {
                        drawRect(brush = horizScrim)
                        drawRect(brush = vertScrim)
                    }
                },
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
                AnimatedContent(
                    targetState = spec.subtitle,
                    transitionSpec = {
                        if (animateChanges) {
                            fadeIn(FlareMotion.standardTween()) togetherWith fadeOut(FlareMotion.fastTween())
                        } else EnterTransition.None togetherWith ExitTransition.None
                    },
                    label = "hero_card_subtitle",
                ) { subtitleText ->
                    Text(
                        subtitleText,
                        style = MaterialTheme.typography.bodyMedium.copy(fontSize = if (largeCard) 14.sp else 13.sp),
                        color = Color.White.copy(alpha = 0.84f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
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
                        .background(Color.White.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(ClientIcons.ChevronRight, null, Modifier.size(18.dp), tint = Color.White)
                }
            }
        }
    }
}

private class HomePhotoWallCache {
    var coverUrls: List<String> = emptyList()
    var verified = false
    var bitmap: ImageBitmap? = null

    fun get(urls: List<String>, connectionVerified: Boolean): ImageBitmap? =
        bitmap.takeIf { coverUrls == urls && verified == connectionVerified }
}

@Composable
private fun HeroCardPhotoWallBackdrop(
    coverUrls: List<String>,
    loader: ImageLoader,
    cache: HomePhotoWallCache,
    animatorsEnabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val verified = true
    val loaded by produceState(cache.get(coverUrls, verified), coverUrls, cache) {
        cache.get(coverUrls, verified)?.let {
            value = it
            return@produceState
        }
        val tiles = coroutineScope {
            coverUrls.distinct().associateWith { url ->
                async {
                    val request = buildCoverImageRequest(context, url, ThumbArtworkPx, loader)
                        .newBuilder()
                        .allowHardware(false)
                        .build()
                    (loader.execute(request) as? SuccessResult)?.drawable
                }
            }.mapValues { it.value.await() }
        }
        if (tiles.values.any { it != null }) {
            val composed = withContext(Dispatchers.Default) {
                val bitmaps = tiles.mapValues { (_, drawable) -> drawable?.toBitmap(config = Bitmap.Config.ARGB_8888) }
                createHeroPhotoWall(coverUrls, bitmaps)
            }
            // Keep the completed wall across lazy item disposal. Incomplete loads can retry.
            if (tiles.values.all { it != null }) {
                cache.coverUrls = coverUrls
                cache.verified = verified
                cache.bitmap = composed
            }
            value = composed
        }
    }
    var displayed by remember(cache) { mutableStateOf(cache.get(coverUrls, verified)) }
    var outgoing by remember { mutableStateOf<ImageBitmap?>(null) }
    val fade = remember { Animatable(1f) }
    LaunchedEffect(loaded, animatorsEnabled) {
        val next = loaded ?: return@LaunchedEffect
        if (next === displayed) return@LaunchedEffect
        outgoing = displayed
        fade.snapTo(if (animatorsEnabled) 0f else 1f)
        displayed = next
        if (animatorsEnabled) fade.animateTo(1f, tween(260, easing = FlareMotion.StandardDecelerate))
        outgoing = null
    }
    Spacer(
        modifier = modifier
            .graphicsLayer {
                rotationZ = -7f
                scaleX = 1.12f
                scaleY = 1.12f
            }
            .drawWithCache {
                val wallSize = IntSize(HOME_WALL_WIDTH.dp.roundToPx(), HOME_WALL_HEIGHT.dp.roundToPx())
                val origin = IntOffset(
                    ((size.width - wallSize.width) / 2f - 13.dp.toPx()).roundToInt(),
                    ((size.height - wallSize.height) / 2f).roundToInt(),
                )
                onDrawBehind {
                    val progress = fade.value
                    outgoing?.let { drawImage(it, dstOffset = origin, dstSize = wallSize, alpha = 0.42f * (1f - progress)) }
                    displayed?.let { drawImage(it, dstOffset = origin, dstSize = wallSize, alpha = 0.42f * progress) }
                }
            },
    )
}

private fun createHeroPhotoWall(coverUrls: List<String>, covers: Map<String, Bitmap?>): ImageBitmap {
    val output = Bitmap.createBitmap(HOME_WALL_WIDTH, HOME_WALL_HEIGHT, Bitmap.Config.ARGB_8888)
    val canvas = BitmapCanvas(output)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    val location = RectF()
    val matrix = Matrix()
    repeat(2) { row ->
        val rowOffset = if (row == 0) 0 else coverUrls.size / 2
        repeat(6) { column ->
            val image = covers[coverUrls[(rowOffset + column) % coverUrls.size]]
            val x = (column * 82 + if (row == 0) 26 else 0).toFloat()
            val y = (row * 82).toFloat()
            location.set(x, y, x + 76f, y + 76f)
            paint.color = 0xFF212121.toInt()
            paint.shader = image?.let {
                val scale = 76f / minOf(it.width, it.height)
                matrix.setScale(scale, scale)
                matrix.postTranslate(x + (76f - it.width * scale) / 2f, y + (76f - it.height * scale) / 2f)
                BitmapShader(it, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(matrix) }
            }
            canvas.drawRoundRect(location, 12f, 12f, paint)
        }
    }
    return output.asImageBitmap()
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
            .background(Color(0xFF212121)),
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
    showRearTiles: Boolean,
    modifier: Modifier = Modifier,
) {
    val frontShape = RoundedCornerShape(20.dp)
    Box(
        modifier = modifier.size(width = 152.dp, height = 104.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        coverUrls.getOrNull(1)?.takeIf { showRearTiles }?.let { backUrl ->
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
        coverUrls.firstOrNull()?.takeIf { showRearTiles }?.let { midUrl ->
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
    showRearTiles: Boolean,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.size(width = 186.dp, height = 116.dp),
        contentAlignment = Alignment.TopEnd,
    ) {
        coverUrls.getOrNull(2)?.takeIf { showRearTiles }?.let { backUrl ->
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
        coverUrls.getOrNull(1)?.takeIf { showRearTiles }?.let { midUrl ->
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

internal sealed interface ContinueListeningCardItem {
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
}

private fun buildContinueListeningCardItems(state: ClientUiState): List<ContinueListeningCardItem> {
    val songs = state.continueListeningSongs.mapIndexed { index, song ->
        ContinueListeningCardItem.SongCard(song, indexInContinue = index)
    }
    val playlists = state.continueListeningPlaylists.map { ContinueListeningCardItem.PlaylistCard(it) }
    val artists = state.continueListeningArtists.map { ContinueListeningCardItem.ArtistCard(it) }

    val result = mutableListOf<ContinueListeningCardItem>()
    var songCursor = 0
    var playlistCursor = 0
    var artistCursor = 0

    // Interleave existing playlists and artists among songs, up to three phone pages.
    while (result.size < 27 && (songCursor < songs.size || playlistCursor < playlists.size ||
            artistCursor < artists.size)) {
        repeat(2) {
            if (result.size < 27 && songCursor < songs.size) result += songs[songCursor++]
        }
        if (result.size < 27 && playlistCursor < playlists.size) result += playlists[playlistCursor++]
        if (result.size < 27 && songCursor < songs.size) result += songs[songCursor++]
        if (result.size < 27 && artistCursor < artists.size) result += artists[artistCursor++]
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
    playing: Boolean,
    buffering: Boolean,
    loader: ImageLoader?,
    artworkStage: Int,
    layout: ContinueListeningShelfLayout,
    onPlaySong: (Int) -> Unit,
    onOpenPlaylist: (PlaylistSummary) -> Unit,
    onOpenArtist: (Artist) -> Unit,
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
                pageRows.forEachIndexed { rowIndex, rowItems ->
                    val rowLoader = if (artworkStage > rowIndex) loader else null
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(spacing),
                    ) {
                        rowItems.forEach { item ->
                            key(item.testTag) {
                            when (item) {
                                is ContinueListeningCardItem.SongCard -> {
                                    val isCurrent = item.song.id == currentSongId
                                    ContinueListeningGridTile(
                                        title = item.song.title,
                                        showChevron = false,
                                        highlighted = isCurrent,
                                        playing = isCurrent && playing,
                                        buffering = isCurrent && buffering,
                                        size = itemWidth,
                                        onClick = { onPlaySong(item.indexInContinue) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            val songCoverReq = rememberCoverImageRequest(item.song.coverUrl, rowLoader, itemWidth)
                                            var loadFailed by remember(songCoverReq) { mutableStateOf(false) }
                                            Box(
                                                Modifier
                                                    .fillMaxSize()
                                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                if (rowLoader == null || songCoverReq == null || loadFailed) {
                                                    DefaultAlbumCover(Modifier.fillMaxSize())
                                                }
                                                if (rowLoader != null && songCoverReq != null) {
                                                    SessionArtwork(
                                                        model = songCoverReq,
                                                        imageLoader = rowLoader,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                        onSuccess = { loadFailed = false },
                                                        onError = { loadFailed = true },
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }

                                is ContinueListeningCardItem.PlaylistCard -> {
                                    val playlistTitle = item.playlist.displayName()
                                    ContinueListeningGridTile(
                                        title = playlistTitle,
                                        showChevron = true,
                                        highlighted = false,
                                        size = itemWidth,
                                        onClick = { onOpenPlaylist(item.playlist) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            PlaylistCoverArt(
                                                name = playlistTitle,
                                                customCoverUrl = item.playlist.customCoverUrl,
                                                previewCovers = item.playlist.previewCovers,
                                                isFavorite = item.playlist.kind == "favorite",
                                                loader = rowLoader,
                                                modifier = Modifier.fillMaxSize(),
                                                radius = 8.dp,
                                            )
                                        },
                                    )
                                }

                                is ContinueListeningCardItem.ArtistCard -> {
                                    val artist = item.artist.copy(coverUrl = item.artist.id?.let(artistCovers::get)
                                        ?: item.artist.coverUrl)
                                    val artistCover = artist.coverUrl?.takeIf(String::isNotBlank)
                                        ?: artist.photo?.url?.takeIf(String::isNotBlank)
                                        ?: artist.thumbnailUrl?.takeIf(String::isNotBlank)
                                    ContinueListeningGridTile(
                                        title = item.artist.name,
                                        showChevron = true,
                                        highlighted = false,
                                        size = itemWidth,
                                        onClick = { onOpenArtist(item.artist) },
                                        modifier = Modifier.testTag(item.testTag),
                                        artwork = {
                                            val artistCoverReq = rememberCoverImageRequest(artistCover, rowLoader, itemWidth)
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
                                                if (rowLoader != null && artistCoverReq != null) {
                                                    SessionArtwork(
                                                        model = artistCoverReq,
                                                        imageLoader = rowLoader,
                                                        contentDescription = null,
                                                        contentScale = ContentScale.Crop,
                                                        modifier = Modifier.fillMaxSize(),
                                                    )
                                                }
                                            }
                                        },
                                    )
                                }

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
    val fontSp = lerp(13.0f, 17.5f, t)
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
    playing: Boolean = false,
    buffering: Boolean = false,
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
            if (highlighted) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(Color.White),
                )
                Spacer(Modifier.width(6.dp))
            }
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium.copy(
                    fontSize = metrics.fontSize,
                    lineHeight = metrics.lineHeight,
                    fontWeight = if (highlighted) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = if (highlighted) Color.White else Color.White.copy(alpha = 0.90f),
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
                style = MaterialTheme.typography.headlineMedium,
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
            style = MaterialTheme.typography.headlineMedium,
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
            ActionIcon(
                icon = ClientIcons.Play,
                description = stringResource(R.string.ft_play_all),
                onClick = playAll,
                modifier = if (playAllTag != null) Modifier.testTag(playAllTag) else Modifier,
            )
        }
    }
    if (stackActions) {
        Column(
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 20.dp, bottom = 4.dp),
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
            Modifier.fillMaxWidth().padding(start = 12.dp, end = 8.dp, top = 20.dp, bottom = 6.dp),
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
            .clip(RoundedCornerShape(8.dp))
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
            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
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
private fun AlbumArtwork(album: Album, loader: ImageLoader?, modifier: Modifier, radius: Dp = 8.dp) {
    val coverReq = rememberCoverImageRequestPx(album.coverUrl, loader, PlayerPrewarmArtworkPx)
    var loadFailed by remember(coverReq) { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (loader == null || coverReq == null || loadFailed) {
            DefaultAlbumCover(Modifier.fillMaxSize())
        }
        if (loader != null && coverReq != null) {
            SessionArtwork(
                model = coverReq,
                imageLoader = loader,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { loadFailed = false },
                onError = { loadFailed = true },
            )
        }
    }
}

internal enum class ShelfSkeletonKind { ARTIST_CIRCLES, SQUARE_CARDS, SONG_ROWS }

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
private fun ContinueListeningSkeleton(layout: ContinueListeningShelfLayout) {
    val pulseAlphaState = rememberSkeletonPulseAlphaState()
    val baseTone = MaterialTheme.colorScheme.surfaceVariant
    val corner = remember(layout.itemWidth) { resolveContinueListeningTileMetrics(layout.itemWidth).cornerRadius }
    val shape = RoundedCornerShape(corner)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = layout.pageMargin)
            .graphicsLayer { alpha = pulseAlphaState.value }
            .testTag("home_continue_loading"),
        verticalArrangement = Arrangement.spacedBy(layout.spacing),
    ) {
        repeat(layout.rows) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(layout.spacing),
            ) {
                repeat(layout.columns) {
                    Box(
                        Modifier
                            .size(layout.itemWidth)
                            .clip(shape)
                            .background(baseTone),
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShelfLoading(
    width: Dp,
    kind: ShelfSkeletonKind = ShelfSkeletonKind.SQUARE_CARDS,
    availableWidth: Dp = Dp.Unspecified,
) {
    val pulseAlphaState = rememberSkeletonPulseAlphaState()
    val baseTone = MaterialTheme.colorScheme.surfaceVariant
    val subTone = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    val pulseLayer = Modifier.graphicsLayer { alpha = pulseAlphaState.value }
    when (kind) {
        ShelfSkeletonKind.ARTIST_CIRCLES -> {
            val count = if (availableWidth != Dp.Unspecified && availableWidth >= 700.dp) 6 else 3
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).then(pulseLayer).testTag("home_loading"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(count) {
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
            val isWide = availableWidth != Dp.Unspecified && availableWidth >= 700.dp
            if (isWide) {
                val columnWidth = ((availableWidth - 32.dp) * 0.40f).coerceIn(300.dp, 440.dp)
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp)
                        .then(pulseLayer)
                        .testTag("home_loading"),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    repeat(3) {
                        Column(
                            Modifier.width(columnWidth),
                            verticalArrangement = Arrangement.spacedBy(22.dp),
                        ) {
                            repeat(4) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                ) {
                                    Box(Modifier.size(56.dp).clip(RoundedCornerShape(10.dp)).background(baseTone))
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Box(Modifier.fillMaxWidth(0.64f).height(14.dp).clip(CircleShape).background(baseTone))
                                        Box(Modifier.fillMaxWidth(0.40f).height(11.dp).clip(CircleShape).background(subTone))
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).then(pulseLayer).testTag("home_loading"),
                    verticalArrangement = Arrangement.spacedBy(22.dp),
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
        }
        ShelfSkeletonKind.SQUARE_CARDS -> {
            val count = if (availableWidth != Dp.Unspecified && availableWidth >= 700.dp) 5 else 2
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).then(pulseLayer).testTag("home_loading"),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                repeat(count) {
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
