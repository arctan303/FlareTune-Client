package com.arcinks.flaretune.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.data.AppLanguage
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.data.AppThemeMode
import com.arcinks.flaretune.data.AppUpdateError
import com.arcinks.flaretune.data.AppUpdateRelease
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.BluetoothLyricsMode
import com.arcinks.flaretune.data.ServerCompatNotice
import com.arcinks.flaretune.data.ListeningPreferences
import com.arcinks.flaretune.data.ListeningPreferenceChange
import com.arcinks.flaretune.data.PlayedCollectionType
import com.arcinks.flaretune.data.SearchEntity
import com.arcinks.flaretune.data.SavedAccountSummary
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.playback.SleepTimerState
import kotlinx.coroutines.flow.StateFlow

enum class AppUpdateStatus {
    IDLE,
    CHECKING,
    UP_TO_DATE,
    NO_RELEASE_FOUND,
    AVAILABLE,
    DOWNLOADING,
    READY_TO_INSTALL,
    INSTALL_PERMISSION_REQUIRED,
    FAILED,
}

data class LyricCandidateSession(
    val songId: String,
    val query: LyricSearchQuery,
    val workspace: LyricWorkspace,
    val results: LyricCandidateSearchResult,
    internal val ownerGeneration: Long,
)

data class AppUpdateState(
    val currentVersion: String = "",
    val status: AppUpdateStatus = AppUpdateStatus.IDLE,
    val includePrereleases: Boolean = false,
    val dialogVisible: Boolean = false,
    val availableRelease: AppUpdateRelease? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val downloadedApkPath: String? = null,
    val errorKind: AppUpdateError? = null,
)

enum class ImageCacheClearResult { CLEARING, CLEARED, FAILED, UNAVAILABLE }

enum class ClientScreen { RESTORING, CONNECT, CHANGE_PASSWORD, LIBRARY }
enum class ConnectStep { INSTANCE, CREDENTIALS }
enum class LibraryTab { CATALOG, FAVORITES, ALBUMS }
enum class MainDestination { HOME, DISCOVER, SEARCH, LIBRARY }

data class PlaybackSnapshot(
    val current: Song? = null,
    val queue: List<Song> = emptyList(),
    val currentIndex: Int = -1,
    val playing: Boolean = false,
    val buffering: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val shuffle: Boolean = false,
    val repeatMode: Int = 2,
    val failed: Boolean = false,
    val previousQueueIndex: Int? = null,
    val nextQueueIndex: Int? = null,
)

