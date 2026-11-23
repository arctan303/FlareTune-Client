package com.arcinks.flaretune.offline

import android.net.Uri
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkInfo
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ByteArrayDataSource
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
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongPage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.first
import okhttp3.Protocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNetworkCapabilities
import org.robolectric.shadows.ShadowNetworkInfo
import java.io.IOException
import java.util.concurrent.TimeUnit

@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OfflineMediaTest {
    @get:Rule val folder = TemporaryFolder()
    private val origin = "https://music.example"

    private fun song(id: String, version: String = "first", size: Long = 4) = Song(
        id = id, title = "Title $id", audioUrl = "$origin/media/music/$id.mp3", audioVersion = "\"$version\"", audioSizeBytes = size,
    )

    private fun connection(id: String, api: TestApi = TestApi()) = ActiveConnection(
        SessionNetwork(InstanceAddress.parse(origin)), api, AuthSession(Account(id, id, id), "csrf", false),
    )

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

    private class TestApi(
        private val songs: List<Song> = emptyList(),
        private val library: List<PlaylistDetail> = emptyList(),
    ) : AccountApi {
        var middleReady = false
        var onSong: () -> Unit = {}
        var onLyrics: (String, String?) -> Unit = { _, _ -> }
        val lyricRequests = mutableListOf<Pair<String, String?>>()
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), 0, false)
        override fun favorites() = emptyList<Song>()
        override fun playlists() = library.map { it.playlist }
        override fun playlist(id: String) = library.single { it.playlist.id == id }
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
