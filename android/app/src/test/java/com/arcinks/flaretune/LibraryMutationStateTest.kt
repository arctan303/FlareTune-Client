package com.arcinks.flaretune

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
class LibraryMutationStateTest {
    @Test fun fullMembershipKeepsUnplayableEntriesWhenBatchRemovedButPlaybackFiltersThem() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.openPlaylist(f.api.regular)
            advanceUntilIdle()
            assertEquals(listOf("a", "missing", "b"), f.model.state.value.selectedPlaylistEntries.map { it.song.id })
            assertEquals(listOf("a", "b"), f.model.state.value.playlistSongs.map { it.id })
            assertFalse(f.model.state.value.selectedPlaylistEntries[1].canPlay)
            f.model.removePlaylistSongs(emptyList())
            f.model.removePlaylistSongs(listOf("b", "b"))
            f.model.removePlaylistSongs(listOf("b", "not-in-playlist"))
            advanceUntilIdle()
            assertTrue(f.api.batchRemovals.isEmpty())
            f.model.removePlaylistSongs(listOf("b"))
            advanceUntilIdle()
            assertEquals(listOf(listOf("b")), f.api.batchRemovals)
            assertEquals(1L, f.model.state.value.libraryMutationVersion)
            assertEquals(listOf("a", "missing"), f.model.state.value.selectedPlaylistEntries.map { it.song.id })
            f.model.playPlaylist(f.api.regular)
            advanceUntilIdle()
            assertEquals(listOf("a"), f.player.state.value.queue.map { it.id })
        } finally { f.close() }
    }

    @Test fun mixedPlaylistKeepsPlaceholderAndNewSelectionNeverPlaysAnotherTrackInItsPlace() = runTest {
        val f = LibraryFixture(this)
        try {
            val remote = (1..7).map { librarySong("remote-$it").copy(source = "youtube") }
            val unavailable = librarySong("remote-unavailable").copy(
                source = "youtube", audioUrl = "",
                availability = TrackAvailability(AvailabilityStatus.TEMPORARILY_UNAVAILABLE),
            )
            val local = librarySong("local").copy(source = "local")
            val members = remote.take(6) + listOf(unavailable, local, remote.last())
            f.api.entries = members.mapIndexed { index, song -> PlaylistSong(song, index) }
            advanceUntilIdle()
            f.model.openPlaylist(f.api.regular)
            advanceUntilIdle()

            f.model.playPlaylist(f.api.regular)
            advanceUntilIdle()
            val expectedQueue = members.filter { it.canPlay }
            assertEquals(expectedQueue.map { it.id }, f.player.state.value.queue.map { it.id })
            assertEquals(PlaybackFeedbackKind.TRACK_SKIPPED, f.model.state.value.playbackFeedback?.kind)

            val filtered = listOf(remote[1], remote[0])
            f.model.playPlaylistView(f.api.regular, filtered)
            advanceUntilIdle()
            assertEquals(filtered.map { it.id }, f.player.state.value.queue.map { it.id })
            f.model.playPlaylistView(f.api.regular, filtered, shuffle = true)
            advanceUntilIdle()
            assertEquals(filtered.map { it.id }.toSet(), f.player.state.value.queue.map { it.id }.toSet())
            assertEquals(members.map { it.id }, f.model.state.value.selectedPlaylistEntries.map { it.song.id })

            f.model.playPlaylistSong(f.api.regular.id, remote.last())
            advanceUntilIdle()
            assertEquals(remote.last().id, f.player.state.value.current?.id)
            val priorPlayback = f.player.state.value
            f.model.playPlaylistSong(f.api.regular.id, unavailable)
            advanceUntilIdle()
            assertEquals(PlaybackFeedbackKind.TRACK_UNAVAILABLE, f.model.state.value.playbackFeedback?.kind)
            assertEquals(priorPlayback, f.player.state.value)
            assertEquals(members.map { it.id }, f.model.state.value.selectedPlaylistEntries.map { it.song.id })
            assertEquals(AvailabilityStatus.TEMPORARILY_UNAVAILABLE,
                f.model.state.value.selectedPlaylistEntries[6].song.availability.status)
        } finally { f.close() }
    }

    @Test fun conflictRefreshesCompleteMembersWithoutAutomaticallyReplayingRemoval() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle(); f.model.openPlaylist(f.api.regular); advanceUntilIdle()
            f.api.conflict = true
            f.model.removePlaylistSongs(listOf("b"))
            advanceUntilIdle()
            assertTrue(f.model.state.value.libraryMutationConflict)
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
            assertEquals(1, f.api.batchRemovals.size)
            f.model.removePlaylistSongs(listOf("b"))
            advanceUntilIdle()
            assertEquals(1, f.api.batchRemovals.size)
            f.model.dismissLibraryMutationNotice()
            f.api.conflict = false
            f.model.removePlaylistSongs(listOf("b"))
            advanceUntilIdle()
            assertEquals(2, f.api.batchRemovals.size)
        } finally { f.close() }
    }

    @Test fun staleDetailCannotEraseRemoteSongsAndSingleRemovalKeepsNewMembers() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.openPlaylist(f.api.regular)
            advanceUntilIdle()
            val oldRevision = f.model.state.value.selectedPlaylist!!.revision
            f.api.entries = f.api.entries + PlaylistSong(librarySong("remote"))
            f.api.regular = f.api.regular.copy(revision = oldRevision + 1)
            f.model.refreshPlaylists()
            advanceUntilIdle()
            assertEquals(oldRevision, f.model.state.value.selectedPlaylist?.revision)
            f.model.removePlaylistSong(f.api.regular.id, "b")
            advanceUntilIdle()
            assertTrue(f.model.state.value.libraryMutationConflict)
            assertEquals(listOf("a", "missing", "b", "remote"), f.api.entries.map { it.song.id })

            f.model.dismissLibraryMutationNotice()
            f.model.removePlaylistSong(f.api.regular.id, "b")
            advanceUntilIdle()
            assertEquals(listOf("a", "missing", "remote"), f.api.entries.map { it.song.id })
            assertTrue(f.api.batchRemovals.isEmpty())
        } finally { f.close() }
    }

    @Test fun partialMultiTargetAddKeepsDraftOpenAndPublishesPerTargetResults() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.partial = true
            f.model.addPlaylistSongs(listOf(f.api.regular.id, f.api.favorite.id), listOf("new"))
            advanceUntilIdle()
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
            assertEquals(ClientNotice.REQUEST_FAILED, f.model.state.value.libraryMutationNotice)
            assertEquals(listOf("applied", "failed"), f.model.state.value.libraryMutationResults.map { it.outcome })
            assertFalse(f.model.state.value.libraryMutationBusy)
        } finally { f.close() }
    }

    @Test fun createRetryReusesIdempotencyKeyAndDuplicateSubmitWhileBusyIsIgnored() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.createFailures = 1
            f.model.createPlaylist("Trip")
            f.model.createPlaylist("Trip")
            advanceUntilIdle()
            assertEquals(1, f.api.createKeys.size)
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
            f.model.createPlaylist("Trip"); advanceUntilIdle()
            assertEquals(2, f.api.createKeys.size)
            assertEquals(f.api.createKeys[0], f.api.createKeys[1])
            assertEquals(1L, f.model.state.value.libraryMutationVersion)
            f.model.createPlaylist("Other"); advanceUntilIdle()
            assertNotEquals(f.api.createKeys[1], f.api.createKeys[2])
        } finally { f.close() }
    }

    @Test fun retiredIdentityDoesNotReceiveLateMutationOrSuccessVersion() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.onUpdate = { f.model.logout() }
            f.model.updatePlaylist(f.api.regular, "Changed", "")
            advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, f.model.state.value.screen)
            assertTrue(f.model.state.value.playlists.isEmpty())
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
            assertFalse(f.model.state.value.libraryMutationBusy)
        } finally { f.close() }
    }

    @Test fun favoriteMembershipUpdatesAcrossPagesAndFavoriteMetadataCannotBeDeletedOrRenamed() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            assertEquals(setOf("starred"), f.model.state.value.favoriteSongIds)
            f.model.toggleFavorite(librarySong("new")); advanceUntilIdle()
            assertEquals(setOf("starred", "new"), f.model.state.value.favoriteSongIds)
            f.model.toggleFavorite(librarySong("starred")); advanceUntilIdle()
            assertEquals(setOf("new"), f.model.state.value.favoriteSongIds)
            val version = f.model.state.value.libraryMutationVersion
            f.model.deletePlaylist(f.api.favorite)
            f.model.updatePlaylist(f.api.favorite, "Wrong", "Wrong")
            advanceUntilIdle()
            assertEquals(version, f.model.state.value.libraryMutationVersion)
            assertEquals(0, f.api.metadataWrites)
            assertEquals(0, f.api.deletes)
        } finally { f.close() }
    }

    @Test fun shelfReplaceIsAnExactPermutationAndUsesItsOwnRevision() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.replacePlaylistShelfOrder(listOf(f.api.regular.id))
            advanceUntilIdle()
            assertNull(f.api.savedShelf)
            f.model.replacePlaylistShelfOrder(listOf(f.api.regular.id, f.api.favorite.id))
            advanceUntilIdle()
            assertEquals(15L, f.api.shelfExpectedRevision)
            assertEquals(listOf("regular", "fav"), f.api.savedShelf?.map { it.id })
        } finally { f.close() }
    }

    @Test fun playlistPickerDoesNotChangeGlobalTabQueryOrDetailAndHasIndependentPagination() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.selectTab(LibraryTab.FAVORITES)
            f.model.search("global")
            advanceUntilIdle()
            f.model.openPlaylist(f.api.regular); advanceUntilIdle()
            f.model.searchPlaylistSongs("picker"); advanceUntilIdle()
            assertEquals(LibraryTab.FAVORITES, f.model.state.value.tab)
            assertEquals("global", f.model.state.value.query)
            assertEquals("regular", f.model.state.value.selectedPlaylist?.id)
            assertEquals(listOf(Triple("picker", 0, "all")), f.api.songReads.filter { it.first == "picker" })
            f.model.loadMorePlaylistSongs(); advanceUntilIdle()
            assertEquals(2, f.model.state.value.pickerSongs.size)
            assertFalse(f.model.state.value.pickerHasMore)
            f.model.closePlaylistSongPicker()
            assertTrue(f.model.state.value.pickerSongs.isEmpty())
            assertEquals("regular", f.model.state.value.selectedPlaylist?.id)
        } finally { f.close() }
    }

    @Test fun oldArtistEntryResolvesInPlaceAndContinuesWithTheCanonicalId() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.openArtist(Artist("Jay Chou", id = "old-channel", source = "youtube"))
            advanceUntilIdle()
            val selected = f.model.state.value.selectedArtist!!
            assertEquals("main-artist", selected.id)
            assertEquals("周杰伦", selected.name)
            assertEquals("local", selected.source)
            assertEquals("main-artist", selected.libraryRef().id)
            assertEquals(listOf("old-channel"), f.api.artistRequests)
            f.model.loadMoreArtistSongs()
            advanceUntilIdle()
            assertEquals(listOf("old-channel", "main-artist"), f.api.artistRequests)
            assertEquals(listOf("artist-0", "artist-50"), f.model.state.value.artistSongs.map { it.id })
        } finally { f.close() }
    }

    @Test fun groupArtistPageTracksTheGroupAndRefetchesWithTheSelectedSource() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val group = ArtistGroup(id = "art_grp_1", name = "周杰伦", sources = listOf("local", "kugou"),
                members = listOf(
                    ArtistGroupMember(id = "art_loc_1", source = "local", sourceId = "loc-1", name = "周杰伦"),
                    ArtistGroupMember(id = "art_kugou_1", source = "kugou", sourceId = "kg-1", name = "周杰伦"),
                ))
            f.api.group = group
            f.model.openArtist(Artist("周杰伦", id = "art_grp_1", canonicalArtistId = "art_grp_1", merged = true, sources = group.sources))
            advanceUntilIdle()
            assertEquals(Triple("art_grp_1", true, null), f.api.artistSourceRequests.last())
            assertEquals("art_grp_1", f.model.state.value.selectedArtist?.id)
            assertEquals(group, f.model.state.value.artistGroup)
            assertEquals("", f.model.state.value.artistSourceFilter)
            assertEquals(listOf("artist-0"), f.model.state.value.artistSongs.map { it.id })

            f.model.selectArtistSourceFilter("kugou")
            advanceUntilIdle()
            assertEquals(Triple("art_grp_1", false, "kugou"), f.api.artistSourceRequests.last())
            assertEquals("kugou", f.model.state.value.artistSourceFilter)
            assertEquals(group, f.model.state.value.artistGroup)
            assertEquals("art_grp_1", f.model.state.value.selectedArtist?.id)
            assertEquals(listOf("artist-0"), f.model.state.value.artistSongs.map { it.id })

            f.model.selectArtistSourceFilter("")
            advanceUntilIdle()
            assertEquals(Triple("art_grp_1", false, null), f.api.artistSourceRequests.last())
            assertEquals("", f.model.state.value.artistSourceFilter)
        } finally { f.close() }
    }

    @Test fun memberPinOpensTheGroupFilteredToItsOwnSource() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val group = ArtistGroup(id = "art_grp_1", name = "周杰伦", sources = listOf("local", "kugou"),
                members = listOf(
                    ArtistGroupMember(id = "art_loc_1", source = "local", sourceId = "loc-1", name = "周杰伦"),
                    ArtistGroupMember(id = "art_kugou_1", source = "kugou", sourceId = "kg-1", name = "周杰伦"),
                ))
            f.api.group = group
            f.model.openArtist(Artist("周杰伦", id = "art_kugou_1", source = "kugou"))
            advanceUntilIdle()
            assertEquals(Triple("art_kugou_1", true, "kugou"), f.api.artistSourceRequests.last())
            assertEquals("kugou", f.model.state.value.artistSourceFilter)
            assertEquals(group, f.model.state.value.artistGroup)
            assertEquals("art_grp_1", f.model.state.value.selectedArtist?.id)
            assertEquals("art_grp_1", f.model.state.value.selectedArtist?.canonicalArtistId)
            assertNull(f.model.state.value.selectedArtist?.source)
        } finally { f.close() }
    }

    @Test fun groupMutationsRefreshStateCachesAndPropagateRevisionConflicts() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val group = ArtistGroup(id = "art_grp_1", name = "Old Group", aliases = listOf("Old Alias"),
                coverUrl = "https://music.example/media/covers/old.jpg", sources = listOf("local", "kugou"),
                members = listOf(
                    ArtistGroupMember(id = "art_loc_1", source = "local", sourceId = "loc-1", name = "周杰伦"),
                    ArtistGroupMember(id = "art_kugou_1", source = "kugou", sourceId = "kg-1", name = "周杰伦"),
                ))
            f.api.groups = listOf(group)
            f.api.groupsRevision = 3L
            f.api.group = group
            f.model.loadArtistGroups()
            advanceUntilIdle()
            assertEquals(listOf("Old Group"), f.model.state.value.artistGroups.map { it.name })
            assertEquals(3L, f.model.state.value.artistGroupsRevision)

            f.model.openArtist(Artist("Old Group", id = "art_grp_1", canonicalArtistId = "art_grp_1", merged = true, sources = group.sources))
            advanceUntilIdle()
            assertEquals(group, f.model.state.value.artistGroup)

            val renamed = group.copy(name = "New Group", aliases = listOf("New Alias"))
            f.api.groups = listOf(renamed)
            f.api.group = renamed
            f.api.groupsRevision = 4L
            f.model.updateArtistGroup("art_grp_1", 3L, name = "New Group", aliases = listOf("New Alias"))
            advanceUntilIdle()
            assertEquals(4L, f.model.state.value.artistGroupsRevision)
            assertEquals("New Group", f.model.state.value.artistGroups.single().name)
            assertEquals("New Group", f.model.state.value.selectedArtist?.name)
            assertEquals("New Group", f.model.state.value.artistGroup?.name)

            f.api.groupConflict = true
            val failed = runCatching { f.model.addArtistGroupMember("art_grp_1", 4L, "art_youtube_1") }.exceptionOrNull()
            assertTrue(failed is ApiFailure)
            assertEquals(409, (failed as ApiFailure).httpStatus)
            // A rejected mutation never partially edits the visible group.
            assertEquals(4L, f.model.state.value.artistGroupsRevision)
            assertEquals(listOf("art_loc_1", "art_kugou_1"), f.model.state.value.artistGroups.single().members.map { it.id })
        } finally { f.close() }
    }

    @Test fun photoSelectAndAutomaticUpdateCoverCachesAndSurface409() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val id = "art_loc_phoenix"
            val oldGroup = ArtistGroup(id = "art_grp_1", name = "凤凰传奇", coverUrl = "https://music.example/media/covers/old.jpg",
                sources = listOf("local"), members = listOf(ArtistGroupMember(id = id, source = "local", name = "凤凰传奇")))
            f.api.groups = listOf(oldGroup)
            f.api.groupsRevision = 2L
            f.api.group = oldGroup
            f.model.loadArtistGroups()
            advanceUntilIdle()
            f.model.openArtist(Artist("凤凰传奇", id = "art_grp_1", canonicalArtistId = "art_grp_1", merged = true, sources = listOf("local")))
            advanceUntilIdle()
            val attribution = ArtistPhotoAttribution("Author", "CC BY 4.0",
                "https://creativecommons.org/licenses/by/4.0/", "https://commons.wikimedia.org/wiki/File:Photo.jpg")
            val photo = ArtistPhoto("https://music.example/media/artist-photos/art_grp_1?v=5", source = "commons",
                credit = "Author", license = "CC BY 4.0",
                licenseUrl = "https://creativecommons.org/licenses/by/4.0/",
                pageUrl = "https://commons.wikimedia.org/wiki/File:Photo.jpg", attribution = attribution)
            val workspace = ArtistPhotoWorkspace(5L, managed = true, photo = photo, mode = "manual")
            f.api.photoWorkspace = workspace
            f.api.group = oldGroup.copy(coverUrl = photo.url, photo = photo)
            assertEquals(workspace, f.model.selectArtistPhoto("art_grp_1", "cGF5bG9hZA.c2ln", 4L))
            advanceUntilIdle()
            assertEquals(photo.url, f.model.state.value.selectedArtist?.coverUrl)
            assertEquals(attribution, f.model.state.value.selectedArtist?.photoAttribution)
            assertEquals(photo.url, f.model.state.value.artistGroup?.coverUrl)
            assertEquals(photo.url, f.model.state.value.artistGroups.single().coverUrl)

            f.api.photoConflict = true
            val failed = runCatching { f.model.automaticArtistPhoto("art_grp_1", 5L) }.exceptionOrNull()
            assertTrue(failed is ApiFailure)
            assertEquals("ARTIST_PHOTO_CHANGED", (failed as ApiFailure).code)
            assertEquals(photo.url, f.model.state.value.selectedArtist?.coverUrl)
        } finally { f.close() }
    }

    @Test fun musicSourcesLoadFromTheServerAndRefreshOnRequest() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.refreshMusicSources()
            advanceUntilIdle()
            assertEquals(listOf("local", "youtube", "kugou"), f.model.state.value.musicSources.map { it.id })
            assertTrue(f.model.state.value.musicSources.any { it.id == "youtube" && it.isExternal && it.displayName == "YouTube Music" })
            f.api.musicSources = listOf(MusicSource("local", "本机"), MusicSource("kugou", "酷狗音乐", isExternal = true))
            f.model.refreshMusicSources()
            advanceUntilIdle()
            assertEquals(listOf("local", "kugou"), f.model.state.value.musicSources.map { it.id })
        } finally { f.close() }
    }

    @Test fun artistSongsAndAlbumsPageIndependentlyAndSearchUsesRealAlbumEndpoint() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.model.search("needle"); advanceUntilIdle()
            assertTrue(f.api.albumReads.any { it.first == "needle" && it.third == null })
            assertEquals("needle", f.model.state.value.albumSearchQuery)
            f.model.openArtist(Artist("Singer")); advanceUntilIdle()
            assertEquals(listOf("artist-0"), f.model.state.value.artistSongs.map { it.id })
            f.model.loadMoreArtistSongs(); f.model.loadMoreArtistAlbums(); advanceUntilIdle()
            assertEquals(listOf("artist-0", "artist-50"), f.model.state.value.artistSongs.map { it.id })
            assertEquals(2, f.model.state.value.artistAlbums.size)
            assertFalse(f.model.state.value.artistHasMore)
            val album = f.model.state.value.artistAlbums.last()
            f.model.openAlbum(album); advanceUntilIdle()
            assertEquals(album.id, f.model.state.value.selectedAlbum?.id)
            assertNull(f.model.state.value.selectedArtist)
        } finally { f.close() }
    }

    @Test fun coverFailureAfterUploadDiscardsDraftAndUsesSlotRevisionInsteadOfPlaylistRevision() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.failCover = true
            f.model.setPlaylistCover(f.api.regular, "content://local/cover")
            advanceUntilIdle()
            assertEquals(listOf("slot", "process", "upload", "apply:44", "discard:draft"), f.api.coverCalls)
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
            assertTrue(f.model.state.value.libraryMutationConflict)
            f.model.dismissLibraryMutationNotice()
            f.api.failCover = false
            f.model.setPlaylistCover(f.api.regular, "content://local/cover"); advanceUntilIdle()
            assertEquals(1L, f.model.state.value.libraryMutationVersion)
            assertEquals(1, f.api.coverCalls.count { it.startsWith("discard:") })
        } finally { f.close() }
    }


    @Test fun recentSearchEntitiesAndTermsAreAccountOwnedMetadataAndSwitchingCannotPublishOldList() = runTest {
        val storage = LibraryMemoryStorage()
        val f = LibraryFixture(this, storage)
        try {
            advanceUntilIdle()
            f.model.navigate(MainDestination.SEARCH)
            f.model.search("private query"); advanceUntilIdle()
            f.model.playSongs(listOf(librarySong("searched"))); advanceUntilIdle()
            assertEquals(listOf("private query"), f.model.state.value.recentSearchTerms)
            assertEquals("searched", f.model.state.value.recentSearches.first().id)
            f.model.removeRecentSearchTerm("private query"); advanceUntilIdle()
            assertTrue(f.model.state.value.recentSearchTerms.isEmpty())
            f.model.logout(); advanceUntilIdle()
            val other = ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), f.api,
                AuthSession(Account("other-account", "other", "Other"), "other-csrf", false))
            f.connections.current = other
            f.model.login("https://music.example", "other", "password")
            advanceUntilIdle()
            assertTrue(f.model.state.value.recentSearches.isEmpty())
            assertTrue(f.model.state.value.recentSearchTerms.isEmpty())
            for (raw in storage.values.values) {
                assertFalse(raw.contains("https://"))
                assertFalse(raw.contains("csrf"))
                assertFalse(raw.contains("audioUrl"))
                assertFalse(raw.contains("coverUrl"))
            }
        } finally { f.close() }
    }

    @Test fun searchRecentShowsNewRecordsAndRollsBackOnlyTheFailedDeletion() = runTest {
        val storage = LibraryMemoryStorage()
        val seedStore = SearchHistoryStore(storage)
        val key = HistoryIdentity("https://music.example", "library-account")
        seedStore.addTerm(key, "second term")
        seedStore.addTerm(key, "first term")
        seedStore.addEntity(key, SearchEntity.fromSong(librarySong("song-two")))
        seedStore.addEntity(key, SearchEntity.fromSong(librarySong("song-one")))
        val f = LibraryFixture(this, storage)
        try {
            advanceUntilIdle()
            f.model.navigate(MainDestination.SEARCH)
            assertEquals(listOf("first term", "second term"), f.model.state.value.recentSearchTerms)
            assertEquals(listOf("song-one", "song-two"), f.model.state.value.recentSearches.map { it.id })

            // Quick-playing a song from recent searches never reorders the visible or persisted list.
            val secondEntity = f.model.state.value.recentSearches[1]
            f.model.openRecentSearch(secondEntity); advanceUntilIdle()
            assertEquals("song-two", f.player.state.value.current?.id)
            assertEquals(listOf("song-one", "song-two"), f.model.state.value.recentSearches.map { it.id })

            f.model.search("third term"); advanceUntilIdle()
            f.model.playSongs(listOf(librarySong("song-three"))); advanceUntilIdle()
            assertEquals(listOf("third term", "first term", "second term"), f.model.state.value.recentSearchTerms)
            assertEquals(listOf("song-three", "song-one", "song-two"), f.model.state.value.recentSearches.map { it.id })

            storage.failNextWrite = true
            f.model.removeRecentSearchTerm("first term")
            f.model.removeRecentSearchTerm("second term")
            assertEquals(listOf("third term"), f.model.state.value.recentSearchTerms)
            advanceUntilIdle()
            assertEquals(listOf("third term", "first term"), f.model.state.value.recentSearchTerms)

            f.model.clearRecentSearchHistory()
            assertTrue(f.model.state.value.recentSearchTerms.isEmpty())
            assertTrue(f.model.state.value.recentSearches.isEmpty())
            advanceUntilIdle()
            assertTrue(seedStore.load(key).terms.isEmpty())
            assertTrue(seedStore.load(key).entities.isEmpty())
        } finally { f.close() }
    }

    @Test fun discoveryReusesDailyMetadataCacheResolvesMediaAndAppliesCooldownAndExclusions() = runTest {
        val storage = LibraryMemoryStorage()
        val first = LibraryFixture(this, storage)
        try {
            advanceUntilIdle()
            assertEquals(1, first.api.randomRequests)
            assertEquals(0, first.api.spotlightRequests)
            first.model.refreshHome(); advanceUntilIdle()
            assertEquals(1, first.api.randomRequests)
            assertEquals(listOf("random"), first.model.state.value.discoverySongs.map { it.id })
            first.model.refreshDiscovery(); advanceUntilIdle()
            assertEquals(1, first.api.randomRequests)
            first.cache!!.markRefreshed(HistoryIdentity("https://music.example", "library-account"), "daily", System.currentTimeMillis() - 3000)
            first.model.refreshDiscovery(); advanceUntilIdle()
            assertEquals(2, first.api.randomRequests)
            assertEquals(listOf("random"), first.api.randomExcludes.last())
            first.close()
            val second = LibraryFixture(this, storage)
            try {
                advanceUntilIdle()
                assertEquals(0, second.api.randomRequests)
                assertEquals(0, second.api.spotlightRequests)
                assertEquals(listOf("random"), second.model.state.value.discoverySongs.map { it.id })
                assertTrue(second.model.state.value.discoverySongs.all { it.canPlay })
            } finally { second.close() }
        } finally { first.close() }
    }

    @Test fun randomRecommendationsRefetchWhenNoneOfTheCachedTracksCanBeRestored() = runTest {
        val storage = LibraryMemoryStorage()
        val identity = HistoryIdentity("https://music.example", "library-account")
        DiscoveryCache(storage).saveDaily(identity, "2026-11-12", listOf(librarySong("unavailable")))
        val f = LibraryFixture(this, storage)
        try {
            val fresh = librarySong("unavailable").copy(source = "youtube", language = null)
            f.api.unavailableResolutionIds = setOf("unavailable")
            f.api.randomBatch = listOf(fresh)
            advanceUntilIdle()

            assertEquals(listOf(emptyList<String>()), f.api.randomExcludes)
            assertEquals(listOf(fresh), f.model.state.value.discoverySongs)
            assertEquals(listOf(fresh.id), f.cache!!.load(identity)?.songs?.map { it.id })
            assertNull(f.model.state.value.discoveryNotice)
        } finally { f.close() }
    }

    @Test fun successfulRandomRefreshIsIndependentOfMetadataStorageAndKeepsOldSongsOnRequestFailure() = runTest {
        val storage = LibraryMemoryStorage()
        val f = LibraryFixture(this, storage)
        try {
            advanceUntilIdle()
            val previous = f.model.state.value.discoverySongs
            val identity = HistoryIdentity("https://music.example", "library-account")
            f.cache!!.markRefreshed(identity, "daily", System.currentTimeMillis() - 3000)
            f.api.randomFailure = ApiFailure(Failure.REQUEST, 500)
            f.model.refreshDiscovery(); advanceUntilIdle()
            assertEquals(previous, f.model.state.value.discoverySongs)
            assertEquals(ClientNotice.REQUEST_FAILED, f.model.state.value.discoveryNotice)

            val fresh = librarySong("new-youtube").copy(source = "youtube", language = null)
            f.api.randomFailure = null
            f.api.randomBatch = listOf(fresh)
            storage.failNextWrite = true
            f.model.refreshDiscovery(); advanceUntilIdle()
            assertEquals(listOf(fresh), f.model.state.value.discoverySongs)
            assertNull(f.model.state.value.discoveryNotice)
        } finally { f.close() }
    }

    @Test fun explicitCollectionPlaybackOwnsItsContextAndLanguageSortDoesNotAlterMembership() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val songs = listOf(librarySong("outside-a"), librarySong("outside-b"), librarySong("outside-a"))
            f.model.playSongs(songs, 1)
            advanceUntilIdle()
            assertEquals(songs, f.player.state.value.queue)
            assertEquals(1, f.player.state.value.currentIndex)
            f.model.selectSongSort("asc"); advanceUntilIdle()
            assertEquals("asc", f.api.songSorts.last())
            assertEquals(songs, f.player.state.value.queue)
            assertTrue(f.api.batchRemovals.isEmpty())
        } finally { f.close() }
    }


    @Test fun detailLoadingCannotBeMistakenForACompleteEmptyPlaylistDuringMemberEdit() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.onDetail = { f.model.removePlaylistSongs(listOf("a")) }
            f.model.openPlaylist(f.api.regular); advanceUntilIdle()
            assertTrue(f.api.batchRemovals.isEmpty())
            assertEquals(3, f.model.state.value.selectedPlaylistEntries.size)
        } finally { f.close() }
    }

    @Test fun accountRetirementAfterCoverUploadDoesNotApplyDraftToNewSession() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.api.onUpload = { f.model.logout() }
            f.model.setPlaylistCover(f.api.regular, "content://local/cover")
            advanceUntilIdle()
            assertEquals(ClientScreen.CONNECT, f.model.state.value.screen)
            assertTrue(f.api.coverCalls.contains("discard:draft"))
            assertFalse(f.api.coverCalls.any { it.startsWith("apply:") })
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
        } finally { f.close() }
    }

    @Test fun aCoverPickerResultOnlyReachesTheAccountThatOpenedIt() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val owner = requireNotNull(f.model.state.value.navigationIdentity)
            f.model.setPlaylistCoverForOwner(f.api.regular, "content://local/cover", "different-owner")
            advanceUntilIdle()
            assertTrue(f.api.coverCalls.isEmpty())
            f.model.setPlaylistCoverForOwner(f.api.regular, "content://local/cover", owner)
            advanceUntilIdle()
            assertEquals(listOf("slot", "process", "upload", "apply:44"), f.api.coverCalls)
            assertEquals(1L, f.model.state.value.libraryMutationVersion)
        } finally { f.close() }
    }

    @Test fun newerCoverResetAppliesWithoutRollingBackMembersFromAnOlderDetail() = runTest {
        val f = LibraryFixture(this)
        try {
            f.api.regular = f.api.regular.copy(name = "Current Playlist", revision = 7, coverRevision = 4,
                customCoverUrl = "https://music.example/media/cover")
            advanceUntilIdle()
            f.model.openPlaylist(f.api.regular)
            advanceUntilIdle()
            val members = f.model.state.value.selectedPlaylistEntries
            assertTrue(members.isNotEmpty())
            f.api.regular = f.api.regular.copy(name = "Old Playlist", revision = 6, coverRevision = 5, customCoverUrl = null)
            f.api.entries = listOf(PlaylistSong(librarySong("stale-member")))
            f.model.refreshPlaylist()
            advanceUntilIdle()
            val ui = f.model.state.value
            assertEquals(members, ui.selectedPlaylistEntries)
            val selected = requireNotNull(ui.selectedPlaylist)
            assertEquals("Current Playlist", selected.name)
            assertEquals(7L, selected.revision)
            assertEquals(5L, selected.coverRevision)
            assertNull(selected.customCoverUrl)
            assertEquals(selected, ui.playlists.first { it.id == selected.id })
        } finally { f.close() }
    }


    @Test fun knownCapacityErrorsGiveActionableSafeNoticesWithoutPretendingToBeRevisionConflicts() = runTest {
        for ((code, expected) in listOf("PLAYLIST_LIMIT_REACHED" to ClientNotice.PLAYLIST_LIMIT,
            "PLAYLIST_SONG_LIMIT_REACHED" to ClientNotice.PLAYLIST_SONG_LIMIT,
            "image_upload_limit" to ClientNotice.IMAGE_UPLOAD_LIMIT, "image_too_large" to ClientNotice.IMAGE_TOO_LARGE)) {
            val f = LibraryFixture(this)
            try {
                advanceUntilIdle()
                f.api.createError = ApiFailure(Failure.REQUEST, if (code.startsWith("PLAYLIST")) 409 else 429, code)
                f.model.createPlaylist("Capacity")
                advanceUntilIdle()
                assertEquals(expected, f.model.state.value.libraryMutationNotice)
                assertFalse(f.model.state.value.libraryMutationConflict)
                assertEquals(0L, f.model.state.value.libraryMutationVersion)
            } finally { f.close() }
        }
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle(); f.api.partial = true; f.api.partialCode = "PLAYLIST_SONG_LIMIT_REACHED"
            f.model.addPlaylistSongs(listOf("regular", "fav"), listOf("new")); advanceUntilIdle()
            assertEquals(ClientNotice.PLAYLIST_SONG_LIMIT, f.model.state.value.libraryMutationNotice)
            assertFalse(f.model.state.value.libraryMutationConflict)
            assertEquals(0L, f.model.state.value.libraryMutationVersion)
        } finally { f.close() }
    }

    @Test fun externalTrackLimitKeepsTheCreateAndAddFlowsOpenWithAnActionableNotice() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            val code = "EXTERNAL_TRACK_BATCH_LIMIT"
            val ids = (1..7).map { "opaque-id-$it" }
            f.api.createError = ApiFailure(Failure.REQUEST, 422, code)
            f.model.createPlaylist("Mixed", songIds = ids)
            advanceUntilIdle()
            assertEquals(ClientNotice.EXTERNAL_TRACK_BATCH_LIMIT, f.model.state.value.libraryMutationNotice)
            assertFalse(f.model.state.value.libraryMutationConflict)
            assertEquals(0L, f.model.state.value.libraryMutationVersion)

            f.api.partial = true
            f.api.partialCode = code
            f.model.addPlaylistSongs(listOf("regular", "fav"), ids)
            advanceUntilIdle()
            val state = f.model.state.value
            assertEquals(ClientNotice.EXTERNAL_TRACK_BATCH_LIMIT, state.libraryMutationNotice)
            assertEquals(listOf("applied", "failed"), state.libraryMutationResults.map { it.outcome })
            assertFalse(state.libraryMutationConflict)
            assertEquals(0L, state.libraryMutationVersion)
            assertEquals(R.string.ft_listening_external_track_batch_limit,
                clientNoticeMessageRes(checkNotNull(state.libraryMutationNotice)))
        } finally { f.close() }
    }

    @Test fun clearQueueCancelsPendingRestoreWithoutRetiringConnection() = runTest {
        val f = LibraryFixture(this)
        try {
            advanceUntilIdle()
            f.player.play(listOf(librarySong("a")), 0)
            f.model.clearQueue(); advanceUntilIdle()
            assertEquals(1, f.player.clears)
            assertTrue(f.player.state.value.queue.isEmpty())
            assertEquals(ClientScreen.LIBRARY, f.model.state.value.screen)
            assertTrue(f.connections.current!!.network.isActive)
        } finally { f.close() }
    }
}

