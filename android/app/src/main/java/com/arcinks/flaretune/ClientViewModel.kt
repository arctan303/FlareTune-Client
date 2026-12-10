package com.arcinks.flaretune

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import android.net.Uri
import coil.ImageLoader
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.playback.SleepTimerState
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.offline.OfflineBrowsingSnapshot
import com.arcinks.flaretune.offline.CatalogSlice
import com.arcinks.flaretune.offline.OfflineMediaRepository
import com.arcinks.flaretune.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

class ClientViewModel(
    private val connections: Connections,
    private val player: PlaybackGateway,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val history: PlaybackHistoryRepository? = null,
    private val queueRepository: PlaybackQueueRepository? = null,
    private val translationPreferences: TranslationPreferences? = null,
    private val coverImageProcessor: CoverImageProcessor? = null,
    private val searchHistoryStore: SearchHistoryStore? = null,
    private val discoveryCache: DiscoveryCache? = null,
    private val savedStateHandle: SavedStateHandle? = null,
    private val systemMediaFavorites: SystemMediaFavoriteChanges? = null,
    private val historyExtras: ListeningHistoryExtrasRepository? = null,
    private val playlistPreferences: PlaylistPreferencesStore? = null,
    private val appUpdater: AppUpdateRepository? = null,
    private val appUpdateInstaller: AppUpdateInstaller? = null,
    private val appVersionName: String = BuildConfig.VERSION_NAME,
    private val appLanguagePreferences: AppLanguagePreferences? = null,
    private val offlineMedia: OfflineMediaRepository? = null,
    private val hasCrashLogs: () -> Boolean = { false },
    private val shareCrashLogs: suspend () -> Boolean = { false },
    private val accountSyncClock: () -> Long = System::currentTimeMillis,
    private val checkpointStore: PlaybackCheckpointStore? = null,
) : ViewModel(), ClientActions {
    private val navigation = ClientNavigationState(savedStateHandle)
    private var translationEnabled = false
    private var keepScreenOnEnabled = true
    private var themeMode = AppThemeMode.SYSTEM
    private var appLanguage = AppLanguage.SYSTEM
    private var translationRevision = 0L
    private var appLanguageRevision = 0L
    private var languageChangeToken = 0L
    private var bluetoothLyricsMode = BluetoothLyricsMode.OFF
    private var includePrereleaseUpdates = false
    private val preferenceMutex = Mutex()
    private var keepScreenRevision = 0L
    private var themeModeRevision = 0L
    private var bluetoothLyricsRevision = 0L
    private var includePrereleaseRevision = 0L
    private var appUpdateRevision = 0L
    private var appUpdateJob: Job? = null
    private var checkpointSyncJob: Job? = null
    private var checkpointDebounceJob: Job? = null
    private var checkpointResumeJob: Job? = null
    private var lastSyncedCheckpointKey: String? = null
    private var lastObservedCheckpointFingerprint: String? = null
    private var syncedQueueFingerprint: String? = null
    private var pendingRestoredFingerprint: String? = null
    private var initialCheckpointSyncCompleted: Boolean = false
    private var lastPlaybackPlaying: Boolean = false
    private val fallbackCheckpointDeviceId: String by lazy { "android-${java.util.UUID.randomUUID()}" }
    private var appUpdateState = AppUpdateState(
        currentVersion = appVersionName,
        includePrereleases = includePrereleaseUpdates,
    )
    private var addingAccount = false
    private var downloadRequestId = 0L
    private var downloadRequestJob: Job? = null
    private var downloadIntent: PendingDownload? = null
    private var fullRefreshJob: Job? = null
    private var refreshFeedbackId = 0L
    private val favoritePublisher = Any()
    private var offlineConnectionJob: Job? = null
    private var browsing = OfflineBrowsingSnapshot()
    private val browsingWrites = Mutex()
    private var browseDetailJob: Job? = null
    private var browseDetailPlaylistId: String? = null
    private val deletedPlaylistIds = mutableSetOf<String>()
    private var pendingPersonalSync = false
    private var pendingConnectedReload = false
    private var lastBrowsingRecheck: Long? = null
    private val mutable = MutableStateFlow(
        if (offlineMedia == null) freshUi()
        else freshUi(instanceUrl = "", accounts = Result.success(emptyList()), crashLogAvailable = false),
    )
    val state: StateFlow<ClientUiState> = mutable
    private val mutablePlaybackPositionMs = MutableStateFlow(player.state.value.positionMs.coerceAtLeast(0L))
    val playbackPositionMs: StateFlow<Long> = mutablePlaybackPositionMs
    val sleepTimerFlow: StateFlow<SleepTimerState> get() = player.sleepTimerFlow
    val imageLoader: ImageLoader? get() = player.imageLoader
    private val ownsLyricsCoordinator = player.sharedLyricsCoordinator == null
    private val lyrics: LyricsCoordinator = player.sharedLyricsCoordinator ?: LyricsCoordinator(viewModelScope, ioDispatcher)
    val lyricStateFlow: StateFlow<LyricState> get() = lyrics.state
    private var identity = 0L
    private var splashNonce = 0
    private val searchMutex = Mutex()
    private var discoveryRevision = 0L
    private var discoveryJob: Job? = null
    private var discoveryCheckedDate: String? = null
    private var mutationJob: Job? = null
    private var albumSearchRevision = 0L
    private var albumSearchOffset = 0
    private var albumSearchCursor: String? = null
    private var albumSearchJob: Job? = null
    private var pendingCreate: Pair<Triple<String, String, List<String>>, String>? = null
    private var pickerRevision = 0L
    private var pickerOffset = 0
    private var pickerJob: Job? = null
    private var artistsRevision = 0L
    private var artistsOffset = 0
    private var artistsCursor: String? = null
    private var artistsJob: Job? = null
    private var artistRevision = 0L
    private var artistOffset = 0
    private var artistCursor: String? = null
    private var artistJob: Job? = null
    private var artistReopenJob: Job? = null
    private var pendingArtistVisitId: String? = null
    private var artistLinksJob: Job? = null
    private var artistLinksRevision = -1L
    private var artistAlbumsOffset = 0
    private var artistAlbumsRevision = 0L
    private var artistAlbumsJob: Job? = null
    private var statsRevision = 0L
    private var statsJob: Job? = null
    private var requestRevision = 0L
    private var requestJob: Job? = null
    private var offset = 0
    private var songsNextCursor: String? = null
    private var retrySongContinuation = false
    private var songSourceGap = false
    private val songPages = BrowsePages(Song::id)
    private val albumPages = BrowsePages(Album::id)
    private val albumSearchPages = BrowsePages(Album::id)
    private val artistPages = BrowsePages { artist: Artist -> artist.libraryRef().key }
    private val artistSongPages = BrowsePages(Song::id)
    private val artistAlbumPages = BrowsePages(Album::id)
    private var homeLibraryRevision = 0L
    private var homeLibraryJob: Job? = null
    private var accountSyncJob: Job? = null
    private var homeRefreshJob: Job? = null
    private var homeRefreshRun: LibraryRefresh? = null
    private var homeStatsJob: Job? = null
    private var lastSyncAttemptAtMs = 0L
    private var accountSyncEpoch = 0
    private val attemptedCatalogSlices = mutableMapOf<String, Int>()
    private var attemptedLibraryEpoch = -1
    private var lastLoadedSearchQuery: String? = null
    private var homeListeningLoaded = false
    private var continueAutoAttemptEpoch = -1
    private var albumOffset = 0
    private var albumCursor: String? = null
    private var albumRevision = 0L
    private var detailRevision = 0L
    private var albumJob: Job? = null
    private var detailJob: Job? = null
    private var playlistsRevision = 0L
    private var playlistsJob: Job? = null
    private var personalLibraryJob: Job? = null
    private var personalLibraryRequest = 0L
    private var personalLibraryUnsupported = false
    private var playlistRevision = 0L
    private var playlistJob: Job? = null
    private var favoritesRevision = 0L
    private var favoritesJob: Job? = null
    // Per-connection monotonic facts: UI list metadata may arrive out of order.
    private var favoriteOwner: ActiveConnection? = null
    private var knownFavoriteSummary: PlaylistSummary? = null
    private var knownFavoriteDetail: PlaylistDetail? = null
    private var playRevision = 0L
    private var playJob: Job? = null
    private var historyJob: Job? = null
    private var queueRestoreJob: Job? = null
    private var queueRestoreRevision = 0L
    private var queueNoticeJob: Job? = null
    private var queueRestoreNotice: ClientNotice? = null
    private var startupPreviewPlayback: PlaybackSnapshot? = null
    private var playOnRestoreComplete = false
    private var homeHydrationJob: Job? = null
    private var historyEntries: List<HistoryEntry> = emptyList()
    private val historySongs = mutableMapOf<String, Song>()
    private val historyResolved = mutableSetOf<String>()
    private val historyResolveFailures = mutableMapOf<String, ClientNotice>()
    private var historyActionNotice: ClientNotice? = null
    private var historyExtrasSnapshot = ListeningHistoryExtrasSnapshot()
    private val artistCoverCache = mutableMapOf<String, String>()
    private val artistPhotoCache = LinkedHashMap<String, Pair<Long, ArtistPhoto?>>()
    private val artistPhotoRequests = mutableMapOf<String, Deferred<ArtistPhoto?>>()
    private val artistPhotoSlots = Semaphore(2)
    private val collectionCoverCache = mutableMapOf<String, String>()
    private val collectionPreviewCoversCache = mutableMapOf<String, List<String>>()
    private val snapshotSongCache = mutableMapOf<String, Song>()
    private var activeQueueOriginType: String = "queue"
    private var activeQueueOriginLabel: String = ""
    private var snapshotNonce: Long = 0L
    private var homeSnapshotEpoch = 0L
    private var homeContinueLocked = false
    private var homeHistoryPreviewLocked = false
    private var recentStatsRevision = 0L
    private var recentStatsJob: Job? = null
    private var recentPlayStats: PlayStats? = null
    private var recentDayPlayStats: PlayStats? = null
    private var continueSearchSongs: List<Song> = emptyList()
    private var continueSearchReady = searchHistoryStore == null
    private var continueSearchRevision = 0L
    private var continueSearchJob: Job? = null
    private var recentStatsReady = false
    private var allStatsReady = false
    private var favoritesReadyForContinue = false
    private var confirmedSearchHistory = SearchHistorySnapshot()
    private val pendingSearchHistoryEdits = linkedMapOf<Long, (SearchHistorySnapshot) -> SearchHistorySnapshot>()
    private var nextSearchHistoryEdit = 0L
    private var homeContinueFailure: ClientNotice? = null
    private var playlistsLoadedOnce = false
    private var favoritesLoadedOnce = false
    private var profileRevision = 0L
    private var profileJob: Job? = null
    private var instanceProbeRevision = 0L
    private var instanceProbeJob: Job? = null
    private var pendingGoogleOrigin: String? = savedStateHandle?.get<String>(KEY_GOOGLE_ORIGIN)
    private var pendingGoogleVerifier: String? = savedStateHandle?.get<String>(KEY_GOOGLE_VERIFIER)
    private var pendingGoogleStartedAtMs: Long? = savedStateHandle?.get<Long>(KEY_GOOGLE_STARTED_AT)
    private var exchangingGoogleCode = false

    private fun freshUi(
        screen: ClientScreen = ClientScreen.RESTORING,
        instanceUrl: String = connections.lastOrigin,
        username: String = "",
        accountName: String = "",
        avatarUrl: String? = null,
        avatarRevision: Long = 0L,
        busy: Boolean = false,
        notice: ClientNotice? = null,
        translationEnabled: Boolean = this.translationEnabled,
        playback: PlaybackSnapshot = PlaybackSnapshot(),
        navigationIdentity: String? = null,
        playbackReady: Boolean = false,
        connectStep: ConnectStep = if (username.isNotBlank() && instanceUrl.isNotBlank()) ConnectStep.CREDENTIALS else ConnectStep.INSTANCE,
        googleLoginEnabled: Boolean = false,
        googleNativeLoginEnabled: Boolean = false,
        accounts: Result<List<SavedAccountSummary>> = runCatching { connections.savedAccounts },
        crashLogAvailable: Boolean = hasCrashLogs(),
    ): ClientUiState {
        return ClientUiState(
            screen = screen, instanceUrl = instanceUrl, username = username, accountName = accountName,
            avatarUrl = avatarUrl, avatarRevision = avatarRevision,
            busy = busy, notice = notice ?: if (accounts.isFailure) ClientNotice.STORAGE_FAILED else null,
            translationEnabled = translationEnabled, playback = playback,
            navigationIdentity = navigationIdentity, playbackReady = playbackReady,
            savedAccounts = accounts.getOrDefault(emptyList()), addingAccount = addingAccount,
            splashNonce = splashNonce,
            keepScreenOnEnabled = keepScreenOnEnabled,
            themeMode = themeMode,
            appLanguage = appLanguage,
            languageChangeToken = languageChangeToken,
            bluetoothLyricsMode = bluetoothLyricsMode,
            appUpdate = appUpdateState,
            connectStep = connectStep,
            googleLoginEnabled = googleLoginEnabled,
            googleNativeLoginEnabled = googleNativeLoginEnabled,
            offline = (offlineMedia?.state?.value ?: OfflineLibraryState()).withoutActiveCatalog(),
            audioSettings = player.audioSettings.value,
            crashLogAvailable = crashLogAvailable,
        )
    }

    private data class StartupAccountUi(
        val accounts: Result<List<SavedAccountSummary>>,
        val lastOrigin: String,
        val selected: SavedAccountSummary?,
        val crashLogAvailable: Boolean,
    )

    private suspend fun readStartupAccountUi(): StartupAccountUi = withContext(ioDispatcher) {
        val accounts = runCatching { connections.savedAccounts }
        val saved = accounts.getOrDefault(emptyList())
        val selectedKey = if (saved.isEmpty()) null else connections.selectedAccountKey
        StartupAccountUi(accounts, connections.lastOrigin,
            saved.firstOrNull { it.accountKey == selectedKey }, hasCrashLogs())
    }

    private fun savePendingGoogleAuth(origin: String, verifier: String) {
        val now = System.currentTimeMillis()
        pendingGoogleOrigin = origin
        pendingGoogleVerifier = verifier
        pendingGoogleStartedAtMs = now
        savedStateHandle?.set(KEY_GOOGLE_ORIGIN, origin)
        savedStateHandle?.set(KEY_GOOGLE_VERIFIER, verifier)
        savedStateHandle?.set(KEY_GOOGLE_STARTED_AT, now)
    }

    private fun clearPendingGoogleAuth() {
        pendingGoogleOrigin = null
        pendingGoogleVerifier = null
        pendingGoogleStartedAtMs = null
        savedStateHandle?.remove<String>(KEY_GOOGLE_ORIGIN)
        savedStateHandle?.remove<String>(KEY_GOOGLE_VERIFIER)
        savedStateHandle?.remove<Long>(KEY_GOOGLE_STARTED_AT)
    }

    private fun accountSummaries(): List<SavedAccountSummary> =
        runCatching { connections.savedAccounts }.getOrDefault(emptyList())

    private fun refreshSavedAccounts() {
        val accounts = runCatching { connections.savedAccounts }
        mutable.value = mutable.value.copy(savedAccounts = accounts.getOrDefault(emptyList()),
            addingAccount = addingAccount, notice = if (accounts.isFailure) ClientNotice.STORAGE_FAILED else mutable.value.notice)
    }

    private fun current(): ActiveConnection? = connections.current?.takeIf {
        mutable.value.screen == ClientScreen.LIBRARY && it.network.isActive && !it.auth.mustChangePassword
    }
    private fun valid(ticket: Long, connection: ActiveConnection) =
        ticket == identity && connections.current === connection && connection.network.isActive &&
            mutable.value.screen == ClientScreen.LIBRARY

    private fun online(connection: ActiveConnection): Boolean =
        connection.network.onlineVerified.value && (offlineMedia?.networkAvailable?.value != false)

    private fun cancelRequests() {
        downloadRequestJob?.cancel(); downloadIntent = null
        fullRefreshJob?.cancel()
        fullRefreshJob = null
        offlineConnectionJob?.cancel()
        browseDetailJob?.cancel()
        browseDetailPlaylistId = null
        deletedPlaylistIds.clear()
        pendingPersonalSync = false
        pendingConnectedReload = false
        browsing = OfflineBrowsingSnapshot()
        lastBrowsingRecheck = null
        songSourceGap = false
        songPages.clear(); albumPages.clear(); albumSearchPages.clear()
        artistPages.clear(); artistSongPages.clear(); artistAlbumPages.clear()
        requestRevision++; albumRevision++; detailRevision++
        playlistsRevision++; playlistRevision++; favoritesRevision++; playRevision++
        requestJob?.cancel(); albumJob?.cancel(); detailJob?.cancel()
        playlistsJob?.cancel(); playlistJob?.cancel(); favoritesJob?.cancel(); playJob?.cancel()
        checkpointSyncJob?.cancel(); checkpointSyncJob = null
        checkpointDebounceJob?.cancel(); checkpointDebounceJob = null
        checkpointResumeJob?.cancel(); checkpointResumeJob = null
        lastSyncedCheckpointKey = null
        lastObservedCheckpointFingerprint = null
        syncedQueueFingerprint = null
        pendingRestoredFingerprint = null
        initialCheckpointSyncCompleted = false
        lastPlaybackPlaying = false
        mutable.value = mutable.value.copy(
            syncedQueueSourceLabel = null,
        )
        personalLibraryRequest++
        personalLibraryJob?.cancel()
        personalLibraryJob = null
        personalLibraryUnsupported = false
        historyJob?.cancel()
        queueRestoreRevision++; queueRestoreJob?.cancel()
        queueNoticeJob?.cancel()
        homeHydrationJob?.cancel()
        homeHydrationJob = null
        startupPreviewPlayback = null
        playOnRestoreComplete = false
        mutationJob?.cancel(); pendingCreate = null
        pickerRevision++; pickerJob?.cancel()
        artistsRevision++; artistsJob?.cancel(); artistRevision++; artistJob?.cancel()
        pendingArtistVisitId = null
        artistLinksJob?.cancel()
        artistLinksRevision = -1L
        artistAlbumsRevision++; artistAlbumsJob?.cancel()
        statsRevision++; statsJob?.cancel(); recentStatsRevision++; recentStatsJob?.cancel()
        continueSearchRevision++; continueSearchJob?.cancel()
        albumSearchRevision++; albumSearchJob?.cancel()
        discoveryRevision++; discoveryJob?.cancel(); discoveryCheckedDate = null
        homeLibraryRevision++; homeLibraryJob?.cancel()
        accountSyncJob?.cancel(); accountSyncJob = null
        homeRefreshJob?.cancel(); homeRefreshJob = null
        homeRefreshRun = null
        homeStatsJob?.cancel(); homeStatsJob = null
        lastSyncAttemptAtMs = 0
        accountSyncEpoch = 0
        attemptedCatalogSlices.clear()
        attemptedLibraryEpoch = -1
        lastLoadedSearchQuery = null
        homeListeningLoaded = false
        continueAutoAttemptEpoch = -1
        profileRevision++; profileJob?.cancel()
        instanceProbeRevision++; instanceProbeJob?.cancel()
    }

    private fun resetPrivateData(clearHistory: Boolean = true) {
        navigation.clear()
        favoriteOwner = null
        knownFavoriteSummary = null
        knownFavoriteDetail = null
        homeSnapshotEpoch++
        homeContinueLocked = false
        homeHistoryPreviewLocked = false
        recentPlayStats = null
        recentDayPlayStats = null
        playlistsLoadedOnce = false
        favoritesLoadedOnce = false
        continueSearchSongs = emptyList()
        continueSearchReady = searchHistoryStore == null
        recentStatsReady = false
        allStatsReady = false
        favoritesReadyForContinue = false
        confirmedSearchHistory = SearchHistorySnapshot()
        pendingSearchHistoryEdits.clear()
        homeContinueFailure = null
        secondaryOverlayActive = false
        cancelRequests()
        lyrics.clear()
        queueRestoreNotice = null
        if (clearHistory) { history?.detach(); queueRepository?.detach(); historyExtras?.detach() }
        player.imageLoader?.memoryCache?.clear()
        historyEntries = emptyList()
        historySongs.clear()
        historyResolved.clear()
        historyResolveFailures.clear()
        historyActionNotice = null
        historyExtrasSnapshot = ListeningHistoryExtrasSnapshot()
        artistCoverCache.clear()
        artistPhotoRequests.values.toList().forEach { it.cancel() }
        artistPhotoRequests.clear()
        artistPhotoCache.clear()
        collectionCoverCache.clear()
        collectionPreviewCoversCache.clear()
        snapshotSongCache.clear()
        activeQueueOriginType = "queue"
        activeQueueOriginLabel = ""
    }

    private data class NavigationStateSignature(
        val screen: ClientScreen,
        val navigationIdentity: String?,
        val destination: MainDestination,
        val tab: LibraryTab,
        val query: String,
        val songLanguage: String,
        val albumLanguage: String,
        val songSort: String,
        val albumId: String?,
        val playlistId: String?,
        val artistName: String?,
        val artistId: String?,
    )

    private fun navigationStateSignature(ui: ClientUiState) = NavigationStateSignature(
        screen = ui.screen,
        navigationIdentity = ui.navigationIdentity,
        destination = ui.destination,
        tab = ui.tab,
        query = ui.query,
        songLanguage = ui.songLanguage,
        albumLanguage = ui.albumLanguage,
        songSort = ui.songSort,
        albumId = ui.selectedAlbum?.id,
        playlistId = ui.selectedPlaylist?.id,
        artistName = ui.selectedArtist?.name,
        artistId = ui.selectedArtist?.id,
    )

    private data class StartupPreferencesSnapshot(
        val translationEnabled: Boolean,
        val keepScreenOnEnabled: Boolean,
        val themeMode: AppThemeMode,
        val appLanguage: AppLanguage,
        val bluetoothLyricsMode: BluetoothLyricsMode,
        val includePrereleaseUpdates: Boolean,
    )

    private suspend fun hydrateStartupPreferences() {
        val loaded = withContext(ioDispatcher) {
            StartupPreferencesSnapshot(
                translationEnabled = runCatching { translationPreferences?.read() ?: false }.getOrDefault(false),
                keepScreenOnEnabled = runCatching { translationPreferences?.readKeepScreenOn() ?: true }.getOrDefault(true),
                themeMode = runCatching { translationPreferences?.readThemeMode() ?: AppThemeMode.SYSTEM }.getOrDefault(AppThemeMode.SYSTEM),
                appLanguage = runCatching { appLanguagePreferences?.read() ?: AppLanguage.SYSTEM }.getOrDefault(AppLanguage.SYSTEM),
                bluetoothLyricsMode = runCatching { translationPreferences?.readBluetoothLyricsMode() ?: BluetoothLyricsMode.OFF }.getOrDefault(BluetoothLyricsMode.OFF),
                includePrereleaseUpdates = runCatching { translationPreferences?.readIncludePrereleases() ?: false }.getOrDefault(false),
            )
        }
        if (translationRevision == 0L) translationEnabled = loaded.translationEnabled
        if (keepScreenRevision == 0L) keepScreenOnEnabled = loaded.keepScreenOnEnabled
        if (themeModeRevision == 0L) themeMode = loaded.themeMode
        if (appLanguageRevision == 0L) appLanguage = loaded.appLanguage
        if (bluetoothLyricsRevision == 0L) {
            bluetoothLyricsMode = loaded.bluetoothLyricsMode
            player.setBluetoothLyricsMode(bluetoothLyricsMode)
        }
        if (includePrereleaseRevision == 0L) {
            includePrereleaseUpdates = loaded.includePrereleaseUpdates
            appUpdateState = appUpdateState.copy(includePrereleases = includePrereleaseUpdates)
        }
        val currentUi = mutable.value
        val nextUi = currentUi.copy(
            translationEnabled = if (translationRevision == 0L) translationEnabled else currentUi.translationEnabled,
            keepScreenOnEnabled = if (keepScreenRevision == 0L) keepScreenOnEnabled else currentUi.keepScreenOnEnabled,
            themeMode = if (themeModeRevision == 0L) themeMode else currentUi.themeMode,
            appLanguage = if (appLanguageRevision == 0L) appLanguage else currentUi.appLanguage,
            bluetoothLyricsMode = if (bluetoothLyricsRevision == 0L) bluetoothLyricsMode else currentUi.bluetoothLyricsMode,
            appUpdate = if (includePrereleaseRevision == 0L) {
                currentUi.appUpdate.copy(includePrereleases = includePrereleaseUpdates)
            } else {
                currentUi.appUpdate
            },
        )
        if (nextUi != currentUi) mutable.value = nextUi
    }

    private val startupPreferencesJob: Job

    init {
        startupPreferencesJob = viewModelScope.launch { hydrateStartupPreferences() }
        viewModelScope.launch { player.audioSettings.collect { mutable.value = mutable.value.copy(audioSettings = it) } }
        viewModelScope.launch { player.trackFailureEvents.collect {
            if (current() != null) emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_SKIPPED)
        } }
        offlineMedia?.let { media -> viewModelScope.launch { media.state.collect(::applyOfflineLibrary) } }
        viewModelScope.launch {
            state.map(::navigationStateSignature).distinctUntilChanged().collect { saveNavigationState() }
        }
        systemMediaFavorites?.let { changes -> viewModelScope.launch {
            changes.updates.collect { update ->
                if (update.publisher === favoritePublisher || current() !== update.connection) return@collect
                if (update.detail.playlist.kind == "favorite")
                    publishPlaylist(update.detail, notifySystem = false)
            }
        } }
        viewModelScope.launch {
            player.positionMsFlow.collect { posMs ->
                val clamped = posMs.coerceAtLeast(0L)
                if (mutablePlaybackPositionMs.value != clamped) mutablePlaybackPositionMs.value = clamped
                lyrics.updatePosition(clamped)
            }
        }
        viewModelScope.launch {
            player.state.collect { snapshot ->
                if (snapshot.playing) homeHistoryPreviewLocked = true
                val effective = effectivePlaybackSnapshot(snapshot)
                val wasPlaying = lastPlaybackPlaying
                lastPlaybackPlaying = effective.playing
                val currentFingerprint = buildPlaybackCheckpointPayload(
                    effective,
                    localCheckpointDeviceId(),
                    localCheckpointDeviceLabel(),
                )?.let(::checkpointSyncFingerprint)
                val previousFingerprint = lastObservedCheckpointFingerprint
                lastObservedCheckpointFingerprint = currentFingerprint
                var clearedSyncedLabel = false
                if (syncedQueueFingerprint != null) {
                    if (pendingRestoredFingerprint != null && currentFingerprint == pendingRestoredFingerprint) {
                        pendingRestoredFingerprint = null
                    } else if (pendingRestoredFingerprint == null && currentFingerprint != syncedQueueFingerprint) {
                        syncedQueueFingerprint = null
                        clearedSyncedLabel = true
                    }
                }
                mutable.value = mutable.value.copy(
                    playback = effective,
                    syncedQueueSourceLabel = if (clearedSyncedLabel) null else mutable.value.syncedQueueSourceLabel,
                )
                mutablePlaybackPositionMs.value = effective.positionMs.coerceAtLeast(0L)
                lyrics.activate(current(), effective.current)
                lyrics.updatePosition(effective.positionMs)
                if (wasPlaying && !effective.playing && currentFingerprint != null) {
                    checkpointDebounceJob?.cancel()
                    checkpointDebounceJob = null
                    syncPlaybackCheckpointInternal()
                } else if (currentFingerprint != null &&
                    currentFingerprint != previousFingerprint &&
                    currentFingerprint != lastSyncedCheckpointKey
                ) {
                    scheduleDebouncedCheckpointSync()
                }
            }
        }
        history?.let { repository ->
            viewModelScope.launch {
                repository.state.collect { entries ->
                    if (current() == null) return@collect
                    historyEntries = entries
                    renderHistory()
                    hydrateHistory()
                }
            }
            viewModelScope.launch { repository.notice.collect {
                if (current() != null) updateHistoryNotice()
            } }
        }
        historyExtras?.let { repository ->
            viewModelScope.launch {
                repository.state.collect { extras ->
                    if (current() == null) return@collect
                    historyExtrasSnapshot = extras
                    renderHistoryExtras()
                }
            }
            viewModelScope.launch { repository.notice.collect {
                if (current() != null) updateHistoryNotice()
            } }
        }
        viewModelScope.launch {
            connections.invalidations.collect {
                // A buffered expiry from a retired connection must not reset a newer login/add flow.
                if (connections.current?.network?.isActive == true || addingAccount ||
                    ((mutable.value.screen == ClientScreen.CONNECT || mutable.value.screen == ClientScreen.RESTORING) && mutable.value.busy)) return@collect
                showExpiredSession(it)
            }
        }
        val ticket = identity
        viewModelScope.launch {
            var startup: StartupAccountUi? = null
            try {
                if (ticket != identity) return@launch
                val connection = if (offlineMedia == null) connections.restore() else connections.restoreLocal()
                if (ticket != identity) return@launch
                if (offlineMedia != null) startup = readStartupAccountUi()
                if (ticket != identity) return@launch
                if (connection == null) {
                    startupPreferencesJob.join()
                    if (ticket != identity) return@launch
                    navigation.clear()
                    val selected = if (startup != null) startup.selected
                        else accountSummaries().firstOrNull { it.accountKey == connections.selectedAccountKey }
                    val origin = selected?.origin ?: startup?.lastOrigin ?: connections.lastOrigin
                    val prefilledUsername = selected?.username ?: ""
                    mutable.value = freshUi(screen = ClientScreen.CONNECT,
                        instanceUrl = origin, username = prefilledUsername,
                        notice = if (selected?.needsReauth == true) ClientNotice.SESSION_EXPIRED else null,
                        accounts = startup?.accounts ?: runCatching { connections.savedAccounts },
                        crashLogAvailable = startup?.crashLogAvailable ?: hasCrashLogs())
                    if (prefilledUsername.isNotBlank() && origin.isNotBlank()) {
                        probeGoogleStatusQuietly(origin)
                    }
                }
                else enter(connection, ticket, startup)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket != identity) return@launch
                if (offlineMedia != null && startup == null) startup = readStartupAccountUi()
                if (ticket != identity) return@launch
                mutable.value = freshUi(screen = ClientScreen.CONNECT, notice = notice(error),
                    instanceUrl = startup?.lastOrigin ?: connections.lastOrigin,
                    accounts = startup?.accounts ?: runCatching { connections.savedAccounts },
                    crashLogAvailable = startup?.crashLogAvailable ?: hasCrashLogs())
            }
        }
    }

    private fun showExpiredSession(notice: ClientNotice) {
        identity++
        resetPrivateData()
        player.stopAndClear()
        addingAccount = false
        val selected = accountSummaries().firstOrNull { it.accountKey == connections.selectedAccountKey }
        val origin = selected?.origin ?: connections.lastOrigin
        val username = selected?.username.orEmpty()
        mutable.value = freshUi(screen = ClientScreen.CONNECT, instanceUrl = origin, username = username, notice = notice)
        if (username.isNotBlank() && origin.isNotBlank()) probeGoogleStatusQuietly(origin)
    }

    private fun enteringConnectionIsCurrent(connection: ActiveConnection, ticket: Long): Boolean {
        if (ticket != identity) return false
        val active = connections.current
        if (active === connection && connection.network.isActive) return true
        // The busy sign-in screen intentionally ignores buffered invalidations. Resolve a retired
        // connection returned for this very intent even if its invalidation arrived during the cache read.
        if (!connection.network.isActive && (active == null || active === connection)) {
            showExpiredSession(ClientNotice.SESSION_EXPIRED)
        }
        return false
    }

    private fun applyOfflineLibrary(value: OfflineLibraryState) {
        val connection = current()
        val before = mutable.value
        if (connection == null) {
            mutable.value = before.copy(offline = value.withoutActiveCatalog())
            return
        }
        val projected = (offlineMedia?.snapshot(connection) ?: value).copy(connected = online(connection))
        publishOfflineSnapshot(projected)
        if (!projected.connected && (before.offline.connected || projected.playableSongs != before.offline.playableSongs)) {
            applyLocalSearch(keepCurrent = true)
        }
        if (!projected.connected && offlineMedia?.networkAvailable?.value == false && mutable.value.homeHydrating) {
            homeHydrationJob?.cancel()
            homeHydrationJob = null
            mutable.value = mutable.value.copy(homeHydrating = false)
        }
        if (projected.connected && !before.offline.connected && before.playbackReady) {
            homeHydrationJob?.cancel()
            homeHydrationJob = null
            val account = connection.auth.account
            mutable.value = mutable.value.copy(username = account.username, accountName = account.displayName,
                avatarUrl = account.avatarUrl, avatarRevision = account.avatarRevision,
                homeHydrating = false,
                offlineNotice = null, audioSettingsNotice = null, crashLogNotice = null)
            if (mutable.value.libraryRefreshing) pendingConnectedReload = true
            else checkAccountSync()
            refreshAvatarSlot(connection, identity)
            lyrics.retry()
        }
    }

    private fun publishOfflineSnapshot(projected: OfflineLibraryState) {
        val before = mutable.value
        val offline = if (deletedPlaylistIds.isEmpty()) projected
            else projected.copy(playlists = projected.playlists.filterNot { it.playlist.id in deletedPlaylistIds })
        mutable.value = before.copy(offline = offline)
    }

    private suspend fun readBrowsing(connection: ActiveConnection): OfflineBrowsingSnapshot = try {
        offlineMedia?.readBrowsing(connection) ?: OfflineBrowsingSnapshot()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        OfflineBrowsingSnapshot()
    }

    private fun cacheBrowsing(connection: ActiveConnection, update: (OfflineBrowsingSnapshot) -> OfflineBrowsingSnapshot) {
        if (current() !== connection) return
        browsing = update(browsing)
        persistBrowsing(connection) { updateBrowsing(connection, update) }
    }

    private fun persistBrowsing(connection: ActiveConnection, operation: suspend OfflineMediaRepository.() -> Unit) {
        val repository = offlineMedia ?: return
        val ticket = identity
        viewModelScope.launch {
            try {
                browsingWrites.withLock {
                    if (valid(ticket, connection)) repository.operation()
                }
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { LibraryRefresh.fail(error) }
        }
    }

    private fun recheckBrowsingConnection(connection: ActiveConnection) {
        if (current() !== connection) return
        val now = android.os.SystemClock.elapsedRealtime()
        // The account probe can be healthy while a single browse endpoint remains temporarily unavailable.
        if (lastBrowsingRecheck?.let { now - it < 15_000L } == true) return
        lastBrowsingRecheck = now
        (connections as? ConnectionManager)?.requestConnectivityRecheck(connection)
    }

    private fun browseNotice(connection: ActiveConnection, error: Exception): ClientNotice? {
        if ((error as? ApiFailure)?.isD1QuotaExceeded == true) return notice(error)
        if (offlineMedia != null && error.isBrowsingUnavailable()) {
            LibraryRefresh.fail(error)
            viewModelScope.launch {
                yield()
                recheckBrowsingConnection(connection)
            }
            return null
        }
        return notice(error)
    }

    private fun applyLocalSearch(keepCurrent: Boolean, playlistsOnly: Boolean = false) {
        val before = mutable.value
        if (offlineMedia == null || before.query.isBlank() || before.destination != MainDestination.SEARCH) return
        val matches = browsing.search(before.query, before.offline.playableSongs + before.offline.downloadedSongs)
        val playlists = matches.playlists.filterNot { it.id in deletedPlaylistIds }
        if (playlistsOnly) {
            mutable.value = before.copy(searchPlaylists = playlists)
            return
        }
        mutable.value = before.copy(
            songs = (before.songs.takeIf { keepCurrent }.orEmpty() + matches.songs).distinctBy { it.id },
            searchAlbums = (before.searchAlbums.takeIf { keepCurrent && before.albumSearchQuery == before.query }.orEmpty() + matches.albums).distinctBy { it.id },
            artists = (before.artists.takeIf { keepCurrent && before.artistQuery == before.query }.orEmpty() + matches.artists).distinctBy { it.libraryRef().key },
            searchPlaylists = playlists,
            artistQuery = before.query,
            albumSearchQuery = before.query,
        )
    }

    private fun observeOfflineConnection(connection: ActiveConnection, ticket: Long) {
        val repository = offlineMedia ?: return
        offlineConnectionJob?.cancel()
        offlineConnectionJob = viewModelScope.launch {
            combine(connection.network.onlineVerified, repository.networkAvailable) { verified, available ->
                verified && available
            }.distinctUntilChanged().collect { connected ->
                if (valid(ticket, connection) && mutable.value.offline.connected != connected) {
                    applyOfflineLibrary(repository.state.value)
                }
            }
        }
    }

    private fun probeGoogleStatusQuietly(origin: String) {
        val probeTicket = ++instanceProbeRevision
        val viewTicket = identity
        instanceProbeJob?.cancel()
        mutable.value = mutable.value.copy(googleStatusProbeFailed = false)
        instanceProbeJob = viewModelScope.launch {
            var failed = false
            val probe = try {
                connections.probeGoogleStatus(origin)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                failed = true
                null
            }
            if (probeTicket != instanceProbeRevision || viewTicket != identity) return@launch
            val ui = mutable.value
            if (ui.screen == ClientScreen.CONNECT &&
                ui.connectStep == ConnectStep.CREDENTIALS && ui.instanceUrl == origin &&
                (probe == null || probe.origin == origin)
            ) {
                mutable.value = ui.copy(
                    googleLoginEnabled = probe?.googleEnabled == true,
                    googleNativeLoginEnabled = probe?.googleNativeEnabled == true,
                    googleStatusProbeFailed = failed,
                )
            }
        }
    }

    override fun retryGoogleStatus() {
        val ui = mutable.value
        if (ui.screen == ClientScreen.CONNECT && ui.connectStep == ConnectStep.CREDENTIALS &&
            !ui.busy && ui.googleStatusProbeFailed
        ) {
            probeGoogleStatusQuietly(ui.instanceUrl)
        }
    }

    override fun checkInstance(instanceUrl: String) {
        if (mutable.value.busy) return
        val normalized = try {
            InstanceAddress.parse(instanceUrl).origin
        } catch (error: Exception) {
            mutable.value = mutable.value.copy(notice = notice(error))
            return
        }
        val viewTicket = identity
        val probeTicket = ++instanceProbeRevision
        instanceProbeJob?.cancel()
        clearPendingGoogleAuth()
        mutable.value = mutable.value.copy(
            instanceUrl = normalized,
            busy = true,
            notice = null,
            googleLoginEnabled = false,
            googleNativeLoginEnabled = false,
            googleStatusProbeFailed = false,
        )
        instanceProbeJob = viewModelScope.launch {
            try {
                val probe = connections.checkInstance(normalized)
                if (probeTicket != instanceProbeRevision || viewTicket != identity) return@launch
                mutable.value = mutable.value.copy(
                    instanceUrl = probe.origin,
                    connectStep = ConnectStep.CREDENTIALS,
                    googleLoginEnabled = probe.googleEnabled,
                    googleNativeLoginEnabled = probe.googleNativeEnabled,
                    busy = false,
                    notice = null,
                )
                // The password form is ready immediately. A slow or unavailable optional Google
                // capability endpoint must not keep the instance step busy or fail basic sign-in.
                instanceProbeJob = null
                probeGoogleStatusQuietly(probe.origin)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (probeTicket == instanceProbeRevision && viewTicket == identity) {
                    mutable.value = mutable.value.copy(
                        connectStep = ConnectStep.INSTANCE,
                        busy = false,
                        notice = notice(error),
                    )
                }
            }
        }
    }

    override fun editInstanceAddress() {
        if (mutable.value.busy) return
        instanceProbeRevision++
        instanceProbeJob?.cancel()
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        mutable.value = mutable.value.copy(
            connectStep = ConnectStep.INSTANCE,
            username = "",
            googleLoginEnabled = false,
            googleNativeLoginEnabled = false,
            googleStatusProbeFailed = false,
            googleAuthLaunchUrl = null,
            notice = null,
        )
    }

    override fun startGoogleLogin() {
        val ui = mutable.value
        if (ui.screen != ClientScreen.CONNECT || ui.connectStep != ConnectStep.CREDENTIALS || ui.busy ||
            !ui.googleNativeLoginEnabled) return
        val origin = try {
            InstanceAddress.parse(ui.instanceUrl).origin
        } catch (error: Exception) {
            mutable.value = ui.copy(notice = notice(error))
            return
        }
        val verifier = GoogleAuthPkce.generateVerifier()
        val challenge = GoogleAuthPkce.codeChallenge(verifier)
        savePendingGoogleAuth(origin, verifier)
        exchangingGoogleCode = false
        val startUrl = GoogleAuthPkce.buildNativeStartUri(origin, challenge).toString()
        mutable.value = ui.copy(
            instanceUrl = origin,
            busy = true,
            notice = null,
            googleAuthLaunchUrl = startUrl,
        )
    }

    override fun consumeGoogleAuthLaunch() {
        if (mutable.value.googleAuthLaunchUrl != null) {
            mutable.value = mutable.value.copy(googleAuthLaunchUrl = null)
        }
    }

    override fun reportGoogleAuthLaunchFailed() {
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        mutable.value = mutable.value.copy(
            busy = false,
            googleAuthLaunchUrl = null,
            notice = ClientNotice.GOOGLE_NO_BROWSER,
        )
    }

    fun onForegroundResume() {
        checkAccountSync()
        val ui = mutable.value
        if (ui.screen == ClientScreen.CONNECT &&
            ui.busy &&
            pendingGoogleVerifier != null &&
            ui.googleAuthLaunchUrl == null &&
            !exchangingGoogleCode
        ) {
            clearPendingGoogleAuth()
            mutable.value = ui.copy(busy = false)
        }
        val update = appUpdateState
        if (update.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED &&
            appUpdateInstaller?.canRequestPackageInstalls() == true
        ) {
            val path = update.downloadedApkPath
            if (!path.isNullOrBlank()) {
                launchApkInstall(java.io.File(path), appUpdateInstaller)
            } else {
                updateAppUpdateState { it.copy(status = AppUpdateStatus.AVAILABLE, errorKind = null) }
            }
        }
    }

    fun handleGoogleAuthCallback(code: String?, error: String?) {
        val origin = pendingGoogleOrigin?.takeIf { it.isNotBlank() } ?: return
        val verifier = pendingGoogleVerifier?.takeIf { it.isNotBlank() } ?: return
        val startedAt = pendingGoogleStartedAtMs ?: return
        clearPendingGoogleAuth()
        val keepGoogleEnabled = mutable.value.googleLoginEnabled
        val keepGoogleNative = mutable.value.googleNativeLoginEnabled
        if (!error.isNullOrBlank()) {
            exchangingGoogleCode = false
            ++identity
            cancelRequests()
            mutable.value = freshUi(
                screen = ClientScreen.CONNECT,
                instanceUrl = origin,
                busy = false,
                connectStep = ConnectStep.CREDENTIALS,
                googleLoginEnabled = keepGoogleEnabled,
                googleNativeLoginEnabled = keepGoogleNative,
                notice = mapGoogleCallbackError(error),
            )
            if (!keepGoogleEnabled) probeGoogleStatusQuietly(origin)
            return
        }
        val notExpired = (System.currentTimeMillis() - startedAt) <= PENDING_GOOGLE_TTL_MS
        if (code.isNullOrBlank() || !notExpired) {
            exchangingGoogleCode = false
            ++identity
            cancelRequests()
            mutable.value = freshUi(
                screen = ClientScreen.CONNECT,
                instanceUrl = origin,
                busy = false,
                connectStep = ConnectStep.CREDENTIALS,
                googleLoginEnabled = keepGoogleEnabled,
                googleNativeLoginEnabled = keepGoogleNative,
                notice = ClientNotice.GOOGLE_FAILED,
            )
            if (!keepGoogleEnabled) probeGoogleStatusQuietly(origin)
            return
        }
        exchangingGoogleCode = true
        val ticket = ++identity
        resetPrivateData()
        player.stopAndClear()
        mutable.value = freshUi(
            screen = ClientScreen.CONNECT,
            instanceUrl = origin,
            busy = true,
            connectStep = ConnectStep.CREDENTIALS,
            googleLoginEnabled = keepGoogleEnabled,
            googleNativeLoginEnabled = keepGoogleNative,
        )
        viewModelScope.launch {
            try {
                if (ticket != identity) return@launch
                val connection = connections.loginWithGoogle(origin, code, verifier)
                if (ticket == identity) enter(connection, ticket)
            } catch (err: Exception) {
                if (err is CancellationException) throw err
                if (ticket == identity) {
                    refreshSavedAccounts()
                    mutable.value = mutable.value.copy(busy = false, notice = notice(err))
                    if (!keepGoogleEnabled) probeGoogleStatusQuietly(origin)
                }
            } finally {
                exchangingGoogleCode = false
            }
        }
    }

    private fun mapGoogleCallbackError(error: String?): ClientNotice = when (error) {
        "cancelled" -> ClientNotice.GOOGLE_CANCELLED
        "unbound" -> ClientNotice.GOOGLE_UNBOUND
        "rate_limited" -> ClientNotice.RATE_LIMITED
        "google_unavailable" -> ClientNotice.GOOGLE_UNAVAILABLE
        else -> ClientNotice.GOOGLE_FAILED
    }

    override fun login(instanceUrl: String, username: String, password: String) {
        if (mutable.value.busy) return
        if (username.isBlank() || password.isEmpty()) {
            mutable.value = mutable.value.copy(notice = ClientNotice.INVALID_LOGIN)
            return
        }
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        val keepGoogleEnabled = mutable.value.googleLoginEnabled
        val keepGoogleNative = mutable.value.googleNativeLoginEnabled
        val ticket = ++identity
        resetPrivateData()
        player.stopAndClear()
        mutable.value = freshUi(screen = ClientScreen.CONNECT, instanceUrl = instanceUrl.trim(),
            username = username.trim(), busy = true, connectStep = ConnectStep.CREDENTIALS,
            googleLoginEnabled = keepGoogleEnabled, googleNativeLoginEnabled = keepGoogleNative)
        viewModelScope.launch {
            try {
                if (ticket != identity) return@launch
                val connection = connections.login(instanceUrl, username, password)
                if (ticket == identity) enter(connection, ticket)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket == identity) {
                    val failure = notice(error)
                    refreshSavedAccounts()
                    mutable.value = mutable.value.copy(busy = false, notice = failure)
                    if (!keepGoogleEnabled && failure != ClientNotice.NOT_READY) {
                        probeGoogleStatusQuietly(mutable.value.instanceUrl)
                    }
                }
            }
        }
    }

    private fun effectivePlaybackSnapshot(live: PlaybackSnapshot): PlaybackSnapshot {
        if (live.current != null || live.queue.isNotEmpty()) {
            startupPreviewPlayback = null
            return live
        }
        val preview = startupPreviewPlayback
        return if (preview != null && mutable.value.queueRestoring) preview else live
    }

    private fun buildStartupPlaybackPreview(
        saved: SavedPlaybackQueue,
        savedBrowsing: OfflineBrowsingSnapshot,
        offlineState: OfflineLibraryState,
    ): PlaybackSnapshot? {
        if (saved.entries.isEmpty()) return null
        val neededIds = saved.entries.mapTo(HashSet(saved.entries.size)) { it.id }
        val cachedSongs = HashMap<String, Song>(minOf(neededIds.size, 32))
        fun collect(songs: Iterable<Song>) {
            for (item in songs) {
                if (item.id in neededIds && item.id !in cachedSongs) {
                    cachedSongs[item.id] = item
                }
            }
        }
        collect(offlineState.playableSongs)
        collect(offlineState.downloadedSongs)
        collect(savedBrowsing.continueListeningSongs)
        collect(savedBrowsing.homeLibrarySongs)
        collect(savedBrowsing.discoverySongs)
        savedBrowsing.songsByLanguage.values.forEach(::collect)
        savedBrowsing.playlistDetails.forEach { detail -> collect(detail.entries.map { it.song }) }
        savedBrowsing.albumDetails.values.forEach { detail -> collect(detail.songs) }
        savedBrowsing.artistDetails.values.forEach { detail -> collect(detail.songs) }
        val previewSongs = saved.entries.map { entry ->
            cachedSongs[entry.id]?.let { songContext(it, entry.toSong(), preserveCover = false) } ?: entry.toSong()
        }
        val idx = saved.currentIndex.coerceIn(0, previewSongs.lastIndex)
        val currentSong = previewSongs[idx]
        val durationMs = (currentSong.durationSeconds * 1000).toLong().coerceAtLeast(0L)
        val positionMs = if (durationMs > 0L) saved.positionMs.coerceIn(0L, durationMs) else saved.positionMs.coerceAtLeast(0L)
        val prevIdx = if (previewSongs.size > 1) {
            (idx - 1).takeIf { it >= 0 } ?: if (saved.repeatMode == 2) previewSongs.lastIndex else null
        } else null
        val nextIdx = if (previewSongs.size > 1) {
            (idx + 1).takeIf { it <= previewSongs.lastIndex } ?: if (saved.repeatMode == 2) 0 else null
        } else null
        return PlaybackSnapshot(
            current = currentSong,
            queue = previewSongs,
            currentIndex = idx,
            playing = false,
            buffering = false,
            positionMs = positionMs,
            durationMs = durationMs,
            shuffle = saved.shuffle,
            repeatMode = saved.repeatMode,
            previousQueueIndex = prevIdx,
            nextQueueIndex = nextIdx,
        )
    }

    private suspend fun enter(connection: ActiveConnection, ticket: Long, startup: StartupAccountUi? = null) {
        if (!enteringConnectionIsCurrent(connection, ticket)) return
        addingAccount = false
        favoriteOwner = connection
        knownFavoriteSummary = null
        knownFavoriteDetail = null
        val restoredNavigation = if (connection.auth.mustChangePassword) { navigation.clear(); null } else navigation.restore(connection)
        val accounts = startup?.accounts ?: runCatching { connections.savedAccounts }
        val initialAvatarUrl = connection.auth.account.avatarUrl ?: accounts.getOrDefault(emptyList()).firstOrNull { it.active }?.avatarUrl
        val baseState = freshUi(
            screen = if (connection.auth.mustChangePassword) ClientScreen.CHANGE_PASSWORD else ClientScreen.LIBRARY,
            instanceUrl = connection.network.address.origin, username = connection.auth.account.username,
            accountName = connection.auth.account.displayName,
            avatarUrl = initialAvatarUrl,
            avatarRevision = connection.auth.account.avatarRevision,
            translationEnabled = translationEnabled,
            navigationIdentity = ClientNavigationState.identity(connection), playbackReady = false,
            accounts = accounts, crashLogAvailable = startup?.crashLogAvailable ?: hasCrashLogs())
        var initialUi = restoredNavigation?.applyTo(baseState) ?: baseState
        initialUi = initialUi.copy(
            discoverLanguage = initialUi.discoverLanguage.asBrowseLanguage(),
            songLanguage = initialUi.songLanguage.asBrowseLanguage(),
            albumLanguage = initialUi.albumLanguage.asBrowseLanguage(),
        )
        val accountIdentity = HistoryIdentity(connection.network.address.origin, connection.auth.account.id)
        if (!connection.auth.mustChangePassword) {
            // Prepare ImageLoader & disk cache on IO and bind queue store early so Frame 0 of Home
            // already has artwork decoding and the saved mini-player track ready (no late pop-in).
            queueRepository?.bind(accountIdentity)
            coroutineScope {
                val prepareSessionJob = launch(ioDispatcher) {
                    runCatching { player.prepareSession(connection) }
                }
                val browsingDeferred = if (offlineMedia != null) {
                    offlineMedia.attach(connection)
                    async { readBrowsing(connection) }
                } else null
                val queueWaitJob = queueRepository?.let { repo ->
                    if (player.state.value.queue.isEmpty()) {
                        launch { withTimeoutOrNull(120L) { repo.loaded.first { it } } }
                    } else null
                }
                prepareSessionJob.join()
                val saved = browsingDeferred?.await()
                queueWaitJob?.join()
                if (!enteringConnectionIsCurrent(connection, ticket)) return@coroutineScope
                if (saved != null && offlineMedia != null) {
                    browsing = saved
                    artistLinksRevision = saved.artistLinksRevision ?: 0
                    deletedPlaylistIds += saved.deletedPlaylistIds
                    initialUi = initialUi.withSavedBrowsing(saved, connected = online(connection))
                        .copy(offline = offlineMedia.snapshot(connection))
                }
            }
            if (!enteringConnectionIsCurrent(connection, ticket)) return
            val livePlayback = player.state.value
            if (livePlayback.current != null || livePlayback.queue.isNotEmpty()) {
                startupPreviewPlayback = null
                initialUi = initialUi.copy(playback = livePlayback)
            } else {
                val preview = queueRepository?.state?.value?.let { savedQueue ->
                    buildStartupPlaybackPreview(savedQueue, browsing, initialUi.offline)
                }
                startupPreviewPlayback = preview
                if (preview != null) {
                    initialUi = initialUi.copy(playback = preview, queueRestoring = true)
                }
            }
        }
        val connectedNow = online(connection)
        val expectOnlineHydration = !connection.auth.mustChangePassword &&
            (connectedNow || (offlineMedia != null && offlineMedia.networkAvailable.value))
        startupPreferencesJob.join()
        if (!enteringConnectionIsCurrent(connection, ticket)) return
        pendingArtistVisitId = initialUi.selectedArtist?.visitId()
        mutable.value = initialUi.copy(
            translationEnabled = translationEnabled,
            keepScreenOnEnabled = keepScreenOnEnabled,
            themeMode = themeMode,
            appLanguage = appLanguage,
            bluetoothLyricsMode = bluetoothLyricsMode,
            appUpdate = appUpdateState,
            offline = initialUi.offline.copy(connected = connectedNow),
            homeHydrating = expectOnlineHydration,
        )
        if (expectOnlineHydration && !connectedNow) {
            homeHydrationJob?.cancel()
            homeHydrationJob = viewModelScope.launch {
                delay(5_000L)
                if (valid(ticket, connection) && mutable.value.homeHydrating) {
                    mutable.value = mutable.value.copy(homeHydrating = false)
                }
            }
        }
        applyLocalSearch(keepCurrent = false)
        if (connection.auth.mustChangePassword) return
        observeOfflineConnection(connection, ticket)
        try { connectPlayer(connection) } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (valid(ticket, connection)) mutable.value = mutable.value.copy(notice = ClientNotice.PLAYBACK_FAILED)
        }
        if (valid(ticket, connection)) {
            val nowMs = System.currentTimeMillis()
            if (browsing.continueListeningUpdatedAtMs == null && browsing.continueListeningSongs.isNotEmpty()) {
                // Keep the batch already visible to users upgrading from an untimed cache.
                cacheBrowsing(connection) { saved ->
                    if (saved.continueListeningUpdatedAtMs == null && saved.continueListeningSongs.isNotEmpty()) {
                        saved.copy(continueListeningUpdatedAtMs = nowMs)
                    } else saved
                }
            }
            beginHomeSnapshotRefresh(
                unlockHistoryPreview = false,
                reuseContinueListening = browsing.hasRecentContinueListening(nowMs),
            )
            history?.let { repository ->
                repository.bind(accountIdentity)
                // A reused application repository may already have emitted during RESTORING.
                historyEntries = repository.state.value
                renderHistory()
                if (online(connection)) hydrateHistory()
            }
            historyExtras?.let { repository ->
                repository.bind(accountIdentity)
                historyExtrasSnapshot = repository.state.value
                renderHistoryExtras()
            }
            queueRepository?.let { repository ->
                repository.bind(accountIdentity)
                observeQueueNotice(repository, connection, ticket)
            }
            restoreSavedQueue()
            val savedPlaylistSort = runCatching { playlistPreferences?.readSortMode(accountIdentity) ?: PlaylistSortMode.CUSTOM }
                .getOrDefault(PlaylistSortMode.CUSTOM)
            val effectivePlayback = effectivePlaybackSnapshot(player.state.value)
            mutable.value = mutable.value.copy(
                playbackReady = true,
                playback = effectivePlayback,
                playlistSortMode = savedPlaylistSort,
            )
            lyrics.activate(connection, effectivePlayback.current)
            lyrics.updatePosition(effectivePlayback.positionMs)
            if (online(connection)) {
                homeHydrationJob?.cancel()
                homeHydrationJob = null
                checkAccountSync()
                refreshAvatarSlot(connection, ticket)
            } else {
                updateSearchHistory { store, key -> store.load(key) }
                if (mutable.value.continueListeningSongs.isEmpty()) {
                    val local = mutable.value.playHistory + mutable.value.offline.playableSongs
                    mutable.value = mutable.value.copy(continueListeningSongs = local.distinctBy { it.id }.take(12))
                }
                if (offlineMedia?.networkAvailable?.value == false && mutable.value.homeHydrating) {
                    homeHydrationJob?.cancel()
                    homeHydrationJob = null
                    mutable.value = mutable.value.copy(homeHydrating = false)
                }
            }
        }
    }

    override fun changePassword(currentPassword: String, newPassword: String) {
        if (mutable.value.busy) return
        val ticket = identity
        val connection = connections.current ?: return
        mutable.value = mutable.value.copy(busy = true, notice = null)
        viewModelScope.launch {
            if (ticket != identity || connections.current !== connection) return@launch
            try {
                connections.changePassword(currentPassword, newPassword)
                if (ticket == identity) {
                    identity++
                    resetPrivateData()
                    player.stopAndClear()
                    mutable.value = freshUi(screen = ClientScreen.CONNECT,
                        instanceUrl = connections.lastOrigin, username = mutable.value.username,
                        notice = ClientNotice.PASSWORD_CHANGED)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket == identity) {
                    val failure = if ((error as? ApiFailure)?.code == "CURRENT_PASSWORD_INCORRECT")
                        ClientNotice.CURRENT_PASSWORD_INCORRECT else notice(error)
                    mutable.value = mutable.value.copy(busy = false, notice = failure)
                }
            }
        }
    }

    override val speakerPlayback get() = player.speakerPlayback

    override suspend fun canManageSiteSettings(): Boolean = withConnectedSettings { canManageSiteSettings() }
    override suspend fun loadSiteSettings(): SiteSettingsStatus = withConnectedSettings { readSiteSettings() }
    override suspend fun loadSpeakerSettings(): SpeakerSettingsStatus = withConnectedSettings { readSpeakerSettings() }
    override suspend fun refreshSpeakerDevices(): SpeakerSettingsStatus =
        withConnectedSettings { refreshSpeakerDevices() }

    private suspend fun <T> withConnectedSettings(operation: AccountApi.() -> T): T {
        val connection = current() ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        val ticket = identity
        if (!online(connection)) throw ApiFailure(Failure.NETWORK)
        val result = withContext(ioDispatcher) { connection.api.operation() }
        if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
        return result
    }

    override fun logout() {
        val logoutIdentity = current()?.let { HistoryIdentity(it.network.address.origin, it.auth.account.id) }
            ?: connections.activeAccountKey?.let { key ->
                accountSummaries().firstOrNull { it.accountKey == key }?.let { HistoryIdentity(it.origin, it.accountId) }
            }
        addingAccount = false
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        resetAppUpdateInteraction()
        val ticket = ++identity
        resetPrivateData()
        logoutIdentity?.let { checkpointStore?.clearAccount(it) }
        player.stopAndClear()
        mutable.value = freshUi(screen = ClientScreen.CONNECT, instanceUrl = connections.lastOrigin, busy = true)
        viewModelScope.launch {
            var failure: ClientNotice? = null
            try {
                if (ticket != identity) return@launch
                connections.logout()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                failure = notice(error)
            } finally {
                logoutIdentity?.let { identityToClear ->
                    withContext(kotlinx.coroutines.NonCancellable + ioDispatcher) {
                        runCatching { offlineMedia?.clearLyricsCache(identityToClear) }
                    }
                }
            }
            if (ticket == identity) { refreshSavedAccounts(); mutable.value = mutable.value.copy(busy = false, notice = failure) }
        }
    }

    override fun beginAddAccount() {
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        ++identity
        resetPrivateData()
        player.stopAndClear()
        connections.beginAddAccount()
        addingAccount = true
        mutable.value = freshUi(screen = ClientScreen.CONNECT)
    }

    override fun cancelAddAccount() {
        if (!addingAccount) return
        transitionAccount(playSplash = true) { connections.cancelAddAccount() }
    }

    override fun switchAccount(accountKey: String) {
        if (accountSummaries().none { it.accountKey == accountKey }) return
        if (!addingAccount && connections.activeAccountKey == accountKey && current() != null) return
        transitionAccount(accountKey, playSplash = true) { connections.switchAccount(accountKey) }
    }

    private fun transitionAccount(
        accountKey: String? = null,
        playSplash: Boolean = false,
        work: suspend (() -> Boolean) -> ActiveConnection?,
    ) {
        val selected = accountSummaries().firstOrNull { it.accountKey == accountKey }
        clearPendingGoogleAuth()
        exchangingGoogleCode = false
        val ticket = ++identity
        if (playSplash) splashNonce++
        resetPrivateData()
        player.stopAndClear()
        addingAccount = false
        mutable.value = freshUi(
            screen = if (playSplash) ClientScreen.RESTORING else ClientScreen.CONNECT,
            instanceUrl = selected?.origin ?: connections.lastOrigin,
            username = selected?.username ?: "",
            accountName = if (playSplash) (selected?.displayName ?: "") else "",
            busy = true,
        )
        viewModelScope.launch {
            if (ticket != identity) return@launch
            try {
                val connection = work { ticket == identity }
                if (ticket != identity) return@launch
                if (connection != null) enter(connection, ticket)
                else {
                    refreshSavedAccounts()
                    val target = accountSummaries().firstOrNull { it.accountKey == connections.selectedAccountKey } ?: selected
                    val origin = target?.origin ?: mutable.value.instanceUrl
                    val prefilledUsername = target?.username ?: mutable.value.username
                    mutable.value = mutable.value.copy(
                        screen = ClientScreen.CONNECT,
                        busy = false,
                        instanceUrl = origin,
                        username = prefilledUsername,
                        accountName = "",
                        connectStep = if (prefilledUsername.isNotBlank() && origin.isNotBlank()) ConnectStep.CREDENTIALS else ConnectStep.INSTANCE,
                        notice = if (target?.needsReauth == true) ClientNotice.SESSION_EXPIRED else null,
                    )
                    if (prefilledUsername.isNotBlank() && origin.isNotBlank()) probeGoogleStatusQuietly(origin)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket == identity) {
                    refreshSavedAccounts()
                    val target = accountSummaries().firstOrNull { it.accountKey == connections.selectedAccountKey } ?: selected
                    val origin = target?.origin ?: mutable.value.instanceUrl
                    val prefilledUsername = target?.username ?: mutable.value.username
                    mutable.value = mutable.value.copy(
                        screen = ClientScreen.CONNECT,
                        busy = false,
                        instanceUrl = origin,
                        username = prefilledUsername,
                        accountName = "",
                        connectStep = if (prefilledUsername.isNotBlank() && origin.isNotBlank()) ConnectStep.CREDENTIALS else ConnectStep.INSTANCE,
                        notice = notice(error),
                    )
                    if (prefilledUsername.isNotBlank() && origin.isNotBlank()) probeGoogleStatusQuietly(origin)
                }
            }
        }
    }

    override fun removeSavedAccount(accountKey: String) {
        removeSavedAccount(accountKey, deleteDownloads = false)
    }

    override fun removeSavedAccount(accountKey: String, deleteDownloads: Boolean) {
        val target = accountSummaries().firstOrNull { it.accountKey == accountKey } ?: return
        val targetHistoryIdentity = HistoryIdentity(target.origin, target.accountId)
        val deletion = offlineMedia?.takeIf { deleteDownloads }?.removalPermit(targetHistoryIdentity)
        val active = connections.activeAccountKey == accountKey
        if (active || mutable.value.busy || addingAccount) {
            transitionAccount { stillCurrent ->
                connections.removeSavedAccount(accountKey)
                if (deletion != null && !offlineMedia.deleteAccountDownloads(deletion)) throw ApiFailure(Failure.STORAGE)
                withContext(ioDispatcher) { runCatching { offlineMedia?.clearLyricsCache(targetHistoryIdentity) } }
                historyExtras?.clearAccount(targetHistoryIdentity)
                playlistPreferences?.clear(targetHistoryIdentity)
                checkpointStore?.clearAccount(targetHistoryIdentity)
                if (!stillCurrent()) return@transitionAccount null
                // Newest first; never let an old fallback retire a newer user intent.
                var next: ActiveConnection? = null
                for (candidate in accountSummaries().filterNot { it.needsReauth }) {
                    if (!stillCurrent()) return@transitionAccount null
                    next = connections.switchAccount(candidate.accountKey)
                    if (!stillCurrent()) return@transitionAccount null
                    if (next != null) break
                }
                next
            }
        } else {
            val ticket = identity
            viewModelScope.launch {
                try {
                    connections.removeSavedAccount(accountKey)
                    if (deletion != null && !offlineMedia.deleteAccountDownloads(deletion)) throw ApiFailure(Failure.STORAGE)
                    withContext(ioDispatcher) { runCatching { offlineMedia?.clearLyricsCache(targetHistoryIdentity) } }
                    historyExtras?.clearAccount(targetHistoryIdentity)
                    playlistPreferences?.clear(targetHistoryIdentity)
                    checkpointStore?.clearAccount(targetHistoryIdentity)
                    if (ticket == identity) refreshSavedAccounts()
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (ticket == identity) mutable.value = mutable.value.copy(notice = notice(error))
                }
            }
        }
    }

    override fun setSleepTimer(minutes: Int) { if (current() != null) player.setSleepTimer(minutes) }
    override fun setSleepTimerEndOfTrack() { if (current() != null) player.setSleepTimerEndOfTrack() }
    override fun setSleepTimerFinishCurrentTrack(enabled: Boolean) {
        if (current() != null) player.setSleepTimerFinishCurrentTrack(enabled)
    }
    override fun cancelSleepTimer() = player.cancelSleepTimer()

    override fun setKeepScreenOnEnabled(enabled: Boolean) {
        val revision = ++keepScreenRevision
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { preferenceMutex.withLock {
                    if (revision == keepScreenRevision) translationPreferences?.writeKeepScreenOn(enabled)
                } }
                if (revision == keepScreenRevision) {
                    keepScreenOnEnabled = enabled
                    mutable.value = mutable.value.copy(keepScreenOnEnabled = enabled)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == keepScreenRevision) mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    override fun setThemeMode(mode: AppThemeMode) {
        val revision = ++themeModeRevision
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { preferenceMutex.withLock {
                    if (revision == themeModeRevision) translationPreferences?.writeThemeMode(mode)
                } }
                if (revision == themeModeRevision) {
                    themeMode = mode
                    mutable.value = mutable.value.copy(themeMode = mode)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == themeModeRevision) mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    override fun setAppLanguage(language: AppLanguage) {
        val store = appLanguagePreferences
        if (store == null) {
            // Nothing can be persisted, so do not pretend the choice took effect.
            mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
            return
        }
        val revision = ++appLanguageRevision
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { preferenceMutex.withLock {
                    if (revision == appLanguageRevision) store.write(language)
                } }
                if (revision == appLanguageRevision) {
                    appLanguage = language
                    languageChangeToken += 1
                    mutable.value = mutable.value.copy(appLanguage = language, languageChangeToken = languageChangeToken)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == appLanguageRevision) mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    override fun setBluetoothLyricsMode(mode: BluetoothLyricsMode) {
        val revision = ++bluetoothLyricsRevision
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) { preferenceMutex.withLock {
                    if (revision == bluetoothLyricsRevision) translationPreferences?.writeBluetoothLyricsMode(mode)
                } }
                if (revision == bluetoothLyricsRevision) {
                    bluetoothLyricsMode = mode
                    player.setBluetoothLyricsMode(mode)
                    mutable.value = mutable.value.copy(bluetoothLyricsMode = mode)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == bluetoothLyricsRevision) mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    private fun updateAppUpdateState(transform: (AppUpdateState) -> AppUpdateState) {
        val next = transform(appUpdateState)
        appUpdateState = next
        mutable.value = mutable.value.copy(appUpdate = next)
    }

    private fun resetAppUpdateInteraction() {
        appUpdateRevision++
        appUpdateJob?.cancel()
        appUpdateJob = null
        val current = appUpdateState
        val nextStatus = when (current.status) {
            AppUpdateStatus.CHECKING -> AppUpdateStatus.IDLE
            AppUpdateStatus.DOWNLOADING -> if (current.availableRelease != null) AppUpdateStatus.AVAILABLE else AppUpdateStatus.IDLE
            else -> current.status
        }
        appUpdateState = current.copy(
            status = nextStatus,
            dialogVisible = false,
            downloadedBytes = if (current.status == AppUpdateStatus.DOWNLOADING) 0L else current.downloadedBytes,
            totalBytes = if (current.status == AppUpdateStatus.DOWNLOADING) -1L else current.totalBytes,
        )
    }

    override fun setIncludePrereleaseUpdates(enabled: Boolean) {
        val revision = ++includePrereleaseRevision
        val previous = includePrereleaseUpdates
        includePrereleaseUpdates = enabled
        updateAppUpdateState { state ->
            val keepActiveState = state.status == AppUpdateStatus.CHECKING ||
                state.status == AppUpdateStatus.DOWNLOADING ||
                state.status == AppUpdateStatus.READY_TO_INSTALL ||
                state.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED
            if (keepActiveState) {
                state.copy(includePrereleases = enabled)
            } else {
                state.copy(
                    includePrereleases = enabled,
                    status = AppUpdateStatus.IDLE,
                    availableRelease = null,
                    errorKind = null,
                )
            }
        }
        viewModelScope.launch {
            try {
                withContext(ioDispatcher) {
                    preferenceMutex.withLock {
                        if (revision == includePrereleaseRevision) {
                            translationPreferences?.writeIncludePrereleases(enabled)
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == includePrereleaseRevision) {
                    includePrereleaseUpdates = previous
                    updateAppUpdateState { it.copy(includePrereleases = previous) }
                    mutable.value = mutable.value.copy(notice = ClientNotice.STORAGE_FAILED)
                }
            }
        }
    }

    override fun checkForAppUpdate() {
        if (appUpdateState.status == AppUpdateStatus.CHECKING || appUpdateState.status == AppUpdateStatus.DOWNLOADING) return
        val updater = appUpdater
        if (updater == null) {
            updateAppUpdateState {
                it.copy(
                    status = AppUpdateStatus.FAILED,
                    dialogVisible = false,
                    errorKind = AppUpdateError.REPOSITORY_UNAVAILABLE,
                )
            }
            return
        }
        val revision = ++appUpdateRevision
        val includePrereleases = includePrereleaseUpdates
        val currentVersion = appVersionName
        appUpdateJob?.cancel()
        updateAppUpdateState {
            it.copy(
                currentVersion = currentVersion,
                status = AppUpdateStatus.CHECKING,
                dialogVisible = false,
                downloadedBytes = 0L,
                totalBytes = -1L,
                downloadedApkPath = null,
                errorKind = null,
            )
        }
        appUpdateJob = viewModelScope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    updater.checkLatest(
                        includePrereleases = includePrereleases,
                        currentVersion = currentVersion,
                    )
                }
                if (revision != appUpdateRevision) return@launch
                when (result) {
                    is AppUpdateCheckResult.Available -> {
                        updateAppUpdateState {
                            it.copy(
                                status = AppUpdateStatus.AVAILABLE,
                                dialogVisible = true,
                                availableRelease = result.release,
                                errorKind = null,
                            )
                        }
                    }
                    is AppUpdateCheckResult.UpToDate -> {
                        updateAppUpdateState {
                            it.copy(
                                status = AppUpdateStatus.UP_TO_DATE,
                                dialogVisible = false,
                                availableRelease = null,
                                errorKind = null,
                            )
                        }
                    }
                    AppUpdateCheckResult.NoReleaseFound -> {
                        updateAppUpdateState {
                            it.copy(
                                status = AppUpdateStatus.NO_RELEASE_FOUND,
                                dialogVisible = false,
                                availableRelease = null,
                                errorKind = null,
                            )
                        }
                    }
                    is AppUpdateCheckResult.Failed -> {
                        updateAppUpdateState {
                            it.copy(
                                status = AppUpdateStatus.FAILED,
                                dialogVisible = false,
                                errorKind = result.error,
                            )
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == appUpdateRevision) {
                    updateAppUpdateState {
                        it.copy(
                            status = AppUpdateStatus.FAILED,
                            dialogVisible = false,
                            errorKind = AppUpdateError.NETWORK,
                        )
                    }
                }
            }
        }
    }

    override fun openAppUpdateDialog() {
        if (appUpdateState.availableRelease == null) return
        updateAppUpdateState { it.copy(dialogVisible = true) }
    }

    override fun dismissAppUpdateDialog() {
        updateAppUpdateState { it.copy(dialogVisible = false) }
    }

    override fun startAppUpdateDownload() {
        val release = appUpdateState.availableRelease ?: return
        if (appUpdateState.status == AppUpdateStatus.DOWNLOADING) return
        val updater = appUpdater
        if (updater == null) {
            updateAppUpdateState {
                it.copy(
                    status = AppUpdateStatus.FAILED,
                    dialogVisible = true,
                    errorKind = AppUpdateError.REPOSITORY_UNAVAILABLE,
                )
            }
            return
        }
        if (release.apkDownloadUrl.isNullOrBlank()) {
            updateAppUpdateState {
                it.copy(
                    status = AppUpdateStatus.FAILED,
                    dialogVisible = true,
                    errorKind = AppUpdateError.NO_APK_ASSET,
                )
            }
            return
        }
        val revision = ++appUpdateRevision
        appUpdateJob?.cancel()
        val initialTotal = release.apkSizeBytes.takeIf { it > 0L } ?: -1L
        updateAppUpdateState {
            it.copy(
                status = AppUpdateStatus.DOWNLOADING,
                dialogVisible = true,
                downloadedBytes = 0L,
                totalBytes = initialTotal,
                downloadedApkPath = null,
                errorKind = null,
            )
        }
        appUpdateJob = viewModelScope.launch {
            try {
                var lastReportedBytes = 0L
                var lastReportedPercent = -1
                val apkFile = withContext(ioDispatcher) {
                    updater.downloadApk(release) { downloaded, total ->
                        val effectiveTotal = if (total > 0L) total else initialTotal
                        val percent = if (effectiveTotal > 0L) ((downloaded * 100L) / effectiveTotal).toInt().coerceIn(0, 100) else -1
                        val bytesDelta = downloaded - lastReportedBytes
                        if (percent != lastReportedPercent || bytesDelta >= 128 * 1024L || (effectiveTotal > 0L && downloaded >= effectiveTotal)) {
                            lastReportedBytes = downloaded
                            lastReportedPercent = percent
                            viewModelScope.launch {
                                if (revision == appUpdateRevision && appUpdateState.status == AppUpdateStatus.DOWNLOADING) {
                                    updateAppUpdateState {
                                        it.copy(
                                            downloadedBytes = downloaded,
                                            totalBytes = effectiveTotal,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (revision != appUpdateRevision) return@launch
                val length = apkFile.length()
                updateAppUpdateState {
                    it.copy(
                        status = AppUpdateStatus.READY_TO_INSTALL,
                        downloadedApkPath = apkFile.absolutePath,
                        downloadedBytes = length,
                        totalBytes = length,
                        errorKind = null,
                    )
                }
                launchApkInstall(apkFile, appUpdateInstaller)
            } catch (error: AppUpdateFailure) {
                if (revision == appUpdateRevision) {
                    updateAppUpdateState {
                        it.copy(
                            status = AppUpdateStatus.FAILED,
                            errorKind = error.error,
                        )
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (revision == appUpdateRevision) {
                    updateAppUpdateState {
                        it.copy(
                            status = AppUpdateStatus.FAILED,
                            errorKind = AppUpdateError.NETWORK,
                        )
                    }
                }
            }
        }
    }

    override fun cancelAppUpdateDownload() {
        appUpdateRevision++
        appUpdateJob?.cancel()
        appUpdateJob = null
        if (appUpdateState.status == AppUpdateStatus.DOWNLOADING || appUpdateState.status == AppUpdateStatus.CHECKING) {
            updateAppUpdateState { state ->
                state.copy(
                    status = if (state.availableRelease != null) AppUpdateStatus.AVAILABLE else AppUpdateStatus.IDLE,
                    downloadedBytes = 0L,
                    totalBytes = -1L,
                    errorKind = null,
                )
            }
        }
    }

    override fun installDownloadedAppUpdate() {
        val path = appUpdateState.downloadedApkPath
        if (path.isNullOrBlank()) {
            startAppUpdateDownload()
            return
        }
        val file = java.io.File(path)
        if (!file.exists()) {
            startAppUpdateDownload()
            return
        }
        launchApkInstall(file, appUpdateInstaller)
    }

    private fun launchApkInstall(apkFile: java.io.File, installer: AppUpdateInstaller?) {
        if (!apkFile.exists()) {
            updateAppUpdateState {
                it.copy(
                    status = AppUpdateStatus.FAILED,
                    downloadedApkPath = null,
                    errorKind = AppUpdateError.STORAGE,
                )
            }
            return
        }
        if (installer == null) {
            updateAppUpdateState {
                it.copy(
                    status = AppUpdateStatus.FAILED,
                    errorKind = AppUpdateError.INSTALL_FAILED,
                )
            }
            return
        }
        if (!installer.canRequestPackageInstalls()) {
            val openedSettings = installer.openUnknownSourcesSettings()
            updateAppUpdateState {
                if (openedSettings) {
                    it.copy(
                        status = AppUpdateStatus.INSTALL_PERMISSION_REQUIRED,
                        errorKind = null,
                    )
                } else {
                    it.copy(
                        status = AppUpdateStatus.FAILED,
                        errorKind = AppUpdateError.INSTALL_FAILED,
                    )
                }
            }
            return
        }
        val launched = installer.installApk(apkFile)
        updateAppUpdateState {
            if (launched) {
                it.copy(status = AppUpdateStatus.READY_TO_INSTALL, errorKind = null)
            } else {
                it.copy(status = AppUpdateStatus.FAILED, errorKind = AppUpdateError.INSTALL_FAILED)
            }
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    override fun clearImageCache() {
        if (mutable.value.imageCacheClearResult == ImageCacheClearResult.CLEARING) return
        val loader = player.imageLoader
        if (loader == null || (loader.memoryCache == null && loader.diskCache == null)) {
            mutable.value = mutable.value.copy(imageCacheClearResult = ImageCacheClearResult.UNAVAILABLE)
            return
        }
        val ticket = identity
        mutable.value = mutable.value.copy(imageCacheClearResult = ImageCacheClearResult.CLEARING)
        viewModelScope.launch {
            val result = try {
                loader.memoryCache?.clear()
                withContext(ioDispatcher) { loader.diskCache?.clear() }
                ImageCacheClearResult.CLEARED
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                ImageCacheClearResult.FAILED
            }
            if (ticket == identity) mutable.value = mutable.value.copy(imageCacheClearResult = result)
        }
    }

    override fun search(query: String) {
        val normalized = query.trim().take(200)
        if (mutable.value.destination == MainDestination.SEARCH) lastLoadedSearchQuery = normalized
        if (normalized.isNotBlank()) updateSearchHistory { store, key -> store.addTerm(key, normalized) }
        if (normalized != mutable.value.query) {
            browseDetailJob?.cancel()
            requestRevision++; requestJob?.cancel()
            artistsRevision++; artistsJob?.cancel()
            albumSearchRevision++; albumSearchJob?.cancel()
            offset = 0
            songsNextCursor = null
            songSourceGap = false
            mutable.value = mutable.value.copy(query = normalized, songs = emptyList(), hasMore = false, loadingMore = false,
                searchPlaylists = emptyList(), notice = null, loading = false,
                artistsLoading = false, artistsLoadingMore = false, artistsHasMore = false, artistsNotice = null,
                albumSearchLoading = false, albumSearchLoadingMore = false, albumSearchHasMore = false, albumSearchNotice = null)
        }
        applyLocalSearch(keepCurrent = true)
        if (mutable.value.destination == MainDestination.SEARCH &&
            (normalized.isBlank() || current()?.let { !online(it) } == true)) {
            if (normalized.isBlank()) {
                mutable.value = mutable.value.copy(artistQuery = "", artists = emptyList(), albumSearchQuery = "",
                    searchAlbums = emptyList(), albumSearchHasMore = false, artistsHasMore = false)
            }
            return
        }
        load(true)
        refreshArtists(normalized)
        searchAlbums(normalized)
    }

    override fun retrySearchSongs() {
        val ui = mutable.value
        if (ui.destination != MainDestination.SEARCH || ui.query.isBlank() || ui.loading || ui.loadingMore) return
        load(reset = !ui.hasMore || !retrySongContinuation || songSourceGap)
    }

    override fun retrySearchArtists() {
        val ui = mutable.value
        if (ui.destination != MainDestination.SEARCH || ui.artistQuery.isBlank() || ui.artistsLoading || ui.artistsLoadingMore) return
        loadArtists(true)
    }

    override fun retrySearchAlbums() {
        val ui = mutable.value
        if (ui.destination != MainDestination.SEARCH || ui.albumSearchQuery.isBlank() || ui.albumSearchLoading || ui.albumSearchLoadingMore) return
        loadAlbumSearch(true)
    }

    override fun selectTab(tab: LibraryTab) {
        if (tab == mutable.value.tab) return
        browseDetailJob?.cancel()
        requestRevision++
        requestJob?.cancel()
        offset = 0
        songsNextCursor = null
        songSourceGap = false
        mutable.value = mutable.value.copy(tab = tab, query = "", songs = emptyList(), hasMore = false,
            loading = false, loadingMore = false)
        if (tab == LibraryTab.ALBUMS) loadAlbums(true) else load(true)
    }

    override fun navigate(destination: MainDestination) {
        val currentState = mutable.value
        val previousDestination = currentState.destination
        val hadDetail = currentState.selectedAlbum != null ||
            currentState.selectedPlaylist != null ||
            currentState.selectedArtist != null
        val hadPickerState = currentState.pickerSongs.isNotEmpty() ||
            currentState.pickerQuery.isNotEmpty() ||
            currentState.pickerLoading ||
            currentState.pickerLoadingMore ||
            currentState.pickerHasMore ||
            currentState.pickerNotice != null
        val needsLibraryCatalogReset = destination == MainDestination.LIBRARY && currentState.tab != LibraryTab.CATALOG
        val needsDiscoverLangSync = destination == MainDestination.DISCOVER &&
            (currentState.songLanguage != currentState.discoverLanguage ||
                currentState.albumLanguage != currentState.discoverLanguage)
        if (destination == previousDestination && !hadDetail && !needsLibraryCatalogReset && !needsDiscoverLangSync) {
            if (hadPickerState) closePlaylistSongPicker()
            if (destination == MainDestination.LIBRARY && currentState.query.isNotBlank()) search("")
            checkAccountSync()
            return
        }
        browseDetailJob?.cancel()
        detailRevision++; detailJob?.cancel()
        playlistRevision++; playlistJob?.cancel()
        closePlaylistSongPicker()
        artistRevision++; artistJob?.cancel(); artistOffset = 0
        pendingArtistVisitId = null
        artistAlbumsRevision++; artistAlbumsJob?.cancel(); artistAlbumsOffset = 0
        mutable.value = mutable.value.copy(
            destination = destination,
            selectedAlbum = null, albumSongs = emptyList(), albumLoading = false, albumNotice = null,
            selectedPlaylist = null, playlistSongs = emptyList(), selectedPlaylistEntries = emptyList(),
            playlistFromCache = false, playlistLoading = false, playlistNotice = null,
            selectedArtist = null, artistSongs = emptyList(), artistLoading = false,
            artistAliases = emptyList(),
            artistLoadingMore = false, artistHasMore = false, artistNotice = null,
            artistAlbums = emptyList(), artistAlbumsLoading = false, artistAlbumsLoadingMore = false,
            artistAlbumsHasMore = false, artistAlbumsNotice = null,
        )
        when (destination) {
            MainDestination.HOME -> {
                if (mutable.value.tab != LibraryTab.CATALOG || mutable.value.query.isNotBlank()) {
                    requestRevision++; requestJob?.cancel()
                    mutable.value = mutable.value.copy(tab = LibraryTab.CATALOG, query = "", artistQuery = "",
                        songs = emptyList(), hasMore = false, loading = false, loadingMore = false)
                }
            }
            MainDestination.DISCOVER -> {
                val leftSearch = previousDestination == MainDestination.SEARCH
                val targetLanguage = mutable.value.discoverLanguage
                val syncLang = mutable.value.songLanguage != targetLanguage || mutable.value.albumLanguage != targetLanguage
                if (syncLang) {
                    mutable.value = mutable.value.copy(songLanguage = targetLanguage, albumLanguage = targetLanguage,
                        songs = emptyList(), albums = emptyList(), artists = emptyList())
                }
                if (leftSearch || mutable.value.tab != LibraryTab.CATALOG || mutable.value.query.isNotBlank() ||
                    mutable.value.artistQuery.isNotBlank()) {
                    requestRevision++; requestJob?.cancel()
                    artistsRevision++; artistsJob?.cancel()
                    mutable.value = mutable.value.copy(tab = LibraryTab.CATALOG, query = "", artistQuery = "",
                        songs = emptyList(), albums = emptyList(), artists = emptyList(), loading = false,
                        loadingMore = false, artistsLoading = false, artistsLoadingMore = false)
                }
            }
            MainDestination.SEARCH -> {
                if (mutable.value.tab != LibraryTab.CATALOG) mutable.value = mutable.value.copy(tab = LibraryTab.CATALOG)
            }
            MainDestination.LIBRARY -> {
                if (mutable.value.tab != LibraryTab.CATALOG) selectTab(LibraryTab.CATALOG)
                else if (mutable.value.query.isNotBlank()) search("")
            }
        }
        if (destination == MainDestination.DISCOVER) {
            prepareSongCatalog(loadIfStale = false)
            prepareAlbumCatalog(loadIfStale = false)
            prepareArtistCatalog(loadIfStale = false)
        }
        checkAccountSync()
    }

    private fun beginHomeSnapshotRefresh(unlockHistoryPreview: Boolean, reuseContinueListening: Boolean = false) {
        homeSnapshotEpoch++
        homeContinueLocked = reuseContinueListening
        recentPlayStats = null
        recentDayPlayStats = null
        continueSearchSongs = emptyList()
        continueSearchReady = searchHistoryStore == null
        recentStatsReady = false
        allStatsReady = false
        favoritesReadyForContinue = false
        homeContinueFailure = null
        if (unlockHistoryPreview) {
            homeHistoryPreviewLocked = true
            mutable.value = mutable.value.copy(homeHistoryPreviewSong = mutable.value.playHistory.firstOrNull())
        }
    }

    private fun maybeUpdateContinueListeningSnapshot(epoch: Long) {
        if (epoch != homeSnapshotEpoch || homeContinueLocked) return
        val snapshot = mutable.value
        if (!(allStatsReady && recentStatsReady && favoritesReadyForContinue && continueSearchReady)) return
        homeContinueLocked = true
        val failure = snapshot.statsNotice ?: snapshot.favoritesNotice ?: homeContinueFailure
        if (failure != null) {
            if (snapshot.homeRefreshing || LibraryRefresh.run.get() != null) {
                mutable.value = snapshot.copy(homeRefreshNotice = failure)
                return
            }
            if (snapshot.continueListeningSongs.isNotEmpty()) return
        }
        val mixed = buildContinueListeningMix(
            recentStats = recentPlayStats?.songs.orEmpty(),
            allTimeStats = (snapshot.homePlayStats ?: snapshot.playStats)?.songs.orEmpty(),
            favorites = snapshot.favoriteSongs,
            recentSearchSongs = continueSearchSongs,
            recentDayStats = recentDayPlayStats?.songs.orEmpty(),
        )
        val songs = if (!snapshot.offline.connected && offlineMedia != null) snapshot.continueListeningSongs else mixed
        mutable.value = snapshot.copy(
            continueListeningSongs = songs,
            homeListeningSnapshotRevision = epoch,
        )
        current()?.takeIf(::online)?.let { connection ->
            val updatedAtMs = System.currentTimeMillis()
            cacheBrowsing(connection) {
                it.copy(continueListeningSongs = songs, continueListeningUpdatedAtMs = updatedAtMs)
            }
        }
    }

    override fun refreshHome() {
        val connection = current() ?: return
        if (homeRefreshJob?.isActive == true || fullRefreshJob?.isActive == true ||
            mutable.value.destination != MainDestination.HOME) return
        if (!online(connection)) {
            offlineMedia?.snapshot(connection)?.let { publishOfflineSnapshot(it.copy(connected = false)) }
            updateSearchHistory { store, key -> store.load(key) }
            emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
            return
        }
        val ticket = identity
        val run = LibraryRefresh()
        homeRefreshRun = run
        mutable.value = mutable.value.copy(homeRefreshing = true, homeRefreshNotice = null)
        homeRefreshJob = viewModelScope.launch(run.context()) {
            try {
                refreshHomeReads()
                run.awaitLoads()
                if (valid(ticket, connection) && mutable.value.homeRefreshNotice == null) {
                    val state = mutable.value
                    val warning = state.homeLibraryNotice ?: state.discoveryNotice ?: state.favoritesNotice
                        ?: ClientNotice.REQUEST_FAILED.takeIf { run.failures().isNotEmpty() }
                    mutable.value = state.copy(homeRefreshNotice = warning)
                }
            } finally {
                if (valid(ticket, connection)) mutable.value = mutable.value.copy(homeRefreshing = false)
            }
        }
    }

    private fun refreshHomeReads(refreshFavoritesOnHome: Boolean = true, fullStats: Boolean = false) {
        beginHomeSnapshotRefresh(unlockHistoryPreview = true)
        loadHomeLibrarySongs()
        if (refreshFavoritesOnHome) refreshFavorites()
        if (fullStats) refreshPlayStats() else refreshHomeStats()
        refreshRecentPlayStats()
        refreshContinueSearchSongs()
        refreshArtistLinkIndex()
        loadDiscovery(force = false, revalidate = true)
    }

    override fun refresh() {
        val connection = current() ?: return
        if (fullRefreshJob?.isActive == true) return
        val ticket = identity
        val run = LibraryRefresh()
        val activeHomeRefresh = homeRefreshJob?.takeIf { it.isActive }
        val sharedRun = homeRefreshRun.takeIf { activeHomeRefresh != null }
        mutable.value = mutable.value.copy(libraryRefreshing = true, libraryRefreshFeedback = null)
        fullRefreshJob = viewModelScope.launch(run.context()) {
            val started = System.nanoTime()
            var result = DiagnosticResult.CANCELLED
            DiagnosticEvents.record(DiagnosticOperation.REFRESH, DiagnosticResult.STARTED)
            try {
                activeHomeRefresh?.join()
                sharedRun?.failures()?.forEach { run.report(it, false) }
                updateSearchHistory { store, key -> store.load(key) }
                offlineMedia?.let { media ->
                    launchRefreshWork(LibraryRefreshSection.LOCAL) {
                        val snapshot = try { media.snapshot(connection) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (error: Exception) { LibraryRefresh.fail(error); return@launchRefreshWork }
                        if (valid(ticket, connection)) publishOfflineSnapshot(snapshot.copy(connected = online(connection)))
                    }
                }
                run.awaitLoads()
                if (!valid(ticket, connection)) return@launch
                val startedOffline = !online(connection)
                if (!startedOffline) {
                    pendingConnectedReload = false
                    offlineMedia?.let {
                        launchRefreshWork(LibraryRefreshSection.PLAYLISTS) {
                            val synced = syncPersonalLibrary(connection, verifyAudioVersions = true)
                            run.report(LibraryRefreshSection.OFFLINE_PLAYLISTS, synced.playlists)
                            run.report(LibraryRefreshSection.OFFLINE_AUDIO, synced.audioVersions)
                        }
                    }
                    if (connection.network.quotaRetryAfterMs() == null) {
                        val now = accountSyncClock()
                        val sync = try {
                            withContext(ioDispatcher) { connection.api.syncState() }
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            null
                        }
                        if (!valid(ticket, connection)) return@launch
                        if (sync != null) {
                            lastSyncAttemptAtMs = now
                            cacheBrowsing(connection) { it.copy(observedSync = sync, syncCheckedAtMs = now) }
                            observeRemoteCheckpoint(connection, sync.playbackCheckpoint, allowAutoSync = true)
                        }
                    }
                    refreshLibraryReads(homeAlreadyRefreshed = activeHomeRefresh != null)
                    run.awaitLoads()
                    if (!valid(ticket, connection)) return@launch
                }
                if (!valid(ticket, connection)) return@launch
                val offline = startedOffline || !online(connection)
                val failures = run.failures()
                result = when {
                    offline -> DiagnosticResult.OFFLINE
                    failures.isNotEmpty() -> DiagnosticResult.PARTIAL
                    else -> DiagnosticResult.OK
                }
                mutable.value = mutable.value.copy(
                    libraryRefreshing = false,
                    libraryRefreshFeedback = LibraryRefreshFeedback(++refreshFeedbackId, offline, failures),
                )
            } finally {
                DiagnosticEvents.record(DiagnosticOperation.REFRESH, result, durationMs = (System.nanoTime() - started) / 1_000_000)
                if (valid(ticket, connection)) {
                    mutable.value = mutable.value.copy(libraryRefreshing = false)
                    viewModelScope.launch {
                        if (!valid(ticket, connection)) return@launch
                        if (pendingConnectedReload && online(connection)) {
                            pendingConnectedReload = false
                            checkAccountSync()
                        } else resumePersonalSync()
                    }
                }
            }
        }
    }

    private fun launchRefreshWork(section: LibraryRefreshSection, block: suspend CoroutineScope.() -> Unit): Job =
        LibraryRefresh.run.get()?.launch(viewModelScope, section, block) ?: viewModelScope.launch(block = block)

    override fun dismissLibraryRefreshFeedback(eventId: Long) {
        if (mutable.value.libraryRefreshFeedback?.id == eventId) {
            mutable.value = mutable.value.copy(libraryRefreshFeedback = null)
        }
    }

    private fun refreshLibraryReads(homeAlreadyRefreshed: Boolean) {
        if (offlineMedia == null) refreshPlaylists()
        loadAlbums(true)
        loadArtists(true)
        if (mutable.value.tab != LibraryTab.ALBUMS) load(true)
        if (mutable.value.destination == MainDestination.SEARCH && mutable.value.albumSearchQuery.isNotBlank()) {
            loadAlbumSearch(true)
        }
        if (homeAlreadyRefreshed) refreshPlayStats()
        else refreshHomeReads(refreshFavoritesOnHome = false, fullStats = true)

        val state = mutable.value
        when {
            state.selectedArtist != null -> {
                loadArtist(true, recordVisit = false)
                loadArtistAlbums(true)
            }
            state.selectedPlaylist != null && offlineMedia == null -> openPlaylist(state.selectedPlaylist)
            state.selectedAlbum != null -> openAlbumInternal(state.selectedAlbum, explicit = false)
        }
    }

    private fun checkAccountSync() {
        val connection = current() ?: return
        if (!online(connection) || !mutable.value.playbackReady || accountSyncJob?.isActive == true ||
            fullRefreshJob?.isActive == true || homeRefreshJob?.isActive == true) return
        if (connection.network.quotaRetryAfterMs() != null) return
        val ticket = identity
        accountSyncJob = viewModelScope.launch {
            val now = accountSyncClock()
            val checkedAt = lastSyncAttemptAtMs.takeIf { it > 0 } ?: browsing.syncCheckedAtMs ?: 0
            val initialEntrySync = !initialCheckpointSyncCompleted
            if (initialEntrySync || checkedAt == 0L || now < checkedAt || now - checkedAt >= ACCOUNT_SYNC_INTERVAL_MS) {
                lastSyncAttemptAtMs = now
                accountSyncEpoch++
                try {
                    val result = withContext(ioDispatcher) { connection.api.syncState() }
                    if (!valid(ticket, connection)) return@launch
                    val allowAutoSync = initialEntrySync && !initialCheckpointSyncCompleted
                    initialCheckpointSyncCompleted = true
                    if (result != null) {
                        cacheBrowsing(connection) { it.copy(observedSync = result, syncCheckedAtMs = now) }
                        observeRemoteCheckpoint(
                            connection,
                            result.playbackCheckpoint,
                            allowAutoSync = allowAutoSync,
                        )
                        if (mutable.value.homeLibraryNotice == ClientNotice.RATE_LIMITED) {
                            mutable.value = mutable.value.copy(homeLibraryNotice = null)
                        }
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: ApiFailure) {
                    if (valid(ticket, connection)) {
                        initialCheckpointSyncCompleted = true
                        browseNotice(connection, error)
                    }
                    if (error.isD1QuotaExceeded) {
                        if (valid(ticket, connection)) mutable.value = mutable.value.copy(homeHydrating = false,
                            homeLibraryNotice = ClientNotice.RATE_LIMITED)
                        return@launch
                    }
                }
            }
            if (valid(ticket, connection) && online(connection) && fullRefreshJob?.isActive != true &&
                homeRefreshJob?.isActive != true) {
                refreshVisibleAccountContent()
                mutable.value = mutable.value.copy(homeHydrating = false)
            }
        }
    }

    private fun shouldReadCatalog(key: String): Boolean {
        val saved = browsing.catalogSlices[key] ?: return true
        val observed = browsing.observedSync?.catalogRevision
        return observed != null && saved.revision != observed
    }

    private fun startCatalogSlice(key: String): Boolean {
        val connection = current() ?: return false
        return online(connection) && attemptedCatalogSlices[key] != accountSyncEpoch && shouldReadCatalog(key)
    }

    private fun refreshVisibleAccountContent() {
        val ui = mutable.value
        val visibleLibraryRevision = browsing.observedSync?.libraryRevision
        val refreshLibrary = if (visibleLibraryRevision == null) !playlistsLoadedOnce
            else browsing.appliedLibraryRevision != visibleLibraryRevision
        if (refreshLibrary && attemptedLibraryEpoch != accountSyncEpoch && playlistsJob?.isActive != true) {
            attemptedLibraryEpoch = accountSyncEpoch
            refreshPlaylists()
        }
        if ((ui.destination == MainDestination.HOME || browsing.artistLinksRevision != null) &&
            artistLinksJob?.isActive != true && startCatalogSlice(ARTIST_LINKS_SLICE)) {
            refreshArtistLinkIndex()
        }
        if (ui.selectedArtist != null) {
            if (artistJob?.isActive != true && artistReopenJob?.isActive != true &&
                startCatalogSlice("artist-detail:${ui.selectedArtist.libraryRef().key}")) {
                loadArtist(true, recordVisit = false)
                loadArtistAlbums(true)
            }
            return
        }
        if (ui.selectedAlbum != null) {
            if (detailJob?.isActive != true && browseDetailJob?.isActive != true &&
                startCatalogSlice("album-detail:${ui.selectedAlbum.id}")) openAlbumInternal(ui.selectedAlbum, explicit = false)
            return
        }
        if (ui.selectedPlaylist != null) {
            if (cachedPlaylist(ui.selectedPlaylist.id) == null && playlistJob?.isActive != true &&
                browseDetailJob?.isActive != true) openPlaylist(ui.selectedPlaylist)
            return
        }
        when (ui.destination) {
            MainDestination.HOME -> {
                if (homeLibraryJob?.isActive != true && startCatalogSlice(HOME_CATALOG_SLICE)) loadHomeLibrarySongs()
                loadListeningOverview()
                if (!refreshLibrary && !favoritesReadyForContinue) {
                    favoritesReadyForContinue = true
                    maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
                }
            }
            MainDestination.DISCOVER -> {
                prepareSongCatalog()
                prepareAlbumCatalog()
                prepareArtistCatalog()
            }
            MainDestination.SEARCH -> {
                if (ui.query.isNotBlank() && lastLoadedSearchQuery != ui.query) {
                    lastLoadedSearchQuery = ui.query
                    load(true)
                    refreshArtists(ui.query)
                    searchAlbums(ui.query)
                }
            }
            MainDestination.LIBRARY -> Unit
        }
    }

    override fun prepareSongCatalog() = prepareSongCatalog(loadIfStale = true)

    private fun prepareSongCatalog(loadIfStale: Boolean) {
        val ui = mutable.value
        if (ui.query.isNotBlank() || ui.tab != LibraryTab.CATALOG || requestJob?.isActive == true) return
        val key = songCatalogSlice(ui.songLanguage, ui.songSort)
        val saved = browsing.catalogSlices[key]
        if (saved != null) {
            offset = saved.nextOffset
            songsNextCursor = saved.nextCursor
            mutable.value = ui.copy(songs = ui.songs.ifEmpty { browsing.songsByLanguage[ui.songLanguage].orEmpty() },
                hasMore = songsNextCursor != null)
        }
        if (loadIfStale && startCatalogSlice(key)) load(true)
    }

    private fun prepareAlbumCatalog(loadIfStale: Boolean = true) {
        if (albumJob?.isActive == true) return
        val ui = mutable.value
        val key = "album:${ui.albumLanguage}"
        val saved = browsing.catalogSlices[key]
        if (saved != null) {
            albumOffset = saved.nextOffset
            albumCursor = saved.nextCursor
            mutable.value = ui.copy(albums = ui.albums.ifEmpty { browsing.albumsByLanguage[ui.albumLanguage].orEmpty() },
                albumsHasMore = albumCursor != null)
        }
        if (loadIfStale && startCatalogSlice(key)) loadAlbums(true)
    }

    private fun prepareArtistCatalog(loadIfStale: Boolean = true) {
        if (artistsJob?.isActive == true) return
        val ui = mutable.value
        val key = "artist:${ui.discoverLanguage}"
        val saved = browsing.catalogSlices[key]
        if (saved != null) {
            artistsOffset = saved.nextOffset
            artistsCursor = saved.nextCursor
            mutable.value = ui.copy(artists = ui.artists.ifEmpty { browsing.artistsByLanguage[ui.discoverLanguage].orEmpty() },
                artistsHasMore = artistsCursor != null)
        }
        if (loadIfStale && startCatalogSlice(key)) loadArtists(true)
    }

    private fun songCatalogSlice(language: String, sort: String) = "song:$language:$sort"
    private fun String.asBrowseLanguage() = if (this in languages) this else "other"

    override fun selectDiscoverLanguage(language: String) {
        if (language !in languages || (
                language == mutable.value.discoverLanguage &&
                    mutable.value.songLanguage == language &&
                    mutable.value.albumLanguage == language
                )
        ) return
        requestRevision++; requestJob?.cancel(); offset = 0; songsNextCursor = null
        albumRevision++; albumJob?.cancel(); albumOffset = 0
        artistsRevision++; artistsJob?.cancel(); artistsOffset = 0
        mutable.value = mutable.value.copy(
            discoverLanguage = language,
            songLanguage = language,
            albumLanguage = language,
            songs = emptyList(), hasMore = false, loading = false, loadingMore = false, notice = null,
            albums = emptyList(), albumsHasMore = false, albumsLoading = false, albumsLoadingMore = false, albumsNotice = null,
            artists = emptyList(), artistsHasMore = false, artistsLoading = false, artistsLoadingMore = false, artistsNotice = null,
        )
        requestJob = null
        albumJob = null
        artistsJob = null
        prepareSongCatalog()
        prepareAlbumCatalog()
        prepareArtistCatalog()
        checkAccountSync()
    }

    override fun selectSongLanguage(language: String) {
        if (language !in languages || language == mutable.value.songLanguage) return
        requestRevision++; requestJob?.cancel(); offset = 0; songsNextCursor = null
        mutable.value = mutable.value.copy(songLanguage = language, songs = emptyList(), hasMore = false,
            loading = false, loadingMore = false)
        requestJob = null
        if (mutable.value.tab == LibraryTab.FAVORITES) load(true) else prepareSongCatalog()
        checkAccountSync()
    }

    override fun selectAlbumLanguage(language: String) {
        if (language !in languages || language == mutable.value.albumLanguage) return
        albumRevision++; albumJob?.cancel(); albumOffset = 0
        mutable.value = mutable.value.copy(albumLanguage = language, albums = emptyList(), albumsHasMore = false,
            albumsLoading = false, albumsLoadingMore = false)
        albumJob = null
        prepareAlbumCatalog()
        checkAccountSync()
    }

    override fun loadMoreAlbums() {
        if (mutable.value.albumsHasMore && !mutable.value.albumsLoading && !mutable.value.albumsLoadingMore) loadAlbums(false)
    }

    private fun loadAlbums(reset: Boolean) {
        val connection = current() ?: return
        if (!online(connection)) {
            val ui = mutable.value
            mutable.value = ui.copy(albums = ui.albums.ifEmpty { browsing.albumsByLanguage[ui.albumLanguage].orEmpty() },
                albumsLoading = false, albumsLoadingMore = false, albumsHasMore = false)
            return
        }
        val ticket = identity
        val revision = ++albumRevision
        val requestedOffset = if (reset) 0 else albumOffset
        val cursor = albumCursor.takeUnless { reset }
        val language = mutable.value.albumLanguage
        val key = "album:$language"
        val catalogRevision = if (reset) browsing.observedSync?.catalogRevision else browsing.catalogSlices[key]?.revision
        albumJob?.cancel()
        mutable.value = mutable.value.copy(albumsLoading = reset, albumsLoadingMore = !reset, albumsNotice = null)
        albumJob = launchRefreshWork(LibraryRefreshSection.CATALOG) {
            try {
                val page = withContext(ioDispatcher) { connection.api.albums(requestedOffset, language, cursor) }
                if (!valid(ticket, connection) || revision != albumRevision) return@launchRefreshWork
                albumOffset = page.nextOffset
                albumCursor = page.nextCursor
                val albums = albumPages.merge(mutable.value.albums, page.albums, reset,
                    preserveCached = offlineMedia != null && (page.hasMore || page.capped))
                mutable.value = mutable.value.copy(
                    albums = albums,
                    albumsLoading = false, albumsLoadingMore = false, albumsHasMore = page.hasMore,
                    albumsNotice = if (page.capped) ClientNotice.PAGE_LIMIT else null)
                cacheBrowsing(connection) { saved ->
                    val retained = saved.albumsByLanguage[language].orEmpty().takeIf { page.hasMore || page.capped }.orEmpty()
                    saved.copy(albumsByLanguage = saved.albumsByLanguage + (language to (albums + retained).distinctBy { it.id }),
                        catalogSlices = saved.catalogSlices + (key to CatalogSlice(catalogRevision, page.nextCursor, page.nextOffset)))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == albumRevision) {
                    if (reset) attemptedCatalogSlices[key] = accountSyncEpoch
                    mutable.value = mutable.value.copy(albumsLoading = false, albumsLoadingMore = false, albumsNotice = browseNotice(connection, error))
                }
            }
        }
    }

    override fun openAlbum(album: Album) = openAlbumInternal(album, explicit = true)

    private fun openAlbumInternal(album: Album, explicit: Boolean) {
        val connection = current() ?: return
        if (!validOpaqueEntityId(album.id)) return
        if (!explicit && browseDetailJob?.isActive == true) return
        ensurePersonalLibrary()
        val canonical = (mutable.value.albums + mutable.value.searchAlbums + mutable.value.artistAlbums).find { it.id == album.id }
            ?: mutable.value.selectedAlbum?.takeIf { it.id == album.id } ?: album
        val catalogRevision = browsing.observedSync?.catalogRevision
        val detailKey = "album-detail:${canonical.id}"
        if (offlineMedia != null) {
            fun select(album: Album, songs: List<Song>, warning: ClientNotice? = null) {
                if (mutable.value.selectedAlbum?.id != album.id) { closePlaylist(); closeArtist() }
                mutable.value = mutable.value.copy(selectedAlbum = album, albumSongs = songs,
                    albumLoading = false, albumNotice = warning)
            }
            val selected = mutable.value.selectedAlbum?.id == canonical.id
            openBrowsingDetail(connection, browsing.albumDetails[canonical.id].takeUnless { selected }, selected, explicit,
                fetch = {
                    connection.api.album(canonical.id).also { if (it.album.id != canonical.id) throw ApiFailure(Failure.INVALID_RESPONSE) }
                },
                show = { detail, cached ->
                    select(detail.album, detail.songs)
                    if (!cached) cacheBrowsing(connection) { it.copy(albumDetails = it.albumDetails + (canonical.id to detail),
                        catalogSlices = it.catalogSlices + (detailKey to CatalogSlice(catalogRevision))) }
                },
                fail = { warning ->
                    attemptedCatalogSlices[detailKey] = accountSyncEpoch
                    if (warning == null) mutable.value = mutable.value.copy(albumLoading = false)
                    else select(canonical, mutable.value.albumSongs.takeIf { selected }.orEmpty(), warning)
                },
            )
            return
        }
        if (mutable.value.selectedAlbum?.id != canonical.id) {
            closePlaylist()
            closeArtist()
        }
        val ticket = identity
        val revision = ++detailRevision
        detailJob?.cancel()
        val previousSongs = mutable.value.albumSongs.takeIf { mutable.value.selectedAlbum?.id == canonical.id }.orEmpty()
        mutable.value = mutable.value.copy(selectedAlbum = canonical, albumSongs = previousSongs, albumLoading = true, albumNotice = null)
        detailJob = launchRefreshWork(LibraryRefreshSection.DETAIL) {
            try {
                val detail = withContext(ioDispatcher) { connection.api.album(canonical.id) }
                if (!valid(ticket, connection) || revision != detailRevision) return@launchRefreshWork
                if (detail.album.id != canonical.id) throw ApiFailure(Failure.INVALID_RESPONSE)
                mutable.value = mutable.value.copy(selectedAlbum = detail.album, albumSongs = detail.songs, albumLoading = false)
                cacheBrowsing(connection) { it.copy(albumDetails = it.albumDetails + (canonical.id to detail),
                    catalogSlices = it.catalogSlices + (detailKey to CatalogSlice(catalogRevision))) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == detailRevision)
                    mutable.value = mutable.value.copy(albumLoading = false, albumNotice = notice(error))
            }
        }
    }

    override fun closeAlbum() {
        browseDetailJob?.cancel()
        detailRevision++; detailJob?.cancel()
        mutable.value = mutable.value.copy(selectedAlbum = null, albumSongs = emptyList(), albumLoading = false, albumNotice = null)
    }

    private fun loadHomeLibrarySongs() {
        val connection = current() ?: return
        if (!online(connection)) return
        val existing = homeLibraryJob?.takeIf { it.isActive }
        if (existing != null) {
            LibraryRefresh.run.get()?.joinExisting(LibraryRefreshSection.CATALOG, existing)
            return
        }
        val ticket = identity
        val revision = ++homeLibraryRevision
        val catalogRevision = browsing.observedSync?.catalogRevision
        mutable.value = mutable.value.copy(homeLibraryLoading = true)
        homeLibraryJob = launchRefreshWork(LibraryRefreshSection.CATALOG) {
            try {
                val page = withContext(ioDispatcher) { connection.api.recentLibrarySongs() }
                if (!valid(ticket, connection) || revision != homeLibraryRevision) return@launchRefreshWork
                val tracks = page.songs.take(HOME_LIBRARY_LIMIT)
                val snapshot = mutable.value
                if (page.partialSources) {
                    attemptedCatalogSlices[HOME_CATALOG_SLICE] = accountSyncEpoch
                    LibraryRefresh.fail()
                    mutable.value = snapshot.copy(homeLibrarySongs = snapshot.homeLibrarySongs.ifEmpty { tracks },
                        homeLibraryLoading = false, homeLibraryNotice = ClientNotice.SOME_SOURCES_UNAVAILABLE)
                    return@launchRefreshWork
                }
                mutable.value = snapshot.copy(homeLibrarySongs = tracks, homeLibraryLoading = false, homeLibraryNotice = null)
                cacheBrowsing(connection) { it.copy(homeLibrarySongs = tracks,
                    catalogSlices = it.catalogSlices + (HOME_CATALOG_SLICE to CatalogSlice(catalogRevision))) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == homeLibraryRevision) {
                    attemptedCatalogSlices[HOME_CATALOG_SLICE] = accountSyncEpoch
                    val warning = browseNotice(connection, error) ?: ClientNotice.REQUEST_FAILED
                    mutable.value = mutable.value.copy(homeLibraryLoading = false, homeLibraryNotice = warning)
                }
            }
        }
    }

    override fun loadMore() {
        if (mutable.value.hasMore && !mutable.value.loadingMore && !mutable.value.loading) load(false)
    }

    private fun load(reset: Boolean) {
        val connection = current() ?: return
        val ticket = identity
        val snapshot = mutable.value
        val query = snapshot.query
        val tab = snapshot.tab
        val language = if (snapshot.destination == MainDestination.SEARCH && tab == LibraryTab.CATALOG) "all" else snapshot.songLanguage
        val key = songCatalogSlice(language, snapshot.songSort)
        val catalogRevision = if (reset) browsing.observedSync?.catalogRevision else browsing.catalogSlices[key]?.revision
        if (!online(connection)) {
            if (query.isNotBlank()) applyLocalSearch(keepCurrent = true)
            else if (snapshot.songs.isEmpty()) {
                val saved = if (tab == LibraryTab.FAVORITES) snapshot.favoriteSongs
                else browsing.songsByLanguage[language].orEmpty()
                mutable.value = snapshot.copy(songs = saved)
            }
            mutable.value = mutable.value.copy(loading = false, loadingMore = false, hasMore = false)
            return
        }
        val requestedOffset = if (reset) 0 else offset
        val requestedCursor = if (reset) null else songsNextCursor
        val revision = ++requestRevision
        requestJob?.cancel()
        retrySongContinuation = false
        mutable.value = snapshot.copy(loading = reset, loadingMore = !reset,
            notice = ClientNotice.SOME_SOURCES_UNAVAILABLE.takeIf { songSourceGap })
        requestJob = launchRefreshWork(LibraryRefreshSection.CATALOG) {
            try {
                val page = withContext(ioDispatcher) {
                    if (tab == LibraryTab.FAVORITES) {
                        val songs = connection.api.favorites().filter {
                            (language == "all" || it.language == language) &&
                                (query.isBlank() || listOf(it.title, it.artist, it.album).any { value -> value.contains(query, true) })
                        }
                        SongPage(songs, 0, false)
                    } else if (requestedCursor != null) {
                        connection.api.songs(query, requestedOffset, language, snapshot.songSort, cursor = requestedCursor)
                    } else {
                        connection.api.songs(query, requestedOffset, language, snapshot.songSort)
                    }
                }
                if (!valid(ticket, connection) || revision != requestRevision) return@launchRefreshWork
                // A short continuation can finish on the next page. An unavailable source can
                // leave a hole behind the shared offset, which only a fresh search can fill.
                val newSourceGap = query.isNotBlank() && page.partialSources && !page.retryContinuation
                if (page.partialSources) {
                    if (reset && query.isBlank() && tab == LibraryTab.CATALOG) attemptedCatalogSlices[key] = accountSyncEpoch
                    LibraryRefresh.fail()
                    if (reset && LibraryRefresh.run.get() != null && mutable.value.songs.isNotEmpty()) {
                        songSourceGap = songSourceGap || newSourceGap
                        mutable.value = mutable.value.copy(loading = false, notice = ClientNotice.SOME_SOURCES_UNAVAILABLE)
                        return@launchRefreshWork
                    }
                }
                songSourceGap = newSourceGap || (!reset && songSourceGap)
                offset = page.nextOffset
                songsNextCursor = page.nextCursor
                retrySongContinuation = page.retryContinuation
                val incomplete = page.partialSources || songSourceGap || page.hasMore || page.capped
                val songs = songPages.merge(mutable.value.songs, page.songs, reset,
                    preserveCached = offlineMedia != null && incomplete)
                mutable.value = mutable.value.copy(
                    songs = songs,
                    loading = false, loadingMore = false, hasMore = page.hasMore,
                    notice = when { page.partialSources || songSourceGap -> ClientNotice.SOME_SOURCES_UNAVAILABLE
                        page.capped -> ClientNotice.PAGE_LIMIT
                        else -> null })
                if (tab == LibraryTab.CATALOG) cacheBrowsing(connection) { saved ->
                    if (query.isNotBlank()) saved.copy(searchSongs = (page.songs + saved.searchSongs).distinctBy { it.id })
                    else {
                        val retained = saved.songsByLanguage[language].orEmpty().takeIf { incomplete }.orEmpty()
                        val slices = saved.catalogSlices.filterKeys { it == key || !it.startsWith("song:$language:") }
                        saved.copy(songsByLanguage = saved.songsByLanguage + (language to (songs + retained).distinctBy { it.id }),
                            catalogSlices = if (page.partialSources) slices else slices + (key to CatalogSlice(catalogRevision, page.nextCursor, page.nextOffset)))
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == requestRevision) {
                    if (reset && query.isBlank() && tab == LibraryTab.CATALOG) attemptedCatalogSlices[key] = accountSyncEpoch
                    retrySongContinuation = !reset
                    val warning = browseNotice(connection, error)
                        ?: ClientNotice.SOME_SOURCES_UNAVAILABLE.takeIf { songSourceGap }
                    mutable.value = mutable.value.copy(loading = false, loadingMore = false, notice = warning)
                }
            }
        }
    }

    override fun refreshPlaylists() {
        val connection = current() ?: return
        if (offlineMedia != null) {
            if (!online(connection) || playlistsJob?.isActive == true || mutable.value.libraryRefreshing) return
            pendingPersonalSync = false
            val ticket = identity
            val observed = browsing.observedSync?.libraryRevision
            playlistsJob = launchRefreshWork(LibraryRefreshSection.PLAYLISTS) {
                try { syncPersonalLibrary(connection, verifyAudioVersions = false) }
                finally {
                    if (valid(ticket, connection)) {
                        playlistsJob = null
                        resumePersonalSync()
                        if (observed != browsing.observedSync?.libraryRevision) checkAccountSync()
                    }
                }
            }
            return
        }
        refreshPersonalLibrary()
        val ticket = identity
        val revision = ++playlistsRevision
        playlistsJob?.cancel()
        mutable.value = mutable.value.copy(playlistsLoading = true, playlistsNotice = null)
        playlistsJob = launchRefreshWork(LibraryRefreshSection.PLAYLISTS) {
            try {
                val (items, shelf) = withContext(ioDispatcher) {
                    val rows = connection.api.playlists()
                    val order = try { connection.api.playlistShelf() } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        LibraryRefresh.fail(error)
                        null
                    }
                    rows to order
                }
                if (!valid(ticket, connection) || revision != playlistsRevision) return@launchRefreshWork
                val retainedItems = retainFavoriteSummary(items)
                val selected = mutable.value.selectedPlaylist
                val updated = selected?.let { detail ->
                    retainedItems.firstOrNull { it.id == detail.id }?.let { summary ->
                        // Keep the editable revision paired with the members from that response.
                        if (summary.revision == detail.revision) detail.mergeRevisions(summary) else detail.mergeCoverRevision(summary)
                    }
                }
                if (selected != null && updated == null) closePlaylist()
                playlistsLoadedOnce = true
                mutable.value = mutable.value.copy(playlists = retainedItems, playlistShelf = shelf ?: mutable.value.playlistShelf,
                    playlistsLoading = false, selectedPlaylist = updated, playlistsNotice = null)
                favoritesLoadedOnce = true
                refreshFavorites()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playlistsRevision) {
                    mutable.value = mutable.value.copy(playlistsLoading = false, playlistsNotice = notice(error))
                    refreshFavorites()
                }
            }
        }
    }

    private fun ensurePersonalLibrary() {
        if (offlineMedia != null) return
        if (!personalLibraryUnsupported && mutable.value.personalLibrary == null && personalLibraryJob?.isActive != true) {
            refreshPersonalLibrary()
        }
    }

    private fun refreshAfterLibraryMutation() {
        if (offlineMedia == null) refreshPlaylists()
        else {
            pendingPersonalSync = true
            resumePersonalSync()
        }
    }

    private fun resumePersonalSync() {
        if (pendingPersonalSync) refreshPlaylists()
    }

    override fun refreshPersonalLibrary() {
        if (offlineMedia != null) {
            refreshPlaylists()
            return
        }
        val connection = current() ?: return
        if (!online(connection) || mutable.value.libraryMutationBusy) {
            LibraryRefresh.run.get()?.report(LibraryRefreshSection.PLAYLISTS, false)
            return
        }
        val ticket = identity
        val request = ++personalLibraryRequest
        personalLibraryJob?.cancel()
        personalLibraryJob = launchRefreshWork(LibraryRefreshSection.PLAYLISTS) {
            try {
                val result = withContext(ioDispatcher) { connection.api.personalLibrary() }
                if (!valid(ticket, connection) || request != personalLibraryRequest) return@launchRefreshWork
                personalLibraryUnsupported = result == null
                mutable.value = mutable.value.copy(personalLibrary = result, personalLibraryNotice = null)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && request == personalLibraryRequest) {
                    mutable.value = mutable.value.copy(personalLibraryNotice = notice(error))
                }
            }
        }
    }

    private suspend fun syncPersonalLibrary(connection: ActiveConnection, verifyAudioVersions: Boolean): OfflineMediaRepository.LibrarySyncResult {
        val media = requireNotNull(offlineMedia)
        val ticket = identity
        val mutationVersion = mutable.value.libraryMutationVersion
        val previousBrowsing = browsing
        val previousFavorite = knownFavoriteSummary
        val libraryRevision = browsing.observedSync?.libraryRevision
        try {
            browsingWrites.withLock { if (!valid(ticket, connection)) return OfflineMediaRepository.LibrarySyncResult(false, false) }
            val result = try {
                media.refreshLibrary(connection, verifyAudioVersions, onlyChangedPlaylists = !verifyAudioVersions,
                    observedLibraryRevision = libraryRevision)
            }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                LibraryRefresh.fail(error)
                return OfflineMediaRepository.LibrarySyncResult(false, false)
            }
            if (result.temporarilyUnavailable) recheckBrowsingConnection(connection)
            if (result.needsSessionVerification) (connections as? ConnectionManager)?.requestVerification(connection)
            val saved = readBrowsing(connection)
            if (!valid(ticket, connection) || mutable.value.libraryMutationBusy || mutable.value.libraryMutationVersion != mutationVersion) return result

            evictDeletedPlaylists(saved.deletedPlaylistIds)
            val currentSummaries = (browsing.playlists.orEmpty() + mutable.value.playlists).groupBy { it.id }
            val merged = saved.playlists?.filterNot { it.id in deletedPlaylistIds }?.map { row ->
                (listOf(row) + currentSummaries[row.id].orEmpty()).reduce(PlaylistSummary::mergeRevisions)
            }
            val confirmedSummaries = result.summariesUpdated && merged != null
            val summaryById = merged.orEmpty().associateBy { it.id }
            val details = (saved.playlistDetails + browsing.playlistDetails).asSequence()
                .filterNot { it.playlist.id in deletedPlaylistIds }
                .groupBy { it.playlist.id }.values.map { sameId ->
                    val detail = sameId.reduce(PlaylistDetail::mergeDetail)
                    val summary = summaryById[detail.playlist.id]
                    if (summary == null) detail else detail.copy(playlist = detail.playlist.mergeCoverRevision(summary))
                }
            browsing = browsing.copy(
                playlists = if (confirmedSummaries) merged else browsing.playlists,
                playlistShelf = saved.playlistShelf ?: browsing.playlistShelf,
                personalLibrary = saved.personalLibrary?.let { library -> library.copy(items = library.items.filterNot { item ->
                    item.ref.kind == LibraryItemKind.PLAYLIST && item.ref.id in deletedPlaylistIds
                }) } ?: browsing.personalLibrary,
                personalLibraryUnsupported = saved.personalLibraryUnsupported,
                playlistDetails = details,
                albumDetails = browsing.albumDetails + saved.albumDetails + browsing.albumDetails.filter { (id, detail) ->
                    previousBrowsing.albumDetails[id] !== detail
                },
                artistDetails = browsing.artistDetails + saved.artistDetails + browsing.artistDetails.filter { (id, detail) ->
                    previousBrowsing.artistDetails[id] !== detail
                },
            )
            if (confirmedSummaries) {
                playlistsLoadedOnce = true
                val current = mutable.value
                mutable.value = current.copy(playlists = browsing.playlists.orEmpty(), playlistShelf = browsing.playlistShelf,
                    personalLibrary = browsing.personalLibrary.takeUnless { browsing.personalLibraryUnsupported },
                    playlistsNotice = null, personalLibraryNotice = null)
            }
            val favorite = browsing.playlistDetails.firstOrNull { it.playlist.kind == "favorite" }
            when {
                result.favoriteDetail != null -> publishFavorites(result.favoriteDetail, persist = false)
                favorite != null -> showCachedFavorites(favorite)
                confirmedSummaries && browsing.playlists?.none { it.kind == "favorite" } == true &&
                    knownFavoriteSummary === previousFavorite -> {
                    knownFavoriteSummary = null
                    knownFavoriteDetail = null
                    publishFavorites(null, persist = false)
                }
            }
            mutable.value.selectedPlaylist?.let { selected ->
                val detail = cachedPlaylist(selected.id)
                    ?.let { it.copy(playlist = it.playlist.mergeCoverRevision(selected)) }
                val summary = summaryById[selected.id] ?: detail?.playlist
                if (detail != null && (detail.playlist.revision > selected.revision ||
                        detail.playlist.revision == selected.revision && mutable.value.playlistFromCache)) {
                    mutable.value = mutable.value.showCachedPlaylist(detail)
                } else if (summary != null) {
                    mutable.value = mutable.value.copy(selectedPlaylist = selected.mergeCoverRevision(summary))
                }
            }
            applyLocalSearch(keepCurrent = true, playlistsOnly = online(connection))
            if (result.playlists && confirmedSummaries && libraryRevision != null &&
                result.observedLibraryRevision == libraryRevision) {
                cacheBrowsing(connection) { it.copy(appliedLibraryRevision = libraryRevision) }
            }
            return result
        } finally {
            if (valid(ticket, connection)) {
                favoritesLoadedOnce = true
                favoritesReadyForContinue = true
                maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
            }
        }
    }

    override fun openPlaylist(playlist: PlaylistSummary) {
        val connection = current() ?: return
        if (offlineMedia != null) {
            openBrowsingPlaylist(connection, playlist, explicit = true)
            return
        }
        val canonical = mutable.value.playlists.find { it.id == playlist.id }
            ?: mutable.value.selectedPlaylist?.takeIf { it.id == playlist.id }
            ?: mutable.value.offline.playlists.firstOrNull { it.playlist.id == playlist.id }?.playlist ?: return
        val samePlaylist = mutable.value.selectedPlaylist?.id == canonical.id
        if (!samePlaylist) {
            closeAlbum()
            closeArtist()
            closePlaylistSongPicker()
        }
        val ticket = identity
        val revision = ++playlistRevision
        playlistJob?.cancel()
        val previous = mutable.value
        mutable.value = previous.copy(selectedPlaylist = if (samePlaylist) previous.selectedPlaylist else canonical,
            playlistSongs = previous.playlistSongs.takeIf { samePlaylist }.orEmpty(),
            selectedPlaylistEntries = previous.selectedPlaylistEntries.takeIf { samePlaylist }.orEmpty(),
            playlistSongSort = if (samePlaylist) mutable.value.playlistSongSort else PlaylistSongSortMode.DEFAULT,
            playlistLoading = true, playlistNotice = null)
        playlistJob = launchRefreshWork(LibraryRefreshSection.DETAIL) {
            try {
                val detail = withContext(ioDispatcher) { connection.api.playlist(canonical.id) }
                if (!valid(ticket, connection) || revision != playlistRevision ||
                    mutable.value.selectedPlaylist?.id != canonical.id) return@launchRefreshWork
                publishPlaylist(detail)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playlistRevision)
                    mutable.value = mutable.value.copy(playlistLoading = false, playlistNotice = notice(error))
            }
        }
    }

    private fun cachedPlaylist(id: String): PlaylistDetail? {
        if (id in deletedPlaylistIds) return null
        return browsing.playlistDetails.firstOrNull { it.playlist.id == id }
            ?: mutable.value.offline.playlists.firstOrNull { it.playlist.id == id }
    }

    private fun openBrowsingPlaylist(connection: ActiveConnection, playlist: PlaylistSummary, explicit: Boolean, force: Boolean = false) {
        if (playlist.id in deletedPlaylistIds) return
        val same = mutable.value.selectedPlaylist?.id == playlist.id
        fun select() {
            if (mutable.value.selectedPlaylist?.id == playlist.id) return
            closeAlbum(); closeArtist(); closePlaylistSongPicker()
            mutable.value = mutable.value.copy(selectedPlaylist = playlist, playlistSongs = emptyList(),
                selectedPlaylistEntries = emptyList(), playlistFromCache = false, playlistSongSort = PlaylistSongSortMode.DEFAULT)
        }
        val audioReadVersion = offlineMedia?.playlistAudioReadVersion(connection)
        val cached = cachedPlaylist(playlist.id)
        val libraryRevision = browsing.observedSync?.libraryRevision
        if (cached != null && !force && cached.playlist.revision >= playlist.revision && libraryRevision != null &&
            browsing.appliedLibraryRevision == libraryRevision) {
            select()
            mutable.value = mutable.value.showCachedPlaylist(cached)
            checkAccountSync()
            return
        }
        openBrowsingDetail(connection, cached.takeUnless { same }, same, explicit, playlistId = playlist.id,
            fetch = {
                connection.api.playlist(playlist.id).also { if (it.playlist.id != playlist.id) throw ApiFailure(Failure.INVALID_RESPONSE) }
            },
            show = show@{ detail, cached ->
                if (playlist.id in deletedPlaylistIds) return@show
                select()
                if (cached) mutable.value = mutable.value.showCachedPlaylist(detail)
                else publishPlaylist(detail, audioReadVersion = audioReadVersion)
            },
            fail = fail@{ warning ->
                if (playlist.id in deletedPlaylistIds) return@fail
                if (warning != null) select()
                mutable.value = mutable.value.copy(playlistLoading = false, playlistNotice = warning)
            },
        )
    }

    private fun <Detail> openBrowsingDetail(
        connection: ActiveConnection, saved: Detail?, alreadyOpen: Boolean, explicit: Boolean, playlistId: String? = null,
        fetch: (() -> Detail)?, show: (Detail, cached: Boolean) -> Unit, fail: (ClientNotice?) -> Unit,
    ): Job? {
        browseDetailJob?.cancel()
        if (saved != null) show(saved, true)
        if (fetch == null || !online(connection)) {
            if (saved == null && !alreadyOpen && explicit) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
            return null
        }
        val ticket = identity
        browseDetailPlaylistId = playlistId
        val job = launchRefreshWork(LibraryRefreshSection.DETAIL) {
            try {
                val result = withContext(ioDispatcher) { fetch() }
                if (!valid(ticket, connection)) return@launchRefreshWork
                browseDetailJob = null
                browseDetailPlaylistId = null
                show(result, false)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (!valid(ticket, connection)) return@launchRefreshWork
                browseDetailJob = null
                browseDetailPlaylistId = null
                val warning = browseNotice(connection, error)
                if (warning != null || alreadyOpen || saved != null) fail(warning)
                else if (explicit) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
            }
        }
        browseDetailJob = job
        return job
    }

    override fun closePlaylist() {
        browseDetailJob?.cancel()
        playlistRevision++; playlistJob?.cancel()
        closePlaylistSongPicker()
        mutable.value = mutable.value.copy(selectedPlaylist = null, playlistSongs = emptyList(), selectedPlaylistEntries = emptyList(),
            playlistFromCache = false, playlistSongSort = PlaylistSongSortMode.DEFAULT, playlistLoading = false, playlistNotice = null)
    }

    override fun selectPlaylistSort(mode: PlaylistSortMode) {
        val connection = current() ?: return
        if (mutable.value.playlistSortMode == mode) return
        mutable.value = mutable.value.copy(playlistSortMode = mode)
        val store = playlistPreferences ?: return
        val accountIdentity = HistoryIdentity(connection.network.address.origin, connection.auth.account.id)
        viewModelScope.launch(ioDispatcher) {
            runCatching { store.writeSortMode(accountIdentity, mode) }
        }
    }

    override fun selectPlaylistSongSort(mode: PlaylistSongSortMode) {
        if (mutable.value.playlistSongSort == mode) return
        mutable.value = mutable.value.copy(playlistSongSort = mode)
    }

    override fun refreshPlaylist() {
        val connection = current() ?: return
        val playlist = mutable.value.selectedPlaylist ?: return
        if (offlineMedia != null) openBrowsingPlaylist(connection, playlist, explicit = true, force = true)
        else openPlaylist(playlist)
    }
    override fun refreshFavorites() { loadFavorites(false) }
    override fun playFavorites() {
        if (allowLocalPlayback()) loadFavorites(true)
    }

    private fun rememberFavoriteSummary(summary: PlaylistSummary): PlaylistSummary? {
        if (current() !== favoriteOwner || favoriteOwner == null || summary.kind != "favorite") return null
        val known = knownFavoriteSummary
        if (known != null && summary.id != known.id) return null
        return (known?.mergeRevisions(summary) ?: summary).also { knownFavoriteSummary = it }
    }

    private fun currentFavoriteDetail(): PlaylistDetail? {
        val known = knownFavoriteSummary ?: return null
        return knownFavoriteDetail?.takeIf {
            it.playlist.id == known.id && it.playlist.revision >= known.revision
        }?.let { it.copy(playlist = it.playlist.mergeCoverRevision(known)) }
    }

    private fun showCachedFavorites(detail: PlaylistDetail) {
        if (!mergePlaylist(detail.playlist) || currentFavoriteDetail() != null) return
        mutable.value = mutable.value.copy(favoriteSongs = detail.entries.map { it.song },
            favoriteSongIds = detail.songIds.toSet(), latestFavoriteCoverUrl = detail.latestFavoriteCoverUrl(), favoritesNotice = null)
    }

    private fun retainFavoriteSummary(items: List<PlaylistSummary>): List<PlaylistSummary> {
        items.firstOrNull { it.kind == "favorite" }?.let(::rememberFavoriteSummary)
        val known = knownFavoriteSummary ?: return items
        val result = items.mapNotNull { item -> when {
            item.id == known.id -> known
            item.kind == "favorite" -> null
            else -> item
        } }.toMutableList()
        if (result.none { it.id == known.id }) {
            val previous = mutable.value.playlists.indexOfFirst { it.id == known.id }.coerceAtLeast(0)
            result.add(previous.coerceAtMost(result.size), known)
        }
        return result
    }

    /** One monotonic publication gate for GETs, writes and system acknowledgements. */
    private fun publishFavorites(
        incoming: PlaylistDetail?, notifySystem: Boolean = true, persist: Boolean = true, audioReadVersion: Long? = null,
    ): PlaylistDetail? {
        val accepted = incoming != null && mergePlaylist(incoming.playlist)
        if (!accepted && knownFavoriteSummary != null) {
            val retained = currentFavoriteDetail()
            val snapshot = mutable.value
            val selectedFavorite = snapshot.selectedPlaylist?.id == knownFavoriteSummary?.id
            mutable.value = snapshot.copy(favoritesLoading = false,
                favoritesNotice = if (retained == null) ClientNotice.REQUEST_FAILED else null,
                selectedPlaylist = if (selectedFavorite && retained != null) retained.playlist else snapshot.selectedPlaylist,
                selectedPlaylistEntries = if (selectedFavorite && retained != null) retained.entries else snapshot.selectedPlaylistEntries,
                playlistSongs = if (selectedFavorite && retained != null) retained.songs else snapshot.playlistSongs,
                playlistLoading = if (selectedFavorite) false else snapshot.playlistLoading,
                playlistNotice = if (selectedFavorite) { if (retained == null) ClientNotice.REQUEST_FAILED else null } else snapshot.playlistNotice)
            return retained
        }
        if (incoming != null && !accepted) return null
        val detail = incoming?.let { it.copy(playlist = it.playlist.mergeCoverRevision(requireNotNull(knownFavoriteSummary))) }
        if (detail != null) {
            knownFavoriteDetail = detail
            if (persist) rememberOfflinePlaylist(detail, audioReadVersion)
        }
        val snapshot = mutable.value
        val selectedFavorite = detail != null && snapshot.selectedPlaylist?.id == detail.playlist.id
        mutable.value = snapshot.copy(favoriteSongs = detail?.entries?.map { it.song }.orEmpty(),
            favoriteSongIds = detail?.entries?.map { it.song.id }?.toSet().orEmpty(),
            latestFavoriteCoverUrl = detail?.latestFavoriteCoverUrl(), favoritesLoading = false, favoritesNotice = null,
            selectedPlaylist = if (selectedFavorite) detail.playlist else snapshot.selectedPlaylist,
            selectedPlaylistEntries = if (selectedFavorite) detail.entries else snapshot.selectedPlaylistEntries,
            playlistSongs = if (selectedFavorite) detail.songs else snapshot.playlistSongs,
            playlistFromCache = !selectedFavorite && snapshot.playlistFromCache,
            playlistLoading = if (selectedFavorite) false else snapshot.playlistLoading,
            playlistNotice = if (selectedFavorite) null else snapshot.playlistNotice)
        if (notifySystem && detail != null) current()?.let { systemMediaFavorites?.publish(it, detail, favoritePublisher) }
        favoritesLoadedOnce = true
        favoritesReadyForContinue = true
        maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
        return detail
    }

    private data class PlaylistPlaybackRead(val detail: PlaylistDetail, val audioReadVersion: Long?)

    private suspend fun favoriteForPlayback(connection: ActiveConnection, detail: PlaylistDetail?,
        ticket: Long, revision: Long, audioReadVersion: Long?): PlaylistPlaybackRead? {
        publishFavorites(detail, audioReadVersion = audioReadVersion)?.let { return PlaylistPlaybackRead(it, audioReadVersion) }
        val known = knownFavoriteSummary ?: return null
        val retryAudioReadVersion = offlineMedia?.playlistAudioReadVersion(connection)
        val retry = withContext(ioDispatcher) { readFavorites(connection, known) }
        if (!valid(ticket, connection) || revision != playRevision) return null
        val complete = publishFavorites(retry, audioReadVersion = retryAudioReadVersion) ?: throw ApiFailure(Failure.REQUEST)
        return PlaylistPlaybackRead(complete, retryAudioReadVersion)
    }

    private fun loadFavorites(playAfter: Boolean) {
        val connection = current() ?: return
        val known = mutable.value.playlists.find { it.kind == "favorite" } ?: knownFavoriteSummary
        if (!online(connection)) {
            if (playAfter) playLocalCollection(mutable.value.favoriteSongs, playlistId = known?.id)
            return
        }
        val ticket = identity
        val audioReadVersion = offlineMedia?.playlistAudioReadVersion(connection)
        mutable.value = mutable.value.copy(favoritesLoading = true, favoritesNotice = null)
        if (playAfter) {
            val revision = beginPlaybackCommand()
            playJob?.cancel()
            playJob = viewModelScope.launch {
                try {
                    val detail = withContext(ioDispatcher) { readFavorites(connection, known) }
                    if (!valid(ticket, connection) || revision != playRevision) return@launch
                    val complete = favoriteForPlayback(connection, detail, ticket, revision, audioReadVersion)
                    if (complete != null && complete.detail.songs.isNotEmpty()) {
                        connectPlayer(connection)
                        if (valid(ticket, connection) && revision == playRevision) {
                            val latest = currentFavoriteDetail() ?: throw ApiFailure(Failure.REQUEST)
                            val songs = playbackRecordings(connection, latest.songs, complete.audioReadVersion)
                            if (songs.isNotEmpty()) startPlaylist(latest.playlist, songs, shuffle = false)
                        }
                    }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    if (valid(ticket, connection) && revision == playRevision) {
                        val fallback = offlineMedia != null && error.isBrowsingUnavailable()
                        val warning = browseNotice(connection, error)
                        mutable.value = mutable.value.copy(favoritesLoading = false, favoritesNotice = warning)
                        if (fallback) {
                            val favoriteId = mutable.value.playlists.find { it.kind == "favorite" }?.id ?: known?.id
                            playLocalCollection(mutable.value.favoriteSongs, playlistId = favoriteId)
                        }
                    }
                }
            }
            return
        }
        val revision = ++favoritesRevision
        favoritesJob?.cancel()
        favoritesJob = launchRefreshWork(LibraryRefreshSection.PLAYLISTS) {
            try {
                val detail = withContext(ioDispatcher) { readFavorites(connection, known) }
                if (!valid(ticket, connection) || revision != favoritesRevision) return@launchRefreshWork
                publishFavorites(detail, audioReadVersion = audioReadVersion)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == favoritesRevision) {
                    mutable.value = mutable.value.copy(favoritesLoading = false, favoritesNotice = browseNotice(connection, error))
                }
            } finally {
                if (valid(ticket, connection) && revision == favoritesRevision && !favoritesReadyForContinue) {
                    favoritesReadyForContinue = true
                    maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
                }
            }
        }
    }

    private fun readFavorites(connection: ActiveConnection, known: PlaylistSummary?): PlaylistDetail? {
        val favorite = known ?: connection.api.playlists().find { it.kind == "favorite" }
        return favorite?.let { connection.api.playlist(it.id) }
    }

    private fun beginPlaybackCommand(): Long {
        homeHistoryPreviewLocked = true
        initialCheckpointSyncCompleted = true
        queueRestoreRevision++
        queueRestoreJob?.cancel()
        checkpointResumeJob?.cancel()
        checkpointResumeJob = null
        syncedQueueFingerprint = null
        pendingRestoredFingerprint = null
        startupPreviewPlayback = null
        playOnRestoreComplete = false
        mutable.value = mutable.value.copy(queueRestoring = false, syncedQueueSourceLabel = null)
        return ++playRevision
    }
    private fun renderHistory() {
        val playedAt = historyEntries.associate { it.id to it.playedAt }
        historyResolveFailures.keys.retainAll(playedAt.keys)
        val snapshot = mutable.value
        val live = (snapshot.playback.queue + snapshot.songs + snapshot.favoriteSongs +
            snapshot.albumSongs + snapshot.playlistSongs).associateBy { it.id }
        val rendered = historyEntries.map { entry ->
            val stored = entry.toSong()
            (historySongs[entry.id] ?: live[entry.id])?.let { songContext(it, stored, preserveCover = false) } ?: stored
        }
        val preview = if (!homeHistoryPreviewLocked && snapshot.homeHistoryPreviewSong == null) {
            rendered.firstOrNull()
        } else {
            snapshot.homeHistoryPreviewSong
        }
        mutable.value = snapshot.copy(
            playHistoryPlayedAt = playedAt,
            playHistory = rendered,
            homeHistoryPreviewSong = preview,
        )
        updateHistoryNotice()
        if (historyExtras != null) renderHistoryExtras()
    }

    private fun updateHistoryNotice() {
        val notice = historyActionNotice ?: history?.notice?.value ?: historyExtras?.notice?.value
            ?: historyEntries.firstNotNullOfOrNull { historyResolveFailures[it.id] }
        if (mutable.value.historyNotice != notice) mutable.value = mutable.value.copy(historyNotice = notice)
    }

    private fun showHistoryActionNotice(notice: ClientNotice?) {
        historyActionNotice = notice
        updateHistoryNotice()
    }

    private fun renderHistoryExtras() {
        val snapshot = mutable.value
        val allSongs = snapshot.playback.queue + snapshot.songs + snapshot.favoriteSongs +
            snapshot.albumSongs + snapshot.playlistSongs + snapshot.playHistory + snapshot.discoverySongs +
            snapshot.continueListeningSongs + snapshot.artistSongs
        val songsById = allSongs.associateBy { it.id }
        val artistNameCovers = buildMap {
            snapshot.artists.forEach { a -> a.coverUrl?.takeIf(String::isNotBlank)?.let { put(a.name.lowercase(), it) } }
            snapshot.spotlightArtist?.let { s ->
                (s.photoUrl ?: s.coverUrl)?.takeIf(String::isNotBlank)?.let { put(s.artist.lowercase(), it) }
            }
        }
        val artistIdCovers = buildMap {
            for (artist in browsing.artistDetails.values.map { it.artist } + snapshot.artists) {
                val id = artist.id ?: continue
                if (id !in this) artist.preferredArtistCover()?.let { put(id, it) }
            }
        }
        val visitedArtists = historyExtrasSnapshot.artists.map { entry ->
            val key = entry.canonicalKey()
            val cover = artistCoverCache[key]
                ?: entry.id?.let { artistIdCovers[it] }
                ?: artistNameCovers[entry.name.lowercase()].takeIf { entry.id == null }
                ?: allSongs.firstOrNull { song ->
                    !song.coverUrl.isNullOrBlank() &&
                        (if (entry.id != null) song.artistId == entry.id || song.artists.any { it.id == entry.id }
                        else song.artist.equals(entry.name, ignoreCase = true))
                }?.coverUrl
            VisitedArtist(
                id = entry.id,
                name = entry.name,
                source = entry.source,
                visitedAtMs = entry.visitedAtMs,
                coverUrl = cover,
            )
        }
        val albumLookup = (snapshot.albums + snapshot.searchAlbums + snapshot.artistAlbums).associateBy { it.id }
        val playlistLookup = snapshot.playlists.associateBy { it.id }
        val playedCollections = historyExtrasSnapshot.collections.map { entry ->
            val key = entry.canonicalKey()
            when (entry.type) {
                PlayedCollectionType.ALBUM -> {
                    val liveAlbum = albumLookup[entry.id]
                    val cover = collectionCoverCache[key]
                        ?: liveAlbum?.coverUrl
                        ?: allSongs.firstOrNull { !it.coverUrl.isNullOrBlank() && (it.albumId == entry.id || it.album == entry.title) }?.coverUrl
                    PlayedCollection(
                        type = entry.type,
                        id = entry.id,
                        title = entry.title,
                        subtitle = entry.subtitle.ifBlank { liveAlbum?.artist.orEmpty() },
                        trackCount = if (entry.trackCount > 0) entry.trackCount else (liveAlbum?.knownTrackCount ?: 0),
                        source = entry.source,
                        kind = entry.kind,
                        playedAtMs = entry.playedAtMs,
                        coverUrl = cover,
                    )
                }
                PlayedCollectionType.PLAYLIST -> {
                    val livePlaylist = playlistLookup[entry.id]
                    val previews = collectionPreviewCoversCache[key]
                        ?: livePlaylist?.previewCovers.orEmpty()
                    val cover = collectionCoverCache[key]
                        ?: livePlaylist?.customCoverUrl
                        ?: if (entry.kind == "favorite") snapshot.latestFavoriteCoverUrl ?: snapshot.favoriteSongs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl else null
                    PlayedCollection(
                        type = entry.type,
                        id = entry.id,
                        title = entry.title,
                        subtitle = entry.subtitle.ifBlank { livePlaylist?.description.orEmpty() },
                        trackCount = if (entry.trackCount > 0) entry.trackCount else (livePlaylist?.songCount ?: 0),
                        source = entry.source,
                        kind = entry.kind,
                        playedAtMs = entry.playedAtMs,
                        coverUrl = cover,
                        previewCovers = previews,
                    )
                }
            }
        }
        val queueSnapshots = historyExtrasSnapshot.queueSnapshots.map { entry ->
            val resolvedSongs = entry.entries.map { item ->
                val stored = item.toSong()
                val rich = snapshotSongCache[item.id] ?: historySongs[item.id] ?: songsById[item.id]
                if (rich != null) songContext(rich, stored, preserveCover = false) else stored
            }
            QueueSnapshot(
                id = entry.id,
                capturedAtMs = entry.capturedAtMs,
                sourceLabel = entry.sourceLabel,
                sourceType = entry.sourceType,
                songs = resolvedSongs,
                currentIndex = entry.currentIndex.coerceIn(0, (resolvedSongs.size - 1).coerceAtLeast(0)),
            )
        }
        mutable.value = mutable.value.copy(
            visitedArtists = visitedArtists,
            playedCollections = playedCollections,
            queueSnapshots = queueSnapshots,
        )
    }

    private fun hydrateHistory() {
        val connection = current() ?: return
        val ids = historyEntries.map { it.id }.filter { it !in historyResolved }
        if (ids.isEmpty()) return
        val ticket = identity
        historyResolved.addAll(ids)
        // Reads are bounded to the store's 200 entries and reuse one resolve request.
        viewModelScope.launch {
            try {
                val contexts = historyEntries.map { it.toSong() }.associateBy { it.id }
                val songs = resolveStoredSongs(connection, ids, contexts)
                if (!valid(ticket, connection)) return@launch
                songs.forEach { historySongs[it.id] = it }
                ids.forEach { historyResolveFailures.remove(it) }
                renderHistory()
                if (!homeHistoryPreviewLocked && mutable.value.playHistory.isNotEmpty()) {
                    mutable.value = mutable.value.copy(homeHistoryPreviewSong = mutable.value.playHistory.firstOrNull())
                    homeHistoryPreviewLocked = true
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection)) {
                    historyResolved.removeAll(ids.toSet())
                    val failure = notice(error)
                    val failedIds = ids.toSet()
                    historyEntries.filter { it.id in failedIds }.forEach { historyResolveFailures[it.id] = failure }
                    updateHistoryNotice()
                }
            }
        }
    }

    override fun playSong(song: Song) {
        if (current() == null) return
        val snapshot = mutable.value
        val groups = listOf(snapshot.playlistSongs, snapshot.albumSongs, snapshot.artistSongs,
            snapshot.continueListeningSongs, snapshot.discoverySongs, snapshot.homeLibrarySongs, snapshot.spotlightArtist?.songs.orEmpty(),
            snapshot.playStats?.songs.orEmpty().map { it.song }, snapshot.songs, snapshot.favoriteSongs)
        // A row's current-session list and album edition are stronger evidence than a same-ID cache.
        val songs = groups.firstOrNull { group -> group.any { it === song } }
            ?: groups.firstOrNull { group -> group.any { sameSongContext(it, song) } }
            ?: groups.firstOrNull { group -> group.any { it.id == song.id } }
        if (songs == null) {
            if (snapshot.playHistory.any { it.id == song.id }) playHistorySong(song)
            return
        }
        val index = songs.indexOfFirst { it === song }.takeIf { it >= 0 }
            ?: songs.indexOfFirst { sameSongContext(it, song) }.takeIf { it >= 0 }
            ?: songs.indexOfFirst { it.id == song.id }
        if (index >= 0) playSongs(songs, index)
    }

    override fun playPlaylistSong(playlistId: String, song: Song) {
        val connection = current() ?: return
        val ui = mutable.value
        if (ui.selectedPlaylist?.id != playlistId) return
        val checkLocal = ui.playlistFromCache || !online(connection)
        val entries = ui.selectedPlaylistEntries
        val members = entries.mapNotNull { it.song.takeIf { checkLocal || it.canPlay } }
        val index = members.indexOfFirst { it.id == song.id }
        if (index >= 0) {
            playPlaylistSongs(playlistId, members, index)
        } else if (entries.any { it.song.id == song.id }) {
            beginPlaybackCommand()
            playJob?.cancel()
            unavailableTrack(connection)
        }
    }

    override fun playPlaylistSongs(playlistId: String, songs: List<Song>, startIndex: Int) {
        if (mutable.value.selectedPlaylist?.id != playlistId) return
        playSongsInternal(songs, startIndex, recordSearchEntity = false, playlistId = playlistId)
    }

    private var secondaryOverlayActive = false
    private var playbackFeedbackNonce = 0L

    private fun allowLocalPlayback(): Boolean {
        if (speakerPlayback?.requiresStopBeforeLocalPlayback != true) return true
        emitPlaybackFeedback(PlaybackFeedbackKind.SPEAKER_OUTPUT_STOP_FIRST)
        return false
    }

    override fun setSecondaryOverlayActive(active: Boolean) {
        secondaryOverlayActive = active
    }

    override fun dismissPlaybackFeedback(eventId: Long) {
        if (mutable.value.playbackFeedback?.id == eventId) {
            mutable.value = mutable.value.copy(playbackFeedback = null)
        }
    }

    private fun emitPlaybackFeedback(kind: PlaybackFeedbackKind, omittedCount: Int = 0) {
        mutable.value = mutable.value.copy(
            playbackFeedback = PlaybackFeedbackEvent(++playbackFeedbackNonce, kind, omittedCount),
        )
    }

    private fun unavailableTrack(connection: ActiveConnection) = emitPlaybackFeedback(
        if (online(connection)) PlaybackFeedbackKind.TRACK_UNAVAILABLE else PlaybackFeedbackKind.NETWORK_REQUIRED,
    )

    override fun playHistorySong(song: Song) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        val entries = historyEntries.toList()
        val clickedIndex = entries.indexOfFirst { it.id == song.id }.takeIf { it >= 0 } ?: return
        val stored = entries[clickedIndex].toSong()
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                // Stored history never supplies an authenticated or temporary playback URL.
                val lookupId = connection.api.storedTrackIdForResolve(stored.id)
                val received = if (offlineMedia == null) lookupId?.let { withContext(ioDispatcher) { connection.api.song(it) } }
                    else preparePlaybackSongs(connection, listOf(stored)).firstOrNull()?.second
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (received == null) {
                    unavailableTrack(connection)
                    return@launch
                }
                if (received.id != stored.id && received.id != lookupId) throw ApiFailure(Failure.INVALID_RESPONSE)
                val freshClicked = songContext(received, stored, preserveCover = false)
                if (!freshClicked.canPlay) {
                    showHistoryActionNotice(ClientNotice.PLAYBACK_FAILED)
                    emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_UNAVAILABLE)
                    return@launch
                }
                connectPlayer(connection)
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                historySongs[freshClicked.id] = freshClicked
                renderHistory()
                val started = player.playSingleAsNext(freshClicked)
                if (started) {
                    showHistoryActionNotice(null)
                    emitPlaybackFeedback(PlaybackFeedbackKind.PLAYED_SINGLE_NEXT)
                } else {
                    showHistoryActionNotice(ClientNotice.PLAYBACK_FAILED)
                    emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_UNAVAILABLE)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision) {
                    val warning = browseNotice(connection, error)
                    if (warning == null) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
                    else showHistoryActionNotice(warning)
                }
            }
        }
    }

    private suspend fun resolveStoredSongs(connection: ActiveConnection, ids: List<String>,
        contexts: Map<String, Song> = emptyMap()): List<Song> =
        withContext(ioDispatcher) {
            if (!online(connection)) {
                val local = offlineMedia?.localSongs(connection, ids).orEmpty()
                return@withContext ids.distinct().mapNotNull { local[it] }
            }
            val eligible = ids.mapNotNull(connection.api::storedTrackIdForResolve).distinct().filter { id ->
                id.isNotBlank() && id.length <= 256 && id == id.trim() && id !in setOf(".", "..") &&
                    id.none { it.code < 32 || it.code == 127 }
            }
            val shortIds = eligible.filter { it.length <= 80 }
            val resolved = shortIds.chunked(500).flatMap { connection.api.resolveSongs(it) }
            val semaphore = Semaphore(4)
            val longer = coroutineScope {
                eligible.filter { it.length > 80 }.map { id ->
                    async {
                        semaphore.withPermit {
                            try { connection.api.song(id) } catch (error: ApiFailure) {
                                if (error.httpStatus == 404) null else throw error
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            val byId = (resolved + longer).associateBy { it.id }
            eligible.mapNotNull { id -> byId[id]?.takeIf { it.canPlay }?.let { fresh ->
                contexts[id]?.let { songContext(fresh, it, preserveCover = false) } ?: fresh
            } }
        }

    private fun updateQueueNotice(repository: PlaybackQueueRepository) {
        // A successful disk save clears only its own error, retaining partial-restore warnings.
        mutable.value = mutable.value.copy(queueNotice = repository.notice.value ?: queueRestoreNotice)
    }

    private fun observeQueueNotice(repository: PlaybackQueueRepository, connection: ActiveConnection, ticket: Long) {
        queueNoticeJob?.cancel()
        if (valid(ticket, connection)) updateQueueNotice(repository)
        queueNoticeJob = viewModelScope.launch {
            repository.notice.collect {
                if (valid(ticket, connection)) updateQueueNotice(repository)
            }
        }
    }

    override fun retryQueueRestore() {
        val connection = current() ?: return
        queueRepository?.reload()
        if (connection.network.isActive) restoreSavedQueue()
    }

    private fun restoreSavedQueue() {
        val repository = queueRepository ?: return
        val connection = current() ?: return
        if (player.state.value.queue.isNotEmpty()) return
        val ticket = identity
        val revision = ++queueRestoreRevision
        val playTicket = playRevision
        queueRestoreJob?.cancel()
        queueRestoreNotice = null
        mutable.value = mutable.value.copy(queueRestoring = true)
        updateQueueNotice(repository)
        queueRestoreJob = viewModelScope.launch {
            try {
                repository.loaded.first { it }
                if (!valid(ticket, connection) || revision != queueRestoreRevision ||
                    playTicket != playRevision || player.state.value.queue.isNotEmpty()) return@launch
                repository.notice.value?.let {
                    updateQueueNotice(repository)
                    return@launch
                }
                val saved = repository.state.value ?: return@launch
                val ids = saved.entries.map { it.id }
                var offline = !online(connection)
                val songs = if (offline) offlineMedia?.localSongs(connection, ids).orEmpty() else try {
                    resolveStoredSongs(connection, ids).associateBy { it.id }
                } catch (error: ApiFailure) {
                    if (offlineMedia == null || !error.isBrowsingUnavailable()) throw error
                    offline = true
                    offlineMedia.localSongs(connection, ids)
                }
                offline = offline || !online(connection)
                if (!valid(ticket, connection) || revision != queueRestoreRevision ||
                    playTicket != playRevision || player.state.value.queue.isNotEmpty()) return@launch
                val indexed = saved.entries.mapIndexedNotNull { index, entry ->
                    val resolved = songs[entry.id] ?: connection.api.storedTrackIdForResolve(entry.id)?.let(songs::get)
                    when {
                        resolved != null -> index to songContext(resolved, entry.toSong(), preserveCover = false)
                        offline -> index to entry.toSong().copy(audioUrl = Uri.Builder().scheme("flaretune")
                            .authority("pending").appendPath(entry.id).build().toString())
                        else -> null
                    }
                }
                if (indexed.isEmpty()) {
                    queueRestoreNotice = ClientNotice.REQUEST_FAILED
                    updateQueueNotice(repository)
                    return@launch
                }
                val target = indexed.indexOfFirst { it.first >= saved.currentIndex }.takeIf { it >= 0 } ?: indexed.lastIndex
                val sameCurrent = indexed[target].first == saved.currentIndex
                val durationMs = (indexed[target].second.durationSeconds * 1000).toLong()
                val position = if (!sameCurrent) 0L else if (durationMs > 0) saved.positionMs.coerceIn(0L, durationMs) else saved.positionMs
                connectPlayer(connection)
                if (!valid(ticket, connection) || revision != queueRestoreRevision ||
                    playTicket != playRevision || player.state.value.queue.isNotEmpty()) return@launch
                val restoredSongs = indexed.map { it.second }
                val localRestoredFingerprint = buildPlaybackCheckpointPayload(
                    PlaybackSnapshot(
                        current = restoredSongs[target],
                        queue = restoredSongs,
                        currentIndex = target,
                        positionMs = position,
                        playing = false,
                    ),
                    localCheckpointDeviceId(),
                    localCheckpointDeviceLabel(),
                )?.let(::checkpointSyncFingerprint)
                lastObservedCheckpointFingerprint = localRestoredFingerprint
                if (lastSyncedCheckpointKey == null) lastSyncedCheckpointKey = localRestoredFingerprint
                player.restoreQueue(restoredSongs, target, position, saved.shuffle, saved.repeatMode)
                if (indexed.size != saved.entries.size) {
                    queueRestoreNotice = ClientNotice.REQUEST_FAILED
                    updateQueueNotice(repository)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == queueRestoreRevision) {
                    queueRestoreNotice = notice(error)
                    updateQueueNotice(repository)
                }
            } finally {
                if (valid(ticket, connection) && revision == queueRestoreRevision) {
                    startupPreviewPlayback = null
                    val shouldAutoPlay = playOnRestoreComplete
                    playOnRestoreComplete = false
                    mutable.value = mutable.value.copy(queueRestoring = false, playback = player.state.value)
                    if (shouldAutoPlay && player.state.value.current != null && !player.state.value.playing) {
                        player.togglePlay()
                    }
                }
            }
        }
    }





    private suspend fun connectPlayer(connection: ActiveConnection) {
        player.connect(connection)
    }

    private fun listeningIdentity(connection: ActiveConnection) =
        HistoryIdentity(connection.network.address.origin, connection.auth.account.id)

    private fun updateSearchHistory(
        optimisticEdit: ((SearchHistorySnapshot) -> SearchHistorySnapshot)? = null,
        work: (SearchHistoryStore, HistoryIdentity) -> SearchHistorySnapshot,
    ) {
        val store = searchHistoryStore ?: return
        val connection = current() ?: return
        val ticket = identity
        val key = listeningIdentity(connection)
        val editId = optimisticEdit?.let {
            (++nextSearchHistoryEdit).also { id -> pendingSearchHistoryEdits[id] = it }
        }
        if (editId != null) publishSearchHistory()

        launchRefreshWork(LibraryRefreshSection.LOCAL) {
            searchMutex.withLock {
                if (!valid(ticket, connection)) return@withLock
                var failure: ClientNotice? = null
                try {
                    val saved = withContext(ioDispatcher) { work(store, key) }
                    if (valid(ticket, connection)) confirmedSearchHistory = saved
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    failure = notice(error)
                } finally {
                    if (valid(ticket, connection)) {
                        if (editId != null) pendingSearchHistoryEdits.remove(editId)
                        publishSearchHistory(failure)
                    }
                }
            }
        }
    }

    private fun publishSearchHistory(failure: ClientNotice? = null) {
        val visible = pendingSearchHistoryEdits.values.fold(confirmedSearchHistory) { snapshot, edit -> edit(snapshot) }
        mutable.value = mutable.value.copy(
            recentSearches = visible.entities,
            recentSearchTerms = visible.terms,
            searchHistoryNotice = failure,
        )
    }

    private fun isSearchRootActive(ui: ClientUiState = mutable.value): Boolean =
        ui.destination == MainDestination.SEARCH &&
            !secondaryOverlayActive &&
            ui.selectedArtist == null &&
            ui.selectedAlbum == null &&
            ui.selectedPlaylist == null

    private fun rememberSearchEntity(entry: SearchEntity, allowed: Boolean = isSearchRootActive()) {
        if (allowed) {
            updateSearchHistory { store, key -> store.addEntity(key, entry) }
        }
    }
    override fun removeRecentSearch(entry: SearchEntity) = updateSearchHistory(
        optimisticEdit = { history -> history.copy(entities = history.entities.filterNot { sameSearchEntity(it, entry) }) },
    ) { store, key -> store.removeEntity(key, entry) }

    override fun clearRecentSearches() = updateSearchHistory(
        optimisticEdit = { it.copy(entities = emptyList()) },
    ) { store, key -> store.clearEntities(key) }

    override fun removeRecentSearchTerm(term: String) = updateSearchHistory(
        optimisticEdit = { history -> history.copy(terms = history.terms.filterNot { it.equals(term.trim(), ignoreCase = true) }) },
    ) { store, key -> store.removeTerm(key, term) }

    override fun clearRecentSearchTerms() = updateSearchHistory(
        optimisticEdit = { it.copy(terms = emptyList()) },
    ) { store, key -> store.clearTerms(key) }

    override fun clearRecentSearchHistory() = updateSearchHistory(
        optimisticEdit = { SearchHistorySnapshot() },
    ) { store, key -> store.clear(key) }

    override fun openRecentSearch(entry: SearchEntity) {
        when (entry.type) {
            "song" -> playSingleAsNextInternal(entry.toSong(), recordSearchEntity = false)
            "artist" -> openArtistInternal(
                Artist(entry.name, id = entry.id.takeIf { it.isNotBlank() && it != entry.name }, source = entry.relations.source),
                recordSearchEntity = false,
            )
        }
    }

    private fun loadListeningOverview() {
        val first = !homeListeningLoaded
        val expired = !browsing.hasRecentContinueListening(System.currentTimeMillis())
        if (!first && (!expired || continueAutoAttemptEpoch == accountSyncEpoch)) return
        homeListeningLoaded = true
        continueAutoAttemptEpoch = accountSyncEpoch
        if (!first) beginHomeSnapshotRefresh(unlockHistoryPreview = false)
        if (first) updateSearchHistory { store, key -> store.load(key) }
        if (!homeContinueLocked) {
            refreshContinueSearchSongs()
            refreshRecentPlayStats()
            refreshHomeStats()
        } else if (mutable.value.homePlayStats == null) {
            refreshHomeStats()
        }
        if (first) {
            loadDiscovery(false)
        }
    }

    private fun today(): String = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
    override fun refreshDiscovery() = loadDiscovery(true)
    private fun loadDiscovery(force: Boolean, revalidate: Boolean = false) {
        val connection = current() ?: return
        val existing = discoveryJob?.takeIf { it.isActive }
        if (existing != null) {
            LibraryRefresh.run.get()?.joinExisting(LibraryRefreshSection.LISTENING, existing)
            return
        }
        if (!online(connection)) {
            if (force) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
            return
        }
        val key = listeningIdentity(connection)
        if (force && (discoveryCache?.remainingCooldownMs(key, "daily") ?: 0L) > 0L) return
        val day = today()
        if (!force && !revalidate && mutable.value.discoverySongs.isNotEmpty()) {
            discoveryCheckedDate = day
            return
        }
        val ticket = identity
        val revision = ++discoveryRevision
        mutable.value = mutable.value.copy(discoveryLoading = true, discoveryNotice = null)
        discoveryJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            try {
                if (!force) {
                    val restored = try {
                        val cachedSongs = mutable.value.discoverySongs.ifEmpty {
                            withContext(ioDispatcher) { discoveryCache?.load(key)?.songs.orEmpty().map { it.toSong() } }
                        }
                        val contexts = cachedSongs.associateBy { it.id }
                        if (contexts.isEmpty()) emptyList()
                        else resolveStoredSongs(connection, contexts.keys.toList(), contexts).filter { it.canPlay }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (revalidate) throw error
                        DiagnosticEvents.record(DiagnosticOperation.LISTENING, DiagnosticEvents.failure(error))
                        emptyList()
                    }
                    if (!valid(ticket, connection) || revision != discoveryRevision) return@launchRefreshWork
                    if (restored.isNotEmpty()) {
                        mutable.value = mutable.value.copy(discoverySongs = restored)
                        cacheBrowsing(connection) { it.copy(discoverySongs = restored) }
                        discoveryCheckedDate = day
                        return@launchRefreshWork
                    }
                }

                val exclude = if (force) mutable.value.discoverySongs.take(20).map { it.id } else emptyList()
                val songs = withContext(ioDispatcher) { connection.api.randomSongs(limit = 20, exclude = exclude) }
                    .filter { it.canPlay }.distinctBy { it.id }.take(20)
                if (!valid(ticket, connection) || revision != discoveryRevision) return@launchRefreshWork
                discoveryCheckedDate = day
                mutable.value = mutable.value.copy(discoverySongs = songs)
                cacheBrowsing(connection) { it.copy(discoverySongs = songs) }
                discoveryCache?.markRefreshed(key, "daily")
                try {
                    withContext(ioDispatcher) { discoveryCache?.saveDaily(key, day, songs) }
                } catch (error: Exception) {
                    if (error is CancellationException) throw error
                    DiagnosticEvents.record(DiagnosticOperation.LISTENING, DiagnosticEvents.failure(error))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == discoveryRevision) {
                    val failure = browseNotice(connection, error)
                    mutable.value = mutable.value.copy(discoveryNotice = failure)
                    if (force && failure == null) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
                }
            } finally {
                if (valid(ticket, connection) && revision == discoveryRevision)
                    mutable.value = mutable.value.copy(discoveryLoading = false)
            }
        }
    }

    override fun replacePlaylistShelfOrder(ids: List<String>) {
        val shelf = mutable.value.playlistShelf ?: return
        val byId = shelf.items.associateBy { it.id }
        if (mutable.value.libraryMutationConflict || ids.size != byId.size || ids.toSet() != byId.keys) return
        mutateLibrary {
            val result = it.api.updatePlaylistShelf(ids.map { id -> byId.getValue(id) }, shelf.revision)
            LibraryUpdate(shelf = result.shelf, complete = result.outcome in setOf("applied", "noop"))
        }
    }

    override fun selectSongSort(sort: String) {
        if (sort !in setOf("asc", "desc") || sort == mutable.value.songSort) return
        requestRevision++; requestJob?.cancel(); offset = 0; songsNextCursor = null
        mutable.value = mutable.value.copy(songSort = sort, songs = emptyList(), hasMore = false, loadingMore = false)
        load(true)
    }

    override fun searchPlaylistSongs(query: String) {
        val value = query.trim().take(200)
        if (value != mutable.value.pickerQuery) mutable.value = mutable.value.copy(
            pickerQuery = value, pickerSongs = emptyList(), pickerHasMore = false)
        loadPicker(true)
    }
    override fun loadMorePlaylistSongs() {
        if (mutable.value.pickerHasMore && !mutable.value.pickerLoading && !mutable.value.pickerLoadingMore) loadPicker(false)
    }
    override fun closePlaylistSongPicker() {
        pickerRevision++; pickerJob?.cancel(); pickerOffset = 0
        mutable.value = mutable.value.copy(pickerSongs = emptyList(), pickerQuery = "", pickerLoading = false,
            pickerLoadingMore = false, pickerHasMore = false, pickerNotice = null)
    }
    private fun loadPicker(reset: Boolean) {
        val connection = current() ?: return
        val selected = mutable.value.selectedPlaylist?.id ?: return
        val ticket = identity
        val revision = ++pickerRevision
        val query = mutable.value.pickerQuery
        val requestedOffset = if (reset) 0 else pickerOffset
        pickerJob?.cancel()
        mutable.value = mutable.value.copy(pickerLoading = reset, pickerLoadingMore = !reset, pickerNotice = null)
        pickerJob = viewModelScope.launch {
            try {
                // Deliberately independent from the global tab/language/query and detail navigation.
                val page = withContext(ioDispatcher) { connection.api.songs(query, requestedOffset, "all") }
                if (!valid(ticket, connection) || revision != pickerRevision || mutable.value.selectedPlaylist?.id != selected) return@launch
                pickerOffset = page.nextOffset
                mutable.value = mutable.value.copy(pickerSongs = (if (reset) page.songs else mutable.value.pickerSongs + page.songs).distinctBy { it.id },
                    pickerLoading = false, pickerLoadingMore = false, pickerHasMore = page.hasMore,
                    pickerNotice = when { page.capped -> ClientNotice.PAGE_LIMIT; page.partialSources -> ClientNotice.SOME_SOURCES_UNAVAILABLE; else -> null })
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == pickerRevision) mutable.value = mutable.value.copy(
                    pickerLoading = false, pickerLoadingMore = false, pickerNotice = notice(error))
            }
        }
    }

    override fun searchAlbums(query: String) {
        val normalized = query.trim().take(200)
        if (normalized != mutable.value.albumSearchQuery) {
            albumSearchRevision++; albumSearchJob?.cancel()
            mutable.value = mutable.value.copy(
                albumSearchQuery = normalized, searchAlbums = emptyList(), albumSearchHasMore = false)
        }
        loadAlbumSearch(true)
    }
    override fun loadMoreSearchAlbums() {
        if (mutable.value.albumSearchHasMore && !mutable.value.albumSearchLoading && !mutable.value.albumSearchLoadingMore)
            loadAlbumSearch(false)
    }
    private fun loadAlbumSearch(reset: Boolean) {
        val connection = current() ?: return
        if (!online(connection)) {
            val ui = mutable.value
            val matches = browsing.search(ui.albumSearchQuery)
            mutable.value = ui.copy(searchAlbums = (ui.searchAlbums + matches.albums).distinctBy { it.id },
                albumSearchLoading = false, albumSearchLoadingMore = false, albumSearchHasMore = false)
            return
        }
        val ticket = identity
        val revision = ++albumSearchRevision
        val query = mutable.value.albumSearchQuery
        val nextOffset = if (reset) 0 else albumSearchOffset
        val cursor = albumSearchCursor.takeUnless { reset }
        albumSearchJob?.cancel()
        mutable.value = mutable.value.copy(albumSearchLoading = reset, albumSearchLoadingMore = !reset, albumSearchNotice = null)
        albumSearchJob = launchRefreshWork(LibraryRefreshSection.CATALOG) {
            try {
                val page = withContext(ioDispatcher) { connection.api.browseAlbums(query, nextOffset, "all", null, cursor) }
                if (!valid(ticket, connection) || revision != albumSearchRevision) return@launchRefreshWork
                albumSearchOffset = page.nextOffset
                albumSearchCursor = page.nextCursor
                val albums = albumSearchPages.merge(mutable.value.searchAlbums, page.albums, reset,
                    preserveCached = offlineMedia != null && (page.hasMore || page.capped))
                mutable.value = mutable.value.copy(searchAlbums = albums,
                    albumSearchLoading = false, albumSearchLoadingMore = false, albumSearchHasMore = page.hasMore,
                    albumSearchNotice = if (page.capped) ClientNotice.PAGE_LIMIT else null)
                if (query.isNotBlank()) cacheBrowsing(connection) { saved ->
                    saved.copy(searchAlbums = (page.albums + saved.searchAlbums).distinctBy { it.id })
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == albumSearchRevision) mutable.value = mutable.value.copy(
                    albumSearchLoading = false, albumSearchLoadingMore = false, albumSearchNotice = browseNotice(connection, error))
            }
        }
    }

    override fun refreshArtists(query: String) {
        val normalized = query.trim().take(200)
        if (normalized != mutable.value.artistQuery) {
            artistsRevision++; artistsJob?.cancel()
            mutable.value = mutable.value.copy(artistQuery = normalized, artists = emptyList(), artistsHasMore = false)
        }
        loadArtists(true)
    }
    override fun loadMoreArtists() {
        if (mutable.value.artistsHasMore && !mutable.value.artistsLoading && !mutable.value.artistsLoadingMore) loadArtists(false)
    }
    private fun loadArtists(reset: Boolean) {
        val connection = current() ?: return
        val ticket = identity
        val revision = ++artistsRevision
        val query = mutable.value.artistQuery
        val language = if (mutable.value.destination == MainDestination.SEARCH && query.isNotBlank()) "all" else mutable.value.discoverLanguage
        val key = "artist:$language"
        val catalogRevision = if (reset) browsing.observedSync?.catalogRevision else browsing.catalogSlices[key]?.revision
        if (!online(connection)) {
            val ui = mutable.value
            val artists = if (query.isNotBlank()) (ui.artists + browsing.search(query).artists).distinctBy { it.libraryRef().key }
                else ui.artists.ifEmpty { browsing.artistsByLanguage[language].orEmpty() }
            mutable.value = ui.copy(artists = artists, artistsLoading = false, artistsLoadingMore = false, artistsHasMore = false)
            return
        }
        val nextOffset = if (reset) 0 else artistsOffset
        val cursor = artistsCursor.takeUnless { reset }
        artistsJob?.cancel()
        mutable.value = mutable.value.copy(artistsLoading = reset, artistsLoadingMore = !reset, artistsNotice = null)
        artistsJob = launchRefreshWork(LibraryRefreshSection.CATALOG) {
            try {
                val page = withContext(ioDispatcher) { connection.api.artists(query, nextOffset, language, cursor) }
                if (!valid(ticket, connection) || revision != artistsRevision) return@launchRefreshWork
                artistsOffset = page.nextOffset
                artistsCursor = page.nextCursor
                val artists = artistPages.merge(mutable.value.artists, page.artists, reset,
                    preserveCached = offlineMedia != null && (page.hasMore || page.capped))
                    .distinctBy { it.canonicalArtistId ?: it.id ?: it.libraryRef().key }
                mutable.value = mutable.value.copy(artists = artists,
                    artistsLoading = false, artistsLoadingMore = false, artistsHasMore = page.hasMore,
                    artistsNotice = if (page.capped) ClientNotice.PAGE_LIMIT else null)
                cacheBrowsing(connection) { saved ->
                    if (query.isNotBlank()) saved.copy(searchArtists = (page.artists + saved.searchArtists).distinctBy { it.libraryRef().key })
                    else {
                        val retained = saved.artistsByLanguage[language].orEmpty().takeIf { page.hasMore || page.capped }.orEmpty()
                        saved.copy(artistsByLanguage = saved.artistsByLanguage + (language to (artists + retained).distinctBy { it.libraryRef().key }),
                            catalogSlices = saved.catalogSlices + (key to CatalogSlice(catalogRevision, page.nextCursor, page.nextOffset)))
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == artistsRevision) {
                    if (reset && query.isBlank()) attemptedCatalogSlices[key] = accountSyncEpoch
                    mutable.value = mutable.value.copy(artistsLoading = false, artistsLoadingMore = false,
                        artistsNotice = browseNotice(connection, error))
                }
            }
        }
    }

    override fun openArtist(artist: Artist) = openArtistInternal(artist, recordSearchEntity = true)

    private suspend fun <T> artistLinksRequest(request: (AccountApi) -> T): T {
        val connection = current() ?: throw ApiFailure(Failure.RETIRED)
        if (!online(connection)) throw ApiFailure(Failure.NETWORK)
        val ticket = identity
        val result = withContext(ioDispatcher) { request(connection.api) }
        if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
        return result
    }

    override suspend fun loadArtistLinks(query: String): ArtistLinkIndex =
        artistLinksRequest { it.artistLinks(query) }.also(::publishArtistLinkIndex)

    private fun publishArtistLinkIndex(index: ArtistLinkIndex) {
        if (index.revision < artistLinksRevision) return
        artistLinksRevision = index.revision
        mutable.value = mutable.value.copy(artistLinks = index.links)
        current()?.let { connection ->
            cacheBrowsing(connection) { it.copy(artistLinks = index.links, artistLinksRevision = index.revision) }
        }
    }

    private fun refreshArtistLinkIndex() {
        val connection = current() ?: return
        if (!online(connection)) return
        val existing = artistLinksJob?.takeIf { it.isActive }
        if (existing != null) {
            LibraryRefresh.run.get()?.joinExisting(LibraryRefreshSection.LISTENING, existing)
            return
        }
        val ticket = identity
        val catalogRevision = browsing.observedSync?.catalogRevision
        artistLinksJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            try {
                val index = artistLinksRequest { it.artistLinkMap() }
                if (!valid(ticket, connection) || index.revision < artistLinksRevision) return@launchRefreshWork
                publishArtistLinkIndex(index)
                cacheBrowsing(connection) { it.copy(catalogSlices = it.catalogSlices +
                    (ARTIST_LINKS_SLICE to CatalogSlice(catalogRevision))) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiFailure) {
                if (valid(ticket, connection)) attemptedCatalogSlices[ARTIST_LINKS_SLICE] = accountSyncEpoch
                if (error.httpStatus != 404) LibraryRefresh.fail(error)
            }
        }
    }

    override suspend fun previewArtistLink(artistId: String): List<Song> = artistLinksRequest {
        it.artist(artistId, 0, null).songs.take(3)
    }

    override suspend fun saveArtistLink(artistId: String, canonicalArtistId: String?, expectedRevision: Long): ArtistLinkIndex {
        val index = artistLinksRequest { it.updateArtistLink(artistId, canonicalArtistId, expectedRevision) }
        publishArtistLinkIndex(index)
        val ui = mutable.value
        if (ui.selectedArtist != null) loadArtist(true, recordVisit = false)
        if (ui.destination == MainDestination.DISCOVER || (ui.destination == MainDestination.SEARCH && ui.query.isNotBlank())) {
            loadArtists(true)
        }
        return index
    }

    override suspend fun loadArtistPhoto(artistId: String): ArtistPhoto? {
        val connection = current() ?: return null
        val isLocal = artistId.isLocalArtistPhotoId()
        if ((!isLocal && !artistId.isYouTubeArtistId()) || !online(connection)) return null
        val now = android.os.SystemClock.elapsedRealtime()
        artistPhotoCache.remove(artistId)?.let { cached ->
            if (cached.first > now) {
                artistPhotoCache[artistId] = cached
                return cached.second
            }
        }
        artistPhotoRequests[artistId]?.let { return it.await() }
        if (artistPhotoRequests.size >= 20) return null
        val ticket = identity
        val lookup = viewModelScope.async(start = CoroutineStart.LAZY) {
            try {
                artistPhotoSlots.withPermit {
                    if (!valid(ticket, connection) || !online(connection)) return@withPermit null
                    val photo = withContext(ioDispatcher) {
                        val result = try {
                            connection.api.artistPhotosById(artistId)
                        } catch (failure: ApiFailure) {
                            if (isLocal || failure.httpStatus !in setOf(400, 404)) throw failure
                            null
                        }
                        result?.primary?.let { primary ->
                            result.photos.firstOrNull { it.url == primary } ?: ArtistPhoto(primary)
                        } ?: result?.photos?.firstOrNull() ?: if (!isLocal) {
                            connection.api.artistCoverById(artistId)?.let { ArtistPhoto(it) }
                        } else null
                    }
                    if (!valid(ticket, connection)) return@withPermit null
                    artistPhotoCache[artistId] = (android.os.SystemClock.elapsedRealtime() + 5 * 60_000) to photo
                    if (artistPhotoCache.size > 80) artistPhotoCache.remove(artistPhotoCache.keys.first())
                    if (photo != null && artistCoverCache.put("id:$artistId", photo.url) != photo.url &&
                        historyExtrasSnapshot.artists.any { it.id == artistId }) renderHistoryExtras()
                    photo
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: ApiFailure) {
                null
            } finally {
                if (valid(ticket, connection)) artistPhotoRequests.remove(artistId)
            }
        }
        artistPhotoRequests[artistId] = lookup
        return lookup.await()
    }

    private fun openArtistInternal(artist: Artist, recordSearchEntity: Boolean) {
        val connection = current() ?: return
        if (artist.name.isBlank()) return
        ensurePersonalLibrary()
        val searchOrigin = recordSearchEntity && isSearchRootActive(mutable.value)
        val visitId = artist.visitId()
        if (offlineMedia != null) {
            val artistId = artist.id?.takeIf(::validOpaqueEntityId)
            val key = artist.libraryRef().key
            val same = mutable.value.selectedArtist?.libraryRef()?.key == key
            val reopenRevision = if (same) {
                val revision = ++artistRevision
                artistJob?.cancel()
                pendingArtistVisitId = visitId
                mutable.value = mutable.value.copy(artistLoading = false, artistLoadingMore = false)
                revision
            } else null
            fun prepare() {
                if (same) return
                closeAlbum(); closePlaylist(); closeArtist()
                pendingArtistVisitId = visitId
                mutable.value = mutable.value.copy(selectedArtist = artist)
            }
            var recordedVisit = false
            val job = openBrowsingDetail(connection, browsing.artistDetails[key].takeUnless { same }, same, explicit = true,
                fetch = artistId?.let { id ->
                    {
                        connection.api.artist(id, 0, null, visit = id == visitId).also {
                            if (it.artist.id != id) throw ApiFailure(Failure.INVALID_RESPONSE)
                        }
                    }
                },
                show = { detail, cached ->
                    if (reopenRevision != null && reopenRevision != artistRevision) return@openBrowsingDetail
                    if (!recordedVisit) prepare()
                    applyArtistPage(detail, reset = true, recordVisit = !recordedVisit, cached = cached)
                    if (!recordedVisit && searchOrigin) rememberSearchEntity(SearchEntity.fromArtist(detail.artist.name, detail.artist.id), allowed = true)
                    recordedVisit = true
                    if (!cached) {
                        if (pendingArtistVisitId == visitId) pendingArtistVisitId = null
                        rememberArtistDetail(connection, key, detail)
                        if (detail.artist.id == null) loadArtistAlbums(true)
                    }
                },
                fail = { warning ->
                    if (reopenRevision != null && reopenRevision != artistRevision) return@openBrowsingDetail
                    if (warning != null && !recordedVisit) prepare()
                    mutable.value = mutable.value.copy(artistLoading = false, artistNotice = warning)
                },
            )
            artistReopenJob = job.takeIf { same }
            return
        }
        if (searchOrigin) rememberSearchEntity(SearchEntity.fromArtist(artist.name, artist.id), allowed = true)
        closeAlbum(); closePlaylist(); closeArtist()
        pendingArtistVisitId = visitId
        mutable.value = mutable.value.copy(selectedArtist = artist)
        loadArtist(true)
        if (artist.id == null) loadArtistAlbums(true)
    }
    override fun closeArtist() {
        browseDetailJob?.cancel()
        artistRevision++; artistJob?.cancel(); artistOffset = 0
        pendingArtistVisitId = null
        artistAlbumsRevision++; artistAlbumsJob?.cancel(); artistAlbumsOffset = 0
        mutable.value = mutable.value.copy(selectedArtist = null, artistSongs = emptyList(), artistLoading = false,
            artistAliases = emptyList(),
            artistLoadingMore = false, artistHasMore = false, artistNotice = null, artistAlbums = emptyList(),
            artistAlbumsLoading = false, artistAlbumsLoadingMore = false, artistAlbumsHasMore = false, artistAlbumsNotice = null)
    }

    private fun Artist.visitId(): String? = id?.takeIf { it.isLocalArtistPhotoId() || it.isYouTubeArtistId() }

    override fun loadMoreArtistSongs() {
        val ui = mutable.value
        if (ui.artistHasMore && !ui.artistLoading && !ui.artistLoadingMore && artistReopenJob?.isActive != true) {
            loadArtist(false)
        }
    }
    private fun loadArtist(reset: Boolean, recordVisit: Boolean = reset) {
        val connection = current() ?: return
        val selected = mutable.value.selectedArtist ?: return
        if (!online(connection)) return
        val ticket = identity
        val revision = ++artistRevision
        val nextOffset = if (reset) 0 else artistOffset
        val cursor = artistCursor.takeUnless { reset }
        val visitId = pendingArtistVisitId?.takeIf { reset && it == selected.id }
        val key = selected.libraryRef().key
        val detailKey = "artist-detail:$key"
        val catalogRevision = if (reset) browsing.observedSync?.catalogRevision else browsing.catalogSlices[detailKey]?.revision
        if (reset) artistReopenJob?.cancel()
        artistJob?.cancel()
        mutable.value = mutable.value.copy(artistLoading = reset, artistLoadingMore = !reset, artistNotice = null)
        artistJob = launchRefreshWork(LibraryRefreshSection.DETAIL) {
            try {
                val detail = withContext(ioDispatcher) {
                    connection.api.artist(selected.id ?: selected.name, nextOffset, cursor, visit = visitId != null)
                }
                if (!valid(ticket, connection) || revision != artistRevision || mutable.value.selectedArtist?.name != selected.name ||
                    mutable.value.selectedArtist?.id != selected.id) return@launchRefreshWork
                if (pendingArtistVisitId == visitId) pendingArtistVisitId = null
                applyArtistPage(detail, reset, recordVisit)
                rememberArtistDetail(connection, key, detail)
                cacheBrowsing(connection) { it.copy(catalogSlices = it.catalogSlices + (detailKey to CatalogSlice(catalogRevision)) +
                    ("artist-detail:${detail.artist.libraryRef().key}" to CatalogSlice(catalogRevision))) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == artistRevision) {
                    if (reset) attemptedCatalogSlices[detailKey] = accountSyncEpoch
                    mutable.value = mutable.value.copy(artistLoading = false, artistLoadingMore = false,
                        artistNotice = browseNotice(connection, error))
                }
            }
        }
    }

    private fun applyArtistPage(detail: ArtistDetail, reset: Boolean, recordVisit: Boolean, cached: Boolean = false) {
        artistOffset = detail.nextOffset
        artistCursor = detail.nextCursor.takeUnless { cached }
        val ui = mutable.value
        val aliases = if (reset) detail.artistAliases else detail.artistAliases.ifEmpty { ui.artistAliases }
        val incoming = detail.artist
        val previous = ui.selectedArtist?.takeIf {
            !reset && aliases.isNotEmpty() && it.id == incoming.id && it.canonicalArtistId == incoming.canonicalArtistId
        }
        val canUpgradePortrait = incoming.hasDurablePortrait(aliases) && previous?.hasDurablePortrait(ui.artistAliases) == false
        val artist = if (previous != null && !previous.coverUrl.isNullOrBlank() && !canUpgradePortrait) {
            incoming.copy(coverUrl = previous.coverUrl, photoAttribution = previous.photoAttribution)
        } else incoming
        val entry = VisitedArtistEntry(id = artist.id, name = artist.name,
            source = artist.source.orEmpty(), visitedAtMs = System.currentTimeMillis())
        val coverChanged = artist.preferredArtistCover()?.let { cover ->
            artistCoverCache.put(entry.canonicalKey(), cover) != cover
        } == true
        if (recordVisit) historyExtras?.recordArtist(entry)
        val includedAlbums = detail.artist.id != null || cached
        val albums = when {
            !includedAlbums -> ui.artistAlbums
            reset -> detail.albums
            else -> (ui.artistAlbums + detail.albums).distinctBy { it.id }
        }
        val songs = if (cached) detail.songs else artistSongPages.merge(ui.artistSongs, detail.songs, reset,
            preserveCached = offlineMedia != null && (detail.hasMore || detail.capped))
        mutable.value = ui.copy(selectedArtist = artist, artistSongs = songs, artistAliases = aliases,
            artistLoading = false, artistLoadingMore = false, artistHasMore = !cached && detail.hasMore,
            artistNotice = if (!cached && detail.capped) ClientNotice.PAGE_LIMIT else null,
            artistAlbums = albums,
            artistAlbumsLoading = !includedAlbums && ui.artistAlbumsLoading,
            artistAlbumsLoadingMore = !includedAlbums && ui.artistAlbumsLoadingMore,
            artistAlbumsHasMore = !includedAlbums && ui.artistAlbumsHasMore)
        if (coverChanged && historyExtras != null) renderHistoryExtras()
    }

    private fun Artist.hasDurablePortrait(aliases: List<Artist>): Boolean {
        val cover = coverUrl?.takeIf(String::isNotBlank) ?: return false
        val path = android.net.Uri.parse(cover).path.orEmpty()
        return photoAttribution != null || path.startsWith("/media/artist-photos/") ||
            (path.startsWith("/media/covers/") && path != "/media/covers/youtube" &&
                aliases.any { it.id == canonicalArtistId && it.source == "youtube" && it.coverUrl == cover })
    }

    private fun rememberArtistDetail(connection: ActiveConnection, key: String, detail: ArtistDetail) {
        val ui = mutable.value
        cacheBrowsing(connection) { saved ->
            val previous = saved.artistDetails[key]
            val retained = previous?.songs.orEmpty().takeIf { detail.hasMore || detail.capped }.orEmpty()
            val complete = detail.copy(
                artist = ui.selectedArtist ?: detail.artist,
                songs = (ui.artistSongs + retained).distinctBy { it.id },
                albums = if (detail.artist.id != null) ui.artistAlbums else ui.artistAlbums.ifEmpty { previous?.albums.orEmpty() },
                artistAliases = ui.artistAliases,
            )
            saved.copy(artistDetails = saved.artistDetails + (key to complete) + (detail.artist.libraryRef().key to complete))
        }
    }
    override fun loadMoreArtistAlbums() {
        if (mutable.value.artistAlbumsHasMore && !mutable.value.artistAlbumsLoading && !mutable.value.artistAlbumsLoadingMore) loadArtistAlbums(false)
    }
    private fun loadArtistAlbums(reset: Boolean) {
        val connection = current() ?: return
        val selected = mutable.value.selectedArtist ?: return
        if (selected.id != null || !online(connection)) return
        val ticket = identity
        val revision = ++artistAlbumsRevision
        val nextOffset = if (reset) 0 else artistAlbumsOffset
        artistAlbumsJob?.cancel()
        mutable.value = mutable.value.copy(artistAlbumsLoading = reset, artistAlbumsLoadingMore = !reset, artistAlbumsNotice = null)
        artistAlbumsJob = launchRefreshWork(LibraryRefreshSection.DETAIL) {
            try {
                val page = withContext(ioDispatcher) { connection.api.browseAlbums(offset = nextOffset, artist = selected.name) }
                if (!valid(ticket, connection) || revision != artistAlbumsRevision || mutable.value.selectedArtist?.name != selected.name) return@launchRefreshWork
                artistAlbumsOffset = page.nextOffset
                val albums = artistAlbumPages.merge(mutable.value.artistAlbums, page.albums, reset,
                    preserveCached = offlineMedia != null && (page.hasMore || page.capped))
                mutable.value = mutable.value.copy(artistAlbums = albums,
                    artistAlbumsLoading = false, artistAlbumsLoadingMore = false, artistAlbumsHasMore = page.hasMore,
                    artistAlbumsNotice = if (page.capped) ClientNotice.PAGE_LIMIT else null)
                val key = selected.libraryRef().key
                cacheBrowsing(connection) { saved ->
                    val item = saved.artistDetails[key] ?: return@cacheBrowsing saved
                    val retained = item.albums.takeIf { page.hasMore || page.capped }.orEmpty()
                    saved.copy(artistDetails = saved.artistDetails + (key to item.copy(albums = (albums + retained).distinctBy { it.id })))
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == artistAlbumsRevision) mutable.value = mutable.value.copy(
                    artistAlbumsLoading = false, artistAlbumsLoadingMore = false, artistAlbumsNotice = browseNotice(connection, error))
            }
        }
    }
    private fun refreshHomeStats() {
        val connection = current() ?: return
        if (!online(connection)) return
        val existing = homeStatsJob?.takeIf { it.isActive }
        if (existing != null) {
            LibraryRefresh.run.get()?.joinExisting(LibraryRefreshSection.LISTENING, existing)
            return
        }
        val ticket = identity
        mutable.value = mutable.value.copy(statsLoading = true, statsNotice = null)
        homeStatsJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            try {
                val stats = withContext(ioDispatcher) { connection.api.playStats(limit = 50, summaryOnly = true) }
                if (!valid(ticket, connection)) return@launchRefreshWork
                val state = mutable.value
                mutable.value = state.copy(homePlayStats = stats,
                    playStats = state.playStats?.takeUnless(PlayStats::summaryOnly) ?: stats)
                cacheBrowsing(connection) { it.copy(homePlayStats = stats) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection)) mutable.value = mutable.value.copy(statsNotice = browseNotice(connection, error))
            } finally {
                if (valid(ticket, connection)) {
                    if (statsJob?.isActive != true) mutable.value = mutable.value.copy(statsLoading = false)
                    allStatsReady = true
                    maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
                }
            }
        }
    }

    override fun refreshPlayStats() {
        val connection = current() ?: return
        if (!online(connection)) {
            allStatsReady = true
            maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
            return
        }
        val existing = statsJob?.takeIf { it.isActive }
        if (existing != null) {
            LibraryRefresh.run.get()?.joinExisting(LibraryRefreshSection.LISTENING, existing)
            return
        }
        val ticket = identity
        val revision = ++statsRevision
        mutable.value = mutable.value.copy(statsLoading = true, statsNotice = null)
        statsJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            try {
                val stats = withContext(ioDispatcher) { connection.api.playStats(limit = 50) }
                if (valid(ticket, connection) && revision == statsRevision) {
                    mutable.value = mutable.value.copy(playStats = stats, homePlayStats = stats, statsLoading = false)
                    cacheBrowsing(connection) { it.copy(homePlayStats = stats) }
                    allStatsReady = true
                    maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == statsRevision) {
                    mutable.value = mutable.value.copy(statsLoading = false, statsNotice = browseNotice(connection, error))
                    allStatsReady = true
                    maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
                }
            }
        }
    }

    private fun refreshContinueSearchSongs() {
        val connection = current() ?: return
        val ticket = identity
        val epoch = homeSnapshotEpoch
        val revision = ++continueSearchRevision
        continueSearchJob?.cancel()
        val store = searchHistoryStore
        if (store == null) {
            continueSearchSongs = emptyList()
            continueSearchReady = true
            maybeUpdateContinueListeningSnapshot(epoch)
            return
        }
        val key = listeningIdentity(connection)
        continueSearchJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            var failure: ClientNotice? = null
            val songs = try {
                // Read committed history and resolve the songs under the current account.
                val entries = withContext(ioDispatcher) { searchMutex.withLock { store.load(key).entities } }
                    .filter { it.type == "song" }
                val contexts = entries.map { it.toSong() }.associateBy { it.id }
                resolveStoredSongs(connection, entries.map { it.id }, contexts)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection)) failure = browseNotice(connection, error)
                emptyList()
            }
            if (valid(ticket, connection) && revision == continueSearchRevision && epoch == homeSnapshotEpoch) {
                homeContinueFailure = failure
                continueSearchSongs = songs
                continueSearchReady = true
                maybeUpdateContinueListeningSnapshot(epoch)
            }
        }
    }

    private fun refreshRecentPlayStats() {
        val connection = current() ?: return
        if (!online(connection)) {
            recentStatsReady = true
            maybeUpdateContinueListeningSnapshot(homeSnapshotEpoch)
            return
        }
        val ticket = identity
        val epoch = homeSnapshotEpoch
        val revision = ++recentStatsRevision
        recentStatsJob?.cancel()
        recentStatsJob = launchRefreshWork(LibraryRefreshSection.LISTENING) {
            try {
                val windows = coroutineScope {
                    listOf(7, 1).map { days -> async(ioDispatcher) {
                        try { connection.api.playStats(limit = 50, summaryOnly = true, days = days) }
                        catch (error: Exception) {
                            if (error is CancellationException) throw error
                            LibraryRefresh.fail(error)
                            null
                        }
                    } }.awaitAll()
                }
                if (valid(ticket, connection) && revision == recentStatsRevision && epoch == homeSnapshotEpoch) {
                    recentPlayStats = windows[0]
                    recentDayPlayStats = windows[1]
                    recentStatsReady = true
                    maybeUpdateContinueListeningSnapshot(epoch)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                // An old/failed host contributes no fabricated recent statistics.
                if (valid(ticket, connection) && revision == recentStatsRevision) {
                    recentPlayStats = null
                    recentStatsReady = true
                    maybeUpdateContinueListeningSnapshot(epoch)
                }
            }
        }
    }

    private data class LibraryUpdate(
        val summary: PlaylistSummary? = null,
        val detail: PlaylistDetail? = null,
        val shelf: PlaylistShelf? = null,
        val deletedId: String? = null,
        val results: List<PlaylistTargetResult> = emptyList(),
        val complete: Boolean = true,
        val refreshRemote: Boolean = true,
        val personalLibrary: PersonalLibrary? = null,
    )

    override fun dismissLibraryMutationNotice() {
        if (mutable.value.libraryMutationBusy) return
        pendingCreate = null
        mutable.value = mutable.value.copy(libraryMutationNotice = null,
            libraryMutationConflict = false, libraryMutationResults = emptyList())
    }

    private fun mutateLibrary(itemRef: LibraryItemRef? = null, operation: suspend (ActiveConnection) -> LibraryUpdate) {
        val connection = current() ?: return
        if (!online(connection)) {
            emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
            return
        }
        if (mutable.value.libraryMutationBusy) return
        val ticket = identity
        personalLibraryRequest++
        personalLibraryJob?.cancel()
        mutable.value = mutable.value.copy(libraryMutationBusy = true, libraryMutationNotice = null,
            libraryMutationConflict = false, libraryMutationResults = emptyList(), libraryItemMutationRef = itemRef)
        mutationJob = viewModelScope.launch {
            try {
                val result = withContext(ioDispatcher) { operation(connection) }
                if (!valid(ticket, connection)) return@launch
                result.summary?.let(::mergePlaylist)
                result.detail?.let(::publishPlaylist)
                result.shelf?.let { mutable.value = mutable.value.copy(playlistShelf = it) }
                result.personalLibrary?.let {
                    mutable.value = mutable.value.copy(personalLibrary = it, personalLibraryNotice = null)
                }
                if (result.deletedId == null && (result.summary != null || result.shelf != null || result.personalLibrary != null)) {
                    cacheBrowsing(connection) { saved ->
                        val summary = result.summary
                        val playlists = saved.playlists?.let { known ->
                            if (summary == null) known
                            else if (known.any { it.id == summary.id }) known.map { if (it.id == summary.id) it.mergeRevisions(summary) else it }
                            else known + summary
                        }
                        saved.copy(
                            playlists = playlists,
                            playlistShelf = result.shelf ?: saved.playlistShelf,
                            personalLibrary = result.personalLibrary ?: saved.personalLibrary,
                            personalLibraryUnsupported = result.personalLibrary == null && saved.personalLibraryUnsupported,
                        )
                    }
                }
                if (result.deletedId != null) {
                    removeDeletedPlaylist(connection, result.deletedId, result.shelf)
                    if (!valid(ticket, connection)) return@launch
                }
                if (result.complete) pendingCreate = null
                mutable.value = mutable.value.copy(libraryMutationBusy = false,
                    libraryMutationNotice = if (result.complete) null else result.results.firstNotNullOfOrNull { limitNotice(it.error) } ?: ClientNotice.REQUEST_FAILED,
                    libraryMutationResults = result.results,
                    libraryMutationConflict = result.results.any { it.error == "REVISION_CONFLICT" },
                    libraryMutationVersion = mutable.value.libraryMutationVersion + if (result.complete) 1 else 0)
                if (result.refreshRemote) {
                    refreshAfterLibraryMutation()
                    mutable.value.selectedPlaylist?.let(::openPlaylist)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (!valid(ticket, connection)) return@launch
                val conflict = (error as? ApiFailure)?.httpStatus == 409 && error.code in setOf("REVISION_CONFLICT", "revision_conflict")
                (error as? ApiFailure)?.details?.let { details ->
                    details.playlist?.let(::mergePlaylist)
                    details.shelf?.let { mutable.value = mutable.value.copy(playlistShelf = it) }
                }
                mutable.value = mutable.value.copy(libraryMutationBusy = false,
                    libraryMutationNotice = notice(error), libraryMutationConflict = conflict)
                if (conflict) {
                    refreshAfterLibraryMutation()
                    mutable.value.selectedPlaylist?.let(::openPlaylist)
                }
            }
        }
    }

    private suspend fun removeDeletedPlaylist(connection: ActiveConnection, id: String, shelf: PlaylistShelf?) {
        evictDeletedPlaylists(setOf(id))
        browsing = browsing.copy(playlistShelf = shelf ?: browsing.playlistShelf)
        browsingWrites.withLock {
            if (current() === connection) offlineMedia?.removePlaylist(connection, id, shelf)
        }
    }

    private fun evictDeletedPlaylists(deleted: Set<String>) {
        val newlyDeleted = deleted - deletedPlaylistIds
        if (newlyDeleted.isEmpty()) return
        deletedPlaylistIds += newlyDeleted
        if (browseDetailPlaylistId in newlyDeleted) {
            browseDetailJob?.cancel()
            browseDetailPlaylistId = null
        }
        if (mutable.value.selectedPlaylist?.id in newlyDeleted) closePlaylist()
        val before = mutable.value
        mutable.value = before.copy(
            playlists = before.playlists.filterNot { it.id in newlyDeleted },
            playlistShelf = before.playlistShelf?.let { it.copy(items = it.items.filterNot { row -> row.id in newlyDeleted }) },
            personalLibrary = before.personalLibrary?.withoutPlaylists(newlyDeleted),
            searchPlaylists = before.searchPlaylists.filterNot { it.id in newlyDeleted },
            offline = before.offline.copy(playlists = before.offline.playlists.filterNot { it.playlist.id in newlyDeleted }),
        )
        browsing = browsing.copy(
            playlists = browsing.playlists?.filterNot { it.id in newlyDeleted },
            playlistShelf = browsing.playlistShelf?.let { it.copy(items = it.items.filterNot { row -> row.id in newlyDeleted }) },
            personalLibrary = browsing.personalLibrary?.withoutPlaylists(newlyDeleted),
            playlistDetails = browsing.playlistDetails.filterNot { it.playlist.id in newlyDeleted },
        )
    }

    override fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean) {
        val library = mutable.value.personalLibrary ?: return
        if (ref.kind == LibraryItemKind.PLAYLIST || library.hasItem(ref) == saved) return
        mutateLibrary(itemRef = ref) {
            LibraryUpdate(personalLibrary = it.api.setLibraryItemSaved(ref, saved), refreshRemote = false)
        }
    }

    override fun replacePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long) {
        val library = mutable.value.personalLibrary ?: return
        val original = library.items.map { it.ref }
        if (library.revision != expectedRevision || items == original ||
            items.size != original.size || items.toSet() != original.toSet()) return
        mutateLibrary {
            LibraryUpdate(personalLibrary = it.api.updatePersonalLibraryOrder(items.toList(), expectedRevision))
        }
    }

    private fun mergePlaylist(playlist: PlaylistSummary): Boolean {
        if (playlist.id in deletedPlaylistIds) return false
        val received = if (playlist.kind == "favorite") rememberFavoriteSummary(playlist) ?: return false else playlist
        if (playlist.kind != "favorite" && playlist.id == knownFavoriteSummary?.id) return false
        val snapshot = mutable.value
        val old = snapshot.playlists.firstOrNull { it.id == playlist.id }
        val merged = old?.mergeRevisions(received) ?: received
        val selected = snapshot.selectedPlaylist?.let { if (it.id == playlist.id) it.mergeCoverRevision(merged) else it }
        mutable.value = snapshot.copy(selectedPlaylist = selected, playlists = if (old != null)
            snapshot.playlists.map { if (it.id == playlist.id) merged else it } else snapshot.playlists + merged)
        return playlist.revision >= merged.revision
    }

    private fun publishPlaylist(
        incoming: PlaylistDetail, notifySystem: Boolean = true, audioReadVersion: Long? = null,
    ): PlaylistDetail? {
        if (incoming.playlist.kind == "favorite") return publishFavorites(incoming, notifySystem, audioReadVersion = audioReadVersion)
        val id = incoming.playlist.id
        if (id in deletedPlaylistIds || id == knownFavoriteSummary?.id) return null
        val accepted = mergePlaylist(incoming.playlist)
        val summary = mutable.value.playlists.firstOrNull { it.id == id } ?: return null
        val detail = incoming.copy(playlist = incoming.playlist.mergeCoverRevision(summary))
        rememberOfflinePlaylist(detail, audioReadVersion)
        if (!accepted) {
            if (mutable.value.selectedPlaylist?.id == id) mutable.value = mutable.value.copy(playlistLoading = false)
            return null
        }
        if (mutable.value.selectedPlaylist?.id == id) mutable.value = mutable.value.copy(
            selectedPlaylist = detail.playlist, selectedPlaylistEntries = detail.entries, playlistSongs = detail.songs,
            playlistFromCache = false, playlistLoading = false, playlistNotice = null)
        return detail
    }

    private fun rememberOfflinePlaylist(detail: PlaylistDetail, audioReadVersion: Long?) {
        val repository = offlineMedia ?: return
        val active = current() ?: return
        val previous = browsing.playlistDetails.firstOrNull { it.playlist.id == detail.playlist.id }
        val merged = previous?.mergeDetail(detail) ?: detail
        browsing = browsing.copy(playlistDetails = browsing.playlistDetails.filterNot { it.playlist.id == detail.playlist.id } + merged)
        persistBrowsing(active) {
            if (detail.playlist.id !in deletedPlaylistIds) {
                repository.savePlaylist(merged, active, cacheCovers = false, audioReadVersion = audioReadVersion)
            }
        }
    }



    private fun PlaylistMutationResult.update() = LibraryUpdate(playlist, detail, shelf,
        complete = outcome == "applied" || outcome == "noop")

    override fun createPlaylist(name: String, description: String, songIds: List<String>) {
        if (current() == null || mutable.value.libraryMutationBusy) return
        val payload = Triple(name.trim(), description.trim(), songIds.distinct().toList())
        if (pendingCreate?.first != payload) pendingCreate = payload to java.util.UUID.randomUUID().toString()
        val key = pendingCreate!!.second
        mutateLibrary { connection ->
            val result = connection.api.createPlaylist(payload.first, payload.second, payload.third, key).update()
            result
        }
    }

    override fun updatePlaylist(playlist: PlaylistSummary, name: String, description: String) {
        if (playlist.kind == "favorite") return
        mutateLibrary { it.api.updatePlaylist(playlist.id, playlist.revision, name, description).update() }
    }

    override fun deletePlaylist(playlist: PlaylistSummary) {
        if (playlist.kind == "favorite") return
        mutateLibrary {
            val result = it.api.deletePlaylist(playlist.id, playlist.revision)
            val complete = result.outcome in setOf("applied", "noop")
            if (complete && result.deletedPlaylistId != playlist.id) throw ApiFailure(Failure.INVALID_RESPONSE)
            LibraryUpdate(shelf = result.shelf, deletedId = result.deletedPlaylistId.takeIf { complete }, complete = complete)
        }
    }

    override fun toggleFavorite(song: Song) {
        val connection = current() ?: return
        if (!online(connection)) {
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK)
            return
        }
        val remove = song.id in mutable.value.favoriteSongIds
        val known = mutable.value.playlists.find { it.kind == "favorite" }
        mutateLibrary {
            val favorite = known ?: it.api.playlists().firstOrNull { row -> row.kind == "favorite" }
                ?: throw ApiFailure(Failure.INVALID_RESPONSE)
            if (remove) it.api.removePlaylistSong(favorite.id, song.id, favorite.revision).update()
            else {
                val result = it.api.addPlaylistSongs(listOf(PlaylistTarget(favorite.id, favorite.revision)), listOf(song.id))
                LibraryUpdate(results = result.results, complete = result.outcome in setOf("applied", "noop"))
            }
        }
    }

    override fun addFavorites(songs: List<Song>) {
        val connection = current() ?: return
        if (!online(connection)) {
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK)
            return
        }
        val ids = songs.map { it.id }.distinct()
        if (ids.isEmpty() || mutable.value.libraryMutationBusy) return
        val snapshot = mutable.value
        val toAdd = ids.filterNot { it in snapshot.favoriteSongIds }
        if (toAdd.isEmpty()) {
            mutable.value = snapshot.copy(
                libraryMutationNotice = null,
                libraryMutationVersion = snapshot.libraryMutationVersion + 1,
            )
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITED_BATCH)
            return
        }
        val known = snapshot.playlists.find { it.kind == "favorite" }
        mutateLibrary { connection ->
            var favorite = known ?: connection.api.playlists().firstOrNull { row -> row.kind == "favorite" }
                ?: throw ApiFailure(Failure.INVALID_RESPONSE)
            var lastResults = emptyList<PlaylistTargetResult>()
            var allComplete = true
            for (batch in toAdd.chunked(100)) {
                val result = connection.api.addPlaylistSongs(listOf(PlaylistTarget(favorite.id, favorite.revision)), batch)
                lastResults = result.results
                if (result.outcome !in setOf("applied", "noop")) {
                    allComplete = false
                    break
                }
                val nextRevision = result.results.firstOrNull { it.playlistId == favorite.id }?.revision
                if (nextRevision != null) {
                    favorite = favorite.copy(revision = nextRevision)
                } else if (toAdd.size > 100) {
                    favorite = connection.api.playlist(favorite.id).playlist
                }
            }
            if (allComplete) emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITED_BATCH)
            LibraryUpdate(results = lastResults, complete = allComplete)
        }
    }

    override fun addPlaylistSongs(playlistIds: List<String>, songIds: List<String>) {
        val ids = playlistIds.distinct()
        val songs = songIds.distinct()
        if (ids.isEmpty() || songs.isEmpty() || songs.size > 100 || ids.size * songs.size > 500) return
        val summaries = mutable.value.playlists.associateBy { it.id }
        val targets = ids.map { id -> summaries[id]?.let { PlaylistTarget(id, it.revision) } ?: return }
        mutateLibrary {
            val result = it.api.addPlaylistSongs(targets, songs)
            LibraryUpdate(results = result.results, complete = result.outcome in setOf("applied", "noop"))
        }
    }

    override fun removePlaylistSong(playlistId: String, songId: String) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        if (selected.id != playlistId || selected.kind == "favorite" || snapshot.playlistLoading ||
            snapshot.playlistNotice != null || snapshot.selectedPlaylistEntries.none { it.song.id == songId }
        ) return
        mutateLibrary { it.api.removePlaylistSong(playlistId, songId, selected.revision).update() }
    }

    override fun removePlaylistSongs(songIds: List<String>) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        if (snapshot.playlistLoading || snapshot.playlistNotice != null) return
        val remove = songIds.toSet()
        val ids = snapshot.selectedPlaylistEntries.map { it.song.id }.filterNot { it in remove }
        mutateLibrary { it.api.replacePlaylistSongs(selected.id, ids, selected.revision).update() }
    }

    override fun replacePlaylistOrder(songIds: List<String>) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        val currentIds = snapshot.selectedPlaylistEntries.map { it.song.id }
        if (snapshot.playlistLoading || snapshot.playlistNotice != null || snapshot.libraryMutationConflict ||
            songIds.size != currentIds.size || songIds.toSet().size != songIds.size ||
            songIds.toSet() != currentIds.toSet()) return
        mutateLibrary { it.api.replacePlaylistSongs(selected.id, songIds.toList(), selected.revision).update() }
    }

    override fun movePlaylistShelf(fromIndex: Int, toIndex: Int) {
        val shelf = mutable.value.playlistShelf ?: return
        if (fromIndex !in shelf.items.indices || toIndex !in shelf.items.indices || fromIndex == toIndex) return
        val items = shelf.items.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        mutateLibrary {
            val result = it.api.updatePlaylistShelf(items, shelf.revision)
            LibraryUpdate(shelf = result.shelf, complete = result.outcome in setOf("applied", "noop"))
        }
    }



    private fun sameSongContext(left: Song, right: Song): Boolean = left.id == right.id &&
        left.albumId == right.albumId && left.title == right.title &&
        left.artist == right.artist && left.album == right.album && left.coverUrl == right.coverUrl

    private fun songContext(fresh: Song, selected: Song, preserveCover: Boolean): Song {
        if (fresh.id != selected.id) return fresh
        return mergeSongRelations(fresh, selected, preferPrevious = true).copy(
            title = selected.title.ifBlank { fresh.title }, artist = selected.artist.ifBlank { fresh.artist },
            album = selected.album.ifBlank { fresh.album },
            coverUrl = if (preserveCover) selected.coverUrl ?: fresh.coverUrl else fresh.coverUrl)
    }

    private suspend fun preparePlaybackSongs(
        connection: ActiveConnection, requested: List<Song>, localOnly: Boolean = false, playlistId: String? = null,
    ): List<Pair<Int, Song>> {
        val media = offlineMedia
        val activePlaylistId = playlistId ?: mutable.value.let { ui ->
            ui.selectedPlaylist?.id?.takeIf {
                val members = ui.selectedPlaylistEntries.associateBy { it.song.id }
                requested.all { song -> members[song.id]?.song === song }
            }
        }
        if (localOnly || !online(connection)) return media?.localQueueEntries(connection, requested, activePlaylistId).orEmpty()
        val recordings = activePlaylistId?.let { media?.playlistRecordings(connection, it) }.orEmpty()
        return try {
            prepareOnlineSongs(connection, requested, recordings, playlist = activePlaylistId != null)
        } catch (error: ApiFailure) {
            if (media == null || !error.isBrowsingUnavailable()) throw error
            browseNotice(connection, error)
            media.localQueueEntries(connection, requested, activePlaylistId)
        }
    }

    private suspend fun prepareOnlineSongs(
        connection: ActiveConnection, requested: List<Song>, recordings: Map<String, Song>, playlist: Boolean,
    ): List<Pair<Int, Song>> {
        val snapshot = mutable.value
        // Only account-owned current state may supply the selected context. Caller URLs are never used.
        val owned = snapshot.albumSongs + snapshot.playlistSongs + snapshot.artistSongs + snapshot.songs +
            snapshot.homeLibrarySongs + snapshot.favoriteSongs + snapshot.continueListeningSongs + snapshot.discoverySongs + snapshot.spotlightArtist?.songs.orEmpty() +
            snapshot.playback.queue + snapshot.playStats?.songs.orEmpty().map { it.song } + snapshot.playHistory +
            snapshot.offline.playableSongs + snapshot.offline.downloadedSongs + snapshot.offline.playlists.flatMap { it.songs }
        val stored = snapshot.recentSearches.filter { it.type == "song" }.map { it.toSong() } +
            historyEntries.map { it.toSong() }
        val localSelections = requested.map { song -> OfflineMediaRepository.localMediaUri(song)?.takeIf { it == song.audioUrl } }
        val contexts = requested.mapIndexed { index, requestedSong ->
            val matches = owned.filter { it.id == requestedSong.id }
            val local = localSelections[index]
            if (local != null) {
                return@mapIndexed matches.firstOrNull { it.audioUrl == local }?.let { it to true }
            }
            val live = matches.firstOrNull { it === requestedSong }
                ?: matches.firstOrNull { sameSongContext(it, requestedSong) }
                ?: matches.firstOrNull { requestedSong.albumId != null && it.albumId == requestedSong.albumId }
                ?: matches.firstOrNull()
            live?.let { it to true } ?: stored.firstOrNull { sameSongContext(it, requestedSong) }?.let { it to false }
        }
        fun playableContext(index: Int): Song? {
            val context = contexts[index] ?: return null
            val song = context.first
            val version = recordings[song.id]?.recordingVersion
            return song.takeIf { context.second && it.canPlay &&
                !it.audioUrl.startsWith("flaretune://pending/") && (version == null || song.recordingVersion == version) }
        }
        // Current-session media must still match the recording verified for this playlist.
        val missing = requested.mapIndexedNotNull { index, song -> song.id.takeIf { playableContext(index) == null } }
        val fresh = if (missing.isEmpty()) emptyMap() else {
            val readVersion = if (playlist) offlineMedia?.playlistAudioReadVersion(connection) else null
            val resolved = resolveStoredSongs(connection, missing)
            playbackRecordings(connection, resolved, readVersion).associateBy { it.id }
        }
        return requested.mapIndexedNotNull { index, song ->
            playableContext(index)?.let { return@mapIndexedNotNull index to it }
            val context = contexts[index]
            val received = fresh[song.id] ?: connection.api.storedTrackIdForResolve(song.id)?.let(fresh::get)
                ?: return@mapIndexedNotNull null
            if (!playlist && localSelections[index]?.let { it != OfflineMediaRepository.localMediaUri(received) } == true) {
                return@mapIndexedNotNull null
            }
            index to if (context == null) received else songContext(received, context.first, context.second)
        }
    }

    private fun playbackRecordings(connection: ActiveConnection, songs: List<Song>, readVersion: Long?): List<Song> =
        if (readVersion == null) songs else offlineMedia?.playbackRecordings(connection, songs, readVersion).orEmpty()

    override fun playSingleAsNext(song: Song, fromSearch: Boolean) =
        playSingleAsNextInternal(song, recordSearchEntity = fromSearch && isSearchRootActive(mutable.value))

    private fun playSingleAsNextInternal(song: Song, recordSearchEntity: Boolean) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val resolved = preparePlaybackSongs(connection, listOf(song)).singleOrNull()?.second
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (resolved == null || !resolved.canPlay) {
                    if (offlineMedia == null) mutable.value = mutable.value.copy(notice = ClientNotice.PLAYBACK_FAILED)
                    unavailableTrack(connection)
                    return@launch
                }
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    val started = player.playSingleAsNext(resolved)
                    if (started) {
                        if (recordSearchEntity) rememberSearchEntity(SearchEntity.fromSong(resolved), allowed = true)
                        emitPlaybackFeedback(PlaybackFeedbackKind.PLAYED_SINGLE_NEXT)
                    } else {
                        mutable.value = mutable.value.copy(notice = ClientNotice.PLAYBACK_FAILED)
                        emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_UNAVAILABLE)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision)
                    mutable.value = mutable.value.copy(notice = notice(error))
            }
        }
    }

    override fun playSongs(songs: List<Song>, startIndex: Int, shuffle: Boolean) =
        playSongsInternal(songs, startIndex, shuffle, recordSearchEntity = isSearchRootActive(mutable.value))

    private fun playSongsInternal(songs: List<Song>, startIndex: Int = 0, shuffle: Boolean = false, recordSearchEntity: Boolean,
        localCollection: Boolean = false, playlistId: String? = null) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        if (startIndex !in songs.indices) return
        val captured = songs.toList()
        val uiBefore = mutable.value
        val (originType, originLabel, albumToRecord, playlistToRecord) = detectQueueSource(uiBefore, captured)
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val indexed = preparePlaybackSongs(connection, captured, localOnly = localCollection, playlistId = playlistId)
                val target = if (localCollection && indexed.isNotEmpty()) 0 else indexed.indexOfFirst { it.first == startIndex }
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (target < 0) {
                    if (localCollection) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
                    else unavailableTrack(connection)
                    return@launch
                }
                if (recordSearchEntity) rememberSearchEntity(SearchEntity.fromSong(indexed[target].second), allowed = true)
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    val resolvedSongs = indexed.map { it.second }
                    captureQueueSnapshotBeforeReplacement(resolvedSongs)
                    albumToRecord?.let { recordAlbumCollection(it, resolvedSongs) }
                    playlistToRecord?.let { recordPlaylistCollection(it, resolvedSongs) }
                    activeQueueOriginType = originType
                    activeQueueOriginLabel = originLabel
                    player.play(resolvedSongs, target, shuffle)
                    if (playlistId != null && online(connection) && indexed.size < captured.size) {
                        emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_SKIPPED)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision)
                    mutable.value = mutable.value.copy(notice = notice(error))
            }
        }
    }

    private fun playLocalCollection(songs: List<Song>, shuffle: Boolean = false, playlistId: String? = null) {
        if (songs.isEmpty()) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
        else playSongsInternal(songs, shuffle = shuffle, recordSearchEntity = false, localCollection = true, playlistId = playlistId)
    }

    private suspend fun localPlaylistQueue(
        connection: ActiveConnection,
        playlistId: String,
        displayedSongs: List<Song>? = null,
    ): List<Song> {
        if (playlistId in deletedPlaylistIds) return emptyList()
        val members = displayedSongs ?: cachedPlaylist(playlistId)?.entries.orEmpty().map { it.song }
        return offlineMedia?.localQueueEntries(connection, members, playlistId).orEmpty().map { it.second }
    }

    override fun playPlaylist(playlist: PlaylistSummary, shuffle: Boolean) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        val display = mutable.value
        val displayedSongs = display.selectedPlaylistEntries.takeIf {
            !shuffle && display.selectedPlaylist?.id == playlist.id && (display.playlistFromCache || !online(connection)) &&
                it.isNotEmpty()
        }?.let { entries -> sortPlaylistEntries(entries, display.playlistSongSort).map { it.song } }
        val ticket = identity
        val revision = beginPlaybackCommand()
        val audioReadVersion = offlineMedia?.playlistAudioReadVersion(connection)
        playJob?.cancel()
        playJob = viewModelScope.launch {
            var useLocal = !online(connection)
            try {
                val received = if (useLocal) null else try {
                    withContext(ioDispatcher) { connection.api.playlist(playlist.id) }
                } catch (error: Exception) {
                    if (!error.isBrowsingUnavailable() || offlineMedia == null) throw error
                    if (!valid(ticket, connection) || revision != playRevision) return@launch
                    browseNotice(connection, error)
                    useLocal = true
                    null
                }
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (received == null) {
                    val songs = localPlaylistQueue(connection, playlist.id, displayedSongs)
                    if (!valid(ticket, connection) || revision != playRevision) return@launch
                    if (songs.isEmpty()) {
                        emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
                        return@launch
                    }
                    connectPlayer(connection)
                    if (valid(ticket, connection) && revision == playRevision) startPlaylist(playlist, songs, shuffle)
                    return@launch
                }
                val read = if (received.playlist.kind == "favorite")
                    favoriteForPlayback(connection, received, ticket, revision, audioReadVersion)
                else publishPlaylist(received, audioReadVersion = audioReadVersion)?.let { PlaylistPlaybackRead(it, audioReadVersion) }
                if (read == null) return@launch
                if (read.detail.songs.isEmpty()) {
                    if (read.detail.entries.isNotEmpty()) unavailableTrack(connection)
                    return@launch
                }
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    val latest = if (received.playlist.kind == "favorite") currentFavoriteDetail() ?: throw ApiFailure(Failure.REQUEST) else read.detail
                    val songs = playbackRecordings(connection, latest.songs, read.audioReadVersion)
                    val ordered = if (displayedSongs == null) songs else {
                        val byId = songs.associateBy { it.id }
                        displayedSongs.mapNotNull { byId[it.id] }
                    }
                    if (ordered.isEmpty()) {
                        unavailableTrack(connection)
                    } else {
                        startPlaylist(latest.playlist, ordered, shuffle)
                        if (online(connection) && ordered.size < (displayedSongs?.size ?: latest.entries.size)) {
                            emitPlaybackFeedback(PlaybackFeedbackKind.TRACK_SKIPPED)
                        }
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision) {
                    val warning = browseNotice(connection, error)
                    if (warning != null) mutable.value = mutable.value.copy(playlistNotice = warning)
                    if (useLocal || warning == null) emitPlaybackFeedback(PlaybackFeedbackKind.NETWORK_REQUIRED)
                }
            }
        }
    }

    private fun startPlaylist(playlist: PlaylistSummary, songs: List<Song>, shuffle: Boolean) {
        captureQueueSnapshotBeforeReplacement(songs)
        recordPlaylistCollection(playlist, songs)
        activeQueueOriginType = if (playlist.kind == "favorite") "favorites" else "playlist"
        activeQueueOriginLabel = playlist.name
        player.play(songs, 0, shuffle)
    }

    override fun enqueuePlaylist(playlist: PlaylistSummary) {
        val connection = current() ?: return
        val ticket = identity
        val revision = beginPlaybackCommand()
        val audioReadVersion = offlineMedia?.playlistAudioReadVersion(connection)
        playJob?.cancel()
        playJob = viewModelScope.launch {
            var useLocal = !online(connection)
            try {
                val read = if (useLocal) null else try {
                    val received = withContext(ioDispatcher) { connection.api.playlist(playlist.id) }
                    if (!valid(ticket, connection) || revision != playRevision) return@launch
                    if (received.playlist.kind == "favorite")
                        favoriteForPlayback(connection, received, ticket, revision, audioReadVersion)
                    else publishPlaylist(received, audioReadVersion = audioReadVersion)?.let { PlaylistPlaybackRead(it, audioReadVersion) }
                } catch (error: Exception) {
                    if (!error.isBrowsingUnavailable()) throw error
                    if (!valid(ticket, connection) || revision != playRevision) return@launch
                    browseNotice(connection, error)
                    useLocal = true
                    null
                }
                val songs = if (useLocal) localPlaylistQueue(connection, playlist.id)
                else playbackRecordings(connection, read?.detail?.songs.orEmpty(), read?.audioReadVersion)
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (songs.isEmpty()) {
                    emitPlaybackFeedback(if (useLocal) PlaybackFeedbackKind.NETWORK_REQUIRED else PlaybackFeedbackKind.TRACK_UNAVAILABLE)
                    return@launch
                }
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    player.enqueue(songs, false)
                    emitPlaybackFeedback(PlaybackFeedbackKind.ENQUEUED_BATCH)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision) {
                    mutable.value = mutable.value.copy(playlistNotice = notice(error))
                    emitPlaybackFeedback(if (useLocal) PlaybackFeedbackKind.NETWORK_REQUIRED else PlaybackFeedbackKind.TRACK_UNAVAILABLE)
                }
            }
        }
    }

    override fun playNext(song: Song) = appendToQueue(listOf(song), true)
    override fun playNextSongs(songs: List<Song>) {
        val connection = current() ?: return
        if (songs.isEmpty()) return
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val playable = preparePlaybackSongs(connection, songs.toList()).map { it.second }
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (playable.isEmpty()) {
                    unavailableTrack(connection)
                    return@launch
                }
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    player.enqueue(playable, true)
                    emitPlaybackFeedback(PlaybackFeedbackKind.PLAYED_BATCH_NEXT)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision)
                    mutable.value = mutable.value.copy(queueNotice = notice(error))
            }
        }
    }
    override fun enqueue(songs: List<Song>) = appendToQueue(songs, false)
    override fun enqueuePlaylistSongs(playlistId: String, songs: List<Song>, next: Boolean) {
        if (mutable.value.selectedPlaylist?.id != playlistId) return
        appendToQueue(songs, next, playlistId)
    }

    private fun appendToQueue(songs: List<Song>, next: Boolean, playlistId: String? = null) {
        val connection = current() ?: return
        if (songs.isEmpty()) return
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val playable = preparePlaybackSongs(connection, songs.toList(), playlistId = playlistId).map { it.second }
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                if (playable.isEmpty()) {
                    unavailableTrack(connection)
                    return@launch
                }
                connectPlayer(connection)
                if (valid(ticket, connection) && revision == playRevision) {
                    player.enqueue(playable, next)
                    if (playlistId != null) emitPlaybackFeedback(when {
                        !next -> PlaybackFeedbackKind.ENQUEUED_BATCH
                        playable.size == 1 -> PlaybackFeedbackKind.PLAYED_SINGLE_NEXT
                        else -> PlaybackFeedbackKind.PLAYED_BATCH_NEXT
                    })
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision)
                    mutable.value = mutable.value.copy(queueNotice = notice(error))
            }
        }
    }

    override fun clearQueue() {
        if (current() == null) return
        beginPlaybackCommand(); playJob?.cancel()
        player.clearQueue()
        // Also clear a cold-start saved queue that has not yet reached the Player.
        queueRepository?.save(PlaybackSnapshot())
    }

    override fun removeHistory(songId: String) {
        val repository = history ?: return
        mutateLibrary { if (!repository.remove(songId)) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }
    override fun removeHistorySongs(songIds: List<String>) {
        val ids = songIds.filter { it.isNotBlank() }.toSet()
        if (ids.isEmpty()) return
        val repository = history ?: return
        mutateLibrary { if (!repository.removeAll(ids)) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }
    override fun clearHistory() {
        val repository = history ?: return
        mutateLibrary { if (!repository.clearEntries()) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun removeVisitedArtist(artistKey: String) {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.removeArtist(artistKey)) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun clearVisitedArtists() {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.clearArtists()) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun removePlayedCollection(collectionKey: String) {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.removeCollection(collectionKey)) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun clearPlayedCollections() {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.clearCollections()) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun removeQueueSnapshot(snapshotId: String) {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.removeQueueSnapshot(snapshotId)) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun clearQueueSnapshots() {
        val repository = historyExtras ?: return
        mutateLibrary { if (!repository.clearQueueSnapshots()) throw ApiFailure(Failure.STORAGE); LibraryUpdate(refreshRemote = false) }
    }

    override fun openPlayedCollection(collection: PlayedCollection) {
        when (collection.type) {
            PlayedCollectionType.ALBUM -> openAlbum(
                Album(
                    id = collection.id,
                    title = collection.title,
                    artist = collection.subtitle,
                    coverUrl = collection.coverUrl,
                    trackCount = collection.trackCount,
                ),
            )
            PlayedCollectionType.PLAYLIST -> {
                val summary = mutable.value.playlists.find { it.id == collection.id } ?: PlaylistSummary(
                    id = collection.id,
                    name = collection.title,
                    kind = collection.kind,
                    description = collection.subtitle,
                    songCount = collection.trackCount,
                    customCoverUrl = collection.coverUrl,
                    previewCovers = collection.previewCovers,
                )
                openPlaylist(summary)
            }
        }
    }

    override fun playPlayedCollection(collection: PlayedCollection) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        when (collection.type) {
            PlayedCollectionType.ALBUM -> {
                val ticket = identity
                val revision = beginPlaybackCommand()
                playJob?.cancel()
                playJob = viewModelScope.launch {
                    try {
                        val detail = withContext(ioDispatcher) { connection.api.album(collection.id) }
                        if (!valid(ticket, connection) || revision != playRevision) return@launch
                        val playable = preparePlaybackSongs(connection, detail.songs).map { it.second }
                        if (!valid(ticket, connection) || revision != playRevision || playable.isEmpty()) return@launch
                        connectPlayer(connection)
                        if (valid(ticket, connection) && revision == playRevision) {
                            captureQueueSnapshotBeforeReplacement(playable)
                            recordAlbumCollection(detail.album, playable)
                            activeQueueOriginType = "album"
                            activeQueueOriginLabel = detail.album.title
                            player.play(playable, 0)
                            showHistoryActionNotice(null)
                        }
                    } catch (error: Exception) {
                        if (error is CancellationException) throw error
                        if (valid(ticket, connection) && revision == playRevision)
                            showHistoryActionNotice(notice(error))
                    }
                }
            }
            PlayedCollectionType.PLAYLIST -> {
                val summary = mutable.value.playlists.find { it.id == collection.id } ?: PlaylistSummary(
                    id = collection.id,
                    name = collection.title,
                    kind = collection.kind,
                    description = collection.subtitle,
                    songCount = collection.trackCount,
                    customCoverUrl = collection.coverUrl,
                    previewCovers = collection.previewCovers,
                )
                playPlaylist(summary)
            }
        }
    }

    override fun restoreQueueSnapshot(snapshotId: String) {
        if (!allowLocalPlayback()) return
        val connection = current() ?: return
        val stored = historyExtrasSnapshot.queueSnapshots.find { it.id == snapshotId } ?: return
        if (stored.entries.isEmpty()) return
        val ticket = identity
        val revision = beginPlaybackCommand()
        playJob?.cancel()
        playJob = viewModelScope.launch {
            try {
                val contexts = stored.entries.associate { it.id to it.toSong() }
                val resolved = resolveStoredSongs(connection, stored.entries.map { it.id }, contexts).associateBy { it.id }
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                val indexed = stored.entries.mapIndexedNotNull { index, entry ->
                    val fresh = resolved[entry.id] ?: connection.api.storedTrackIdForResolve(entry.id)?.let(resolved::get)
                    fresh?.let { index to songContext(it, entry.toSong(), preserveCover = false) }
                }
                val playableIndexed = indexed.filter { it.second.canPlay }
                if (playableIndexed.isEmpty()) {
                    showHistoryActionNotice(ClientNotice.SOME_SOURCES_UNAVAILABLE)
                    emitPlaybackFeedback(PlaybackFeedbackKind.QUEUE_RESTORE_UNAVAILABLE)
                    return@launch
                }
                val omittedCount = (stored.entries.size - playableIndexed.size).coerceAtLeast(0)
                val target = playableIndexed.indexOfFirst { it.first >= stored.currentIndex }.takeIf { it >= 0 } ?: playableIndexed.lastIndex
                val queue = playableIndexed.map { it.second }
                queue.forEach { if (!it.coverUrl.isNullOrBlank()) snapshotSongCache[it.id] = it }
                connectPlayer(connection)
                if (!valid(ticket, connection) || revision != playRevision) return@launch
                captureQueueSnapshotBeforeReplacement(queue)
                activeQueueOriginType = stored.sourceType.ifBlank { "queue" }
                activeQueueOriginLabel = stored.sourceLabel
                player.play(queue, target)
                if (omittedCount > 0) {
                    showHistoryActionNotice(ClientNotice.SOME_SOURCES_UNAVAILABLE)
                    emitPlaybackFeedback(PlaybackFeedbackKind.QUEUE_RESTORED_PARTIAL, omittedCount = omittedCount)
                } else {
                    showHistoryActionNotice(null)
                    emitPlaybackFeedback(PlaybackFeedbackKind.QUEUE_RESTORED)
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == playRevision)
                    showHistoryActionNotice(notice(error))
            }
        }
    }

    private data class DetectedQueueSource(
        val type: String,
        val label: String,
        val album: Album? = null,
        val playlist: PlaylistSummary? = null,
    )

    private fun detectQueueSource(ui: ClientUiState, requested: List<Song>): DetectedQueueSource {
        fun sameOrder(other: List<Song>) = requested.isNotEmpty() && requested.size == other.size &&
            requested.indices.all { requested[it].id == other[it].id }
        val selectedAlbum = ui.selectedAlbum
        if (selectedAlbum != null && ui.albumSongs.isNotEmpty() && sameOrder(ui.albumSongs)) {
            return DetectedQueueSource("album", selectedAlbum.title, album = selectedAlbum)
        }
        val selectedPlaylist = ui.selectedPlaylist
        val activePlaylistSongs = if (selectedPlaylist != null) {
            sortPlaylistEntries(ui.selectedPlaylistEntries, ui.playlistSongSort)
                .mapNotNull { entry -> entry.song.takeIf { entry.canPlay } }
                .ifEmpty { ui.playlistSongs }
        } else emptyList()
        if (selectedPlaylist != null && activePlaylistSongs.isNotEmpty() && sameOrder(activePlaylistSongs)) {
            val type = if (selectedPlaylist.kind == "favorite") "favorites" else "playlist"
            return DetectedQueueSource(type, selectedPlaylist.name, playlist = selectedPlaylist)
        }
        val selectedArtist = ui.selectedArtist
        if (selectedArtist != null && ui.artistSongs.isNotEmpty() && sameOrder(ui.artistSongs)) {
            return DetectedQueueSource("artist", selectedArtist.name)
        }
        if (sameOrder(ui.playHistory)) return DetectedQueueSource("history", "")
        if (sameOrder(ui.continueListeningSongs)) return DetectedQueueSource("continue", "")
        if (sameOrder(ui.discoverySongs)) return DetectedQueueSource("discovery", "")
        if (sameOrder(ui.homeLibrarySongs)) return DetectedQueueSource("library", "")
        if (sameOrder(ui.favoriteSongs)) return DetectedQueueSource("favorites", "")
        if (ui.playStats?.songs?.map { it.song }?.let(::sameOrder) == true) return DetectedQueueSource("stats", "")
        if (ui.destination == MainDestination.SEARCH && sameOrder(ui.songs)) {
            return DetectedQueueSource("search", ui.query)
        }
        return DetectedQueueSource("library", "")
    }

    private fun captureQueueSnapshotBeforeReplacement(incomingSongs: List<Song>) {
        val repository = historyExtras ?: return
        val existing = player.state.value
        val surviving = existing.queue.mapIndexedNotNull { originalIndex, song ->
            if (song.id.isBlank() || (!song.canPlay && song.title.isBlank())) return@mapIndexedNotNull null
            val entry = runCatching { metadataEntry(song) }.getOrNull() ?: return@mapIndexedNotNull null
            Triple(originalIndex, song, entry)
        }
        if (surviving.size < 2) return
        val validOld = surviving.map { it.second }
        val entries = surviving.map { it.third }
        if (validOld.map { it.id } == incomingSongs.map { it.id }) return
        val now = System.currentTimeMillis()
        val mappedIndex = if (existing.currentIndex in existing.queue.indices) {
            surviving.indexOfFirst { it.first >= existing.currentIndex }
                .takeIf { it >= 0 } ?: surviving.lastIndex
        } else {
            0
        }
        validOld.forEach { if (!it.coverUrl.isNullOrBlank()) snapshotSongCache[it.id] = it }
        repository.recordQueueSnapshot(
            QueueSnapshotEntry(
                id = "qs-$now-${++snapshotNonce}",
                capturedAtMs = now,
                sourceLabel = activeQueueOriginLabel,
                sourceType = activeQueueOriginType,
                entries = entries,
                currentIndex = mappedIndex,
            ),
        )
    }

    private fun recordAlbumCollection(album: Album, songs: List<Song>) {
        val source = album.source.orEmpty()
        val entry = PlayedCollectionEntry(
            type = PlayedCollectionType.ALBUM,
            id = album.id,
            title = album.title,
            subtitle = album.artist,
            trackCount = album.knownTrackCount ?: songs.size,
            source = source,
            kind = "album",
            playedAtMs = System.currentTimeMillis(),
        )
        val cover = album.coverUrl ?: songs.firstOrNull { !it.coverUrl.isNullOrBlank() }?.coverUrl
        if (!cover.isNullOrBlank()) collectionCoverCache[entry.canonicalKey()] = cover
        historyExtras?.recordCollection(entry)
    }

    private fun recordPlaylistCollection(playlist: PlaylistSummary, songs: List<Song>) {
        val entry = PlayedCollectionEntry(
            type = PlayedCollectionType.PLAYLIST,
            id = playlist.id,
            title = playlist.name,
            subtitle = playlist.description,
            trackCount = songs.size.takeIf { it > 0 } ?: playlist.songCount,
            source = "local",
            kind = playlist.kind,
            playedAtMs = System.currentTimeMillis(),
        )
        val key = entry.canonicalKey()
        playlist.customCoverUrl?.takeIf(String::isNotBlank)?.let { collectionCoverCache[key] = it }
        val previews = playlist.previewCovers.ifEmpty {
            songs.mapNotNull { it.coverUrl?.takeIf(String::isNotBlank) }.distinct().take(4)
        }
        if (previews.isNotEmpty()) collectionPreviewCoversCache[key] = previews
        historyExtras?.recordCollection(entry)
    }

    override fun setPlaylistCoverForOwner(playlist: PlaylistSummary, sourceUri: String, expectedOwner: String) {
        val connection = current() ?: return
        if (mutable.value.navigationIdentity != expectedOwner || ClientNavigationState.identity(connection) != expectedOwner) return
        setPlaylistCover(playlist, sourceUri)
    }

    override fun setPlaylistCover(playlist: PlaylistSummary, sourceUri: String) {
        val processor = coverImageProcessor ?: return
        if (playlist.kind == "favorite") return
        val ticket = identity
        mutateLibrary { connection ->
            // Slot CAS belongs to a separate revision domain from playlist metadata.
            val slot = connection.api.imageSlot("playlist", playlist.id)
            currentCoroutineContext().ensureActive()
            val bytes = processor.prepare(sourceUri)
            currentCoroutineContext().ensureActive()
            if (!valid(ticket, connection)) throw CancellationException()
            var draft: UserImage? = null
            var applied = false
            try {
                draft = connection.api.uploadPlaylistCover(bytes)
                currentCoroutineContext().ensureActive()
                if (!valid(ticket, connection)) throw CancellationException()
                val updated = connection.api.setPlaylistCover(playlist.id, draft.id, slot.revision)
                applied = true
                LibraryUpdate(summary = playlist.copy(customCoverUrl = updated.url, coverRevision = updated.revision))
            } finally {
                if (!applied && draft != null) withContext(NonCancellable) {
                    // Referenced images are rejected by the host, including an uncertain successful CAS.
                    runCatching { connection.api.discardUserImage(draft.id) }
                }
            }
        }
    }

    override fun clearPlaylistCover(playlist: PlaylistSummary) {
        if (playlist.kind == "favorite") return
        mutateLibrary {
            val slot = it.api.imageSlot("playlist", playlist.id)
            val updated = it.api.setPlaylistCover(playlist.id, null, slot.revision)
            LibraryUpdate(summary = playlist.copy(customCoverUrl = updated.url, coverRevision = updated.revision))
        }
    }

    private data class ProfileUpdate(
        val displayName: String? = null,
        val avatarUrl: String? = null,
        val updateAvatar: Boolean = false,
        val avatarRevision: Long? = null,
    )

    private fun refreshAvatarSlot(connection: ActiveConnection, ticket: Long) {
        val revision = ++profileRevision
        viewModelScope.launch {
            val slot = runCatching { withContext(ioDispatcher) { connection.api.imageSlot("avatar", "avatar") } }.getOrNull()
                ?: return@launch
            if (!valid(ticket, connection) || revision != profileRevision) return@launch
            applyProfileUpdate(ProfileUpdate(avatarUrl = slot.url, updateAvatar = true, avatarRevision = slot.revision))
        }
    }

    private fun applyProfileUpdate(update: ProfileUpdate) {
        connections.updateActiveAccountProfile(
            displayName = update.displayName,
            avatarUrl = update.avatarUrl,
            updateAvatar = update.updateAvatar,
            avatarRevision = update.avatarRevision,
        )
        val currentUi = mutable.value
        mutable.value = currentUi.copy(
            accountName = update.displayName ?: currentUi.accountName,
            avatarUrl = if (update.updateAvatar) update.avatarUrl else currentUi.avatarUrl,
            avatarRevision = update.avatarRevision ?: currentUi.avatarRevision,
            profileBusy = false,
            profileNotice = null,
            savedAccounts = accountSummaries(),
        )
    }

    private fun mutateProfile(operation: suspend (ActiveConnection) -> ProfileUpdate) {
        val connection = current() ?: return
        if (mutable.value.profileBusy) return
        val ticket = identity
        val revision = ++profileRevision
        mutable.value = mutable.value.copy(profileBusy = true, profileNotice = null)
        profileJob?.cancel()
        profileJob = viewModelScope.launch {
            try {
                val update = withContext(ioDispatcher) { operation(connection) }
                if (!valid(ticket, connection) || revision != profileRevision) return@launch
                applyProfileUpdate(update)
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, connection) && revision == profileRevision) {
                    mutable.value = mutable.value.copy(profileBusy = false, profileNotice = notice(error))
                }
            }
        }
    }

    override fun dismissProfileNotice() {
        if (!mutable.value.profileBusy) {
            mutable.value = mutable.value.copy(profileNotice = null)
        }
    }

    override fun updateDisplayName(displayName: String) {
        mutateProfile { connection ->
            val updated = connection.api.updateDisplayName(displayName.trim())
            ProfileUpdate(displayName = updated.displayName)
        }
    }

    override fun setAccountAvatar(sourceUri: String) {
        val processor = coverImageProcessor ?: return
        val ticket = identity
        mutateProfile { connection ->
            val slot = connection.api.imageSlot("avatar", "avatar")
            currentCoroutineContext().ensureActive()
            val bytes = processor.prepareAvatar(sourceUri)
            currentCoroutineContext().ensureActive()
            if (!valid(ticket, connection)) throw CancellationException()
            var draft: UserImage? = null
            var applied = false
            try {
                draft = connection.api.uploadAvatar(bytes)
                currentCoroutineContext().ensureActive()
                if (!valid(ticket, connection)) throw CancellationException()
                val updated = connection.api.setAvatar(draft.id, slot.revision)
                applied = true
                ProfileUpdate(avatarUrl = updated.url, updateAvatar = true, avatarRevision = updated.revision)
            } finally {
                if (!applied && draft != null) withContext(NonCancellable) {
                    runCatching { connection.api.discardUserImage(draft.id) }
                }
            }
        }
    }

    override fun clearAccountAvatar() {
        mutateProfile { connection ->
            val slot = connection.api.imageSlot("avatar", "avatar")
            val updated = connection.api.setAvatar(null, slot.revision)
            ProfileUpdate(avatarUrl = updated.url, updateAvatar = true, avatarRevision = updated.revision)
        }
    }

    override fun removeQueueItem(index: Int) {
        if (current() == null || index !in player.state.value.queue.indices) return
        beginPlaybackCommand(); playJob?.cancel()
        player.removeQueueItem(index)
    }

    override fun removeQueueItemIfUnchanged(index: Int, expectedQueue: List<Song>): Boolean {
        if (current() == null || !player.removeQueueItemIfUnchanged(index, expectedQueue)) return false
        beginPlaybackCommand()
        playJob?.cancel()
        return true
    }

    override fun moveQueueItemIfUnchanged(fromIndex: Int, toIndex: Int, expectedQueue: List<Song>): Boolean {
        if (current() == null || !player.moveQueueItemIfUnchanged(fromIndex, toIndex, expectedQueue)) return false
        beginPlaybackCommand()
        playJob?.cancel()
        return true
    }

    override fun moveQueueItem(fromIndex: Int, toIndex: Int) {
        val indices = player.state.value.queue.indices
        if (current() == null || fromIndex !in indices || toIndex !in indices || fromIndex == toIndex) return
        beginPlaybackCommand(); playJob?.cancel()
        player.moveQueueItem(fromIndex, toIndex)
    }
    override fun toggleTranslation() = setTranslationEnabled(!translationEnabled)

    override fun setTranslationEnabled(enabled: Boolean) {
        if (current() == null) return
        try {
            translationPreferences?.write(enabled)
            translationRevision++
            translationEnabled = enabled
            mutable.value = mutable.value.copy(translationEnabled = enabled, translationNotice = null)
        } catch (_: Exception) {
            mutable.value = mutable.value.copy(translationNotice = ClientNotice.STORAGE_FAILED)
        }
    }
    override fun retryLyrics() = lyrics.retry()
    override fun requestLyricTranslation() = lyrics.requestTranslation()

    private val publishedLyricMutex = Mutex()

    private fun currentLyricConnection(song: Song): ActiveConnection {
        val connection = current() ?: throw ApiFailure(Failure.SESSION_EXPIRED)
        if (!online(connection)) throw ApiFailure(Failure.NETWORK)
        val playing = mutable.value.playback.current
        if (playing?.id != song.id || playing.recordingVersion != song.recordingVersion) throw ApiFailure(Failure.RETIRED)
        return connection
    }

    override suspend fun loadLyricTimeline(song: Song): LyricTimeline {
        val connection = currentLyricConnection(song)
        val preview = withContext(ioDispatcher) { connection.api.lyricTimeline(song.id) }
        if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        return preview
    }

    private suspend fun readCurrentLyricWorkspace(song: Song, connection: ActiveConnection): LyricWorkspace {
        val workspace = withContext(ioDispatcher) { connection.api.lyricWorkspace(song.id) }
        if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        if (song.recordingVersion != null && workspace.recordingVersion != song.recordingVersion) {
            throw ApiFailure(Failure.REQUEST, 409, "LYRIC_RESULT_CHANGED")
        }
        return workspace
    }

    override suspend fun refreshPublishedLyrics(song: Song): Boolean {
        val connection = currentLyricConnection(song)
        return publishedLyricMutex.withLock {
            if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
            val document = readCurrentLyricWorkspace(song, connection).document
            val offlineCopyUpdated = updateOfflineLyrics(connection, song, document)
            lyrics.showPublishedLyrics(connection, song, document)
            offlineCopyUpdated
        }
    }

    override suspend fun rescrapeLyrics(song: Song): Boolean =
        savePublishedLyrics(song, refreshCalibrationReference = false) { connection ->
            val workspace = readCurrentLyricWorkspace(song, connection)
            withContext(ioDispatcher) { connection.api.rescrapeLyrics(song.id, workspace) }
        }

    override suspend fun searchLyricCandidates(song: Song, query: LyricSearchQuery): LyricCandidateSession {
        val connection = currentLyricConnection(song)
        val ticket = identity
        val workspace = readCurrentLyricWorkspace(song, connection)
        if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
        val results = withContext(ioDispatcher) { connection.api.searchLyricCandidates(song.id, query) }
        if (!valid(ticket, connection) || currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        return LyricCandidateSession(song.id, query, workspace, results, ticket)
    }

    override suspend fun inspectLyricCandidates(
        song: Song,
        session: LyricCandidateSession,
        candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> {
        val connection = currentLyricConnection(song)
        candidates.forEach { requireLyricCandidateSession(song, session, it, connection) }
        val previews = withContext(ioDispatcher) { connection.api.inspectLyricCandidates(song.id, session.query, candidates) }
        if (currentLyricConnection(song) !== connection || !valid(session.ownerGeneration, connection)) {
            throw ApiFailure(Failure.RETIRED)
        }
        return previews
    }

    override suspend fun applyLyricCandidate(
        song: Song,
        session: LyricCandidateSession,
        candidate: LyricCandidate,
    ): Boolean = savePublishedLyrics(song, refreshCalibrationReference = false) { connection ->
        requireLyricCandidateSession(song, session, candidate, connection)
        withContext(ioDispatcher) { connection.api.applyLyricCandidate(song.id, session.workspace, session.query, candidate) }
    }

    private fun requireLyricCandidateSession(
        song: Song,
        session: LyricCandidateSession,
        candidate: LyricCandidate,
        connection: ActiveConnection,
    ) {
        if (!valid(session.ownerGeneration, connection) || session.songId != song.id ||
            (song.recordingVersion != null && session.workspace.recordingVersion != song.recordingVersion) ||
            candidate !in session.results.candidates
        ) throw ApiFailure(Failure.RETIRED)
    }

    override suspend fun saveLyricTimeline(song: Song, deltaMs: Int, etag: String): LyricTimelineSave {
        return LyricTimelineSave(savePublishedLyrics(song, refreshCalibrationReference = true) { connection ->
            withContext(ioDispatcher) { connection.api.saveLyricTimeline(song.id, deltaMs, etag) }.document
        })
    }

    private suspend fun savePublishedLyrics(
        song: Song,
        refreshCalibrationReference: Boolean,
        save: suspend (ActiveConnection) -> LyricDocument,
    ): Boolean {
        val connection = currentLyricConnection(song)
        val ticket = identity
        // A confirmed write must refresh its offline copy even if the player advances.
        val pending = viewModelScope.async {
            try {
                publishedLyricMutex.withLock {
                    if (!valid(ticket, connection) || currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
                    val document = save(connection)
                    if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
                    val offlineCopyUpdated = updateOfflineLyrics(connection, song, document)
                    if (refreshCalibrationReference) lyrics.refreshAfterCalibration(connection, song, document)
                    else lyrics.showPublishedLyrics(connection, song, document)
                    Result.success(offlineCopyUpdated)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
        return pending.await().getOrThrow()
    }

    private suspend fun updateOfflineLyrics(connection: ActiveConnection, song: Song, document: LyricDocument): Boolean =
        try {
            offlineMedia?.lyricRequests?.invalidateCalibratedSong(connection, song.id)
            offlineMedia?.saveCalibratedLyrics(connection, song, document)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

    private data class PendingDownload(val id: Long, val owner: ActiveConnection, val songs: List<Song>)

    override fun requestDownload(target: DownloadTarget) {
        val media = offlineMedia ?: return
        val owner = current() ?: return
        val id = ++downloadRequestId
        val ticket = identity
        val snapshot = mutable.value
        val connected = online(owner)
        downloadRequestJob?.cancel()
        downloadIntent = null
        mutable.value = snapshot.copy(downloadPrompt = DownloadPrompt(id, target), offlineNotice = null)
        downloadRequestJob = viewModelScope.launch {
            try {
                val songs = withContext(ioDispatcher) { resolveDownloadTarget(target, owner, snapshot, connected) }
                if (!valid(ticket, owner) || mutable.value.downloadPrompt?.id != id) return@launch
                val preview = media.previewDownload(songs, owner)
                if (!valid(ticket, owner) || mutable.value.downloadPrompt?.id != id) return@launch
                downloadIntent = PendingDownload(id, owner, preview.songs)
                mutable.value = mutable.value.copy(downloadPrompt = DownloadPrompt(id, target, preview.estimate))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (valid(ticket, owner) && mutable.value.downloadPrompt?.id == id) {
                    mutable.value = mutable.value.copy(downloadPrompt = DownloadPrompt(id, target, failed = true))
                }
            }
        }
    }

    override fun confirmDownload(requestId: Long, allowMobileOnce: Boolean) {
        val pending = downloadIntent?.takeIf { it.id == requestId && it.owner === current() } ?: return
        val estimate = mutable.value.downloadPrompt?.takeIf { it.id == requestId }?.estimate ?: return
        if (!estimate.hasEnoughSpace) return
        dismissDownload(requestId)
        offlineAction { enqueueDownloads(pending.songs, allowMobileOnce, pending.owner) }
    }

    override fun dismissDownload(requestId: Long) {
        if (mutable.value.downloadPrompt?.id != requestId) return
        downloadRequestJob?.cancel()
        downloadIntent = null
        mutable.value = mutable.value.copy(downloadPrompt = null)
    }

    override fun pauseDownload(songId: String) = ownedOfflineAction { owner -> pauseDownload(songId, owner) }
    override fun retryDownload(songId: String, allowMobileOnce: Boolean) = ownedOfflineAction { owner -> retryDownload(songId, allowMobileOnce, owner) }
    override fun cancelDownload(songId: String) = ownedOfflineAction { owner -> cancelDownload(songId, owner) }
    override fun deleteDownload(songId: String) = ownedOfflineAction { owner -> deleteDownload(songId, owner) }
    override fun retryOfflineLyrics() = ownedOfflineAction { owner -> retryLyricsQueue(owner) }
    override fun setAudioCachePolicy(enabled: Boolean, limitBytes: Long) = offlineAction { setCachePolicy(enabled, limitBytes) }
    override fun clearAudioCache() = ownedOfflineAction { owner -> clearCache(owner) }
    override fun clearRetainedDownloads(storageKey: String) = offlineAction {
        if (!clearRetainedDownloads(storageKey)) throw ApiFailure(Failure.STORAGE)
    }

    private fun ownedOfflineAction(action: suspend OfflineMediaRepository.(ActiveConnection) -> Unit) {
        val owner = current() ?: return
        offlineAction { action(owner) }
    }

    private fun offlineAction(action: suspend OfflineMediaRepository.() -> Unit) {
        val media = offlineMedia ?: return
        val ticket = identity
        mutable.value = mutable.value.copy(offlineNotice = null)
        viewModelScope.launch {
            if (ticket != identity) return@launch
            try { media.action() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                if (ticket == identity) mutable.value = mutable.value.copy(offlineNotice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    override fun setAudioSettings(settings: AudioPlaybackSettings) {
        mutable.value = mutable.value.copy(audioSettingsNotice = null)
        viewModelScope.launch {
            try { withContext(ioDispatcher) { player.setAudioSettings(settings) } }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                mutable.value = mutable.value.copy(audioSettingsNotice = ClientNotice.STORAGE_FAILED)
            }
        }
    }

    override fun exportCrashLogs() {
        mutable.value = mutable.value.copy(crashLogNotice = null)
        viewModelScope.launch {
            val shared = try { shareCrashLogs() }
            catch (error: Exception) {
                if (error is CancellationException) throw error
                false
            }
            if (!shared) mutable.value = mutable.value.copy(crashLogNotice = ClientNotice.STORAGE_FAILED,
                crashLogAvailable = hasCrashLogs())
        }
    }
    override fun togglePlay() {
        if (!allowLocalPlayback()) return
        if (startupPreviewPlayback != null && player.state.value.current == null && mutable.value.queueRestoring) {
            playOnRestoreComplete = true
            return
        }
        player.togglePlay()
    }
    override fun next() { beginPlaybackCommand(); playJob?.cancel(); player.next() }
    override fun previous() { beginPlaybackCommand(); playJob?.cancel(); player.previous() }
    override fun seekTo(positionMs: Long) = player.seekTo(positionMs)
    override fun toggleShuffle() = player.toggleShuffle()
    override fun cycleRepeat() = player.cycleRepeat()
    override fun setPlaybackMode(shuffle: Boolean, repeatMode: Int, currentShuffle: Boolean, currentRepeatMode: Int) =
        player.setPlaybackMode(shuffle, repeatMode)
    override fun selectQueueItem(index: Int) {
        if (!allowLocalPlayback()) return
        beginPlaybackCommand()
        playJob?.cancel()
        player.select(index)
    }
    override fun retryPlayback() {
        if (allowLocalPlayback()) player.retry()
    }
    fun saveNavigationState() { current()?.let { navigation.save(it, mutable.value) } }

    fun setUiVisible(visible: Boolean) {
        player.setUiVisible(visible)
        offlineMedia?.setUiVisible(visible)
        if (visible) checkAccountSync()
        else {
            checkpointDebounceJob?.cancel()
            checkpointDebounceJob = null
            syncPlaybackCheckpointInternal()
        }
    }

    private fun localCheckpointDeviceId(): String = checkpointStore?.deviceId() ?: fallbackCheckpointDeviceId
    private fun localCheckpointDeviceLabel(): String = checkpointStore?.deviceLabel() ?: defaultAndroidDeviceLabel()

    private fun scheduleDebouncedCheckpointSync() {
        val connection = current() ?: return
        if (!mutable.value.playbackReady || !online(connection)) return
        val ticket = identity
        checkpointDebounceJob?.cancel()
        checkpointDebounceJob = viewModelScope.launch {
            delay(CHECKPOINT_SYNC_DEBOUNCE_MS)
            if (!valid(ticket, connection)) return@launch
            syncPlaybackCheckpointInternal()
        }
    }

    private fun observeRemoteCheckpoint(
        connection: ActiveConnection,
        summary: PlaybackCheckpointSummary?,
        allowAutoSync: Boolean,
    ) {
        initialCheckpointSyncCompleted = true
        if (!allowAutoSync) return
        if (!mutable.value.playbackReady || !allowLocalPlayback()) return
        if (mutable.value.playback.playing) return
        if (summary == null || summary.deviceId.isBlank() || summary.deviceId == localCheckpointDeviceId()) return
        val accountIdentity = HistoryIdentity(connection.network.address.origin, connection.auth.account.id)
        val lastApplied = checkpointStore?.readAppliedRevision(accountIdentity) ?: 0L
        if (summary.revision <= lastApplied) return
        autoSyncRemoteCheckpoint(connection, accountIdentity)
    }

    private fun syncPlaybackCheckpointInternal() {
        val connection = current() ?: return
        if (!mutable.value.playbackReady || !online(connection)) return
        val snapshot = mutable.value.playback
        val payload = buildPlaybackCheckpointPayload(snapshot, localCheckpointDeviceId(), localCheckpointDeviceLabel())
            ?: return
        val fingerprint = checkpointSyncFingerprint(payload)
        if (fingerprint == lastSyncedCheckpointKey) return
        if (checkpointSyncJob?.isActive == true) return
        val ticket = identity
        checkpointSyncJob = viewModelScope.launch {
            try {
                withContext(ioDispatcher) { connection.api.savePlaybackCheckpoint(payload) }
                if (!valid(ticket, connection)) return@launch
                lastSyncedCheckpointKey = fingerprint
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Silent best-effort checkpoint write.
            }
        }
    }

    private fun autoSyncRemoteCheckpoint(
        connection: ActiveConnection,
        accountIdentity: HistoryIdentity,
    ) {
        if (!online(connection)) return
        val ticket = identity
        val revision = playRevision
        checkpointResumeJob?.cancel()
        checkpointResumeJob = viewModelScope.launch {
            try {
                val detail = withContext(ioDispatcher) { connection.api.getPlaybackCheckpoint() }
                if (!valid(ticket, connection) || revision != playRevision ||
                    mutable.value.playback.playing || !allowLocalPlayback()
                ) return@launch
                if (detail == null || detail.summary.deviceId.isBlank() ||
                    detail.summary.deviceId == localCheckpointDeviceId()
                ) return@launch
                val lastAppliedNow = checkpointStore?.readAppliedRevision(accountIdentity) ?: 0L
                if (detail.summary.revision <= lastAppliedNow) return@launch
                val currentPlayback = mutable.value.playback
                val plan = resolveCheckpointResumePlan(
                    detail = detail,
                    localCurrentTrackId = currentPlayback.current?.id,
                    localPositionMs = currentPlayback.positionMs,
                ) ?: return@launch
                connectPlayer(connection)
                if (!valid(ticket, connection) || revision != playRevision ||
                    mutable.value.playback.playing || !allowLocalPlayback()
                ) return@launch
                queueRestoreRevision++
                queueRestoreJob?.cancel()
                startupPreviewPlayback = null
                playOnRestoreComplete = false
                captureQueueSnapshotBeforeReplacement(plan.songs)
                val sourceLabel = sanitizeCheckpointDeviceText(detail.summary.deviceLabel, 120)
                activeQueueOriginType = "checkpoint"
                activeQueueOriginLabel = sourceLabel
                val restoredFingerprint = buildPlaybackCheckpointPayload(
                    PlaybackSnapshot(
                        current = plan.songs[plan.targetIndex],
                        queue = plan.songs,
                        currentIndex = plan.targetIndex,
                        positionMs = plan.positionMs,
                        playing = false,
                    ),
                    localCheckpointDeviceId(),
                    localCheckpointDeviceLabel(),
                )?.let(::checkpointSyncFingerprint)
                val alreadyAtRestoredFingerprint = lastObservedCheckpointFingerprint == restoredFingerprint
                lastSyncedCheckpointKey = restoredFingerprint
                lastObservedCheckpointFingerprint = restoredFingerprint
                syncedQueueFingerprint = restoredFingerprint
                pendingRestoredFingerprint = if (alreadyAtRestoredFingerprint) null else restoredFingerprint
                player.restoreQueue(plan.songs, plan.targetIndex, plan.positionMs, shuffle = false, repeatMode = 0)
                checkpointStore?.writeAppliedRevision(accountIdentity, detail.summary.revision)
                mutable.value = mutable.value.copy(
                    queueRestoring = false,
                    syncedQueueSourceLabel = sourceLabel,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Silent auto-sync: never surface startup/refresh errors to the user.
            }
        }
    }
    override fun onCleared() {
        appUpdateJob?.cancel()
        checkpointDebounceJob?.cancel()
        checkpointSyncJob?.cancel()
        checkpointResumeJob?.cancel()
        if (ownsLyricsCoordinator) lyrics.clear()
        player.release()
    }

    private companion object {
        const val KEY_GOOGLE_ORIGIN = "ft.pending_google_origin"
        const val KEY_GOOGLE_VERIFIER = "ft.pending_google_verifier"
        const val KEY_GOOGLE_STARTED_AT = "ft.pending_google_started_at"
        const val PENDING_GOOGLE_TTL_MS = 15 * 60 * 1000L
        const val HOME_CATALOG_SLICE = "home"
        const val ARTIST_LINKS_SLICE = "artist-links"
        const val ACCOUNT_SYNC_INTERVAL_MS = 5 * 60_000L
        val languages = setOf("all", "zh", "en", "ja", "ko", "instrumental", "other")
    }
}

private fun limitNotice(code: String?): ClientNotice? = when (code) {
    "PLAYLIST_LIMIT_REACHED" -> ClientNotice.PLAYLIST_LIMIT
    "PLAYLIST_SONG_LIMIT_REACHED" -> ClientNotice.PLAYLIST_SONG_LIMIT
    "EXTERNAL_TRACK_BATCH_LIMIT" -> ClientNotice.EXTERNAL_TRACK_BATCH_LIMIT
    "image_upload_limit" -> ClientNotice.IMAGE_UPLOAD_LIMIT
    "image_too_large" -> ClientNotice.IMAGE_TOO_LARGE
    else -> null
}

private fun notice(error: Exception): ClientNotice {
    LibraryRefresh.fail(error)
    limitNotice((error as? ApiFailure)?.code)?.let { return it }
    return when ((error as? ApiFailure)?.failure) {
        Failure.INVALID_URL -> ClientNotice.INVALID_URL
        Failure.NOT_READY -> ClientNotice.NOT_READY
        Failure.NETWORK -> ClientNotice.NETWORK
        Failure.INVALID_LOGIN -> ClientNotice.INVALID_LOGIN
        Failure.SESSION_EXPIRED, Failure.RETIRED -> ClientNotice.SESSION_EXPIRED
        Failure.RATE_LIMITED -> ClientNotice.RATE_LIMITED
        Failure.INVALID_RESPONSE -> ClientNotice.INVALID_RESPONSE
        Failure.STORAGE -> ClientNotice.STORAGE_FAILED
        Failure.FORBIDDEN -> ClientNotice.FORBIDDEN
        Failure.GOOGLE_UNAVAILABLE -> ClientNotice.GOOGLE_UNAVAILABLE
        Failure.GOOGLE_FAILED -> ClientNotice.GOOGLE_FAILED
        else -> ClientNotice.REQUEST_FAILED
    }
}
