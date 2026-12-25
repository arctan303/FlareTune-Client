package com.arcinks.flaretune

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.ArtistGroupMember
import com.arcinks.flaretune.model.ArtistPhoto
import com.arcinks.flaretune.model.ArtistPhotoAutomaticResult
import com.arcinks.flaretune.model.ArtistPhotoCandidate
import com.arcinks.flaretune.model.ArtistGroupCandidate
import com.arcinks.flaretune.model.ArtistGroupCandidates
import com.arcinks.flaretune.model.ArtistGroupList
import com.arcinks.flaretune.model.ArtistGroupMutation
import com.arcinks.flaretune.model.ArtistPhotoWorkspace
import com.arcinks.flaretune.model.CatalogArtistDetail
import com.arcinks.flaretune.model.CatalogEntityCandidate
import com.arcinks.flaretune.model.CatalogTrackDetail
import com.arcinks.flaretune.model.CatalogTrackPatch
import com.arcinks.flaretune.model.ListeningOrigin
import com.arcinks.flaretune.model.MusicSource
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongArtist
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import com.arcinks.flaretune.ui.ArtistActionsSheet
import com.arcinks.flaretune.ui.ArtistManagerDialog
import com.arcinks.flaretune.ui.ClientActions
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.EditSongInfoDialog
import com.arcinks.flaretune.ui.LibraryTab
import com.arcinks.flaretune.ui.ListeningArtistCard
import com.arcinks.flaretune.ui.ListeningArtistPage
import com.arcinks.flaretune.ui.LocalMusicSourceNames
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PendingCoverUpload
import com.arcinks.flaretune.ui.SettingsScreen
import com.arcinks.flaretune.ui.SongActionsSheet
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-mdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CatalogAdminEditUiTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @Test fun artistAndSongSheetsGateEditActionsToAdminsOnly() {
        val artist = Artist("Slow Hours", id = "art_loc_1")
        rule.setContent {
            FlareTuneTheme {
                ArtistActionsSheet(
                    artist = artist,
                    avatarUrl = null,
                    hasSongs = true,
                    loading = false,
                    online = true,
                    loader = null,
                    onPlay = {},
                    onShuffle = {},
                    onEnqueue = {},
                    onAddToPlaylist = null,
                    onDismiss = {},
                    onMergeArtist = {},
                )
            }
        }
        rule.onNodeWithTag("artist_merge_action").assertIsDisplayed()
        rule.onNodeWithTag("artist_edit_display_name_action").assertDoesNotExist()
    }

    @Test fun songActionsSheetPlacesEditEntryInsideInformationSecondaryPage() {
        val song = Song("trk_loc_1", "Local Song", "Artist", "Album", 120.0, "https://music.example/media/1.mp3")
        var editClicked = false
        rule.setContent {
            FlareTuneTheme {
                SongActionsSheet(
                    song = song,
                    favorite = false,
                    busy = false,
                    notice = null,
                    onToggleFavorite = {},
                    onPlayNext = {},
                    onEnqueue = {},
                    onAddToPlaylist = {},
                    onArtist = {},
                    onAlbum = {},
                    onDismiss = {},
                    onEditSongInfo = { editClicked = true },
                )
            }
        }
        // Not on top-level SongActionsSheet
        rule.onNodeWithTag("song_action_edit_info").assertDoesNotExist()
        // Inside Song Information secondary page
        rule.onNodeWithTag("song_action_information").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_action_edit_info").assertIsDisplayed().performClick()
        assertTrue(editClicked)
    }

    @Test fun localSongEditDialogSupportsStructuredLocalPickersAndCoverReplace() {
        val song = Song(
            id = "trk_loc_1",
            title = "Local Track",
            artist = "First Artist",
            album = "Old Album",
            audioUrl = "https://music.example/media/1.mp3",
            coverUrl = "https://music.example/media/old.jpg",
            source = "local",
        )
        var capturedPatch: CatalogTrackPatch? = null
        var uploadedBytes = 0
        var createdArtistName: String? = null
        var createdAlbumArgs: Pair<String, String?>? = null
        val actions = object : StubClientActions() {
            override suspend fun loadCatalogTrack(trackId: String) = CatalogTrackDetail(
                id = trackId,
                title = "Local Track",
                artist = "First Artist",
                album = "Old Album",
                language = "zh",
                updatedAt = "rev-1",
                source = "local",
                cataloged = true,
                coverUrl = "https://music.example/media/old.jpg",
                artists = listOf(SongArtist(id = "art_loc_1", name = "First Artist", source = "local")),
                artistId = "art_loc_1",
                albumId = "alb_loc_old",
            )

            override suspend fun searchLocalCatalogArtists(query: String) = emptyList<CatalogEntityCandidate>()

            override suspend fun searchLocalCatalogAlbums(query: String) = emptyList<CatalogEntityCandidate>()

            override suspend fun createLocalCatalogArtist(name: String): CatalogEntityCandidate {
                createdArtistName = name
                return CatalogEntityCandidate("art_loc_2", name, source = "local")
            }

            override suspend fun createLocalCatalogAlbum(title: String, artistId: String?): CatalogEntityCandidate {
                createdAlbumArgs = title to artistId
                return CatalogEntityCandidate("alb_loc_new", title, subtitle = "First Artist", source = "local")
            }

            override suspend fun uploadCatalogCover(bytes: ByteArray, mimeType: String): String {
                uploadedBytes = bytes.size
                return "cover/abcdef0123456789.webp"
            }

            override suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
                capturedPatch = patch
                return song.copy(title = patch.title ?: song.title)
            }
        }

        rule.setContent {
            FlareTuneTheme {
                EditSongInfoDialog(
                    song = song,
                    actions = actions,
                    initialPendingCover = PendingCoverUpload(byteArrayOf(7, 8, 9), "image/webp"),
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        // Open stepped artist picker -> verify always-visible create toggle even when search is empty
        rule.onNodeWithTag("song_edit_open_artist_picker").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_artist_chip_art_loc_1").assertIsDisplayed()
        rule.onNodeWithTag("song_edit_artist_create_toggle").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_artist_create_input").assertIsDisplayed().performTextReplacement("Brand New Artist")
        rule.onNodeWithTag("song_edit_artist_create_confirm").performClick()
        rule.waitForIdle()

        // Open stepped album picker -> verify always-visible create toggle & search-based create
        rule.onNodeWithTag("song_edit_open_album_picker").assertIsDisplayed().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_album_create_toggle").assertIsDisplayed()
        rule.onNodeWithTag("song_edit_album_search").performTextReplacement("Brand New Album")
        rule.mainClock.advanceTimeBy(300)
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_album_create").performScrollTo().performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("catalog_edit_save").performScrollTo().performClick()
        rule.waitForIdle()

        assertEquals("Brand New Artist", createdArtistName)
        assertEquals("Brand New Album" to "art_loc_1", createdAlbumArgs)
        assertEquals(3, uploadedBytes)
        assertNotNull(capturedPatch)
        assertEquals(listOf("art_loc_1", "art_loc_2"), capturedPatch?.artistIds)
        assertEquals("alb_loc_new", capturedPatch?.albumId)
        assertTrue(capturedPatch?.updateAlbumId == true)
        assertEquals("cover/abcdef0123456789.webp", capturedPatch?.coverRef)
        assertTrue(capturedPatch?.updateCoverRef == true)
    }

    @Test fun thirdPartySongEditDialogSupportsCoverRemoveAndSubmitsNoArtistOrAlbum() {
        val song = Song(
            id = "trk_youtube_abc",
            title = "Old YT Title",
            artist = "Channel Artist",
            album = "YT Album",
            audioUrl = "https://music.example/media/yt.mp3",
            coverUrl = "https://music.example/media/custom.webp",
            source = "youtube",
            cataloged = true,
        )
        var capturedPatch: CatalogTrackPatch? = null
        var savedCallback = false
        val actions = object : StubClientActions() {
            override suspend fun loadCatalogTrack(trackId: String) = CatalogTrackDetail(
                id = trackId,
                title = "Old YT Title",
                artist = "Channel Artist",
                album = "YT Album",
                language = "en",
                updatedAt = "rev-1",
                source = "youtube",
                cataloged = true,
                coverUrl = "https://music.example/media/custom.webp",
                customCover = true,
            )

            override suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
                capturedPatch = patch
                return song.copy(title = patch.title ?: song.title, language = patch.language)
            }
        }

        rule.setContent {
            FlareTuneTheme {
                EditSongInfoDialog(
                    song = song,
                    actions = actions,
                    onSaved = { savedCallback = true },
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_remove_cover").assertIsDisplayed().performClick()
        rule.onNodeWithTag("song_edit_title_input").assertIsDisplayed().performTextReplacement("New YT Title")
        rule.onNodeWithTag("song_edit_open_artist_picker").assertIsDisplayed()
        rule.onNodeWithTag("song_edit_open_album_picker").assertIsDisplayed()
        rule.onNodeWithTag("song_edit_readonly_origin").assertDoesNotExist()
        rule.onNodeWithTag("song_edit_lang_dropdown").performScrollTo().performClick()
        rule.onNodeWithTag("song_edit_lang_ja").performClick()
        rule.onNodeWithTag("catalog_edit_save").performScrollTo().performClick()
        rule.waitForIdle()

        assertTrue(savedCallback)
        assertNotNull(capturedPatch)
        assertEquals("New YT Title", capturedPatch?.title)
        assertNull(capturedPatch?.artist)
        assertNull(capturedPatch?.artistIds)
        assertNull(capturedPatch?.album)
        assertNull(capturedPatch?.albumId)
        assertFalse(capturedPatch?.updateAlbumId == true)
        assertNull(capturedPatch?.coverRef)
        assertTrue(capturedPatch?.updateCoverRef == true)
        assertEquals("ja", capturedPatch?.language)
        assertTrue(capturedPatch?.updateLanguage == true)
    }

    @Test fun artistManagerDialogEditsUngroupedDisplayNameAndReloadsOn409() {
        var loadCalls = 0
        var groupListCalls = 0
        val actions = object : StubClientActions() {
            override suspend fun loadArtistGroups(): ArtistGroupList {
                groupListCalls++
                return ArtistGroupList(3L, emptyList())
            }

            override suspend fun loadArtistPhotoWorkspace(artistId: String) =
                ArtistPhotoWorkspace(0L, managed = true)

            override suspend fun loadArtistGroupCandidates(query: String) =
                ArtistGroupCandidates(3L, emptyList())

            override suspend fun loadCatalogArtist(artistId: String): CatalogArtistDetail {
                loadCalls++
                return CatalogArtistDetail(
                    id = artistId,
                    originalName = "Original Artist",
                    displayName = if (loadCalls == 1) "Old Name" else "Server Updated Name",
                    updatedAt = "rev-$loadCalls",
                )
            }

            override suspend fun saveCatalogArtistDisplayName(
                artistId: String,
                displayName: String,
                expectedUpdatedAt: String,
            ): CatalogArtistDetail {
                throw ApiFailure(Failure.REQUEST, httpStatus = 409, code = "REVISION_CONFLICT")
            }
        }

        rule.setContent {
            FlareTuneTheme {
                ArtistManagerDialog(
                    artist = Artist("Old Name", id = "art_loc_1"),
                    groupHint = null,
                    isAdmin = true,
                    actions = actions,
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("artist_display_name_input").performTextReplacement("My New Name")
        rule.onNodeWithTag("catalog_edit_save").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("catalog_edit_error").assertIsDisplayed()
        assertEquals(2, loadCalls)
        assertTrue(groupListCalls >= 2)
    }

    @Test fun mergedArtistCardHidesSingleSourceLabel() {
        val mergedArtist = Artist(
            name = "Cross Source Star",
            id = "art_youtube_1",
            source = "youtube",
            merged = true,
        )
        rule.setContent {
            FlareTuneTheme {
                ListeningArtistCard(mergedArtist, loader = null) {}
            }
        }
        rule.onNodeWithText("Cross Source Star").assertIsDisplayed()
        rule.onNodeWithText("YouTube Music").assertDoesNotExist()
    }

    @Test fun artistDetailSourceFilterHidesForSingleSourceAndFiltersMultiSourcePlayback() {
        val localSong = Song("trk_loc_1", "Local Hit", "Multi Star", audioUrl = "https://music.example/media/1.mp3", source = "local", albumId = "alb_loc_1")
        val ytSong = Song("trk_youtube_1", "YT Hit", "Multi Star", audioUrl = "https://music.example/media/2.mp3", source = "youtube", albumId = "alb_youtube_1")
        val localAlbum = Album("alb_loc_1", "Local Album", "Multi Star", trackCount = 1, source = "local")
        val ytAlbum = Album("alb_youtube_1", "YT Album", "Multi Star", trackCount = 1, source = "youtube")
        var playedIds: List<String> = emptyList()
        val actions = object : StubClientActions() {
            override fun playCollectionSongs(origin: ListeningOrigin?, songs: List<Song>, startIndex: Int, shuffle: Boolean) {
                playedIds = songs.map { it.id }
            }
        }
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            selectedArtist = Artist("Multi Star", id = "art_loc_1", source = "local", merged = true),
            artistSongs = listOf(localSong, ytSong),
            artistAlbums = listOf(localAlbum, ytAlbum),
        )
        rule.setContent {
            FlareTuneTheme {
                ListeningArtistPage(state, actions, loader = null, topInset = 0.dp, bottomInset = 0.dp)
            }
        }
        rule.onNodeWithTag("artist_source_filter").assertIsDisplayed().performClick()
        rule.onNodeWithTag("artist_source_filter_local").performClick()
        rule.waitForIdle()

        rule.onNodeWithTag("artist_source_filter").assertIsSelected()
        rule.onNodeWithTag("artist_song_trk_loc_1").assertIsDisplayed()
        rule.onNodeWithTag("artist_song_trk_youtube_1").assertDoesNotExist()
        rule.onNodeWithTag("artist_album_alb_loc_1").performScrollTo().assertIsDisplayed()
        rule.onNodeWithTag("artist_album_alb_youtube_1").assertDoesNotExist()
        rule.onNodeWithTag("artist_play").performClick()
        rule.runOnIdle { assertEquals(listOf("trk_loc_1"), playedIds) }

        // Switching back to "all" restores both sources' songs and albums
        rule.onNodeWithTag("artist_source_filter").performClick()
        rule.onNodeWithTag("artist_source_filter_all").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_song_trk_youtube_1").assertExists()
        rule.onNodeWithTag("artist_album_alb_youtube_1").assertExists()
    }

    @Test fun artistDetailSourceFilterHiddenForSingleSourceArtist() {
        val localSong = Song("trk_loc_1", "Only Local", "Solo Star", audioUrl = "https://music.example/media/1.mp3", source = "local")
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            selectedArtist = Artist("Solo Star", id = "art_loc_1", source = "local"),
            artistSongs = listOf(localSong),
        )
        rule.setContent {
            FlareTuneTheme {
                ListeningArtistPage(state, StubClientActions(), loader = null, topInset = 0.dp, bottomInset = 0.dp)
            }
        }
        rule.onNodeWithTag("artist_source_filter").assertDoesNotExist()
    }

    @Test fun artistSourceFilterReportsSelectionAndUsesServerDisplayNames() {
        val localSong = Song("trk_loc_1", "Local Hit", "Multi Star", audioUrl = "https://music.example/media/1.mp3", source = "local")
        val kugouSong = Song("trk_kugou_1", "Kugou Hit", "Multi Star", audioUrl = "https://music.example/media/2.mp3", source = "kugou")
        val selections = mutableListOf<String>()
        val actions = object : StubClientActions() {
            override fun selectArtistSourceFilter(source: String) { selections += source }
        }
        val group = ArtistGroup(id = "art_grp_1", name = "Multi Star", sources = listOf("local", "kugou"),
            members = listOf(
                ArtistGroupMember(id = "art_loc_1", source = "local", name = "Multi Star"),
                ArtistGroupMember(id = "art_kugou_1", source = "kugou", name = "Multi Star"),
            ))
        val state = ClientUiState(
            screen = ClientScreen.LIBRARY,
            selectedArtist = Artist("Multi Star", id = "art_grp_1", canonicalArtistId = "art_grp_1",
                merged = true, sources = listOf("local", "kugou")),
            artistGroup = group,
            artistSongs = listOf(localSong, kugouSong),
        )
        rule.setContent {
            FlareTuneTheme {
                CompositionLocalProvider(LocalMusicSourceNames provides mapOf("kugou" to "酷狗音乐")) {
                    ListeningArtistPage(state, actions, loader = null, topInset = 0.dp, bottomInset = 0.dp)
                }
            }
        }
        rule.onNodeWithTag("artist_source_filter").assertIsDisplayed().performClick()
        rule.onNodeWithText("酷狗音乐").assertIsDisplayed()
        rule.onNodeWithTag("artist_source_filter_kugou").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("kugou"), selections) }

        rule.onNodeWithTag("artist_source_filter").performClick()
        rule.onNodeWithTag("artist_source_filter_all").performClick()
        rule.waitForIdle()
        rule.runOnIdle { assertEquals(listOf("kugou", ""), selections) }
    }

    @Test fun onlineAudioQualitySettingAppearsOnlyWithExternalSourcesAndSavesSelection() {
        var saved: AudioPlaybackSettings? = null
        val actions = object : StubClientActions() {
            override fun setAudioSettings(settings: AudioPlaybackSettings) { saved = settings }
        }
        var state by mutableStateOf(ClientUiState(
            screen = ClientScreen.LIBRARY,
            instanceUrl = "https://music.example.com",
            username = "alice",
            audioSettings = AudioPlaybackSettings(),
            musicSources = listOf(MusicSource("local", "本机"), MusicSource("kugou", "酷狗音乐", isExternal = true)),
        ))
        rule.setContent {
            FlareTuneTheme {
                SettingsScreen(state, actions, 0.dp, 0.dp, onBack = {}, onOpenSleepTimer = {})
            }
        }
        rule.onNodeWithTag("settings_category_playback").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_online_quality").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("High quality").assertIsDisplayed()
        rule.onNodeWithTag("settings_online_quality_trigger").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("settings_quality_lossless").performClick()
        rule.waitForIdle()
        rule.runOnIdle {
            assertEquals(OnlineAudioQuality.LOSSLESS, saved?.onlineQuality)
            state = state.copy(audioSettings = state.audioSettings.copy(onlineQuality = OnlineAudioQuality.LOSSLESS))
        }
        rule.onNodeWithText("Lossless").assertIsDisplayed()
        rule.runOnIdle { state = state.copy(musicSources = listOf(MusicSource("local", "本机"))) }
        rule.onNodeWithTag("settings_online_quality").assertDoesNotExist()
    }

    @Test fun artistManagerDialogAddsCandidatesAndHidesMembersOwnedByAnotherGroup() {
        val group = ArtistGroup(id = "art_grp_1", name = "周杰伦 (总歌手)", sources = listOf("local", "kugou"),
            aliases = listOf("Jay"), members = listOf(
                ArtistGroupMember(id = "art_kugou_1", source = "kugou", sourceId = "kg-1", name = "周杰伦")))
        var addedMember: String? = null
        var updatedName: String? = null
        val actions = object : StubClientActions() {
            override suspend fun loadArtistGroups() = ArtistGroupList(7L, listOf(group))
            override suspend fun loadArtistPhotoWorkspace(artistId: String) =
                ArtistPhotoWorkspace(2L, managed = true, photo = ArtistPhoto("https://music.example/media/artist-photos/art_grp_1?v=2"))
            override suspend fun loadArtistGroupCandidates(query: String) = ArtistGroupCandidates(
                revision = 7L,
                candidates = listOf(
                    ArtistGroupCandidate("art_youtube_1", "youtube", "Jay", null, registered = true),
                    ArtistGroupCandidate("art_kugou_2", "kugou", "Kugou Duplicate", null, registered = true, groupId = "art_grp_2"),
                    ArtistGroupCandidate("art_loc_1", "local", "Own Member", null, registered = true, groupId = "art_grp_1"),
                ),
            )
            override suspend fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
                addedMember = artistId
                return ArtistGroupMutation(expectedRevision + 1L, group.copy(members = group.members + ArtistGroupMember(artistId, "youtube", null, "Jay", position = 1)))
            }
            override suspend fun updateArtistGroup(groupId: String, expectedRevision: Long, name: String?, aliases: List<String>?): ArtistGroupMutation {
                updatedName = name
                return ArtistGroupMutation(expectedRevision + 1L, group.copy(name = name ?: group.name, aliases = aliases ?: group.aliases))
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ArtistManagerDialog(
                    artist = Artist("周杰伦", id = "art_kugou_1", source = "kugou", canonicalArtistId = "art_grp_1", merged = true),
                    groupHint = group,
                    isAdmin = false,
                    actions = actions,
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("artist_manage_tab_members").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_merge_linked_art_kugou_1").assertExists()
        rule.onNodeWithTag("artist_merge_search_submit").performScrollTo().performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_merge_candidate_art_youtube_1").assertIsDisplayed()
        rule.onNodeWithTag("artist_merge_candidate_art_kugou_2").assertDoesNotExist()
        rule.onNodeWithTag("artist_merge_candidate_art_loc_1").assertDoesNotExist()
        rule.onNodeWithTag("artist_merge_candidate_art_youtube_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("Add Jay to 周杰伦 (总歌手)?").assertExists()
        rule.onNodeWithTag("artist_merge_confirm").performClick()
        rule.waitForIdle()
        assertEquals("art_youtube_1", addedMember)
        rule.onNodeWithTag("artist_manage_tab_info").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_group_aliases_input").performTextReplacement("Jay Chou")
        rule.onNodeWithTag("artist_group_save").performClick()
        rule.waitForIdle()
        assertEquals("周杰伦 (总歌手)", updatedName)
    }

    @Test fun artistManagerDialogAutoMatchesAndSelectsPhotoWithoutUpload() {
        val id = "art_loc_1"
        var autoRevision: Long? = null
        var selectedCandidate: String? = null
        val actions = object : StubClientActions() {
            override suspend fun loadArtistGroups() = ArtistGroupList(1L, emptyList())
            override suspend fun loadArtistPhotoWorkspace(artistId: String) = ArtistPhotoWorkspace(0L, managed = true)
            override suspend fun loadArtistGroupCandidates(query: String) = ArtistGroupCandidates(1L, emptyList())
            override suspend fun loadArtistPhotoCandidates(artistId: String, query: String?) = listOf(
                ArtistPhotoCandidate("cGF5bG9hZA.c2ln", "https://upload.wikimedia.org/portrait.jpg", "commons", 1280, 720),
            )
            override suspend fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult {
                autoRevision = expectedRevision
                return ArtistPhotoAutomaticResult(expectedRevision + 1L, true,
                    ArtistPhoto("https://music.example/media/artist-photos/$id?v=1", source = "commons"), "automatic", "updated")
            }
            override suspend fun selectArtistPhoto(
                artistId: String,
                candidate: ArtistPhotoCandidate,
                expectedRevision: Long,
            ): ArtistPhotoWorkspace {
                selectedCandidate = candidate.id
                return ArtistPhotoWorkspace(expectedRevision + 1L, true,
                    ArtistPhoto("https://music.example/media/artist-photos/$id?v=2", source = "commons"), "manual")
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ArtistManagerDialog(
                    artist = Artist("Slow Hours", id = id),
                    groupHint = null,
                    isAdmin = false,
                    actions = actions,
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("artist_manage_tab_photo").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_photo_preview").assertExists()
        rule.onNodeWithTag("artist_photo_auto").performClick()
        rule.waitForIdle()
        assertEquals(0L, autoRevision)
        rule.onNodeWithText("Photo updated").assertExists()
        rule.onNodeWithTag("artist_photo_search").performTextReplacement("Slow")
        rule.onNodeWithTag("artist_photo_search_submit").performClick()
        rule.waitForIdle()
        // Preview-before-save: tapping a candidate highlights/previews it without committing.
        rule.onNodeWithTag("artist_photo_candidate_0").performClick()
        rule.waitForIdle()
        assertEquals(null, selectedCandidate)
        rule.onNodeWithTag("artist_photo_preview_actions").assertExists()
        rule.onNodeWithTag("artist_photo_preview_cancel").performClick()
        rule.waitForIdle()
        assertEquals(null, selectedCandidate)
        rule.onNodeWithTag("artist_photo_preview_actions").assertDoesNotExist()

        rule.onNodeWithTag("artist_photo_candidate_0").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_photo_preview_apply").performClick()
        rule.waitForIdle()
        assertEquals("cGF5bG9hZA.c2ln", selectedCandidate)
        rule.onNodeWithTag("artist_photo_preview_actions").assertDoesNotExist()
    }

    @Test fun artistManagerDialogReloadsGroupAndPhotoAfterRevisionConflicts() {
        val group = ArtistGroup(id = "art_grp_1", name = "First Group", sources = listOf("local"),
            members = listOf(ArtistGroupMember(id = "art_loc_1", source = "local", name = "First Group")))
        var groupLoads = 0
        var workspaceLoads = 0
        var autoAttempts = 0
        val actions = object : StubClientActions() {
            override suspend fun loadArtistGroups(): ArtistGroupList {
                groupLoads++
                return ArtistGroupList(if (groupLoads == 1) 5L else 6L,
                    listOf(if (groupLoads == 1) group else group.copy(name = "Server Renamed")))
            }
            override suspend fun loadArtistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace {
                workspaceLoads++
                return ArtistPhotoWorkspace((workspaceLoads - 1).toLong(), managed = true)
            }
            override suspend fun loadArtistGroupCandidates(query: String) = ArtistGroupCandidates(6L, emptyList())
            override suspend fun updateArtistGroup(groupId: String, expectedRevision: Long, name: String?, aliases: List<String>?): ArtistGroupMutation {
                throw ApiFailure(Failure.REQUEST, httpStatus = 409, code = "REVISION_CONFLICT")
            }
            override suspend fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult {
                autoAttempts++
                throw ApiFailure(Failure.REQUEST, httpStatus = 409, code = "ARTIST_PHOTO_CHANGED")
            }
        }
        rule.setContent {
            FlareTuneTheme {
                ArtistManagerDialog(
                    artist = Artist("First Group", id = "art_grp_1", canonicalArtistId = "art_grp_1", merged = true),
                    groupHint = group,
                    isAdmin = false,
                    actions = actions,
                    onSaved = {},
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("artist_group_name_input").performTextReplacement("Client Rename")
        rule.onNodeWithTag("artist_group_save").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_group_edit_error").assertExists()
        assertEquals(2, groupLoads)

        rule.onNodeWithTag("artist_manage_tab_photo").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("artist_photo_auto").performScrollTo().performClick()
        rule.waitForIdle()
        assertEquals(1, autoAttempts)
        assertEquals(3, workspaceLoads)
        rule.onNodeWithTag("artist_group_edit_error").assertExists()
    }

    @Test fun unchangedSongEditClosesWithoutCallingTheServer() {
        // The server rejects an archived-track PUT that only carries expectedUpdatedAt.
        val song = Song(
            id = "trk_youtube_abc",
            title = "Archived YT",
            artist = "Channel Artist",
            album = "YT Album",
            audioUrl = "https://music.example/media/yt.mp3",
            source = "youtube",
            cataloged = true,
        )
        var saveCalls = 0
        var dismissed = false
        val actions = object : StubClientActions() {
            override suspend fun loadCatalogTrack(trackId: String) = CatalogTrackDetail(
                id = trackId,
                title = "Archived YT",
                artist = "Channel Artist",
                album = "YT Album",
                language = "en",
                updatedAt = "rev-1",
                source = "youtube",
                cataloged = true,
            )

            override suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
                saveCalls++
                return song
            }
        }
        rule.setContent {
            FlareTuneTheme {
                EditSongInfoDialog(song = song, actions = actions, onSaved = {}, onDismiss = { dismissed = true })
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("catalog_edit_save").performScrollTo().performClick()
        rule.waitForIdle()

        assertEquals(0, saveCalls)
        assertTrue(dismissed)
    }

    @Test fun removingTheLastLocalArtistSubmitsAnExplicitEmptyArtistList() {
        val song = Song(
            id = "trk_loc_1",
            title = "Local Track",
            artist = "First Artist",
            audioUrl = "https://music.example/media/1.mp3",
            source = "local",
        )
        var capturedPatch: CatalogTrackPatch? = null
        val actions = object : StubClientActions() {
            override suspend fun loadCatalogTrack(trackId: String) = CatalogTrackDetail(
                id = trackId,
                title = "Local Track",
                artist = "First Artist",
                updatedAt = "rev-1",
                source = "local",
                cataloged = true,
                artists = listOf(SongArtist(id = "art_loc_1", name = "First Artist", source = "local")),
                artistId = "art_loc_1",
            )

            override suspend fun searchLocalCatalogArtists(query: String) = emptyList<CatalogEntityCandidate>()

            override suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
                capturedPatch = patch
                return song
            }
        }
        rule.setContent {
            FlareTuneTheme {
                EditSongInfoDialog(song = song, actions = actions, onSaved = {}, onDismiss = {})
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_open_artist_picker").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_artist_remove_art_loc_1").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("song_edit_picker_done").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("catalog_edit_save").performScrollTo().performClick()
        rule.waitForIdle()

        assertNotNull(capturedPatch)
        assertEquals(emptyList<String>(), capturedPatch?.artistIds)
        assertTrue(capturedPatch?.artistIds != null)
    }

    private open class StubClientActions : ClientActions {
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
}