data class ClientUiState(
    val screen: ClientScreen = ClientScreen.RESTORING,
    val instanceUrl: String = "",
    val username: String = "",
    val accountName: String = "",
    val isAdmin: Boolean = false,
    val avatarUrl: String? = null,
    val avatarRevision: Long = 0L,
    val profileBusy: Boolean = false,
    val profileNotice: ClientNotice? = null,
    val savedAccounts: List<SavedAccountSummary> = emptyList(),
    val restrictedAccount: SavedAccountSummary? = null,
    val addingAccount: Boolean = false,
    val splashNonce: Int = 0,
    val keepScreenOnEnabled: Boolean = true,
    val showSourceBadges: Boolean = true,
    val themeMode: AppThemeMode = AppThemeMode.SYSTEM,
    val surfaceStyle: AppSurfaceStyle = AppSurfaceStyle.FROSTED,
    val appLanguage: AppLanguage = AppLanguage.SYSTEM,
    val languageChangeToken: Long = 0L,
    val bluetoothLyricsMode: BluetoothLyricsMode = BluetoothLyricsMode.OFF,
    val imageCacheClearResult: ImageCacheClearResult? = null,
    val busy: Boolean = false,
    val notice: ClientNotice? = null,
    val tab: LibraryTab = LibraryTab.CATALOG,
    val query: String = "",
    val songs: List<Song> = emptyList(),
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val destination: MainDestination = MainDestination.HOME,
    val navigationIdentity: String? = null,
    val playbackReady: Boolean = true,
    val albums: List<Album> = emptyList(),
    val albumsLoading: Boolean = false,
    val albumsLoadingMore: Boolean = false,
    val albumsHasMore: Boolean = false,
    val albumsNotice: ClientNotice? = null,
    val selectedAlbum: Album? = null,
    val albumSongs: List<Song> = emptyList(),
    val albumLoading: Boolean = false,
    val albumNotice: ClientNotice? = null,
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val translationEnabled: Boolean = false,
    val translationNotice: ClientNotice? = null,
    val playlists: List<PlaylistSummary> = emptyList(),
    val playlistsLoading: Boolean = false,
    val playlistsNotice: ClientNotice? = null,
    val selectedPlaylist: PlaylistSummary? = null,
    val playlistSongs: List<Song> = emptyList(),
    val playlistLoading: Boolean = false,
    val playlistNotice: ClientNotice? = null,
    val favoriteSongs: List<Song> = emptyList(),
    val latestFavoriteCoverUrl: String? = null,
    val favoritesLoading: Boolean = false,
    val favoritesNotice: ClientNotice? = null,
    val playHistory: List<Song> = emptyList(),
    val accountHistorySynced: Boolean = false,
    val historyNotice: ClientNotice? = null,
    val queueRestoring: Boolean = false,
    val queueNotice: ClientNotice? = null,
    val songLanguage: String = "all",
    val albumLanguage: String = "all",
    val discoverLanguage: String = "all",
    val discoverSourceFilter: String = "",
    val discoverSourceWarnings: List<SourceWarning> = emptyList(),
    val searchSourceWarnings: List<SourceWarning> = emptyList(),
    val favoriteSongIds: Set<String> = emptySet(),
    val selectedPlaylistEntries: List<PlaylistSong> = emptyList(),
    val personalLibrary: PersonalLibrary? = null,
    val personalLibraryNotice: ClientNotice? = null,
    val libraryItemMutationRef: LibraryItemRef? = null,
    val libraryMutationBusy: Boolean = false,
    val libraryMutationNotice: ClientNotice? = null,
    val libraryMutationConflict: Boolean = false,
    val libraryMutationResults: List<PlaylistTargetResult> = emptyList(),
    val libraryMutationVersion: Long = 0,
    val pickerSongs: List<Song> = emptyList(),
    val pickerQuery: String = "",
    val pickerLoading: Boolean = false,
    val pickerLoadingMore: Boolean = false,
    val pickerHasMore: Boolean = false,
    val pickerNotice: ClientNotice? = null,
    val artists: List<Artist> = emptyList(),
    val artistQuery: String = "",
    val artistsLoading: Boolean = false,
    val artistsLoadingMore: Boolean = false,
    val artistsHasMore: Boolean = false,
    val artistsNotice: ClientNotice? = null,
    val selectedArtist: Artist? = null,
    val artistSongs: List<Song> = emptyList(),
    val artistLoading: Boolean = false,
    val artistLoadingMore: Boolean = false,
    val artistHasMore: Boolean = false,
    val artistNotice: ClientNotice? = null,
    val playStats: PlayStats? = null,
    val statsLoading: Boolean = false,
    val statsNotice: ClientNotice? = null,
    val languageCounts: Map<String, Int> = emptyMap(),
    val playHistoryPlayedAt: Map<String, Long> = emptyMap(),
    val songSort: String = "desc",
    val searchAlbums: List<Album> = emptyList(),
    val searchPlaylists: List<PlaylistSummary> = emptyList(),
    val albumSearchQuery: String = "",
    val albumSearchLoading: Boolean = false,
    val albumSearchLoadingMore: Boolean = false,
    val albumSearchHasMore: Boolean = false,
    val albumSearchNotice: ClientNotice? = null,
    val artistAlbums: List<Album> = emptyList(),
    val artistGroup: ArtistGroup? = null,
    val artistSourceFilter: String = "",
    val searchSourceFilter: String = "",
    val artistGroups: List<ArtistGroup> = emptyList(),
    val artistGroupsRevision: Long = 0L,
    val artistAlbumsLoading: Boolean = false,
    val artistAlbumsLoadingMore: Boolean = false,
    val artistAlbumsHasMore: Boolean = false,
    val artistAlbumsNotice: ClientNotice? = null,
    val artistSourceWarnings: List<SourceWarning> = emptyList(),
    val discoverySongs: List<Song> = emptyList(),
    val homeLibrarySongs: List<Song> = emptyList(),
    val homeLibraryNotice: ClientNotice? = null,
    val homeLibraryLoading: Boolean = false,
    val homeHydrating: Boolean = false,
    val playlistSortMode: PlaylistSortMode = PlaylistSortMode.CUSTOM,
    val playlistSongSort: PlaylistSongSortMode = PlaylistSongSortMode.DEFAULT,
    val continueListeningSongs: List<Song> = emptyList(),
    val continueListeningPlaylists: List<PlaylistSummary> = emptyList(),
    val continueListeningArtists: List<Artist> = emptyList(),
    val homeRefreshing: Boolean = false,
    val homeRefreshNotice: ClientNotice? = null,
    val homeListeningSnapshotRevision: Long = 0,
    val spotlightArtist: SpotlightArtist? = null,
    val discoveryLoading: Boolean = false,
    val discoveryNotice: ClientNotice? = null,
    val recentSearches: List<SearchEntity> = emptyList(),
    val recentSearchTerms: List<String> = emptyList(),
    val searchHistoryNotice: ClientNotice? = null,
    val visitedArtists: List<VisitedArtist> = emptyList(),
    val playedCollections: List<PlayedCollection> = emptyList(),
    val queueSnapshots: List<QueueSnapshot> = emptyList(),
    val playbackFeedback: PlaybackFeedbackEvent? = null,
    val libraryRefreshing: Boolean = false,
    val libraryRefreshFeedback: LibraryRefreshFeedback? = null,
    val connectStep: ConnectStep = ConnectStep.INSTANCE,
    val googleStatusProbeFailed: Boolean = false,
    val googleLoginEnabled: Boolean = false,
    val googleNativeLoginEnabled: Boolean = false,
    val googleAuthLaunchUrl: String? = null,
    val appUpdate: AppUpdateState = AppUpdateState(),
    val serverVersion: String? = null,
    val serverCompatNotice: ServerCompatNotice? = null,
    val audioSettings: AudioPlaybackSettings = AudioPlaybackSettings(),
    val musicSources: List<MusicSource> = emptyList(),
    val listeningPreferences: ListeningPreferences = ListeningPreferences(),
    val listeningPreferencesBusy: Boolean = false,
    val listeningPreferencesLocal: Boolean = false,
    val listeningPreferencesNotice: ClientNotice? = null,
    val audioSettingsNotice: ClientNotice? = null,
    val crashLogNotice: ClientNotice? = null,
    val crashLogAvailable: Boolean = false,
    val syncedQueueSourceLabel: String? = null,
)