private fun librarySong(id: String) = Song(id, id, artist = "Singer", durationSeconds = 60.0, audioUrl = "https://music.example/media/$id")

@OptIn(ExperimentalCoroutinesApi::class)
private class LibraryFixture(scope: TestScope, val storage: HistoryStorage? = null) {
    val dispatcher = StandardTestDispatcher(scope.testScheduler)
    val api = LibraryApi()
    val cache = storage?.let(::DiscoveryCache)
    val player = LibraryPlayer()
    val connections = LibraryConnections(ActiveConnection(SessionNetwork(InstanceAddress.parse("https://music.example")), api,
        AuthSession(Account("library-account", "listener", "Listener"), "csrf-fixture", false)))
    val model: ClientViewModel
    init {
        Dispatchers.setMain(dispatcher)
        model = ClientViewModel(connections, player, dispatcher, coverImageProcessor = CoverImageProcessor {
            api.coverCalls += "process"
            byteArrayOf(1, 2, 3)
        }, searchHistoryStore = storage?.let(::SearchHistoryStore), discoveryCache = cache)
    }
    fun close() { model.viewModelScope.cancel(); Dispatchers.resetMain() }
}

private class LibraryApi : AccountApi {
    var regular = PlaylistSummary("regular", "Regular", "regular", revision = 7)
    var favorite = PlaylistSummary("fav", "Favorite", "favorite", revision = 3)
    var entries = listOf(PlaylistSong(librarySong("a")), PlaylistSong(librarySong("missing").copy(audioUrl = "")),
        PlaylistSong(librarySong("b")))
    var favorites = listOf(PlaylistSong(librarySong("starred")))
    var conflict = false
    var partial = false
    var createFailures = 0
    var createError: ApiFailure? = null
    var partialCode = "REVISION_CONFLICT"
    var onUpdate: (() -> Unit)? = null
    var onDetail: (() -> Unit)? = null
    var onUpload: (() -> Unit)? = null
    var metadataWrites = 0
    var deletes = 0
    val createKeys = mutableListOf<String?>()
    val batchRemovals = mutableListOf<List<String>>()
    var savedShelf: List<ShelfItem>? = null
    var shelfExpectedRevision: Long? = null
    val songReads = mutableListOf<Triple<String, Int, String>>()
    val albumReads = mutableListOf<Triple<String, Int, String?>>()
    val coverCalls = mutableListOf<String>()
    var failCover = false
    var randomRequests = 0
    var spotlightRequests = 0
    var randomBatch = listOf(librarySong("random"))
    var randomFailure: ApiFailure? = null
    var unavailableResolutionIds = emptySet<String>()
    val randomExcludes = mutableListOf<List<String>>()
    val songSorts = mutableListOf<String>()
    override fun randomSongs(limit: Int, exclude: List<String>): List<Song> {
        randomRequests++; randomExcludes += exclude
        randomFailure?.let { throw it }
        return randomBatch
    }
    override fun spotlightArtist(exclude: List<String>): SpotlightArtist {
        spotlightRequests++
        return SpotlightArtist("Spotlight", 1, listOf(librarySong("spotlight-song")))
    }
    override fun songs(query: String, offset: Int, language: String, sort: String): SongPage {
        songSorts += sort
        return songs(query, offset, language)
    }
    override fun songs(query: String, offset: Int) = songs(query, offset, "all")
    override fun songs(query: String, offset: Int, language: String): SongPage {
        songReads += Triple(query, offset, language)
        return SongPage(listOf(librarySong("$query-$offset")), offset + 50, offset == 0)
    }
    override fun favorites() = favorites.map { it.song }
    override fun playlists() = listOf(favorite, regular)
    override fun playlist(id: String): PlaylistDetail { onDetail?.invoke(); return if (id == favorite.id) PlaylistDetail(favorite, favorites) else PlaylistDetail(regular, entries) }
    override fun playlistShelf() = PlaylistShelf(15, items = listOf(ShelfItem(favorite.id), ShelfItem(regular.id)))
    override fun createPlaylist(name: String, description: String, songIds: List<String>, idempotencyKey: String?): PlaylistMutationResult {
        createKeys += idempotencyKey
        createError?.let { throw it }
        if (createFailures-- > 0) throw ApiFailure(Failure.NETWORK)
        return PlaylistMutationResult(regular.copy(name = name))
    }
    override fun updatePlaylist(id: String, expectedRevision: Long, name: String?, description: String?): PlaylistMutationResult {
        metadataWrites++; onUpdate?.invoke()
        regular = regular.copy(name = name ?: regular.name, revision = regular.revision + 1)
        return PlaylistMutationResult(regular)
    }
    override fun deletePlaylist(id: String, expectedRevision: Long): PlaylistDeleteResult {
        deletes++
        return PlaylistDeleteResult("applied", id, playlistShelf())
    }
    override fun removePlaylistSongs(id: String, songIds: List<String>, expectedRevision: Long): PlaylistMutationResult {
        batchRemovals += songIds.toList()
        assertEquals(regular.id, id)
        if (conflict) throw ApiFailure(Failure.REQUEST, 409, "REVISION_CONFLICT", details = MusicFailureDetails(playlist = regular))
        assertEquals(regular.revision, expectedRevision)
        entries = entries.filterNot { it.song.id in songIds }
        regular = regular.copy(revision = regular.revision + 1)
        return PlaylistMutationResult(regular, PlaylistDetail(regular, entries))
    }
    override fun removePlaylistSong(id: String, songId: String, expectedRevision: Long): PlaylistMutationResult {
        if (id == regular.id) {
            if (expectedRevision != regular.revision) throw ApiFailure(
                Failure.REQUEST, 409, "REVISION_CONFLICT", details = MusicFailureDetails(playlist = regular),
            )
            entries = entries.filterNot { it.song.id == songId }
            regular = regular.copy(revision = regular.revision + 1)
            return PlaylistMutationResult(regular, PlaylistDetail(regular, entries))
        }
        favorites = favorites.filterNot { it.song.id == songId }
        favorite = favorite.copy(revision = favorite.revision + 1)
        return PlaylistMutationResult(favorite, PlaylistDetail(favorite, favorites))
    }
    override fun addPlaylistSongs(targets: List<PlaylistTarget>, songIds: List<String>): PlaylistAddResult {
        if (partial) return PlaylistAddResult("partial", listOf(
            PlaylistTargetResult(targets[0].playlistId, "applied", addedSongIds = songIds),
            PlaylistTargetResult(targets[1].playlistId, "failed", error = partialCode)), listOf(targets[0].playlistId))
        favorites = (favorites + songIds.map { PlaylistSong(librarySong(it)) }).distinctBy { it.song.id }
        favorite = favorite.copy(revision = favorite.revision + 1)
        return PlaylistAddResult("applied", targets.map { PlaylistTargetResult(it.playlistId, "applied", addedSongIds = songIds) },
            targets.map { it.playlistId })
    }
    override fun updatePlaylistShelf(items: List<ShelfItem>, expectedRevision: Long): ShelfMutationResult {
        savedShelf = items; shelfExpectedRevision = expectedRevision
        return ShelfMutationResult("applied", PlaylistShelf(expectedRevision + 1, items = items))
    }
    override fun albums(offset: Int, language: String) = AlbumPage(emptyList(), 0, false)
    override fun browseAlbums(query: String, offset: Int, language: String, artist: String?): AlbumPage {
        albumReads += Triple(query, offset, artist)
        return AlbumPage(listOf(Album("album-$query-$artist-$offset", "Album", "Singer")), offset + 20, offset == 0)
    }
    override fun album(id: String) = AlbumDetail(Album(id, "Album", "Singer"), listOf(librarySong("album-song")))
    override fun artists(query: String, offset: Int, language: String) = ArtistPage(listOf(Artist("Singer")), 50, false)
    val artistRequests = mutableListOf<String>()
    val artistSourceRequests = mutableListOf<Triple<String, Boolean, String?>>()
    var group: ArtistGroup? = null
    var groups: List<ArtistGroup> = emptyList()
    var groupsRevision = 0L
    var groupConflict = false
    var photoWorkspace = ArtistPhotoWorkspace(0L, managed = true)
    var photoConflict = false
    override fun artistGroups(): ArtistGroupList = ArtistGroupList(groupsRevision, groups)
    override fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        if (groupConflict) throw ApiFailure(Failure.REQUEST, 409, "REVISION_CONFLICT")
        val current = groups.first { it.id == groupId }
        val updated = current.copy(members = current.members + ArtistGroupMember(id = artistId, source = "youtube", name = "New"))
        groups = groups.map { if (it.id == groupId) updated else it }
        groupsRevision = expectedRevision + 1L
        group = updated
        return ArtistGroupMutation(groupsRevision, updated)
    }
    override fun updateArtistGroup(groupId: String, expectedRevision: Long, name: String?, aliases: List<String>?): ArtistGroupMutation {
        if (groupConflict) throw ApiFailure(Failure.REQUEST, 409, "REVISION_CONFLICT")
        val current = groups.first { it.id == groupId }
        val updated = current.copy(name = name ?: current.name, aliases = aliases ?: current.aliases)
        groups = groups.map { if (it.id == groupId) updated else it }
        groupsRevision = expectedRevision + 1L
        group = updated
        return ArtistGroupMutation(groupsRevision, updated)
    }
    override fun artistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace = photoWorkspace
    override fun selectArtistPhoto(artistId: String, candidateId: String, expectedRevision: Long): ArtistPhotoWorkspace {
        if (photoConflict) throw ApiFailure(Failure.REQUEST, 409, "ARTIST_PHOTO_CHANGED")
        return photoWorkspace
    }
    override fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult {
        if (photoConflict) throw ApiFailure(Failure.REQUEST, 409, "ARTIST_PHOTO_CHANGED")
        val photo = photoWorkspace.photo
        return ArtistPhotoAutomaticResult(expectedRevision + 1L, true, photo, "automatic", "updated")
    }
    var musicSources = listOf(MusicSource("local", "本机"), MusicSource("youtube", "YouTube Music", isExternal = true),
        MusicSource("kugou", "酷狗音乐", isExternal = true))
    override fun sources() = musicSources
    override fun artist(id: String, offset: Int, cursor: String?, visit: Boolean, source: String?): ArtistDetail {
        artistRequests += id
        artistSourceRequests += Triple(id, visit, source)
        group?.let { g ->
            val member = g.members.firstOrNull { it.id == id }
            val artist = if (isGroupArtistId(id)) {
                Artist(g.name, id = g.id, canonicalArtistId = g.id, merged = true, sources = g.sources,
                    coverUrl = g.coverUrl, photo = g.photo, photoAttribution = g.photo?.attribution, aliases = g.aliases)
            } else {
                Artist(g.name, id = id, source = member?.source ?: source, canonicalArtistId = g.id,
                    merged = true, sources = g.sources, coverUrl = g.coverUrl, photo = g.photo,
                    photoAttribution = g.photo?.attribution, aliases = g.aliases)
            }
            return ArtistDetail(artist, listOf(librarySong("artist-$offset")), offset + 50, offset == 0,
                members = g.members, aliases = g.aliases, sources = g.sources)
        }
        val canonical = Artist("周杰伦", id = "main-artist", source = "local")
        val artist = when (id) {
            "old-channel" -> canonical.copy(id = id, source = "youtube", canonicalArtistId = canonical.id,
                canonicalSource = "local")
            canonical.id -> canonical
            else -> Artist(id)
        }
        return ArtistDetail(artist, listOf(librarySong("artist-$offset")), offset + 50, offset == 0)
    }
    override fun song(id: String) = librarySong(id)
    override fun resolveSongs(ids: List<String>) = ids.filterNot(unavailableResolutionIds::contains).map(::librarySong)
    override fun imageSlot(purpose: String, targetId: String): ImageSlot {
        if (purpose == "playlist") coverCalls += "slot"
        return ImageSlot(revision = 44)
    }
    override fun uploadPlaylistCover(bytes: ByteArray): UserImage { coverCalls += "upload"; onUpload?.invoke(); return UserImage("draft", "https://music.example/api/account/images/draft", 1024, 1024, bytes.size) }
    override fun setPlaylistCover(id: String, imageId: String?, revision: Long): ImageSlot {
        coverCalls += "apply:$revision"
        if (failCover) throw ApiFailure(Failure.REQUEST, 409, "revision_conflict")
        return ImageSlot(imageId, "https://music.example/api/account/images/draft", revision + 1)
    }
    override fun discardUserImage(id: String) { coverCalls += "discard:$id" }
    override fun changePassword(current: String, replacement: String) = Unit
    override fun logout() = Unit
}

