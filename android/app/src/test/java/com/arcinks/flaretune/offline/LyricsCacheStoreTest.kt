package com.arcinks.flaretune.offline

import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.LyricsCoordinator
import com.arcinks.flaretune.data.SessionNetwork
import com.arcinks.flaretune.model.Account
import com.arcinks.flaretune.model.AuthSession
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricInterlude
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.LyricWord
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongPage
import com.arcinks.flaretune.model.TrackCapabilities
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LyricsCacheStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val accountA = HistoryIdentity("https://music.example", "acc-a")
    private val accountB = HistoryIdentity("https://music.example", "acc-b")
    private val otherOriginA = HistoryIdentity("https://other.example", "acc-a")

    private fun richDoc(
        text: String = "Hello world",
        translationState: LyricTranslationStatus = LyricTranslationStatus.READY,
        supported: Boolean = true,
        ref: String? = "ephemeral-ref-secret",
    ) = LyricDocument(
        lines = listOf(
            LyricLine(
                text = text,
                translation = "你好世界",
                timeSeconds = 1.5,
                endTimeSeconds = 4.2,
                words = listOf(
                    LyricWord("Hello", 1.5, 2.5),
                    LyricWord(" world", 2.5, 4.2),
                ),
            ),
        ),
        resultRef = ref,
        translationState = translationState,
        translationSupported = supported,
        sourceId = "netease",
        syncMode = "word",
        translationLanguage = "zh-CN",
        translationTargetLanguage = "zh-CN",
        interludes = listOf(LyricInterlude(5.0, 12.0)),
    )

    private fun song(id: String = "track-1", version: String? = "\"v1\"") = Song(
        id = id,
        title = "Title $id",
        audioUrl = "https://music.example/media/tracks/$id",
        recordingVersion = version,
        audioSizeBytes = 128,
        capabilities = TrackCapabilities(stream = true, seek = true, cacheable = true, offline = true),
    )

    private fun connection(accountId: String, api: AccountApi, origin: String = "https://music.example") =
        ActiveConnection(
            SessionNetwork(InstanceAddress.parse(origin)),
            api,
            AuthSession(Account(accountId, accountId, accountId), "csrf-$accountId", false),
        )

    @Test fun cachesTerminalDocumentsAcrossColdRestartAndStripsResultRef() {
        val dir = folder.newFolder("lyrics-cache")
        val store = LyricsCacheStore(dir)
        val ready = richDoc()
        val empty = LyricDocument(translationState = LyricTranslationStatus.UNAVAILABLE)
        val instrumental = LyricDocument(instrumental = true, translationState = LyricTranslationStatus.NOT_NEEDED)

        store.put(accountA, "s-ready", "\"v1\"", ready, etag = "etag-1")
        store.put(accountA, "s-empty", "\"v1\"", empty)
        store.put(accountA, "s-inst", null, instrumental)

        val diskText = dir.walkTopDown().filter { it.isFile }.joinToString("\n") { it.readText() }
        assertFalse("resultRef must never be persisted to disk", diskText.contains("ephemeral-ref-secret"))

        // Cold restart with a fresh LyricsCacheStore instance
        val cold = LyricsCacheStore(dir)
        val restoredReady = cold.get(accountA, "s-ready", "\"v1\"")
        assertNotNull(restoredReady)
        assertNull(restoredReady!!.resultRef)
        assertEquals(ready.copy(resultRef = null), restoredReady)

        val restoredEmpty = cold.get(accountA, "s-empty", "\"v1\"")
        assertNotNull(restoredEmpty)
        assertTrue(restoredEmpty!!.lines.isEmpty())
        assertFalse(restoredEmpty.instrumental)

        val restoredInst = cold.get(accountA, "s-inst", null)
        assertNotNull(restoredInst)
        assertTrue(restoredInst!!.instrumental)
    }

    @Test fun nonTerminalDocumentsAreNeverCached() {
        val store = LyricsCacheStore(folder.newFolder("lyrics-non-terminal"))
        store.put(accountA, "s-pending", "\"v1\"", richDoc(translationState = LyricTranslationStatus.PENDING))
        store.put(accountA, "s-failed", "\"v1\"", richDoc(translationState = LyricTranslationStatus.FAILED))

        assertNull(store.get(accountA, "s-pending", "\"v1\""))
        assertNull(store.get(accountA, "s-failed", "\"v1\""))
        assertEquals(0, store.entryCount(accountA))
    }

    @Test fun lruEvictsLeastRecentlyUsedByEntryLimitAndByteLimit() {
        var now = 1_000L
        val byCount = LyricsCacheStore(folder.newFolder("lru-count"), maxEntries = 3, maxBytes = 1024 * 1024, clock = { now })
        byCount.put(accountA, "s1", "\"v1\"", richDoc("one")); now += 10
        byCount.put(accountA, "s2", "\"v1\"", richDoc("two")); now += 10
        byCount.put(accountA, "s3", "\"v1\"", richDoc("three")); now += 10
        // Access s1 to promote it to MRU so s2 becomes LRU
        assertNotNull(byCount.get(accountA, "s1", "\"v1\"")); now += 10
        byCount.put(accountA, "s4", "\"v1\"", richDoc("four"))

        assertEquals(3, byCount.entryCount(accountA))
        assertNotNull(byCount.get(accountA, "s1", "\"v1\""))
        assertNull(byCount.get(accountA, "s2", "\"v1\""))
        assertNotNull(byCount.get(accountA, "s3", "\"v1\""))
        assertNotNull(byCount.get(accountA, "s4", "\"v1\""))

        // Byte limit eviction
        val byBytes = LyricsCacheStore(folder.newFolder("lru-bytes"), maxEntries = 50, maxBytes = 900, clock = { now })
        byBytes.put(accountA, "b1", "\"v1\"", richDoc("A".repeat(200))); now += 10
        byBytes.put(accountA, "b2", "\"v1\"", richDoc("B".repeat(200))); now += 10
        assertTrue(byBytes.totalBytes(accountA) <= 900)
        assertNull(byBytes.get(accountA, "b1", "\"v1\""))
        assertNotNull(byBytes.get(accountA, "b2", "\"v1\""))
    }

    @Test fun recordingVersionMismatchInvalidatesAndEvictsStaleEntry() {
        val dir = folder.newFolder("version-check")
        val store = LyricsCacheStore(dir)
        store.put(accountA, "track-1", "\"v1\"", richDoc("version 1"))
        assertEquals("version 1", store.get(accountA, "track-1", "\"v1\"")!!.lines.single().text)

        // Reading with a newer version returns null and removes the stale entry
        assertNull(store.get(accountA, "track-1", "\"v2\""))
        assertNull(store.get(accountA, "track-1", "\"v1\""))
        assertEquals(0, store.entryCount(accountA))
    }

    @Test fun strictlyIsolatesSameOriginAndCrossOriginAccountsAndClearsPerAccount() {
        val dir = folder.newFolder("account-isolation")
        val store = LyricsCacheStore(dir)
        store.put(accountA, "shared-song", "\"v1\"", richDoc("Account A lyrics"))
        store.put(accountB, "shared-song", "\"v1\"", richDoc("Account B lyrics"))
        store.put(otherOriginA, "shared-song", "\"v1\"", richDoc("Other origin A lyrics"))

        assertEquals("Account A lyrics", store.get(accountA, "shared-song", "\"v1\"")!!.lines.single().text)
        assertEquals("Account B lyrics", store.get(accountB, "shared-song", "\"v1\"")!!.lines.single().text)
        assertEquals("Other origin A lyrics", store.get(otherOriginA, "shared-song", "\"v1\"")!!.lines.single().text)

        // Clearing Account A does not touch same-origin Account B or cross-origin Account A
        store.clearAccount(accountA)
        assertNull(store.get(accountA, "shared-song", "\"v1\""))
        assertEquals("Account B lyrics", store.get(accountB, "shared-song", "\"v1\"")!!.lines.single().text)
        assertEquals("Other origin A lyrics", store.get(otherOriginA, "shared-song", "\"v1\"")!!.lines.single().text)

        // clearAll removes everything
        store.clearAll()
        assertNull(store.get(accountB, "shared-song", "\"v1\""))
        assertNull(store.get(otherOriginA, "shared-song", "\"v1\""))
    }

    @Test fun offlineStoreMigratesLegacyInlineLyricsToPerTrackFilesAndCleansOrphans() {
        val dir = folder.newFolder("offline-migration")
        val track = song("migrated-1", "\"v2\"")
        val prevTrack = song("migrated-1", "\"v1\"")
        val currentLyrics = richDoc("Current offline line", supported = false, ref = null)
        val previousLyrics = richDoc("Previous offline line", supported = false, ref = null)

        // Write a legacy v1 library.json with inline lyrics & previousLyrics
        val legacyJson = JSONObject()
            .put("version", 1)
            .put("songs", JSONArray())
            .put("playlists", JSONArray())
            .put("downloads", JSONArray().put(
                JSONObject()
                    .put("song", writeSong(track))
                    .put("status", OfflineDownloadStatus.COMPLETE.name)
                    .put("lyricsStatus", OfflineLyricsStatus.COMPLETE.name)
                    .put("lyrics", writeLyrics(currentLyrics))
                    .put("completedBytes", 128L)
                    .put("previousSong", writeSong(prevTrack))
                    .put("previousBytes", 128L)
                    .put("previousLyrics", writeLyrics(previousLyrics))
                    .put("intentId", "11111111-1111-1111-1111-111111111111")
            ))
        dir.resolve("library.json").writeText(legacyJson.toString())

        val store = OfflineStore(dir)
        val migrated = store.read()
        val record = migrated.downloads.getValue(track.id)
        assertEquals(currentLyrics, record.lyrics)
        assertEquals(previousLyrics, record.previousLyrics)

        // library.json should no longer embed inline lyrics blobs
        val rewrittenIndexText = dir.resolve("library.json").readText()
        assertFalse(rewrittenIndexText.contains("Current offline line"))
        assertFalse(rewrittenIndexText.contains("Previous offline line"))
        val downloadRow = JSONObject(rewrittenIndexText).getJSONArray("downloads").getJSONObject(0)
        assertNull(downloadRow.optJSONObject("lyrics"))
        assertNull(downloadRow.optJSONObject("previousLyrics"))
        assertNotNull(downloadRow.text("lyricsFile"))
        assertNotNull(downloadRow.text("previousLyricsFile"))

        val lyricFiles = store.lyricsDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
        assertEquals(2, lyricFiles.size)

        // Updating non-lyrics metadata does not rewrite unchanged per-track lyrics files
        val currentFile = store.lyricsFile(downloadRow.text("lyricsFile")!!)
        assertTrue(currentFile.setLastModified(1_700_000_000_000L))
        store.write(migrated.copy(downloads = mapOf(track.id to record.copy(completedBytes = 256L))))
        assertEquals(1_700_000_000_000L, currentFile.lastModified())

        // Cold read from migrated files preserves full lyrics
        val coldRead = OfflineStore(dir).read().downloads.getValue(track.id)
        assertEquals(currentLyrics, coldRead.lyrics)
        assertEquals(previousLyrics, coldRead.previousLyrics)

        // Dropping previousLyrics prunes its orphaned file
        store.write(migrated.copy(downloads = mapOf(track.id to record.copy(previousSong = null, previousLyrics = null, previousBytes = 0))))
        val afterPrune = store.lyricsDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
        assertEquals(1, afterPrune.size)

        // Removing the download prunes all lyrics files
        store.write(migrated.copy(downloads = emptyMap()))
        val afterDelete = store.lyricsDir.listFiles().orEmpty().filter { it.isFile && it.name.endsWith(".json") }
        assertTrue(afterDelete.isEmpty())
    }

    @Test fun coordinatorUsesCacheToAvoidNetworkAndBypassesOnRetryCalibrationPublishedAndVersionChange() = runTest {
        val cache = LyricsCacheStore(folder.newFolder("coord-cache"))
        val api = CacheTestApi()
        val conn = connection("acc-a", api)
        val trackV1 = song("s1", "\"v1\"")
        val trackV2 = song("s1", "\"v2\"")
        val otherTrack = song("s2", "\"v1\"")
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = LyricsCoordinator(this, dispatcher, lyricsCache = cache)

        // 1. First load fetches from API and populates cache
        api.onRead = { id, _ -> richDoc("Server $id v1", translationState = LyricTranslationStatus.READY) }
        coordinator.activate(conn, trackV1)
        advanceUntilIdle()
        assertEquals(1, api.reads.size)
        assertEquals("Server s1 v1", coordinator.state.value.lines.single().text)

        // 2. Switch to another song and back -> cache hit, NO network request
        coordinator.activate(conn, otherTrack)
        advanceUntilIdle()
        assertEquals(2, api.reads.size)

        coordinator.activate(conn, trackV1)
        advanceUntilIdle()
        assertEquals(2, api.reads.size)
        assertEquals("Server s1 v1", coordinator.state.value.lines.single().text)

        // 3. Explicit retry forces network refresh and overwrites cache
        api.onRead = { _, _ -> richDoc("Refreshed v1", translationState = LyricTranslationStatus.READY) }
        coordinator.retry()
        advanceUntilIdle()
        assertEquals(3, api.reads.size)
        assertEquals("Refreshed v1", coordinator.state.value.lines.single().text)
        assertEquals("Refreshed v1", cache.get(accountA, trackV1.id, trackV1.recordingVersion)!!.lines.single().text)

        // 4. Explicit published lyrics (refresh/rescrape/candidate) overwrites cache
        val published = richDoc("Published candidate", translationState = LyricTranslationStatus.READY)
        coordinator.showPublishedLyrics(conn, trackV1, published)
        advanceUntilIdle()
        assertEquals("Published candidate", cache.get(accountA, trackV1.id, trackV1.recordingVersion)!!.lines.single().text)

        // 5. Calibration forces network fetch and overwrites cache
        val calibrated = richDoc("Calibrated local", translationState = LyricTranslationStatus.READY)
        api.onRead = { _, _ -> richDoc("Calibrated server", translationState = LyricTranslationStatus.READY) }
        coordinator.refreshAfterCalibration(conn, trackV1, calibrated)
        advanceUntilIdle()
        assertEquals(4, api.reads.size)
        assertEquals("Calibrated server", cache.get(accountA, trackV1.id, trackV1.recordingVersion)!!.lines.single().text)

        // 6. Recording version change invalidates cache and fetches fresh
        api.onRead = { _, _ -> richDoc("Server s1 v2", translationState = LyricTranslationStatus.READY) }
        coordinator.activate(conn, trackV2)
        advanceUntilIdle()
        assertEquals(5, api.reads.size)
        assertEquals("Server s1 v2", coordinator.state.value.lines.single().text)
        assertEquals("Server s1 v2", cache.get(accountA, trackV2.id, trackV2.recordingVersion)!!.lines.single().text)
    }

    @Test fun coordinatorCachesEmpty404AndSkipsCachingPendingOrFailedAndSupportsTranslateFromCache() = runTest {
        val cache = LyricsCacheStore(folder.newFolder("coord-states"))
        val api = CacheTestApi()
        val conn = connection("acc-a", api)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = LyricsCoordinator(this, dispatcher, pollIntervalMs = 0, maxPollAttempts = 1, lyricsCache = cache)

        // 404 lyrics_not_found -> EMPTY -> cached
        val emptySong = song("s-empty", "\"v1\"")
        api.onRead = { _, _ -> throw ApiFailure(Failure.REQUEST, httpStatus = 404, reason = "lyrics_not_found") }
        coordinator.activate(conn, emptySong)
        advanceUntilIdle()
        assertEquals(LyricStatus.EMPTY, coordinator.state.value.status)
        assertEquals(1, api.reads.size)

        coordinator.clear()
        coordinator.activate(conn, emptySong)
        advanceUntilIdle()
        assertEquals(LyricStatus.EMPTY, coordinator.state.value.status)
        assertEquals(1, api.reads.size)

        // FAILED -> NOT cached
        val failedSong = song("s-fail", "\"v1\"")
        api.onRead = { _, _ -> throw ApiFailure(Failure.NETWORK) }
        coordinator.activate(conn, failedSong)
        advanceUntilIdle()
        assertEquals(LyricStatus.FAILED, coordinator.state.value.status)
        assertNull(cache.get(accountA, failedSong.id, failedSong.recordingVersion))

        // PENDING -> NOT cached
        val pendingSong = song("s-pending", "\"v1\"")
        api.onRead = { _, _ -> richDoc("Pending", translationState = LyricTranslationStatus.PENDING, ref = "pending-ref") }
        coordinator.activate(conn, pendingSong)
        advanceUntilIdle()
        assertEquals(LyricTranslationStatus.PENDING, coordinator.state.value.translationState)
        assertNull(cache.get(accountA, pendingSong.id, pendingSong.recordingVersion))

        // Cached IDLE + translationSupported -> explicit requestTranslation obtains fresh ref and caches READY
        val idleSong = song("s-idle", "\"v1\"")
        cache.put(accountA, idleSong.id, idleSong.recordingVersion, richDoc("Original", translationState = LyricTranslationStatus.IDLE, supported = true))
        api.reads.clear()
        api.onRead = { _, _ -> richDoc("Original", translationState = LyricTranslationStatus.IDLE, supported = true, ref = "fresh-ref") }
        api.onTranslate = { _, ref ->
            assertEquals("fresh-ref", ref)
            richDoc("Original", translationState = LyricTranslationStatus.READY, supported = true, ref = "done-ref")
        }
        coordinator.activate(conn, idleSong)
        advanceUntilIdle()
        assertEquals(0, api.reads.size)
        coordinator.requestTranslation()
        advanceUntilIdle()
        assertEquals(1, api.reads.size)
        assertEquals(listOf("fresh-ref"), api.translations)
        assertEquals(LyricTranslationStatus.READY, coordinator.state.value.translationState)
        assertEquals(LyricTranslationStatus.READY, cache.get(accountA, idleSong.id, idleSong.recordingVersion)!!.translationState)
    }

    @Test fun coordinatorAndOfflineRepoIsolateSameOriginAccountSwitchAndClearOnRevokeOrCacheClear() = runBlocking<Unit> {
        val repo = OfflineMediaRepository(RuntimeEnvironment.getApplication())
        val apiA = CacheTestApi().apply { onRead = { _, _ -> richDoc("Only for A") } }
        val apiB = CacheTestApi().apply { onRead = { _, _ -> richDoc("Only for B") } }
        val connA = connection("acc-a", apiA)
        val connB = connection("acc-b", apiB)
        val shared = song("shared-track", "\"v1\"")

        try {
            repo.attach(connA)
            repo.lyricsCache.put(accountA, shared.id, shared.recordingVersion, richDoc("Only for A"))
            assertEquals("Only for A", repo.lyricRequests.lyricsCache!!.get(accountA, shared.id, shared.recordingVersion)!!.lines.single().text)

            // Same-origin Account B never reads Account A's cached lyrics
            repo.attach(connB)
            val guarded = requireNotNull(repo.lyricRequests.lyricsCache)
            assertNull(guarded.get(accountB, shared.id, shared.recordingVersion))
            repo.lyricsCache.put(accountB, shared.id, shared.recordingVersion, richDoc("Only for B"))

            // Clearing Account B's cache leaves Account A intact
            repo.clearCache(connB)
            assertNull(guarded.get(accountB, shared.id, shared.recordingVersion))
            assertEquals("Only for A", guarded.get(accountA, shared.id, shared.recordingVersion)!!.lines.single().text)

            // Revoking Account A clears Account A's cache and blocks future reads/writes while revoked
            repo.revoke(accountA)
            assertNull(guarded.get(accountA, shared.id, shared.recordingVersion))
            guarded.put(accountA, shared.id, shared.recordingVersion, richDoc("Blocked while revoked"))
            assertNull(guarded.get(accountA, shared.id, shared.recordingVersion))
        } finally {
            repo.detach()
            repo.clearAllLyricsCache()
        }
    }

    @Test fun inFlightWriteBackIsBlockedAfterClearAccountRevokeOrCoordinatorClear() = runTest {
        val cache = LyricsCacheStore(folder.newFolder("inflight-epoch"))
        val track = song("inflight-1", "\"v1\"")

        // 1. Direct epoch guard: clearAccount bumps epoch so stale putIfEpoch is rejected
        val epochBeforeClear = cache.epoch(accountA)
        cache.clearAccount(accountA)
        assertFalse(cache.putIfEpoch(accountA, epochBeforeClear, track.id, track.recordingVersion, richDoc("Stale write")))
        assertNull(cache.get(accountA, track.id, track.recordingVersion))

        // 2. End-to-end: clearAccount during an in-flight network read blocks write-back
        val api = CacheTestApi()
        val conn = connection("acc-a", api)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = LyricsCoordinator(this, dispatcher, lyricsCache = cache)
        api.onRead = { _, _ ->
            // Simulate concurrent cache clear while network GET is in flight
            cache.clearAccount(accountA)
            richDoc("Late response from before clear")
        }
        coordinator.activate(conn, track)
        advanceUntilIdle()
        assertNull(cache.get(accountA, track.id, track.recordingVersion))

        // 3. End-to-end: coordinator.clear() before syncCacheLocked runs blocks write-back
        coordinator.activate(conn, song("inflight-2", "\"v1\""))
        api.onRead = { _, _ -> richDoc("Initial") }
        advanceUntilIdle()
        val track2 = song("inflight-2", "\"v1\"")
        cache.clearAccount(accountA)
        coordinator.showPublishedLyrics(conn, track2, richDoc("Published before logout"))
        coordinator.clear()
        advanceUntilIdle()
        assertNull(cache.get(accountA, track2.id, track2.recordingVersion))
    }

    @Test fun downloadedIdleLyricsDisplayWithoutNetworkAndCanTranslateOnline() = runTest {
        val track = song("dl-idle", "\"v1\"")
        val offlineIdle = richDoc(
            text = "Downloaded original",
            translationState = LyricTranslationStatus.IDLE,
            supported = true,
            ref = null,
        )
        val api = CacheTestApi().apply {
            onRead = { _, _ ->
                richDoc(
                    text = "Downloaded original",
                    translationState = LyricTranslationStatus.IDLE,
                    supported = true,
                    ref = "fresh-online-ref",
                )
            }
            onTranslate = { _, ref ->
                assertEquals("fresh-online-ref", ref)
                richDoc(
                    text = "Downloaded original",
                    translationState = LyricTranslationStatus.READY,
                    supported = true,
                    ref = "done-ref",
                )
            }
        }
        val conn = connection("acc-a", api)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val coordinator = LyricsCoordinator(
            this,
            dispatcher,
            savedLyrics = { _, target -> if (target.id == track.id) offlineIdle else null },
        )

        // 1. Offline terminal IDLE lyrics display with zero network requests and retain translation capability
        coordinator.activate(conn, track)
        advanceUntilIdle()
        assertTrue(api.reads.isEmpty())
        assertEquals(LyricStatus.READY, coordinator.state.value.status)
        assertEquals("Downloaded original", coordinator.state.value.lines.single().text)
        assertTrue(coordinator.state.value.translationSupported)
        assertEquals(LyricTranslationStatus.IDLE, coordinator.state.value.translationState)

        // 2. Explicit requestTranslation transparently fetches fresh resultRef and posts translation
        coordinator.requestTranslation()
        advanceUntilIdle()
        assertEquals(1, api.reads.size)
        assertEquals(listOf("fresh-online-ref"), api.translations)
        assertEquals(LyricTranslationStatus.READY, coordinator.state.value.translationState)

        // 3. showPublishedLyrics with IDLE and null resultRef also permits explicit requestTranslation
        api.reads.clear()
        api.translations.clear()
        coordinator.showPublishedLyrics(conn, track, offlineIdle)
        advanceUntilIdle()
        coordinator.requestTranslation()
        advanceUntilIdle()
        assertEquals(1, api.reads.size)
        assertEquals(listOf("fresh-online-ref"), api.translations)
        assertEquals(LyricTranslationStatus.READY, coordinator.state.value.translationState)
    }

    private class CacheTestApi : AccountApi {
        val reads = mutableListOf<Pair<String, String?>>()
        val translations = mutableListOf<String>()
        var onRead: (String, String?) -> LyricDocument = { _, _ -> LyricDocument() }
        var onTranslate: (String, String) -> LyricDocument = { _, _ -> LyricDocument() }

        override fun lyrics(songId: String, resultRef: String?): LyricDocument {
            reads += songId to resultRef
            return onRead(songId, resultRef)
        }

        override fun translateLyrics(resultRef: String): LyricDocument {
            translations += resultRef
            return onTranslate("", resultRef)
        }

        override fun translateLyrics(songId: String, resultRef: String): LyricDocument {
            translations += resultRef
            return onTranslate(songId, resultRef)
        }

        override fun songs(query: String, offset: Int) = SongPage(emptyList(), offset, false)
        override fun favorites(): List<Song> = emptyList()
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
    }
}