internal fun ClientNotice?.browseNotice(): ClientNotice? =
    takeUnless { it == ClientNotice.NETWORK || it == ClientNotice.NOT_READY }

/** 自动加载遇到硬失败时停止触发，改由列表尾部原位重试；部分来源告警与分页上限不算失败。 */
internal fun ClientNotice?.blocksAutoLoadMore(): Boolean =
    this != null && this != ClientNotice.SOME_SOURCES_UNAVAILABLE && this != ClientNotice.PAGE_LIMIT

enum class PlaylistSortMode { CUSTOM, RECENTLY_UPDATED, NAME, TRACK_COUNT }

enum class PlaylistSongSortMode { DEFAULT, TITLE, ARTIST, DURATION, REVERSED }

enum class PlaybackFeedbackKind {
    PLAYED_SINGLE_NEXT,
    PLAYED_BATCH_NEXT,
    ENQUEUED_BATCH,
    FAVORITED_BATCH,
    QUEUE_RESTORED,
    QUEUE_RESTORED_PARTIAL,
    TRACK_UNAVAILABLE,
    TRACK_SKIPPED,
    FAVORITE_NEEDS_NETWORK,
    NETWORK_REQUIRED,
    QUEUE_RESTORE_UNAVAILABLE,
}

data class PlaybackFeedbackEvent(
    val id: Long,
    val kind: PlaybackFeedbackKind,
    val omittedCount: Int = 0,
)

