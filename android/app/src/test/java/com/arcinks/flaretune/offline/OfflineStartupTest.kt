package com.arcinks.flaretune.offline

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.ClientViewModel
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import com.arcinks.flaretune.ui.PlaybackSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OfflineStartupTest {
    @Test fun libraryStartsFromLastIdentityAndPlaysOnlyCompleteMembersWithoutPostingFavorites() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val identity = HistoryIdentity("https://music.example", "listener")
        val api = NoRemoteCalls()
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val previous = Song("present", "Present", audioUrl = "", audioVersion = "\"v1\"", audioSizeBytes = 4)
        val missing = Song("missing", "Missing", audioUrl = "", audioVersion = "\"v1\"", audioSizeBytes = 4)
        val playlist = PlaylistSummary("p", "My Playlist", "regular")
        val order = PlaylistDetail(playlist, listOf(PlaylistSong(missing, 1), PlaylistSong(previous, 2)))
        val key = requireNotNull(OfflineMediaRepository.mediaKey(previous))
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(identity)))
        assertTrue(store.downloads.mkdirs())
        store.complete(key).writeBytes(byteArrayOf(1, 2, 3, 4))
        store.write(OfflineIndex(downloads = mapOf(previous.id to DownloadRecord(previous,
            OfflineDownloadStatus.COMPLETE, completedBytes = 4, lyricsStatus = OfflineLyricsStatus.COMPLETE)), playlists = listOf(order)))
        val connections = OfflineConnections(connection)
        val player = OfflinePlayer(repo)
        val model = ClientViewModel(connections, player, offlineMedia = repo)
        try {
            val ready = withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.playlists.isNotEmpty() } }
            assertEquals(ClientScreen.LIBRARY, ready.screen)
            assertFalse(ready.offline.connected)
            assertEquals(listOf("present"), ready.offline.playableSongs.map { it.id })
            assertFalse(ready.playback.playing)
            model.openPlaylist(playlist)
            assertEquals(listOf("missing", "present"), model.state.value.selectedPlaylistEntries.map { it.song.id })
            assertFalse(model.state.value.selectedPlaylistEntries.first().canPlay)
            model.toggleFavorite(previous)
            assertEquals(PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK, model.state.value.playbackFeedback?.kind)
            val original = PlaybackSnapshot(current = ready.offline.playableSongs.single(), queue = ready.offline.playableSongs,
                currentIndex = 0, positionMs = 1931, playing = true)
            player.state.value = original
            model.playSong(model.state.value.playlistSongs.first())
            withTimeout(6_000) { model.state.first { it.playbackFeedback?.kind == PlaybackFeedbackKind.NETWORK_REQUIRED } }
            assertEquals(original, player.state.value)
            model.playSongs(model.state.value.playlistSongs, 1, false)
            val played = withTimeout(6_000) { player.state.first { it.playing && it.positionMs == 0L } }
            assertEquals(key, played.queue.single().audioUrl)
            assertEquals(0, api.requests)
        } finally {
            repo.detach()
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun verificationDuringQueueRestoreDoesNotReportAConnectionFailureForRetainedTracks() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val identity = HistoryIdentity("https://music.example", "restore-listener")
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), NoRemoteCalls(),
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val connections = object : Connections by OfflineConnections(connection) {
            override suspend fun restore(): ActiveConnection = connection
        }
        val video = QueueEntry("yt:abcdefghijk", "Video", durationSeconds = 120.0)
        val saved = SavedPlaybackQueue(listOf(QueueEntry("local", "Local"), video), 1, 12_345L, true, 2)
        val disk = InMemoryPlaybackQueueStore().apply { write(identity, saved) }
        val queueRestoreReachedPlayer = CompletableDeferred<Unit>()
        val finishQueueRestore = CompletableDeferred<Unit>()
        val player = OfflinePlayer {
            queueRestoreReachedPlayer.complete(Unit)
            finishQueueRestore.await()
        }
        val queue = PlaybackQueueRepository(disk, backgroundScope, dispatcher)
        val model = ClientViewModel(connections, player, dispatcher, queueRepository = queue)
        try {
            runCurrent()
            assertTrue(queueRestoreReachedPlayer.isCompleted)
            assertFalse(model.state.value.offline.connected)
            connection.network.setOnlineVerified(true)
            finishQueueRestore.complete(Unit)
            runCurrent()
            val restored = model.state.value
            assertFalse(restored.queueRestoring)
            assertNull(restored.queueNotice)
            assertEquals(video.id, restored.playback.current?.id)
            assertEquals(saved.entries.map { it.id }, restored.playback.queue.map { it.id })
            assertEquals(saved.positionMs, restored.playback.positionMs)
            assertFalse(restored.playback.playing)
            assertTrue(restored.queueNeedsNetwork)
            assertFalse(restored.copy(offline = restored.offline.copy(connected = true)).queueNeedsNetwork)
        } finally {
            model.viewModelScope.cancel()
            connection.network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun verificationUpdatesConnectivityWhenTheOfflineCatalogHasNotChanged() = runBlocking<Unit> {
        val repo = connectedRepository()
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), NoRemoteCalls(),
            AuthSession(Account("verify-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        try {
            val started = withTimeout(6_000) { model.state.first { it.screen == ClientScreen.LIBRARY && it.playbackReady } }
            assertFalse(started.offline.connected)

            connection.network.setOnlineVerified(true)
            val online = withTimeout(6_000) { model.state.first { it.offline.connected } }
            assertEquals(started.offline.playlists, online.offline.playlists)

            connection.network.setOnlineVerified(false)
            withTimeout(6_000) { model.state.first { !it.offline.connected } }
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun deletingDuringARefreshEvictsEveryViewAndSchedulesOneFreshRead() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val firstRead = CompletableDeferred<Unit>()
        val remoteDetail = CompletableDeferred<Unit>()
        val followUp = CompletableDeferred<Unit>()
        val resumeRead = CountDownLatch(1)
        val resumeDetail = CountDownLatch(1)
        val calls = AtomicInteger()
        val playlist = PlaylistSummary("remove-me", "Remove Me", "regular", revision = 3)
        val itemRef = LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, playlist.id)
        val library = PersonalLibrary(3, listOf(LibraryItem(itemRef, playlist.name, null, null, null)))
        val detail = PlaylistDetail(playlist, emptyList())
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists(): List<PlaylistSummary> = when (calls.incrementAndGet()) {
                1 -> {
                    firstRead.complete(Unit)
                    check(resumeRead.await(10, TimeUnit.SECONDS))
                    listOf(playlist)
                }
                else -> { followUp.complete(Unit); emptyList() }
            }
            override fun playlist(id: String): PlaylistDetail {
                remoteDetail.complete(Unit)
                check(resumeDetail.await(10, TimeUnit.SECONDS))
                return detail
            }
            override fun playlistShelf() = PlaylistShelf(4)
            override fun personalLibrary() = PersonalLibrary(4, emptyList())
            override fun deletePlaylist(id: String, expectedRevision: Long) = PlaylistDeleteResult("applied", id, PlaylistShelf(4))
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), api,
            AuthSession(Account("delete-cache-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        repo.attach(connection)
        repo.updateBrowsing(connection) { it.copy(playlists = listOf(playlist), personalLibrary = library) }
        repo.savePlaylist(detail, connection)
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.screen == ClientScreen.LIBRARY && it.playbackReady } }
            withContext(dispatcher) { model.navigate(MainDestination.SEARCH); model.search("remove") }
            assertEquals(listOf(playlist), model.state.value.searchPlaylists)
            connection.network.setOnlineVerified(true)
            withTimeout(6_000) { firstRead.await() }
            withContext(dispatcher) { model.openPlaylist(playlist) }
            withTimeout(6_000) { remoteDetail.await() }
            withContext(dispatcher) { model.deletePlaylist(playlist) }
            val deleted = withTimeout(6_000) { model.state.first { it.libraryMutationVersion == 1L } }
            assertNull(deleted.selectedPlaylist)
            assertTrue(deleted.playlists.isEmpty())
            assertTrue(deleted.searchPlaylists.isEmpty())
            assertTrue(requireNotNull(deleted.personalLibrary).items.isEmpty())
            resumeRead.countDown()
            resumeDetail.countDown()
            withTimeout(6_000) { followUp.await() }
            withContext(dispatcher) { model.openPlaylist(playlist) }
            assertNull(model.state.value.selectedPlaylist)
            assertEquals(2, calls.get())
            val saved = repo.readBrowsing(connection)
            assertFalse(saved.playlistDetails.any { it.playlist.id == playlist.id })
            assertFalse(saved.playlists.orEmpty().any { it.id == playlist.id })
        } finally {
            resumeRead.countDown()
            resumeDetail.countDown()
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun accountRetiredWhileEnteringLeavesTheBusyScreenAndHidesPreviousAccountData() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val origin = "https://music.example"
        fun account(id: String) = ActiveConnection(SessionNetwork(InstanceAddress.parse(origin)), NoRemoteCalls(),
            AuthSession(Account(id, id, id), "", false)).also { it.network.setOnlineVerified(false) }
        val first = account("first-account")
        val target = account("retired-target")
        val targetSummary = SavedAccountSummary(SavedAccount.key(origin, target.auth.account.id), origin,
            target.auth.account.id, target.auth.account.username, target.auth.account.displayName)
        val events = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 1)
        val connections = object : Connections by OfflineConnections(first) {
            override var current: ActiveConnection? = first
            override val invalidations = events
            override val selectedAccountKey get() = targetSummary.accountKey
            override val savedAccounts: List<SavedAccountSummary> get() {
                if (current === target) {
                    current = null
                    target.network.retire()
                    events.tryEmit(ClientNotice.SESSION_EXPIRED)
                }
                return listOf(targetSummary.copy(needsReauth = !target.network.isActive))
            }
            override suspend fun switchAccount(accountKey: String): ActiveConnection {
                first.network.retire()
                current = target
                return target
            }
        }
        repo.attach(first)
        repo.updateBrowsing(first) { it.copy(playlists = listOf(PlaylistSummary("private", "Private", "regular"))) }
        val model = ClientViewModel(connections, OfflinePlayer(), offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.screen == ClientScreen.LIBRARY && it.playbackReady } }
            assertEquals("Private", model.state.value.playlists.single().name)
            model.switchAccount(targetSummary.accountKey)
            val login = withTimeout(6_000) { model.state.first { it.screen == ClientScreen.CONNECT && !it.busy } }
            assertEquals(ClientNotice.SESSION_EXPIRED, login.notice)
            assertEquals(target.auth.account.username, login.username)
            assertTrue(login.playlists.isEmpty() && login.offline.playlists.isEmpty())
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            first.network.retire()
            target.network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun aCompleteRemoteRemovalWinsOverAnOpenDetailAndAnIncompleteMixedLibraryRead() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val summaryRead = CompletableDeferred<Unit>()
        val detailRead = CompletableDeferred<Unit>()
        val finishSummaries = CountDownLatch(1)
        val finishDetail = CountDownLatch(1)
        val detailCalls = AtomicInteger()
        val playlist = PlaylistSummary("removed-remotely", "Vanishing Playlist", "regular", revision = 3)
        val itemRef = LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, playlist.id)
        val library = PersonalLibrary(3, listOf(LibraryItem(itemRef, playlist.name, null, null, null)))
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists(): List<PlaylistSummary> {
                summaryRead.complete(Unit)
                check(finishSummaries.await(10, TimeUnit.SECONDS))
                return emptyList()
            }
            override fun playlist(id: String): PlaylistDetail {
                detailCalls.incrementAndGet()
                detailRead.complete(Unit)
                check(finishDetail.await(10, TimeUnit.SECONDS))
                return PlaylistDetail(playlist, emptyList())
            }
            override fun playlistShelf(): PlaylistShelf = throw ApiFailure(Failure.NETWORK)
            override fun personalLibrary(): PersonalLibrary = throw ApiFailure(Failure.NETWORK)
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), api,
            AuthSession(Account("remote-delete-cache-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        repo.attach(connection)
        repo.updateBrowsing(connection) { it.copy(playlists = listOf(playlist), personalLibrary = library) }
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        val detailJob = ClientViewModel::class.java.getDeclaredField("browseDetailJob").apply { isAccessible = true }
        try {
            withTimeout(6_000) { model.state.first { it.screen == ClientScreen.LIBRARY && it.playbackReady } }
            connection.network.setOnlineVerified(true)
            withTimeout(6_000) { summaryRead.await() }
            val original = withContext(dispatcher) {
                model.navigate(MainDestination.SEARCH)
                model.search("vanishing")
                model.openPlaylist(playlist)
                detailJob.get(model) as Job
            }
            withTimeout(6_000) { detailRead.await() }
            assertNull(model.state.value.selectedPlaylist)
            assertEquals(listOf(playlist), model.state.value.searchPlaylists)
            finishSummaries.countDown()
            val removed = withTimeout(6_000) { model.state.first { it.playlists.isEmpty() && it.searchPlaylists.isEmpty() } }
            assertTrue(requireNotNull(removed.personalLibrary).items.isEmpty())
            finishDetail.countDown()
            withTimeout(6_000) { original.join() }
            assertNull(model.state.value.selectedPlaylist)
            assertEquals(1, detailCalls.get())
            val second = withContext(dispatcher) {
                model.openPlaylist(playlist)
                detailJob.get(model) as? Job
            }
            withTimeout(6_000) { second?.join() }
            assertNull(model.state.value.selectedPlaylist)
            assertEquals(1, detailCalls.get())
            assertTrue(repo.readBrowsing(connection).deletedPlaylistIds.contains(playlist.id))
        } finally {
            finishSummaries.countDown()
            finishDetail.countDown()
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    private suspend fun connectedRepository(): OfflineMediaRepository {
        val context = RuntimeEnvironment.getApplication()
        val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val radio = shadowOf(connectivity)
        @Suppress("DEPRECATION")
        radio.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE, 0, true, NetworkInfo.State.CONNECTED))
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        radio.setNetworkCapabilities(requireNotNull(connectivity.activeNetwork), capabilities)
        return OfflineMediaRepository(context).also { repo ->
            withTimeout(6_000) { repo.state.first { it.connected } }
        }
    }

    @Test fun coldOfflineSearchUsesCurrentWordsAndCachedDetailsInTheOrdinaryScreen() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = NoRemoteCalls()
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), api,
            AuthSession(Account("browse-cache-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val song = Song("one", "Night Flight", artist = "Night Orchestra", audioUrl = "https://music.example/media/one")
        val album = Album("night-album", "Night Walk", song.artist)
        val artist = Artist(song.artist)
        val playlist = PlaylistSummary("commute", "Night Commute", "regular")
        repo.attach(connection)
        repo.updateBrowsing(connection) {
            it.copy(playlists = listOf(playlist), homeLibrarySongs = listOf(song), discoverySongs = listOf(song),
                continueListeningSongs = listOf(song), albumDetails = mapOf(album.id to AlbumDetail(album, listOf(song))),
                artistDetails = mapOf(artist.libraryRef().key to ArtistDetail(artist, listOf(song), 1, false)))
        }
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        try {
            val cold = withTimeout(6_000) { model.state.first { it.screen == ClientScreen.LIBRARY && it.playbackReady } }
            assertEquals(listOf(song.id), cold.homeLibrarySongs.map { it.id })
            assertEquals(listOf(song.id), cold.discoverySongs.map { it.id })
            assertEquals(listOf(song.id), cold.continueListeningSongs.map { it.id })
            model.navigate(MainDestination.SEARCH)
            model.search(" Night ")
            val results = model.state.value
            assertEquals(listOf(song.id), results.songs.map { it.id })
            assertEquals(listOf(artist), results.artists)
            assertEquals(listOf(album), results.searchAlbums)
            assertEquals(listOf(playlist), results.searchPlaylists)
            assertTrue(results.songs.all { it.audioUrl.isEmpty() })
            model.openPlaylist(playlist)
            assertNull(model.state.value.selectedPlaylist)
            assertEquals(PlaybackFeedbackKind.NETWORK_REQUIRED, model.state.value.playbackFeedback?.kind)
            assertEquals(MainDestination.SEARCH, model.state.value.destination)
            model.openAlbum(album)
            assertEquals(listOf(song.id), model.state.value.albumSongs.map { it.id })
            model.closeAlbum()
            model.openArtist(artist)
            assertEquals(listOf(song.id), model.state.value.artistSongs.map { it.id })
            model.closeArtist()
            model.search("different title")
            val empty = model.state.value
            assertTrue(empty.songs.isEmpty() && empty.artists.isEmpty() && empty.searchAlbums.isEmpty() && empty.searchPlaylists.isEmpty())
            assertNull(empty.notice)
            assertEquals(0, api.requests)
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
        }
    }

    private class OfflineConnections(override val current: ActiveConnection) : Connections {
        override val lastOrigin = current.network.address.origin
        override val invalidations = MutableSharedFlow<ClientNotice>()
        override suspend fun restore(): ActiveConnection? = error("Unexpected online startup restore")
        override suspend fun restoreLocal(): ActiveConnection = current
        override suspend fun login(address: String, username: String, password: String): ActiveConnection = error("Unexpected login")
        override suspend fun changePassword(current: String, replacement: String) = Unit
        override suspend fun logout() = Unit
    }

    private class NoRemoteCalls : AccountApi {
        var requests = 0
        private fun attempted(): Nothing { requests++; error("Unexpected online request") }
        override fun songs(query: String, offset: Int): SongPage = attempted()
        override fun favorites(): List<Song> = attempted()
        override fun playlists(): List<PlaylistSummary> = attempted()
        override fun song(id: String): Song = attempted()
        override fun lyrics(songId: String, resultRef: String?): LyricDocument = throw ApiFailure(Failure.NETWORK)
        override fun changePassword(current: String, replacement: String) = attempted()
        override fun logout() = attempted()
    }

    private class OfflinePlayer(
        private val offline: OfflineMediaRepository? = null,
        private val beforeQueueRestore: suspend () -> Unit = {},
    ) : PlaybackGateway {
        override val state = MutableStateFlow(PlaybackSnapshot())
        override val imageLoader: ImageLoader? = null
        private var connectCount = 0
        override suspend fun connect(connection: ActiveConnection) {
            offline?.attach(connection)
            if (++connectCount == 2) beforeQueueRestore()
        }
        override fun play(songs: List<Song>, index: Int) {
            state.value = state.value.copy(current = songs[index], queue = songs, currentIndex = index, positionMs = 0, playing = true)
        }
        override fun restoreQueue(songs: List<Song>, currentIndex: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) {
            state.value = PlaybackSnapshot(current = songs[currentIndex], queue = songs, currentIndex = currentIndex,
                positionMs = positionMs, shuffle = shuffle, repeatMode = repeatMode)
        }
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun togglePlay() = Unit
        override fun toggleShuffle() = Unit
        override fun cycleRepeat() = Unit
        override fun select(index: Int) = Unit
        override fun retry() = Unit
        override fun stopAndClear() { state.value = PlaybackSnapshot() }
        override fun release() = Unit
    }
}
