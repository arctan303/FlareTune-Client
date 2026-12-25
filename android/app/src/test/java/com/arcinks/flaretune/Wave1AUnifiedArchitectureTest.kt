package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.*
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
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
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
class Wave1AUnifiedArchitectureTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun sameTitleAndSourceIdAcrossDifferentSourcesKeepDistinctOpaqueIdsEverywhere() {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("::1").build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        val base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
        try {
            val api = FlareTuneApi(network)
            server.enqueue(jsonResponse(JSONObject().put("ok", true).put("data", JSONObject()
                .put("authenticated", true).put("mustChangePassword", false).put("csrfToken", "csrf-1")
                .put("user", JSONObject().put("accountId", "acc-1").put("username", "listener"))))
                .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=${"A".repeat(43)}; Path=/; Secure; HttpOnly"))
            api.login("listener", "secret")
            server.takeRequest(5, TimeUnit.SECONDS)

            // Two tracks from different sources sharing identical title, artist, album, and provider sourceId.
            val localTrack = JSONObject().put("id", "trk_local_01").put("source", "local").put("sourceId", "shared-raw-1")
                .put("title", "Night Echo").put("artist", "Same Artist").put("album", "Same Album").put("duration", 200.0)
                .put("mediaUrl", "/media/tracks/trk_local_01").put("recordingVersion", "v1:loc")
                .put("artistId", "art_local_1").put("albumId", "alb_local_1")
                .put("artists", JSONArray().put(JSONObject().put("id", "art_local_1").put("name", "Same Artist")))
                .put("capabilities", JSONObject().put("stream", true).put("seek", true).put("cacheable", true).put("offline", true))
                .put("availability", JSONObject().put("status", "available"))
            val externalTrack = JSONObject().put("id", "trk_kugou_01").put("source", "kugou").put("sourceId", "shared-raw-1")
                .put("title", "Night Echo").put("artist", "Same Artist").put("album", "Same Album").put("duration", 200.0)
                .put("mediaUrl", "/media/tracks/trk_kugou_01").put("recordingVersion", "v1:ext")
                .put("artistId", "art_kugou_1").put("albumId", "alb_kugou_1")
                .put("artists", JSONArray().put(JSONObject().put("id", "art_kugou_1").put("name", "Same Artist")))
                .put("capabilities", JSONObject().put("stream", true).put("seek", true).put("cacheable", false).put("offline", false))
                .put("availability", JSONObject().put("status", "available"))

            server.enqueue(jsonResponse(JSONObject().put("ok", true).put("data", JSONObject()
                .put("tracks", JSONArray().put(localTrack).put(externalTrack))
                .put("hasMore", false))))
            val page = api.songs("Night Echo", 0)
            assertEquals(listOf("trk_local_01", "trk_kugou_01"), page.songs.map { it.id })
            assertEquals("art_local_1", page.songs[0].relatedArtists().single().id)
            assertEquals("art_kugou_1", page.songs[1].relatedArtists().single().id)
            assertEquals("alb_local_1", page.songs[0].relatedAlbum()!!.id)
            assertEquals("alb_kugou_1", page.songs[1].relatedAlbum()!!.id)

            // Same title/sourceId also stay distinct across buildContinueListeningMix.
            val mix = buildContinueListeningMix(
                AccountHistory(3, page.songs.map { ListeningRecord(it, 1000, 3, 1, 1000, it.id) }),
                emptyList(), now = 1001,
            )
            assertEquals(setOf("trk_local_01", "trk_kugou_01"), mix.songs.map { it.id }.toSet())
        } finally {
            network.retire()
            server.shutdown()
            base.dispatcher.executorService.shutdownNow()
            base.connectionPool.evictAll()
        }
    }