enum class LibraryRefreshSection { LOCAL, PLAYLISTS, CATALOG, DETAIL, LISTENING }

data class LibraryRefreshFeedback(val id: Long, val offline: Boolean, val failed: Set<LibraryRefreshSection>)

data class VisitedArtist(
    val id: String? = null,
    val name: String,
    val source: String = "local",
    val visitedAtMs: Long,
    val coverUrl: String? = null,
) {
    val key: String
        get() {
            val cleanId = id?.trim()?.takeIf(String::isNotBlank)
            return if (cleanId != null) "id:$cleanId"
            else "name:${source.trim().lowercase()}:${name.trim().lowercase()}"
        }

    fun toArtist(): Artist = Artist(name = name, coverUrl = coverUrl, id = id, source = source)
}

data class PlayedCollection(
    val type: PlayedCollectionType,
    val id: String,
    val title: String,
    val subtitle: String = "",
    val trackCount: Int = 0,
    val source: String = "local",
    val kind: String = "regular",
    val playedAtMs: Long,
    val coverUrl: String? = null,
    val previewCovers: List<String> = emptyList(),
) {
    val key: String get() = "${type.name}:$id"
}

data class QueueSnapshot(
    val id: String,
    val capturedAtMs: Long,
    val sourceLabel: String = "",
    val sourceType: String = "",
    val songs: List<Song>,
    val currentIndex: Int,
) {
    val currentSong: Song? get() = songs.getOrNull(currentIndex)
}

interface ClientActions {
    fun navigate(destination: MainDestination)
    fun loadMoreAlbums()
    fun openAlbum(album: Album)
    fun closeAlbum()
    fun checkInstance(instanceUrl: String) {}
    fun editInstanceAddress() {}
    fun retryGoogleStatus() {}
    fun startGoogleLogin() {}
    fun consumeGoogleAuthLaunch() {}
    fun reportGoogleAuthLaunchFailed() {}
    fun login(instanceUrl: String, username: String, password: String)
    fun changePassword(currentPassword: String, newPassword: String)
    fun beginAddAccount() {}
    fun cancelAddAccount() {}
    fun switchAccount(accountKey: String) {}
    fun removeSavedAccount(accountKey: String) {}
    fun setSleepTimer(minutes: Int) {}
    fun setSleepTimerEndOfTrack() {}
    fun setSleepTimerFinishCurrentTrack(enabled: Boolean) {}
    fun cancelSleepTimer() {}
    fun setKeepScreenOnEnabled(enabled: Boolean) {}
    fun setShowSourceBadges(enabled: Boolean) {}
    fun setThemeMode(mode: AppThemeMode) {}
    fun setSurfaceStyle(style: AppSurfaceStyle) {}
    fun setAppLanguage(language: AppLanguage) {}
    fun setBluetoothLyricsMode(mode: BluetoothLyricsMode) {}
    fun clearImageCache() {}
    fun setAudioSettings(settings: AudioPlaybackSettings) {}
    fun setListeningPreference(change: ListeningPreferenceChange) {}
    fun exportCrashLogs() {}
    fun setIncludePrereleaseUpdates(enabled: Boolean) {}
    fun checkForAppUpdate() {}
    fun openAppUpdateDialog() {}
    fun dismissAppUpdateDialog() {}
    fun startAppUpdateDownload() {}
    fun cancelAppUpdateDownload() {}
    fun installDownloadedAppUpdate() {}
    fun dismissServerCompatNotice() {}
    fun updateDisplayName(displayName: String) {}
    fun setAccountAvatar(sourceUri: String) {}
    fun clearAccountAvatar() {}
    fun dismissProfileNotice() {}
    fun logout()
    fun search(query: String)
    fun retrySearchSongs() {}
    fun retrySearchArtists() {}
    fun retrySearchAlbums() {}
    fun selectTab(tab: LibraryTab)
    fun prepareSongCatalog() {}
    fun refresh()
    fun refreshHome() = refresh()
    fun loadMore()
    fun playSong(song: Song)
    fun togglePlay()
    fun next()
    fun previous()
    fun seekTo(positionMs: Long)
    fun toggleShuffle()
    fun cycleRepeat()
    fun setPlaybackMode(
        shuffle: Boolean,
        repeatMode: Int,
        currentShuffle: Boolean = false,
        currentRepeatMode: Int = 2,
    ) {
        if (currentShuffle != shuffle) toggleShuffle()
        var mode = currentRepeatMode.coerceIn(0, 2)
        val target = repeatMode.coerceIn(0, 2)
        var steps = 0
        while (mode != target && steps++ < 3) {
            cycleRepeat()
            mode = (mode + 1) % 3
        }
    }
    fun selectQueueItem(index: Int)
    fun retryPlayback()