private class LibraryConnections(override var current: ActiveConnection?) : Connections {
    override val invalidations = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 1)
    override val lastOrigin = "https://music.example"
    override suspend fun restore() = current
    override suspend fun login(address: String, username: String, password: String) = current!!
    override suspend fun changePassword(current: String, replacement: String) = Unit
    override suspend fun logout() { current?.network?.retire(); current = null }
}
private class LibraryPlayer : PlaybackGateway {
    override val state = MutableStateFlow(PlaybackSnapshot())
    override val imageLoader: ImageLoader? = null
    var clears = 0
    override suspend fun connect(connection: ActiveConnection) = Unit
    override fun play(songs: List<Song>, index: Int) { state.value = PlaybackSnapshot(songs[index], songs, index, playing = true) }
    override fun clearQueue() { clears++; state.value = PlaybackSnapshot() }
    override fun togglePlay() = Unit
    override fun next() = Unit
    override fun previous() = Unit
    override fun seekTo(positionMs: Long) = Unit
    override fun toggleShuffle() = Unit
    override fun cycleRepeat() = Unit
    override fun select(index: Int) = Unit
    override fun retry() = Unit
    override fun stopAndClear() { state.value = PlaybackSnapshot() }
    override fun release() = Unit
}

private class LibraryMemoryStorage : HistoryStorage {
    val values = mutableMapOf<String, String>()
    var failNextWrite = false
    override fun read(key: String): String? = synchronized(values) { values[key] }
    override fun write(key: String, value: String) {
        synchronized(values) {
            if (failNextWrite) {
                failNextWrite = false
                throw java.io.IOException("Test write failed")
            }
            values[key] = value
        }
    }
    override fun remove(key: String) { synchronized(values) { values.remove(key) } }
}