    @Test
    fun hidingSourceStillAllowsOpeningDetailsFavoritingSavingAndPlaying() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val hiddenSong = Song(
            id = "trk_hidden_1",
            title = "Hidden Source Song",
            artist = "Opaque Artist",
            album = "Opaque Album",
            durationSeconds = 180.0,
            audioUrl = "https://music.example/media/tracks/trk_hidden_1",
            source = null,
            artists = listOf(SongArtist("art_opaque_1", "Opaque Artist")),
            artistId = "art_opaque_1",
            albumId = "alb_opaque_1",
        )
        val favSummary = PlaylistSummary("fav-1", "Favorites", "favorite", songCount = 0, revision = 1)
        val api = HiddenSourceApi(hiddenSong, favSummary)
        val playback = RecordingPlayback()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val connection = ActiveConnection(network, api, AuthSession(Account("acc-1", "listener", "Listener"), "csrf", false))
        val model = ClientViewModel(StubConnections(connection), playback, dispatcher)
        try {
            advanceUntilIdle()
            model.openArtist(hiddenSong.relatedArtists().single())
            advanceUntilIdle()
            assertEquals("art_opaque_1", model.state.value.selectedArtist?.id)
            assertEquals(listOf("trk_hidden_1"), model.state.value.artistSongs.map { it.id })
            model.closeArtist()

            model.openAlbum(hiddenSong.relatedAlbum()!!)
            advanceUntilIdle()
            assertEquals("alb_opaque_1", model.state.value.selectedAlbum?.id)
            assertEquals(listOf("trk_hidden_1"), model.state.value.albumSongs.map { it.id })

            val albumRef = model.state.value.selectedAlbum!!.libraryRef()
            assertNull(albumRef.source)
            model.setLibraryItemSaved(albumRef, true)
            advanceUntilIdle()
            assertTrue(model.state.value.personalLibrary!!.hasItem(albumRef))

            model.toggleFavorite(hiddenSong)
            advanceUntilIdle()
            assertTrue("trk_hidden_1" in model.state.value.favoriteSongIds)

            model.playSong(hiddenSong)
            advanceUntilIdle()
            assertEquals("trk_hidden_1", playback.played.single().first.single().id)
        } finally {
            model.viewModelScope.cancel()
            network.retire()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun unavailableTracksStayVisibleWithReadableStatusAndResumeWhenRecovered() {
        val disabled = Song(
            id = "trk_disabled",
            title = "Disabled Track",
            artist = "Artist A",
            audioUrl = "",
            capabilities = TrackCapabilities(stream = false, seek = false, cacheable = false, offline = false),
            availability = TrackAvailability(AvailabilityStatus.SOURCE_DISABLED, "SOURCE_DISABLED"),
        )
        val authExpired = Song(
            id = "trk_auth",
            title = "Auth Expired Track",
            artist = "Artist B",
            audioUrl = "",
            capabilities = TrackCapabilities(stream = false, seek = false, cacheable = false, offline = false),
            availability = TrackAvailability(AvailabilityStatus.AUTH_EXPIRED, "SOURCE_AUTH_EXPIRED"),
        )
        val playlist = PlaylistSummary("pl-1", "Mixed Playlist", "regular", songCount = 2, revision = 1)
        val initialState = ClientUiState(
            screen = ClientScreen.LIBRARY,
            destination = MainDestination.LIBRARY,
            selectedPlaylist = playlist,
            selectedPlaylistEntries = listOf(PlaylistSong(disabled, 0), PlaylistSong(authExpired, 1)),
            playlistSongs = emptyList(),
            playlists = listOf(playlist),
        )
        val uiState = mutableStateOf(initialState)
        val played = mutableListOf<Song>()
        val actions = object : ClientActions by noOpActions {
            override fun playPlaylistSong(playlistId: String, song: Song) {
                played += song
            }
        }
        rule.setContent { FlareTuneTheme { ClientApp(uiState.value, actions) } }

        val disabledText = rule.activity.getString(R.string.ft_availability_source_disabled)
        val authExpiredText = rule.activity.getString(R.string.ft_availability_auth_expired)
        rule.onNodeWithTag("playlist_song_trk_disabled").assertIsDisplayed().assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, disabledText))
        rule.onNodeWithTag("playlist_song_trk_auth").assertIsDisplayed().assertIsNotEnabled()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, authExpiredText))
        // 与 Web 一致：只置灰、不显示常驻原因文案，副标题保留歌手；原因仅进无障碍语义。
        rule.onNodeWithText(disabledText, substring = true).assertDoesNotExist()
        rule.onNodeWithText(authExpiredText, substring = true).assertDoesNotExist()
        rule.onNodeWithText("Artist A", substring = true).assertIsDisplayed()

        // Source recovers: same opaque track id becomes playable in-place.
        val recovered = disabled.copy(
            audioUrl = "https://music.example/media/tracks/trk_disabled",
            capabilities = TrackCapabilities(stream = true, seek = true, cacheable = false, offline = false),
            availability = TrackAvailability(AvailabilityStatus.AVAILABLE),
        )
        rule.runOnUiThread {
            uiState.value = uiState.value.copy(
                selectedPlaylistEntries = listOf(PlaylistSong(recovered, 0), PlaylistSong(authExpired, 1)),
                playlistSongs = listOf(recovered),
            )
        }
        rule.onNodeWithTag("playlist_song_trk_disabled").assertIsDisplayed().assertIsEnabled().performClick()
        rule.runOnIdle {
            assertEquals(listOf("trk_disabled"), played.map { it.id })
        }
    }

    private fun jsonResponse(body: JSONObject) = MockResponse()
        .setHeader("Content-Type", "application/json")
        .setBody(body.toString())

    private class HiddenSourceApi(
        private val track: Song,
        private val favorite: PlaylistSummary,
    ) : AccountApi {
        private val favIds = mutableListOf<String>()
        private val saved = mutableListOf<LibraryItem>()
        private var revision = 1L

        override fun songs(query: String, offset: Int) = SongPage(listOf(track), 1, false)
        override fun favorites() = favIds.map { track }
        override fun albums(offset: Int) = AlbumPage(emptyList(), 0, false)
        override fun album(id: String) = AlbumDetail(Album(id, track.album, track.artist), listOf(track))
        override fun artist(name: String, offset: Int) =
            ArtistDetail(Artist(track.artist, id = name, songCount = 1), listOf(track), 1, false)
        override fun playlists() = listOf(favorite.copy(songCount = favIds.size, revision = revision))
        override fun playlist(id: String) = PlaylistDetail(
            favorite.copy(songCount = favIds.size, revision = revision),
            favIds.mapIndexed { idx, _ -> PlaylistSong(track, idx) },
        )
        override fun playlistShelf() = PlaylistShelf(revision, items = listOf(ShelfItem(favorite.id)))
        override fun personalLibrary() = PersonalLibrary(revision, saved.toList())
        override fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean): PersonalLibrary {
            revision++
            if (saved && this.saved.none { it.ref.key == ref.key }) {
                this.saved += LibraryItem(ref, track.album, track.artist, null, 1L)
            } else if (!saved) {
                this.saved.removeAll { it.ref.key == ref.key }
            }
            return PersonalLibrary(revision, this.saved.toList())
        }
        override fun addPlaylistSongs(targets: List<PlaylistTarget>, songIds: List<String>): PlaylistAddResult {
            revision++
            songIds.forEach { if (it !in favIds) favIds += it }
            return PlaylistAddResult("applied", targets.map { PlaylistTargetResult(it.playlistId, "applied", songIds, emptyList(), revision) }, listOf(favorite.id))
        }
        override fun changePassword(current: String, replacement: String) {}
        override fun logout() {}
    }

    private class StubConnections(override var current: ActiveConnection?) : Connections {
        override val lastOrigin = "https://music.example"
        override val invalidations = MutableSharedFlow<ClientNotice>()
        override suspend fun restore() = current
        override suspend fun login(address: String, username: String, password: String) = current!!
        override suspend fun changePassword(current: String, replacement: String) {}
        override suspend fun logout() { current = null }
    }

    private class RecordingPlayback : PlaybackGateway {
        val played = mutableListOf<Pair<List<Song>, Int>>()
        override val state = MutableStateFlow(PlaybackSnapshot())
        override val imageLoader: ImageLoader? = null
        override suspend fun connect(connection: ActiveConnection) {}
        override fun play(songs: List<Song>, index: Int) {
            played += songs to index
            state.value = PlaybackSnapshot(current = songs[index], queue = songs, currentIndex = index, playing = true)
        }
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

private val noOpActions = object : ClientActions {
    override fun navigate(destination: MainDestination) {}
    override fun loadMoreAlbums() {}
    override fun openAlbum(album: Album) {}
    override fun closeAlbum() {}
    override fun login(instanceUrl: String, username: String, password: String) {}
    override fun changePassword(current: String, newPassword: String) {}
    override fun logout() {}
    override fun search(query: String) {}
    override fun selectTab(tab: LibraryTab) {}
    override fun refresh() {}
    override fun loadMore() {}
    override fun playSong(song: Song) {}
    override fun togglePlay() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun selectQueueItem(index: Int) {}
    override fun retryPlayback() {}
}