    fun dismissLibraryMutationNotice() {}
    fun toggleFavorite(song: Song) {}
    fun createPlaylist(name: String, description: String = "", songIds: List<String> = emptyList()) {}
    fun updatePlaylist(playlist: PlaylistSummary, name: String, description: String) {}
    fun deletePlaylist(playlist: PlaylistSummary) {}
    fun addPlaylistSongs(playlistIds: List<String>, songIds: List<String>) {}
    fun removePlaylistSongs(songIds: List<String>) {}
    fun removePlaylistSong(playlistId: String, songId: String) = removePlaylistSongs(listOf(songId))
    fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean) {}
    fun replacePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long) {}
    fun refreshPersonalLibrary() {}
    fun selectPlaylistSort(mode: PlaylistSortMode) {}
    fun selectPlaylistSongSort(mode: PlaylistSongSortMode) {}
    fun addFavorites(songs: List<Song>) {}
    fun playSongs(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) {}
    fun playCollectionSongs(origin: ListeningOrigin?, songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false) =
        playSongs(songs, startIndex, shuffle)
    fun playSingleAsNext(song: Song, fromSearch: Boolean = false) {}
    fun playFromDiscovery(song: Song, songs: List<Song>, fromSearch: Boolean = false) = playSingleAsNext(song, fromSearch)
    fun setSecondaryOverlayActive(active: Boolean) {}
    fun dismissPlaybackFeedback(eventId: Long) {}
    fun dismissLibraryRefreshFeedback(eventId: Long) {}
    fun playPlaylist(playlist: PlaylistSummary, shuffle: Boolean = false) {}
    fun playPlaylistView(playlist: PlaylistSummary, songs: List<Song>, shuffle: Boolean = false) =
        playPlaylistSongs(playlist.id, if (shuffle) songs.shuffled() else songs)
    fun enqueuePlaylist(playlist: PlaylistSummary) {}
    fun playPlaylistSong(playlistId: String, song: Song) = playSong(song)
    fun playPlaylistSongs(playlistId: String, songs: List<Song>, startIndex: Int = 0) = playSongs(songs, startIndex)
    fun enqueuePlaylistSongs(playlistId: String, songs: List<Song>, next: Boolean = false) {
        if (next) songs.singleOrNull()?.let(::playNext) else enqueue(songs)
    }
    fun playNext(song: Song) {}
    fun playNextSongs(songs: List<Song>) {}
    fun enqueue(songs: List<Song>) {}
    fun clearQueue() {}
    fun removeHistory(songId: String) {}
    /** True only when a batch request has started. A skipped action must not await another edit's result. */
    fun removeHistorySongs(songIds: List<String>): Boolean = false
    fun clearHistory() {}
    fun removeVisitedArtist(artistKey: String) {}
    fun clearVisitedArtists() {}
    fun removePlayedCollection(collectionKey: String) {}
    fun clearPlayedCollections() {}
    fun playPlayedCollection(collection: PlayedCollection) {}
    fun openPlayedCollection(collection: PlayedCollection) {}
    fun restoreQueueSnapshot(snapshotId: String) {}
    fun removeQueueSnapshot(snapshotId: String) {}
    fun clearQueueSnapshots() {}
    fun setPlaylistCover(playlist: PlaylistSummary, sourceUri: String) {}
    fun setPlaylistCoverForOwner(playlist: PlaylistSummary, sourceUri: String, expectedOwner: String) {
        setPlaylistCover(playlist, sourceUri)
    }
    fun clearPlaylistCover(playlist: PlaylistSummary) {}
    fun searchPlaylistSongs(query: String) {}
    fun loadMorePlaylistSongs() {}
    fun closePlaylistSongPicker() {}
    fun refreshArtists(query: String = "") {}
    fun loadMoreArtists() {}
    fun openArtist(artist: Artist) {}
    fun selectArtistSourceFilter(source: String) {}
    fun refreshMusicSources() {}
    suspend fun loadArtistGroups(): ArtistGroupList = error("Artist groups unavailable")
    suspend fun loadArtistGroupCandidates(query: String): ArtistGroupCandidates = error("Artist groups unavailable")
    suspend fun createArtistGroup(
        expectedRevision: Long,
        memberIds: List<String>,
        name: String? = null,
        aliases: List<String> = emptyList(),
    ): ArtistGroupMutation = error("Artist groups unavailable")
    suspend fun updateArtistGroup(
        groupId: String,
        expectedRevision: Long,
        name: String? = null,
        aliases: List<String>? = null,
    ): ArtistGroupMutation = error("Artist groups unavailable")
    suspend fun dissolveArtistGroup(groupId: String, expectedRevision: Long): Unit =
        error("Artist groups unavailable")
    suspend fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation =
        error("Artist groups unavailable")
    suspend fun removeArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation =
        error("Artist groups unavailable")
    suspend fun loadArtistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace = error("Artist photos unavailable")
    suspend fun loadArtistPhotoCandidates(artistId: String, query: String? = null): List<ArtistPhotoCandidate> =
        error("Artist photos unavailable")
    suspend fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult =
        error("Artist photos unavailable")
    suspend fun selectArtistPhoto(artistId: String, candidate: ArtistPhotoCandidate, expectedRevision: Long): ArtistPhotoWorkspace =
        error("Artist photos unavailable")
    suspend fun loadCatalogArtist(artistId: String): CatalogArtistDetail = error("Catalog admin unavailable")
    suspend fun saveCatalogArtistDisplayName(artistId: String, displayName: String, expectedUpdatedAt: String): CatalogArtistDetail =
        error("Catalog admin unavailable")
    suspend fun loadCatalogTrack(trackId: String): CatalogTrackDetail = error("Catalog admin unavailable")
    suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song = error("Catalog admin unavailable")
    suspend fun searchLocalCatalogArtists(query: String): List<CatalogEntityCandidate> = emptyList()
    suspend fun searchLocalCatalogAlbums(query: String): List<CatalogEntityCandidate> = emptyList()
    suspend fun createLocalCatalogArtist(name: String): CatalogEntityCandidate = error("Catalog admin unavailable")
    suspend fun createLocalCatalogAlbum(title: String, artistId: String? = null): CatalogEntityCandidate =
        error("Catalog admin unavailable")
    suspend fun uploadCatalogCover(bytes: ByteArray, mimeType: String): String = error("Catalog admin unavailable")
    fun closeArtist() {}
    fun loadMoreArtistSongs() {}
    fun refreshPlayStats() {}
    fun searchAlbums(query: String) {}
    fun loadMoreSearchAlbums() {}
    fun selectSearchSourceFilter(source: String) {}
    fun loadMoreArtistAlbums() {}
    fun selectSongSort(sort: String) {}
    fun refreshDiscovery() {}
    fun openRecentSearch(entry: SearchEntity) {}
    fun removeRecentSearch(entry: SearchEntity) {}
    fun clearRecentSearches() {}
    fun removeRecentSearchTerm(term: String) {}
    fun clearRecentSearchTerms() {}
    fun clearRecentSearchHistory() {
        clearRecentSearches()
        clearRecentSearchTerms()
    }
    fun removeQueueItem(index: Int) {}
    fun removeQueueItemIfUnchanged(index: Int, expectedQueue: List<Song>): Boolean {
        removeQueueItem(index)
        return true
    }
    fun moveQueueItemIfUnchanged(fromIndex: Int, toIndex: Int, expectedQueue: List<Song>): Boolean {
        moveQueueItem(fromIndex, toIndex)
        return true
    }
    fun moveQueueItem(fromIndex: Int, toIndex: Int) {}
    fun retryQueueRestore() {}
    fun toggleTranslation() {}
    fun setTranslationEnabled(enabled: Boolean) {}
    fun retryLyrics() {}
    suspend fun refreshPublishedLyrics(song: Song) { throw com.arcinks.flaretune.data.ApiFailure(com.arcinks.flaretune.data.Failure.REQUEST) }
    suspend fun rescrapeLyrics(song: Song) { throw com.arcinks.flaretune.data.ApiFailure(com.arcinks.flaretune.data.Failure.REQUEST) }
    suspend fun searchLyricCandidates(song: Song, query: LyricSearchQuery): LyricCandidateSession =
        throw ApiFailure(Failure.REQUEST)
    suspend fun inspectLyricCandidates(
        song: Song,
        session: LyricCandidateSession,
        candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> = throw ApiFailure(Failure.REQUEST)
    suspend fun applyLyricCandidate(song: Song, session: LyricCandidateSession, candidate: LyricCandidate) {
        throw ApiFailure(Failure.REQUEST)
    }
    fun requestLyricTranslation() {}
    suspend fun loadLyricTimeline(song: Song): LyricTimeline =
        throw com.arcinks.flaretune.data.ApiFailure(com.arcinks.flaretune.data.Failure.REQUEST)
    suspend fun saveLyricTimeline(song: Song, deltaMs: Int, etag: String): LyricTimelineSave =
        throw com.arcinks.flaretune.data.ApiFailure(com.arcinks.flaretune.data.Failure.REQUEST)
    fun refreshPlaylists() {}
    fun openPlaylist(playlist: PlaylistSummary) {}
    fun closePlaylist() {}
    fun refreshPlaylist() {}
    fun refreshFavorites() {}
    fun playFavorites() {}
    fun playHistorySong(song: Song) { playSong(song) }
    fun selectSongLanguage(language: String) {}
    fun selectAlbumLanguage(language: String) {}
    fun selectDiscoverLanguage(language: String) {}
    fun selectDiscoverSourceFilter(source: String) {}
}

internal val LocalPlaybackPositionMs = staticCompositionLocalOf<StateFlow<Long>?> { null }

@Composable
internal fun rememberPlaybackPositionMsState(fallbackPositionMs: Long): State<Long> {
    val flow = LocalPlaybackPositionMs.current
    return flow?.collectAsState() ?: rememberUpdatedState(fallbackPositionMs)
}

internal val LocalSleepTimer = staticCompositionLocalOf<StateFlow<SleepTimerState>?> { null }

@Composable
internal fun rememberSleepTimerState(): State<SleepTimerState> {
    val flow = LocalSleepTimer.current
    return flow?.collectAsState() ?: rememberUpdatedState(SleepTimerState())
}

internal val LocalLyricState = staticCompositionLocalOf<StateFlow<LyricState>?> { null }

@Composable
internal fun rememberLyricState(fallback: LyricState = LyricState()): State<LyricState> {
    val flow = LocalLyricState.current
    return flow?.collectAsState() ?: rememberUpdatedState(fallback)
}
