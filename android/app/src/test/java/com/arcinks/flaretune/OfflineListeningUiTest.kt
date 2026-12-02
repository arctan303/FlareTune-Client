package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.TrackCapabilities
import com.arcinks.flaretune.offline.OfflineDownload
import com.arcinks.flaretune.offline.OfflineDownloadEstimate
import com.arcinks.flaretune.offline.OfflineDownloadStatus
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.offline.OfflineLyricsStatus
import com.arcinks.flaretune.offline.RetainedDownloads
import com.arcinks.flaretune.playback.AudioEffectPreset
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.ui.AudioPlaybackSettingsRows
import com.arcinks.flaretune.ui.ClientActions
import com.arcinks.flaretune.ui.ClientApp
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.DownloadConfirmation
import com.arcinks.flaretune.ui.DownloadPrompt
import com.arcinks.flaretune.ui.DownloadTarget
import com.arcinks.flaretune.ui.DownloadsPage
import com.arcinks.flaretune.ui.DownloadsTab
import com.arcinks.flaretune.ui.LibraryTab
import com.arcinks.flaretune.ui.ListeningLibraryOverview
import com.arcinks.flaretune.ui.ListeningPlaylistDetailPage
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PlaybackFeedbackEvent
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import com.arcinks.flaretune.ui.PlaylistSongSortMode
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w390dp-h844dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OfflineListeningUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val first = Song("one", "First Train", "Night Lines", "City Between", audioUrl = "flaretune://audio/one")
    private val missing = first.copy(id = "two", title = "Waiting at the Station", audioUrl = "")
    private val last = first.copy(id = "three", title = "On the Way Home", audioUrl = "flaretune://audio/three")
    private val playlist = PlaylistSummary("journey", "On the way", "regular", description = "Music for the journey", songCount = 3)
    private val detail = PlaylistDetail(playlist, listOf(first, missing, last).mapIndexed { index, song -> PlaylistSong(song, index) })
    private val fixture = OfflineLibraryState(
        connected = false,
        playableSongs = listOf(first, last),
        downloadedSongs = listOf(first),
        playlists = listOf(detail),
    )

    @Test
    @Config(qualifiers = "ko-w390dp-h844dp-mdpi")
    fun cachedFavoriteDetailUsesTheCurrentLocale() {
        val favorite = playlist.copy(id = "favorite-server-id", name = "我的收藏", kind = "favorite")
        val state = ClientUiState(screen = ClientScreen.LIBRARY, destination = MainDestination.LIBRARY,
            playlists = listOf(favorite), selectedPlaylist = favorite, playlistFromCache = true,
            selectedPlaylistEntries = detail.entries, offline = fixture)
        render { ClientApp(state, TestOfflineActions()) }

        rule.onNodeWithTag("playlist_detail_tracks").assertIsDisplayed()
        rule.onNodeWithText("즐겨찾기").assertIsDisplayed()
        rule.onNodeWithText("我的收藏").assertDoesNotExist()
    }

    @Test fun ordinaryPlaylistCardAndDetailRequestTheMatchingAccountCoverFile() {
        val coverUrl = "https://fixture.invalid/media/image/current"
        val localCover = "file:///account/covers/current"
        val summary = playlist.copy(customCoverUrl = coverUrl, coverRevision = 2)
        val state = ClientUiState(screen = ClientScreen.LIBRARY, destination = MainDestination.LIBRARY,
            playlists = listOf(summary), selectedPlaylist = summary, selectedPlaylistEntries = detail.entries,
            playlistFromCache = true, offline = fixture.copy(playlistCoverFiles = mapOf(coverUrl to localCover)))
        val requests = ConcurrentLinkedQueue<String>()
        val application = rule.activity.applicationContext
        val loader = coil.ImageLoader.Builder(application).components {
            add(object : coil.intercept.Interceptor {
                override suspend fun intercept(chain: coil.intercept.Interceptor.Chain): coil.request.ImageResult {
                    requests.add(chain.request.data.toString())
                    val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
                    return coil.request.SuccessResult(android.graphics.drawable.BitmapDrawable(application.resources, bitmap),
                        chain.request, coil.decode.DataSource.DISK)
                }
            })
        }.build()
        val openDetail = mutableStateOf(false)
        val actions = TestOfflineActions()
        try {
            render {
                if (openDetail.value) ListeningPlaylistDetailPage(state, actions, loader, 0.dp, 0.dp)
                else ListeningLibraryOverview(state, actions, loader, 0.dp, 0.dp)
            }
            rule.onNodeWithTag("library_playlist_${summary.id}").assertIsDisplayed()
            rule.waitUntil(5_000) { localCover in requests }
            assertTrue(coverUrl !in requests)

            rule.runOnIdle {
                requests.clear()
                openDetail.value = true
            }
            rule.onNodeWithTag("playlist_detail_tracks").assertIsDisplayed()
            rule.waitUntil(5_000) { localCover in requests }
            assertTrue(coverUrl !in requests)
        } finally {
            loader.shutdown()
        }
    }

    @Test fun cachedPlaylistShowsOrdinaryRowsAndPresentsFeedbackOnlyAfterATap() {
        val state = mutableStateOf(ClientUiState(
            screen = ClientScreen.LIBRARY,
            destination = MainDestination.LIBRARY,
            selectedPlaylist = playlist,
            selectedPlaylistEntries = detail.entries,
            playlistFromCache = true,
            offline = fixture.copy(connected = true),
        ))
        val actions = TestOfflineActions().apply {
            onPlaySong = { song ->
                if (song == missing) {
                    state.value = state.value.copy(playbackFeedback = PlaybackFeedbackEvent(1L, PlaybackFeedbackKind.NETWORK_REQUIRED))
                }
            }
        }
        render { ClientApp(state.value, actions) }

        rule.onNodeWithTag("playlist_song_one").assertIsDisplayed()
        rule.onNodeWithTag("playlist_song_two").assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithTag("playlist_song_three").assertIsDisplayed()
        rule.onNodeWithText("Internet required").assertDoesNotExist()

        rule.onNodeWithTag("playlist_song_two").performClick()
        rule.onNodeWithTag("action_feedback_toast").assertIsDisplayed()
        rule.onNodeWithText("Internet required").assertIsDisplayed()
        rule.runOnIdle { assertEquals(missing, actions.clickedSong) }
        rule.mainClock.advanceTimeBy(2200)
        rule.onNodeWithText("Internet required").assertDoesNotExist()

        rule.onNodeWithTag("playlist_song_three").performClick()
        rule.runOnIdle { assertEquals(last, actions.clickedSong) }
        screenshot("listening-roadmap-offline-playlist-390")
    }

    @Test fun sortedPlaylistPassesTheExactCachedMemberVersionToPlayback() {
        val old = missing.copy(title = "Old Recording", audioUrl = "flaretune://audio/two/%22old%22", recordingVersion = "\"old\"")
        val latest = missing.copy(title = "New Recording", recordingVersion = "\"new\"")
        val updatedDetail = detail.copy(entries = listOf(first, latest, last).mapIndexed { index, song -> PlaylistSong(song, index) })
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY, destination = MainDestination.LIBRARY, selectedPlaylist = playlist,
            selectedPlaylistEntries = updatedDetail.entries, playlistFromCache = true, playlistSongSort = PlaylistSongSortMode.REVERSED,
            offline = fixture.copy(playableSongs = listOf(first, old, last), downloadedSongs = listOf(first, old),
                playlists = listOf(updatedDetail)),
        )
        val actions = TestOfflineActions()
        render { ClientApp(state, actions) }

        rule.onNodeWithText("New Recording").assertIsDisplayed()
        rule.onNodeWithText("Old Recording").assertDoesNotExist()
        rule.onNodeWithTag("playlist_song_two").performClick()
        rule.runOnIdle { assertEquals(listOf(last, latest, first) to 1, actions.played) }
    }

    @Test fun openPlaylistKeepsItsScrollPositionThroughConnectionChanges() {
        val entries = List(14) { index ->
            PlaylistSong(missing.copy(id = "member-$index", title = "Member $index"), index)
        }
        val state = mutableStateOf(ClientUiState(
            screen = ClientScreen.LIBRARY, destination = MainDestination.LIBRARY,
            selectedPlaylist = playlist.copy(songCount = entries.size),
            selectedPlaylistEntries = entries, playlistFromCache = true, offline = fixture.copy(connected = true),
        ))
        render { ClientApp(state.value, TestOfflineActions()) }

        val member = rule.onNodeWithTag("playlist_song_member-10")
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_member-10"))
        val position = member.assertIsDisplayed().getBoundsInRoot()
        rule.runOnIdle {
            state.value = state.value.copy(offline = fixture, playlistNotice = ClientNotice.NETWORK)
        }
        rule.onNodeWithTag("notice_NETWORK").assertDoesNotExist()
        assertEquals(position, member.assertIsDisplayed().getBoundsInRoot())
        rule.runOnIdle {
            state.value = state.value.copy(offline = fixture.copy(connected = true), playlistNotice = ClientNotice.NOT_READY)
        }
        rule.onNodeWithTag("notice_NOT_READY").assertDoesNotExist()
        assertEquals(position, member.assertIsDisplayed().getBoundsInRoot())
    }

    @Test fun shellKeepsNormalMainPagesAndShowsGenuinePermissionErrors() {
        val state = mutableStateOf(ClientUiState(
            screen = ClientScreen.LIBRARY, destination = MainDestination.HOME,
            homeLibrarySongs = listOf(first), songs = listOf(first), playlists = listOf(playlist),
            offline = fixture.copy(connected = true),
        ))
        val actions = TestOfflineActions().apply { onNavigate = { state.value = state.value.copy(destination = it) } }
        render { ClientApp(state.value, actions) }

        rule.onNodeWithTag("home_page").assertIsDisplayed()
        rule.runOnIdle {
            state.value = state.value.copy(notice = ClientNotice.NETWORK, homeRefreshNotice = ClientNotice.NETWORK)
        }
        rule.onNodeWithTag("home_page").assertIsDisplayed()
        rule.onNodeWithTag("notice_NETWORK").assertDoesNotExist()
        rule.onNodeWithTag("nav_discover").performClick()
        rule.onNodeWithTag("discover_song_one").assertIsDisplayed()

        rule.runOnIdle {
            state.value = state.value.copy(offline = fixture, notice = ClientNotice.FORBIDDEN, albumsNotice = ClientNotice.NETWORK)
        }
        rule.onNodeWithTag("discover_song_one").assertIsDisplayed()
        rule.onNodeWithTag("notice_FORBIDDEN").assertIsDisplayed()
        rule.onNodeWithTag("notice_NETWORK").assertDoesNotExist()
        rule.onNodeWithTag("nav_library").performClick()
        rule.runOnIdle {
            state.value = state.value.copy(playlistsNotice = ClientNotice.NETWORK, personalLibraryNotice = ClientNotice.NOT_READY)
        }
        rule.onNodeWithTag("library_playlist_${playlist.id}").assertIsDisplayed()
        rule.onNodeWithTag("library_downloads").assertIsDisplayed()
        rule.onNodeWithTag("notice_NETWORK").assertDoesNotExist()
        rule.onNodeWithTag("notice_NOT_READY").assertDoesNotExist()
    }

    @Test fun offlineSearchCanOpenTheNormalPlaylistDetailAndReturnToItsQuery() {
        val state = mutableStateOf(ClientUiState(
            screen = ClientScreen.LIBRARY, destination = MainDestination.SEARCH, offline = fixture,
        ))
        val actions = TestOfflineActions().apply {
            onSearch = { query ->
                state.value = state.value.copy(query = query, searchPlaylists = listOf(playlist).filter { it.name.contains(query) })
            }
            onOpenPlaylist = { selected ->
                state.value = state.value.copy(selectedPlaylist = selected, selectedPlaylistEntries = detail.entries, playlistFromCache = true)
            }
            onClosePlaylist = { state.value = state.value.copy(selectedPlaylist = null, selectedPlaylistEntries = emptyList()) }
        }
        render { ClientApp(state.value, actions) }

        rule.onNodeWithTag("search_field").performTextReplacement("way")
        rule.onNodeWithTag("search_submit").performClick()
        rule.onNodeWithTag("search_playlist_${playlist.id}").assertIsDisplayed().performClick()
        rule.onNodeWithTag("playlist_song_two").assertIsDisplayed()
        rule.onNodeWithTag("library_playlist_back").performClick()
        rule.onNodeWithTag("search_playlist_${playlist.id}").assertIsDisplayed()

        rule.onNodeWithTag("search_field").performTextReplacement("different")
        rule.onNodeWithTag("search_submit").performClick()
        rule.onNodeWithTag("search_playlist_${playlist.id}").assertDoesNotExist()
        val noResults = rule.activity.getString(R.string.ft_empty_search)
        rule.onNodeWithText(noResults).assertIsDisplayed()
    }

    @Test fun wifiDownloadConfirmationHidesMobileChoiceAndStartsDirectDownload() {
        val actions = TestOfflineActions()
        val estimate = OfflineDownloadEstimate(
            totalBytes = 3_100_000L, availableBytes = 52_000_000_000L, unknownSizeCount = 0,
            unsupportedCount = 0, downloadCount = 1,
        )
        val prompt = DownloadPrompt(99, DownloadTarget.Track(first), estimate)
        render {
            DownloadConfirmation(
                ClientUiState(offline = OfflineLibraryState(wifi = true), downloadPrompt = prompt),
                actions,
            )
        }
        rule.onNodeWithTag("download_wifi").assertIsDisplayed()
        rule.onNodeWithTag("download_mobile_once").assertDoesNotExist()
        rule.onNodeWithTag("download_wifi").performClick()
        rule.runOnIdle { assertEquals(99L to false, actions.confirmed) }
    }

    @Test fun spaceEstimateBlocksSubmissionAndMobileRequiresExplicitChoice() {
        val actions = TestOfflineActions()
        val estimate = OfflineDownloadEstimate(
            totalBytes = 24_000_000L, availableBytes = 18_000_000L, unknownSizeCount = 1,
            unsupportedCount = 2, downloadCount = 5,
        )
        val prompt = mutableStateOf(DownloadPrompt(42, DownloadTarget.Playlist(playlist), estimate))
        render { DownloadConfirmation(ClientUiState(downloadPrompt = prompt.value), actions) }

        rule.onNodeWithTag("download_wifi").assertDoesNotExist()
        rule.runOnIdle { prompt.value = prompt.value.copy(estimate = estimate.copy(availableBytes = 900_000_000L)) }
        rule.onNodeWithTag("download_wifi").assertIsDisplayed()
        rule.onNodeWithTag("download_mobile_once").assertIsDisplayed()
        screenshot("listening-roadmap-download-confirmation-390")

        rule.onNodeWithTag("download_mobile_once").performClick()
        rule.runOnIdle { assertEquals(42L to true, actions.confirmed) }
    }

    @Test fun downloadQueueOffersPauseAndExplicitMeteredRetryWhileLyricsWait() {
        val actions = TestOfflineActions()
        val state = ClientUiState(
            offline = fixture.copy(connected = true, downloads = listOf(
                OfflineDownload(first, OfflineDownloadStatus.WAITING_WIFI, 100_000, 8_000_000, OfflineLyricsStatus.PAUSED),
            )),
        )
        render {
            DownloadsPage(state, actions, null, 24.dp, 24.dp, onBack = {}, initialTab = DownloadsTab.QUEUE)
        }
        rule.onNodeWithText("Audio · Waiting for Wi-Fi").assertIsDisplayed()
        rule.onNodeWithText("Lyrics · Paused").assertIsDisplayed()
        rule.onNodeWithTag("download_retry_lyrics").performClick()
        rule.onNodeWithTag("download_retry_mobile").performClick()
        rule.runOnIdle {
            assertEquals(1, actions.lyricsRetries)
            assertEquals(first.id to true, actions.retried)
        }
        rule.onNodeWithTag("download_pause").performClick()
        rule.runOnIdle { assertEquals(first.id, actions.paused) }
    }

    @Test fun libraryDownloadEntryUsesPlaylistCardStyleAndPlaysDownloadedSongs() {
        val state = ClientUiState(screen = ClientScreen.LIBRARY, destination = MainDestination.LIBRARY,
            playlists = listOf(playlist), offline = fixture)
        val actions = TestOfflineActions()
        render { ClientApp(state, actions) }

        rule.onNodeWithTag("downloaded_playlist_cover", useUnmergedTree = true).assertIsDisplayed()
        val playlistBounds = rule.onNodeWithTag("library_playlist_${playlist.id}").getBoundsInRoot()
        val downloadsBounds = rule.onNodeWithTag("library_downloads").getBoundsInRoot()
        assertTrue(
            "Downloaded entry must sit after playlists (playlist=$playlistBounds, downloads=$downloadsBounds)",
            playlistBounds.bottom <= downloadsBounds.top,
        )
        rule.onNodeWithTag("library_downloads").performClick()
        rule.onNodeWithTag("downloaded_playlist_cover").assertIsDisplayed()
        rule.onNodeWithTag("downloads_play_all").assertIsDisplayed()
        rule.onNodeWithTag("downloads_shuffle").assertIsDisplayed()
        rule.onNodeWithTag("offline_song_one").assertIsDisplayed()
        rule.onNodeWithTag("offline_song_three").assertDoesNotExist()
        rule.onNodeWithTag("downloads_playlists").assertDoesNotExist()
        rule.onNodeWithTag("offline_song_one").performClick()
        rule.runOnIdle { assertEquals(listOf(first) to 0, actions.played) }
        rule.onNodeWithTag("downloads_queue").performClick()
        rule.onNodeWithTag("downloads_songs").performClick()
        rule.onNodeWithTag("offline_song_one").assertIsDisplayed()
    }

    @Test fun playlistCardMenuPlacesQuickActionsAboveDownloadRow() {
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            destination = MainDestination.LIBRARY,
            playlists = listOf(playlist),
            offline = fixture.copy(connected = true),
        )
        val actions = TestOfflineActions()
        render { ClientApp(state, actions) }

        rule.onNodeWithTag("playlist_more_${playlist.id}").performClick()
        rule.onNodeWithTag("playlist_actions_sheet").assertIsDisplayed()
        val playBounds = rule.onNodeWithTag("playlist_menu_play").getBoundsInRoot()
        val downloadBounds = rule.onNodeWithTag("playlist_menu_download").getBoundsInRoot()
        assertTrue(
            "Quick-action Play tile must sit above Download row (play=$playBounds, download=$downloadBounds)",
            playBounds.bottom <= downloadBounds.top,
        )
    }

    @Test fun loginCanCancelOrConfirmCleanupOfOneRetainedGroup() {
        val actions = TestOfflineActions()
        val state = ClientUiState(
            screen = ClientScreen.CONNECT,
            offline = OfflineLibraryState(retained = listOf(RetainedDownloads("old-opaque-key", 128_000_000))),
        )
        render { ClientApp(state, actions) }
        val retainedBounds = rule.onNodeWithTag("login_retained_downloads").performScrollTo().getBoundsInRoot()
        val checkBounds = rule.onNodeWithTag("connect_check").getBoundsInRoot()
        assertTrue("Retained downloads entry must sit below the login action button", retainedBounds.top >= checkBounds.bottom)
        rule.onNodeWithTag("login_retained_downloads").performClick()
        rule.onNodeWithTag("retained_downloads_0").performClick()
        rule.onNodeWithTag("confirm_retained_downloads_clear").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.runOnIdle { assertNull(actions.retainedCleared) }
        rule.onNodeWithTag("retained_downloads_0").performClick()
        rule.onNodeWithTag("confirm_retained_downloads_clear").performClick()
        rule.runOnIdle { assertEquals("old-opaque-key", actions.retainedCleared) }
    }

    @Test fun narrowPlaybackSettingsShowCurrentValuesAndChangeNormalization() {
        val actions = TestOfflineActions()
        val options = AudioPlaybackSettings(crossfadeEnabled = true, crossfadeSeconds = 7, effectPreset = AudioEffectPreset.VOCAL)
        render(fontScale = 2f) {
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                AudioPlaybackSettingsRows(options, actions)
            }
        }
        rule.onNodeWithText("7 seconds").assertIsDisplayed()
        rule.onNodeWithTag("settings_effect_strength").performScrollTo().assertIsDisplayed()
        screenshot("listening-roadmap-audio-settings-390-200pct")

        rule.onNodeWithTag("settings_normalize_volume").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(options.copy(normalizeVolume = false), actions.writtenAudioSettings) }
        rule.onNodeWithTag("settings_crossfade_duration").performScrollTo()
            .performSemanticsAction(SemanticsActions.SetProgress) { it(12f) }
        rule.runOnIdle { assertEquals(options.copy(crossfadeSeconds = 12), actions.writtenAudioSettings) }
    }

    @Test fun downloadedTrackMenuOmitsDuplicateDownloadAndOffersDelete() {
        val actions = TestOfflineActions()
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            destination = MainDestination.LIBRARY,
            offline = fixture.copy(connected = true),
        )
        render {
            com.arcinks.flaretune.ui.ListeningInteractionHost(state, actions, null, onFeedback = {}) {
                val interactions = com.arcinks.flaretune.ui.LocalListeningInteractions.current
                androidx.compose.material3.Button(
                    onClick = { interactions?.song?.invoke(first) },
                    modifier = Modifier.testTag("open_song_menu"),
                ) { androidx.compose.material3.Text("Open") }
            }
        }
        rule.onNodeWithTag("open_song_menu").performClick()
        rule.onNodeWithTag("song_action_delete_download").assertIsDisplayed()
        rule.onNodeWithTag("song_action_download").assertDoesNotExist()
    }

    @Test fun settingsPlaybackDoesNotLeakOfflineStorageNotice() {
        val actions = TestOfflineActions()
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            offlineNotice = com.arcinks.flaretune.model.ClientNotice.NETWORK,
        )
        render {
            com.arcinks.flaretune.ui.SettingsScreen(
                state = state,
                actions = actions,
                topInset = 24.dp,
                bottomInset = 24.dp,
                onBack = {},
                onOpenSleepTimer = {},
            )
        }
        rule.onNodeWithTag("settings_category_playback").performClick()
        rule.onNodeWithTag("settings_normalize_volume").assertIsDisplayed()
        rule.onNodeWithTag("notice_NETWORK").assertDoesNotExist()
    }

    @Test fun albumDetailKeepsOnlyIconPlayShuffleBelowCoverAndMovesDownloadToOverflowMenu() {
        val actions = TestOfflineActions()
        val albumState = mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                destination = MainDestination.DISCOVER,
                selectedAlbum = Album("alb-local", "City Between", "Night Lines", knownTrackCount = 2),
                albumSongs = listOf(first, last),
                offline = OfflineLibraryState(connected = true),
            ),
        )
        render { ClientApp(albumState.value, actions) }

        rule.onNodeWithTag("album_play").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("album_shuffle").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("album_download").assertDoesNotExist()
        rule.onNodeWithTag("album_enqueue").assertDoesNotExist()
        rule.onNodeWithTag("album_multiselect").assertDoesNotExist()

        rule.onNodeWithTag("album_more_alb-local").performClick()
        rule.onNodeWithTag("album_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("album_download").assertIsDisplayed()
        rule.onNodeWithTag("album_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("album_multiselect").assertIsDisplayed()
        rule.onNodeWithTag("album_add_to_playlist").assertIsDisplayed()
        rule.onNodeWithTag("album_actions_close").performClick()
        rule.waitForIdle()

        albumState.value = albumState.value.copy(
            selectedAlbum = Album("yt:live-1", "Live at Taipei Arena", "sodagreen", knownTrackCount = 2),
            albumSongs = listOf(
                first.copy(capabilities = TrackCapabilities(offline = false)),
                last.copy(capabilities = TrackCapabilities(offline = false)),
            ),
        )
        rule.waitForIdle()
        rule.onNodeWithTag("album_download").assertDoesNotExist()
        rule.onNodeWithTag("album_more_yt:live-1").performClick()
        rule.onNodeWithTag("album_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("album_download").assertIsDisplayed().assertIsNotEnabled()
    }

    private fun render(fontScale: Float = 1f, content: @Composable () -> Unit) {
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                FlareTuneTheme { Surface(Modifier.fillMaxSize(), content = content) }
            }
        }
    }

    private fun screenshot(name: String) {
        rule.mainClock.advanceTimeBy(500)
        rule.waitForIdle()
        val directory = File(checkNotNull(System.getProperty("flaretune.screenshots.dir"))).apply { mkdirs() }
        rule.runOnIdle {
            val view = WindowInspector.getGlobalWindowViews().lastOrNull { it.isShown && it.width > 0 && it.height > 0 }
                ?: rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(bitmap.width > 100 && bitmap.height > 100)
        }
    }
}

