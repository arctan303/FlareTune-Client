package com.arcinks.flaretune

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ClientStateTest {
    private val song = Song("one", "First song", audioUrl = "https://music.example/media/one.mp3")
    private val auth = AuthSession(Account("account-one", "listener", "Listener"), "csrf", false)

    @Test fun playbackEventsKeepCatalogEditsOnlyWhileTrackRemainsQueued() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val original = song.copy(artist = "Old", artistId = "old-id")
        val api = object : FakeAccountApi(listOf(original)) {
            override fun updateCatalogTrack(trackId: String, patch: CatalogTrackPatch) =
                original.copy(title = "Edited", artist = "", artistId = null, audioUrl = "")
        }
        val player = FakePlayback()
        val model = ClientViewModel(FakeConnections(active(api)), player, dispatcher)
        try {
            advanceUntilIdle()
            val queue = listOf(original, song.copy(id = "two"))
            player.play(queue, 0)
            advanceUntilIdle()
            model.saveCatalogTrack(original.id, CatalogTrackPatch(title = "Edited", artistIds = emptyList(), expectedUpdatedAt = "v1"))
            assertEquals("", model.state.value.playback.current?.artist)
            player.state.value = player.state.value.copy(playing = false)
            advanceUntilIdle()
            val paused = model.state.value.playback
            assertEquals("", paused.current?.artist)
            assertNull(paused.queue.first().artistId)
            assertEquals("Edited", paused.queue.first().title)
            assertEquals(original.audioUrl, paused.current?.audioUrl)
            assertFalse(model.removeQueueItemIfUnchanged(0, queue))
            assertFalse(model.moveQueueItemIfUnchanged(0, 1, paused.queue.reversed()))
            assertTrue(model.moveQueueItemIfUnchanged(0, 1, paused.queue))
            assertTrue(model.removeQueueItemIfUnchanged(0, paused.queue))
            player.state.value = PlaybackSnapshot()
            advanceUntilIdle()
            player.play(listOf(original.copy(title = "Newer")), 0)
            advanceUntilIdle()
            assertEquals("Newer", model.state.value.playback.current?.title)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun fullRefreshFromAnAlbumCoalescesAndKeepsDetailsAndPlaybackOnFailure() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song)).apply { favoritePlaylistSongs = listOf(song) }
        val player = FakePlayback()
        val model = ClientViewModel(FakeConnections(active(api)), player, dispatcher)
        try {
            advanceUntilIdle()
            model.playSong(song)
            model.openAlbum(api.albumItem)
            advanceUntilIdle()
            val before = model.state.value
            val playlistsBefore = api.playlistsRequests
            val statsBefore = api.requestedStatsDays.size
            api.onDetail = { throw ApiFailure(Failure.NETWORK) }
            model.refresh()
            model.refresh()
            assertTrue(model.state.value.libraryRefreshing)
            advanceUntilIdle()
            val refreshed = model.state.value
            assertEquals(playlistsBefore + 1, api.playlistsRequests)
            assertEquals(setOf<Int?>(null), api.requestedStatsDays.drop(statsBefore).toSet())
            assertEquals(before.albumSongs, refreshed.albumSongs)
            assertEquals(before.playback.queue, refreshed.playback.queue)
            assertEquals(ClientNotice.NETWORK, refreshed.albumNotice)
            assertFalse(refreshed.libraryRefreshing)
            assertTrue(LibraryRefreshSection.DETAIL in requireNotNull(refreshed.libraryRefreshFeedback).failed)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun restoredSessionLoadsSongsAndRefreshFailurePreservesContent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val connections = FakeConnections(active(api))
        val player = FakePlayback()
        val model = ClientViewModel(connections, player, dispatcher)
        try {
            advanceUntilIdle()
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)
            assertEquals(listOf(song), model.state.value.homeLibrarySongs)
            api.fail = true
            model.refresh()
            advanceUntilIdle()
            assertEquals(listOf(song), model.state.value.homeLibrarySongs)
            assertEquals(ClientNotice.NETWORK, model.state.value.homeLibraryNotice)
            api.fail = false
            model.refresh()
            advanceUntilIdle()
            assertNull(model.state.value.homeLibraryNotice)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun limitedAccountNeverConnectsThePlayerOrReadsCatalog() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val connections = FakeConnections(active(api).copy(auth = auth.copy(mustChangePassword = true)))
        val player = FakePlayback()
        val model = ClientViewModel(connections, player, dispatcher)
        try {
            advanceUntilIdle()
            assertEquals(ClientScreen.CHANGE_PASSWORD, model.state.value.screen)
            assertEquals(0, player.connected)
            assertEquals(0, api.requests)
            model.changePassword("temporary", "new-password")
            advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, model.state.value.screen)
            assertEquals(ClientNotice.PASSWORD_CHANGED, model.state.value.notice)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun logoutImmediatelyClearsCatalogAndQueueBeforeServerRevocationFinishes() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val connections = FakeConnections(active(FakeAccountApi(listOf(song))))
        val player = FakePlayback()
        val model = ClientViewModel(connections, player, dispatcher)
        try {
            advanceUntilIdle()
            model.playSong(song); advanceUntilIdle()
            assertNotNull(player.state.value.current)
            connections.logoutGate = CompletableDeferred()
            model.logout(); runCurrent()
            assertEquals(ClientScreen.CONNECT, model.state.value.screen)
            assertTrue(model.state.value.songs.isEmpty())
            assertTrue(player.state.value.queue.isEmpty())
            assertTrue(model.state.value.busy)
            connections.logoutGate!!.complete(Unit); advanceUntilIdle()
            assertFalse(model.state.value.busy)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun supersededQueuedSearchAndPageFailureDoNotReplaceCurrentResults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val connections = FakeConnections(active(api))
        val model = ClientViewModel(connections, FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.search("discarded")
            model.search("latest")
            advanceUntilIdle()
            assertEquals("latest", model.state.value.query)
            assertEquals("latest", api.lastQuery)
            assertEquals(listOf(song), model.state.value.songs)
            api.fail = true
            model.loadMore(); advanceUntilIdle()
            assertEquals(listOf(song), model.state.value.songs)
            assertEquals(50, api.lastOffset)
            api.fail = false
            model.loadMore(); advanceUntilIdle()
            assertEquals(50, api.lastOffset)
            assertEquals(1, model.state.value.songs.size)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }


    @Test fun failedNewQueryCannotReuseThePreviousQueryCursorOrResults() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.prepareSongCatalog(); advanceUntilIdle()
            model.loadMore(); advanceUntilIdle()
            assertEquals(50, api.lastOffset)
            api.fail = true
            model.search("different"); advanceUntilIdle()
            assertTrue(model.state.value.songs.isEmpty())
            assertFalse(model.state.value.hasMore)
            val failedRequests = api.requests
            model.loadMore(); advanceUntilIdle()
            assertEquals(failedRequests, api.requests)
            api.fail = false
            val requestsBeforeRefresh = api.songRequests.size
            model.refresh(); advanceUntilIdle()
            assertTrue(("different" to 0) in api.songRequests.drop(requestsBeforeRefresh))
            assertEquals(listOf(song), model.state.value.songs)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun failedTabSwitchCannotLoadMoreWithThePreviousCatalogCursor() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.loadMore(); advanceUntilIdle()
            api.fail = true
            model.selectTab(LibraryTab.FAVORITES); advanceUntilIdle()
            assertEquals(ClientNotice.NETWORK, model.state.value.notice)
            assertFalse(model.state.value.hasMore)
            assertTrue(model.state.value.songs.isEmpty())
            val failedRequests = api.requests
            model.loadMore(); advanceUntilIdle()
            assertEquals(failedRequests, api.requests)
            api.fail = false
            model.refresh(); advanceUntilIdle()
            assertEquals(listOf(song), model.state.value.songs)
            model.selectTab(LibraryTab.CATALOG); advanceUntilIdle()
            assertEquals(0, api.lastOffset)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }


    @Test fun albumDetailsPlayTheCompleteAlbumRatherThanTheCurrentSongPage() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val player = FakePlayback()
        val model = ClientViewModel(FakeConnections(active(api)), player, dispatcher)
        try {
            advanceUntilIdle()
            model.openAlbum(api.albumItem); advanceUntilIdle()
            assertEquals(api.albumItem.id, model.state.value.selectedAlbum?.id)
            assertEquals(3, model.state.value.albumSongs.size)
            val last = model.state.value.albumSongs.last()
            model.playSong(last); advanceUntilIdle()
            assertEquals(3, player.state.value.queue.size)
            assertEquals(last.id, player.state.value.current?.id)
            model.navigate(MainDestination.SEARCH)
            assertNull(model.state.value.selectedAlbum)
            assertTrue(model.state.value.albumSongs.isEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun albumListReturningAfterLogoutCannotRestorePrivateMetadata() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            api.onAlbums = { model.logout() }
            model.refresh(); advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, model.state.value.screen)
            assertTrue(model.state.value.albums.isEmpty())
            assertTrue(model.state.value.albumSongs.isEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun albumDetailReturningAfterLogoutCannotReopenTheAlbum() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            api.onDetail = { model.logout() }
            model.openAlbum(api.albumItem); advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, model.state.value.screen)
            assertNull(model.state.value.selectedAlbum)
            assertTrue(model.state.value.albumSongs.isEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun navigationResetsSearch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val player = FakePlayback()
        val model = ClientViewModel(FakeConnections(active(FakeAccountApi(listOf(song)))), player, dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            model.search("a query"); advanceUntilIdle()
            model.navigate(MainDestination.LIBRARY); advanceUntilIdle()
            assertEquals(MainDestination.LIBRARY, model.state.value.destination)
            assertEquals("", model.state.value.query)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }


    @Test fun switchingToAlbumsDuringSongRefreshClearsTheCancelledLoadingState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.LIBRARY)
            var switchedDuringLoad = false
            api.onSongs = {
                if (model.state.value.loading && model.state.value.tab == LibraryTab.CATALOG) {
                    switchedDuringLoad = true
                    model.selectTab(LibraryTab.ALBUMS)
                }
            }
            model.refresh()
            assertTrue(model.state.value.libraryRefreshing)
            advanceUntilIdle()
            assertTrue(switchedDuringLoad)
            assertFalse(model.state.value.loading)
            assertFalse(model.state.value.loadingMore)
            assertFalse(model.state.value.albumsLoading)
            assertTrue(model.state.value.albums.isNotEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun discoverNavigationIsolatesSearchQueryAndFiltersArtistsAlbumsSongs() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song, Song("two", "Second song", artist = "Another", audioUrl = "https://music.example/media/two.mp3")))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.SEARCH)
            model.search("rain"); advanceUntilIdle()
            assertEquals("rain", model.state.value.query)
            model.navigate(MainDestination.DISCOVER); advanceUntilIdle()
            assertEquals(MainDestination.DISCOVER, model.state.value.destination)
            assertEquals("", model.state.value.query)
            model.selectDiscoverLanguage("zh"); advanceUntilIdle()
            assertEquals("zh", model.state.value.discoverLanguage)
            assertEquals("zh", model.state.value.songLanguage)
            assertEquals("zh", model.state.value.albumLanguage)
            assertEquals("zh", api.lastArtistLanguage)
            assertEquals("zh", api.lastSongLanguage)
            assertEquals("zh", api.lastAlbumLanguage)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun discoverLanguageDoesNotFilterSearchSongsAndReturningRestoresDiscoverCatalog() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = FakeAccountApi(listOf(song, Song("two", "Second song", artist = "Another", audioUrl = "https://music.example/media/two.mp3")))
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            model.navigate(MainDestination.DISCOVER); advanceUntilIdle()
            model.selectDiscoverLanguage("zh"); advanceUntilIdle()
            assertEquals("zh", model.state.value.discoverLanguage)
            assertEquals("zh", api.lastSongLanguage)
            model.navigate(MainDestination.SEARCH); advanceUntilIdle()
            model.search("rain"); advanceUntilIdle()
            assertEquals("all", api.lastSongLanguage)
            assertEquals("rain", model.state.value.query)
            model.refreshArtists("Someone"); advanceUntilIdle()
            assertEquals("Someone", model.state.value.artistQuery)
            val requestsBeforeReturning = api.requests
            model.navigate(MainDestination.DISCOVER); advanceUntilIdle()
            assertEquals("", model.state.value.query)
            assertEquals("", model.state.value.artistQuery)
            assertEquals("zh", model.state.value.discoverLanguage)
            assertEquals("zh", model.state.value.songLanguage)
            assertEquals("zh", model.state.value.albumLanguage)
            assertEquals(requestsBeforeReturning, api.requests)
            assertTrue(model.state.value.songs.isNotEmpty())
            assertEquals("zh", api.lastAlbumLanguage)
            assertTrue(model.state.value.artists.isNotEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun playHistorySongInsertsSingleTrackAsNextWithoutReplacingActiveQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val song2 = Song("two", "Second song", audioUrl = "https://music.example/media/two.mp3")
        val song3 = Song("three", "Third song", audioUrl = "https://music.example/media/three.mp3")
        val api = FakeAccountApi(listOf(song, song2, song3))
        val player = FakePlayback()
        val historyScope = CoroutineScope(SupervisorJob() + dispatcher)
        val store = InMemoryPlaybackHistoryStore()
        store.write(
            HistoryIdentity("https://music.example", auth.account.id),
            listOf(
                HistoryEntry("three", "Third song", "", "", 200.0, null, 300),
                HistoryEntry("two", "Second song", "", "", 190.0, null, 200),
                HistoryEntry("one", "First song", "", "", 180.0, null, 100),
            ),
        )
        val repository = PlaybackHistoryRepository(store, historyScope, dispatcher)
        val model = ClientViewModel(FakeConnections(active(api)), player, dispatcher, history = repository)
        try {
            advanceUntilIdle()
            val historyOrder = model.state.value.playHistory.map { it.id }
            assertEquals(listOf("three", "two", "one"), historyOrder)
            player.play(listOf(song, song3), 0)
            val clicked = model.state.value.playHistory[1]
            model.playHistorySong(clicked); advanceUntilIdle()
            assertEquals("two", player.state.value.current?.id)
            assertEquals(listOf("one", "two", "three"), player.state.value.queue.map { it.id })
            assertEquals(1, player.state.value.currentIndex)
        } finally { model.viewModelScope.cancel(); historyScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun playHistorySongStillPlaysClickedTrackWhenOtherHistoryResolutionFails() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val song2 = Song("two", "Second song", audioUrl = "https://music.example/media/two.mp3")
        val song3 = Song("three", "Third song", audioUrl = "https://music.example/media/three.mp3")
        val api = FakeAccountApi(listOf(song, song2, song3))
        val player = FakePlayback()
        val historyScope = CoroutineScope(SupervisorJob() + dispatcher)
        val store = InMemoryPlaybackHistoryStore()
        store.write(
            HistoryIdentity("https://music.example", auth.account.id),
            listOf(
                HistoryEntry("three", "Third song", "", "", 200.0, null, 300),
                HistoryEntry("two", "Second song", "", "", 190.0, null, 200),
                HistoryEntry("one", "First song", "", "", 180.0, null, 100),
            ),
        )
        val repository = PlaybackHistoryRepository(store, historyScope, dispatcher)
        val model = ClientViewModel(FakeConnections(active(api)), player, dispatcher, history = repository)
        try {
            advanceUntilIdle()
            api.failResolveSongs = true
            val clicked = model.state.value.playHistory[1]
            model.playHistorySong(clicked); advanceUntilIdle()
            assertEquals("two", player.state.value.current?.id)
            assertEquals(listOf("two"), player.state.value.queue.map { it.id })
            assertEquals(0, player.state.value.currentIndex)
            assertNull(model.state.value.historyNotice)
        } finally { model.viewModelScope.cancel(); historyScope.cancel(); Dispatchers.resetMain() }
    }

    private fun <T> listen(item: T, event: String, manual: Long = 1L) =
        ListeningRecord(item, System.currentTimeMillis(), manual, manual, System.currentTimeMillis(), event)

    @Test fun homeRejectsUnplayedFavoritesSearchStatsAndLegacyDeviceRows() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val key = HistoryIdentity("https://music.example", auth.account.id)
        val search = SearchHistoryStore(ContinueSearchStorage())
        search.addEntity(key, SearchEntity.fromSong(song))
        val legacy = InMemoryPlaybackHistoryStore().apply {
            write(key, listOf(HistoryEntry(song.id, song.title, "", "", 50.0, null, 100)))
        }
        val api = HistoryApi(song).apply {
            favoritePlaylistSongs = listOf(song)
            allTimeStats = PlayStats(songs = listOf(RankedSong(song, 100, 100)))
        }
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher,
            history = PlaybackHistoryRepository(legacy, backgroundScope, dispatcher), searchHistoryStore = search)
        try {
            advanceUntilIdle()
            assertTrue(model.state.value.continueListeningSongs.isEmpty())
            assertTrue(model.state.value.continueListeningPlaylists.isEmpty())
            assertTrue(model.state.value.playHistory.isEmpty())
            assertTrue(model.state.value.recentSearches.any { it.id == song.id })
            assertTrue(api.requestedStatsDays.all { it == null })
            assertEquals(1, api.historyReads)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun historyProjectsTheRealEntryAndDeletesOnlyTheChosenCategoryWithTheLatestRevision() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = HistoryApi(song).apply {
            favoritePlaylistSongs = listOf(song)
            snapshot = AccountHistory(9, listOf(listen(song, "shared")),
                listOf(listen(Artist("Singer", id = "artist", source = "youtube"), "artist", 2)),
                listOf(listen(ListeningCollection("playlist", "fav-id", "Likes"), "shared", 2),
                    listen(ListeningCollection("album", "album", "Album"), "album")))
        }
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            val ui = model.state.value
            assertEquals(listOf(song.id), ui.playHistory.map { it.id })
            assertEquals("youtube", ui.visitedArtists.single().toArtist().source)
            assertEquals(listOf("artist"), ui.continueListeningArtists.map { it.id })
            assertEquals(listOf("fav-id"), ui.continueListeningPlaylists.map { it.id })
            assertTrue(ui.continueListeningSongs.isEmpty())
            assertEquals(2, ui.playedCollections.size)
            assertTrue(ui.accountHistorySynced)
            val mutation = ui.libraryMutationVersion
            model.removeVisitedArtist(ui.visitedArtists.single().key)
            advanceUntilIdle()
            assertTrue(model.state.value.visitedArtists.isEmpty())
            model.removePlayedCollection(ui.playedCollections.first { it.id == "album" }.key)
            advanceUntilIdle()
            assertEquals("fav-id", model.state.value.playedCollections.single().id)
            model.clearPlayedCollections()
            advanceUntilIdle()
            assertEquals(listOf(song.id), model.state.value.continueListeningSongs.map { it.id })
            assertFalse(model.removeHistorySongs(listOf("")))
            assertTrue(model.removeHistorySongs(listOf(song.id, song.id)))
            assertFalse(model.removeHistorySongs(listOf(song.id)))
            advanceUntilIdle()
            assertTrue(model.state.value.playHistory.isEmpty())
            assertTrue(model.state.value.continueListeningSongs.isEmpty())
            assertNull(model.state.value.homeHistoryPreviewSong)
            assertEquals(mutation + 4, model.state.value.libraryMutationVersion)
            assertEquals(listOf(
                Triple(HistoryKind.ARTIST, listOf("artist"), 9L), Triple(HistoryKind.ALBUM, listOf("album"), 10L),
                Triple(HistoryKind.COLLECTION, null, 11L), Triple(HistoryKind.TRACK, listOf(song.id), 12L),
            ), api.deletes)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun staleHistoryDeletionRefreshesOnceAndFailedReadsKeepTheGoodBatch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val next = song.copy(id = "next")
        val api = HistoryApi(song).apply { snapshot = AccountHistory(4, listOf(listen(song, "a"))) }
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            api.snapshot = AccountHistory(5, listOf(listen(next, "b")))
            model.clearHistory()
            advanceUntilIdle()
            assertTrue(model.state.value.libraryMutationConflict)
            assertEquals(0L, model.state.value.libraryMutationVersion)
            assertEquals(1, api.deletes.size)
            assertEquals(2, api.historyReads)
            assertEquals(listOf(next.id), model.state.value.continueListeningSongs.map { it.id })
            api.failHistory = true
            model.refreshHome()
            advanceUntilIdle()
            assertEquals(3, api.historyReads)
            assertEquals(listOf(next.id), model.state.value.continueListeningSongs.map { it.id })
            assertEquals(listOf(next.id), model.state.value.playHistory.map { it.id })
            api.failHistory = false
            api.snapshot = AccountHistory(6)
            model.refreshHome()
            advanceUntilIdle()
            assertTrue(model.state.value.playHistory.isEmpty())
            assertTrue(model.state.value.continueListeningSongs.isEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun aQualifiedPlayUpdatesHistoryButKeepsTheHomeBatchUntilRefreshAndLateAcknowledgementCannotUndoClear() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = HistoryApi(song).apply { snapshot = AccountHistory(7, listOf(listen(song, "first"))) }
        val connection = active(api)
        val events = PlayEventRepository(JsonPlayEventStore(ContinueSearchStorage()), backgroundScope, dispatcher)
        val model = ClientViewModel(FakeConnections(connection), FakePlayback(), dispatcher, playEvents = events)
        try {
            events.bind(HistoryIdentity("https://music.example", auth.account.id), connection) { true }
            runCurrent()
            val next = song.copy(id = "next")
            val playlist = PlaylistSummary("mix", "Mixtape", "regular", songCount = 1)
            model.playCollectionSongs(playlist.listeningOrigin(), listOf(next), 0, false)
            runCurrent()
            assertEquals(listOf(song.id), model.state.value.playHistory.map { it.id })
            events.record(next, ListeningMode.MANUAL, playlist.listeningOrigin())
            runCurrent()
            assertEquals(listOf(next.id, song.id), model.state.value.playHistory.map { it.id })
            assertEquals(listOf(song.id), model.state.value.continueListeningSongs.map { it.id })
            model.clearHistory()
            runCurrent()
            assertTrue(model.state.value.playHistory.isEmpty())
            events.flush()
            runCurrent()
            assertTrue(events.pending.value.isEmpty())
            assertTrue(model.state.value.playHistory.isEmpty())
            assertTrue(model.state.value.continueListeningSongs.isEmpty())
            assertEquals(1, api.historyReads)
            events.record(next, ListeningMode.MANUAL)
            runCurrent()
            assertEquals(listOf(next.id), model.state.value.playHistory.map { it.id })
        } finally { events.clear(); model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun aLateHistoryResponseCannotRepopulateAReplacementAccount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val oldApi = HistoryApi(song).apply { snapshot = AccountHistory(4, listOf(listen(song, "old"))) }
        val connections = FakeConnections(active(oldApi))
        lateinit var model: ClientViewModel
        oldApi.onHistory = { model.logout() }
        model = ClientViewModel(connections, FakePlayback(), dispatcher)
        try {
            advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, model.state.value.screen)
            assertTrue(model.state.value.continueListeningSongs.isEmpty())
            val replacement = song.copy(id = "new-account-song")
            val newApi = HistoryApi(replacement).apply { snapshot = AccountHistory(1, listOf(listen(replacement, "new"))) }
            connections.current = active(newApi).copy(auth = auth.copy(account = Account("other-account", "other", "Other")))
            model.login("https://music.example", "other", "password")
            advanceUntilIdle()
            assertEquals(listOf(replacement.id), model.state.value.continueListeningSongs.map { it.id })
            assertEquals(listOf(replacement.id), model.state.value.playHistory.map { it.id })
            assertTrue(newApi.resolveRequests.isEmpty())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun playbackPositionFlowUpdatesWithoutReEmittingUiState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val progressFlow = MutableStateFlow(0L)
        val player = object : PlaybackGateway by FakePlayback() {
            override val state = MutableStateFlow(PlaybackSnapshot(current = song, queue = listOf(song), currentIndex = 0, playing = true, durationMs = 180_000L))
            override val positionMsFlow = progressFlow
        }
        val saved = SavedStateHandle()
        val model = ClientViewModel(
            FakeConnections(active(FakeAccountApi(listOf(song)))),
            player,
            dispatcher,
            savedStateHandle = saved,
        )
        try {
            advanceUntilIdle()
            val savedSnapshot = saved.get<ArrayList<String>>(ClientNavigationState.KEY)
            assertNotNull(savedSnapshot)
            var uiEmissions = 0
            val collector = launch(dispatcher) {
                var first = true
                model.state.collect {
                    if (first) first = false else uiEmissions++
                }
            }
            advanceUntilIdle()
            val emissionsBeforeTicks = uiEmissions
            progressFlow.value = 250L; advanceUntilIdle()
            progressFlow.value = 500L; advanceUntilIdle()
            progressFlow.value = 1200L; advanceUntilIdle()
            assertEquals(1200L, model.playbackPositionMs.value)
            assertEquals(emissionsBeforeTicks, uiEmissions)
            assertEquals(savedSnapshot, saved.get<ArrayList<String>>(ClientNavigationState.KEY))
            collector.cancel()
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun navigateSkipsRedundantHomeLibraryRefetchAndRestoresDiscoverAfterSearch() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val extraSongs = listOf(
            song,
            song.copy(id = "two", title = "Blue hour", language = "en"),
        )
        val api = FakeAccountApi(extraSongs).apply {
            favoritePlaylistSongs = listOf(song)
        }
        val model = ClientViewModel(
            FakeConnections(active(api)),
            FakePlayback(),
            dispatcher,
        )
        try {
            advanceUntilIdle()
            val initialSongRequests = api.requests
            val initialPlaylistRequests = api.playlistsRequests
            val initialPlaylistDetailRequests = api.playlistDetailRequests
            assertTrue(initialSongRequests >= 1)
            assertTrue(initialPlaylistRequests >= 1)
            assertTrue(initialPlaylistDetailRequests >= 1)

            // Switching HOME -> LIBRARY -> HOME should not trigger redundant catalog/playlist/favorites fetches.
            model.navigate(MainDestination.LIBRARY)
            advanceUntilIdle()
            model.navigate(MainDestination.HOME)
            advanceUntilIdle()
            assertEquals(initialSongRequests, api.requests)
            assertEquals(initialPlaylistRequests, api.playlistsRequests)
            assertEquals(initialPlaylistDetailRequests, api.playlistDetailRequests)

            // Searching in SEARCH then leaving for the first DISCOVER visit clears the query.
            model.navigate(MainDestination.SEARCH)
            advanceUntilIdle()
            model.search("rain")
            advanceUntilIdle()
            assertEquals("rain", model.state.value.query)
            val beforeLeaveSearch = api.requests

            model.navigate(MainDestination.DISCOVER)
            advanceUntilIdle()
            assertEquals("", model.state.value.query)
            assertEquals(MainDestination.DISCOVER, model.state.value.destination)
            assertTrue(api.requests > beforeLeaveSearch)

            // Changing subpage song/album language inside DISCOVER then tapping DISCOVER tab again
            // must resync songLanguage and albumLanguage back to discoverLanguage.
            model.selectDiscoverLanguage("zh")
            advanceUntilIdle()
            model.selectSongLanguage("en")
            advanceUntilIdle()
            assertEquals("en", model.state.value.songLanguage)
            assertEquals("zh", model.state.value.discoverLanguage)
            val beforeSyncDiscover = api.requests
            model.navigate(MainDestination.DISCOVER)
            advanceUntilIdle()
            assertEquals("zh", model.state.value.songLanguage)
            assertEquals("zh", model.state.value.albumLanguage)
            assertEquals(beforeSyncDiscover, api.requests)

            // Entering LibraryTab.FAVORITES then calling navigate(LIBRARY) must exit back to CATALOG.
            model.navigate(MainDestination.LIBRARY)
            advanceUntilIdle()
            model.selectTab(LibraryTab.FAVORITES)
            advanceUntilIdle()
            assertEquals(LibraryTab.FAVORITES, model.state.value.tab)
            model.navigate(MainDestination.LIBRARY)
            advanceUntilIdle()
            assertEquals(LibraryTab.CATALOG, model.state.value.tab)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun homeUsesOneRecentPageAndReconcilesOnlyWhenTheObservedRevisionChanges() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val zh = (1..8).map { song.copy(id = "zh-$it", language = "zh") }
        val en = (1..4).map { song.copy(id = "en-$it", language = "en") }
        val untagged = (1..4).map { song.copy(id = "u-$it", language = "") }
        val api = object : FakeAccountApi(zh + en + untagged) {
            var catalogRevision = 1L
            var checks = 0
            var recentReads = 0
            var artistMapReads = 0
            var failRecent = false
            val statReads = mutableListOf<Boolean>()
            override fun syncState(): AccountSyncState = AccountSyncState(catalogRevision, 1).also { checks++ }
            override fun artistGroups(): ArtistGroupList = ArtistGroupList(catalogRevision,
                listOf(ArtistGroup(id = "art_grp_1", name = "Group $catalogRevision"))).also { artistMapReads++ }
            override fun recentLibrarySongs(): SongPage {
                recentReads++
                if (failRecent) throw ApiFailure(Failure.REQUEST)
                return SongPage(untagged + en + zh, 16, false)
            }
            override fun languageCounts(includeUntagged: Boolean): Map<String, Int> = error("Unexpected language counts")
            override fun playStats(limit: Int, summaryOnly: Boolean): PlayStats {
                statReads += summaryOnly
                return PlayStats(summaryOnly = summaryOnly)
            }
            override fun playStats(limit: Int, summaryOnly: Boolean, days: Int?) = PlayStats(summaryOnly = summaryOnly)
            override fun songs(query: String, offset: Int, language: String, sort: String): SongPage {
                val filtered = when (language) {
                    "all" -> zh + en + untagged
                    "untagged" -> untagged
                    "zh" -> zh
                    "en" -> en
                    else -> emptyList()
                }
                val slice = filtered.drop(offset).take(50)
                return SongPage(slice, offset + slice.size, offset + slice.size < filtered.size)
            }
        }
        var time = 1_000_000L
        val model = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher, accountSyncClock = { time })
        try {
            advanceUntilIdle()
            val homeIds = model.state.value.homeLibrarySongs.map { it.id }
            assertEquals((untagged + en + zh).map { it.id }, homeIds)
            assertEquals(1, api.recentReads)
            assertEquals(listOf(true), api.statReads)
            assertEquals("Group 1", model.state.value.artistGroups.single().name)
            assertEquals(1L, model.state.value.artistGroupsRevision)
            model.navigate(MainDestination.LIBRARY)
            model.navigate(MainDestination.HOME)
            advanceUntilIdle()
            assertEquals(1, api.checks)
            assertEquals(1, api.recentReads)

            model.selectSongLanguage("en")
            advanceUntilIdle()
            assertEquals(en.map { it.id }, model.state.value.songs.map { it.id })
            assertEquals(homeIds, model.state.value.homeLibrarySongs.map { it.id })

            time += 5 * 60_000L
            model.onForegroundResume()
            advanceUntilIdle()
            assertEquals(2, api.checks)
            assertEquals(1, api.recentReads)
            assertEquals(1, api.artistMapReads)

            api.catalogRevision++
            time += 5 * 60_000L
            model.onForegroundResume()
            advanceUntilIdle()
            assertEquals(2, api.recentReads)
            assertEquals(2, api.artistMapReads)
            assertEquals("Group 2", model.state.value.artistGroups.single().name)
            assertEquals(2L, model.state.value.artistGroupsRevision)

            api.failRecent = true
            model.refreshHome()
            advanceUntilIdle()
            assertEquals(3, api.recentReads)
            assertEquals(homeIds, model.state.value.homeLibrarySongs.map { it.id })
            assertFalse(model.state.value.homeRefreshing)
            assertNotNull(model.state.value.homeRefreshNotice)
            assertTrue(api.statReads.all { it })

            model.refreshPlayStats()
            advanceUntilIdle()
            assertEquals(false, api.statReads.last())
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun playlistSortPreferencePersistsPerAccountAndBatchFavoritesRequireRealSuccess() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val storage = ContinueSearchStorage()
        val prefs = JsonPlaylistPreferencesStore(storage)
        val fav = PlaylistSummary("fav-id", "Favorites", "favorite", songCount = 1, revision = 1, updatedAt = 100)
        val p1 = PlaylistSummary("p1", "Zebra", "regular", songCount = 10, revision = 1, updatedAt = 300)
        val p2 = PlaylistSummary("p2", "Alpha", "regular", songCount = 2, revision = 1, updatedAt = 200)
        val failAdd = mutableListOf(true)
        val api = object : FakeAccountApi(listOf(song, song.copy(id = "two"))) {
            init { favoritePlaylistSongs = listOf(song) }
            override fun playlists() = listOf(fav, p1, p2)
            override fun playlistShelf() = PlaylistShelf(1, items = listOf(ShelfItem("fav-id"), ShelfItem("p1"), ShelfItem("p2")))
            override fun addPlaylistSongs(targets: List<PlaylistTarget>, songIds: List<String>): PlaylistAddResult {
                if (failAdd.first()) throw ApiFailure(Failure.NETWORK)
                return PlaylistAddResult(
                    outcome = "applied",
                    results = targets.map { PlaylistTargetResult(it.playlistId, "applied", addedSongIds = songIds, revision = 2) },
                    affectedPlaylistIds = targets.map { it.playlistId },
                )
            }
        }
        val model = ClientViewModel(
            FakeConnections(active(api)),
            FakePlayback(),
            dispatcher,
            playlistPreferences = prefs,
        )
        try {
            advanceUntilIdle()
            model.selectPlaylistSort(PlaylistSortMode.NAME)
            advanceUntilIdle()
            assertEquals(PlaylistSortMode.NAME, model.state.value.playlistSortMode)
            assertEquals(
                listOf("p2", "fav-id", "p1"),
                sortPlaylists(model.state.value.playlists, model.state.value.playlistSortMode, model.state.value.playlistShelf).map { it.id },
            )
            assertEquals(PlaylistSortMode.NAME, prefs.readSortMode(HistoryIdentity("https://music.example", "account-one")))

            model.selectPlaylistSongSort(PlaylistSongSortMode.DURATION)
            assertEquals(PlaylistSongSortMode.DURATION, model.state.value.playlistSongSort)

            val versionBefore = model.state.value.libraryMutationVersion
            model.addFavorites(listOf(song.copy(id = "two")))
            advanceUntilIdle()
            assertEquals(versionBefore, model.state.value.libraryMutationVersion)
            assertNotNull(model.state.value.libraryMutationNotice)
            assertNull(model.state.value.playbackFeedback)

            failAdd[0] = false
            model.addFavorites(listOf(song.copy(id = "two")))
            advanceUntilIdle()
            assertEquals(versionBefore + 1, model.state.value.libraryMutationVersion)
            assertEquals(PlaybackFeedbackKind.FAVORITED_BATCH, model.state.value.playbackFeedback?.kind)
        } finally { model.viewModelScope.cancel(); Dispatchers.resetMain() }
    }

    @Test fun coldRestoreToSearchDetailThenNavigateHomeLoadsHomeLibrarySongs() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val enSong = song.copy(id = "en-1", title = "English Song", language = "en")
        val zhSong = song.copy(id = "zh-1", title = "Chinese Song", language = "zh")
        val album = Album("alb-restore", "Night", "Artist")
        val api = object : FakeAccountApi(listOf(enSong, zhSong)) {
            override fun languageCounts(includeUntagged: Boolean): Map<String, Int> = mapOf("en" to 1, "zh" to 1)
            override fun songs(query: String, offset: Int, language: String, sort: String): SongPage {
                val filtered = when (language) {
                    "en" -> listOf(enSong)
                    "zh" -> listOf(zhSong)
                    else -> listOf(enSong, zhSong)
                }
                return SongPage(filtered, filtered.size, false)
            }
            override fun album(id: String) = AlbumDetail(album, listOf(enSong))
        }
        val handle = SavedStateHandle()
        val first = ClientViewModel(FakeConnections(active(api)), FakePlayback(), dispatcher, savedStateHandle = handle)
        var second: ClientViewModel? = null
        try {
            advanceUntilIdle()
            first.navigate(MainDestination.SEARCH)
            first.openAlbum(album)
            advanceUntilIdle()
            first.saveNavigationState()
            val saved = ArrayList(handle.get<ArrayList<String>>(ClientNavigationState.KEY)!!)
            first.viewModelScope.cancel()

            second = ClientViewModel(
                FakeConnections(active(api)),
                FakePlayback(),
                dispatcher,
                savedStateHandle = SavedStateHandle(mapOf(ClientNavigationState.KEY to saved)),
            )
            advanceUntilIdle()
            assertEquals(MainDestination.SEARCH, second.state.value.destination)
            assertEquals("alb-restore", second.state.value.selectedAlbum?.id)
            assertTrue(second.state.value.homeLibrarySongs.isEmpty())

            second.navigate(MainDestination.HOME)
            advanceUntilIdle()
            assertEquals(MainDestination.HOME, second.state.value.destination)
            assertEquals(setOf("en-1", "zh-1"), second.state.value.homeLibrarySongs.map { it.id }.toSet())
        } finally {
            first.viewModelScope.cancel()
            second?.viewModelScope?.cancel()
            Dispatchers.resetMain()
        }
    }

    private fun active(api: AccountApi) = ActiveConnection(
        SessionNetwork(InstanceAddress.parse("https://music.example")), api, auth)
}

private class HistoryApi(song: Song) : FakeAccountApi(listOf(song)) {
    var snapshot = AccountHistory(0)
    var historyReads = 0
    var failHistory = false
    var onHistory: (() -> Unit)? = null
    val deletes = mutableListOf<Triple<HistoryKind, List<String>?, Long>>()
    override fun syncState() = AccountSyncState(1, 1, historyRevision = snapshot.revision)
    override fun accountHistory(): AccountHistory {
        historyReads++
        onHistory?.invoke()
        if (failHistory) throw ApiFailure(Failure.NETWORK)
        return snapshot
    }
    override fun submitPlayEvents(events: List<PlayEvent>) =
        PlayEventReceipt(0, events.map { it.eventId }, historyRevision = snapshot.revision)
    override fun removeAccountHistory(kind: HistoryKind, ids: List<String>?, expectedRevision: Long): AccountHistory {
        deletes += Triple(kind, ids, expectedRevision)
        if (expectedRevision != snapshot.revision) throw ApiFailure(Failure.REQUEST, 409, "REVISION_CONFLICT")
        snapshot = snapshot.copy(
            revision = expectedRevision + 1,
            tracks = snapshot.tracks.filterNot { kind == HistoryKind.TRACK && (ids == null || it.item.id in ids) },
            artists = snapshot.artists.filterNot { kind == HistoryKind.ARTIST && (ids == null || it.item.id in ids) },
            collections = snapshot.collections.filterNot {
                kind == HistoryKind.COLLECTION || it.item.kind == kind.wire && (ids == null || it.item.id in ids)
            },
        )
        return snapshot
    }
}

private open class FakeAccountApi(private val songs: List<Song>) : AccountApi {
    var requests = 0
    var fail = false
    var failResolveSongs = false
    val resolveRequests=mutableListOf<List<String>>()
    var onResolve:(()->Unit)?=null
    var failRecentStats = false
    var allTimeStats = PlayStats()
    var recentStats = PlayStats(summaryOnly = true)
    var favoritePlaylistSongs: List<Song> = emptyList()
    val requestedStatsDays = mutableListOf<Int?>()
    var lastQuery = ""
    var lastOffset = 0
    var lastSongLanguage = "all"
    var lastAlbumLanguage = "all"
    var lastArtistLanguage = "all"
    val songRequests = mutableListOf<Pair<String, Int>>()
    var onSongs: (() -> Unit)? = null
    override fun songs(query: String, offset: Int): SongPage {
        requests++; lastQuery = query; lastOffset = offset
        songRequests += query to offset
        onSongs?.invoke()
        if (fail) throw ApiFailure(Failure.NETWORK)
        return SongPage(songs, offset + 50, true)
    }
    override fun songs(query: String, offset: Int, language: String, sort: String): SongPage {
        lastSongLanguage = language
        return songs(query, offset)
    }
    override fun song(id: String): Song {
        return songs.firstOrNull { it.id == id } ?: throw ApiFailure(Failure.REQUEST)
    }
    override fun resolveSongs(ids: List<String>): List<Song> {
        resolveRequests += ids.toList()
        onResolve?.invoke()
        if (failResolveSongs) throw ApiFailure(Failure.NETWORK)
        return ids.mapNotNull { id -> songs.firstOrNull { it.id == id } }
    }
    override fun artists(query: String, offset: Int, language: String): ArtistPage {
        lastArtistLanguage = language
        return ArtistPage(listOf(Artist("FlareTune", songs.size, 1)), 0, false, 1)
    }
    override fun artistGroups() = ArtistGroupList(0)
    override fun randomSongs(limit: Int, exclude: List<String>) = songs.filterNot { it.id in exclude }.take(limit)
    override fun favorites(): List<Song> {
        requests++
        if (fail) throw ApiFailure(Failure.NETWORK)
        return songs
    }
    var playlistsRequests = 0
    var playlistDetailRequests = 0
    override fun playlists(): List<PlaylistSummary> {
        playlistsRequests++
        return if (favoritePlaylistSongs.isEmpty()) emptyList() else {
            listOf(PlaylistSummary("fav-id", "Liked", "favorite", songCount = favoritePlaylistSongs.size, revision = 1))
        }
    }
    override fun playlist(id: String): PlaylistDetail {
        playlistDetailRequests++
        if (id != "fav-id" || favoritePlaylistSongs.isEmpty()) throw ApiFailure(Failure.REQUEST)
        return PlaylistDetail(
            PlaylistSummary("fav-id", "Liked", "favorite", songCount = favoritePlaylistSongs.size, revision = 1),
            favoritePlaylistSongs.mapIndexed { index, item -> PlaylistSong(item, index) },
        )
    }
    override fun playStats(limit: Int, summaryOnly: Boolean): PlayStats = playStats(limit, summaryOnly, null)
    override fun playStats(limit: Int, summaryOnly: Boolean, days: Int?): PlayStats {
        requestedStatsDays += days
        if (days != null) {
            if (failRecentStats) throw ApiFailure(Failure.REQUEST)
            return recentStats
        }
        return allTimeStats
    }

    val albumItem = Album("album-one", "Evening", "FlareTune", trackCount = 3)
    var onAlbums: (() -> Unit)? = null
    var onDetail: (() -> Unit)? = null
    override fun albums(offset: Int): AlbumPage {
        onAlbums?.invoke()
        if (fail) throw ApiFailure(Failure.NETWORK)
        return AlbumPage(listOf(albumItem), offset + 20, false)
    }
    override fun albums(offset: Int, language: String): AlbumPage {
        lastAlbumLanguage = language
        return albums(offset)
    }
    override fun album(id: String): AlbumDetail {
        onDetail?.invoke()
        if (fail) throw ApiFailure(Failure.NETWORK)
        return AlbumDetail(albumItem, (0..2).map { songs.first().copy(id = "album-track-" + it) })
    }
    override fun changePassword(current: String, replacement: String) = Unit
    override fun logout() = Unit
}

private class FakeConnections(override var current: ActiveConnection?) : Connections {
    override val invalidations = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 1)
    override val lastOrigin = "https://music.example"
    var logoutGate: CompletableDeferred<Unit>? = null
    override suspend fun restore() = current
    override suspend fun login(address: String, username: String, password: String) = current!!
    override suspend fun changePassword(current: String, replacement: String) { this.current = null }
    override suspend fun logout() { current = null; logoutGate?.await() }
}

private class FakePlayback : PlaybackGateway {
    override val state = MutableStateFlow(PlaybackSnapshot())
    override val imageLoader: ImageLoader? = null
    var connected = 0
    override suspend fun connect(connection: ActiveConnection) { connected++ }
    override fun play(songs: List<Song>, index: Int) { state.value = PlaybackSnapshot(current = songs[index], queue = songs, currentIndex = index, playing = true) }
    override fun playSingleAsNext(song: Song): Boolean {
        val snap = state.value
        if (snap.queue.isEmpty() || snap.currentIndex !in snap.queue.indices) {
            play(listOf(song), 0)
            return true
        }
        val insertIndex = snap.currentIndex + 1
        val nextQueue = snap.queue.toMutableList().apply { add(insertIndex, song) }
        state.value = snap.copy(current = song, queue = nextQueue, currentIndex = insertIndex, playing = true)
        return true
    }
    override fun stopAndClear() { state.value = PlaybackSnapshot() }
    override fun togglePlay() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun select(index: Int) {}
    override fun retry() {}
    override fun release() {}
}

private class ContinueSearchStorage:HistoryStorage {
    private val values=mutableMapOf<String,String>()
    override fun read(key:String)=values[key]
    override fun write(key:String,value:String) { values[key]=value }
    override fun remove(key:String) { values.remove(key) }
}
