package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.offline.OfflineLibraryState
import com.arcinks.flaretune.ui.*
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class QueueSavePlaylistTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private open class StubClientActions : ClientActions {
        override fun navigate(destination: MainDestination) {}
        override fun loadMoreAlbums() {}
        override fun openAlbum(album: Album) {}
        override fun closeAlbum() {}
        override fun login(instanceUrl: String, username: String, password: String) {}
        override fun changePassword(currentPassword: String, newPassword: String) {}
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

    private fun song(id: String, title: String = "Track $id") =
        Song(id, title, "Artist $id", "Album", 180.0, "https://fixture.invalid/$id.mp3")

    @Test fun extractSaveablePlaylistTrackIdsPreservesOrderDeduplicatesAndFiltersInvalidEntries() {
        val songs = listOf(
            song("t3"),
            song(""),
            song("  "),
            song("t1"),
            song("t3"),
            song("../escape"),
            song(" padded "),
            song("ctrl\u0007id"),
            song("x".repeat(257)),
            song("t2"),
            song("t1"),
        )
        assertEquals(listOf("t3", "t1", "t2"), extractSaveablePlaylistTrackIds(songs))
        assertTrue(extractSaveablePlaylistTrackIds(emptyList()).isEmpty())
        assertTrue(extractSaveablePlaylistTrackIds(listOf(song(""), song(".."))).isEmpty())

        val capped = extractSaveablePlaylistTrackIds((1..520).map { song("s-$it") })
        assertEquals(MAX_PLAYLIST_TRACK_IDS, capped.size)
        assertEquals("s-1", capped.first())
        assertEquals("s-500", capped.last())
    }

    @Test fun formatDefaultQueuePlaylistNameFormatsDateAndBoundsCodePoints() {
        val calendar = Calendar.getInstance(TimeZone.getDefault()).apply {
            set(2026, Calendar.DECEMBER, 9, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val formatted = formatDefaultQueuePlaylistName("Queue", calendar.timeInMillis, Locale.US)
        assertEquals("Queue · 2026-12-09", formatted)

        val noPrefix = formatDefaultQueuePlaylistName("   ", calendar.timeInMillis, Locale.US)
        assertEquals("2026-12-09", noPrefix)

        val longPrefix = "🎵".repeat(50)
        val bounded = formatDefaultQueuePlaylistName(longPrefix, calendar.timeInMillis, Locale.US)
        assertTrue(bounded.codePointCount(0, bounded.length) <= MAX_PLAYLIST_NAME_CODE_POINTS)
    }

    @Test fun queuePanelSaveAsPlaylistSubmitsOrderedDeduplicatedIdsAndSyncsCompletionFeedback() {
        val created = mutableListOf<Triple<String, String, List<String>>>()
        val feedbackMessages = mutableListOf<String>()
        val queueSongs = listOf(song("t2"), song("t1"), song("t2"), song("  "), song("t3"))
        var uiState by mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                offline = OfflineLibraryState(connected = true),
                playback = PlaybackSnapshot(queue = queueSongs, currentIndex = 0, current = queueSongs.first()),
            ),
        )
        val actions = object : StubClientActions() {
            override fun createPlaylist(name: String, description: String, songIds: List<String>) {
                created += Triple(name, description, songIds)
                uiState = uiState.copy(
                    playlists = uiState.playlists + PlaylistSummary("pl-new", name, "member", description, songCount = songIds.size),
                    libraryMutationVersion = uiState.libraryMutationVersion + 1,
                    libraryMutationNotice = null,
                )
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ListeningInteractionHost(
                    state = uiState,
                    actions = actions,
                    imageLoader = null,
                    onFeedback = { feedbackMessages += it },
                ) {
                    QueuePanel(
                        state = uiState.playback,
                        loader = null,
                        close = {},
                        online = uiState.offline.connected,
                        select = {},
                    )
                }
            }
        }

        rule.onNodeWithTag("queue_save_as_playlist").assertIsEnabled().performClick()
        rule.onNodeWithTag("playlist_draft_dialog").assertExists()
        rule.onNodeWithTag("playlist_draft_save").assertIsEnabled().performClick()

        rule.runOnIdle {
            assertEquals(1, created.size)
            assertTrue(created.single().first.isNotBlank())
            assertEquals(listOf("t2", "t1", "t3"), created.single().third)
            assertEquals(1, uiState.playlists.size)
            assertTrue(feedbackMessages.isNotEmpty())
        }
        rule.onNodeWithTag("playlist_draft_dialog").assertDoesNotExist()
    }

    @Test fun queuePanelSaveAsPlaylistDisablesWhenOfflineAndKeepsDialogOpenOnError() {
        var createAttempts = 0
        val queueSongs = listOf(song("t1"), song("t2"))
        var uiState by mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                offline = OfflineLibraryState(connected = false),
                playback = PlaybackSnapshot(queue = queueSongs, currentIndex = 0, current = queueSongs.first()),
            ),
        )
        val actions = object : StubClientActions() {
            override fun createPlaylist(name: String, description: String, songIds: List<String>) {
                createAttempts++
                uiState = uiState.copy(libraryMutationNotice = ClientNotice.NETWORK)
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ListeningInteractionHost(state = uiState, actions = actions, imageLoader = null) {
                    QueuePanel(
                        state = uiState.playback,
                        loader = null,
                        close = {},
                        online = uiState.offline.connected,
                        select = {},
                    )
                }
            }
        }

        rule.onNodeWithTag("queue_save_as_playlist").assertIsNotEnabled()

        rule.runOnIdle { uiState = uiState.copy(offline = OfflineLibraryState(connected = true)) }
        rule.onNodeWithTag("queue_save_as_playlist").assertIsEnabled().performClick()
        rule.onNodeWithTag("playlist_draft_dialog").assertExists()
        rule.onNodeWithTag("playlist_draft_save").performClick()

        rule.runOnIdle { assertEquals(1, createAttempts) }
        rule.onNodeWithTag("playlist_draft_dialog").assertExists()
    }

    @Test fun historyQueueSnapshotSaveAsPlaylistHonorsOnlineStateAndPreservesOrder() {
        val created = mutableListOf<Triple<String, String, List<String>>>()
        val snapshotSongs = listOf(song("h3"), song("h1"), song("h3"), song("h2"))
        val snapshot = QueueSnapshot(
            id = "snap-1",
            capturedAtMs = 1_796_817_600_000L,
            sourceLabel = "Late Night",
            sourceType = "playlist",
            songs = snapshotSongs,
            currentIndex = 0,
        )
        var uiState by mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                offline = OfflineLibraryState(connected = false),
                queueSnapshots = listOf(snapshot),
            ),
        )
        val actions = object : StubClientActions() {
            override fun createPlaylist(name: String, description: String, songIds: List<String>) {
                created += Triple(name, description, songIds)
                uiState = uiState.copy(libraryMutationVersion = uiState.libraryMutationVersion + 1)
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ListeningInteractionHost(state = uiState, actions = actions, imageLoader = null) {
                    PlayHistoryPage(
                        state = uiState,
                        actions = actions,
                        loader = null,
                        topInset = 0.dp,
                        bottomInset = 0.dp,
                        onBack = {},
                        selectedTabIndex = 3,
                    )
                }
            }
        }

        rule.onNodeWithTag("history_save_queue_snap-1").assertIsNotEnabled()

        rule.runOnIdle { uiState = uiState.copy(offline = OfflineLibraryState(connected = true)) }
        rule.onNodeWithTag("history_save_queue_snap-1").assertIsEnabled().performClick()
        rule.onNodeWithTag("playlist_draft_dialog").assertExists()
        rule.onNodeWithTag("playlist_draft_save").performClick()

        rule.runOnIdle {
            assertEquals(1, created.size)
            assertEquals(listOf("h3", "h1", "h2"), created.single().third)
        }
        rule.onNodeWithTag("playlist_draft_dialog").assertDoesNotExist()
    }
}
