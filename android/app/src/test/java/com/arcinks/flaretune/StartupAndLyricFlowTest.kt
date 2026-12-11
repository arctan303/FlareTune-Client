package com.arcinks.flaretune

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.activity.ComponentActivity
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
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
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w390dp-h844dp-mdpi", application = Application::class)
class StartupAndLyricFlowTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun lyricLineUpdatesEmitOnLyricStateFlowWithoutMutatingClientUiState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val connections = StartupTestConnections()
        val player = StartupTestPlayer()
        val model = ClientViewModel(connections, player, dispatcher)
        try {
            advanceUntilIdle()
            val song = Song("track-1", "Track 1", "Artist 1", "Album 1", 180.0, "https://music.example/media/track-1")
            player.state.value = PlaybackSnapshot(current = song, queue = listOf(song), currentIndex = 0, playing = true, positionMs = 0L, durationMs = 180_000L)
            advanceUntilIdle()

            assertEquals(LyricStatus.READY, model.lyricStateFlow.value.status)
            assertEquals(-1, model.lyricStateFlow.value.activeLyricIndex)

            val uiBefore = model.state.value
            player.positionMsFlow.value = 1_500L
            advanceUntilIdle()
            assertEquals(0, model.lyricStateFlow.value.activeLyricIndex)
            assertSame("Advancing lyric line must not mutate ClientUiState", uiBefore, model.state.value)

            player.positionMsFlow.value = 4_500L
            advanceUntilIdle()
            assertEquals(1, model.lyricStateFlow.value.activeLyricIndex)
            assertSame("Subsequent lyric line switch must not mutate ClientUiState", uiBefore, model.state.value)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun lyricStateFlowUpdatesMiniPlayerAndFullPlayerWithoutRecomposingRootClientApp() {
        val song = Song("s1", "First Song", "Artist A", "Album A", 180.0, "https://music.example/media/s1")
        val initialLyrics = LyricState(
            songId = song.id,
            status = LyricStatus.READY,
            lines = listOf(
                LyricLine("Opening line", timeSeconds = 0.0),
                LyricLine("Second chorus line", timeSeconds = 3.0),
            ),
            activeLyricIndex = 0,
        )
        val lyricFlow = MutableStateFlow(initialLyrics)
        val uiState = mutableStateOf(
            ClientUiState(
                screen = ClientScreen.LIBRARY,
                instanceUrl = "https://music.example",
                username = "tester",
                accountName = "Tester",
                destination = MainDestination.HOME,
                songs = listOf(song),
                playback = PlaybackSnapshot(song, listOf(song), 0, playing = true, positionMs = 1_000L, durationMs = 180_000L),
            ),
        )
        val actions = NoopClientActions()
        var rootCompositions = 0

        rule.setContent {
            rootCompositions++
            FlareTuneTheme {
                SideEffect {}
                ClientApp(
                    state = uiState.value,
                    actions = actions,
                    imageLoader = null,
                    lyricStateFlow = lyricFlow,
                )
            }
        }

        rule.onNodeWithText("Opening line").assertIsDisplayed()
        val compositionsBefore = rootCompositions

        rule.runOnIdle {
            lyricFlow.value = initialLyrics.copy(activeLyricIndex = 1)
        }
        rule.onNodeWithText("Second chorus line").assertIsDisplayed()
        assertEquals(
            "Updating lyricStateFlow must not recompose the root ClientApp host",
            compositionsBefore,
            rootCompositions,
        )

        // Fullscreen player also observes the independent lyricStateFlow.
        rule.onNodeWithTag("mini_player").performClick()
        rule.onNodeWithTag("player_lyrics_toggle").performClick()
        rule.onNodeWithText("Second chorus line").assertIsDisplayed()
    }

    @Test fun viewModelDefersStartupPreferencesOffConstructorAndUserMutationWinsRace() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val prefs = TrackingPreferences(
            translation = true,
            keepScreenOn = false,
            themeMode = AppThemeMode.DARK,
            bluetoothLyricsMode = BluetoothLyricsMode.BLUETOOTH_AUDIO,
            includePrereleases = true,
        )
        val langPrefs = TrackingLanguagePreferences(AppLanguage.JA)
        val connections = StartupTestConnections()
        val player = StartupTestPlayer()
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            translationPreferences = prefs,
            appLanguagePreferences = langPrefs,
        )
        try {
            assertEquals("Constructor must not read TranslationPreferences synchronously", 0, prefs.readCalls)
            assertEquals("Constructor must not read AppLanguagePreferences synchronously", 0, langPrefs.readCalls)

            // User mutates themeMode before startup hydration runs; user mutation must win.
            model.setThemeMode(AppThemeMode.LIGHT)
            advanceUntilIdle()

            assertTrue("Preferences should be read asynchronously during init", prefs.readCalls > 0)
            assertEquals(1, langPrefs.readCalls)
            val ui = model.state.value
            assertTrue(ui.translationEnabled)
            assertFalse(ui.keepScreenOnEnabled)
            assertEquals(AppThemeMode.LIGHT, ui.themeMode)
            assertEquals(AppLanguage.JA, ui.appLanguage)
            assertEquals(BluetoothLyricsMode.BLUETOOTH_AUDIO, ui.bluetoothLyricsMode)
            assertTrue(ui.appUpdate.includePrereleases)
            assertEquals(BluetoothLyricsMode.BLUETOOTH_AUDIO, player.lastBluetoothLyricsMode)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test fun listeningLocalStorageSplitsPerKeyFilesAndMigratesLegacySharedPreferences() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val legacyPrefs = context.getSharedPreferences("listening_local", Context.MODE_PRIVATE)
        legacyPrefs.edit().clear().commit()
        val dir = context.noBackupFilesDir.resolve("listening_local_test_${System.nanoTime()}")
        dir.deleteRecursively()
        try {
            val identity = HistoryIdentity("https://music.example", "acct-1")
            val legacyKey = listeningStorageKey("search_v1", identity)
            val legacyJson = """{"version":1,"terms":["legacy term"],"entities":[]}"""
            assertTrue(legacyPrefs.edit().putString(legacyKey, legacyJson).commit())

            val storage = AndroidListeningLocalStorage(dir) { legacyPrefs }
            val searchStore = SearchHistoryStore(storage)

            // 1. Legacy SharedPreferences value is read without data loss and migrated to its own file.
            val loaded = searchStore.load(identity)
            assertEquals(listOf("legacy term"), loaded.terms)
            assertTrue("Migrated file should exist", File(dir, "$legacyKey.json").isFile)
            assertFalse("Legacy SharedPreferences key should be cleaned up", legacyPrefs.contains(legacyKey))

            // 2. Subsequent writes stay in per-key atomic files and leave no stray .tmp files.
            val updated = searchStore.addTerm(identity, "new term")
            assertEquals(listOf("new term", "legacy term"), updated.terms)
            assertFalse(legacyPrefs.contains(legacyKey))
            assertTrue(dir.listFiles().orEmpty().none { it.name.endsWith(".tmp") })

            // 3. Re-opening storage reads the new file directly.
            val reopened = SearchHistoryStore(AndroidListeningLocalStorage(dir) { legacyPrefs })
            assertEquals(listOf("new term", "legacy term"), reopened.load(identity).terms)

            // 4. Removing a key deletes both file and any legacy entry so old data cannot resurface.
            assertTrue(legacyPrefs.edit().putString(legacyKey, legacyJson).commit())
            storage.remove(legacyKey)
            assertFalse(File(dir, "$legacyKey.json").exists())
            assertFalse(legacyPrefs.contains(legacyKey))
            assertTrue(reopened.load(identity).terms.isEmpty())
        } finally {
            legacyPrefs.edit().clear().commit()
            dir.deleteRecursively()
        }
    }

    @Test fun androidPreferenceStoresDoNotTouchSharedPreferencesDuringConstruction() {
        val base = ApplicationProvider.getApplicationContext<Context>()
        val accessed = mutableListOf<String>()
        val recordingContext = object : ContextWrapper(base) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences {
                accessed += name.orEmpty()
                return super.getSharedPreferences(name, mode)
            }
        }

        AndroidTranslationPreferences(recordingContext)
        AndroidAppLanguagePreferences(recordingContext)
        AndroidListeningLocalStorage(recordingContext)
        AndroidPlaybackQueueStore(recordingContext)
        AndroidPlaybackHistoryStore(recordingContext)

        assertTrue(
            "Constructing preference/local stores on cold start must not call getSharedPreferences synchronously: $accessed",
            accessed.isEmpty(),
        )
    }
}

