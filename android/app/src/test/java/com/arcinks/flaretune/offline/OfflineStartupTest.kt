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
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import com.arcinks.flaretune.ui.PlaybackSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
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
            model.playSongs(model.state.value.playlistSongs, 0, false)
            val played = withTimeout(6_000) { player.state.first { it.playing } }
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

    @Test fun verificationUpdatesConnectivityWhenTheOfflineCatalogHasNotChanged() = runTest {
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
        val repo = OfflineMediaRepository(context)
        val initialCatalog = withContext(Dispatchers.IO) { withTimeout(6_000) { repo.state.first { it.connected } } }
        val connection = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), NoRemoteCalls(),
            AuthSession(Account("verify-listener", "listener", "Listener"), "", false))
        connection.network.setOnlineVerified(false)
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        // The player has yet to bind the catalog, so no catalog emission can drive this transition.
        val model = ClientViewModel(OfflineConnections(connection), OfflinePlayer(), dispatcher, offlineMedia = repo)
        try {
            runCurrent()
            assertTrue(model.state.value.playbackReady)
            assertFalse(model.state.value.offline.connected)

            connection.network.setOnlineVerified(true)
            runCurrent()
            assertTrue(model.state.value.offline.connected)
            assertSame(initialCatalog, repo.state.value)

            connection.network.setOnlineVerified(false)
            runCurrent()
            assertFalse(model.state.value.offline.connected)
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
            state.value = state.value.copy(current = songs[index], queue = songs, currentIndex = index, playing = true)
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
