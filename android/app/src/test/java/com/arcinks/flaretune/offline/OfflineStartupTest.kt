package com.arcinks.flaretune.offline

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.ClientViewModel
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import com.arcinks.flaretune.ui.PlaybackSnapshot
import com.arcinks.flaretune.ui.PlaylistSongSortMode
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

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
        val previous = Song("present", "Present", audioUrl = "", recordingVersion = "\"v1\"", audioSizeBytes = 4,
            capabilities = TrackCapabilities(offline = true, cacheable = true))
        val missing = Song("missing", "Missing", audioUrl = "", recordingVersion = "\"v1\"", audioSizeBytes = 4,
            capabilities = TrackCapabilities(offline = true, cacheable = true))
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

    @Test fun connectedStartupRestoresPausedQueueWhenOnlySongResolutionReturnsGatewayFailure() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        try {
            for (status in listOf(502, 503, 504)) {
                val identity = HistoryIdentity("https://music.example", "queue-gateway-$status")
                val available = Song("local", "Local", audioUrl = "", recordingVersion = "\"v1\"", durationSeconds = 96.0,
                    capabilities = TrackCapabilities(offline = true, cacheable = true))
                val video = QueueEntry("yt:abcdefghijk", "Video", durationSeconds = 120.0)
                val saved = SavedPlaybackQueue(listOf(video, QueueEntry("local", "Local", durationSeconds = 96.0)), 1, 12_345L, true, 2)
                val disk = InMemoryPlaybackQueueStore().apply { write(identity, saved) }
                val store = mediaStore(identity)
                val key = requireNotNull(OfflineMediaRepository.mediaKey(available))
                assertTrue(store.downloads.mkdirs())
                store.complete(key).writeBytes(byteArrayOf(1, 2, 3, 4))
                store.write(OfflineIndex(downloads = mapOf(available.id to DownloadRecord(available,
                    OfflineDownloadStatus.COMPLETE, completedBytes = 4))))
                val resolutionAttempts = AtomicInteger()
                val api = object : AccountApi by NoRemoteCalls() {
                    override fun resolveSongs(ids: List<String>): List<Song> {
                        resolutionAttempts.incrementAndGet()
                        throw ApiFailure(Failure.REQUEST, status, "service_unavailable")
                    }
                }
                val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
                    AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
                assertTrue(connection.network.onlineVerified.value)
                val player = OfflinePlayer()
                val queueScope = CoroutineScope(Job() + dispatcher)
                val model = ClientViewModel(OfflineConnections(connection), player, queueRepository =
                    PlaybackQueueRepository(disk, queueScope, dispatcher), offlineMedia = repo)
                try {
                    val ready = withTimeout(6_000) {
                        model.state.first { it.playbackReady && !it.queueRestoring && resolutionAttempts.get() > 0 }
                    }
                    assertTrue(ready.offline.connected)
                    assertEquals(1, resolutionAttempts.get())
                    assertEquals(saved.entries.map { it.id }, ready.playback.queue.map { it.id })
                    assertTrue(ready.playback.queue.first().audioUrl.startsWith("flaretune://pending/"))
                    assertEquals(key, ready.playback.current?.audioUrl)
                    assertEquals(saved.currentIndex, ready.playback.currentIndex)
                    assertEquals(saved.positionMs, ready.playback.positionMs)
                    assertEquals(saved.shuffle, ready.playback.shuffle)
                    assertEquals(saved.repeatMode, ready.playback.repeatMode)
                    assertFalse(ready.playback.playing)
                    assertNull(ready.queueNotice)
                } finally {
                    model.viewModelScope.cancel()
                    queueScope.cancel()
                    repo.detach()
                    connection.network.retire()
                }
            }
        } finally {
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun openPlaylistUsesVerifiedRecordingAfterRefreshEvenWhenMembershipIsUnchanged() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val identity = HistoryIdentity("https://music.example", "playlist-recording-refresh")
        val old = Song("same-song", "Old recording", audioUrl = "${identity.origin}/media/song", recordingVersion = "\"v1\"",
            audioSizeBytes = 4, capabilities = TrackCapabilities(offline = true, cacheable = true))
        val replacement = old.copy(title = "New recording", recordingVersion = "\"v2\"", audioSizeBytes = 6)
        val later = replacement.copy(recordingVersion = "\"v3\"", audioSizeBytes = 8)
        val oldKey = requireNotNull(OfflineMediaRepository.mediaKey(old))
        val playlist = PlaylistSummary("list", "Playlist", "regular", revision = 3)
        val favorite = PlaylistSummary("favorite", "Favorites", "favorite", revision = 1)
        val unavailableSource = Song("source-missing", "Source unavailable", audioUrl = "")
        val originalDetail = PlaylistDetail(playlist, listOf(PlaylistSong(old), PlaylistSong(unavailableSource)))
        val favoriteDetail = PlaylistDetail(favorite, listOf(PlaylistSong(old)))
        val resolved = AtomicReference(old)
        val holdDetail = AtomicBoolean()
        val detailInFlight = CompletableDeferred<Unit>()
        val finishDetail = CountDownLatch(1)
        val gatewayFailed = AtomicBoolean()
        val rejectedResolutions = AtomicInteger()
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists() = listOf(playlist, favorite)
            override fun playlist(id: String): PlaylistDetail {
                if (id == favorite.id) return favoriteDetail
                if (holdDetail.compareAndSet(true, false)) {
                    detailInFlight.complete(Unit)
                    check(finishDetail.await(6, TimeUnit.SECONDS))
                }
                return originalDetail
            }
            override fun playlistShelf() = PlaylistShelf(1)
            override fun personalLibrary(): PersonalLibrary? = null
            override fun resolveSongs(ids: List<String>): List<Song> {
                if (gatewayFailed.get()) {
                    rejectedResolutions.incrementAndGet()
                    throw ApiFailure(Failure.REQUEST, 502)
                }
                return listOf(resolved.get())
            }
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        val store = mediaStore(identity)
        assertTrue(store.downloads.mkdirs())
        store.complete(oldKey).writeBytes(byteArrayOf(1, 2, 3, 4))
        store.write(OfflineIndex(downloads = mapOf(old.id to DownloadRecord(old,
            OfflineDownloadStatus.COMPLETE, completedBytes = 4)), playlists = listOf(originalDetail, favoriteDetail)))
        val player = OfflinePlayer()
        val model = ClientViewModel(OfflineConnections(connection), player, offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.connected } }
            withContext(dispatcher) { model.openPlaylist(playlist) }
            withTimeout(6_000) { model.state.first { it.selectedPlaylist?.id == playlist.id && !it.playlistFromCache } }
            val other = Song("playing", "Already playing", audioUrl = "${identity.origin}/media/other")
            val originalPlayback = PlaybackSnapshot(current = other, queue = listOf(other), currentIndex = 0,
                positionMs = 1_931, playing = true)
            player.state.value = originalPlayback

            withContext(dispatcher) { model.refresh() }
            withTimeout(6_000) { model.state.first { it.libraryRefreshFeedback != null && !it.libraryRefreshing } }
            holdDetail.set(true)
            withContext(dispatcher) { model.playPlaylist(playlist) }
            withTimeout(6_000) { detailInFlight.await() }
            resolved.set(replacement)
            withContext(dispatcher) { model.refresh() }
            withTimeout(6_000) { model.state.first { it.libraryRefreshFeedback != null && !it.libraryRefreshing } }
            val retained = repo.readBrowsing(connection).playlistDetails.single { it.playlist.id == playlist.id }
            assertEquals(playlist.revision, retained.playlist.revision)
            assertEquals(replacement.recordingVersion, retained.entries.first().song.recordingVersion)
            assertTrue(store.complete(oldKey).isFile)
            finishDetail.countDown()
            val afterPlayAll = withTimeout(6_000) { player.state.first { it.current?.id == old.id } }
            assertEquals(replacement.recordingVersion, afterPlayAll.current?.recordingVersion)
            player.state.value = originalPlayback

            gatewayFailed.set(true)
            val stale = model.state.value.playlistSongs.single().copy(recordingVersion = null)
            assertTrue(model.state.value.offline.connected)
            withContext(dispatcher) { model.playPlaylistSong(playlist.id, stale) }
            withTimeout(6_000) { model.state.first { it.playbackFeedback?.kind == PlaybackFeedbackKind.TRACK_UNAVAILABLE } }
            assertTrue(rejectedResolutions.get() > 0)
            assertEquals(originalPlayback, player.state.value)

            gatewayFailed.set(false)
            resolved.set(later)
            withContext(dispatcher) { model.playPlaylistSong(playlist.id, stale) }
            val afterFreshRead = withTimeout(6_000) { player.state.first { it.current?.id == old.id } }
            assertEquals(later.recordingVersion, afterFreshRead.current?.recordingVersion)
            player.state.value = originalPlayback

            connection.network.setOnlineVerified(false)
            withTimeout(6_000) { model.state.first { !it.offline.connected } }

            for (play in listOf<() -> Unit>(
                { model.playPlaylistSong(playlist.id, stale) },
                { model.playPlaylistSong(playlist.id, unavailableSource) },
                { model.playPlaylistSongs(playlist.id, listOf(stale), 0) },
                { model.enqueuePlaylistSongs(playlist.id, listOf(stale), next = true) },
                { model.playFavorites() },
            )) {
                val previousFeedback = model.state.value.playbackFeedback?.id
                withContext(dispatcher) { play() }
                withTimeout(6_000) { model.state.first {
                    it.playbackFeedback?.kind == PlaybackFeedbackKind.NETWORK_REQUIRED && it.playbackFeedback.id != previousFeedback
                } }
                assertEquals(originalPlayback, player.state.value)
            }
        } finally {
            finishDetail.countDown()
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun completedCatalogPaginationRemovesStaleRowsAfterRetryingAFailedPage() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val first = Song("a", "A", audioUrl = "")
        val second = Song("b", "B", audioUrl = "")
        val third = Song("c", "C", audioUrl = "")
        val deleted = Song("old", "Removed", audioUrl = "")
        val failLast = AtomicBoolean(true)
        val api = object : AccountApi by NoRemoteCalls() {
            override fun songs(query: String, offset: Int, language: String, sort: String): SongPage {
                if (offset == 0) return SongPage(listOf(first, second), 50, true)
                if (failLast.get()) throw ApiFailure(Failure.REQUEST, 500)
                return SongPage(listOf(third), 100, false)
            }
        }
        val address = InstanceAddress.parse("https://music.example")
        val connection = ActiveConnection(SessionNetwork(address), api,
            AuthSession(Account("page-refresh", "listener", "Listener"), "", false))
        repo.attach(connection)
        repo.updateBrowsing(connection) { it.copy(songsByLanguage = mapOf("all" to listOf(second, deleted, first))) }
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.playbackReady } }
            withContext(dispatcher) { model.prepareSongCatalog() }
            val partial = withTimeout(6_000) { model.state.first { it.hasMore && !it.loading } }
            assertEquals(listOf(first, second, deleted), partial.songs)
            withContext(dispatcher) { model.loadMore() }
            val failed = withTimeout(6_000) { model.state.first { it.notice == ClientNotice.REQUEST_FAILED } }
            assertEquals(partial.songs, failed.songs)
            assertTrue(failed.hasMore)

            failLast.set(false)
            withContext(dispatcher) { model.loadMore() }
            val complete = withTimeout(6_000) {
                model.state.first { !it.loadingMore && it.songs.any { song -> song.id == third.id } }
            }
            assertEquals(listOf(first, second, third), complete.songs)
            assertFalse(complete.hasMore)
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun favoritesPlaybackUsesTheAcceptedRetryRecordingBeforeDiskPublication() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val identity = HistoryIdentity("https://music.example", "favorite-audio-retry")
        val favorite = PlaylistSummary("favorite", "Favorites", "favorite", revision = 2)
        val old = Song("song", "Song", audioUrl = "${identity.origin}/media/song", recordingVersion = "\"v1\"",
            capabilities = TrackCapabilities(offline = true, cacheable = true))
        val observed = old.copy(recordingVersion = "\"v2\"")
        val retried = old.copy(recordingVersion = "\"v3\"")
        val stale = PlaylistDetail(favorite.copy(revision = 1), listOf(PlaylistSong(old)))
        val winning = PlaylistDetail(favorite, listOf(PlaylistSong(retried)))
        val playing = AtomicBoolean()
        val attempts = AtomicInteger()
        lateinit var connection: ActiveConnection
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists() = listOf(favorite)
            override fun playlistShelf() = PlaylistShelf(1)
            override fun personalLibrary(): PersonalLibrary? = null
            override fun playlist(id: String): PlaylistDetail {
                if (!playing.get()) return stale
                if (attempts.incrementAndGet() != 1) return winning
                val observedAt = requireNotNull(repo.playlistAudioReadVersion(connection))
                repo.playbackRecordings(connection, listOf(observed), observedAt)
                return stale
            }
        }
        connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        val store = mediaStore(identity)
        OfflineBrowsingStore(store.directory, connection.network.address).write(OfflineBrowsingSnapshot(playlists = listOf(favorite)))
        val player = OfflinePlayer()
        val model = ClientViewModel(OfflineConnections(connection), player, offlineMedia = repo)
        val writes = ClientViewModel::class.java.getDeclaredField("browsingWrites").apply { isAccessible = true }.get(model) as Mutex
        try {
            withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.connected } }
            withContext(dispatcher) { model.refresh() }
            withTimeout(6_000) { model.state.first { !it.libraryRefreshing && it.libraryRefreshFeedback != null } }
            // Keep the accepted retry's disk publication pending while the playback command proceeds.
            writes.lock()
            try {
                playing.set(true)
                withContext(dispatcher) { model.playFavorites() }
                val result = withTimeout(6_000) { player.state.first { it.playing } }
                assertEquals(2, attempts.get())
                assertEquals(retried.recordingVersion, result.current?.recordingVersion)
            } finally { writes.unlock() }
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun offlineColdStartupSelectsLatestFavoriteAndResolvesOnlyMatchingAccountCoverFiles() = runBlocking<Unit> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val origin = "https://music.example"
        val identity = HistoryIdentity(origin, "playlist-cover-listener")
        val previousCover = "$origin/media/images/old"
        val currentCover = "$origin/media/images/current"
        val preview = "$origin/media/images/preview"
        val favorite = PlaylistSummary("favorite", "Favorites", "favorite")
        val playlist = PlaylistSummary("p", "Playlist", "regular", coverRevision = 2,
            customCoverUrl = currentCover, previewCovers = listOf(preview))
        val first = Song("first", "First", audioUrl = "", coverUrl = previousCover)
        val latest = Song("latest", "Latest", audioUrl = "", coverUrl = preview)
        val oldAccount = HistoryIdentity(origin, "other-cover-listener")
        val store = mediaStore(identity)
        val oldStore = mediaStore(oldAccount)
        assertTrue(store.covers.mkdirs())
        assertTrue(oldStore.covers.mkdirs())
        store.cover(currentCover).writeBytes(byteArrayOf(1))
        store.cover(preview).writeBytes(byteArrayOf(2))
        oldStore.cover(previousCover).writeBytes(byteArrayOf(3))
        val list = PlaylistDetail(playlist, listOf(PlaylistSong(latest)))
        store.write(OfflineIndex(playlists = listOf(list, PlaylistDetail(favorite,
            listOf(PlaylistSong(first, sortOrder = 1, addedAt = 123), PlaylistSong(latest, sortOrder = 2, addedAt = 123))))))
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(origin)), NoRemoteCalls(),
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), offlineMedia = repo)
        try {
            val ready = withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.playlists.isNotEmpty() } }
            assertEquals(preview, ready.latestFavoriteCoverUrl)
            val listed = ready.playlists.single { it.id == playlist.id }
            assertEquals(android.net.Uri.fromFile(store.cover(currentCover)).toString(), ready.offline.playlistCover(listed.customCoverUrl))
            assertEquals(previousCover, ready.offline.playlistCover(previousCover))
            model.openPlaylist(listed)
            val detail = model.state.value
            assertEquals(listed, detail.selectedPlaylist)
            assertEquals(android.net.Uri.fromFile(store.cover(preview)).toString(), detail.offline.playlistCover(preview))
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
        }
    }

    private fun mediaStore(identity: HistoryIdentity) = OfflineStore(RuntimeEnvironment.getApplication().noBackupFilesDir
        .resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(identity)))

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
        val itemRef = LibraryItemRef(LibraryItemKind.PLAYLIST, playlist.id)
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
        val itemRef = LibraryItemRef(LibraryItemKind.PLAYLIST, playlist.id)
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

    @Test fun restoredArtistShowsCacheBeforeOnlineVisitAndPaginationDoesNotVisitAgain() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val requests = Channel<Triple<Int, String?, Boolean>>(Channel.UNLIMITED)
        val portrait = "https://music.example/media/artist-photos/phoenix.webp"
        val artist = Artist("Phoenix Legend", id = "art_loc_phoenix", source = "local",
            coverUrl = portrait, canonicalArtistId = "art_loc_phoenix")
        val alias = Artist(artist.name, id = "art_youtube_UCphoenix", source = "youtube")
        val aliases = listOf(artist, alias)
        val localAlbum = Album("local-album", "Local Album", artist.name)
        val providerAlbum = Album("youtube-album", "Provider Album", artist.name)
        val cached = Song("cached", "Saved Recording", audioUrl = "")
        val online = cached.copy(id = "online", title = "Online Recording")
        val api = object : AccountApi by NoRemoteCalls() {
            override fun artist(id: String, offset: Int, cursor: String?, visit: Boolean): ArtistDetail {
                assertEquals(artist.id, id)
                requests.trySend(Triple(offset, cursor, visit))
                return if (cursor == null) {
                    ArtistDetail(artist, listOf(online), offset + 50, true, albums = listOf(localAlbum),
                        nextCursor = "next", artistAliases = aliases)
                } else {
                    ArtistDetail(artist.copy(coverUrl = "https://music.example/media/covers/album.webp"),
                        listOf(online.copy(id = "page-2")), offset + 50, false,
                        albums = listOf(providerAlbum), artistAliases = aliases)
                }
            }
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), api,
            AuthSession(Account("artist-visit-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val navigation = SavedStateHandle()
        ClientNavigationState(navigation).save(connection, ClientUiState(screen = ClientScreen.LIBRARY, selectedArtist = artist))
        repo.attach(connection)
        repo.updateBrowsing(connection) {
            it.copy(artistDetails = mapOf(artist.libraryRef().key to ArtistDetail(artist, listOf(cached), 50, false,
                albums = listOf(localAlbum), artistAliases = aliases)))
        }
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), savedStateHandle = navigation, offlineMedia = repo)
        try {
            val cold = withTimeout(6_000) { model.state.first { it.playbackReady } }
            assertEquals(listOf(cached.id), cold.artistSongs.map(Song::id))
            assertEquals(aliases.map(Artist::id), cold.artistAliases.map(Artist::id))
            assertEquals(portrait, cold.selectedArtist?.coverUrl)
            assertTrue(requests.tryReceive().isFailure)
            connection.network.setOnlineVerified(true)
            assertEquals(Triple(0, null, true), withTimeout(6_000) { requests.receive() })
            withTimeout(6_000) { model.state.first { it.artistHasMore && !it.artistLoading } }
            withContext(dispatcher) { model.loadMoreArtistSongs() }
            assertEquals(Triple(50, "next", false), withTimeout(6_000) { requests.receive() })
            val continued = withTimeout(6_000) { model.state.first { state -> state.artistSongs.any { it.id == "page-2" } } }
            assertEquals(listOf(localAlbum.id, providerAlbum.id), continued.artistAlbums.map(Album::id))
            assertEquals(portrait, continued.selectedArtist?.coverUrl)
            withContext(dispatcher) {
                model.closeArtist()
                model.openArtist(artist)
            }
            assertEquals(Triple(0, null, true), withTimeout(6_000) { requests.receive() })
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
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

    @Test fun playAllKeepsTheDisplayedOrderOfflineAndWhenThePlaylistEndpointTimesOut() =
        withCachedQueuePlaylist { model, connection, player, playlist ->
            model.openPlaylist(playlist)
            model.selectPlaylistSongSort(PlaylistSongSortMode.REVERSED)

            model.playPlaylist(playlist)
            val played = withTimeout(6_000) { player.state.first { it.playing } }
            assertEquals(listOf("last", "first"), played.queue.map { it.id })
            assertEquals("last", played.current?.id)
            assertTrue(played.queue.all { it.audioUrl.startsWith("flaretune://") })

            connection.network.setOnlineVerified(true)
            withTimeout(6_000) { model.state.first { it.offline.connected } }
            assertTrue(model.state.value.playlistFromCache)
            player.state.value = PlaybackSnapshot()
            model.playPlaylist(playlist)
            val replayed = withTimeout(6_000) { player.state.first { it.playing } }
            assertEquals(listOf("last", "first"), replayed.queue.map { it.id })
            assertEquals("last", replayed.current?.id)
        }

    @Test fun enqueueOnGatewayTimeoutAppendsOnlyCompleteMembersAndPromptsWhenNoneAreAvailable() =
        withCachedQueuePlaylist { model, connection, player, playlist ->
            val originalSong = Song("original", "Already playing", audioUrl = "https://music.example/original")
            val original = PlaybackSnapshot(current = originalSong, queue = listOf(originalSong), currentIndex = 0,
                positionMs = 4321, playing = true)
            player.state.value = original
            connection.network.setOnlineVerified(true)
            withTimeout(6_000) { model.state.first { it.offline.connected } }
            model.openPlaylist(playlist)
            model.selectPlaylistSongSort(PlaylistSongSortMode.REVERSED)

            model.enqueuePlaylist(playlist)
            val added = withTimeout(6_000) { model.state.first {
                it.playbackFeedback?.kind == PlaybackFeedbackKind.ENQUEUED_BATCH
            } }
            assertNull(added.playlistNotice)
            val queued = player.state.value
            assertEquals(listOf("original", "first", "last"), queued.queue.map { it.id })
            assertEquals(original, queued.copy(queue = original.queue))

            model.enqueuePlaylist(PlaylistSummary("unavailable", "Unavailable", "regular"))
            val failed = withTimeout(6_000) { model.state.first {
                it.playbackFeedback?.kind == PlaybackFeedbackKind.NETWORK_REQUIRED
            } }
            assertNull(failed.playlistNotice)
            assertNotEquals(added.playbackFeedback?.id, failed.playbackFeedback?.id)
            assertEquals(queued, player.state.value)
        }

    private fun withCachedQueuePlaylist(
        check: suspend (ClientViewModel, ActiveConnection, OfflinePlayer, PlaylistSummary) -> Unit,
    ) = runBlocking {
        val repo = connectedRepository()
        val context = RuntimeEnvironment.getApplication()
        val identity = HistoryIdentity("https://music.example", "cached-queue-listener")
        val first = Song("first", "First", audioUrl = "", recordingVersion = "\"v1\"", audioSizeBytes = 4,
            capabilities = TrackCapabilities(offline = true, cacheable = true))
        val missing = Song("missing", "Missing", audioUrl = "", recordingVersion = "\"v1\"", audioSizeBytes = 4,
            capabilities = TrackCapabilities(offline = true, cacheable = true))
        val last = Song("last", "Last", audioUrl = "", recordingVersion = "\"v1\"", audioSizeBytes = 4,
            capabilities = TrackCapabilities(offline = true, cacheable = true))
        val playlist = PlaylistSummary("cached", "Cached", "regular", songCount = 3)
        val detail = PlaylistDetail(playlist, listOf(first, missing, last).mapIndexed { i, song -> PlaylistSong(song, i) })
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(identity)))
        assertTrue(store.downloads.mkdirs())
        val downloads = listOf(first, last).associate { song ->
            store.complete(requireNotNull(OfflineMediaRepository.mediaKey(song))).writeBytes(byteArrayOf(1, 2, 3, 4))
            song.id to DownloadRecord(song, OfflineDownloadStatus.COMPLETE, completedBytes = 4,
                lyricsStatus = OfflineLyricsStatus.COMPLETE)
        }
        store.write(OfflineIndex(downloads = downloads, playlists = listOf(detail)))
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists() = listOf(playlist)
            override fun playlist(id: String): PlaylistDetail = throw ApiFailure(Failure.REQUEST, 503)
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val player = OfflinePlayer(repo)
        val model = ClientViewModel(OfflineConnections(connection), player, offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.playableSongs.size == 2 } }
            check(model, connection, player, playlist)
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun coldStartKeepsExistingContinueListeningUntilExplicitRefresh() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val origin = "https://music.example"
        val identity = HistoryIdentity(origin, "continue-listening-refresh")
        val savedSong = Song("saved", "Previous batch", audioUrl = "$origin/media/saved")
        val freshSong = Song("fresh", "New batch", audioUrl = "$origin/media/fresh")
        val recentQueries = AtomicInteger()
        val startupReads = CompletableDeferred<Unit>()
        val api = object : AccountApi by NoRemoteCalls() {
            override fun playlists() = emptyList<PlaylistSummary>()
            override fun playlistShelf() = PlaylistShelf(0)
            override fun personalLibrary(): PersonalLibrary? = null
            override fun resolveSongs(ids: List<String>) = listOf(savedSong, freshSong).filter { it.id in ids }
            override fun playStats(limit: Int, summaryOnly: Boolean) = playStats(limit, summaryOnly, null)
            override fun playStats(limit: Int, summaryOnly: Boolean, days: Int?): PlayStats {
                if (days != null) recentQueries.incrementAndGet()
                return PlayStats(songs = listOf(RankedSong(freshSong, 4, 1)), totalPlays = 4)
            }
            override fun recentLibrarySongs(): SongPage {
                startupReads.complete(Unit)
                return SongPage(listOf(freshSong), 1, false)
            }
            override fun randomSongs(limit: Int, exclude: List<String>) = listOf(freshSong)
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        val disk = OfflineBrowsingStore(mediaStore(identity).directory, connection.network.address)
        disk.write(OfflineBrowsingSnapshot(continueListeningSongs = listOf(savedSong)))
        val player = OfflinePlayer()
        val model = ClientViewModel(OfflineConnections(connection), player, ioDispatcher = dispatcher, offlineMedia = repo)
        try {
            withTimeout(6_000) {
                startupReads.await()
                model.state.first { it.playbackReady && it.playStats?.totalPlays == 4L }
            }
            assertEquals(listOf(savedSong.id), model.state.value.continueListeningSongs.map(Song::id))
            assertEquals(0, recentQueries.get())
            withContext(dispatcher) { model.playSongs(model.state.value.continueListeningSongs, 0, false) }
            assertEquals(savedSong.id, withTimeout(6_000) { player.state.first { it.playing } }.current?.id)

            withContext(dispatcher) { model.refreshHome() }
            val refreshed = withTimeout(6_000) { model.state.first {
                !it.homeRefreshing && it.continueListeningSongs.any { song -> song.id == freshSong.id }
            } }
            assertEquals(listOf(freshSong.id), refreshed.continueListeningSongs.map(Song::id))
            assertEquals(2, recentQueries.get())
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
        }
    }

    @Test fun warmHomeWithMatchingAccountRevisionsUsesItsStoredContentWithoutRefreshingLists() = runBlocking<Unit> {
        val repo = connectedRepository()
        val dispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(dispatcher)
        val identity = HistoryIdentity("https://music.example", "d1-warm-start")
        val recent = Song("recent", "Cached recent", audioUrl = "")
        val random = Song("random", "Cached random", audioUrl = "https://music.example/media/random")
        val probe = CompletableDeferred<Unit>()
        val requests = AtomicInteger()
        val now = System.currentTimeMillis()
        val revision = AccountSyncState(4, 7)
        val api = object : AccountApi by NoRemoteCalls() {
            override fun syncState() = revision.also { probe.complete(Unit) }
            override fun recentLibrarySongs() = SongPage(emptyList(), 0, false).also { requests.incrementAndGet() }
            override fun playlists() = emptyList<PlaylistSummary>().also { requests.incrementAndGet() }
            override fun playStats(limit: Int, summaryOnly: Boolean) = PlayStats(summaryOnly = summaryOnly)
            override fun randomSongs(limit: Int, exclude: List<String>) = emptyList<Song>().also { requests.incrementAndGet() }
        }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse(identity.origin)), api,
            AuthSession(Account(identity.accountId, "listener", "Listener"), "", false))
        val disk = OfflineBrowsingStore(mediaStore(identity).directory, connection.network.address)
        disk.write(OfflineBrowsingSnapshot(playlists = emptyList(), homeLibrarySongs = listOf(recent),
            continueListeningSongs = listOf(recent), continueListeningUpdatedAtMs = now,
            discoverySongs = listOf(random), homePlayStats = PlayStats(summaryOnly = true),
            observedSync = revision, syncCheckedAtMs = now - 600_000,
            catalogSlices = mapOf("home" to CatalogSlice(4), "artist-links" to CatalogSlice(4)),
            artistLinksRevision = 1, appliedLibraryRevision = 7))
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), ioDispatcher = dispatcher,
            offlineMedia = repo, accountSyncClock = { now })
        try {
            withTimeout(6_000) {
                probe.await()
                model.state.first { it.playbackReady && !it.homeHydrating }
            }
            assertEquals(listOf(recent.id), model.state.value.homeLibrarySongs.map(Song::id))
            assertEquals(listOf(random.id), model.state.value.discoverySongs.map(Song::id))
            assertEquals(0, requests.get())
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            connection.network.retire()
            Dispatchers.resetMain()
            dispatcher.close()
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
        override fun enqueue(songs: List<Song>, next: Boolean) {
            check(!next)
            state.value = state.value.copy(queue = state.value.queue + songs)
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