private class TrackingPreferences(
    private val translation: Boolean,
    private val keepScreenOn: Boolean,
    private var themeMode: AppThemeMode,
    private val bluetoothLyricsMode: BluetoothLyricsMode,
    private val includePrereleases: Boolean,
) : TranslationPreferences {
    var readCalls = 0
    override fun read(): Boolean { readCalls++; return translation }
    override fun write(enabled: Boolean) {}
    override fun readKeepScreenOn(): Boolean { readCalls++; return keepScreenOn }
    override fun readThemeMode(): AppThemeMode { readCalls++; return themeMode }
    override fun writeThemeMode(mode: AppThemeMode) { themeMode = mode }
    override fun readBluetoothLyricsMode(): BluetoothLyricsMode { readCalls++; return bluetoothLyricsMode }
    override fun readIncludePrereleases(): Boolean { readCalls++; return includePrereleases }
}

private class TrackingLanguagePreferences(private var language: AppLanguage) : AppLanguagePreferences {
    var readCalls = 0
    override fun read(): AppLanguage { readCalls++; return language }
    override fun write(language: AppLanguage) { this.language = language }
}

private class NoopClientActions : ClientActions {
    override fun navigate(destination: MainDestination) = Unit
    override fun loadMoreAlbums() = Unit
    override fun openAlbum(album: Album) = Unit
    override fun closeAlbum() = Unit
    override fun login(instanceUrl: String, username: String, password: String) = Unit
    override fun changePassword(currentPassword: String, newPassword: String) = Unit
    override fun logout() = Unit
    override fun search(query: String) = Unit
    override fun selectTab(tab: LibraryTab) = Unit
    override fun refresh() = Unit
    override fun loadMore() = Unit
    override fun playSong(song: Song) = Unit
    override fun togglePlay() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun toggleShuffle() = Unit
    override fun cycleRepeat() = Unit
    override fun selectQueueItem(index: Int) = Unit
    override fun retryPlayback() = Unit
}

