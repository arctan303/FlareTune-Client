package com.arcinks.flaretune

import android.app.Application
import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.data.PlayedCollectionType
import com.arcinks.flaretune.data.SearchEntity
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.ui.*
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.roundToInt

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ListeningFeaturesUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val songs = listOf(
        Song("first", "After the rain", "The Slow Hours", "Blue hour", 180.0, "https://fixture.invalid/a.mp3", "https://fixture.invalid/art/0"),
        Song("unavailable", "A saved unavailable track", "The Slow Hours", "Blue hour", 180.0, ""),
        Song("last", "沿途的光", "林间来信", "远行", 204.0, "https://fixture.invalid/b.mp3", "https://fixture.invalid/art/1"),
    )
    private val favorites = PlaylistSummary("liked-real", "Liked songs", "favorite", songCount = 1, revision = 2)
    private val regular = PlaylistSummary("commute", "On the way", "regular", "Music for the journey", 3, 7,
        previewCovers = listOf("https://fixture.invalid/art/0"))
    private val album = Album("album-blue", "Blue hour", "The Slow Hours", "https://fixture.invalid/art/0", 2)
    private val artist = Artist("The Slow Hours", 2, 1, coverUrl = "https://fixture.invalid/art/0", id = "art_local_slow_hours")
    private fun fixture(destination: MainDestination = MainDestination.LIBRARY) = ClientUiState(
        screen = ClientScreen.LIBRARY, instanceUrl = "https://music.example", username = "listener", accountName = "Listener",
        destination = destination, songs = songs.filter { it.canPlay }, albums = listOf(album), searchAlbums = listOf(album), artists = listOf(artist),
        homeLibrarySongs = songs.filter { it.canPlay },
        playlists = listOf(favorites, regular),
        favoriteSongIds = setOf(songs.first().id), favoriteSongs = listOf(songs.first()),
        playHistory = listOf(songs.first()), playHistoryPlayedAt = mapOf(songs.first().id to 1_700_000_000_000L),
        playback = PlaybackSnapshot(songs.first(), listOf(songs.first(), songs.last()), 0, true, positionMs = 30_000, durationMs = 180_000),
    )
    private lateinit var controller: FeatureActions

    @Composable
    private fun ObserveHomeFeedComposition(state: HomeFeedUiState, onCompose: (HomeFeedUiState) -> Unit) {
        SideEffect { onCompose(state) }
    }

    private fun render(
        initial: ClientUiState = fixture(),
        initialLyrics: LyricState = LyricState(),
        largeText: Boolean = false,
        artistPhotos: Map<String, ArtistPhoto> = emptyMap(),
        observeArtwork: (String) -> Unit = {},
    ) {
        controller = FeatureActions(mutableStateOf(initial), songs, regular, MutableStateFlow(initialLyrics)).apply { availableArtistPhotos = artistPhotos }
        // Resolve the activity before composition. Reading rule.activity from Coil's
        // main-thread interceptor drains Robolectric's looper inside an active layout.
        val resources = rule.activity.resources
        val loader = coil.ImageLoader.Builder(rule.activity).components {
            add(object : coil.intercept.Interceptor {
                override suspend fun intercept(chain: coil.intercept.Interceptor.Chain): coil.request.ImageResult {
                    val artwork = chain.request.data.toString()
                    observeArtwork(artwork)
                    val index = artwork.substringAfterLast('/').toIntOrNull() ?: 0
                    val bitmap = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888)
                    val canvas = android.graphics.Canvas(bitmap)
                    canvas.drawColor(if (index % 2 == 0) 0xFF31596B.toInt() else 0xFF86533E.toInt())
                    canvas.drawCircle(170f, 70f, 44f, android.graphics.Paint(3).apply { color = 0xFFE4C59B.toInt() })
                    canvas.drawText("FLARE", 22f, 190f, android.graphics.Paint(3).apply { color = android.graphics.Color.WHITE; textSize = 27f })
                    return coil.request.SuccessResult(android.graphics.drawable.BitmapDrawable(resources, bitmap), chain.request, coil.decode.DataSource.MEMORY)
                }
            })
        }.build()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, if (largeText) 2f else density.fontScale)) {
                FlareTuneTheme { ClientApp(controller.state.value, controller, loader, lyricStateFlow = controller.lyricStateFlow) }
            }
        }
    }

    @Test fun createPlaylistSubmitsNameAndDescriptionAndClosesOnlyAfterAcknowledgement() {
        render()
        rule.onNodeWithTag("create_playlist").performClick()
        rule.onNodeWithTag("playlist_name").performTextInput("Morning music")
        rule.onNodeWithTag("playlist_description").performTextInput("A quiet start")
        rule.onNodeWithTag("playlist_draft_save").performClick()
        rule.runOnIdle { assertEquals(Triple("Morning music", "A quiet start", emptyList<String>()), controller.created) }
        rule.onNodeWithTag("playlist_name").assertDoesNotExist()
        rule.onNodeWithTag("library_playlist_created").assertExists()
    }

    @Test fun artistPhotoCreditOpensOnlyTheSelectedCommonsOrLicenseLink() {
        val attribution = ArtistPhotoAttribution("Portrait Author", "CC BY-SA 4.0",
            "https://creativecommons.org/licenses/by-sa/4.0/", "https://commons.wikimedia.org/wiki/File:Artist_portrait.jpg")
        val links = mutableListOf<String>()
        val handler = object : UriHandler { override fun openUri(uri: String) { links += uri } }
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, 2f), LocalUriHandler provides handler) {
                FlareTuneTheme { ArtistPhotoCredit(attribution) }
            }
        }
        rule.onNodeWithText("Portrait Author", substring = true).assertIsDisplayed()
        rule.onNodeWithTag("artist_photo_original").assertIsDisplayed().performClick()
        rule.onNodeWithTag("artist_photo_license").assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(listOf(attribution.pageUrl, attribution.licenseUrl), links)
        }
    }

    @Test
    @Config(qualifiers = "ja-w390dp-h844dp-mdpi")
    fun systemFavoritesUseJapaneseWhileAnIdenticallyNamedPersonalPlaylistKeepsItsName() {
        val rawName = "我的收藏"
        val localized = "お気に入り"
        val system = favorites.copy(name = rawName)
        val personal = regular.copy(name = rawName)
        val playlists = listOf(system, personal)
        render(fixture(MainDestination.HOME).copy(playlists = playlists))

        rule.onNodeWithTag("home_favorites").assert(hasText(localized))
        rule.onNodeWithTag("nav_library").performClick()
        rule.onNodeWithTag("library_tab_favorites").assert(hasText(localized))
        rule.onNodeWithTag("favorite_heart_cover", useUnmergedTree = true).assert(hasContentDescription(localized))
        rule.onNodeWithTag("library_playlist_${personal.id}").assert(hasText(rawName))

        rule.onNodeWithTag("library_tab_favorites").performClick()
        rule.onNodeWithText(localized).assertIsDisplayed()
        rule.onNodeWithTag("playlist_more_${system.id}").performClick()
        rule.onNode(hasText(localized) and hasAnyAncestor(hasTestTag("playlist_actions_sheet"))).assertIsDisplayed()
        rule.runOnIdle { assertEquals(rawName, controller.state.value.selectedPlaylist?.name) }
    }

    @Test
    @Config(qualifiers = "en-rUS-w390dp-h844dp-mdpi")
    fun storedFavoriteCollectionsAndQueueSourcesUseTheResourceName() {
        val rawName = "我的收藏"
        val collection = PlayedCollection(PlayedCollectionType.PLAYLIST, favorites.id, rawName,
            trackCount = 2, kind = "favorite", playedAtMs = 1_700_000_000_000L)
        val favoriteQueue = QueueSnapshot("fav-source", 1_700_000_000_000L, rawName, "favorites", songs, 0)
        val personalQueue = favoriteQueue.copy(id = "custom-source", sourceType = "playlist")
        render(fixture(MainDestination.HOME).copy(playedCollections = listOf(collection),
            queueSnapshots = listOf(favoriteQueue, personalQueue)))

        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_tab_collections").performClick()
        rule.onNodeWithTag("history_collection_${collection.key}").assert(hasText("Liked songs"))
        rule.onNodeWithText(rawName).assertDoesNotExist()
        rule.onNodeWithTag("history_tab_queues").performClick()
        rule.onNode(hasText("Liked songs") and hasAnyAncestor(hasTestTag("history_queue_${favoriteQueue.id}"))).assertIsDisplayed()
        rule.onNode(hasText("Playlist · $rawName") and hasAnyAncestor(hasTestTag("history_queue_${personalQueue.id}"))).assertIsDisplayed()
    }

    @Test fun currentSongMenuTogglesRealFavoriteActionWithoutReplacingQueue() {
        render(fixture(MainDestination.SEARCH).copy(query = "first"))
        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("song_action_favorite").assertIsSelected()
        // The active track can be queued again as "Play next" (A3): pure insert without interrupting it.
        rule.onNodeWithTag("song_action_next").assertIsDisplayed().assertIsEnabled().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("first", controller.playNextSong?.id)
            assertEquals(listOf("first", "first", "last"), controller.state.value.playback.queue.map { it.id })
            assertEquals(0, controller.state.value.playback.currentIndex)
            assertEquals("first", controller.state.value.playback.current?.id)
            assertNull(controller.playedList)
            assertNull(controller.insertedNext)
        }

        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("song_action_favorite").assertIsSelected()
        rule.onNodeWithTag("song_action_favorite").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("first", controller.favoriteId)
            assertFalse(controller.state.value.favoriteSongIds.contains("first"))
            assertEquals(listOf("first", "first", "last"), controller.state.value.playback.queue.map { it.id })
        }
        // #13: Toggling favorite refreshes state in-place without closing SongActionsSheet.
        rule.onNodeWithTag("song_actions_sheet").assertExists()
        rule.onNodeWithTag("song_action_favorite").assertIsNotSelected()

        // Toggling again re-favorites without closing and updates label & selection.
        rule.onNodeWithTag("song_action_favorite").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertTrue(controller.state.value.favoriteSongIds.contains("first")) }
        rule.onNodeWithTag("song_actions_sheet").assertExists()
        rule.onNodeWithTag("song_action_favorite").assertIsSelected()
    }

    @Test fun songMenuAndPlaylistMenuActionsDismissSmoothlyViaSheetHandle() {
        render(fixture(MainDestination.SEARCH).copy(query = "first"))
        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertExists()

        rule.onNodeWithTag("song_action_enqueue").assertDoesNotExist()
        rule.onNodeWithTag("song_action_play").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertDoesNotExist()
    }

    @Test fun failedFavoriteFollowedByPlaylistRemoveDoesNotReplayFavoriteToast() {
        render(
            fixture().copy(
                selectedPlaylist = regular,
                selectedPlaylistEntries = songs.mapIndexed { i, s -> PlaylistSong(s, i) },
                playlistSongs = songs.filter { it.canPlay },
            ),
        )
        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertIsDisplayed()

        controller.failFavoriteToggle = true
        rule.onNodeWithTag("song_action_favorite").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertExists()
        rule.onNode(
            hasText("The request could not be completed. Try again.") and hasAnyAncestor(hasTestTag("song_actions_sheet")),
        ).assertIsDisplayed()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()

        rule.onNodeWithTag("song_action_remove").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_actions_sheet").assertDoesNotExist()
        rule.onNodeWithTag("listening_confirm").assertIsDisplayed()
        rule.onAllNodesWithText("The request could not be completed. Try again.").assertCountEquals(0)

        rule.onNodeWithTag("listening_confirm").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(listOf("first"), controller.removedPlaylistSongs)
            assertFalse(controller.state.value.selectedPlaylistEntries.any { it.song.id == "first" })
            assertTrue(controller.state.value.favoriteSongIds.contains("first"))
        }
        rule.onNodeWithTag("listening_confirm").assertDoesNotExist()
        rule.onNodeWithTag("action_feedback_toast").assertIsDisplayed()
        rule.onNodeWithText("Removed from playlist").assertIsDisplayed()
        rule.onNodeWithText("Removed from favorites").assertDoesNotExist()
        rule.onNodeWithText("Added to favorites").assertDoesNotExist()
    }

    @Test fun addFromSongMenuSendsTheSelectedPlaylistAndSongIds() {
        render(fixture(MainDestination.SEARCH).copy(query = "first"))
        rule.onNodeWithTag("song_more_first").performClick()
        rule.onNodeWithTag("song_action_playlist").performClick()
        rule.onNodeWithTag("playlist_target_commute").performClick()
        rule.onNodeWithTag("playlist_target_submit").performClick()
        rule.runOnIdle { assertEquals(listOf("commute") to listOf("first"), controller.added) }
    }

    @Test fun playlistPickerHasIndependentSearchAndAddsMultipleSelectedSongs() {
        render()
        rule.onNodeWithTag("playlist_more_commute").performClick()
        rule.onNodeWithTag("playlist_menu_add").performClick()
        rule.onNodeWithTag("playlist_song_picker_query").performTextInput("light")
        rule.runOnIdle { assertEquals("", controller.pickerQuery) }
        rule.onNodeWithTag("playlist_song_picker_query").performImeAction()
        rule.onNodeWithTag("picker_song_first").performClick()
        rule.onNodeWithTag("picker_song_last").performClick()
        rule.onNodeWithTag("playlist_picker_submit").performClick()
        rule.runOnIdle {
            assertEquals("light", controller.pickerQuery)
            assertEquals(listOf("commute") to listOf("first", "last"), controller.added)
            assertEquals("commute", controller.state.value.selectedPlaylist?.id)
        }
    }

    @Test fun libraryMenuBindsTheChosenPlaylistBeforeLoadingItsPicker() {
        render()
        rule.onNodeWithTag("playlist_more_commute").performClick()
        rule.onNodeWithTag("playlist_menu_add").performClick()
        rule.onNodeWithTag("playlist_song_picker").assertExists()
        rule.onNodeWithTag("picker_song_first").assertExists()
        rule.runOnIdle {
            assertEquals("commute", controller.state.value.selectedPlaylist?.id)
            assertEquals(listOf("commute"), controller.pickerOwners)
        }
    }

    @Test fun favoriteDetailSearchRetainsUnavailableMembersAndNeverEnqueuesHiddenSongs() {
        val entries = songs.mapIndexed { i, song -> PlaylistSong(song.copy(source = if (i == 2) "local" else "youtube"), i) }
        render(fixture().copy(selectedPlaylist = favorites.copy(songCount = 3), selectedPlaylistEntries = entries,
            playlistSongs = entries.map { it.song }.filter { it.canPlay }, favoriteSongIds = entries.map { it.song.id }.toSet()))
        rule.onNodeWithTag("playlist_more_liked-real").performClick()
        rule.onNodeWithTag("playlist_filter_button").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_source_youtube").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_search_toggle").performClick()
        rule.onNodeWithTag("playlist_search").performTextReplacement("slow Blue")
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_unavailable"))
        rule.onNodeWithTag("playlist_song_unavailable").assertIsDisplayed().assertIsNotEnabled()
        rule.onNodeWithTag("playlist_song_last").assertDoesNotExist()
        rule.onNodeWithTag("playlist_more_liked-real").performClick()
        rule.onNodeWithTag("playlist_menu_order").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_edit").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_sync").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_enqueue").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("first"), controller.enqueued)
            assertEquals(setOf("first", "unavailable", "last"), controller.state.value.favoriteSongIds)
            assertEquals(entries, controller.state.value.selectedPlaylistEntries)
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN-w900dp-h700dp-night-mdpi")
    fun playlistSearchKeepsFiltersAvailableInSplitPaneAfterNoMatch() {
        render(fixture().copy(selectedPlaylist = regular, selectedPlaylistEntries = songs.mapIndexed { i, s -> PlaylistSong(s, i) },
            playlistSongs = songs.filter { it.canPlay }))
        rule.onNodeWithTag("playlist_search_toggle").performClick()
        rule.onNodeWithTag("playlist_search").assertIsDisplayed().performTextReplacement("no match")
        rule.onNodeWithTag("playlist_play").assertIsNotEnabled()
        rule.onNodeWithTag("playlist_shuffle").assertIsNotEnabled()
        rule.onNodeWithTag("playlist_search_clear").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("playlist_play").assertIsEnabled()
        rule.onNodeWithTag("playlist_song_first").assertIsDisplayed()
        rule.onNodeWithTag("playlist_more_commute").performClick()
        rule.onNodeWithTag("playlist_menu_order").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_sync").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_edit").performScrollTo().assertExists()
        screenshot("playlist-actions-wide-zh")
    }

    @Test fun adminAboutPageShowsOpenAdminWebActionAtDoubleTextSize() {
        val state = fixture().copy(navigationIdentity = "admin", isAdmin = true)
        val actions = FeatureActions(mutableStateOf(state), songs, regular)
        rule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, 2f)) {
                FlareTuneTheme { SettingsScreen(state, actions, 0.dp, 0.dp, onBack = {}, onOpenSleepTimer = {}) }
            }
        }
        rule.onNodeWithTag("settings_category_site").assertDoesNotExist()
        rule.onNodeWithTag("settings_category_about").performScrollTo().performClick()
        rule.onNodeWithTag("settings_open_admin_web").performScrollTo().assertIsDisplayed().assertIsEnabled().assertHeightIsAtLeast(48.dp)
        val layouts = mutableListOf<androidx.compose.ui.text.TextLayoutResult>()
        rule.onNodeWithText(rule.activity.getString(R.string.ft_settings_open_admin_web), useUnmergedTree = true)
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.GetTextLayoutResult) { action ->
                assertTrue(action(layouts))
            }
        assertEquals(2f, layouts.single().layoutInput.density.fontScale, .001f)
        assertFalse(layouts.single().hasVisualOverflow)
        screenshot("library-source-settings-390-200pct")
    }

    @Test fun songActionFeedbackToastAppearsOnPlayNext() {
        render(
            fixture(MainDestination.SEARCH).copy(
                query = "first",
                playback = PlaybackSnapshot(songs.last(), listOf(songs.first(), songs.last()), 1, true),
            ),
        )
        rule.onNodeWithTag("song_more_first").performClick()
        rule.onNodeWithTag("song_action_next").performClick()
        rule.onNodeWithTag("action_feedback_toast").assertExists()
    }

    @Test fun songMenuPlayFollowsCollectionContextWhileFeedInsertsNext() {
        render(fixture().copy(selectedAlbum = album, albumSongs = songs.filter { it.canPlay }))
        rule.waitForIdle()
        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_play").performClick()
        rule.runOnIdle {
            assertEquals(listOf("first", "last"), controller.playedList?.first?.map { it.id })
            assertEquals(0, controller.playedList?.second)
            assertNull(controller.insertedNext)
        }
    }

    @Test fun allSongsRowClickAndMenuPlayUseTheSameFeedListAndIndex() {
        render(
            fixture(MainDestination.HOME).copy(
                songs = songs,
                albumSongs = listOf(songs.first()),
                playlistSongs = listOf(songs.last()),
            ),
        )
        rule.onNodeWithTag("home_all_songs").performScrollTo().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertNull(controller.playedList) }

        rule.onNodeWithTag("song_last").performScrollTo().performClick()
        rule.waitForIdle()
        val rowCall = controller.playedList
        rule.runOnIdle {
            assertEquals(songs.map { it.id }, rowCall?.first?.map { it.id })
            assertEquals(2, rowCall?.second)
        }

        controller.playedList = null
        rule.onNodeWithTag("song_more_last").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_play").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(rowCall, controller.playedList) }
    }

    @Test fun fullscreenLyricToolsUseOneSheetForRefreshReplacementAndExistingTiming() {
        render(
            initial = fixture(MainDestination.SEARCH).copy(query = "first"),
            initialLyrics = LyricState(
                songId = songs.first().id, status = LyricStatus.READY,
                lines = listOf(LyricLine("Lyrics without timing")), syncMode = "none",
            ),
        )
        rule.onNodeWithTag("song_more_first").performClick()
        rule.onNodeWithTag("song_action_lyric_tools").assertDoesNotExist()
        rule.onNodeWithTag("song_action_play").performClick()
        rule.onNodeWithTag("nav_search").performClick()

        fun openLyricTools() {
            rule.onNodeWithTag("player_more").performClick()
            rule.onNodeWithTag("song_action_lyric_tools").performScrollTo().performClick()
            rule.onNodeWithTag("song_actions_sheet").assertExists()
            rule.onNodeWithTag("song_action_manage_lyrics").assertDoesNotExist()
        }

        openLyricTools()
        rule.onNodeWithTag("lyric_management_timeline").assertIsNotEnabled()
        rule.onNodeWithTag("song_actions_back").performClick()
        rule.onNodeWithTag("song_action_lyric_tools").assertIsDisplayed().performClick()
        rule.onNodeWithTag("lyric_management_refresh").performClick()
        rule.runOnIdle { assertEquals(listOf("refresh:first"), controller.lyricActions) }

        openLyricTools()
        rule.onNodeWithTag("lyric_management_rescrape").performClick()
        rule.onNodeWithTag("song_actions_back").performClick()
        rule.onNodeWithTag("lyric_management_confirm").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf("refresh:first"), controller.lyricActions) }
        rule.onNodeWithTag("lyric_management_rescrape").performClick()
        rule.onNodeWithTag("lyric_management_confirm").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("refresh:first", "rescrape:first"), controller.lyricActions)
            assertTrue(controller.state.value.playback.playing)
        }

        openLyricTools()
        rule.onNodeWithTag("lyric_management_timeline").assertIsEnabled().performClick()
        rule.onNodeWithTag("lyric_timeline_slider").assertExists()
        rule.runOnIdle { assertEquals("timing:first", controller.lyricActions.last()) }
    }

    @Test fun fullscreenWorkbenchUsesEditedSearchShowsPreviewAndSavesTheSelectedLyricsToThePlayingSong() {
        render(fixture())
        rule.onNodeWithTag("mini_player").performClick()
        rule.onNodeWithTag("player_more").performClick()
        rule.onNodeWithTag("song_action_lyric_tools").performScrollTo().performClick()
        rule.onNodeWithTag("lyric_management_workbench").performScrollTo().performClick()
        rule.onNodeWithTag("lyric_workbench_page").assertIsDisplayed()
        rule.onNodeWithTag("lyric_workbench_title").performTextReplacement("踊り子")
        rule.onNodeWithTag("lyric_workbench_artist").performTextReplacement("Vaundy")
        rule.onNodeWithTag("lyric_workbench_search").performClick()

        val target = "lyric_workbench_candidate_selected"
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(target))
        rule.onNodeWithText("24 / 25 points", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Word-synced", substring = true).assertIsDisplayed()
        // Top-ranked candidate ("selected") updates the live full-screen lyrics viewport directly.
        rule.onNodeWithText("我只选择这一份").assertIsDisplayed()
        rule.runOnIdle { assertEquals(listOf(listOf("top", "selected", "third", "fourth")), controller.lyricInspectionBatches) }

        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag("lyric_workbench_check_more"))
        rule.onNodeWithTag("lyric_workbench_check_more").performClick()
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag("lyric_workbench_candidate_fifth"))
        rule.onNodeWithText("18 / 25 points", substring = true).assertIsDisplayed()

        // Selecting another candidate card updates the live lyrics viewport immediately.
        rule.onNodeWithTag("lyric_workbench_candidate_fifth").performClick()
        rule.onNodeWithText("我只选择这一份").assertDoesNotExist()
        rule.runOnIdle { assertNull(controller.appliedLyricSelection) }

        // Switching back to the target card restores its live preview in the player lyrics.
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(target))
        rule.onNodeWithTag(target).performClick()
        rule.onNodeWithText("我只选择这一份").assertIsDisplayed()

        // Back returns to the search form with query preserved; resume returns to cached cards.
        rule.onNodeWithTag("lyric_workbench_back").performClick()
        rule.onNodeWithTag("lyric_workbench_title").assertTextContains("踊り子")
        rule.onNodeWithText("我只选择这一份").assertDoesNotExist()
        rule.onNodeWithTag("lyric_workbench_resume_results").performClick()
        rule.onNodeWithTag("lyric_workbench_content").performScrollToNode(hasTestTag(target))
        rule.onNodeWithTag(target).performClick()
        rule.onNodeWithTag("lyric_workbench_apply").performClick()
        rule.onNodeWithTag("lyric_workbench_page").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals("first", controller.lyricSearchSongId)
            assertEquals(LyricSearchQuery("踊り子", "Vaundy"), controller.lyricSearchQuery)
            assertEquals(Triple("first", "selected", 7L), controller.appliedLyricSelection)
            assertEquals(listOf(listOf("top", "selected", "third", "fourth"), listOf("fifth")), controller.lyricInspectionBatches)
            assertTrue(controller.state.value.playback.playing)
        }
    }

    @Test fun deletingAPlaylistRequiresConfirmationAndDoesNotClearAudioQueue() {
        render(fixture().copy(selectedPlaylist = regular, selectedPlaylistEntries = songs.map { PlaylistSong(it) }, playlistSongs = songs.filter { it.canPlay }))
        rule.onNodeWithTag("playlist_more_commute").performClick()
        rule.onNodeWithTag("playlist_menu_delete").performClick()
        rule.runOnIdle { assertNull(controller.deleted) }
        rule.onNodeWithTag("listening_confirm").performClick()
        rule.runOnIdle { assertEquals("commute", controller.deleted); assertEquals(2, controller.state.value.playback.queue.size); assertEquals(0, controller.queueClears) }
    }

    @Test fun shelfReorderingSendsACompleteMixedFavoriteAndRegularSequence() {
        val library = PersonalLibrary(
            4,
            listOf(favorites, regular).map {
                LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, it.id), it.name, null, null, 1L)
            },
        )
        render(fixture().copy(personalLibrary = library))
        rule.onNodeWithTag("edit_shelf").performClick()
        rule.onNodeWithTag("shelf_down_playlist:${favorites.id}").performClick()
        rule.onNodeWithTag("shelf_order_save").performClick()
        rule.runOnIdle { assertEquals(listOf("playlist:commute", "playlist:liked-real"), controller.mixedOrder?.first?.map { it.key }) }
    }

    @Test fun mixedLibraryFiltersAndSavesTheCompleteOrderAcrossEntityTypes() {
        val favoriteRef = LibraryItemRef(LibraryItemKind.PLAYLIST, favorites.id)
        val artistRef = artist.libraryRef()
        val albumRef = Album("yt:album:MPREb_blue", "Blue hour", "The Slow Hours").libraryRef()
        val items = listOf(
            LibraryItem(favoriteRef, favorites.name, null, null, 1),
            LibraryItem(artistRef, artist.name, null, null, 2),
            LibraryItem(albumRef, album.title, album.artist, null, 3),
        )
        render(fixture().copy(personalLibrary = PersonalLibrary(8, items)))
        rule.onNodeWithTag("library_item_${artistRef.key}").assertExists()
        rule.onNodeWithTag("library_downloads").assertDoesNotExist()
        rule.onNodeWithTag("create_playlist").assertExists()
        screenshot("mixed-library-items")
        rule.onNodeWithTag("library_header_pills").performScrollToNode(hasTestTag("library_filter_playlist"))
        rule.onNodeWithTag("library_filter_playlist").performClick()
        rule.onNodeWithTag("library_downloads").assertDoesNotExist()
        rule.onNodeWithTag("create_playlist").assertExists()
        rule.onNodeWithTag("library_header_pills").performScrollToNode(hasTestTag("library_filter_album"))
        rule.onNodeWithTag("library_filter_album").performClick()
        rule.onNodeWithTag("library_item_${artistRef.key}").assertDoesNotExist()
        rule.onNodeWithTag("library_item_${albumRef.key}").assertExists()
        rule.onNodeWithTag("library_downloads").assertDoesNotExist()
        rule.onNodeWithTag("create_playlist").assertDoesNotExist()
        rule.onNodeWithTag("edit_shelf").performClick()
        rule.onNodeWithTag("shelf_up_${artistRef.key}").performClick()
        rule.onNodeWithTag("shelf_order_save").performClick()
        rule.runOnIdle {
            assertEquals(listOf(artistRef, favoriteRef, albumRef) to 8L, controller.mixedOrder)
        }
        rule.onNodeWithTag("library_item_${albumRef.key}").performClick()
        rule.onNodeWithTag("album_more_${albumRef.id}").performClick()
        rule.onNodeWithTag("album_toggle_library").performClick()
        rule.runOnIdle {
            assertEquals(albumRef to false, controller.savedLibraryChange)
            assertFalse(controller.state.value.personalLibrary!!.hasItem(albumRef))
        }
    }

    @Test fun threeSearchTypesDispatchTheSameQueryToTheirOwnActions() {
        render(fixture(MainDestination.SEARCH))
        rule.onNodeWithTag("search_field").performTextInput("blue")
        rule.onNodeWithTag("search_submit").performClick()
        rule.runOnIdle { assertEquals("blue", controller.query); assertEquals("blue", controller.artistQuery); assertEquals("blue", controller.albumQuery) }
        rule.onNodeWithTag("browse_artist_The Slow Hours").performScrollTo().assertExists()
        rule.onNodeWithTag("browse_album_album-blue").performScrollTo().assertExists()
    }

    @Test fun searchArtistKeepsArtistDetailFreeOfInlinePhotoCreditWhilePreservingAttribution() {
        val local = Artist("Phoenix Legend", id = "art_loc_phoenix", source = "local")
        val remote = Artist("Provider Artist", id = "art_youtube_fixture", coverUrl = "https://fixture.invalid/media/covers/provider-fixture.webp", source = "youtube")
        val attribution = ArtistPhotoAttribution("Portrait Author", "CC BY 4.0",
            "https://creativecommons.org/licenses/by/4.0/", "https://commons.wikimedia.org/wiki/File:Portrait.webp")
        val photo = ArtistPhoto("https://fixture.invalid/media/artist-photos/art_loc_phoenix/fixture.webp", attribution = attribution)
        val initial = fixture(MainDestination.SEARCH).copy(query = "legend", artists = listOf(local, remote))
        render(initial, artistPhotos = mapOf(local.id!! to photo))
        val searchCard = rule.onNodeWithTag("browse_artist_${local.name}")
        searchCard.performScrollTo().assertIsDisplayed()
        searchCard.performClick()
        rule.onNodeWithTag("artist_detail").assertIsDisplayed()
        rule.onNodeWithTag("artist_photo_original").assertDoesNotExist()
        rule.onNodeWithTag("artist_photo_license").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(attribution, controller.state.value.selectedArtist?.photoAttribution)
        }
    }

    @Test fun artistOverflowManagesGroupCreationMembersAndRemovalThroughUnifiedDialog() {
        val local = Artist("Phoenix Legend", id = "art_loc_phoenix", source = "local")
        val remote = Artist("Phoenix Legend", id = "art_youtube_UCphoenix", source = "youtube")
        val thirdSource = Artist("Phoenix Legend", id = "art_future_phoenix", source = "Future Provider")
        val sameSource = Artist("Phoenix Legend", id = "art_loc_another_phoenix", source = "local")
        render(fixture(MainDestination.SEARCH).copy(selectedArtist = local))
        rule.runOnIdle {
            controller.availableArtistGroups = ArtistGroupList(7L, emptyList())
            controller.availableGroupCandidates = ArtistGroupCandidates(7L, listOf(
                ArtistGroupCandidate(remote.id!!, remote.source, remote.name, registered = true),
                ArtistGroupCandidate(thirdSource.id!!, thirdSource.source, thirdSource.name, registered = true),
                ArtistGroupCandidate(sameSource.id!!, sameSource.source, sameSource.name, registered = true),
            ))
        }
        rule.onNodeWithTag("artist_more").performClick()
        rule.onNodeWithTag("artist_merge_action").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_manage_tab_members").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_merge_search_submit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_merge_candidate_${remote.id}").performClick()
        rule.runOnIdle { assertNull(controller.lastGroupCreation) }
        rule.onNodeWithTag("artist_merge_confirm").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(Triple(7L, listOf(local.id, remote.id), "Phoenix Legend"), controller.lastGroupCreation)
        }
        rule.onNodeWithTag("artist_merge_linked_${remote.id}").assertExists()
        rule.onNodeWithTag("artist_merge_candidate_${sameSource.id}").performScrollTo().assertExists()
        rule.onNodeWithTag("artist_merge_candidate_${thirdSource.id}").performScrollTo().assertExists()
        rule.onNodeWithTag("artist_group_member_remove_${remote.id}").performScrollTo().performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("art_grp_created", controller.lastGroupMemberRemove?.first)
            assertEquals(remote.id, controller.lastGroupMemberRemove?.second)
        }
    }

    @Test fun preSearchShowsSplitRecentTermsAndDirectPicksWithoutQuickAccess() {
        render(
            fixture(MainDestination.SEARCH).copy(
                recentSearchTerms = listOf("Rain"),
                recentSearches = listOf(com.arcinks.flaretune.data.SearchEntity.fromSong(songs.first())),
            ),
        )
        rule.onNodeWithTag("recent_searches").assertExists()
        rule.onNodeWithText("Rain").performClick()
        rule.runOnIdle { assertEquals("Rain", controller.query) }
    }

    @Test fun artistCollectionAppendAndAndroidBackKeepExistingPlayer() {
        render(fixture().copy(selectedArtist = artist, artistSongs = songs.filter { it.canPlay }, artistAlbums = listOf(album)))
        rule.onNodeWithTag("artist_enqueue").assertDoesNotExist()
        rule.onNodeWithTag("artist_more").performClick()
        rule.onNodeWithTag("artist_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("artist_enqueue").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("first", "last"), controller.enqueued) }
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("artist_detail").assertDoesNotExist()
        rule.onNodeWithTag("mini_player").assertExists()
    }

    @Test fun accountHistoryNamesTheAffectedDevicesAndReportsSuccessOnlyAfterTheDeleteIsAcknowledged() {
        val artist = VisitedArtist(id = "art-1", name = "The Slow Hours", source = "local", visitedAtMs = 500L)
        render(fixture(MainDestination.HOME).copy(accountHistorySynced = true, visitedArtists = listOf(artist)))
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_clear").performClick()
        rule.onNodeWithText(rule.activity.getString(R.string.ft_listening_clear_account_history_message)).assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(R.string.ft_listening_clear_history_message)).assertDoesNotExist()
        rule.onNodeWithText(rule.activity.getString(R.string.ft_library_cancel)).performClick()

        rule.onNodeWithTag("history_tab_artists").performClick()
        rule.onNodeWithTag("history_remove_artist_id:art-1").performClick()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()
        rule.runOnIdle { controller.state.value = controller.state.value.copy(libraryMutationConflict = true) }
        rule.waitForIdle()
        rule.runOnIdle { controller.state.value = controller.state.value.copy(libraryMutationVersion = 1, libraryMutationConflict = false) }
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()
        rule.onNodeWithTag("history_remove_artist_id:art-1").performClick()
        rule.runOnIdle { controller.state.value = controller.state.value.copy(libraryMutationVersion = 2, visitedArtists = emptyList()) }
        rule.onNodeWithTag("action_feedback_toast").assertExists()
    }

    @Test fun historyHasIndependentRemoveAndClearActions() {
        render(fixture(MainDestination.HOME))
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_panel").assertExists()
        // Redundant inline trash icon was removed in favor of the song's more-options menu and multi-select.
        rule.onNodeWithTag("history_remove_first").assertDoesNotExist()
        rule.onNodeWithTag("song_more_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_remove").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("first", controller.removedHistory); assertEquals(2, controller.state.value.playback.queue.size) }
        rule.onNodeWithTag("history_back").performClick()
        rule.onNodeWithTag("history_panel").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w840dp-h900dp-mdpi")
    fun historyWideSplitPaneAndBatchMultiSelectPlayEnqueueAndRemoveMetadataTracks() {
        val metaFirst = songs[0].copy(audioUrl = "")
        val metaSecond = songs[1].copy(title = "Second Echo", audioUrl = "")
        render(
            fixture(MainDestination.HOME).copy(
                playHistory = listOf(metaFirst, metaSecond),
                playHistoryPlayedAt = mapOf(metaFirst.id to 2000L, metaSecond.id to 1000L),
            ),
        )
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("history_panel").assertIsDisplayed()
        rule.onNodeWithTag("history_split_left").assertIsDisplayed()
        val leftBounds = rule.onNodeWithTag("history_split_left").getUnclippedBoundsInRoot()
        val listBounds = rule.onNodeWithTag("history_list").getUnclippedBoundsInRoot()
        assertTrue("Expected history list right of split left pane", listBounds.left >= leftBounds.right - 1.dp)

        // Enter multi-select via long-press on a metadata-only history item; dock replaces nav while keeping mini player.
        rule.onNodeWithTag("history_song_first").performTouchInput { longClick() }
        rule.waitForIdle()
        rule.onNodeWithTag("history_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.onNodeWithTag("mini_player").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertDoesNotExist()

        // Metadata-only history songs remain playable/enqueueable in batch mode.
        rule.onNodeWithTag("batch_action_play").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("first"), controller.playedList?.first?.map { it.id }) }
        rule.onNodeWithTag("history_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_home").assertIsDisplayed()

        // Re-enter via top-bar button, select all, enqueue, then batch-remove.
        rule.onNodeWithTag("history_multiselect").performClick()
        rule.onNodeWithTag("history_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_enqueue").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("first", "unavailable"), controller.enqueued) }

        rule.onNodeWithTag("history_multiselect").performClick()
        rule.onNodeWithTag("history_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_remove").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(listOf("first", "unavailable"), controller.removedHistoryBatch)
            assertTrue(controller.state.value.playHistory.isEmpty())
        }
        rule.onNodeWithTag("history_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_home").assertIsDisplayed()
    }

    @Test fun historyBatchNeverTreatsAnUnrelatedEditAsSuccessAfterConflict() {
        val initial = fixture(MainDestination.HOME).copy(accountHistorySynced = true)
        render(initial)
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_multiselect").performClick()
        rule.onNodeWithTag("history_multiselect_select_all").performClick()
        val remove = rule.onNodeWithTag("batch_action_remove")
        remove.assertIsEnabled()
        fun update(change: (ClientUiState) -> ClientUiState) {
            rule.runOnIdle { controller.state.value = change(controller.state.value) }
            rule.waitForIdle()
        }
        fun unrelatedSuccess() {
            update { it.copy(libraryMutationVersion = it.libraryMutationVersion + 1, libraryMutationBusy = false,
                libraryMutationConflict = false) }
            rule.onNodeWithTag("history_multiselect_bar").assertIsDisplayed()
            rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()
            remove.assertIsEnabled()
        }
        unrelatedSuccess()
        rule.runOnIdle { assertNull(controller.removedHistoryBatch); controller.acceptHistoryBatch = false }
        remove.performClick()
        unrelatedSuccess()
        rule.runOnIdle { controller.acceptHistoryBatch = true; controller.holdHistoryBatch = true }
        remove.performClick()
        remove.assertIsNotEnabled()
        update { it.copy(libraryMutationConflict = true, libraryMutationBusy = false) }
        unrelatedSuccess()
        rule.runOnIdle { controller.holdHistoryBatch = false }
        remove.performClick()
        rule.onNodeWithTag("history_multiselect_bar").assertDoesNotExist()
        rule.runOnIdle { assertTrue(controller.state.value.playHistory.isEmpty()) }
    }

    @Test fun metadataOnlyHistoryRemainsClickableForFreshResolution() {
        render(fixture(MainDestination.HOME).copy(playHistory = listOf(songs[1])))
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_song_unavailable").performClick()
        rule.runOnIdle { assertEquals("unavailable", controller.historyPlayed) }
    }

    @Test fun continueListeningUsesTheChosenSnapshotWithoutAddingQueueHistoryOrFavorites() {
        val queue = listOf(songs.first()) + (0 until 29).map { Song("queued-$it", "Queued $it", audioUrl="https://fixture.invalid/$it.mp3") }
        render(fixture(MainDestination.HOME).copy(
            playback = PlaybackSnapshot(songs.first(), queue, 0, true),
            playHistory = listOf(songs.first(), queue[2]),
            favoriteSongs = listOf(queue[1]),
            continueListeningSongs = listOf(songs.first()),
        ))
        rule.onNodeWithTag("home_continue_song_first").performScrollTo()
        rule.onNodeWithTag("home_continue_playlist_commute").assertDoesNotExist()
        rule.onNodeWithTag("home_continue_artist_art_local_slow_hours").assertDoesNotExist()
        rule.onNodeWithTag("home_continue_song_queued-0").assertDoesNotExist()
        rule.onNodeWithTag("home_continue_song_queued-1").assertDoesNotExist()
        rule.onNodeWithTag("home_continue_song_first").performClick()
        rule.runOnIdle { assertEquals(songs.first().id, controller.state.value.playback.current?.id) }
        rule.onNodeWithTag("home_featured_cards").performScrollTo()
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_song_first").assertExists()
        rule.onNodeWithTag("history_song_queued-0").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "zh-rCN-w390dp-h844dp-night-mdpi")
    fun renderCompactLibraryAndPlaylistEditor() {
        render()
        screenshot("listening-library-compact")
        rule.onNodeWithTag("create_playlist").performClick()
        screenshot("listening-playlist-create")
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-night-mdpi")
    fun renderWideLibraryAndRealSongActions() {
        render(fixture(MainDestination.SEARCH).copy(query = "blue"))
        screenshot("listening-search-wide")
        rule.onNodeWithTag("song_more_first").performClick()
        rule.onNodeWithTag("song_action_favorite").assertIsDisplayed()
        screenshot("listening-song-actions-wide")
    }

    @Test
    fun homeFavoritePlaylistReturnsToHomeFromToolbarAndSystemBack() {
        render(fixture(MainDestination.HOME))

        rule.onNodeWithTag("home_favorites").performClick()
        rule.onNodeWithTag("library_playlist_back").performClick()
        rule.onNodeWithTag("home_favorites").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertIsSelected()

        rule.onNodeWithTag("home_favorites").performClick()
        rule.onNodeWithTag("library_playlist_back").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("home_favorites").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertIsSelected()
    }

    @Test
    fun homeFavoritesWithoutPlaylistMetadataReturnsToHome() {
        render(fixture(MainDestination.HOME).copy(playlists = emptyList()))

        rule.onNodeWithTag("home_favorites").performClick()
        rule.onNodeWithTag("favorites_song_list").assertIsDisplayed()
        rule.onNodeWithTag("library_tab_catalog").performClick()
        rule.onNodeWithTag("home_favorites").assertIsDisplayed()

        rule.onNodeWithTag("home_favorites").performClick()
        rule.onNodeWithTag("favorites_song_list").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("home_favorites").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertIsSelected()
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-night-mdpi")
    fun favoritePlaylistDrawsWhiteBackgroundRedHeartInsteadOfCollage() {
        val collageFav = favorites.copy(
            name = "我喜欢",
            songCount = 4,
            previewCovers = listOf(
                "https://fixture.invalid/art/0",
                "https://fixture.invalid/art/1",
                "https://fixture.invalid/art/2",
                "https://fixture.invalid/art/3",
            ),
        )
        render(
            fixture().copy(
                playlists = listOf(collageFav, regular),
                selectedPlaylist = collageFav,
                selectedPlaylistEntries = songs.map { PlaylistSong(it) },
                playlistSongs = songs.filter { it.canPlay },
            ),
        )
        val heartBounds = rule.onNodeWithTag("favorite_heart_cover").fetchSemanticsNode().boundsInRoot
        screenshot("favorite-heart-cover-detail")
        lateinit var crop: Bitmap
        rule.runOnIdle {
            val view = rule.activity.window.decorView
            val bmp = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bmp))
            val left = heartBounds.left.roundToInt().coerceIn(0, bmp.width - 1)
            val top = heartBounds.top.roundToInt().coerceIn(0, bmp.height - 1)
            crop = Bitmap.createBitmap(
                bmp,
                left,
                top,
                heartBounds.width.roundToInt().coerceAtLeast(1).coerceAtMost(bmp.width - left),
                heartBounds.height.roundToInt().coerceAtLeast(1).coerceAtMost(bmp.height - top),
            )
        }
        val pixels = crop.asImageBitmap().toPixelMap()
        var darkPixels = 0
        var whitePixels = 0
        var redPixels = 0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) {
            val px = pixels[x, y]
            if (px.red < 0.25f && px.green < 0.25f && px.blue < 0.25f) darkPixels++
            if (px.red > 0.90f && px.green > 0.90f && px.blue > 0.90f) whitePixels++
            if (px.red > 0.70f && (px.red - px.green) > 0.35f && (px.red - px.blue) > 0.35f) redPixels++
        }
        assertTrue("Favorites cover must adapt to dark theme surface (dark=$darkPixels, white=$whitePixels)", darkPixels > 1000 && whitePixels == 0)
        assertTrue("Favorites cover must draw vibrant red star (red=$redPixels)", redPixels > 400)
    }

    @Test @Config(qualifiers = "zh-rCN-w1280dp-h800dp-mdpi")
    fun homeFavoritesUsesLatestCoverAndWideSongShelvesKeepRowHeightAcrossColumns() {
        val sampleSongs = (0 until 12).map { index ->
            Song("song-$index", "Track $index", "Artist $index", audioUrl = "https://fixture.invalid/$index.mp3", coverUrl = "https://fixture.invalid/cover/$index.jpg")
        }
        render(
            fixture(MainDestination.HOME).copy(
                latestFavoriteCoverUrl = "https://fixture.invalid/cover/latest-fav.jpg",
                continueListeningSongs = sampleSongs,
                homeLibrarySongs = sampleSongs,
            ),
        )
        val favBounds = rule.onNodeWithTag("home_favorites").fetchSemanticsNode().boundsInRoot
        val historyBounds = rule.onNodeWithTag("home_history").fetchSemanticsNode().boundsInRoot
        val statsBounds = rule.onNodeWithTag("home_stats_card").fetchSemanticsNode().boundsInRoot
        val dockBounds = rule.onNodeWithTag("dock_wide").fetchSemanticsNode().boundsInRoot
        val navHomeBounds = rule.onNodeWithTag("nav_home").fetchSemanticsNode().boundsInRoot
        val navLibBounds = rule.onNodeWithTag("nav_library").fetchSemanticsNode().boundsInRoot
        val miniBounds = rule.onNodeWithTag("mini_player").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("home_queue_card").assertExists()
        rule.onAllNodes(
            hasText(rule.activity.getString(R.string.ft_drawer_recent_plays)) and hasAnyAncestor(hasTestTag("home_history")),
            useUnmergedTree = true,
        ).assertCountEquals(0)
        val miniCoverBounds = rule.onNodeWithTag("mini_player_wide_cover", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Wide mini player cover should meet the top, start, and bottom edges",
            kotlin.math.abs(miniCoverBounds.left - miniBounds.left) <= 1f &&
                kotlin.math.abs(miniCoverBounds.top - miniBounds.top) <= 1f &&
                kotlin.math.abs(miniCoverBounds.bottom - miniBounds.bottom) <= 1f,
        )
        rule.onNodeWithTag("favorite_heart_cover").assertDoesNotExist()
        rule.onNodeWithTag("home_continue_song_song-0").performScrollTo()
        val continueCardBounds = rule.onNodeWithTag("home_continue_song_song-0").fetchSemanticsNode().boundsInRoot
        rule.onNodeWithTag("home_song_song-3").performScrollTo()
        rule.onNodeWithTag("home_feed").performTouchInput { swipeUp() }
        rule.waitForIdle()
        val rootWidth = rule.onNodeWithTag("home_page").fetchSemanticsNode().boundsInRoot.width
        val col1Row0 = rule.onNodeWithTag("home_song_song-0").fetchSemanticsNode().boundsInRoot
        val col1Row3 = rule.onNodeWithTag("home_song_song-3").fetchSemanticsNode().boundsInRoot
        val col2Row0 = rule.onNodeWithTag("home_song_song-4").fetchSemanticsNode().boundsInRoot
        val col3Row0 = rule.onNodeWithTag("home_song_song-8").fetchSemanticsNode().boundsInRoot
        val density = rule.density.density
        assertTrue("Shortcut row order should place History and Stats after Favorites", favBounds.right < historyBounds.left && historyBounds.right < statsBounds.left)
        assertTrue("Wide hero card should be compact two-column (>=280dp wide, 112..136dp tall), got ${favBounds.width / density}x${favBounds.height / density}dp", favBounds.width / density >= 280f && favBounds.height / density in 112f..136f)
        assertTrue("Continue listening card should be 1:1 square tile (>=140dp wide on 1280dp), got ${continueCardBounds.width / density}x${continueCardBounds.height / density}dp", continueCardBounds.width / density >= 140f && kotlin.math.abs(continueCardBounds.width - continueCardBounds.height) / density <= 2f)
        assertTrue("Wide dock should be refined floating glass (70..78dp tall, 880..960dp wide on 1280dp), got ${dockBounds.width / density}x${dockBounds.height / density}dp", dockBounds.height / density in 70f..78f && dockBounds.width / density in 880f..960f)
        val navWidth = navLibBounds.right - navHomeBounds.left
        assertTrue("Navigation bar ($navWidth) must be wider than mini player (${miniBounds.width})", navWidth > miniBounds.width)
        assertTrue("Row height must remain >= 76dp (${col1Row0.height / density}dp)", col1Row0.height / density >= 76f)
        assertTrue("Row 4 of col 1 sits below row 0", col1Row3.top > col1Row0.bottom)
        assertTrue("Column 2 sits to the right of Column 1 at same vertical level", col2Row0.left > col1Row0.right && kotlin.math.abs(col2Row0.top - col1Row0.top) < 2f)
        val colWidthFraction = col1Row0.width / rootWidth
        assertTrue("Column width (~2/5 of screen) should be 0.35..0.44, was $colWidthFraction", colWidthFraction in 0.35f..0.44f)
        val col3VisibleFraction = (rootWidth - col3Row0.left) / rootWidth
        assertTrue("Column 3 should peek ~1/5 of screen (0.14..0.24), was $col3VisibleFraction", col3VisibleFraction in 0.14f..0.24f)
    }

    @Test @Config(qualifiers = "zh-rCN-w1070dp-h790dp-mdpi")
    fun continuingShelfKeepsCurrentPageWhenStartupSnapshotChanges() {
        val initial = (0 until 18).map { index ->
            songs.first().copy(id = "continue-$index", title = "Continue $index")
        }
        render(fixture(MainDestination.HOME).copy(continueListeningSongs = initial, homeListeningSnapshotRevision = 1))
        val secondPage = "home_continue_dot_1"
        rule.onNodeWithTag(secondPage).performScrollTo()
        rule.onNodeWithTag("home_feed").performTouchInput { swipeUp(startY = centerY, endY = centerY - 140f) }
        rule.waitForIdle()
        rule.onNodeWithTag(secondPage).performClick().assertIsSelected()

        rule.runOnIdle {
            val replacement = initial.first().copy(id = "continue-replacement", title = "Refreshed first track")
            controller.state.value = controller.state.value.copy(
                continueListeningSongs = listOf(replacement) + initial.drop(1),
                homeListeningSnapshotRevision = 2,
            )
        }
        rule.onNodeWithTag(secondPage).assertIsSelected()
    }

    @Test @Config(qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
    fun phoneHomeEnlargesHeroCardsSupportsTopFiltersAndClearsBottomGestureBar() {
        render(
            fixture(MainDestination.HOME).copy(
                continueListeningSongs = songs.filter { it.canPlay },
                continueListeningPlaylists = listOf(regular),
                continueListeningArtists = listOf(Artist("Slow Hours", id = "art_local_slow_hours", source = "local")),
                discoverySongs = songs.filter { it.canPlay },
            ),
        )
        rule.onNodeWithTag("mini_player_wide_cover", useUnmergedTree = true).assertDoesNotExist()
        val density = rule.density.density
        val favBounds = rule.onNodeWithTag("home_favorites").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Phone hero card should be compact two-column (>=290dp wide, 112..136dp tall), got ${favBounds.width / density}x${favBounds.height / density}dp",
            favBounds.width / density >= 290f && favBounds.height / density in 112f..136f,
        )
        rule.onNodeWithTag("home_featured_dots").assertIsDisplayed()
        rule.onNodeWithTag("home_featured_dot_0").assertIsDisplayed()
        rule.onNodeWithTag("home_featured_dot_2").assertIsDisplayed()

        rule.onNodeWithTag("home_continue_shelf").assertExists()
        rule.onNodeWithTag("home_continue_song_first").assertExists()
        rule.onNodeWithTag("home_continue_shelf").performScrollToNode(hasTestTag("home_continue_playlist_commute"))
        rule.onNodeWithTag("home_continue_playlist_commute").assertIsDisplayed()
        rule.onNodeWithTag("home_continue_shelf").performScrollToNode(hasTestTag("home_continue_artist_art_local_slow_hours"))
        rule.onNodeWithTag("home_continue_artist_art_local_slow_hours").assertIsDisplayed()

        val dockBounds = rule.onNodeWithTag("dock_compact").fetchSemanticsNode().boundsInRoot
        val navBounds = rule.onNodeWithTag("nav_discover").fetchSemanticsNode().boundsInRoot
        val bottomClearanceDp = (dockBounds.bottom - navBounds.bottom) / density
        assertTrue("Compact nav should clear floating gesture pill (>=12dp), got ${bottomClearanceDp}dp", bottomClearanceDp >= 12f)

        rule.onNodeWithTag("home_filter_all").assertDoesNotExist()
        rule.onNodeWithTag("home_filter_continue").assertDoesNotExist()
        rule.onNodeWithTag("home_discovery").performScrollTo()
        rule.onNodeWithTag("home_discovery").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_favorites").assertIsDisplayed()
    }

    @Test fun continueListeningOpensTheOriginalArtistAndOmitsTheRelatedAlbum() {
        val externalArtistId = "art_youtube_slow_hours"
        val externalAlbumId = "alb_youtube_blue_hour"
        val track = songs.first().copy(source = "youtube", artistId = externalArtistId, albumId = externalAlbumId)
        render(fixture(MainDestination.HOME).copy(
            continueListeningSongs = listOf(track),
            continueListeningPlaylists = listOf(regular),
            continueListeningArtists = listOf(Artist(track.artist, id = externalArtistId, source = "youtube")),
            recentSearches = listOf(SearchEntity.fromArtist(track.artist)),
        ))

        val artistTag = "home_continue_artist_$externalArtistId"
        rule.onNodeWithTag("home_continue_shelf").performScrollToNode(hasTestTag(artistTag))
        rule.onNodeWithTag("home_continue_song_${track.id}").assertIsDisplayed()
        rule.onNodeWithTag("home_continue_playlist_${regular.id}").assertIsDisplayed()
        rule.onNodeWithTag("home_continue_album_$externalAlbumId").assertDoesNotExist()
        rule.onNodeWithTag(artistTag).assertIsDisplayed().performClick()
        rule.runOnIdle {
            assertEquals(externalArtistId, controller.state.value.selectedArtist?.id)
            assertEquals("youtube", controller.state.value.selectedArtist?.source)
        }
    }

    @Test fun homeProjectionSkipsUnrelatedSnapshotsButUpdatesVisiblePlayback() {
        val source = mutableStateOf(fixture(MainDestination.HOME))
        val compositions = mutableListOf<HomeFeedUiState>()
        val onCompose: (HomeFeedUiState) -> Unit = { compositions += it }
        rule.setContent { ObserveHomeFeedComposition(rememberHomeFeedUiState(source.value), onCompose) }

        rule.runOnIdle {
            assertEquals(1, compositions.size)
            val original = source.value
            source.value = original.copy(
                playback = original.playback.copy(positionMs = original.playback.positionMs + 1_000),
                selectedAlbum = album,
                query = "unrelated search",
            )
        }
        rule.runOnIdle {
            assertEquals(1, compositions.size)
            val original = source.value
            source.value = original.copy(playback = original.playback.copy(playing = false))
        }
        rule.runOnIdle {
            assertEquals(2, compositions.size)
            assertFalse(compositions.last().playing)
        }
    }

    @Test fun continueListeningFillsTheExistingArtistCardWhenItsPortraitArrives() {
        val artistId = "art_youtube_slow_hours"
        val portrait = "https://fixture.invalid/media/covers/late-artist.webp"
        val portraitRequested = java.util.concurrent.atomic.AtomicBoolean(false)
        val track = songs.first().copy(source = "youtube", artistId = artistId, coverUrl = null)
        val initial = fixture(MainDestination.HOME).copy(continueListeningSongs = listOf(track),
            continueListeningArtists = listOf(Artist(track.artist, id = artistId, source = "youtube")),
            visitedArtists = listOf(VisitedArtist(artistId, track.artist, "youtube", 10)))
        render(initial, observeArtwork = { if (it == portrait) portraitRequested.set(true) })
        val artistTag = "home_continue_artist_$artistId"
        rule.onNodeWithTag("home_continue_shelf").performScrollToNode(hasTestTag(artistTag))
        val tile = rule.onNodeWithTag(artistTag).assertIsDisplayed()
        val before = tile.fetchSemanticsNode().boundsInRoot
        assertFalse(portraitRequested.get())
        rule.runOnIdle {
            controller.state.value = controller.state.value.copy(visitedArtists =
                listOf(initial.visitedArtists.single().copy(coverUrl = portrait)))
        }
        rule.waitForIdle()
        assertEquals(before, tile.fetchSemanticsNode().boundsInRoot)
        rule.waitUntil(5_000) { portraitRequested.get() }
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-night-mdpi")
    fun wideSearchCanScrollTheAlbumTextEntirelyAboveTheDock() {
        val album = Album("long-album", "Come Into My World (Extended Version) / Special Edition", "Alexandra Stan / NERVO")
        render(fixture(MainDestination.SEARCH).copy(
            query = "Come Into My World", searchAlbums = listOf(album),
        ))
        rule.onNodeWithTag("catalog_list").performTouchInput {
            repeat(3) { swipeUp(startY = height * 0.76f, endY = height * 0.18f) }
        }
        val artistRow = rule.onNodeWithText(album.artist, useUnmergedTree = true)
        artistRow.assertIsDisplayed()
        val dockTop = rule.onNodeWithTag("dock_wide").fetchSemanticsNode().boundsInRoot.top
        assertTrue(artistRow.fetchSemanticsNode().boundsInRoot.bottom <= dockTop)
        screenshot("listening-search-album-above-dock")
    }

    @Test @Config(qualifiers = "zh-rCN-w360dp-h740dp-night-mdpi")
    fun renderLargeTextPlaylistAndAccessibleControls() {
        render(fixture().copy(selectedPlaylist = regular, selectedPlaylistEntries = songs.map { PlaylistSong(it) }, playlistSongs = songs.filter { it.canPlay }), largeText = true)
        rule.onNodeWithTag("playlist_search_toggle").assertIsDisplayed()
        rule.onNodeWithTag("playlist_play").performScrollTo().assertIsDisplayed()
        screenshot("listening-playlist-large")
    }

    @Test
    fun searchDraftPreservesTrailingSpaceAndOnlySubmitsFromTheKeyboardOrButton() {
        render(fixture(MainDestination.SEARCH))
        rule.onNodeWithTag("search_field").performTextInput("rain ")
        rule.mainClock.advanceTimeBy(450)
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("", controller.query) }
        rule.onNodeWithTag("search_field").assert(hasText("rain "))
        rule.onNodeWithTag("search_field").performImeAction()
        rule.runOnIdle { assertEquals("rain", controller.query) }
        rule.runOnIdle { controller.search("") }
        rule.waitForIdle()
        rule.onNodeWithTag("search_field").assert(hasText(""))
        rule.onNodeWithTag("search_field").performTextInput("blue")
        rule.onNodeWithTag("search_submit").performClick()
        rule.runOnIdle { assertEquals("blue", controller.query) }
    }

    @Test @Config(qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
    fun homePullRefreshKeepsScrollNavigationAndHasNoSectionPills() {
        val sampleSongs = (0 until 12).map { index ->
            Song("song-$index", "Track $index", "Artist $index", audioUrl = "https://fixture.invalid/$index.mp3")
        }
        render(
            fixture(MainDestination.HOME).copy(
                continueListeningSongs = sampleSongs,
                discoverySongs = emptyList(),
                discoveryLoading = false,
                discoveryNotice = null,
                homeLibrarySongs = sampleSongs,
            ),
        )
        rule.onNodeWithTag("home_filter_discovery").assertDoesNotExist()
        rule.onNodeWithTag("home_filter_all").assertDoesNotExist()
        rule.onNodeWithTag("home_feed").performTouchInput {
            swipeDown(startY = height * 0.20f, endY = height * 0.80f, durationMillis = 500)
        }
        rule.runOnIdle { assertEquals(1, controller.homeRefreshCalls) }
        rule.onNodeWithTag("home_song_song-0").performScrollTo()
        rule.onNodeWithTag("home_song_song-0").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "zh-rCN-w412dp-h915dp-mdpi")
    fun mainTabsOmitTopRightRefreshAndLibraryEmptyPromptMatchesButtonLabel() {
        render(
            fixture(MainDestination.LIBRARY).copy(
                playlists = emptyList(),
            ),
        )
        rule.onNodeWithTag("library_refresh").assertDoesNotExist()
        rule.onNodeWithTag("library_heading_pill").assertDoesNotExist()
        rule.onNodeWithTag("library_filter_all").assertExists()
        rule.onNodeWithTag("library_sort_button").assertDoesNotExist()
        rule.onNodeWithText("还没有自建歌单，点击“创建歌单”创建你的第一个歌单吧。").assertIsDisplayed()
        rule.onNodeWithTag("nav_discover").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("discover_refresh").assertDoesNotExist()
        rule.onNodeWithTag("nav_search").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("search_refresh").assertDoesNotExist()
        rule.onNodeWithTag("nav_home").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("home_refresh").assertDoesNotExist()
    }

    @Test fun singleSongDiscoveryEntriesInsertAsNextWhilePlayAllReplacesQueue() {
        render(
            fixture(MainDestination.HOME).copy(
                playback = PlaybackSnapshot(songs.first(), listOf(songs.first(), songs.last()), 0, true),
                recentSearchTerms = emptyList(),
                recentSearches = listOf(SearchEntity.fromSong(songs[2])),
            ),
        )
        // 1. Home "From your library": clicking single song uses playSingleAsNext; Play All replaces queue.
        rule.onNodeWithTag("home_library_play_all").performScrollTo()
        rule.onNodeWithTag("home_song_last").performClick()
        rule.runOnIdle {
            assertEquals("last", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
        rule.onNodeWithTag("home_library_play_all").performClick()
        rule.runOnIdle {
            assertEquals(listOf("first", "last"), controller.playedList?.first?.map { it.id })
            assertEquals(0, controller.playedList?.second)
        }

        // 2. Search pre-search recent song & search overview: clicking single song uses playSingleAsNext; Play All replaces queue.
        controller.insertedNext = null
        controller.playedList = null
        rule.onNodeWithTag("nav_search").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("沿途的光").performClick()
        rule.runOnIdle { assertEquals("last", controller.openedRecentSearch?.id) }

        controller.state.value = controller.state.value.copy(query = "rain")
        rule.waitForIdle()
        rule.onNodeWithTag("catalog_list").performScrollToNode(hasTestTag("search_play_all"))
        rule.onNodeWithTag("song_first").performClick()
        rule.runOnIdle {
            assertEquals("first", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
        rule.onNodeWithTag("search_play_all").performClick()
        rule.runOnIdle {
            assertEquals(listOf("first", "last"), controller.playedList?.first?.map { it.id })
        }
    }

    @Test fun homeRandomDiscoveryShelfRowClickAndMenuPlayBothInsertAsNext() {
        render(
            fixture(MainDestination.HOME).copy(
                discoverySongs = listOf(songs[2]),
                discoveryLoading = false,
                discoveryNotice = null,
                homeLibrarySongs = listOf(songs.first()),
                recentSearches = emptyList(),
            ),
        )
        rule.onNodeWithTag("discovery_song_last").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("last", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
        controller.insertedNext = null
        rule.onNodeWithTag("song_more_last").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_play").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("last", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
    }

    @Test fun discoverSongsShelfRowClickAndMenuPlayBothInsertAsNext() {
        render(
            fixture(MainDestination.DISCOVER).copy(
                songs = listOf(songs.first(), songs[2]),
            ),
        )
        rule.onNodeWithTag("discover_song_last").performScrollTo()
        rule.onNodeWithTag("discover_song_last").assertIsDisplayed()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { action -> action.invoke() }
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("last", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
        controller.insertedNext = null
        rule.onNodeWithTag("song_more_first").assertExists()
            .performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick) { action -> action.invoke() }
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_play").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals("first", controller.insertedNext?.id)
            assertNull(controller.playedList)
        }
    }

    @Test fun playHistoryFourTabsRenderSwitchRestoreQueueAndSupportBackStack() {
        val artist = VisitedArtist(id = "art-1", name = "The Slow Hours", source = "local", visitedAtMs = 500L)
        val collection = PlayedCollection(
            type = PlayedCollectionType.ALBUM,
            id = "alb-1",
            title = "Blue hour",
            subtitle = "The Slow Hours",
            trackCount = 8,
            source = "local",
            kind = "regular",
            playedAtMs = 600L,
        )
        val snapshot = QueueSnapshot(
            id = "snap-1",
            capturedAtMs = 700L,
            sourceLabel = "Morning Mix",
            sourceType = "playlist",
            songs = songs,
            currentIndex = 2,
        )
        render(
            fixture(MainDestination.HOME).copy(
                playHistory = listOf(songs.first(), songs.last()),
                visitedArtists = listOf(artist),
                playedCollections = listOf(collection),
                queueSnapshots = listOf(snapshot),
            ),
        )
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_panel").assertExists()

        // Songs tab: Play All dispatches playSongs, row click dispatches playHistorySong.
        rule.onNodeWithTag("history_play_all").performClick()
        rule.runOnIdle {
            assertEquals(listOf("first", "last"), controller.playedList?.first?.map { it.id })
        }

        // Artists tab
        rule.onNodeWithTag("history_tab_artists").performClick()
        rule.onNodeWithTag("history_artists_list").assertExists()
        rule.onNodeWithTag("history_artist_id:art-1").performClick()
        rule.runOnIdle { assertEquals("The Slow Hours", controller.state.value.selectedArtist?.name) }
        rule.runOnIdle { controller.closeArtist() }
        rule.onNodeWithTag("history_remove_artist_id:art-1").performClick()
        rule.runOnIdle { assertEquals("id:art-1", controller.removedArtistKey) }

        // Collections tab
        rule.onNodeWithTag("history_tab_collections").performClick()
        rule.onNodeWithTag("history_collections_list").assertExists()
        rule.onNodeWithTag("history_play_collection_ALBUM:alb-1").performClick()
        rule.runOnIdle { assertEquals("alb-1", controller.playedCollection?.id) }
        rule.onNodeWithTag("history_remove_collection_ALBUM:alb-1").performClick()
        rule.runOnIdle { assertEquals("ALBUM:alb-1", controller.removedCollectionKey) }

        // Queues tab
        rule.onNodeWithTag("history_tab_queues").performClick()
        rule.onNodeWithTag("history_queues_list").assertExists()
        rule.onNodeWithTag("history_current_queue_card").assertExists()
        rule.onNodeWithTag("history_restore_queue_snap-1").performClick()
        rule.runOnIdle { assertEquals("snap-1", controller.restoredSnapshotId) }
        rule.onNodeWithTag("history_remove_queue_snap-1").performClick()
        rule.runOnIdle { assertEquals("snap-1", controller.removedSnapshotId) }

        // System Back closes PlayHistoryPage.
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.onNodeWithTag("history_panel").assertDoesNotExist()
    }

    @Test fun playHistoryArtistsCollectionsAndQueuesClearRequireConfirmation() {
        val artist = VisitedArtist(id = "art-1", name = "The Slow Hours", source = "local", visitedAtMs = 500L)
        val collection = PlayedCollection(
            type = PlayedCollectionType.ALBUM,
            id = "alb-1",
            title = "Blue hour",
            subtitle = "The Slow Hours",
            trackCount = 8,
            source = "local",
            kind = "regular",
            playedAtMs = 600L,
        )
        val snapshot = QueueSnapshot(
            id = "snap-1",
            capturedAtMs = 700L,
            sourceLabel = "Morning Mix",
            sourceType = "playlist",
            songs = songs,
            currentIndex = 1,
        )
        render(
            fixture(MainDestination.HOME).copy(
                visitedArtists = listOf(artist),
                playedCollections = listOf(collection),
                queueSnapshots = listOf(snapshot),
            ),
        )
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()

        // Artists clear confirmation: Cancel retains data, Confirm executes clear.
        rule.onNodeWithTag("history_tab_artists").performClick()
        rule.onNodeWithTag("history_clear_artists").performClick()
        rule.onNodeWithTag("history_clear_dialog").assertIsDisplayed()
        rule.onNodeWithTag("history_clear_cancel").performClick()
        rule.onNodeWithTag("history_clear_dialog").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(0, controller.clearedVisitedArtistsCount)
            assertEquals(1, controller.state.value.visitedArtists.size)
        }
        rule.onNodeWithTag("history_clear_artists").performClick()
        rule.onNodeWithTag("history_clear_confirm").performClick()
        rule.onNodeWithTag("history_clear_dialog").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(1, controller.clearedVisitedArtistsCount)
            assertTrue(controller.state.value.visitedArtists.isEmpty())
        }

        // Collections clear confirmation: Cancel retains data, Confirm executes clear.
        rule.onNodeWithTag("history_tab_collections").performClick()
        rule.onNodeWithTag("history_clear_collections").performClick()
        rule.onNodeWithTag("history_clear_dialog").assertIsDisplayed()
        rule.onNodeWithTag("history_clear_cancel").performClick()
        rule.runOnIdle {
            assertEquals(0, controller.clearedPlayedCollectionsCount)
            assertEquals(1, controller.state.value.playedCollections.size)
        }
        rule.onNodeWithTag("history_clear_collections").performClick()
        rule.onNodeWithTag("history_clear_confirm").performClick()
        rule.runOnIdle {
            assertEquals(1, controller.clearedPlayedCollectionsCount)
            assertTrue(controller.state.value.playedCollections.isEmpty())
        }

        // Queues clear confirmation: Cancel retains data, Confirm executes clear.
        rule.onNodeWithTag("history_tab_queues").performClick()
        rule.onNodeWithTag("history_clear_queues").performClick()
        rule.onNodeWithTag("history_clear_dialog").assertIsDisplayed()
        rule.onNodeWithTag("history_clear_cancel").performClick()
        rule.runOnIdle {
            assertEquals(0, controller.clearedQueueSnapshotsCount)
            assertEquals(1, controller.state.value.queueSnapshots.size)
        }
        rule.onNodeWithTag("history_clear_queues").performClick()
        rule.onNodeWithTag("history_clear_confirm").performClick()
        rule.runOnIdle {
            assertEquals(1, controller.clearedQueueSnapshotsCount)
            assertTrue(controller.state.value.queueSnapshots.isEmpty())
        }
    }

    @Test fun playbackFeedbackNeverFiresOptimisticallyOnClickAndRendersVerifiedEvents() {
        val snapshot = QueueSnapshot(
            id = "snap-1",
            capturedAtMs = 700L,
            sourceLabel = "Morning Mix",
            sourceType = "playlist",
            songs = songs,
            currentIndex = 1,
        )
        render(
            fixture(MainDestination.HOME).copy(
                query = "first",
                recentSearches = listOf(SearchEntity.fromSong(songs.first())),
                playHistory = listOf(songs.first(), songs.last()),
                queueSnapshots = listOf(snapshot),
            ),
        )

        // Clicking Home song, Search song, History song, and Restore Queue must not show optimistic feedback.
        rule.onNodeWithTag("home_song_last").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()

        rule.onNodeWithTag("nav_search").performClick()
        rule.onNodeWithTag("song_first").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()

        rule.onNodeWithTag("nav_home").performClick()
        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()
        rule.onNodeWithTag("history_song_first").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()

        rule.onNodeWithTag("history_tab_queues").performClick()
        rule.onNodeWithTag("history_restore_queue_snap-1").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertDoesNotExist()

        // Verified feedback events from ViewModel render localized toast and are dismissed cleanly.
        rule.runOnIdle {
            controller.state.value = controller.state.value.copy(
                playbackFeedback = PlaybackFeedbackEvent(101L, PlaybackFeedbackKind.TRACK_UNAVAILABLE),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertIsDisplayed()
        rule.onNodeWithText(rule.activity.getString(com.arcinks.flaretune.R.string.ft_feedback_track_unavailable)).assertIsDisplayed()
        rule.runOnIdle { assertNull(controller.state.value.playbackFeedback) }

        rule.runOnIdle {
            controller.state.value = controller.state.value.copy(
                playbackFeedback = PlaybackFeedbackEvent(102L, PlaybackFeedbackKind.QUEUE_RESTORED_PARTIAL, omittedCount = 2),
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertIsDisplayed()
        rule.onNodeWithText(rule.activity.resources.getQuantityString(com.arcinks.flaretune.R.plurals.ft_history_queue_restored_partial, 2, 2)).assertIsDisplayed()
        rule.runOnIdle { assertNull(controller.state.value.playbackFeedback) }
    }

    @Test @Config(qualifiers = "zh-rCN-w390dp-h844dp-mdpi")
    fun shelfHeadingAndPlayHistoryPageLargeTextNarrowViewportDoesNotClipOrOverlap() {
        assertLargeFontAccessibleLayout(viewportMaxWidth = 390.dp)
    }

    @Test @Config(qualifiers = "zh-rCN-w1024dp-h768dp-mdpi")
    fun shelfHeadingAndPlayHistoryPageTabletLargeTextLayoutDoesNotClip() {
        assertLargeFontAccessibleLayout(viewportMaxWidth = 1024.dp)
    }

    private fun assertLargeFontAccessibleLayout(viewportMaxWidth: androidx.compose.ui.unit.Dp) {
        val snapshot = QueueSnapshot(
            id = "snap-1",
            capturedAtMs = 700L,
            sourceLabel = "Morning Mix",
            sourceType = "playlist",
            songs = songs,
            currentIndex = 1,
        )
        render(
            fixture(MainDestination.HOME).copy(
                playHistory = listOf(songs.first(), songs.last()),
                queueSnapshots = listOf(snapshot),
            ),
            largeText = true,
        )

        val playAllHome = rule.onNodeWithTag("home_library_play_all").performScrollTo().assertIsDisplayed()
        playAllHome.assertHeightIsAtLeast(48.dp)
        val allHome = rule.onNodeWithTag("home_all_songs").performScrollTo().assertIsDisplayed()
        allHome.assertHeightIsAtLeast(48.dp)
        val playAllHomeRect = playAllHome.getUnclippedBoundsInRoot()
        val allHomeRect = allHome.getUnclippedBoundsInRoot()
        assertTrue(allHomeRect.right <= playAllHomeRect.left + 1.dp || allHomeRect.bottom <= playAllHomeRect.top + 1.dp)
        assertTrue(allHomeRect.right <= viewportMaxWidth + 1.dp)
        assertTrue(playAllHomeRect.right <= viewportMaxWidth + 1.dp)

        rule.onNodeWithTag("home_featured_cards").performScrollToNode(hasTestTag("home_history"))
        rule.onNodeWithTag("home_history").performClick()

        val tabTags = listOf("history_tab_songs", "history_tab_artists", "history_tab_collections", "history_tab_queues")
        val tabRects = tabTags.map { tag ->
            val node = rule.onNodeWithTag(tag).assertIsDisplayed()
            node.assertHeightIsAtLeast(48.dp)
            node.getUnclippedBoundsInRoot().also { rect ->
                assertTrue("$tag right=${rect.right} exceeds $viewportMaxWidth", rect.right <= viewportMaxWidth + 1.dp)
            }
        }
        for (i in tabRects.indices) {
            for (j in i + 1 until tabRects.size) {
                val a = tabRects[i]
                val b = tabRects[j]
                val disjoint = a.right <= b.left + 1.dp || b.right <= a.left + 1.dp ||
                    a.bottom <= b.top + 1.dp || b.bottom <= a.top + 1.dp
                assertTrue("History tabs $i and $j overlap: $a vs $b", disjoint)
            }
        }

        rule.onNodeWithTag("history_play_all").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)

        rule.onNodeWithTag("history_tab_queues").performClick()
        rule.onNodeWithTag("history_open_current_queue").assertIsDisplayed().assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("history_restore_queue_snap-1").performScrollTo().assertIsDisplayed().assertHeightIsAtLeast(48.dp)
    }

    private fun screenshot(name: String) {
        rule.mainClock.advanceTimeBy(500); rule.waitForIdle()
        val directory = File(checkNotNull(System.getProperty("flaretune.screenshots.dir"))).apply { mkdirs() }
        rule.runOnIdle {
            val view = android.view.inspector.WindowInspector.getGlobalWindowViews().lastOrNull { it.isShown && it.width > 0 && it.height > 0 } ?: rule.activity.window.decorView
            val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(android.graphics.Canvas(bitmap))
            File(directory, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            assertTrue(bitmap.width > 100 && bitmap.height > 100)
        }
    }
}

private class FeatureActions(
    val state: MutableState<ClientUiState>,
    private val songs: List<Song>,
    private val playlist: PlaylistSummary,
    val lyricStateFlow: MutableStateFlow<LyricState> = MutableStateFlow(LyricState()),
) : ClientActions {
    var created: Triple<String,String,List<String>>? = null
    var favoriteId: String? = null
    var added: Pair<List<String>,List<String>>? = null
    var deleted: String? = null
    var shelf: List<String>? = null
    var mixedOrder: Pair<List<LibraryItemRef>, Long>? = null
    var savedLibraryChange: Pair<LibraryItemRef, Boolean>? = null
    var enqueued: List<String>? = null
    var removedHistory: String? = null
    var removedHistoryBatch: List<String>? = null
    var historyPlayed: String? = null
    var insertedNext: Song? = null
    var playNextSong: Song? = null
    var playedList: Pair<List<Song>, Int>? = null
    var openedRecentSearch: SearchEntity? = null
    var removedArtistKey: String? = null
    var playedCollection: PlayedCollection? = null
    var removedCollectionKey: String? = null
    var restoredSnapshotId: String? = null
    var removedSnapshotId: String? = null
    val pickerOwners = mutableListOf<String?>()
    var queueClears = 0
    var clearedVisitedArtistsCount = 0
    var clearedPlayedCollectionsCount = 0
    var clearedQueueSnapshotsCount = 0
    var failFavoriteToggle = false
    var removedPlaylistSongs: List<String>? = null
    var query = ""; var artistQuery = ""; var albumQuery = ""; var pickerQuery = ""
    private fun success(update: (ClientUiState)->ClientUiState = { it }) { state.value = update(state.value).copy(libraryMutationVersion = state.value.libraryMutationVersion + 1) }
    val lyricActions = mutableListOf<String>()
    var lyricSearchSongId: String? = null
    var lyricSearchQuery: LyricSearchQuery? = null
    val lyricInspectionBatches = mutableListOf<List<String>>()
    var appliedLyricSelection: Triple<String, String, Long>? = null
    override suspend fun searchLyricCandidates(song: Song, query: LyricSearchQuery): LyricCandidateSession {
        lyricSearchSongId = song.id
        lyricSearchQuery = query
        return LyricCandidateSession(
            song.id, query, LyricWorkspace("test-recording", 7, "prior-file", LyricDocument()),
            LyricCandidateSearchResult(listOf(
                LyricCandidate("lrclib", "top", query.title, query.artist),
                LyricCandidate("lyric_fixture", "selected", query.title, query.artist),
                LyricCandidate("lrclib", "third", query.title, query.artist),
                LyricCandidate("lrclib", "fourth", query.title, query.artist),
                LyricCandidate("lrclib", "fifth", query.title, query.artist),
            ), mapOf("lyric_fixture" to "Fixture lyric source")), 0L,
        )
    }
    override suspend fun inspectLyricCandidates(
        song: Song,
        session: LyricCandidateSession,
        candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> {
        assertEquals(song.id, session.songId)
        assertEquals(lyricSearchQuery, session.query)
        lyricInspectionBatches += candidates.map { it.providerLyricId }
        return candidates.associateWith { candidate ->
            val chosen = candidate.providerLyricId == "selected"
            val translation = "我只选择这一份".takeIf { chosen }
            Result.success(LyricCandidatePreview(
                lines = listOf(LyricLine("Preview lyrics", translation = translation, timeSeconds = 4.0)),
                syncMode = if (chosen) "word" else "line",
                score = when (candidate.providerLyricId) {
                    "selected" -> 24
                    "fifth" -> 18
                    else -> 19
                },
                versionPoints = 11, syncPoints = if (chosen) 12 else 8, translationPoints = if (chosen) 1 else 0,
                versionEvidence = "aligned", translationAvailable = chosen, translationLanguage = "zh".takeIf { chosen },
            ))
        }
    }
    override suspend fun applyLyricCandidate(song: Song, session: LyricCandidateSession, candidate: LyricCandidate) {
        assertEquals(lyricSearchQuery, session.query)
        appliedLyricSelection = Triple(song.id, candidate.providerLyricId, session.workspace.revision)
    }
    override suspend fun refreshPublishedLyrics(song: Song) {
        lyricActions += "refresh:${song.id}"
    }
    override suspend fun rescrapeLyrics(song: Song) {
        lyricActions += "rescrape:${song.id}"
        lyricStateFlow.value = lyricStateFlow.value.copy(syncMode = "line",
            lines = listOf(LyricLine("New lyrics", timeSeconds = 1.0)))
    }
    override suspend fun loadLyricTimeline(song: Song): LyricTimeline {
        lyricActions += "timing:${song.id}"
        return LyricTimeline("latest", LyricDocument(lines = lyricStateFlow.value.lines, syncMode = "line"))
    }
    override fun dismissLibraryMutationNotice() { state.value = state.value.copy(libraryMutationNotice = null) }
    override fun createPlaylist(name:String,description:String,songIds:List<String>) {
        created = Triple(name,description,songIds)
        success { it.copy(playlists = it.playlists + PlaylistSummary("created",name,"regular",description)) }
    }
    override fun toggleFavorite(song:Song) {
        favoriteId=song.id
        if (failFavoriteToggle) {
            failFavoriteToggle = false
            state.value = state.value.copy(libraryMutationNotice = ClientNotice.REQUEST_FAILED)
            return
        }
        success { it.copy(favoriteSongIds = if (song.id in it.favoriteSongIds) it.favoriteSongIds - song.id else it.favoriteSongIds + song.id) }
    }
    override fun removePlaylistSongs(songIds:List<String>) {
        removedPlaylistSongs = songIds
        success { current -> current.copy(selectedPlaylistEntries = current.selectedPlaylistEntries.filterNot { it.song.id in songIds }) }
    }
    override fun addPlaylistSongs(playlistIds:List<String>,songIds:List<String>) { added=playlistIds to songIds; success() }
    override fun deletePlaylist(playlist:PlaylistSummary) { deleted=playlist.id; success { it.copy(playlists=it.playlists.filterNot { row->row.id==playlist.id },selectedPlaylist=null,selectedPlaylistEntries=emptyList()) } }
    override fun replacePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long) {
        mixedOrder = items to expectedRevision
        success { current ->
            val library = checkNotNull(current.personalLibrary)
            val byRef = library.items.associateBy { it.ref }
            current.copy(personalLibrary = PersonalLibrary(library.revision + 1, items.map { byRef.getValue(it) }))
        }
    }
    override fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean) {
        savedLibraryChange = ref to saved
        val library = checkNotNull(state.value.personalLibrary)
        val items = if (saved) library.items + LibraryItem(ref, ref.id, null, null, null)
            else library.items.filterNot { it.ref.key == ref.key }
        success { it.copy(personalLibrary = PersonalLibrary(library.revision + 1, items)) }
    }
    override fun searchPlaylistSongs(query:String) { pickerQuery=query; pickerOwners += state.value.selectedPlaylist?.id
        state.value=state.value.copy(pickerQuery=query,pickerSongs=if(state.value.selectedPlaylist!=null) songs.filter { it.canPlay } else emptyList()) }
    override fun playHistorySong(song:Song) { historyPlayed=song.id }
    override fun playSingleAsNext(song:Song, fromSearch: Boolean) { insertedNext = song }
    override fun playNext(song: Song) {
        playNextSong = song
        val playback = state.value.playback
        val insertAt = (playback.currentIndex + 1).coerceIn(0, playback.queue.size)
        val updatedQueue = playback.queue.toMutableList().apply { add(insertAt, song) }
        state.value = state.value.copy(playback = playback.copy(queue = updatedQueue))
    }
    override fun playSongs(songs:List<Song>, startIndex:Int, shuffle:Boolean) { playedList = songs to startIndex }
    override fun openRecentSearch(entry:SearchEntity) { openedRecentSearch = entry }
    override fun removeVisitedArtist(artistKey:String) { removedArtistKey = artistKey }
    override fun playPlayedCollection(collection:PlayedCollection) { playedCollection = collection }
    override fun removePlayedCollection(collectionKey:String) { removedCollectionKey = collectionKey }
    override fun restoreQueueSnapshot(snapshotId:String) { restoredSnapshotId = snapshotId }
    override fun removeQueueSnapshot(snapshotId:String) { removedSnapshotId = snapshotId }
    override fun refreshArtists(query:String) { artistQuery=query }
    override fun searchAlbums(query:String) { albumQuery=query }
    override fun enqueue(songs:List<Song>) { enqueued=songs.map { it.id } }
    override fun removeHistory(songId:String) { removedHistory=songId; success { it.copy(playHistory=it.playHistory.filterNot { row->row.id==songId }) } }
    var acceptHistoryBatch = true
    var holdHistoryBatch = false
    override fun removeHistorySongs(songIds: List<String>): Boolean {
        if (!acceptHistoryBatch) return false
        removedHistoryBatch = songIds
        if (holdHistoryBatch) state.value = state.value.copy(libraryMutationBusy = true) else {
            val drop = songIds.toSet()
            success { it.copy(playHistory = it.playHistory.filterNot { row -> row.id in drop }) }
        }
        return true
    }
    override fun clearVisitedArtists() { clearedVisitedArtistsCount++; state.value=state.value.copy(visitedArtists=emptyList()) }
    override fun clearPlayedCollections() { clearedPlayedCollectionsCount++; state.value=state.value.copy(playedCollections=emptyList()) }
    override fun clearQueueSnapshots() { clearedQueueSnapshotsCount++; state.value=state.value.copy(queueSnapshots=emptyList()) }
    override fun dismissPlaybackFeedback(eventId:Long) {
        if (state.value.playbackFeedback?.id == eventId) state.value=state.value.copy(playbackFeedback=null)
    }
    override fun clearQueue() { queueClears++; state.value=state.value.copy(playback=PlaybackSnapshot()) }
    override fun navigate(destination:MainDestination) { state.value=state.value.copy(destination=destination) }
    override fun search(query: String) {
        this.query = query
        state.value = state.value.copy(query = query)
        refreshArtists(query)
        searchAlbums(query)
    }
    var availableArtistPhotos: Map<String, ArtistPhoto> = emptyMap()
    var availablePhotoWorkspaces: Map<String, ArtistPhotoWorkspace> = emptyMap()
    var availableArtistGroups = ArtistGroupList(0, emptyList())
    var availableGroupCandidates = ArtistGroupCandidates(0, emptyList())
    var lastGroupCreation: Triple<Long, List<String>, String?>? = null
    var lastGroupMemberAdd: Triple<String, String, Long>? = null
    var lastGroupMemberRemove: Triple<String, String, Long>? = null
    override suspend fun loadArtistGroups(): ArtistGroupList = availableArtistGroups
    override suspend fun loadArtistGroupCandidates(query: String): ArtistGroupCandidates = availableGroupCandidates
    override suspend fun loadArtistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace =
        availablePhotoWorkspaces[artistId] ?: ArtistPhotoWorkspace(0L, managed = true)
    override suspend fun loadArtistPhotoCandidates(artistId: String, query: String?): List<ArtistPhotoCandidate> = emptyList()
    override suspend fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult =
        ArtistPhotoAutomaticResult(expectedRevision, true, null, null, "no_match")
    override suspend fun selectArtistPhoto(
        artistId: String,
        candidate: ArtistPhotoCandidate,
        expectedRevision: Long,
    ): ArtistPhotoWorkspace =
        availablePhotoWorkspaces[artistId] ?: ArtistPhotoWorkspace(expectedRevision, true)
    override suspend fun createArtistGroup(
        expectedRevision: Long,
        memberIds: List<String>,
        name: String?,
        aliases: List<String>,
    ): ArtistGroupMutation {
        lastGroupCreation = Triple(expectedRevision, memberIds, name)
        val group = ArtistGroup(
            id = "art_grp_created",
            name = name ?: availableGroupCandidates.candidates.firstOrNull { it.id == memberIds.firstOrNull() }?.name ?: "Merged",
            aliases = aliases,
            sources = memberIds.mapNotNull { id -> availableGroupCandidates.candidates.firstOrNull { it.id == id }?.source }.distinct(),
            members = memberIds.mapIndexed { index, id ->
                ArtistGroupMember(id = id, source = availableGroupCandidates.candidates.firstOrNull { it.id == id }?.source,
                    name = availableGroupCandidates.candidates.firstOrNull { it.id == id }?.name ?: id, position = index)
            },
        )
        availableArtistGroups = ArtistGroupList(expectedRevision + 1L, availableArtistGroups.groups + group)
        state.value = state.value.copy(artistGroup = group, artistGroups = availableArtistGroups.groups,
            selectedArtist = state.value.selectedArtist?.copy(canonicalArtistId = group.id, merged = true))
        return ArtistGroupMutation(expectedRevision + 1L, group)
    }
    override suspend fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        lastGroupMemberAdd = Triple(groupId, artistId, expectedRevision)
        val group = availableArtistGroups.groups.first { it.id == groupId }
        val updated = group.copy(members = group.members + ArtistGroupMember(id = artistId, position = group.members.size))
        availableArtistGroups = ArtistGroupList(expectedRevision + 1L, availableArtistGroups.groups.map { if (it.id == groupId) updated else it })
        state.value = state.value.copy(artistGroup = updated, artistGroups = availableArtistGroups.groups)
        return ArtistGroupMutation(expectedRevision + 1L, updated)
    }
    override suspend fun removeArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        lastGroupMemberRemove = Triple(groupId, artistId, expectedRevision)
        val group = availableArtistGroups.groups.first { it.id == groupId }
        val remaining = group.members.filterNot { it.id == artistId }
        val updated = if (remaining.isEmpty()) null else group.copy(members = remaining)
        availableArtistGroups = ArtistGroupList(expectedRevision + 1L,
            availableArtistGroups.groups.mapNotNull { if (it.id == groupId) updated else it })
        state.value = state.value.copy(artistGroup = updated, artistGroups = availableArtistGroups.groups)
        return ArtistGroupMutation(expectedRevision + 1L, updated, dissolved = updated == null)
    }
    override suspend fun dissolveArtistGroup(groupId: String, expectedRevision: Long) {
        availableArtistGroups = ArtistGroupList(expectedRevision + 1L, availableArtistGroups.groups.filterNot { it.id == groupId })
        state.value = state.value.copy(artistGroup = null, artistGroups = availableArtistGroups.groups)
    }
    override fun openArtist(artist:Artist) {
        val cover = availableArtistPhotos[artist.id]
        state.value=state.value.copy(
            selectedArtist = if (cover != null) artist.copy(coverUrl = cover.url, photo = cover, photoAttribution = cover.attribution) else artist,
            artistSongs = songs.filter { it.canPlay },
        )
    }
    override fun closeArtist() { state.value=state.value.copy(selectedArtist=null) }
    override fun openPlaylist(playlist:PlaylistSummary) { state.value=state.value.copy(selectedPlaylist=playlist,selectedPlaylistEntries=songs.map { PlaylistSong(it) },playlistSongs=songs.filter { it.canPlay }) }
    override fun closePlaylist() { state.value=state.value.copy(selectedPlaylist=null,selectedPlaylistEntries=emptyList()) }
    override fun openAlbum(album:Album) { state.value=state.value.copy(selectedAlbum=album,albumSongs=songs.filter { it.canPlay }) }
    override fun closeAlbum() { state.value=state.value.copy(selectedAlbum=null) }
    override fun loadMoreAlbums() {}
    override fun login(instanceUrl:String,username:String,password:String) {}; override fun changePassword(currentPassword:String,newPassword:String) {}; override fun logout() {}
    override fun selectTab(tab:LibraryTab) { state.value=state.value.copy(tab=tab) }
    var homeRefreshCalls = 0
    override fun refreshHome() { homeRefreshCalls++ }
    override fun refresh() {}; override fun loadMore() {}; override fun playSong(song:Song) {}; override fun togglePlay() {}; override fun next() {}; override fun previous() {}
    override fun seekTo(positionMs:Long) {}; override fun toggleShuffle() {}; override fun cycleRepeat() {}; override fun selectQueueItem(index:Int) {}; override fun retryPlayback() {}
}
