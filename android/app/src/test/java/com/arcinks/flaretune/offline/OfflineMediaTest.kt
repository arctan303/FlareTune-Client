package com.arcinks.flaretune.offline

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ByteArrayDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.LyricsCoordinator
import com.arcinks.flaretune.data.LyricRequestLane
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.LibraryItem
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.LibraryItemSource
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.ShelfItem
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongPage
import com.arcinks.flaretune.model.libraryRef
import com.arcinks.flaretune.playback.item
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.first
import okhttp3.Protocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import okio.Buffer
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OfflineMediaTest {
    @get:Rule val folder = TemporaryFolder()
    private val origin = "https://music.example"

    private fun song(id: String, version: String = "first", size: Long = 4) = Song(
        id = id, title = "Title $id", audioUrl = "$origin/media/music/$id.mp3", audioVersion = "\"$version\"", audioSizeBytes = size,
    )

    private fun connection(id: String, api: AccountApi = TestApi(), address: String = origin) = ActiveConnection(
        SessionNetwork(InstanceAddress.parse(address)), api, AuthSession(Account(id, id, id), "csrf", false),
    )

    @Test fun browsingSurvivesColdReadAndSearchesOnlyTheRequestedMetadata() = runBlocking<Unit> {
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val owner = connection("browse-round-trip")
        val anonymous = "https://media.example/video?token=audio-private-grant"
        val cover = "$origin/api/images/track?v=2"
        val track = song("saved-song").copy(title = "Evening Sky", artist = "North Coast", audioUrl = anonymous, coverUrl = cover)
        val external = Song("yt:video", "Night Walk", "City", audioUrl = anonymous, source = "youtube",
            coverUrl = "$origin/api/images/remote?signature=image-private-grant")
        fun proxy(host: InstanceAddress, target: String) = host.endpoint("/media/youtube/image").newBuilder()
            .addQueryParameter("url", target).addQueryParameter("size", "1200").build().toString()
        val ytImage = proxy(owner.network.address, "https://lh3.googleusercontent.com/cover=w120-h120")
        val signedYtImage = proxy(owner.network.address, "https://i.ytimg.com/vi/public/hqdefault.jpg?signature=embedded-private-grant")
        val foreignProxy = proxy(InstanceAddress.parse("https://foreign.example"), "https://lh3.googleusercontent.com/cover=w120-h120")
        val discovery = listOf(external, external.copy(id = "yt:covered", title = "Public art", coverUrl = ytImage),
            external.copy(id = "yt:signed", title = "Signed art", coverUrl = signedYtImage),
            external.copy(id = "yt:foreign", title = "Foreign art", coverUrl = foreignProxy))
        val playlist = PlaylistSummary("legacy", "Evening Mix", "regular", songCount = 2, revision = 3, previewCovers = listOf(ytImage))
        val album = Album("album", "Evening Album", "City", knownTrackCount = null)
        val artist = Artist("Evening Artist", knownSongCount = null, knownAlbumCount = null)
        val personal = PersonalLibrary(5, listOf(
            LibraryItem(artist.libraryRef(), artist.name, null, null, 2),
            LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, playlist.id), playlist.name, null, null, 1),
            LibraryItem(album.libraryRef(), album.title, album.artist, null, 3),
        ))
        val shelf = PlaylistShelf(4, items = listOf(ShelfItem(playlist.id)))
        store(owner).write(OfflineIndex(playlists = listOf(PlaylistDetail(playlist,
            listOf(PlaylistSong(external, 0), PlaylistSong(track, 1))))))
        try {
            repo.attach(owner)
            assertNull(repo.readBrowsing(owner).playlists)
            assertEquals(listOf(external.id, track.id), repo.readBrowsing(owner).playlistDetails.single().songIds)
            repo.updateBrowsing(owner) { before -> before.copy(
                playlists = listOf(playlist), playlistShelf = shelf, personalLibrary = personal,
                homeLibrarySongs = listOf(track), continueListeningSongs = listOf(track), discoverySongs = discovery,
                albumDetails = mapOf(album.id to AlbumDetail(album, listOf(external, track))),
                artistDetails = mapOf(artist.libraryRef().key to ArtistDetail(artist, listOf(track), 50, false, albums = listOf(album))),
                searchSongs = listOf(external), languageCounts = mapOf("en" to 2), songsByLanguage = mapOf("en" to listOf(track)),
            ) }
            repo.detach()
            val cold = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            cold.attach(owner)
            try {
                val saved = cold.readBrowsing(owner)
                assertEquals(personal, saved.personalLibrary)
                assertEquals(shelf, saved.playlistShelf)
                assertEquals(listOf(playlist), saved.playlists)
                assertEquals(listOf(external.id, track.id), saved.playlistDetails.single().songIds)
                assertEquals(listOf(track.id), saved.continueListeningSongs.map { it.id })
                assertEquals(cover, saved.homeLibrarySongs.single().coverUrl)
                assertEquals(listOf(null, ytImage, null, null), saved.discoverySongs.map { it.coverUrl })
                assertEquals(listOf(ytImage), saved.playlistDetails.single().playlist.previewCovers)
                assertEquals(mapOf("en" to 2), saved.languageCounts)
                assertEquals(listOf(track.id), saved.search("evening north").songs.map { it.id })
                assertEquals(listOf(playlist), saved.search("evening").playlists)
                assertEquals(listOf(album), saved.search("evening").albums)
                assertEquals(listOf(artist), saved.search("evening").artists)
                assertEquals(OfflineBrowsingSearch(), saved.search("unrelated previous query"))
                assertEquals(listOf(external.id), saved.search("night").songs.map { it.id })
                assertTrue(saved.search("night").songs.none { it.canPlay })
                assertTrue(saved.albumDetails.getValue(album.id).songs.none { it.canPlay })
                assertEquals(listOf(track.id), saved.songsByLanguage.getValue("en").map { it.id })
                val disk = store(owner).directory.resolve("browsing.json").readText()
                assertFalse(disk.contains("private-grant"))
                assertFalse(disk.contains("foreign.example"))
                assertFalse(disk.contains("csrf"))
            } finally { cold.detach() }
        } finally { repo.detach() }
    }

    @Test fun completeLibraryReplacesOrderWhileFailedDetailRetainsMembersAndConfirmedEmptyPrunes() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = BrowseTestApi()
        val owner = connection("browse-refresh", api)
        val playlist = PlaylistSummary("p", "Favorite", "favorite", songCount = 2, revision = 1)
        val first = song("first")
        val second = song("second")
        val album = Album("saved-album", "Saved album", "Artist")
        val artist = Artist("Saved artist")
        val albumItem = LibraryItem(album.libraryRef(), album.title, album.artist, null, 1)
        val artistItem = LibraryItem(artist.libraryRef(), artist.name, null, null, 2)
        val playlistItem = LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, playlist.id), playlist.name, null, null, 3)
        api.summaries = { listOf(playlist) }
        api.personal = PersonalLibrary(1, listOf(albumItem, playlistItem, artistItem))
        api.loadPlaylist = { PlaylistDetail(playlist, listOf(PlaylistSong(second, 0, 2), PlaylistSong(first, 1, 1))) }
        api.loadAlbum = { AlbumDetail(album, listOf(first)) }
        api.loadArtist = { ArtistDetail(artist, listOf(second), 50, false) }
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            val refetched = repo.refreshLibrary(owner, verifyAudioVersions = false)
            assertTrue(refetched.playlists)
            assertEquals(listOf(second.audioUrl, first.audioUrl), refetched.favoriteDetail?.entries?.map { it.song.audioUrl })
            val original = repo.readBrowsing(owner)
            assertEquals(listOf(albumItem, playlistItem, artistItem), original.personalLibrary?.items)
            assertEquals(listOf(second.id, first.id), original.playlistDetails.single().songIds)
            assertTrue(original.playlistDetails.single().entries.all { it.song.audioUrl.isBlank() })
            assertTrue(store(owner).read().playlists.single().entries.all { it.song.audioUrl.isBlank() })
            assertEquals(album, original.albumDetails.getValue(album.id).album)
            assertEquals(artist, original.artistDetails.getValue(artist.libraryRef().key).artist)

            api.summaries = { listOf(playlist.copy(revision = 2)) }
            api.personal = PersonalLibrary(2, listOf(artistItem, playlistItem, albumItem))
            api.loadPlaylist = { throw ApiFailure(Failure.NETWORK) }
            assertFalse(repo.refreshLibrary(owner, verifyAudioVersions = false).playlists)
            val partial = repo.readBrowsing(owner)
            assertEquals(listOf(artistItem, playlistItem, albumItem), partial.personalLibrary?.items)
            assertEquals(original.playlistDetails, partial.playlistDetails)

            api.summaries = { throw ApiFailure(Failure.NETWORK) }
            assertTrue(repo.refreshLibrary(owner, verifyAudioVersions = false).temporarilyUnavailable)
            assertEquals(partial, repo.readBrowsing(owner))

            api.summaries = { emptyList() }
            api.personal = PersonalLibrary(3, emptyList())
            assertTrue(repo.refreshLibrary(owner, verifyAudioVersions = false).playlists)
            val emptied = repo.readBrowsing(owner)
            assertEquals(emptyList<PlaylistSummary>(), emptied.playlists)
            assertEquals(PersonalLibrary(3, emptyList()), emptied.personalLibrary)
            assertTrue(emptied.playlistDetails.isEmpty())
            assertTrue(store(owner).read().playlists.isEmpty())
            assertEquals(0, api.audioOrLyricCalls.get())
        } finally { repo.detach() }
    }

    @Test fun completePlaylistListConfirmsRemoteDeletionDespiteFailedShelfAndMixedReads() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = BrowseTestApi()
        val owner = connection("browse-remote-deletion", api)
        val removed = PlaylistSummary("remote-deleted", "Deleted remotely", "regular", revision = 2)
        val kept = PlaylistSummary("kept", "Kept mix", "regular", revision = 1)
        val previousDetail = PlaylistDetail(removed, emptyList())
        val keptDetail = PlaylistDetail(kept, emptyList())
        val shelf = PlaylistShelf(4, items = listOf(ShelfItem(removed.id), ShelfItem("shelf-only"), ShelfItem(kept.id)))
        val album = Album(removed.id, "Saved album", "Artist")
        val albumItem = LibraryItem(album.libraryRef(), album.title, album.artist, null, 1)
        fun playlistItem(id: String) = LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, id), id, null, null, 2)
        val library = PersonalLibrary(9, listOf(playlistItem(removed.id), albumItem, playlistItem("mixed-only"), playlistItem(kept.id)))
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            repo.savePlaylist(previousDetail, owner, cacheCovers = false)
            repo.savePlaylist(keptDetail, owner, cacheCovers = false)
            repo.updateBrowsing(owner) { it.copy(
                playlists = listOf(removed, kept), playlistShelf = shelf, personalLibrary = library,
                albumDetails = mapOf(album.id to AlbumDetail(album, emptyList())),
            ) }
            val previous = repo.readBrowsing(owner)
            api.summaries = { throw ApiFailure(Failure.INVALID_RESPONSE) }
            assertFalse(repo.refreshLibrary(owner, verifyAudioVersions = false).summariesUpdated)
            assertEquals(previous, repo.readBrowsing(owner))

            api.summaries = { listOf(kept) }
            api.loadPlaylist = { keptDetail }
            api.loadShelf = { throw ApiFailure(Failure.NETWORK) }
            api.loadPersonal = { throw ApiFailure(Failure.NETWORK) }
            val partial = repo.refreshLibrary(owner, verifyAudioVersions = false)
            assertFalse(partial.playlists)
            assertTrue(partial.summariesUpdated)
            val updated = repo.readBrowsing(owner)
            assertEquals(listOf(kept), updated.playlists)
            assertEquals(listOf(keptDetail), updated.playlistDetails)
            assertEquals(shelf.copy(items = listOf(ShelfItem(kept.id))), updated.playlistShelf)
            assertEquals(library.copy(items = listOf(albumItem, playlistItem(kept.id))), updated.personalLibrary)
            assertEquals(setOf(removed.id, "shelf-only", "mixed-only"), updated.deletedPlaylistIds)
            assertTrue(updated.search("Deleted remotely").playlists.isEmpty())
            assertEquals(listOf(keptDetail), store(owner).read().playlists)
            repo.savePlaylist(previousDetail, owner, cacheCovers = false)
            assertEquals(updated, repo.readBrowsing(owner))

            repo.detach()
            val cold = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            cold.attach(owner)
            try { assertEquals(updated, cold.readBrowsing(owner)) } finally { cold.detach() }
        } finally { repo.detach() }
    }

    @Test fun completeEmptyListStartedBeforeAConfirmedCreateCannotRetireIt() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = BrowseTestApi()
        val owner = connection("browse-create-during-summary", api)
        val created = PlaylistDetail(PlaylistSummary("created", "Created while reading", "regular"), emptyList())
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        api.summaries = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            emptyList()
        }
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            val ongoing = async(Dispatchers.IO) { repo.refreshLibrary(owner, verifyAudioVersions = false) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                repo.savePlaylist(created, owner, cacheCovers = false)
            } finally { release.countDown() }
            assertFalse(ongoing.await().summariesUpdated)
            val saved = repo.readBrowsing(owner)
            assertEquals(listOf(created), saved.playlistDetails)
            assertTrue(saved.deletedPlaylistIds.isEmpty())
        } finally {
            release.countDown()
            repo.detach()
        }
    }

    @Test fun playlistMemberAndCoverRevisionsPersistIndependentlyInBothSnapshots() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = BrowseTestApi()
        val owner = connection("browse-playlist-cover-revisions", api)
        val older = PlaylistSummary("p", "First members", "regular", songCount = 1, revision = 3,
            customCoverUrl = "$origin/api/images/cover-1", coverRevision = 1)
        val covered = older.copy(customCoverUrl = "$origin/api/images/cover-2", coverRevision = 2)
        val latestMembers = older.copy(name = "Latest members", revision = 4)
        val firstSong = PlaylistSong(song("first"))
        val latestSong = PlaylistSong(song("latest"))
        val browsingStore = OfflineBrowsingStore(store(owner).directory, owner.network.address)
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            repo.updateBrowsing(owner) { it.copy(playlists = listOf(older)) }
            repo.savePlaylist(PlaylistDetail(covered, listOf(firstSong)), owner, cacheCovers = false)
            repo.savePlaylist(PlaylistDetail(older, listOf(firstSong)), owner, cacheCovers = false)
            repo.updateBrowsing(owner) { it.copy(playlists = listOf(older)) }
            assertEquals(listOf(covered), browsingStore.read().playlists)
            assertEquals(covered, store(owner).read().playlists.single().playlist)

            // The summary has newer members while the lagging detail carries a newer cover clear.
            api.summaries = { listOf(latestMembers) }
            api.loadPlaylist = { PlaylistDetail(older.copy(customCoverUrl = null, coverRevision = 3), listOf(firstSong)) }
            val refreshed = repo.refreshLibrary(owner, verifyAudioVersions = false)
            assertTrue(refreshed.summariesUpdated)
            assertFalse(refreshed.playlists)
            val newest = latestMembers.copy(customCoverUrl = null, coverRevision = 3)
            assertEquals(listOf(newest), browsingStore.read().playlists)
            val oldDetail = store(owner).read().playlists.single()
            assertEquals(3L, oldDetail.playlist.revision)
            assertEquals(3L, oldDetail.playlist.coverRevision)
            assertNull(oldDetail.playlist.customCoverUrl)
            assertEquals(listOf(firstSong.song.id), oldDetail.songIds)

            // Later members arrive with an older cover. A cold read keeps the newer clear.
            repo.savePlaylist(PlaylistDetail(latestMembers.copy(customCoverUrl = covered.customCoverUrl, coverRevision = 2),
                listOf(latestSong)), owner, cacheCovers = false)
            repo.updateBrowsing(owner) { it.copy(playlists = listOf(older.copy(customCoverUrl = null, coverRevision = 4))) }
            val latest = newest.copy(coverRevision = 4)
            repo.detach()
            val cold = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            cold.attach(owner)
            try {
                val restored = cold.readBrowsing(owner)
                assertEquals(listOf(latest), restored.playlists)
                assertEquals(latest, restored.playlistDetails.single().playlist)
                assertEquals(listOf(latestSong.song.id), restored.playlistDetails.single().songIds)
                assertEquals(latest, store(owner).read().playlists.single().playlist)
            } finally { cold.detach() }
        } finally { repo.detach() }
    }

    @Test fun overlappingLibraryReadsShareWorkAndAReboundOwnerRejectsTheLateResponse() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = BrowseTestApi()
        val owner = connection("browse-owner", api)
        val another = connection("browse-other")
        val sameIdDifferentInstance = connection("browse-owner", address = "https://other.example")
        val legacy = PlaylistSummary("p", "Private playlist", "regular", revision = 1)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val lateStarted = CountDownLatch(1)
        val lateRelease = CountDownLatch(1)
        val reads = AtomicInteger()
        api.summaries = {
            reads.incrementAndGet()
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            listOf(legacy)
        }
        api.loadPlaylist = { PlaylistDetail(legacy, emptyList()) }
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            withContext(Dispatchers.IO) {
                val first = async(start = CoroutineStart.UNDISPATCHED) { repo.refreshLibrary(owner, verifyAudioVersions = false) }
                assertTrue(started.await(5, TimeUnit.SECONDS))
                val second = async(start = CoroutineStart.UNDISPATCHED) { repo.refreshLibrary(owner, verifyAudioVersions = false) }
                release.countDown()
                assertTrue(first.await().playlists)
                assertTrue(second.await().playlists)
            }
            assertEquals(1, reads.get())
            assertTrue(repo.readBrowsing(owner).personalLibraryUnsupported)
            api.summaries = {
                lateStarted.countDown()
                check(lateRelease.await(5, TimeUnit.SECONDS))
                emptyList()
            }
            val late = async(Dispatchers.IO) { repo.refreshLibrary(owner, verifyAudioVersions = false) }
            try {
                assertTrue(lateStarted.await(5, TimeUnit.SECONDS))
                repo.attach(another)
                assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(owner))
                assertFalse(repo.updateBrowsing(owner) { it.copy(playlists = emptyList()) })
                assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(another))
                repo.attach(sameIdDifferentInstance)
                assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(sameIdDifferentInstance))
                repo.attach(owner)
            } finally { lateRelease.countDown() }
            assertFalse(late.await().playlists)
            assertEquals(listOf(legacy), repo.readBrowsing(owner).playlists)
            repo.detach()
            assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(owner))
            repo.revoke(HistoryIdentity(origin, owner.auth.account.id))
            val offline = connection(owner.auth.account.id).also { it.network.setOnlineVerified(false) }
            repo.attach(offline)
            assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(offline))
        } finally {
            release.countDown()
            lateRelease.countDown()
            repo.detach()
        }
    }

    @Test fun offlineRefreshCannotRemoveANewSnapshotOrRestoreADeletedPlaylist() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val deleted = PlaylistDetail(PlaylistSummary("deleted", "Deleted playlist", "regular"), emptyList())
        val added = PlaylistDetail(PlaylistSummary("added", "New playlist", "regular"), emptyList())
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val api = TestApi(library = listOf(deleted))
        val owner = connection("playlist-refresh-race", api)
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            repo.savePlaylist(deleted, owner)
            api.onPlaylist = {
                started.countDown()
                check(release.await(5, TimeUnit.SECONDS))
            }
            val refresh = async(Dispatchers.IO) { repo.refreshLibrary(owner) }
            try {
                assertTrue(started.await(5, TimeUnit.SECONDS))
                repo.savePlaylist(added, owner)
                repo.removePlaylist(owner, deleted.playlist.id)
            } finally { release.countDown() }
            val result = refresh.await()
            assertFalse(result.playlists)
            assertTrue(result.audioVersions)
            assertEquals(listOf(added), store(owner).read().playlists)
        } finally {
            release.countDown()
            repo.detach()
        }
    }

    @Test fun confirmedPlaylistDeletionSurvivesQueuedWritesAndAnUnprunedLegacyIndex() = runBlocking<Unit> {
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val owner = connection("browse-deletion")
        val other = connection("browse-deletion-other")
        val deleted = PlaylistSummary("deleted", "Deleted mix", "regular", revision = 2)
        val kept = PlaylistSummary("kept", "Kept mix", "regular", revision = 1)
        val oldDetail = PlaylistDetail(deleted, emptyList())
        val keptDetail = PlaylistDetail(kept, emptyList())
        val oldShelf = PlaylistShelf(7, items = listOf(ShelfItem(deleted.id), ShelfItem(kept.id)))
        val confirmedShelf = PlaylistShelf(8, items = listOf(ShelfItem(kept.id)))
        val playlistItem = LibraryItem(LibraryItemRef(LibraryItemKind.PLAYLIST, LibraryItemSource.LOCAL, deleted.id), deleted.name, null, null, 1)
        val albumItem = LibraryItem(Album(deleted.id, "Same ID album", "Artist").libraryRef(), "Same ID album", null, null, 2)
        val oldLibrary = PersonalLibrary(5, listOf(playlistItem, albumItem))
        try {
            repo.attach(owner)
            repo.savePlaylist(oldDetail, owner)
            repo.savePlaylist(keptDetail, owner)
            repo.updateBrowsing(owner) { it.copy(playlists = listOf(deleted, kept), playlistShelf = oldShelf, personalLibrary = oldLibrary) }
            repo.removePlaylist(owner, deleted.id, confirmedShelf)

            // Neither an already fetched detail nor a queued catalog write can restore the deleted row.
            repo.savePlaylist(oldDetail, owner)
            repo.updateBrowsing(owner) { it.copy(playlists = listOf(deleted, kept), playlistShelf = oldShelf, personalLibrary = oldLibrary) }
            val saved = repo.readBrowsing(owner)
            assertEquals(listOf(kept), saved.playlists)
            assertEquals(listOf(keptDetail), saved.playlistDetails)
            assertEquals(confirmedShelf, saved.playlistShelf)
            assertEquals(listOf(albumItem), saved.personalLibrary?.items)
            assertEquals(listOf(keptDetail), store(owner).read().playlists)

            repo.attach(other)
            repo.savePlaylist(oldDetail, other)
            repo.removePlaylist(owner, deleted.id, confirmedShelf)
            assertEquals(listOf(oldDetail), repo.readBrowsing(other).playlistDetails)
            assertEquals(OfflineBrowsingSnapshot(), repo.readBrowsing(owner))
            repo.detach()

            // Simulate a restart after the browse commit but before the older media file was pruned.
            store(owner).write(OfflineIndex(playlists = listOf(oldDetail, keptDetail)))
            val cold = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            cold.attach(owner)
            try {
                assertEquals(saved, cold.readBrowsing(owner))
                val projected = withTimeout(5_000) { cold.state.first { it.playlists.isNotEmpty() } }
                assertEquals(listOf(kept.id), projected.playlists.map { it.playlist.id })
            } finally { cold.detach() }
        } finally { repo.detach() }
    }

    @Test fun calibrationReplacesOnlyTheSameOwnersDownloadedRecordingLyrics() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val track = song("calibrated", "current")
        val previous = song("calibrated", "old")
        val owner = connection("timeline-owner")
        val nextOwner = connection("different-owner")
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1")
            .resolve(OfflineMediaRepository.identityKey(HistoryIdentity(origin, owner.auth.account.id))))
        val original = LyricDocument(lines = listOf(LyricLine("Line", timeSeconds = 2.0)))
        val adjusted = original.copy(lines = listOf(LyricLine("Line", timeSeconds = 2.2)), resultRef = "network-only")
        store.write(OfflineIndex(downloads = mapOf(track.id to DownloadRecord(track,
            OfflineDownloadStatus.COMPLETE, OfflineLyricsStatus.COMPLETE, "old-reference", original,
            completedBytes = 4, previousSong = previous, previousLyrics = original))))
        owner.network.setOnlineVerified(false)
        nextOwner.network.setOnlineVerified(false)
        repo.attach(owner)
        try {
            repo.saveCalibratedLyrics(owner, track, adjusted)
            assertEquals(adjusted.lines, repo.savedLyrics(owner, track)?.lines)
            assertEquals(original.lines, repo.savedLyrics(owner, previous)?.lines)
            val stored = store.read().downloads.getValue(track.id)
            assertEquals(4L, stored.completedBytes)
            assertNull(stored.lyricsReference)
            assertNull(stored.lyrics?.resultRef)

            repo.attach(nextOwner)
            repo.saveCalibratedLyrics(owner, track, original)
            assertNull(repo.savedLyrics(nextOwner, track))
            assertEquals(adjusted.lines, store.read().downloads.getValue(track.id).lyrics?.lines)
        } finally {
            repo.detach()
        }
    }

    @Test fun completeMediaIsScopedToOwnerAndValidatedEvenOnAnAlreadyOpenSource() {
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val source = song("one")
        val key = requireNotNull(OfflineMediaRepository.localMediaUri(source))
        val a = connection("account-a")
        val b = connection("account-b")
        val ownerA = HistoryIdentity(origin, a.auth.account.id)
        val ownerB = HistoryIdentity(origin, b.auth.account.id)
        assertNotEquals(OfflineMediaRepository.identityKey(ownerA), OfflineMediaRepository.identityKey(ownerB))
        assertNotEquals(OfflineMediaRepository.identityKey(ownerA), OfflineMediaRepository.identityKey(ownerA.copy(origin = "https://other.example")))
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(ownerA)))
        assertTrue(store.downloads.mkdirs())
        store.complete(key).writeBytes(byteArrayOf(1, 2, 3, 4))
        store.write(OfflineIndex(downloads = mapOf(source.id to DownloadRecord(source, OfflineDownloadStatus.COMPLETE, completedBytes = 4))))
        val spec = DataSpec.Builder().setUri(Uri.parse(key)).setPosition(1).setLength(2).build()
        val upstream = DataSource.Factory { error("Unexpected network") }

        a.network.setOnlineVerified(false)
        repo.attach(a)
        val oldReader = repo.playbackDataSource(a, upstream) { true }.createDataSource()
        assertEquals(2L, oldReader.open(spec))
        val bytes = ByteArray(2)
        assertEquals(1, oldReader.read(bytes, 0, 1))
        assertEquals(2.toByte(), bytes[0])
        repo.attach(b)
        assertThrows(IOException::class.java) { oldReader.read(bytes, 1, 1) }
        oldReader.close()
        val noFile = repo.playbackDataSource(b, upstream) { true }.createDataSource()
        assertThrows(IOException::class.java) { noFile.open(spec) }
        noFile.close()
        repo.attach(a)
        repo.revoke(ownerA)
        assertThrows(IOException::class.java) { repo.playbackDataSource(a, upstream) { true }.createDataSource().open(spec) }
        assertTrue(store.complete(key).exists())
    }

    @Test fun savedPlaylistKeepsOrderAndPrivateDownloadStateSurvivesProcessRestart() {
        val store = OfflineStore(folder.newFolder())
        val original = song("first")
        val newer = song("first", "replacement", 6)
        val unsupported = song("yt:other").copy(source = "youtube")
        val detail = PlaylistDetail(PlaylistSummary("p", "Ordered", "normal"), listOf(
            PlaylistSong(unsupported, 0), PlaylistSong(original, 10),
        ))
        val record = DownloadRecord(newer, OfflineDownloadStatus.DOWNLOADING, OfflineLyricsStatus.PENDING, "pending-ref",
            LyricDocument(lines = listOf(LyricLine("Original", "Translation", 0.0))), mobileOnce = true,
            previousSong = original, previousBytes = 4)
        store.write(OfflineIndex(downloads = mapOf(newer.id to record), playlists = listOf(detail)))
        val read = OfflineStore(store.directory).read()
        assertEquals(listOf("yt:other", "first"), read.playlists.single().songIds)
        assertTrue(read.playlists.single().entries.none { it.song.canPlay })
        val saved = read.downloads.getValue(newer.id)
        assertEquals(OfflineDownloadStatus.QUEUED, saved.status)
        assertEquals(OfflineLyricsStatus.PENDING, saved.lyricsStatus)
        assertEquals("pending-ref", saved.lyricsReference)
        assertEquals("Translation", saved.lyrics!!.lines.single().translation)
        assertEquals(original.audioVersion, saved.previousSong?.audioVersion)
        assertFalse(saved.mobileOnce)
        assertNull(OfflineMediaRepository.localMediaUri(unsupported))
        assertNotEquals(OfflineMediaRepository.localMediaUri(newer), OfflineMediaRepository.localMediaUri(original))
    }

    @Test fun unresolvedQueueAddressNeverOpensUpstreamOrReadsFromTheLocalPartition() {
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val connection = connection("pending-owner")
        val video = song("yt:abcdefghijk").copy(source = "youtube",
            audioUrl = "$origin/media/youtube/audio/abcdefghijk")
        val pending = Uri.Builder().scheme("flaretune").authority("pending").appendPath(video.id).build()
        val upstream = DataSource.Factory { error("Unexpected upstream request") }
        try {
            repo.attach(connection)
            val factory = repo.playbackDataSource(connection, upstream) { connection.network.isActive }
            for (online in listOf(false, true)) {
                connection.network.setOnlineVerified(online)
                val dataSource = factory.createDataSource()
                assertThrows(PendingPlaybackSourceException::class.java) { dataSource.open(DataSpec(pending)) }
                dataSource.close()
            }
            val malformed = factory.createDataSource()
            assertThrows(IOException::class.java) {
                malformed.open(DataSpec(pending.buildUpon().appendPath("extra").build()))
            }.also { assertFalse(it is PendingPlaybackSourceException) }
            malformed.close()
            assertNull(OfflineMediaRepository.mediaKey(video))
        } finally {
            repo.detach()
            connection.network.retire()
        }
    }

    @Test fun rangeResponseMustMatchBothVersionAndRequestedBytes() {
        val downloader = OfflineDownloadQueue()
        val request = Request.Builder().url(song("song").audioUrl).build()
        val good = Response.Builder().request(request).protocol(Protocol.HTTP_2).code(206).message("Partial")
            .header("ETag", "\"first\"").header("Content-Range", "bytes 1-3/4").header("Content-Length", "3").build()
        assertEquals(1L, downloader.verifyResponse(good, "\"first\"", 1L, 4L))
        assertThrows(IOException::class.java) { downloader.verifyResponse(good, "\"replacement\"", 1L, 4L) }
        assertThrows(IOException::class.java) { downloader.verifyResponse(good, "\"first\"", 2L, 4L) }
        assertThrows(IOException::class.java) { downloader.verifyResponse(good, "\"first\"", 1L, 5L) }
    }

    @Test fun streamCacheReusesCompleteBytesAndKeepsSourceVersionsApart() {
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val connection = connection("stream-owner")
        val original = song("cache")
        val replacement = song("cache", "replacement")
        val key = requireNotNull(OfflineMediaRepository.mediaKey(original))
        var networkOpens = 0
        var serverVersion = requireNotNull(original.audioVersion)
        var serverBytes = byteArrayOf(1, 2, 3, 4)
        val upstream = DataSource.Factory {
            val data = ByteArrayDataSource(serverBytes)
            object : DataSource by data {
                override fun open(dataSpec: DataSpec): Long {
                    networkOpens++
                    assertEquals(serverVersion, dataSpec.httpRequestHeaders["If-Match"])
                    return data.open(dataSpec)
                }
                override fun getResponseHeaders(): Map<String, List<String>> = mapOf("ETag" to listOf(serverVersion))
            }
        }
        fun read(url: String, fileKey: String): ByteArray {
            val data = repo.playbackDataSource(connection, upstream) { true }.createDataSource()
            val result = ByteArray(4)
            try {
                assertEquals(4L, data.open(DataSpec.Builder().setUri(url).setKey(fileKey).build()))
                var count = 0
                while (count < result.size) {
                    val got = data.read(result, count, result.size - count)
                    assertTrue(got > 0)
                    count += got
                }
            } finally { data.close() }
            return result
        }
        repo.attach(connection)
        assertArrayEquals(serverBytes, read(original.audioUrl, key))
        assertArrayEquals(serverBytes, read(original.audioUrl, key))
        assertEquals(1, networkOpens)
        assertArrayEquals(serverBytes, read(key, key))
        assertEquals(1, networkOpens)
        serverVersion = requireNotNull(replacement.audioVersion)
        serverBytes = byteArrayOf(5, 6, 7, 8)
        assertArrayEquals(serverBytes, read(replacement.audioUrl, requireNotNull(OfflineMediaRepository.mediaKey(replacement))))
        assertEquals(2, networkOpens)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), read(key, key))
        assertEquals(2, networkOpens)
    }

    @Test fun versionlessPlaybackCachesStrongEtagAndReplaysWithoutMediaBody() = runBlocking<Unit> {
        withMediaHost { host, owner ->
            val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            val tracks = listOf("old", "unversioned").associateWith { id ->
                song(id).copy(audioUrl = host.url("/media/$id.mp3").toString(), audioVersion = null, audioSizeBytes = null)
            }
            val legacy = tracks.getValue("old")
            val weak = tracks.getValue("unversioned")
            try {
                repo.attach(owner)
                val factory = repo.playbackDataSource(owner, OkHttpDataSource.Factory(owner.network.mediaClient)) { true }
                val spec = playbackSpec(legacy)
                host.enqueue(MockResponse().setHeader("ETag", "\"a\"").setHeader("Content-Length", "4"))
                host.enqueue(MockResponse().setBody("ABCD").setHeader("ETag", "\"a\""))
                assertArrayEquals("ABCD".toByteArray(), readSource(factory, spec))
                factory.rememberSong(legacy, spec.key)
                val cached = withTimeout(5_000) { repo.state.first { it.playableSongs.any { it.id == legacy.id } } }
                assertEquals("\"a\"", cached.playableSongs.single().audioVersion)
                assertEquals("HEAD", host.nextRequest().method)
                assertEquals("\"a\"", host.nextRequest().getHeader("If-Match"))
                assertArrayEquals("ABCD".toByteArray(), readSource(factory, spec))

                // A new queue occurrence checks current metadata but needs zero new body bytes for the same version.
                host.enqueue(MockResponse().setHeader("ETag", "\"a\"").setHeader("Content-Length", "4"))
                assertArrayEquals("ABCD".toByteArray(), readSource(factory, playbackSpec(legacy)))
                assertEquals("HEAD", host.nextRequest().method)
                assertEquals(3, host.requestCount)

                host.enqueue(MockResponse().setHeader("ETag", "\"b\"").setHeader("Content-Length", "4"))
                host.enqueue(MockResponse().setBody("WXYZ").setHeader("ETag", "\"b\""))
                assertArrayEquals("WXYZ".toByteArray(), readSource(factory, playbackSpec(legacy)))
                assertEquals("HEAD", host.nextRequest().method)
                assertEquals("\"b\"", host.nextRequest().getHeader("If-Match"))
                factory.retainPlaybackOccurrences { setOf(requireNotNull(spec.key)) }
                assertArrayEquals("ABCD".toByteArray(), readSource(factory, spec))

                host.enqueue(MockResponse().setHeader("ETag", "W/\"weak\""))
                host.enqueue(MockResponse().setBody("RAW!"))
                val weakSpec = playbackSpec(weak)
                assertArrayEquals("RAW!".toByteArray(), readSource(factory, weakSpec))
                factory.rememberSong(weak, weakSpec.key)
                assertEquals("HEAD", host.nextRequest().method)
                assertNull(host.nextRequest().getHeader("If-Match"))
                assertEquals(4L, store(owner).read().songs.values.single().audioSizeBytes)
                assertNull(store(owner).read().songs.values.firstOrNull { it.id == weak.id })
            } finally { repo.detach() }
        }
    }

    private enum class ProbeRace { DIRECT, RETAINED, REMOVED, CLOSED, REVOKED, SWITCHED }

    @Test fun delayedLegacyHeadCanPinOnlyWhileItsPlaybackOccurrenceAndAuthorityRemain() = runBlocking<Unit> {
        for (race in ProbeRace.entries) withMediaHost { host, owner ->
            val probeStarted = CompletableDeferred<Unit>()
            val probeReply = CountDownLatch(1)
            host.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = when (request.method) {
                    "HEAD" -> {
                        probeStarted.complete(Unit)
                        if (probeReply.await(5, TimeUnit.SECONDS))
                            MockResponse().setHeader("ETag", "\"pinned\"").setHeader("Content-Length", "4")
                        else MockResponse().setResponseCode(503)
                    }
                    "GET" -> MockResponse().setBody("LIVE").setHeader("ETag", "\"pinned\"")
                    else -> MockResponse().setResponseCode(405)
                }
            }
            val legacy = song("delayed").copy(audioUrl = host.url("/media/delayed.mp3").toString(), audioVersion = null, audioSizeBytes = null)
            val spec = playbackSpec(legacy)
            val stillCurrent = AtomicBoolean(true)
            val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            val other = connection("other-media-owner")
            repo.attach(owner)
            val upstream = OkHttpDataSource.Factory(owner.network.mediaClient)
            val factory = repo.playbackDataSource(owner, upstream, stillCurrent::get)
            try {
                val read = async(Dispatchers.IO) { runCatching { readSource(factory, spec) } }
                try {
                    withTimeout(5_000) { probeStarted.await() }
                    when (race) {
                        ProbeRace.DIRECT -> Unit
                        ProbeRace.RETAINED -> factory.retainPlaybackOccurrences { setOf(requireNotNull(spec.key)) }
                        ProbeRace.REMOVED -> factory.retainPlaybackOccurrences { emptySet() }
                        ProbeRace.CLOSED -> factory.close()
                        ProbeRace.REVOKED -> stillCurrent.set(false)
                        ProbeRace.SWITCHED -> repo.attach(other)
                    }
                } finally { probeReply.countDown() }
                val result = withTimeout(5_000) { read.await() }
                assertEquals("HEAD", host.nextRequest().method)
                if (race == ProbeRace.DIRECT || race == ProbeRace.RETAINED) {
                    assertArrayEquals("LIVE".toByteArray(), result.getOrThrow())
                    assertEquals("\"pinned\"", host.nextRequest().getHeader("If-Match"))
                    assertArrayEquals("LIVE".toByteArray(), readSource(factory, spec))
                    assertEquals(race.name, 2, host.requestCount)
                } else {
                    assertTrue(race.name, result.exceptionOrNull() is IOException)
                    assertEquals(race.name, 1, host.requestCount)
                    factory.rememberSong(legacy, spec.key)
                    assertTrue(store(owner).read().songs.isEmpty())
                    assertTrue(store(other).read().songs.isEmpty())
                }
                if (race == ProbeRace.CLOSED) {
                    assertThrows(IOException::class.java) { readSource(factory, spec) }
                    repo.playbackDataSource(owner, upstream) { true }.use { fresh ->
                        assertArrayEquals("LIVE".toByteArray(), readSource(fresh, playbackSpec(legacy)))
                    }
                    assertEquals(3, host.requestCount)
                }
            } finally {
                factory.close()
                repo.detach()
                other.network.retire()
            }
        }
    }

    @Test fun deletedQueueItemResolvesTheSameRecordingAndRejectsAReplacement() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val catalog = mutableListOf<Song>()
        withMediaHost(TestApi(catalog)) { host, owner ->
            val track = song("second").copy(audioUrl = host.url("/media/second.mp3").toString())
            catalog += track
            val store = store(owner)
            val key = requireNotNull(OfflineMediaRepository.mediaKey(track))
            store.downloads.mkdirs()
            store.complete(key).writeText("OLD!")
            store.write(OfflineIndex(downloads = mapOf(track.id to DownloadRecord(track, OfflineDownloadStatus.COMPLETE,
                OfflineLyricsStatus.COMPLETE, completedBytes = 4))))
            val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            try {
                repo.attach(owner)
                withTimeout(5_000) { repo.networkAvailable.first { it } }
                val queued = playbackSpec(track.copy(audioUrl = key))
                val factory = repo.playbackDataSource(owner, OkHttpDataSource.Factory(owner.network.mediaClient)) { true }
                assertArrayEquals("OLD!".toByteArray(), readSource(factory, queued))
                assertEquals(0, host.requestCount)

                repo.deleteDownload(track.id, owner)
                owner.network.setOnlineVerified(false)
                assertThrows(PendingPlaybackSourceException::class.java) { readSource(factory, queued) }
                assertEquals(0, host.requestCount)
                owner.network.setOnlineVerified(true)
                host.enqueue(MockResponse().setBody("OLD!").setHeader("ETag", requireNotNull(track.audioVersion)))
                assertArrayEquals("OLD!".toByteArray(), readSource(factory, queued))
                assertEquals(track.audioVersion, host.nextRequest().getHeader("If-Match"))

                repo.clearCache(owner)
                catalog[0] = track.copy(audioVersion = "\"replacement\"")
                assertThrows(IOException::class.java) { readSource(factory, queued) }
                assertEquals("A replacement must never supply bytes for the queued version", 1, host.requestCount)
            } finally { repo.detach() }
        }
    }

    @Test fun pendingLyricsBlockTheNextSongWithoutBlockingAudioAndResumeAtSameReference() = runTest {
        val tracks = listOf(song("first"), song("middle"), song("last"))
        val api = TestApi(tracks)
        val active = connection("a", api)
        val store = OfflineStore(folder.newFolder())
        val queue = OfflineDownloadQueue()
        val records = tracks.associate { it.id to DownloadRecord(it) }.toMutableMap()
        suspend fun drain() = queue.run(
            active, canContinue = { true }, read = { records.values.toList() },
            replace = { old, new -> records.replace(old.song.id, old, new) },
            replaceVersion = { _, _ -> error("Unchanged version") },
            preparePartial = { record, key -> store.partial(key, record.intentId).also { store.downloads.mkdirs() } },
            openPartial = { _, file, append -> java.io.FileOutputStream(file, append) },
            promote = { _, open, _ -> requireNotNull(open()).use { it.write(byteArrayOf(1, 2, 3, 4)) }; true },
            finalize = { record, _, bytes ->
                val previous = records.getValue(record.song.id)
                records[record.song.id] = previous.copy(status = OfflineDownloadStatus.COMPLETE, completedBytes = bytes)
                true
            }, saveCover = {}, changed = {},
        )
        launch { drain() }
        runCurrent()
        assertTrue(records.values.all { it.status == OfflineDownloadStatus.COMPLETE })
        assertEquals(listOf("first", "middle"), api.lyricRequests.map { it.first })
        assertEquals(OfflineLyricsStatus.PENDING, records.getValue("middle").lyricsStatus)
        assertEquals("Line first", records.getValue("first").lyrics!!.lines.single().text)
        advanceTimeBy(61_000)
        runCurrent()
        assertEquals(OfflineLyricsStatus.PAUSED, records.getValue("middle").lyricsStatus)
        assertEquals(OfflineLyricsStatus.QUEUED, records.getValue("last").lyricsStatus)
        assertFalse(api.lyricRequests.any { it.first == "last" })
        store.write(OfflineIndex(downloads = records))
        val persisted = store.read().downloads.getValue("middle")
        assertEquals("middle-ref", persisted.lyricsReference)
        assertEquals("Line middle", persisted.lyrics!!.lines.single().text)

        api.middleReady = true
        records["middle"] = persisted.copy(lyricsStatus = OfflineLyricsStatus.QUEUED)
        val requestedBeforeResume = api.lyricRequests.size
        launch { drain() }
        advanceUntilIdle()
        assertEquals(listOf("middle" to "middle-ref", "last" to null), api.lyricRequests.drop(requestedBeforeResume))
        assertEquals(OfflineLyricsStatus.COMPLETE, records.getValue("last").lyricsStatus)
    }

    @Test fun playerShowsSavedLyricsWhileDownloadPendingAndOnlyQueriesCurrentHolder() = runTest {
        val tracks = listOf(song("middle"), song("foreground"))
        val api = TestApi(tracks)
        val active = connection("a", api)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val lane = LyricRequestLane(io = dispatcher, now = { testScheduler.currentTime })
        val queue = OfflineDownloadQueue(lane)
        val record = DownloadRecord(tracks.first(), OfflineDownloadStatus.COMPLETE)
        var current = record
        val player = LyricsCoordinator(this, dispatcher, savedLyrics = { _, _ ->
            LyricDocument(lines = listOf(LyricLine("Saved foreground text")))
        }, requests = lane)
        backgroundScope.launch {
            queue.run(active, canContinue = { true }, read = { listOf(current) },
                replace = { old, new -> if (current == old) { current = new; true } else false },
                replaceVersion = { _, _ -> error("Unchanged version") },
                preparePartial = { _, _ -> error("Already downloaded") },
                openPartial = { _, _, _ -> error("Already downloaded") },
                promote = { _, _, _ -> error("Already downloaded") },
                finalize = { _, _, _ -> error("Already downloaded") }, saveCover = {}, changed = {})
        }
        runCurrent()
        assertEquals(OfflineLyricsStatus.PENDING, current.lyricsStatus)
        player.activate(active, tracks[1])
        runCurrent()
        assertEquals("Saved foreground text", player.state.value.lines.single().text)
        assertTrue(api.lyricRequests.all { it.first == "middle" })
        advanceTimeBy(3_000)
        runCurrent()
        assertTrue(api.lyricRequests.all { it.first == "middle" })
        api.middleReady = true
        advanceTimeBy(3_000)
        runCurrent()
        assertEquals("Line foreground", player.state.value.lines.single().text)
        assertEquals(listOf("middle", "middle", "middle", "foreground"), api.lyricRequests.map { it.first })
        player.clear()
    }

    @Test fun restoredPendingRecoversSameSongReferenceBeforeOtherSongCanStart() = runTest {
        val first = song("pending")
        val next = song("next")
        val store = OfflineStore(folder.newFolder())
        store.write(OfflineIndex(pendingLyrics = first.id to "expired-ref"))
        val reopened = OfflineStore(store.directory)
        val api = TestApi(listOf(first, next)).apply {
            onLyrics = { id, ref ->
                if (id == first.id && ref == "expired-ref") throw ApiFailure(Failure.REQUEST, 409, "LYRIC_RESULT_RETIRED")
            }
        }
        val active = connection("restored-session", api)
        val lane = LyricRequestLane(
            restorePending = { reopened.read().pendingLyrics },
            rememberPending = { _, pending -> reopened.write(reopened.read().copy(pendingLyrics = pending)) },
            io = StandardTestDispatcher(testScheduler), now = { testScheduler.currentTime },
        )
        val restored = lane.read(active, first.id, null)
        assertEquals(LyricTranslationStatus.READY, restored.translationState)
        assertEquals(listOf(first.id to "expired-ref", first.id to null), api.lyricRequests)
        assertNull(reopened.read().pendingLyrics)
        assertEquals(LyricTranslationStatus.READY, lane.read(active, next.id, null).translationState)
        assertEquals(listOf(first.id to "expired-ref", first.id to null, next.id to null), api.lyricRequests)
    }

    @Test fun stalePendingRecoveryDoesNotClearReplacementOrReleaseAfterAnUnavailableFreshLookup() = runTest {
        val original = connection("same-owner")
        val replacementApi = TestApi()
        val replacement = connection("same-owner", replacementApi)
        val persisted = mutableMapOf(original to ("held" to "stale"), replacement to ("other" to "current"))
        val dispatcher = StandardTestDispatcher(testScheduler)
        var stillCurrent = true
        (original.api as TestApi).onLyrics = { _, _ ->
            stillCurrent = false
            throw ApiFailure(Failure.REQUEST, 409, "LYRIC_RESULT_CHANGED")
        }
        val lane = LyricRequestLane(
            restorePending = { persisted[it] },
            rememberPending = { owner, value ->
                if (value == null) persisted.remove(owner) else persisted[owner] = value.first to requireNotNull(value.second)
            }, io = dispatcher,
        )
        val failure = runCatching { lane.read(original, "held", null) { stillCurrent } }.exceptionOrNull()
        assertTrue(failure is kotlinx.coroutines.CancellationException)
        assertEquals("held" to "stale", persisted[original])
        assertEquals("other" to "current", persisted[replacement])
        lane.read(replacement, "other", null)
        assertEquals(listOf("other" to "current"), replacementApi.lyricRequests)

        val interruptedApi = TestApi().apply { onLyrics = { id, ref ->
            when {
                id == "held" && ref == "stale" -> throw ApiFailure(Failure.REQUEST, 409, "LYRIC_RESULT_CHANGED")
                id == "held" -> throw ApiFailure(Failure.NETWORK)
            }
        } }
        val interrupted = connection("interrupted", interruptedApi)
        val waiting = LyricRequestLane(restorePending = { "held" to "stale" }, io = dispatcher)
        assertEquals(Failure.NETWORK, (runCatching { waiting.read(interrupted, "next", null) }.exceptionOrNull() as ApiFailure).failure)
        assertEquals(listOf("held" to "stale", "held" to null), interruptedApi.lyricRequests)
        interruptedApi.onLyrics = { _, _ -> }
        waiting.read(interrupted, "next", null)
        assertEquals(listOf("held" to "stale", "held" to null, "held" to null, "next" to null), interruptedApi.lyricRequests)
    }

    @Test fun freshSelectionConflictReleasesLaneAndAffectsOnlyTheConflictingSong() = runTest {
        val tracks = listOf(song("a"), song("b"), song("c"))
        for (aStillQueued in listOf(true, false)) {
            val api = TestApi(tracks).apply {
                onLyrics = { id, reference ->
                    if (id == "a") throw ApiFailure(Failure.REQUEST, 409,
                        if (reference == null) "LYRIC_RESULT_CHANGED" else "LYRIC_RESULT_RETIRED")
                }
            }
            var held: Pair<String, String?>? = "a" to "stale-ref"
            val lane = LyricRequestLane(
                restorePending = { held }, rememberPending = { _, value -> held = value },
                io = StandardTestDispatcher(testScheduler), now = { testScheduler.currentTime },
            )
            val records = tracks.drop(if (aStillQueued) 0 else 1).associateTo(linkedMapOf()) { track ->
                track.id to DownloadRecord(track, OfflineDownloadStatus.COMPLETE,
                    lyricsReference = "stale-ref".takeIf { track.id == "a" })
            }
            OfflineDownloadQueue(lane).run(
                connection("account", api), canContinue = { true }, read = { records.values.toList() },
                replace = { old, new -> records.replace(old.song.id, old, new) },
                replaceVersion = { _, _ -> error("Already downloaded") },
                preparePartial = { _, _ -> error("Already downloaded") },
                openPartial = { _, _, _ -> error("Already downloaded") },
                promote = { _, _, _ -> error("Already downloaded") },
                finalize = { _, _, _ -> error("Already downloaded") }, saveCover = {}, changed = {},
            )
            assertNull(held)
            assertEquals(listOf("a" to "stale-ref", "a" to null, "b" to null, "c" to null), api.lyricRequests)
            if (aStillQueued) assertEquals(OfflineLyricsStatus.FAILED, records.getValue("a").lyricsStatus)
            for (id in listOf("b", "c")) {
                assertEquals(OfflineLyricsStatus.COMPLETE, records.getValue(id).lyricsStatus)
                assertEquals("Line $id", records.getValue(id).lyrics?.lines?.single()?.text)
            }
        }
    }

    @Test fun oldAccountRemovalPermitCannotDeleteNewSessionOfSameAccount() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val identity = HistoryIdentity(origin, "re-login")
        val first = connection(identity.accountId)
        val second = connection(identity.accountId)
        val track = song("keep")
        val fileKey = requireNotNull(OfflineMediaRepository.mediaKey(track))
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(identity)))
        assertTrue(store.downloads.mkdirs())
        store.complete(fileKey).writeBytes(byteArrayOf(9, 8, 7, 6))
        store.write(OfflineIndex(downloads = mapOf(track.id to DownloadRecord(track,
            OfflineDownloadStatus.COMPLETE, completedBytes = 4, lyricsStatus = OfflineLyricsStatus.COMPLETE))))
        repo.attach(first)
        val oldPermit = repo.removalPermit(identity)
        first.network.retire()
        repo.detach()
        repo.attach(second)
        assertFalse(repo.deleteAccountDownloads(oldPermit))
        repo.deleteDownload(track.id, first)
        assertTrue(store.complete(fileKey).exists())
        val latest = withTimeout(5_000) { repo.state.first { it.downloadedSongs.isNotEmpty() } }
        assertEquals(listOf(track.id), latest.downloadedSongs.map { it.id })
        repo.detach()
    }

    @Test fun cachedPlaylistDoesNotSubstitutePreviousRecordingWhileReplacementIsIncomplete() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val repo = OfflineMediaRepository(context)
        val identity = HistoryIdentity(origin, "source-change")
        val owner = connection(identity.accountId)
        owner.network.setOnlineVerified(false)
        val old = song("same-id")
        val latest = song("same-id", "replacement", 6)
        val oldKey = requireNotNull(OfflineMediaRepository.mediaKey(old))
        val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(identity)))
        assertTrue(store.downloads.mkdirs())
        store.complete(oldKey).writeBytes(byteArrayOf(1, 2, 3, 4))
        store.write(OfflineIndex(
            downloads = mapOf(latest.id to DownloadRecord(latest, previousSong = old, previousBytes = 4)),
            playlists = listOf(PlaylistDetail(PlaylistSummary("a", "Album", "regular"), listOf(PlaylistSong(latest)))),
        ))
        repo.attach(owner)
        val state = withTimeout(5_000) { repo.state.first { it.playlists.isNotEmpty() } }
        assertEquals(old.audioVersion, state.downloadedSongs.single().audioVersion)
        assertEquals(latest.audioVersion, state.playlists.single().entries.single().song.audioVersion)
        assertFalse(state.playlists.single().entries.single().canPlay)
        assertTrue(repo.localQueueEntries(owner, listOf(latest)).isEmpty())
        assertEquals(oldKey, repo.localQueueEntries(owner, listOf(old)).single().second.audioUrl)
        repo.detach()
    }

    @Test fun equalMembershipResponseStartedBeforeRecordingVerificationCannotRestoreItsOldStrongVersion() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_CELLULAR)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val summary = PlaylistSummary("a", "Same membership", "regular", revision = 5)
        val old = song("same-id")
        val verified = song("same-id", "second", 6)
        val later = song("same-id", "third", 8)
        val newest = song("same-id", "fourth", 10)
        val original = PlaylistDetail(summary, listOf(PlaylistSong(old)))
        val nextDetail = java.util.concurrent.atomic.AtomicReference(original)
        val holdResolve = java.util.concurrent.atomic.AtomicBoolean()
        val startedResolve = CompletableDeferred<Unit>()
        val finishResolve = CountDownLatch(1)
        val api = object : AccountApi by TestApi(library = listOf(original)) {
            override fun playlist(id: String) = nextDetail.get()
            override fun resolveSongs(ids: List<String>): List<Song> {
                if (holdResolve.get()) {
                    startedResolve.complete(Unit)
                    check(finishResolve.await(5, TimeUnit.SECONDS))
                }
                return listOf(verified)
            }
        }
        val owner = connection("delayed-recording-version", api)
        val disk = store(owner)
        val oldKey = requireNotNull(OfflineMediaRepository.mediaKey(old))
        assertTrue(disk.downloads.mkdirs())
        disk.complete(oldKey).writeBytes(byteArrayOf(1, 2, 3, 4))
        disk.write(OfflineIndex(downloads = mapOf(old.id to DownloadRecord(old, OfflineDownloadStatus.COMPLETE, completedBytes = 4)),
            playlists = listOf(original)))
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            val startedWithOldRecording = repo.playlistAudioReadVersion(owner)
            assertNotNull(startedWithOldRecording)
            assertTrue(repo.refreshLibrary(owner).audioVersions)

            repo.savePlaylist(original, owner, cacheCovers = false, audioReadVersion = startedWithOldRecording)
            assertEquals(verified.audioVersion, disk.read().playlists.single().entries.single().song.audioVersion)
            assertTrue(repo.localQueueEntries(owner, listOf(old), summary.id).isEmpty())
            assertEquals(oldKey, repo.localQueueEntries(owner, listOf(old)).single().second.audioUrl)

            val startedAfterVerification = repo.playlistAudioReadVersion(owner)
            repo.savePlaylist(original.copy(entries = listOf(PlaylistSong(later))), owner,
                cacheCovers = false, audioReadVersion = startedAfterVerification)
            repo.savePlaylist(original, owner, cacheCovers = false, audioReadVersion = startedWithOldRecording)
            assertEquals(later.audioVersion, disk.read().playlists.single().entries.single().song.audioVersion)

            nextDetail.set(original.copy(entries = listOf(PlaylistSong(later))))
            holdResolve.set(true)
            val oldResolver = async { repo.refreshLibrary(owner) }
            withTimeout(5_000) { startedResolve.await() }
            val startedDuringResolve = repo.playlistAudioReadVersion(owner)
            repo.savePlaylist(original.copy(entries = listOf(PlaylistSong(newest))), owner,
                cacheCovers = false, audioReadVersion = startedDuringResolve)
            finishResolve.countDown()
            assertTrue(oldResolver.await().audioVersions)
            assertEquals(newest.audioVersion, disk.read().playlists.single().entries.single().song.audioVersion)
        } finally {
            finishResolve.countDown()
            repo.detach()
            owner.network.retire()
        }
    }

    @Test fun cancelledTransferCannotReuseNewAttemptWithTheSameSongAndVersion() = runTest {
        val track = song("same")
        val old = DownloadRecord(track, lyricsStatus = OfflineLyricsStatus.COMPLETE)
        val replacement = DownloadRecord(track, status = OfflineDownloadStatus.DOWNLOADING, lyricsStatus = OfflineLyricsStatus.COMPLETE)
        var current = old
        val api = TestApi(listOf(track)).apply { onSong = { current = replacement } }
        val owner = connection("a", api)
        OfflineDownloadQueue().run(owner, canContinue = { true }, read = { listOf(current) },
            replace = { before, after -> if (current == before) { current = after; true } else false },
            replaceVersion = { _, _ -> error("Unchanged version") },
            preparePartial = { _, _ -> error("Retired operation must not prepare a file") },
            openPartial = { _, _, _ -> error("Retired operation must not open a file") },
            promote = { _, _, _ -> error("Retired operation must not copy bytes") },
            finalize = { _, _, _ -> error("Retired operation must not finish") },
            saveCover = {}, changed = {})
        assertNotEquals(old.intentId, replacement.intentId)
        assertEquals(replacement, current)
    }

    @Test fun queuedOldVersionIsReboundBeforeOpeningAnyDownloadFile() = runTest {
        val old = song("replaced")
        val latest = song(old.id, "latest")
        val initial = DownloadRecord(old, lyricsStatus = OfflineLyricsStatus.COMPLETE)
        var current = initial
        val store = OfflineStore(folder.newFolder())
        val owner = connection("a", TestApi(listOf(latest)))
        val opens = mutableListOf<String>()
        OfflineDownloadQueue().run(owner, canContinue = { true }, read = { listOf(current) },
            replace = { before, after -> if (current == before) { current = after; true } else false },
            replaceVersion = { record, newSong ->
                assertEquals(initial.intentId, record.intentId)
                assertEquals(latest.audioVersion, newSong.audioVersion)
                current = DownloadRecord(newSong, lyricsStatus = OfflineLyricsStatus.COMPLETE)
                true
            },
            preparePartial = { record, key ->
                opens += key
                store.downloads.mkdirs()
                store.partial(key, record.intentId)
            },
            openPartial = { _, file, append -> java.io.FileOutputStream(file, append) },
            promote = { _, open, _ -> requireNotNull(open()).use { it.write(byteArrayOf(1, 2, 3, 4)) }; true },
            finalize = { record, _, bytes ->
                current = record.copy(status = OfflineDownloadStatus.COMPLETE, completedBytes = bytes)
                true
            },
            saveCover = {}, changed = {})
        assertEquals(listOf(OfflineMediaRepository.mediaKey(latest)), opens)
        assertEquals(OfflineDownloadStatus.COMPLETE, current.status)
        assertNotEquals(initial.intentId, current.intentId)
    }

    @Test fun legacyRefreshChecksTrackedMediaByHeadAndNeverRequeuesDeletedDownload() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val connectivity = requireNotNull(context.getSystemService(ConnectivityManager::class.java))
        val radio = shadowOf(connectivity)
        @Suppress("DEPRECATION")
        radio.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED,
            ConnectivityManager.TYPE_MOBILE, 0, true, NetworkInfo.State.CONNECTED))
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        radio.setNetworkCapabilities(requireNotNull(connectivity.activeNetwork), capabilities)
        assertTrue("The fixture provides mobile internet", connectivity.getNetworkCapabilities(connectivity.activeNetwork)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true)
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").addSubjectAlternativeName("::1").build()
        val hostTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        MockWebServer().use { host ->
            host.useHttps(hostTls.sslSocketFactory(), false)
            host.start()
            val address = InstanceAddress.parse(host.url("/").toString())
            val track = song("legacy").copy(audioUrl = host.url("/media/legacy.mp3").toString())
            val legacyDto = track.copy(audioVersion = null, audioSizeBytes = null)
            val detail = PlaylistDetail(PlaylistSummary("legacy-playlist", "Legacy Playlist", "regular"), listOf(PlaylistSong(legacyDto)))
            val id = HistoryIdentity(address.origin, "legacy-listener")
            val owner = ActiveConnection(SessionNetwork(address, baseClient = client), TestApi(listOf(legacyDto), listOf(detail)),
                AuthSession(Account(id.accountId, "legacy", "Legacy"), "csrf", false))
            val store = OfflineStore(context.noBackupFilesDir.resolve("offline_media_v1").resolve(OfflineMediaRepository.identityKey(id)))
            val oldKey = requireNotNull(OfflineMediaRepository.mediaKey(track))
            assertTrue(store.downloads.mkdirs())
            store.complete(oldKey).writeBytes(byteArrayOf(4, 3, 2, 1))
            store.write(OfflineIndex(downloads = mapOf(track.id to DownloadRecord(track, OfflineDownloadStatus.COMPLETE,
                lyricsStatus = OfflineLyricsStatus.COMPLETE, completedBytes = 4))))
            val repo = OfflineMediaRepository(context)
            try {
                repo.attach(owner)
                withTimeout(5_000) { repo.networkAvailable.first { it } }
                fun headReplacement() = host.enqueue(MockResponse().setHeader("ETag", "\"second\"").setHeader("Content-Length", "6"))
                headReplacement()
                repo.refreshLibrary(owner)
                val hit = requireNotNull(host.takeRequest(2, TimeUnit.SECONDS))
                assertEquals("HEAD", hit.method)
                assertEquals("/media/legacy.mp3", hit.path)
                assertEquals(id.accountId, hit.getHeader("X-FlareTune-Expected-Account"))
                val replaced = store.read().downloads.getValue(track.id)
                assertEquals("\"second\"", replaced.song.audioVersion)
                assertEquals(6L, replaced.song.audioSizeBytes)
                assertEquals(track.audioVersion, replaced.previousSong?.audioVersion)
                assertTrue(store.complete(oldKey).exists())
                host.enqueue(MockResponse().setResponseCode(503))
                repo.refreshLibrary(owner)
                assertEquals("HEAD", requireNotNull(host.takeRequest(2, TimeUnit.SECONDS)).method)
                assertEquals("\"second\"", store.read().playlists.single().entries.single().song.audioVersion)
                assertTrue(withTimeout(5_000) { repo.state.first { state ->
                    state.playlists.singleOrNull()?.entries?.singleOrNull()?.song?.audioVersion == "\"second\""
                } }.playlists.single().songs.isEmpty())

                repo.deleteDownload(track.id, owner)
                headReplacement()
                repo.refreshLibrary(owner)
                assertEquals("HEAD", requireNotNull(host.takeRequest(2, TimeUnit.SECONDS)).method)
                assertTrue(store.read().downloads.isEmpty())
                assertFalse(store.complete(oldKey).exists())
            } finally { repo.detach() }
        }
        client.connectionPool.evictAll()
    }

    @Test fun confirmingVersionlessDownloadUsesTheReplacementFromThePreview() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_CELLULAR)
        withMediaHost { host, owner ->
            val original = song("versionless").copy(audioUrl = host.url("/media/versionless.mp3").toString())
            val input = original.copy(audioVersion = null, audioSizeBytes = null)
            val store = store(owner)
            val key = requireNotNull(OfflineMediaRepository.mediaKey(original))
            store.downloads.mkdirs()
            store.complete(key).writeText("OLD!")
            store.write(OfflineIndex(downloads = mapOf(original.id to DownloadRecord(original, OfflineDownloadStatus.COMPLETE,
                OfflineLyricsStatus.COMPLETE, completedBytes = 4))))
            val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            try {
                repo.attach(owner)
                withTimeout(5_000) { repo.networkAvailable.first { it } }
                host.enqueue(MockResponse().setHeader("ETag", "\"second\"").setHeader("Content-Length", "6"))
                val preview = repo.previewDownload(listOf(input), owner)
                assertEquals("HEAD", host.nextRequest().method)
                assertEquals(1, preview.estimate.downloadCount)
                assertEquals(6L, preview.estimate.totalBytes)
                repo.enqueueDownloads(preview.songs, connection = owner)

                val record = store.read().downloads.getValue(original.id)
                assertEquals("\"second\"", record.song.audioVersion)
                assertEquals(original.audioVersion, record.previousSong?.audioVersion)
                assertTrue(store.complete(key).isFile)
                assertEquals(OfflineDownloadStatus.QUEUED, record.status)
            } finally { repo.detach() }
        }
    }

    @Test fun pauseInvalidatesInFlightMobileRetryWithoutLosingThePartialDownload() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_CELLULAR)
        val track = song("paused")
        val requested = CompletableDeferred<Unit>()
        val response = CountDownLatch(1)
        val api = TestApi(listOf(track)).apply { onSong = {
            requested.complete(Unit)
            check(response.await(5, TimeUnit.SECONDS))
        } }
        val owner = connection("pause-race", api)
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val store = store(owner)
        val record = DownloadRecord(track)
        val key = requireNotNull(OfflineMediaRepository.mediaKey(track))
        store.downloads.mkdirs()
        val partial = store.partial(key, record.intentId).apply { writeText("AB") }
        store.write(OfflineIndex(downloads = mapOf(track.id to record)))
        try {
            repo.attach(owner)
            withTimeout(5_000) { repo.networkAvailable.first { it } }
            val retry = launch { repo.retryDownload(track.id, allowMobileOnce = true, connection = owner) }
            try {
                withTimeout(5_000) { requested.await() }
                repo.pauseDownload(track.id, owner)
            } finally { response.countDown() }
            retry.join()

            val paused = store.read().downloads.getValue(track.id)
            assertEquals(OfflineDownloadStatus.PAUSED, paused.status)
            assertEquals(OfflineLyricsStatus.PAUSED, paused.lyricsStatus)
            assertEquals("AB", partial.readText())
            assertFalse(repo.backgroundNetworkAvailable())
        } finally {
            repo.detach()
            owner.network.retire()
        }
    }

    @Test fun cancellingBackgroundDrainClosesAudioBeforeForegroundResumesThePartial() = runBlocking<Unit> {
        setNetwork(NetworkCapabilities.TRANSPORT_WIFI)
        val catalog = mutableListOf<Song>()
        withMediaHost(TestApi(catalog)) { host, owner ->
            val recording = ByteArray(512 * 1024) { it.toByte() }
            val track = song("background", size = recording.size.toLong()).copy(audioUrl = host.url("/media/long.mp3").toString())
            catalog += track
            val store = store(owner)
            val record = DownloadRecord(track, lyricsStatus = OfflineLyricsStatus.COMPLETE)
            val key = requireNotNull(OfflineMediaRepository.mediaKey(track))
            val partial = store.partial(key, record.intentId)
            store.write(OfflineIndex(downloads = mapOf(track.id to record)))
            val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
            try {
                host.enqueue(MockResponse().setBody(Buffer().write(recording)).setHeader("ETag", requireNotNull(track.audioVersion))
                    .throttleBody(64 * 1024, 1, TimeUnit.SECONDS))
                val background = launch { repo.drainInBackground(owner) }
                withTimeout(5_000) { while (partial.length() == 0L) delay(20) }
                assertEquals("GET", host.nextRequest().method)
                withTimeout(750) { background.cancelAndJoin() }
                val stopAt = partial.length().toInt()
                assertTrue(stopAt in 1 until recording.size)
                assertEquals(0, owner.network.apiClient.dispatcher.runningCallsCount())
                assertEquals(OfflineDownloadStatus.QUEUED, store.read().downloads.getValue(track.id).status)
                delay(1_150)
                assertEquals(stopAt.toLong(), partial.length())
                assertFalse(store.complete(key).exists())

                host.enqueue(MockResponse().setResponseCode(206).setBody(Buffer().write(recording, stopAt, recording.size - stopAt))
                    .setHeader("ETag", requireNotNull(track.audioVersion))
                    .setHeader("Content-Range", "bytes $stopAt-${recording.lastIndex}/${recording.size}"))
                repo.setUiVisible(true)
                withTimeout(5_000) { repo.state.first { it.downloadedSongs.any { song -> song.id == track.id } } }
                assertEquals("bytes=$stopAt-", host.nextRequest().getHeader("Range"))
                assertArrayEquals(recording, store.complete(key).readBytes())
            } finally {
                repo.setUiVisible(false)
                repo.detach()
            }
        }
    }

    @Config(sdk = [35])
    @Test fun backgroundCanUseMeteredWifiAndOnlyTheExplicitCellularGrantUsesMobile() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val component = ComponentName(context, OfflineDownloadJobService::class.java)
        val wifiRequest = requireNotNull(offlineDownloadJob(component, allowMobile = false).requiredNetwork)
        assertTrue(wifiRequest.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
        assertFalse(wifiRequest.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED))

        setNetwork(NetworkCapabilities.TRANSPORT_CELLULAR)
        val catalog = mutableListOf<Song>()
        withMediaHost(TestApi(catalog)) { host, owner ->
            val wifi = song("wifi").copy(audioUrl = host.url("/media/wifi.mp3").toString())
            val cellular = song("allowed").copy(audioUrl = host.url("/media/allowed.mp3").toString())
            catalog += listOf(wifi, cellular)
            val store = store(owner)
            store.write(OfflineIndex(downloads = listOf(wifi, cellular).associate { it.id to DownloadRecord(it,
                lyricsStatus = OfflineLyricsStatus.COMPLETE) }))
            val repo = OfflineMediaRepository(context)
            try {
                repo.attach(owner)
                withTimeout(5_000) { repo.networkAvailable.first { it } }
                assertFalse(repo.backgroundNetworkAvailable())
                repo.retryDownload(cellular.id, allowMobileOnce = true, connection = owner)
                assertTrue(repo.backgroundNetworkAvailable())
                assertFalse(store.read().downloads.getValue(cellular.id).mobileOnce)
                assertFalse(repo.revertExpiredMobileJob())
                val scheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
                assertTrue(scheduler.allPendingJobs.any { it.id == offlineDownloadJob(component, true).id &&
                    it.networkType == JobInfo.NETWORK_TYPE_ANY })

                host.enqueue(MockResponse().setBody("CELL").setHeader("ETag", requireNotNull(cellular.audioVersion)))
                assertTrue(repo.drainInBackground(owner))
                assertEquals("/media/allowed.mp3", host.nextRequest().path)
                assertEquals(1, host.requestCount)
                assertEquals(OfflineDownloadStatus.QUEUED, store.read().downloads.getValue(wifi.id).status)
                assertEquals(OfflineDownloadStatus.COMPLETE, store.read().downloads.getValue(cellular.id).status)
                assertFalse(repo.backgroundNetworkAvailable())
                assertTrue(repo.revertExpiredMobileJob())
                val rescheduled = scheduler.allPendingJobs.single { it.id == offlineDownloadJob(component, false).id }
                assertFalse(rescheduled.extras.getBoolean(JOB_ALLOW_MOBILE))
                assertTrue(requireNotNull(rescheduled.requiredNetwork).hasTransport(NetworkCapabilities.TRANSPORT_WIFI))
            } finally { repo.detach() }
        }
    }

    @Test fun enqueueDuringJobExitReplacesTheOldFinishedWakeup() = runBlocking<Unit> {
        val context = RuntimeEnvironment.getApplication()
        val scheduler = requireNotNull(context.getSystemService(JobScheduler::class.java))
        val component = ComponentName(context, OfflineDownloadJobService::class.java)
        val job = offlineDownloadJob(component, allowMobile = false)
        val owner = connection("job-finishing")
        val repo = OfflineMediaRepository(context)
        try {
            repo.attach(owner)
            val staleWakeup = JobInfo.Builder(job.id, component).setExtras(job.extras)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setMinimumLatency(30_000).build()
            assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(staleWakeup))
            repo.finishBackgroundAttempt(false) { retry -> assertFalse(retry) }
            // Leave the old job visible in the scheduler while new work is written.
            repo.enqueueDownloads(listOf(song("new-work")), connection = owner)
            assertEquals(0L, scheduler.allPendingJobs.single { it.id == job.id }.minLatencyMillis)
            repo.finishBackgroundAttempt(false) { retry -> assertTrue(retry) }
        } finally {
            repo.detach()
            owner.network.retire()
        }
    }

    private fun MockWebServer.nextRequest(): RecordedRequest =
        requireNotNull(takeRequest(2, TimeUnit.SECONDS)) { "Expected a media request" }

    private fun playbackSpec(song: Song): DataSpec = DataSpec.Builder().setUri(song.audioUrl)
        .setKey(song.item().localConfiguration?.customCacheKey).build()

    private fun readSource(factory: DataSource.Factory, spec: DataSpec): ByteArray {
        val reader = factory.createDataSource()
        return try {
            reader.open(spec)
            val output = ByteArrayOutputStream()
            val buffer = ByteArray(512)
            while (true) {
                val count = reader.read(buffer, 0, buffer.size)
                if (count == -1) break
                output.write(buffer, 0, count)
            }
            output.toByteArray()
        } finally { reader.close() }
    }

    private fun store(owner: ActiveConnection): OfflineStore {
        val identity = HistoryIdentity(owner.network.address.origin, owner.auth.account.id)
        return OfflineStore(RuntimeEnvironment.getApplication().noBackupFilesDir.resolve("offline_media_v1")
            .resolve(OfflineMediaRepository.identityKey(identity)), owner.network.address)
    }

    private fun setNetwork(transport: Int) {
        val manager = requireNotNull(RuntimeEnvironment.getApplication().getSystemService(ConnectivityManager::class.java))
        val radio = shadowOf(manager)
        @Suppress("DEPRECATION")
        val type = if (transport == NetworkCapabilities.TRANSPORT_WIFI) ConnectivityManager.TYPE_WIFI else ConnectivityManager.TYPE_MOBILE
        radio.setActiveNetworkInfo(ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, type, 0, true, NetworkInfo.State.CONNECTED))
        val capabilities = ShadowNetworkCapabilities.newInstance()
        shadowOf(capabilities).addTransportType(transport)
        shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        radio.setNetworkCapabilities(requireNotNull(manager.activeNetwork), capabilities)
    }

    private suspend fun withMediaHost(api: TestApi = TestApi(), test: suspend (MockWebServer, ActiveConnection) -> Unit) {
        val certificate = HeldCertificate.Builder().commonName("localhost")
            .addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").addSubjectAlternativeName("::1").build()
        val hostTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val client = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        try {
            MockWebServer().use { host ->
                host.useHttps(hostTls.sslSocketFactory(), false)
                host.start()
                val network = SessionNetwork(InstanceAddress.parse(host.url("/").toString()), baseClient = client)
                val account = Account("media-test", "listener", "Listener")
                val owner = ActiveConnection(network, api, AuthSession(account, "csrf", false))
                try { test(host, owner) } finally { network.retire() }
            }
        } finally { client.connectionPool.evictAll() }
    }

    private class BrowseTestApi : AccountApi {
        var summaries: () -> List<PlaylistSummary> = { emptyList() }
        var personal: PersonalLibrary? = null
        var loadShelf: () -> PlaylistShelf = { throw ApiFailure(Failure.REQUEST, httpStatus = 404) }
        var loadPersonal: () -> PersonalLibrary? = { personal }
        var loadPlaylist: (String) -> PlaylistDetail = { throw AssertionError("Unexpected playlist request") }
        var loadAlbum: (String) -> AlbumDetail = { throw AssertionError("Unexpected album request") }
        var loadArtist: (String) -> ArtistDetail = { throw AssertionError("Unexpected artist request") }
        val audioOrLyricCalls = AtomicInteger()

        override fun playlists() = summaries()
        override fun playlistShelf() = loadShelf()
        override fun personalLibrary() = loadPersonal()
        override fun playlist(id: String) = loadPlaylist(id)
        override fun album(id: String) = loadAlbum(id)
        override fun artist(name: String, offset: Int) = loadArtist(name)
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), 0, false)
        override fun favorites() = emptyList<Song>()
        override fun resolveSongs(ids: List<String>): List<Song> = emptyList<Song>().also { audioOrLyricCalls.incrementAndGet() }
        override fun song(id: String): Song = throw ApiFailure(Failure.REQUEST).also { audioOrLyricCalls.incrementAndGet() }
        override fun lyrics(songId: String, resultRef: String?): LyricDocument =
            throw ApiFailure(Failure.REQUEST).also { audioOrLyricCalls.incrementAndGet() }
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
    }

    private class TestApi(
        private val songs: List<Song> = emptyList(),
        private val library: List<PlaylistDetail> = emptyList(),
    ) : AccountApi {
        var middleReady = false
        var onSong: () -> Unit = {}
        var onPlaylist: () -> Unit = {}
        var onLyrics: (String, String?) -> Unit = { _, _ -> }
        val lyricRequests = mutableListOf<Pair<String, String?>>()
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), 0, false)
        override fun favorites() = emptyList<Song>()
        override fun playlists() = library.map { it.playlist }
        override fun playlist(id: String): PlaylistDetail {
            onPlaylist()
            return library.single { it.playlist.id == id }
        }
        override fun song(id: String): Song {
            onSong()
            return songs.single { it.id == id }
        }
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
        override fun lyrics(songId: String, resultRef: String?): LyricDocument {
            lyricRequests += songId to resultRef
            onLyrics(songId, resultRef)
            val pending = songId == "middle" && !middleReady
            return LyricDocument(listOf(LyricLine("Line $songId")), resultRef = "$songId-ref",
                translationState = if (pending) LyricTranslationStatus.PENDING else LyricTranslationStatus.READY)
        }
    }
}