private class StartupTestPlayer : PlaybackGateway {
    override val state = MutableStateFlow(PlaybackSnapshot())
    override val positionMsFlow = MutableStateFlow(0L)
    override val imageLoader: ImageLoader? = null
    var lastBluetoothLyricsMode: BluetoothLyricsMode = BluetoothLyricsMode.OFF
    override suspend fun connect(connection: ActiveConnection) = Unit
    override fun setBluetoothLyricsMode(mode: BluetoothLyricsMode) { lastBluetoothLyricsMode = mode }
    override fun play(songs: List<Song>, index: Int) {
        state.value = PlaybackSnapshot(current = songs.getOrNull(index), queue = songs, currentIndex = index, playing = true)
    }
    override fun stopAndClear() { state.value = PlaybackSnapshot() }
    override fun togglePlay() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekTo(positionMs: Long) { positionMsFlow.value = positionMs }
    override fun toggleShuffle() = Unit
    override fun cycleRepeat() = Unit
    override fun select(index: Int) = Unit
    override fun retry() = Unit
    override fun release() = Unit
}

private class StartupTestConnections : Connections {
    override val invalidations = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 4)
    private val api = object : AccountApi {
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), 0, false)
        override fun albums(offset: Int) = AlbumPage(emptyList(), 0, false)
        override fun favorites(): List<Song> = emptyList()
        override fun playlists(): List<PlaylistSummary> = emptyList()
        override fun playlist(id: String) = PlaylistDetail(PlaylistSummary(id, id, "regular"), emptyList())
        override fun lyrics(songId: String, resultRef: String?) = LyricDocument(
            lines = listOf(
                LyricLine("Line one", timeSeconds = 1.0),
                LyricLine("Line two", timeSeconds = 4.0),
            ),
            syncMode = "line",
        )
        override fun album(id: String) = AlbumDetail(Album(id, id, "", trackCount = 0), emptyList())
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
    }
    private val connection = ActiveConnection(
        SessionNetwork(InstanceAddress.parse("https://music.example")),
        api,
        AuthSession(Account("u1", "tester", "Tester"), "csrf-tok", false),
    )
    override val current: ActiveConnection? get() = connection
    override val lastOrigin: String get() = "https://music.example"
    override suspend fun restore() = connection
    override suspend fun login(address: String, username: String, password: String) = connection
    override suspend fun changePassword(current: String, replacement: String) = Unit
    override suspend fun logout() = Unit
}