private class TestOfflineActions : ClientActions {
    var played: Pair<List<Song>, Int>? = null
    var clickedSong: Song? = null
    var onPlaySong: (Song) -> Unit = {}
    var onNavigate: (MainDestination) -> Unit = {}
    var onSearch: (String) -> Unit = {}
    var onOpenPlaylist: (PlaylistSummary) -> Unit = {}
    var onClosePlaylist: () -> Unit = {}
    var confirmed: Pair<Long, Boolean>? = null
    var retried: Pair<String, Boolean>? = null
    var paused: String? = null
    var lyricsRetries = 0
    var retainedCleared: String? = null
    var writtenAudioSettings: AudioPlaybackSettings? = null

    override fun playSongs(songs: List<Song>, startIndex: Int, shuffle: Boolean) { played = songs to startIndex }
    override fun confirmDownload(requestId: Long, allowMobileOnce: Boolean) { confirmed = requestId to allowMobileOnce }
    override fun retryDownload(songId: String, allowMobileOnce: Boolean) { retried = songId to allowMobileOnce }
    override fun pauseDownload(songId: String) { paused = songId }
    override fun retryOfflineLyrics() { lyricsRetries++ }
    override fun clearRetainedDownloads(storageKey: String) { retainedCleared = storageKey }
    override fun setAudioSettings(settings: AudioPlaybackSettings) { writtenAudioSettings = settings }
    override fun navigate(destination: MainDestination) = onNavigate(destination)
    override fun openPlaylist(playlist: PlaylistSummary) = onOpenPlaylist(playlist)
    override fun closePlaylist() = onClosePlaylist()
    override fun loadMoreAlbums() = Unit
    override fun openAlbum(album: Album) = Unit
    override fun closeAlbum() = Unit
    override fun login(instanceUrl: String, username: String, password: String) = Unit
    override fun changePassword(currentPassword: String, newPassword: String) = Unit
    override fun logout() = Unit
    override fun search(query: String) = onSearch(query)
    override fun selectTab(tab: LibraryTab) = Unit
    override fun refresh() = Unit
    override fun loadMore() = Unit
    override fun playSong(song: Song) {
        clickedSong = song
        onPlaySong(song)
    }
    override fun togglePlay() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun toggleShuffle() = Unit
    override fun cycleRepeat() = Unit
    override fun selectQueueItem(index: Int) = Unit
    override fun retryPlayback() = Unit
}
