package com.arcinks.flaretune

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import coil.ImageLoader
import coil.decode.DataSource
import coil.intercept.Interceptor
import coil.request.ImageResult
import coil.request.SuccessResult
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.ui.*
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchCUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val songs = listOf(
        Song("s1", "Zebra Rain", "Bob", "Blue Hour", 120.0, "https://fixture.invalid/1.mp3", "https://fixture.invalid/art/0", language = "zh"),
        Song("s2", "Apple Glow", "Alice", "Blue Hour", 300.0, "https://fixture.invalid/2.mp3", "https://fixture.invalid/art/1", language = "en"),
        Song("s3", "Mango Mist", "Charlie", "Blue Hour", 200.0, "https://fixture.invalid/3.mp3", "https://fixture.invalid/art/2", language = ""),
        Song("s4", "Offline Track", "Bob", "Blue Hour", 150.0, "", language = "zh"),
    )
    private val greyYtSong = Song(
        id = "trk_youtube_abc123",
        title = "Grey YT",
        artist = "Channel",
        audioUrl = "https://fixture.invalid/yt.mp3",
        source = "youtube",
        availability = TrackAvailability(AvailabilityStatus.SOURCE_DISABLED, "SOURCE_DISABLED"),
    )
    private val favPlaylist = PlaylistSummary("fav-1", "Favorites", "favorite", songCount = 1, revision = 1, createdAt = 100, updatedAt = 100)
    private val commute = PlaylistSummary("p-commute", "Commute", "regular", "Daily mix", songCount = 4, revision = 5, customCoverUrl = "https://fixture.invalid/art/custom.webp", createdAt = 200, updatedAt = 400)
    private val alpha = PlaylistSummary("p-alpha", "Alpha", "regular", "Chill", songCount = 2, revision = 2, createdAt = 300, updatedAt = 200)
    private val artist = Artist("The Slow Hours", songCount = 4, albumCount = 2, coverUrl = "https://fixture.invalid/art/0")
    private val album = Album("alb-1", "Blue Hour", "The Slow Hours", "https://fixture.invalid/art/0", 3)

    private lateinit var actions: BatchCTestActions

    private fun baseState(destination: MainDestination = MainDestination.LIBRARY) = ClientUiState(
        screen = ClientScreen.LIBRARY,
        instanceUrl = "https://music.example",
        username = "listener",
        accountName = "Listener",
        destination = destination,
        songs = songs.filter { it.canPlay },
        homeLibrarySongs = listOf(songs[2], songs[0], songs[1]),
        albums = listOf(album),
        searchAlbums = listOf(album),
        artists = listOf(artist),
        playlists = listOf(favPlaylist, commute, alpha),
        personalLibrary = PersonalLibrary(
            1,
            listOf(favPlaylist, commute, alpha).map {
                LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, it.id), it.name, null, null, 0L)
            },
        ),
        favoriteSongIds = setOf("s1"),
        favoriteSongs = listOf(songs[0]),
        playback = PlaybackSnapshot(songs[0], listOf(songs[0], songs[1]), 0, true, positionMs = 20_000, durationMs = 120_000),
    )

    private fun render(initial: ClientUiState = baseState(), fontScale: Float? = null) {
        actions = BatchCTestActions(mutableStateOf(initial), songs)
        val resources = rule.activity.resources
        val loader = ImageLoader.Builder(rule.activity).components {
            add(object : Interceptor {
                override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
                    val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
                    return SuccessResult(android.graphics.drawable.BitmapDrawable(resources, bitmap), chain.request, DataSource.MEMORY)
                }
            })
        }.build()
        rule.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale ?: density.fontScale)) {
                FlareTuneTheme { ClientApp(actions.state.value, actions, loader) }
            }
        }
    }

    @Test fun homeLibraryUsesIndependentHomeMixAndPreservesNextVsPlayAll() {
        val homeOnlySong = Song("home-untagged", "Untagged Latest", "Indie", "Single", 190.0, "https://fixture.invalid/u.mp3")
        render(
            baseState(MainDestination.HOME).copy(
                homeLibrarySongs = listOf(homeOnlySong, songs[0]),
                songs = listOf(songs[1]),
            ),
        )
        rule.onNodeWithTag("home_feed").performScrollToNode(hasTestTag("home_library_play_all"))
        rule.onNodeWithTag("home_song_home-untagged").performClick()
        rule.runOnIdle {
            assertEquals("home-untagged", actions.insertedNext?.id)
            assertNull(actions.playedList)
        }
        rule.onNodeWithTag("home_library_play_all").performClick()
        rule.runOnIdle {
            assertEquals(listOf("home-untagged", "s1"), actions.playedList?.first?.map { it.id })
            assertEquals(0, actions.playedList?.second)
        }
    }

    @Test fun libraryHeaderOmitsSortDropdownAndQuickShelfSortRespectsDraftAndPersistence() {
        render(baseState(MainDestination.LIBRARY))
        rule.onNodeWithTag("library_sort_button").assertDoesNotExist()
        rule.onNodeWithTag("library_filter_all").assertIsDisplayed()

        rule.onNodeWithTag("edit_shelf").performClick()
        rule.onNodeWithTag("shelf_order_save").assertIsNotEnabled()
        rule.onNodeWithTag("shelf_quick_sort_button").performClick()
        rule.onNodeWithTag("shelf_quick_name").assertIsDisplayed()
        rule.onNodeWithTag("shelf_quick_name_desc").assertIsDisplayed()
        rule.onNodeWithTag("shelf_quick_recent").assertIsDisplayed()
        rule.onNodeWithTag("shelf_quick_oldest").assertIsDisplayed()
        rule.onNodeWithTag("shelf_quick_type").assertIsDisplayed()
        rule.onNodeWithTag("shelf_quick_name").performClick()
        rule.runOnIdle { assertNull(actions.shelfSaved) }
        rule.onNodeWithTag("shelf_order_save").assertIsEnabled().performClick()
        rule.runOnIdle { assertEquals(listOf("p-alpha", "p-commute", "fav-1"), actions.shelfSaved) }
    }

    @Test fun playlistSongSortPlaysAndEnqueuesCurrentViewWithoutEditingMembership() {
        val entries = listOf(
            PlaylistSong(songs[0], 0), // Zebra, Bob, 120s
            PlaylistSong(songs[1], 1), // Apple, Alice, 300s
            PlaylistSong(songs[2], 2), // Mango, Charlie, 200s
        )
        render(
            baseState(MainDestination.LIBRARY).copy(
                selectedPlaylist = commute,
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song },
            ),
        )
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_sort_button").assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("playlist_sort_option_TITLE").performClick()
        rule.onNodeWithTag("playlist_play").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(PlaylistSongSortMode.TITLE, actions.state.value.playlistSongSort)
            assertEquals(listOf("s2", "s3", "s1"), actions.playedList?.first?.map { it.id })
        }

        rule.onNodeWithTag("playlist_shuffle").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(commute.id to true, actions.playedPlaylist) }
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_enqueue").performScrollTo().performClick()
        rule.runOnIdle {
            assertNull(actions.enqueuedPlaylistId)
            assertEquals(listOf("s2", "s3", "s1"), actions.enqueued)
            assertEquals(entries, actions.state.value.selectedPlaylistEntries)
        }
        // Quick actions in the menu opened from the detail page follow the current view,
        // never the complete playlist order on disk.
        rule.runOnIdle { actions.playedList = null; actions.playedPlaylist = null; actions.viewShuffle = null }
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_play").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("s2", "s3", "s1"), actions.playedList?.first?.map { it.id })
            assertNull(actions.playedPlaylist)
        }
        rule.runOnIdle { actions.playedList = null; actions.viewShuffle = null }
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_shuffle").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("s2", "s3", "s1"), actions.playedList?.first?.map { it.id })
            assertEquals(true, actions.viewShuffle)
            assertNull(actions.playedPlaylist)
        }
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_order").assertDoesNotExist()
    }

    @Test fun mixedPlaylistCombinesLocalSearchSourceAndViewSortForPlaybackShuffleAndBatchRemoval() {
        val entries = songs.mapIndexed { i, song -> PlaylistSong(song.copy(source = if (i == 1) "local" else "youtube"), i) }
        render(
            baseState(MainDestination.LIBRARY).copy(
                selectedPlaylist = commute,
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song }.filter { it.canPlay },
                playlistSongSort = PlaylistSongSortMode.TITLE,
            ),
        )
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_filter_button").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_source_youtube").performScrollTo().assertHeightIsAtLeast(48.dp).performClick()
        rule.onNodeWithTag("playlist_search_toggle").performClick()
        rule.onNodeWithTag("playlist_search").performTextReplacement("BLUE")
        rule.onNodeWithTag("playlist_song_s2").assertDoesNotExist()
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_play").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("s3", "s1"), actions.playedList?.first?.map { it.id })
            assertNull(actions.playedPlaylist)
        }
        rule.runOnIdle { actions.playedList = null }
        rule.onNodeWithTag("playlist_play").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(listOf("s3", "s1"), actions.playedList?.first?.map { it.id })
            assertNull(actions.playedPlaylist)
        }
        rule.onNodeWithTag("playlist_shuffle").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals(setOf("s3", "s1"), actions.playedList?.first?.map { it.id }?.toSet())
            assertEquals(true, actions.viewShuffle)
        }
        rule.runOnIdle { actions.playedList = null }
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_s1"))
        rule.onNodeWithTag("playlist_song_s1").performScrollTo().assertIsDisplayed().performSemanticsAction(SemanticsActions.OnClick)
        rule.runOnIdle {
            assertEquals(listOf("s3", "s1"), actions.playedList?.first?.map { it.id })
            assertEquals(1, actions.playedList?.second)
        }
        rule.onNodeWithTag("playlist_search").performTextReplacement("Bob")
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_remove").performClick()
        rule.onNodeWithTag("listening_confirm").performClick()
        rule.runOnIdle {
            assertEquals(setOf("s1", "s4"), actions.removedPlaylistSongs?.toSet())
            assertEquals(listOf("s2", "s3"), actions.state.value.selectedPlaylistEntries.map { it.song.id })
        }
    }

    @Test fun playlistMultiSelectLongPressBackHandlerAndRealFeedbackRules() {
        val entries = songs.mapIndexed { i, s -> PlaylistSong(s, i) }
        render(
            baseState(MainDestination.LIBRARY).copy(
                selectedPlaylist = commute,
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song }.filter { it.canPlay },
            ),
        )
        // Long press song row enters multi-select with s2 selected and replaces bottom navigation in-place.
        rule.onNodeWithTag("nav_library").assertIsDisplayed()
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_s2"))
        rule.onNodeWithTag("playlist_song_s2").performTouchInput { longClick() }
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_play").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_playlist").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_remove").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertDoesNotExist()
        rule.onNodeWithTag("nav_discover").assertDoesNotExist()
        rule.onNodeWithTag("nav_search").assertDoesNotExist()
        rule.onNodeWithTag("nav_library").assertDoesNotExist()
        rule.onNodeWithTag("playlist_multiselect").assertDoesNotExist()

        // System back exits multi-select WITHOUT closing the playlist detail, and restores bottom navigation.
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("batch_song_action_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_library").assertIsDisplayed()
        rule.runOnIdle { assertEquals("p-commute", actions.state.value.selectedPlaylist?.id) }

        // Enter via the detail menu and keep the selection if batch removal fails.
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_multiselect_select_all").performClick()
        actions.failNextRemoveBatch = true
        rule.onNodeWithTag("batch_action_remove").performClick()
        rule.onNodeWithTag("listening_confirm").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()

        rule.onNodeWithTag("listening_confirm").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3", "s4"), actions.removedPlaylistSongs) }
        rule.onNodeWithTag("playlist_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_library").assertIsDisplayed()

        // Restore entries and verify unplayable track s4:
        // short-click disabled normally, long-press enters multi-select, play/enqueue reports unavailable,
        // add-to-playlist includes Favorites and cancels cleanly without exiting multi-select.
        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song }.filter { it.canPlay },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_s4"))
        rule.onNodeWithTag("playlist_detail_tracks").performTouchInput {
            swipeUp(startY = centerY, endY = top)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_song_s4").assertIsNotEnabled()
        rule.onNodeWithTag("playlist_song_s4").performTouchInput { longClick() }
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()

        rule.onNodeWithTag("batch_action_play").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("action_feedback_toast").assertIsDisplayed()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()

        rule.onNodeWithTag("batch_action_playlist").performClick()
        rule.onNodeWithTag("playlist_target_sheet").assertIsDisplayed()
        rule.onNodeWithTag("playlist_target_fav-1").assertIsDisplayed()
        rule.onNodeWithTag("playlist_target_cancel").performClick()
        rule.onNodeWithTag("playlist_target_sheet").assertDoesNotExist()
        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(libraryMutationVersion = actions.state.value.libraryMutationVersion + 1)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()

        // Selecting Favorites target + submitting adds track and exits multi-select.
        rule.onNodeWithTag("batch_action_playlist").performClick()
        rule.onNodeWithTag("playlist_target_fav-1").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_target_submit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("fav-1") to listOf("s4"), actions.addedToPlaylists) }
        rule.onNodeWithTag("playlist_multiselect_bar").assertDoesNotExist()

        // Favorite playlist shows 4 actions with Unfavorite in the remove slot and confirms before removing.
        rule.runOnIdle {
            actions.removedPlaylistSongs = null
            actions.state.value = actions.state.value.copy(selectedPlaylist = favPlaylist)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_more_${favPlaylist.id}").performClick()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.onNodeWithTag("batch_action_play").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_playlist").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_remove").assertIsDisplayed()
        rule.onNodeWithTag("playlist_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_remove").performClick()
        rule.onNodeWithTag("listening_confirm").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3", "s4"), actions.removedPlaylistSongs) }
        rule.onNodeWithTag("playlist_multiselect_bar").assertDoesNotExist()
    }

    @Test fun batchFavoriteFailureShowsErrorAndKeepsSelectionAcrossSearchAllSongsAndAlbum() {
        // 1. Search overview: 3 dock buttons (Play, Enqueue, To playlist), no Remove, Play dispatches playSongs.
        render(baseState(MainDestination.SEARCH).copy(query = "hour"))
        rule.onNodeWithTag("catalog_list").performScrollToNode(hasTestTag("search_overview_multiselect"))
        rule.onNodeWithTag("search_overview_multiselect").performClick()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_play").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_playlist").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_remove").assertDoesNotExist()
        rule.onNodeWithTag("nav_search").assertDoesNotExist()
        rule.onNodeWithTag("search_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_play").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3") to 0, actions.playedList?.let { it.first.map { s -> s.id } to it.second }) }
        rule.onNodeWithTag("search_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_search").assertIsDisplayed()

        // 2. Discover -> All Songs: 3 dock buttons, Enqueue appends to queue and restores nav.
        rule.onNodeWithTag("nav_discover").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("discover_feed").performScrollToNode(hasTestTag("discover_all_songs"))
        rule.onNodeWithTag("discover_all_songs").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_multiselect").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("batch_action_remove").assertDoesNotExist()
        rule.onNodeWithTag("all_songs_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_enqueue").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3"), actions.enqueued) }
        rule.onNodeWithTag("all_songs_multiselect_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_discover").assertIsDisplayed()

        // 3. Album detail: Add-to-playlist failure keeps multi-select active; back exits multi-select first.
        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(
                selectedAlbum = album,
                albumSongs = songs.filter { it.canPlay },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("album_more_alb-1").performClick()
        rule.onNodeWithTag("album_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("album_multiselect").performClick()
        rule.onNodeWithTag("batch_action_remove").assertDoesNotExist()
        rule.onNodeWithTag("album_multiselect_select_all").performClick()
        actions.failNextPlaylistAdd = true
        rule.onNodeWithTag("batch_action_playlist").performClick()
        rule.onNodeWithTag("playlist_target_fav-1").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_target_submit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_target_sheet").assertIsDisplayed()
        rule.onNodeWithTag("playlist_target_cancel").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("album_multiselect_bar").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("album_multiselect_bar").assertDoesNotExist()
        rule.runOnIdle { assertEquals("alb-1", actions.state.value.selectedAlbum?.id) }
    }

    @Test fun searchAllSongsAndAlbumMultiSelectWithQuickActionsAndBackPriority() {
        // 1. Search overview & songs subview multi-select
        render(baseState(MainDestination.SEARCH).copy(query = "hour"))
        rule.onNodeWithTag("catalog_list").performScrollToNode(hasTestTag("search_overview_multiselect"))
        rule.onNodeWithTag("search_overview_multiselect").performClick()
        rule.onNodeWithTag("search_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("search_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_enqueue").performClick()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3"), actions.enqueued) }
        rule.onNodeWithTag("search_multiselect_bar").assertDoesNotExist()

        // 2. Discover -> All Songs multi-select
        rule.onNodeWithTag("nav_discover").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("discover_feed").performScrollToNode(hasTestTag("discover_all_songs"))
        rule.onNodeWithTag("discover_all_songs").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_multiselect").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_multiselect_select_all").performClick()
        rule.onNodeWithTag("batch_action_play").performClick()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3"), actions.playedList?.first?.map { it.id }) }
        rule.onNodeWithTag("all_songs_multiselect_bar").assertDoesNotExist()

        // 3. Album detail quick actions + multi-select + back priority
        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(
                selectedAlbum = album,
                albumSongs = songs.filter { it.canPlay },
            )
        }
        rule.waitForIdle()
        rule.onNodeWithTag("album_shuffle").performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3"), actions.playedList?.first?.map { it.id }) }
        rule.onNodeWithTag("album_more_alb-1").performClick()
        rule.onNodeWithTag("album_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("album_enqueue").assertExists()
        rule.onNodeWithTag("album_add_to_playlist").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("album_multiselect").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("album_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.runOnIdle { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        rule.onNodeWithTag("album_multiselect_bar").assertDoesNotExist()
        rule.runOnIdle { assertEquals("alb-1", actions.state.value.selectedAlbum?.id) }
    }

    @Test fun playlistActionsSheetUpgradeAndArtistCountsHiddenAcrossCardsAndDetailPage() {
        render(baseState(MainDestination.LIBRARY))
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_play").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_shuffle").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_add").assertExists()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().assertExists()
        rule.onNodeWithTag("playlist_menu_order").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_edit").performScrollTo().assertExists()
        rule.onNodeWithTag("playlist_menu_cover").performScrollTo().assertExists()
        rule.onNodeWithTag("playlist_menu_reset_cover").performScrollTo().assertExists()
        rule.onNodeWithTag("playlist_menu_delete").performScrollTo().assertExists()

        // Clicking Multi-select Manage switches straight into that playlist's multi-select mode.
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_actions_sheet").assertDoesNotExist()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()
        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(selectedPlaylist = null)
        }
        rule.waitForIdle()

        // Favorite playlist sheet hides destructive/edit rows.
        rule.onNodeWithTag("playlist_more_fav-1").performClick()
        rule.onNodeWithTag("playlist_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_edit").assertDoesNotExist()
        rule.onNodeWithTag("playlist_menu_delete").assertDoesNotExist()
        rule.onNodeWithTag("playlist_actions_close").performClick()
        rule.waitForIdle()

        // #8: Artist cards on Discover + Artist detail page never display song/album counts.
        rule.onNodeWithTag("nav_discover").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("4", substring = true).assertCountEquals(0)
        rule.onNodeWithTag("browse_artist_The Slow Hours").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_play").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("artist_shuffle").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("artist_more").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("artist_add_to_playlist").assertDoesNotExist()
        rule.onNodeWithTag("artist_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("artist_add_to_playlist").assertHeightIsAtLeast(48.dp)
        rule.onNodeWithTag("artist_actions_close").performClick()
        rule.waitForIdle()
        rule.onAllNodesWithText("4 songs", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onAllNodesWithText("2 albums", substring = true, ignoreCase = true).assertCountEquals(0)
        rule.onAllNodesWithText("4 首歌曲", substring = true).assertCountEquals(0)
        rule.onAllNodesWithText("2 张专辑", substring = true).assertCountEquals(0)
    }

    @Test fun playlistCoverPickerRestoresItsTargetAndDiscardsOtherAccountsAndCancelledResults() {
        val state = mutableStateOf(baseState().copy(navigationIdentity = "owner-a"))
        actions = BatchCTestActions(state, songs)
        val owner = CoverPickerRegistryOwner()
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                FlareTuneTheme { ClientApp(state.value, actions) }
            }
        }
        val chosen = "content://picker.fixture/chosen-cover"
        openPlaylistCoverPicker()
        restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle { owner.respond(chosen) }
        rule.runOnIdle { assertEquals(listOf(commute.id to chosen), actions.chosenCovers) }

        openPlaylistCoverPicker()
        rule.runOnIdle { state.value = state.value.copy(navigationIdentity = "owner-b") }
        rule.waitForIdle()
        rule.runOnIdle { state.value = state.value.copy(navigationIdentity = "owner-a") }
        rule.runOnIdle { owner.respond("content://picker.fixture/old-cover") }
        rule.runOnIdle { assertEquals(listOf(commute.id to chosen), actions.chosenCovers) }

        openPlaylistCoverPicker()
        val signedIn = state.value
        rule.runOnIdle { state.value = ClientUiState(screen = ClientScreen.CONNECT) }
        rule.waitForIdle()
        rule.runOnIdle { state.value = signedIn }
        rule.runOnIdle { owner.respond("content://picker.fixture/signed-out-cover") }
        rule.runOnIdle { assertEquals(listOf(commute.id to chosen), actions.chosenCovers) }

        openPlaylistCoverPicker()
        rule.runOnIdle { owner.respond(null) }
        rule.runOnIdle { assertEquals(listOf(commute.id to chosen), actions.chosenCovers) }
        openPlaylistCoverPicker()
        val replacement = "content://picker.fixture/replacement-cover"
        rule.runOnIdle { owner.respond(replacement) }
        rule.runOnIdle { assertEquals(listOf(commute.id to chosen, commute.id to replacement), actions.chosenCovers) }
    }

    @Test fun restoredCoverWaitsForTheAccountAndPlaylistWhenThePhotoArrivesFirst() {
        checkCoverPickerAfterProcessRecreation(resultBeforeAccount = true)
    }

    @Test fun deliveredCoverSurvivesAnotherRecreationBeforeTheAccountAndPlaylistAreReady() {
        checkCoverPickerAfterProcessRecreation(resultBeforeAccount = true, recreateAfterResult = true)
    }

    @Test fun losingTheProcessAfterDeliveryStillLetsTheAccountSelectANewCover() {
        val signedIn = baseState().copy(navigationIdentity = "owner-a")
        val state = mutableStateOf(signedIn)
        val owner = CoverPickerRegistryOwner()
        val originalScope = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        val newScope = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }
        var processScope: ViewModelStoreOwner = originalScope
        actions = BatchCTestActions(state, songs)
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            val scope = remember { processScope }
            CompositionLocalProvider(
                LocalViewModelStoreOwner provides scope,
                LocalActivityResultRegistryOwner provides owner,
            ) { FlareTuneTheme { ClientApp(state.value, actions) } }
        }
        openPlaylistCoverPicker()
        rule.runOnIdle { state.value = signedIn.copy(libraryMutationBusy = true) }
        rule.runOnIdle { owner.respond("content://picker.fixture/lost-cover") }
        rule.runOnIdle {
            assertTrue(actions.chosenCovers.isEmpty())
            originalScope.viewModelStore.clear()
            processScope = newScope
        }
        restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle { state.value = signedIn }
        rule.runOnIdle { assertTrue(actions.chosenCovers.isEmpty()) }
        openPlaylistCoverPicker()
        val replacement = "content://picker.fixture/reselected-cover"
        rule.runOnIdle { owner.respond(replacement) }
        rule.runOnIdle {
            assertEquals(listOf(commute.id to replacement), actions.chosenCovers)
            newScope.viewModelStore.clear()
        }
    }

    @Test fun restoredCoverWaitsForThePlaylistWhenTheAccountArrivesFirst() {
        checkCoverPickerAfterProcessRecreation(resultBeforeAccount = false)
    }

    @Test fun restoredCoverIsDiscardedWhenAnotherAccountOwnsTheSamePlaylistId() {
        checkCoverPickerAfterProcessRecreation(resultBeforeAccount = true, account = "owner-b")
    }

    private fun checkCoverPickerAfterProcessRecreation(
        resultBeforeAccount: Boolean,
        account: String = "owner-a",
        recreateAfterResult: Boolean = false,
    ) {
        val signedIn = baseState().copy(navigationIdentity = "owner-a")
        val state = mutableStateOf(signedIn)
        val waitingForSession = mutableStateOf(true)
        var recreateProcess = false
        val restoring = ClientUiState()
        actions = BatchCTestActions(state, songs)
        val owner = CoverPickerRegistryOwner()
        val restoration = StateRestorationTester(rule)
        restoration.setContent {
            val restarting = remember { recreateProcess }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                FlareTuneTheme {
                    ClientApp(if (restarting && waitingForSession.value) restoring else state.value, actions)
                }
            }
        }

        openPlaylistCoverPicker()
        rule.runOnIdle { recreateProcess = true }
        restoration.emulateSavedInstanceStateRestore()
        val chosen = "content://picker.fixture/restored-cover"
        if (resultBeforeAccount) rule.runOnIdle { owner.respond(chosen) }
        if (recreateAfterResult) restoration.emulateSavedInstanceStateRestore()
        rule.runOnIdle {
            assertTrue(actions.chosenCovers.isEmpty())
            state.value = signedIn.copy(
                navigationIdentity = account, selectedPlaylist = PlaylistSummary(commute.id, "", "playlist"),
                playlistLoading = true, playlists = emptyList(),
            )
            waitingForSession.value = false
        }
        if (!resultBeforeAccount) rule.runOnIdle { owner.respond(chosen) }
        rule.runOnIdle {
            assertTrue(actions.chosenCovers.isEmpty())
            state.value = signedIn.copy(navigationIdentity = account)
        }
        rule.runOnIdle {
            if (account == "owner-a") assertEquals(listOf(commute.id to chosen), actions.chosenCovers)
            else assertTrue(actions.chosenCovers.isEmpty())
            state.value = signedIn
        }
        rule.runOnIdle {
            assertEquals(if (account == "owner-a") 1 else 0, actions.chosenCovers.size)
            assertEquals(if (account == "owner-a") listOf("owner-a") else emptyList<String>(), actions.coverOwners)
        }
    }

    private fun openPlaylistCoverPicker() {
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_cover").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_actions_sheet").assertDoesNotExist()
    }

    @Test fun largeFontScale390dpMultiSelectBarAndButtonsDoNotClipOrShrinkTargets() {
        val entries = songs.mapIndexed { i, s -> PlaylistSong(s, i) }
        render(
            baseState(MainDestination.LIBRARY).copy(
                selectedPlaylist = commute,
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song }.filter { it.canPlay },
            ),
            fontScale = 2.0f,
        )
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_action_play").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_enqueue").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_playlist").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_remove").assertHeightIsAtLeast(48.dp).assertIsDisplayed()

        // Scroll to the last item under fontScale=2.0f and verify dock clearance
        // leaves the final song row completely clear of the dock mini player and multi-select bar.
        rule.onNodeWithTag("playlist_detail_tracks").performScrollToNode(hasTestTag("playlist_song_s4"))
        repeat(2) {
            rule.onNodeWithTag("playlist_detail_tracks").performTouchInput {
                swipeUp(startY = centerY, endY = top)
            }
            rule.waitForIdle()
        }
        val lastRowBounds = rule.onNodeWithTag("playlist_song_s4").fetchSemanticsNode().boundsInRoot
        val barBounds = rule.onNodeWithTag("batch_song_action_bar").fetchSemanticsNode().boundsInRoot
        assertTrue(
            "Expected last song row bottom (${lastRowBounds.bottom}) <= bar top (${barBounds.top})",
            lastRowBounds.bottom <= barBounds.top + 1f,
        )
    }

    @Test
    fun allSongsMenuAlignsWithPlaylistActionsForSortFilterQuickActionsAndMultiSelect() {
        render(
            baseState(MainDestination.DISCOVER).copy(
                musicSources = listOf(
                    MusicSource("local", "Local"),
                    MusicSource("youtube", "YouTube", isExternal = true),
                ),
            ),
        )
        rule.onNodeWithTag("discover_feed").performScrollToNode(hasTestTag("discover_all_songs"))
        rule.onNodeWithTag("discover_all_songs").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_more").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_multiselect").assertDoesNotExist()
        rule.onNodeWithTag("all_songs_play_all").assertDoesNotExist()
        rule.onNodeWithTag("song_sort_desc").assertDoesNotExist()
        rule.onNodeWithTag("song_sort_asc").assertDoesNotExist()

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_actions_sheet").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_play").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_shuffle").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_sort").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_filter").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_enqueue").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_multiselect").assertIsDisplayed()

        rule.onNodeWithTag("all_songs_menu_play").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(listOf("s1", "s2", "s3"), actions.playedList?.first?.map { it.id })
            assertEquals(0, actions.playedList?.second)
            assertEquals(false, actions.playShuffle)
        }
        rule.onNodeWithTag("all_songs_actions_sheet").assertDoesNotExist()

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_shuffle").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(true, actions.playShuffle) }

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_sort").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_sort_option_desc").assertIsSelected()
        rule.onNodeWithTag("all_songs_submenu_back").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_play").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_menu_sort").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_sort_option_asc").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("asc", actions.state.value.songSort) }
        rule.onNodeWithTag("all_songs_actions_sheet").assertDoesNotExist()

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_filter").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_source_all").assertIsSelected()
        rule.onNodeWithTag("all_songs_source_youtube").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("youtube", actions.state.value.discoverSourceFilter) }
        rule.onNodeWithTag("all_songs_actions_sheet").assertDoesNotExist()

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_enqueue").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("s1", "s2", "s3"), actions.enqueued) }
        rule.onNodeWithTag("all_songs_actions_sheet").assertDoesNotExist()

        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_multiselect").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_multiselect_bar").assertIsDisplayed()
    }

    @Test
    fun allSongsFilterOffersDisabledSourcePresentInCatalog() {
        render(
            baseState(MainDestination.DISCOVER).copy(
                musicSources = listOf(
                    MusicSource("local", "Local"),
                    MusicSource("kugou", "酷狗音乐", isExternal = true),
                ),
                songs = listOf(songs[0], greyYtSong),
            ),
        )
        rule.onNodeWithTag("discover_feed").performScrollToNode(hasTestTag("discover_all_songs"))
        rule.onNodeWithTag("discover_all_songs").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_filter").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_source_local").assertExists()
        rule.onNodeWithTag("all_songs_source_kugou").assertExists()
        rule.onNodeWithTag("all_songs_source_youtube").assertExists()
        rule.onNodeWithTag("all_songs_source_youtube").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("youtube", actions.state.value.discoverSourceFilter) }

        // Even with an empty filtered page, the selected disabled source stays listed and selectable.
        rule.runOnIdle { actions.state.value = actions.state.value.copy(songs = emptyList()) }
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_more").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_menu_filter").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_source_youtube").assertIsSelected()
        rule.onNodeWithTag("all_songs_source_all").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("", actions.state.value.discoverSourceFilter) }
    }

    @Test
    fun discoverSourceFilterOffersDisabledSourceVisibleInCatalog() {
        render(
            baseState(MainDestination.DISCOVER).copy(
                musicSources = listOf(
                    MusicSource("local", "Local"),
                    MusicSource("kugou", "酷狗音乐", isExternal = true),
                ),
                songs = listOf(songs[0], greyYtSong),
            ),
        )
        rule.onNodeWithTag("discover_source_filter").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("discover_source_filter_kugou").assertExists()
        rule.onNodeWithTag("discover_source_filter_youtube").assertExists()
    }

    @Test
    fun searchSourceFilterOffersDisabledSourcePresentInResults() {
        render(
            baseState(MainDestination.SEARCH).copy(
                query = "grey",
                musicSources = listOf(
                    MusicSource("local", "Local"),
                    MusicSource("kugou", "酷狗音乐", isExternal = true),
                ),
                songs = listOf(greyYtSong),
            ),
        )
        rule.onNodeWithTag("search_source_filter").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("search_source_filter_youtube").assertExists()
        rule.onNodeWithTag("search_source_filter_youtube").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals("youtube", actions.state.value.searchSourceFilter) }
    }

    @Test
    @Config(qualifiers = "w840dp-h1000dp-mdpi")
    fun allSongsSplitLeftPaneKeepsCoverAndCountWhileSwitchingReloads() {
        render(baseState(MainDestination.DISCOVER))
        rule.onNodeWithTag("discover_feed").performScrollToNode(hasTestTag("discover_all_songs"))
        rule.onNodeWithTag("discover_all_songs").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_split_left").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_split_cover").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_play_all").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_shuffle").assertIsDisplayed()
        val countText = rule.activity.resources.getQuantityString(com.arcinks.flaretune.R.plurals.ft_listening_tracks_count, 3, 3)
        rule.onNodeWithText(countText).assertExists()

        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(songs = emptyList(), loading = true)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_split_left").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_split_cover").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_play_all").assertIsDisplayed()
        rule.onNodeWithTag("all_songs_shuffle").assertIsDisplayed()
        rule.onNodeWithText(countText).assertExists()
        rule.onNodeWithTag("all_songs_more").assertIsDisplayed()

        rule.runOnIdle {
            actions.state.value = actions.state.value.copy(songs = listOf(songs[1], songs[0]), loading = false)
        }
        rule.waitForIdle()
        rule.onNodeWithTag("all_songs_split_cover").assertIsDisplayed()
        val updatedCount = rule.activity.resources.getQuantityString(com.arcinks.flaretune.R.plurals.ft_listening_tracks_count, 2, 2)
        rule.onNodeWithText(updatedCount).assertExists()
    }

    @Test
    @Config(qualifiers = "w840dp-h1000dp-mdpi")
    fun tabletWideLayoutRendersSplitPaneAndReplacesLeftNavIslandWhileKeepingMiniPlayer() {
        val entries = songs.mapIndexed { i, s -> PlaylistSong(s, i) }
        render(
            baseState(MainDestination.LIBRARY).copy(
                selectedPlaylist = commute,
                selectedPlaylistEntries = entries,
                playlistSongs = entries.map { it.song }.filter { it.canPlay },
            ),
        )
        rule.onNodeWithTag("detail_split_left").assertIsDisplayed()
        val leftBounds = rule.onNodeWithTag("detail_split_left").getUnclippedBoundsInRoot()
        val listBounds = rule.onNodeWithTag("playlist_detail_tracks").getUnclippedBoundsInRoot()
        val listWidth = listBounds.right - listBounds.left
        assertTrue("Expected track list right of split left pane", listBounds.left >= leftBounds.right - 1.dp)
        assertTrue("Expected track list bounded <= 722.dp (was $listWidth)", listWidth <= 722.dp)

        rule.onNodeWithTag("playlist_search_toggle").assertIsDisplayed()
        rule.onNodeWithTag("playlist_more_p-commute").performClick()
        rule.onNodeWithTag("playlist_sort_button").assertIsDisplayed()
        rule.onNodeWithTag("playlist_menu_multiselect").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("playlist_multiselect_bar").assertIsDisplayed()
        rule.onNodeWithTag("batch_song_action_bar").assertIsDisplayed()
        rule.onNodeWithTag("mini_player").assertIsDisplayed()
        rule.onNodeWithTag("nav_home").assertDoesNotExist()
        rule.onNodeWithTag("nav_library").assertDoesNotExist()
        rule.onNodeWithTag("batch_action_play").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_enqueue").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_playlist").assertHeightIsAtLeast(48.dp).assertIsDisplayed()
        rule.onNodeWithTag("batch_action_remove").assertHeightIsAtLeast(48.dp).assertIsDisplayed()

        val barBounds = rule.onNodeWithTag("batch_song_action_bar").getUnclippedBoundsInRoot()
        val miniBounds = rule.onNodeWithTag("mini_player").getUnclippedBoundsInRoot()
        assertTrue("Expected batch dock bar left of mini player (${barBounds.right} <= ${miniBounds.left})", barBounds.right <= miniBounds.left + 1.dp)

        rule.onNodeWithTag("playlist_multiselect_close").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("batch_song_action_bar").assertDoesNotExist()
        rule.onNodeWithTag("nav_home").assertIsDisplayed()
        rule.onNodeWithTag("nav_library").assertIsDisplayed()
    }
}

