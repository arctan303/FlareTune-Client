package com.arcinks.flaretune.offline

import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.ClientViewModel
import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Connections
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongPage
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import com.arcinks.flaretune.ui.PlaybackSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
class ArtistBrowsePaginationTest {
    private val artist = Artist("Fixture artist", id = "yt:artist:UCfixture")

    @Test fun reopeningSameArtistRejectsAnOldTerminalPageAndKeepsTheNewCursor() = runBlocking<Unit> {
        val oldStarted = CompletableDeferred<Unit>()
        val releaseOld = CountDownLatch(1)
        val headReads = AtomicInteger()
        val api = object : CatalogApi() {
            override fun artist(name: String, offset: Int): ArtistDetail {
                check(name == artist.id)
                return when (offset) {
                    0 -> if (headReads.getAndIncrement() == 0) page("old-head", 1, true) else page("new-head", 2, true)
                    1 -> {
                        oldStarted.complete(Unit)
                        check(releaseOld.await(6, TimeUnit.SECONDS))
                        page("old-tail", 2, false)
                    }
                    2 -> page("new-tail", 3, false)
                    else -> error("Unexpected artist offset: $offset")
                }
            }
        }
        withModel(api) { model, main ->
            try {
                withContext(main) { model.openArtist(artist) }
                withTimeout(6_000) { model.state.first { it.artistSongs.any { song -> song.id == "old-head" } } }
                val oldPageJob = withContext(main) { startRequest(model, model::loadMoreArtistSongs) }
                withTimeout(6_000) { oldStarted.await() }
                withContext(main) { model.openArtist(artist) }
                withTimeout(6_000) { model.state.first { it.artistSongs.any { song -> song.id == "new-head" } } }

                releaseOld.countDown()
                withTimeout(6_000) { oldPageJob.join() }
                val reopened = model.state.value
                assertEquals(listOf("new-head", "old-head"), reopened.artistSongs.map { it.id })
                assertTrue(reopened.artistHasMore)
                assertFalse(reopened.artistLoadingMore)

                withContext(main) { model.loadMoreArtistSongs() }
                val finished = withTimeout(6_000) { model.state.first { !it.artistHasMore } }
                assertEquals(listOf("new-head", "new-tail"), finished.artistSongs.map { it.id })
            } finally {
                releaseOld.countDown()
            }
        }
    }

    @Test fun failedAlbumOpenAfterCancelingArtistReopenLetsTheOriginalArtistContinue() = runBlocking<Unit> {
        val album = Album("yt:album:MPREb_uncached", "Uncached album", artist.name)
        val reopenStarted = CompletableDeferred<Unit>()
        val releaseReopen = CountDownLatch(1)
        val headReads = AtomicInteger()
        val api = object : CatalogApi() {
            override fun artist(name: String, offset: Int): ArtistDetail {
                check(name == artist.id)
                return when (offset) {
                    0 -> if (headReads.getAndIncrement() == 0) page("head", 1, true) else {
                        reopenStarted.complete(Unit)
                        check(releaseReopen.await(6, TimeUnit.SECONDS))
                        page("canceled-head", 2, false)
                    }
                    1 -> page("tail", 2, false)
                    else -> error("Unexpected artist offset: $offset")
                }
            }

            override fun album(id: String): AlbumDetail {
                check(id == album.id)
                throw ApiFailure(Failure.REQUEST, 503, "service_unavailable")
            }
        }
        withModel(api) { model, main ->
            try {
                withContext(main) { model.openArtist(artist) }
                withTimeout(6_000) { model.state.first { it.artistHasMore } }
                val reopenJob = withContext(main) { startRequest(model) { model.openArtist(artist) } }
                withTimeout(6_000) { reopenStarted.await() }
                withContext(main) {
                    model.loadMoreArtistSongs()
                    assertFalse(model.state.value.artistLoadingMore)
                    model.openAlbum(album)
                }
                val current = withTimeout(6_000) {
                    model.state.first { it.playbackFeedback?.kind == PlaybackFeedbackKind.NETWORK_REQUIRED }
                }
                assertEquals(artist, current.selectedArtist)
                assertNull(current.selectedAlbum)
                assertFalse(current.artistLoading)
                assertTrue(current.artistHasMore)

                withContext(main) { model.loadMoreArtistSongs() }
                val finished = withTimeout(6_000) { model.state.first { !it.artistHasMore } }
                assertEquals(listOf("head", "tail"), finished.artistSongs.map { it.id })

                releaseReopen.countDown()
                withTimeout(6_000) { reopenJob.join() }
                assertEquals(listOf("head", "tail"), model.state.value.artistSongs.map { it.id })
            } finally {
                releaseReopen.countDown()
            }
        }
    }

    private fun page(id: String, next: Int, more: Boolean) = ArtistDetail(artist,
        listOf(Song(id, id, audioUrl = "https://music.example/media/audio/$id.mp3")), next, more)

    private fun startRequest(model: ClientViewModel, action: () -> Unit): Job {
        val scopeJob = requireNotNull(model.viewModelScope.coroutineContext[Job])
        val previousJobs = scopeJob.children.toSet()
        action()
        return (scopeJob.children.toSet() - previousJobs).single()
    }

    private suspend fun withModel(api: AccountApi, block: suspend (ClientViewModel, CoroutineDispatcher) -> Unit) {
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
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("artist-reopen", "listener", "Listener"), "", false))
        val connections = object : Connections {
            override val current = connection
            override val lastOrigin = network.address.origin
            override val invalidations = MutableSharedFlow<ClientNotice>()
            override suspend fun restore() = connection
            override suspend fun login(address: String, username: String, password: String): ActiveConnection = error("Unexpected sign-in")
            override suspend fun changePassword(current: String, replacement: String) = Unit
            override suspend fun logout() = Unit
        }
        val model = ClientViewModel(connections, IdlePlayer, offlineMedia = repo)
        try {
            withTimeout(6_000) { model.state.first { it.playbackReady && it.offline.connected } }
            block(model, main)
        } finally {
            model.viewModelScope.cancel()
            repo.detach()
            network.retire()
            Dispatchers.resetMain()
            main.close()
        }
    }

    private abstract class CatalogApi : AccountApi {
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), offset, false)
        override fun favorites() = emptyList<Song>()
        override fun playlists() = emptyList<PlaylistSummary>()
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
    }

    private object IdlePlayer : PlaybackGateway {
        override val state = MutableStateFlow(PlaybackSnapshot())
        override val imageLoader: ImageLoader? = null
        override suspend fun connect(connection: ActiveConnection) = Unit
        override fun play(songs: List<Song>, index: Int) = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seekTo(positionMs: Long) = Unit
        override fun togglePlay() = Unit
        override fun toggleShuffle() = Unit
        override fun cycleRepeat() = Unit
        override fun select(index: Int) = Unit
        override fun retry() = Unit
        override fun stopAndClear() = Unit
        override fun release() = Unit
    }
}
