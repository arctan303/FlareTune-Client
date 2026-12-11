package com.arcinks.flaretune

import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SearchRetryContractsTest {
    @Test fun exactSongIdReplacesKeywordResultsAndOnlyCallsTheSingleSongLookup() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = SearchApi()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("account", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(SearchConnections(connection), SearchPlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            model.search("a keyword")
            advanceUntilIdle()
            assertTrue(model.state.value.artists.isNotEmpty())
            api.calls.clear()

            model.search("ID:trk_yt_A-b")
            advanceUntilIdle()
            assertEquals(listOf("detail:trk_yt_A-b:0"), api.calls)
            assertEquals(listOf("trk_yt_A-b"), model.state.value.songs.map { it.id })
            assertTrue(model.state.value.artists.isEmpty())
            assertTrue(model.state.value.searchAlbums.isEmpty())
            assertFalse(model.state.value.hasMore)

            api.calls.clear()
            model.search("id:../bad")
            advanceUntilIdle()
            assertTrue(api.calls.isEmpty())
            assertTrue(model.state.value.songs.isEmpty())

            api.failingCategory = "detail"
            model.search("id:trk_yt_unavailable")
            advanceUntilIdle()
            assertEquals(listOf("detail:trk_yt_unavailable:0"), api.calls)
            assertEquals(ClientNotice.REQUEST_FAILED, model.state.value.notice)
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun eachSearchRetryTouchesOnlyItsOwnCategoryAndRetainsTheOthers() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = SearchApi()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("account", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(SearchConnections(connection), SearchPlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            model.search("current query")
            advanceUntilIdle()
            val successful = model.state.value

            for (category in listOf("songs", "artists", "albums")) {
                api.calls.clear()
                api.failingCategory = category
                when (category) {
                    "songs" -> model.retrySearchSongs()
                    "artists" -> model.retrySearchArtists()
                    else -> model.retrySearchAlbums()
                }
                advanceUntilIdle()
                assertEquals(listOf("$category:current query:0"), api.calls)
                val failed = model.state.value
                assertEquals(successful.songs, failed.songs)
                assertEquals(successful.artists, failed.artists)
                assertEquals(successful.searchAlbums, failed.searchAlbums)
                assertEquals(if (category == "songs") ClientNotice.REQUEST_FAILED else null, failed.notice)
                assertEquals(if (category == "artists") ClientNotice.REQUEST_FAILED else null, failed.artistsNotice)
                assertEquals(if (category == "albums") ClientNotice.REQUEST_FAILED else null, failed.albumSearchNotice)

                api.failingCategory = null
                api.calls.clear()
                when (category) {
                    "songs" -> model.retrySearchSongs()
                    "artists" -> model.retrySearchArtists()
                    else -> model.retrySearchAlbums()
                }
                advanceUntilIdle()
                assertEquals(listOf("$category:current query:0"), api.calls)
                assertNull(model.state.value.notice)
                assertNull(model.state.value.artistsNotice)
                assertNull(model.state.value.albumSearchNotice)
            }

            api.failingCategory = "all"
            model.search("all failed")
            advanceUntilIdle()
            api.failingCategory = null
            api.calls.clear()
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:all failed:0"), api.calls)
            assertNull(model.state.value.notice)
            assertEquals(ClientNotice.REQUEST_FAILED, model.state.value.artistsNotice)
            assertEquals(ClientNotice.REQUEST_FAILED, model.state.value.albumSearchNotice)
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun retryResponseSupersededByANewQueryCannotReplaceNewResults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = SearchApi()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("account", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(SearchConnections(connection), SearchPlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            model.search("old")
            advanceUntilIdle()
            api.onSongs = {
                api.onSongs = null
                model.search("new")
            }
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals("new", model.state.value.query)
            assertEquals(listOf("song-new"), model.state.value.songs.map { it.id })
            assertEquals(listOf("artist-new"), model.state.value.artists.map { it.name })
            assertEquals(listOf("album-new"), model.state.value.searchAlbums.map { it.id })

            model.navigate(MainDestination.HOME)
            advanceUntilIdle()
            api.calls.clear()
            model.retrySearchSongs()
            model.retrySearchArtists()
            model.retrySearchAlbums()
            advanceUntilIdle()
            assertTrue(api.calls.isEmpty())
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun partialSongResultsAndFailedContinuationRetryTheSameOffsetAndRetainLoadedSongs() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = SearchApi()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("account", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(SearchConnections(connection), SearchPlayback(), dispatcher)
        val first = Song("yt:12345678901", "First", audioUrl = "https://music.example/first", source = "youtube")
        val second = Song("yt:09876543210", "Second", audioUrl = "https://music.example/second", source = "youtube")
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            api.songPages[0] = SongPage(listOf(first), 20, true, partialSources = true, retryContinuation = true)
            model.search("AI SCREAM!")
            advanceUntilIdle()
            assertEquals(listOf(first), model.state.value.songs)
            assertEquals(ClientNotice.SOME_SOURCES_UNAVAILABLE, model.state.value.notice)
            assertTrue(model.state.value.hasMore)

            api.calls.clear()
            api.failingCategory = "songs"
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:AI SCREAM!:20"), api.calls)
            assertEquals(listOf(first), model.state.value.songs)
            assertEquals(ClientNotice.REQUEST_FAILED, model.state.value.notice)
            assertTrue(model.state.value.hasMore)

            api.calls.clear()
            api.failingCategory = null
            api.songPages[20] = SongPage(listOf(first, second), 40, false)
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:AI SCREAM!:20"), api.calls)
            assertEquals(listOf(first, second), model.state.value.songs)
            assertNull(model.state.value.notice)
            assertFalse(model.state.value.hasMore)

            val local = Song("local-song", "Local result", audioUrl = "https://music.example/local")
            api.songPages[0] = SongPage(listOf(local), 50, true, partialSources = true)
            model.search("AI SCREAM!")
            advanceUntilIdle()
            assertEquals(listOf(local), model.state.value.songs)
            assertEquals(ClientNotice.SOME_SOURCES_UNAVAILABLE, model.state.value.notice)

            api.calls.clear()
            api.songPages[0] = SongPage(listOf(first, local), 50, false)
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:AI SCREAM!:0"), api.calls)
            assertEquals(listOf(first, local), model.state.value.songs)
            assertNull(model.state.value.notice)
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test fun successfulLaterPageDoesNotDismissAnEarlierSourceGap() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = SearchApi()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("account", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(SearchConnections(connection), SearchPlayback(), dispatcher)
        val first = Song("first", "First", audioUrl = "https://music.example/first")
        val missing = Song("yt:12345678901", "Missing", audioUrl = "https://music.example/missing", source = "youtube")
        val later = Song("later", "Later", audioUrl = "https://music.example/later")
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            api.songPages[0] = SongPage(listOf(first), 50, true, partialSources = true)
            api.songPages[50] = SongPage(listOf(later), 100, false)
            model.search("query")
            advanceUntilIdle()
            model.loadMore()
            advanceUntilIdle()
            assertEquals(listOf(first, later), model.state.value.songs)
            assertEquals(ClientNotice.SOME_SOURCES_UNAVAILABLE, model.state.value.notice)

            api.calls.clear()
            api.failingCategory = "songs"
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:query:0"), api.calls)
            assertEquals(listOf(first, later), model.state.value.songs)

            api.failingCategory = null
            api.calls.clear()
            api.songPages[0] = SongPage(listOf(first, missing), 20, true, partialSources = true, retryContinuation = true)
            api.songPages[20] = SongPage(listOf(later), 70, false)
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(ClientNotice.SOME_SOURCES_UNAVAILABLE, model.state.value.notice)
            model.retrySearchSongs()
            advanceUntilIdle()
            assertEquals(listOf("songs:query:0", "songs:query:20"), api.calls)
            assertEquals(listOf(first, missing, later), model.state.value.songs)
            assertNull(model.state.value.notice)
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    private class SearchApi : AccountApi {
        val calls = mutableListOf<String>()
        var failingCategory: String? = null
        var onSongs: (() -> Unit)? = null
        val songPages = mutableMapOf<Int, SongPage>()
        private fun record(category: String, query: String, offset: Int) {
            calls += "$category:$query:$offset"
            if (failingCategory == category || failingCategory == "all") throw ApiFailure(Failure.REQUEST, 503, "service_unavailable")
        }
        override fun songs(query: String, offset: Int): SongPage {
            record("songs", query, offset)
            onSongs?.invoke()
            return songPages[offset] ?: SongPage(listOf(Song("song-$query", query, audioUrl = "https://music.example/media/song")), 20, false)
        }
        override fun song(id: String): Song {
            record("detail", id, 0)
            return Song(id, "Matched recording", audioUrl = "https://music.example/media/recording")
        }
        override fun artists(query: String, offset: Int, language: String): ArtistPage {
            record("artists", query, offset)
            return ArtistPage(listOf(Artist("artist-$query")), 20, false)
        }
        override fun browseAlbums(query: String, offset: Int, language: String, artist: String?): AlbumPage {
            record("albums", query, offset)
            return AlbumPage(listOf(Album("album-$query", query, "artist")), 20, false)
        }
        override fun favorites() = emptyList<Song>()
        override fun albums(offset: Int) = AlbumPage(emptyList(), 0, false)
        override fun changePassword(current: String, replacement: String) {}
        override fun logout() {}
    }

    private class SearchConnections(override var current: ActiveConnection?) : Connections {
        override val lastOrigin = "https://music.example"
        override val invalidations = MutableSharedFlow<ClientNotice>()
        override suspend fun restore() = current
        override suspend fun login(address: String, username: String, password: String) = current!!
        override suspend fun changePassword(current: String, replacement: String) {}
        override suspend fun logout() { current = null }
    }

    private class SearchPlayback : PlaybackGateway {
        override val state = MutableStateFlow(PlaybackSnapshot())
        override val imageLoader: ImageLoader? = null
        override suspend fun connect(connection: ActiveConnection) {}
        override fun play(songs: List<Song>, index: Int) {}
        override fun togglePlay() {}
        override fun next() {}
        override fun previous() {}
        override fun seekTo(positionMs: Long) {}
        override fun toggleShuffle() {}
        override fun cycleRepeat() {}
        override fun select(index: Int) {}
        override fun retry() {}
        override fun stopAndClear() {}
        override fun release() {}
    }
}