private class CoverPickerRegistryOwner : ActivityResultRegistryOwner {
    private var launchedRequestCode: Int? = null
    override val activityResultRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(
            requestCode: Int,
            contract: ActivityResultContract<I, O>,
            input: I,
            options: ActivityOptionsCompat?,
        ) {
            check(launchedRequestCode == null)
            launchedRequestCode = requestCode
        }
    }

    fun respond(uri: String?) {
        val requestCode = checkNotNull(launchedRequestCode)
        launchedRequestCode = null
        assertTrue(activityResultRegistry.dispatchResult(
            requestCode,
            if (uri == null) Activity.RESULT_CANCELED else Activity.RESULT_OK,
            uri?.let { Intent().setData(Uri.parse(it)) },
        ))
    }
}

private class BatchCTestActions(
    val state: MutableState<ClientUiState>,
    private val catalogSongs: List<Song>,
) : ClientActions {
    var insertedNext: Song? = null
    var playedList: Pair<List<Song>, Int>? = null
    var playShuffle: Boolean? = null
    var playedPlaylist: Pair<String, Boolean>? = null
    var enqueuedPlaylistId: String? = null
    var playedNextBatch: List<String>? = null
    var enqueued: List<String>? = null
    var shelfSaved: List<String>? = null
    var viewShuffle: Boolean? = null
    var batchFavorited: List<String>? = null
    var removedPlaylistSongs: List<String>? = null
    var addedToPlaylists: Pair<List<String>, List<String>>? = null
    val chosenCovers = mutableListOf<Pair<String, String>>()
    val coverOwners = mutableListOf<String>()
    var failNextFavoriteBatch = false
    var failNextRemoveBatch = false
    var failNextPlaylistAdd = false

    private fun bumpMutation(update: (ClientUiState) -> ClientUiState = { it }) {
        state.value = update(state.value).copy(
            libraryMutationVersion = state.value.libraryMutationVersion + 1,
            libraryMutationNotice = null,
        )
    }

    override fun navigate(destination: MainDestination) { state.value = state.value.copy(destination = destination) }
    override fun selectTab(tab: LibraryTab) { state.value = state.value.copy(tab = tab) }
    override fun login(instanceUrl: String, username: String, password: String) {}
    override fun changePassword(currentPassword: String, newPassword: String) {}
    override fun logout() {}
    override fun search(query: String) { state.value = state.value.copy(query = query) }
    override fun refresh() {}
    override fun loadMore() {}
    override fun loadMoreAlbums() {}
    override fun playSong(song: Song) {}
    override fun togglePlay() {}
    override fun next() {}
    override fun previous() {}
    override fun seekTo(positionMs: Long) {}
    override fun toggleShuffle() {}
    override fun cycleRepeat() {}
    override fun selectQueueItem(index: Int) {}
    override fun retryPlayback() {}

    override fun selectPlaylistSort(mode: PlaylistSortMode) {
        state.value = state.value.copy(playlistSortMode = mode)
    }

    override fun selectPlaylistSongSort(mode: PlaylistSongSortMode) {
        state.value = state.value.copy(playlistSongSort = mode)
    }

    override fun setPlaylistCoverForOwner(playlist: PlaylistSummary, sourceUri: String, expectedOwner: String) {
        chosenCovers += playlist.id to sourceUri
        coverOwners += expectedOwner
        bumpMutation()
    }

    override fun replacePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long) {
        shelfSaved = items.map { it.id }
        bumpMutation()
    }

    override fun openPlaylist(playlist: PlaylistSummary) {
        val entries = catalogSongs.mapIndexed { idx, s -> PlaylistSong(s, idx) }
        state.value = state.value.copy(
            selectedPlaylist = playlist,
            selectedPlaylistEntries = entries,
            playlistSongs = entries.mapNotNull { it.song.takeIf { s -> s.canPlay } },
        )
    }

    override fun closePlaylist() {
        state.value = state.value.copy(selectedPlaylist = null, selectedPlaylistEntries = emptyList())
    }

    override fun openArtist(artist: Artist) {
        state.value = state.value.copy(selectedArtist = artist, artistSongs = catalogSongs.filter { it.canPlay })
    }

    override fun closeArtist() { state.value = state.value.copy(selectedArtist = null) }
    override fun openAlbum(album: Album) { state.value = state.value.copy(selectedAlbum = album, albumSongs = catalogSongs.filter { it.canPlay }) }
    override fun closeAlbum() { state.value = state.value.copy(selectedAlbum = null) }
    override fun playSingleAsNext(song: Song, fromSearch: Boolean) { insertedNext = song }
    override fun playSongs(songs: List<Song>, startIndex: Int, shuffle: Boolean) {
        playedList = songs to startIndex
        playShuffle = shuffle
    }
    override fun selectSongSort(sort: String) { state.value = state.value.copy(songSort = sort) }
    override fun selectDiscoverSourceFilter(source: String) { state.value = state.value.copy(discoverSourceFilter = source) }
    override fun selectSearchSourceFilter(source: String) { state.value = state.value.copy(searchSourceFilter = source) }
    override fun playPlaylist(playlist: PlaylistSummary, shuffle: Boolean) { playedPlaylist = playlist.id to shuffle }
    override fun playPlaylistView(playlist: PlaylistSummary, songs: List<Song>, shuffle: Boolean) {
        viewShuffle = shuffle
        playedList = songs to 0
    }
    override fun enqueuePlaylist(playlist: PlaylistSummary) { enqueuedPlaylistId = playlist.id }
    override fun playNextSongs(songs: List<Song>) { playedNextBatch = songs.map { it.id } }
    override fun enqueue(songs: List<Song>) { enqueued = songs.map { it.id } }

    override fun addPlaylistSongs(playlistIds: List<String>, songIds: List<String>) {
        if (failNextPlaylistAdd) {
            failNextPlaylistAdd = false
            state.value = state.value.copy(libraryMutationNotice = ClientNotice.REQUEST_FAILED)
            return
        }
        addedToPlaylists = playlistIds to songIds
        bumpMutation()
    }

    override fun removePlaylistSongs(songIds: List<String>) {
        if (failNextRemoveBatch) {
            failNextRemoveBatch = false
            state.value = state.value.copy(libraryMutationNotice = ClientNotice.REQUEST_FAILED)
            return
        }
        removedPlaylistSongs = songIds
        bumpMutation { cur ->
            val drop = songIds.toSet()
            cur.copy(
                selectedPlaylistEntries = cur.selectedPlaylistEntries.filterNot { it.song.id in drop },
                favoriteSongIds = if (cur.selectedPlaylist?.kind == "favorite") cur.favoriteSongIds - drop else cur.favoriteSongIds,
            )
        }
    }

    override fun addFavorites(songs: List<Song>) {
        if (failNextFavoriteBatch) {
            failNextFavoriteBatch = false
            state.value = state.value.copy(libraryMutationNotice = ClientNotice.REQUEST_FAILED)
            return
        }
        batchFavorited = songs.map { it.id }
        bumpMutation { cur -> cur.copy(favoriteSongIds = cur.favoriteSongIds + songs.map { it.id }) }
    }

    override fun dismissLibraryMutationNotice() {
        state.value = state.value.copy(libraryMutationNotice = null)
    }
}
