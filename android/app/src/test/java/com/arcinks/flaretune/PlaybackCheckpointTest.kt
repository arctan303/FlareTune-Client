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
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress

@OptIn(ExperimentalCoroutinesApi::class)
class PlaybackCheckpointTest {

    private fun song(id: String, canPlay: Boolean = true) = Song(
        id = id,
        title = "Title $id",
        artist = "Artist $id",
        album = "Album",
        durationSeconds = 200.0,
        audioUrl = if (canPlay) "https://music.example/media/$id.mp3" else "",
        availability = if (canPlay) TrackAvailability() else TrackAvailability(AvailabilityStatus.TEMPORARILY_UNAVAILABLE),
    )

    @Test fun jsonStoreIsolatesAppliedRevisionsPerOriginAndAccountAndDefaultsDeviceLabelToAndroid() {
        assertEquals("Android", defaultAndroidDeviceLabel())
        val storage = CheckpointMemoryStorage()
        val store = JsonPlaybackCheckpointStore(storage)
        val deviceId1 = store.deviceId()
        val deviceId2 = store.deviceId()
        assertTrue(deviceId1.startsWith("android-"))
        assertEquals(deviceId1, deviceId2)
        assertEquals("Android", store.deviceLabel())

        val acctA = HistoryIdentity("https://music.example", "acct-a")
        val acctB = HistoryIdentity("https://music.example", "acct-b")
        val acctAOtherOrigin = HistoryIdentity("https://other.example", "acct-a")

        store.writeAppliedCheckpoint(acctA, AppliedPlaybackCheckpoint(7L))
        store.writeAppliedCheckpoint(acctB, AppliedPlaybackCheckpoint(2L))
        store.writeAppliedCheckpoint(acctAOtherOrigin, AppliedPlaybackCheckpoint(11L))

        assertEquals(7L, store.readAppliedCheckpoint(acctA)?.revision)
        assertEquals(2L, store.readAppliedCheckpoint(acctB)?.revision)
        assertEquals(11L, store.readAppliedCheckpoint(acctAOtherOrigin)?.revision)

        // Lower revision must not overwrite a higher applied revision.
        store.writeAppliedCheckpoint(acctA, AppliedPlaybackCheckpoint(4L))
        assertEquals(7L, store.readAppliedCheckpoint(acctA)?.revision)

        val claimed = AppliedPlaybackCheckpoint(7L, locallyClaimed = true)
        store.writeAppliedCheckpoint(acctA, claimed)
        store.writeAppliedCheckpoint(acctA, AppliedPlaybackCheckpoint(7L, checkpointSelectionFingerprint("first", listOf(song("first")))))
        assertEquals(claimed, JsonPlaybackCheckpointStore(storage).readAppliedCheckpoint(acctA))

        // Clearing account A does not touch account B, other origin, or deviceId.
        store.clearAccount(acctA)
        assertNull(store.readAppliedCheckpoint(acctA))
        assertEquals(2L, store.readAppliedCheckpoint(acctB)?.revision)
        assertEquals(11L, store.readAppliedCheckpoint(acctAOtherOrigin)?.revision)
        assertEquals(deviceId1, store.deviceId())
    }

    @Test fun payloadBuilderAndFingerprintIgnorePositionDriftAndCapTo50() {
        val songs = (1..80).map { song("track_$it") }
        val snap1 = PlaybackSnapshot(current = songs[59], queue = songs, currentIndex = 59, positionMs = 12_150L)
        val snap2 = PlaybackSnapshot(current = songs[59], queue = songs, currentIndex = 59, positionMs = 95_890L)
        val snap3 = PlaybackSnapshot(current = songs[60], queue = songs, currentIndex = 60, positionMs = 12_150L)

        val p1 = buildPlaybackCheckpointPayload(snap1, "dev-1", "Android")!!
        val p2 = buildPlaybackCheckpointPayload(snap2, "dev-1", "Android")!!
        val p3 = buildPlaybackCheckpointPayload(snap3, "dev-1", "Android")!!

        assertEquals(50, p1.queueTrackIds.size)
        assertTrue("track_60" in p1.queueTrackIds)
        assertEquals("track_60", p1.queueTrackIds[p1.queueIndex])
        assertEquals(12.0, p1.positionSec, 0.001)
        assertEquals(95.0, p2.positionSec, 0.001)
        // Fingerprint depends only on trackId + queueIndex + queueTrackIds, NOT positionSec.
        assertEquals(checkpointSyncFingerprint(p1), checkpointSyncFingerprint(p2))
        assertNotEquals(checkpointSyncFingerprint(p1), checkpointSyncFingerprint(p3))

        // Invalid or null current track yields null.
        assertNull(buildPlaybackCheckpointPayload(PlaybackSnapshot(), "dev-1", "Android"))
        assertNull(buildPlaybackCheckpointPayload(PlaybackSnapshot(current = song("bad/id")), "dev-1", "Android"))
    }

    @Test fun legacyYouTubeCurrentAndQueueUseTheCanonicalCheckpointIds() {
        val local = song("trk_local")
        val legacyCurrent = song("yt:abcDEF123_4")
        val legacyNext = song("yt:xyzDEF456-7")
        val current = song("trk_youtube_abcDEF123_4")
        val next = song("trk_youtube_xyzDEF456-7")
        val snapshot = PlaybackSnapshot(
            current = legacyCurrent,
            queue = listOf(local, legacyCurrent, current, legacyNext, song("yt:invalid")),
            currentIndex = 1,
            positionMs = 45_125L,
        )
        val payload = buildPlaybackCheckpointPayload(snapshot, "android-1", "Android")!!

        assertEquals(current.id, payload.trackId)
        assertEquals(listOf(local.id, current.id, next.id), payload.queueTrackIds)
        assertEquals(1, payload.queueIndex)
        assertEquals(45.0, payload.positionSec, 0.001)
        assertEquals(
            checkpointSelectionFingerprint(legacyCurrent.id, listOf(local, legacyCurrent, legacyNext)),
            checkpointSelectionFingerprint(current.id, listOf(local, current, next)),
        )
        assertNotEquals(
            checkpointSelectionFingerprint(current.id, listOf(local, current, next)),
            checkpointSelectionFingerprint(current.id, listOf(local, next, current)),
        )

        val detail = PlaybackCheckpointDetail(
            summary = PlaybackCheckpointSummary(11L, 1000L, current.id, 60.0, "web-1", "Web"),
            queueTrackIds = payload.queueTrackIds,
            queueIndex = payload.queueIndex,
            track = current,
            queueTracks = listOf(local, current, next),
            unavailableTrackIds = emptyList(),
        )
        val plan = resolveCheckpointResumePlan(detail, legacyCurrent.id, snapshot.positionMs)!!
        assertEquals(listOf(local, current, next), plan.songs)
        assertEquals(1, plan.targetIndex)
        assertEquals(45_125L, plan.positionMs)
        assertFalse(plan.targetTrackReplaced)

        val masked = resolveCheckpointResumePlan(
            detail.copy(unavailableTrackIds = listOf(legacyNext.id)),
            legacyCurrent.id,
            snapshot.positionMs,
        )!!
        assertEquals(listOf(local, current), masked.songs)
        assertEquals(1, masked.skippedCount)
    }

    @Test fun resumePlanSkipsUnavailableTracksAndPreservesLocalPositionOnlyForSameTrack() {
        val t1 = song("t1")
        val t2Unavail = song("t2", canPlay = false)
        val t3 = song("t3")

        val detail = PlaybackCheckpointDetail(
            summary = PlaybackCheckpointSummary(5L, 1000L, "t1", 65.5, "web-1", "Web"),
            queueTrackIds = listOf("t1", "t2", "t3"),
            queueIndex = 0,
            track = t1,
            queueTracks = listOf(t1, t2Unavail, t3),
            unavailableTrackIds = listOf("t2"),
        )

        // Same track with existing local position -> preserves local positionMs (not remote positionSec).
        val sameTrack = resolveCheckpointResumePlan(detail, localCurrentTrackId = "t1", localPositionMs = 42_000L)!!
        assertEquals(listOf("t1", "t3"), sameTrack.songs.map { it.id })
        assertEquals(0, sameTrack.targetIndex)
        assertEquals(42_000L, sameTrack.positionMs)
        assertEquals(1, sameTrack.skippedCount)
        assertFalse(sameTrack.targetTrackReplaced)

        // Different track -> starts at 0ms even if local player had position on another track.
        val differentTrack = resolveCheckpointResumePlan(detail, localCurrentTrackId = "t3", localPositionMs = 42_000L)!!
        assertEquals(0, differentTrack.targetIndex)
        assertEquals(0L, differentTrack.positionMs)

        // Target track itself unavailable -> advances to next playable track at 0ms.
        val skippedTarget = resolveCheckpointResumePlan(
            PlaybackCheckpointDetail(
                summary = PlaybackCheckpointSummary(6L, 2000L, "t2", 88.0, "web-1", "Web"),
                queueTrackIds = listOf("t1", "t2", "t3"),
                queueIndex = 1,
                track = t2Unavail,
                queueTracks = listOf(t1, t2Unavail, t3),
                unavailableTrackIds = listOf("t2"),
            ),
            localCurrentTrackId = "t1",
            localPositionMs = 30_000L,
        )!!
        assertEquals(listOf("t1", "t3"), skippedTarget.songs.map { it.id })
        assertEquals(1, skippedTarget.targetIndex)
        assertEquals(0L, skippedTarget.positionMs)
        assertEquals(1, skippedTarget.skippedCount)
        assertTrue(skippedTarget.targetTrackReplaced)

        val skippedTail = resolveCheckpointResumePlan(
            detail.copy(
                summary = detail.summary.copy(trackId = "t2"),
                queueTrackIds = listOf("t1", "t3", "t2"),
                queueIndex = 2,
                track = t2Unavail,
                queueTracks = listOf(t1, t3, t2Unavail),
                unavailableTrackIds = listOf("t2"),
            ),
        )!!
        assertEquals("t3", skippedTail.songs[skippedTail.targetIndex].id)
        assertEquals(0L, skippedTail.positionMs)

        // All unavailable -> null.
        val none = resolveCheckpointResumePlan(
            PlaybackCheckpointDetail(
                summary = PlaybackCheckpointSummary(7L, 3000L, "t2", 10.0, "web-1", "Web"),
                queueTrackIds = listOf("t2"),
                queueIndex = 0,
                track = t2Unavail,
                queueTracks = listOf(t2Unavail),
                unavailableTrackIds = listOf("t2"),
            ),
        )
        assertNull(none)
    }

    @Test fun flareTuneApiParsesSyncStateCheckpointGetPutAndDeleteContracts() {
        val certificate = HeldCertificate.Builder()
            .addSubjectAlternativeName(InetAddress.getLoopbackAddress().hostAddress!!)
            .addSubjectAlternativeName("localhost")
            .build()
        val serverTls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        val server = MockWebServer().apply { useHttps(serverTls.sslSocketFactory(), false); start() }
        val base = OkHttpClient.Builder().sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager).build()
        val network = SessionNetwork(InstanceAddress.parse(server.url("/").toString()), baseClient = base)
        try {
            val api = FlareTuneApi(network)
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json")
                    .setHeader("Set-Cookie", "$SESSION_COOKIE_NAME=tok-1; Path=/; Secure; HttpOnly; Max-Age=3600")
                    .setBody(
                        JSONObject().put("ok", true).put(
                            "data",
                            JSONObject().put("authenticated", true).put("mustChangePassword", false)
                                .put("csrfToken", "csrf-123")
                                .put(
                                    "user",
                                    JSONObject().put("accountId", "acct-1").put("username", "alice")
                                        .put("displayName", "Alice"),
                                ),
                        ).toString(),
                    ),
            )
            api.login("alice", "pw")
            server.takeRequest() // /api/auth/login
            // 1. sync-state with playbackCheckpoint summary
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    JSONObject().put("ok", true).put(
                        "data",
                        JSONObject()
                            .put("catalogRevision", 12)
                            .put("libraryRevision", 5)
                            .put(
                                "playbackCheckpoint",
                                JSONObject()
                                    .put("revision", 9)
                                    .put("updatedAt", 1_796_817_600_000L)
                                    .put("trackId", "trk_1")
                                    .put("positionSec", 45.25)
                                    .put("deviceId", "web-chrome")
                                    .put("deviceLabel", "Web"),
                            ),
                    ).toString(),
                ),
            )
            val sync = api.syncState()!!
            assertEquals(12L, sync.catalogRevision)
            assertEquals(5L, sync.libraryRevision)
            assertEquals(9L, sync.playbackCheckpoint?.revision)
            assertEquals("trk_1", sync.playbackCheckpoint?.trackId)
            assertEquals("Web", sync.playbackCheckpoint?.deviceLabel)

            // 2. GET /api/account/playback-checkpoint
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    JSONObject().put("ok", true).put(
                        "data",
                        JSONObject().put(
                            "checkpoint",
                            JSONObject()
                                .put("revision", 9)
                                .put("updatedAt", 1_796_817_600_000L)
                                .put("trackId", "trk_1")
                                .put("positionSec", 45.25)
                                .put("deviceId", "web-chrome")
                                .put("deviceLabel", "Web")
                                .put("queueTrackIds", JSONArray(listOf("trk_1", "trk_dead")))
                                .put("queueIndex", 0)
                                .put(
                                    "track",
                                    JSONObject().put("id", "trk_1").put("title", "Song 1").put("artist", "A")
                                        .put("duration", 180).put("audioUrl", "/media/trk_1.mp3"),
                                )
                                .put(
                                    "queueTracks",
                                    JSONArray().put(
                                        JSONObject().put("id", "trk_1").put("title", "Song 1").put("artist", "A")
                                            .put("duration", 180).put("audioUrl", "/media/trk_1.mp3"),
                                    ),
                                )
                                .put("unavailableTrackIds", JSONArray(listOf("trk_dead"))),
                        ),
                    ).toString(),
                ),
            )
            val detail = api.getPlaybackCheckpoint()!!
            assertEquals(listOf("trk_1", "trk_dead"), detail.queueTrackIds)
            assertEquals(listOf("trk_dead"), detail.unavailableTrackIds)
            assertEquals("trk_1", detail.track?.id)
            assertEquals(1, detail.queueTracks.size)

            // 3. PUT /api/account/playback-checkpoint carries CSRF + expected account
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    JSONObject().put("ok", true).put(
                        "data",
                        JSONObject().put(
                            "checkpoint",
                            JSONObject()
                                .put("revision", 10)
                                .put("updatedAt", 1_796_817_700_000L)
                                .put("trackId", "trk_youtube_abcDEF123_4")
                                .put("positionSec", 60.0)
                                .put("deviceId", "android-1")
                                .put("deviceLabel", "Android"),
                        ),
                    ).toString(),
                ),
            )
            val saved = api.savePlaybackCheckpoint(
                PlaybackCheckpointPayload(
                    "yt:abcDEF123_4", 60.0,
                    listOf("yt:xyzDEF456-7", "trk_youtube_xyzDEF456-7", "yt:abcDEF123_4"),
                    2, "android-1", "Android",
                ),
            )
            assertEquals(10L, saved.revision)
            assertEquals("trk_youtube_abcDEF123_4", saved.trackId)
            server.takeRequest() // sync-state
            server.takeRequest() // GET checkpoint
            val putReq = server.takeRequest()
            assertEquals("PUT", putReq.method)
            assertEquals("/api/account/playback-checkpoint", putReq.path)
            assertEquals("csrf-123", putReq.getHeader("X-CSRF-Token"))
            assertEquals("FlareTune", putReq.getHeader("X-Requested-With"))
            assertEquals("acct-1", putReq.getHeader("X-FlareTune-Expected-Account"))
            val wireCheckpoint = JSONObject(putReq.body.readUtf8())
            assertEquals("trk_youtube_abcDEF123_4", wireCheckpoint.getString("trackId"))
            assertEquals("trk_youtube_xyzDEF456-7", wireCheckpoint.getJSONArray("queueTrackIds").getString(0))
            assertEquals("trk_youtube_abcDEF123_4", wireCheckpoint.getJSONArray("queueTrackIds").getString(1))
            assertEquals(2, wireCheckpoint.getJSONArray("queueTrackIds").length())
            assertEquals(1, wireCheckpoint.getInt("queueIndex"))

            // 4. DELETE /api/account/playback-checkpoint
            server.enqueue(
                MockResponse().setHeader("Content-Type", "application/json").setBody(
                    JSONObject().put("ok", true).put("data", JSONObject().put("cleared", true)).toString(),
                ),
            )
            api.clearPlaybackCheckpoint()
            val delReq = server.takeRequest()
            assertEquals("DELETE", delReq.method)
            assertEquals("/api/account/playback-checkpoint", delReq.path)
        } finally {
            network.retire()
            server.shutdown()
            base.dispatcher.executorService.shutdownNow()
            base.connectionPool.evictAll()
        }
    }

    @Test fun viewModelDebouncesTrackAndQueueChangesIgnoresPositionDriftAndFlushesOnPauseOrBackground() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { 10_000L },
            checkpointStore = store,
        )
        try {
            advanceUntilIdle()
            val s1 = song("s1")
            val s2 = song("s2")
            val s3 = song("s3")

            // Rapid track switches coalesce into a single debounced PUT after CHECKPOINT_SYNC_DEBOUNCE_MS.
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1, s2, s3), currentIndex = 0, positionMs = 1_000L, playing = true)
            advanceTimeBy(500L)
            runCurrent()
            assertEquals(0, api.savedPayloads.size)

            player.state.value = PlaybackSnapshot(current = s2, queue = listOf(s1, s2, s3), currentIndex = 1, positionMs = 0L, playing = true)
            advanceTimeBy(500L)
            runCurrent()
            assertEquals(0, api.savedPayloads.size)

            advanceTimeBy(CHECKPOINT_SYNC_DEBOUNCE_MS)
            runCurrent()
            assertEquals(1, api.savedPayloads.size)
            assertEquals("s2", api.savedPayloads.last().trackId)
            assertEquals("Android", api.savedPayloads.last().deviceLabel)

            // Position drift on same track + same queue does NOT trigger any write (even on pause/background).
            player.state.value = PlaybackSnapshot(current = s2, queue = listOf(s1, s2, s3), currentIndex = 1, positionMs = 45_000L, playing = true)
            advanceTimeBy(CHECKPOINT_SYNC_DEBOUNCE_MS * 2)
            runCurrent()
            assertEquals(1, api.savedPayloads.size)

            // Pause with unchanged track/queue fingerprint -> deduplicated.
            player.state.value = PlaybackSnapshot(current = s2, queue = listOf(s1, s2, s3), currentIndex = 1, positionMs = 60_000L, playing = false)
            advanceUntilIdle()
            assertEquals(1, api.savedPayloads.size)

            // Background with unchanged fingerprint -> deduplicated.
            model.setUiVisible(false)
            advanceUntilIdle()
            assertEquals(1, api.savedPayloads.size)

            // Track switch followed immediately by pause flushes immediately without waiting for debounce and without double write.
            player.state.value = PlaybackSnapshot(current = s3, queue = listOf(s1, s2, s3), currentIndex = 2, positionMs = 5_000L, playing = true)
            advanceTimeBy(300L)
            runCurrent()
            assertEquals(1, api.savedPayloads.size)

            player.state.value = PlaybackSnapshot(current = s3, queue = listOf(s1, s2, s3), currentIndex = 2, positionMs = 6_000L, playing = false)
            advanceTimeBy(CHECKPOINT_SYNC_DEBOUNCE_MS * 2)
            runCurrent()
            assertEquals(2, api.savedPayloads.size)
            assertEquals("s3", api.savedPayloads.last().trackId)

            // Queue change followed immediately by background flushes immediately.
            player.state.value = PlaybackSnapshot(current = s3, queue = listOf(s3, s1), currentIndex = 0, positionMs = 6_000L, playing = false)
            runCurrent()
            model.setUiVisible(false)
            advanceUntilIdle()
            assertEquals(3, api.savedPayloads.size)
            assertEquals(listOf("s3", "s1"), api.savedPayloads.last().queueTrackIds)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun initialSessionAutoSyncRestoresPausedQueueShowsSourceLabelAndClearsOnLocalChange() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val s1 = song("s1")
        val s2 = song("s2")
        val s3 = song("s3")
        val initialSummary = PlaybackCheckpointSummary(
            revision = 12L,
            updatedAt = 20_000L,
            trackId = "s2",
            positionSec = 50.0,
            deviceId = "web-desktop",
            deviceLabel = "Web",
        )
        api.remoteSyncCheckpoint = initialSummary
        api.remoteDetail = PlaybackCheckpointDetail(
            summary = initialSummary,
            queueTrackIds = listOf("s1", "s2", "s_dead"),
            queueIndex = 1,
            track = s2,
            queueTracks = listOf(s1, s2),
            unavailableTrackIds = listOf("s_dead"),
        )
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        var clock = 10_000L
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { clock },
            checkpointStore = store,
        )
        try {
            // Cold start triggers initial syncState -> silent auto-sync in paused state at 0ms (new track).
            advanceUntilIdle()
            assertEquals(1, player.restoredCalls.size)
            assertEquals(listOf("s1", "s2"), player.restoredCalls.single().first.map { it.id })
            assertEquals(1, player.restoredCalls.single().second)
            assertEquals(0L, player.restoredCalls.single().third)
            assertFalse(model.state.value.playback.playing)
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)
            // Pre-seeded fingerprint must prevent any redundant PUT after auto-sync.
            assertEquals(0, api.savedPayloads.size)

            val identity = HistoryIdentity("https://music.example", "acct-1")
            assertEquals(12L, store.readAppliedCheckpoint(identity)?.revision)

            // Ordinary 5-minute foreground checkAccountSync must NOT auto-switch queue even if remote revision increases.
            val newerSummary = initialSummary.copy(revision = 15L, trackId = "s3")
            api.remoteSyncCheckpoint = newerSummary
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = newerSummary,
                queueTrackIds = listOf("s3"),
                queueIndex = 0,
                track = s3,
                queueTracks = listOf(s3),
                unavailableTrackIds = emptyList(),
            )
            clock += 6 * 60_000L
            model.setUiVisible(true)
            advanceUntilIdle()
            assertEquals(1, player.restoredCalls.size)
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)

            // An ineffective UI command does not claim the imported queue.
            model.selectQueueItem(0)
            advanceUntilIdle()
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)

            // A system MediaSession play command resumes the same song while it buffers.
            player.state.value = player.state.value.copy(buffering = true)
            advanceUntilIdle()
            assertNull(model.state.value.syncedQueueSourceLabel)

            // Logout clears account-scoped checkpoint store & source label.
            model.logout()
            advanceUntilIdle()
            assertNull(store.readAppliedCheckpoint(identity))
            assertNull(model.state.value.syncedQueueSourceLabel)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun attachedPausedQueueIsPassiveAndWriteInFlightDrainsTheLatestLocalQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = CheckpointTestApi()
        val player = CheckpointTestPlayer()
        val oldSong = song("old")
        val newSong = song("new")
        player.restoreQueue(listOf(oldSong), 0, 5_000L, shuffle = false, repeatMode = 0)
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val model = ClientViewModel(
            connections = CheckpointTestConnections(ActiveConnection(network, api, auth)),
            player = player,
            ioDispatcher = dispatcher,
            checkpointStore = InMemoryPlaybackCheckpointStore(),
        )
        try {
            advanceUntilIdle()
            model.setUiVisible(false)
            advanceUntilIdle()
            assertTrue(api.savedPayloads.isEmpty())

            api.afterCheckpointWrite = { payload ->
                if (payload.trackId == oldSong.id) {
                    player.state.value = PlaybackSnapshot(newSong, listOf(newSong), 0)
                    runCurrent()
                    model.setUiVisible(false)
                    assertEquals(listOf(oldSong.id), api.savedPayloads.map { it.trackId })
                }
            }
            player.state.value = player.state.value.copy(playing = true)
            advanceUntilIdle()
            assertEquals(listOf(oldSong.id, newSong.id), api.savedPayloads.map { it.trackId })
            model.setUiVisible(false)
            advanceUntilIdle()
            assertEquals(2, api.savedPayloads.size)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun refreshingDuringAPausedLocalQueueEditDoesNotRestoreAnOlderWebQueue() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val api = CheckpointTestApi()
        val player = CheckpointTestPlayer()
        val local = song("local")
        player.state.value = PlaybackSnapshot(current = local, queue = listOf(local), currentIndex = 0)
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val model = ClientViewModel(
            connections = CheckpointTestConnections(ActiveConnection(network, api, auth)),
            player = player, ioDispatcher = dispatcher, checkpointStore = InMemoryPlaybackCheckpointStore(),
        )
        try {
            advanceUntilIdle()
            val web = song("older-web")
            val summary = PlaybackCheckpointSummary(10L, 12_000L, web.id, 0.0, "web-desktop", "Web")
            api.remoteSyncCheckpoint = summary
            api.remoteDetail = PlaybackCheckpointDetail(summary, listOf(web.id), 0, web, listOf(web), emptyList())
            val edited = listOf(local, song("added"))
            player.state.value = player.state.value.copy(queue = edited)
            runCurrent()
            assertTrue(api.savedPayloads.isEmpty())

            model.refresh()
            advanceUntilIdle()
            assertEquals(edited.map { it.id }, player.state.value.queue.map { it.id })
            assertTrue(player.restoredCalls.isEmpty())
            assertEquals(edited.map { it.id }, api.savedPayloads.single().queueTrackIds)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun activePlaybackIsNeverInterruptedByInitialSyncOrGlobalRefresh() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val s1 = song("s1")
        val s2 = song("s2")
        val remoteSummary = PlaybackCheckpointSummary(
            revision = 20L,
            updatedAt = 25_000L,
            trackId = "s2",
            positionSec = 40.0,
            deviceId = "web-desktop",
            deviceLabel = "Web",
        )
        api.remoteSyncCheckpoint = remoteSummary
        api.remoteDetail = PlaybackCheckpointDetail(
            summary = remoteSummary,
            queueTrackIds = listOf("s1", "s2"),
            queueIndex = 1,
            track = s2,
            queueTracks = listOf(s1, s2),
            unavailableTrackIds = emptyList(),
        )
        val player = CheckpointTestPlayer()
        // Already playing locally before session sync completes.
        player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1), currentIndex = 0, positionMs = 15_000L, playing = true)
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { 10_000L },
            checkpointStore = store,
        )
        try {
            advanceUntilIdle()
            assertEquals(0, player.restoredCalls.size)
            assertNull(model.state.value.syncedQueueSourceLabel)

            // Sidebar global refresh while playing also must NOT interrupt playback.
            model.refresh()
            advanceUntilIdle()
            assertEquals(0, player.restoredCalls.size)
            assertNull(model.state.value.syncedQueueSourceLabel)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun globalRefreshForcesSyncStateAndPreservesLocalPositionForSameTrackOrResetsForNewTrack() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val s1 = song("s1")
        val s2 = song("s2")
        val s3 = song("s3")
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { 10_000L },
            checkpointStore = store,
        )
        try {
            // Initial sync with no remote checkpoint completes initialSync.
            advanceUntilIdle()
            assertEquals(0, player.restoredCalls.size)

            // Local player is paused on s1 at 37_000ms.
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1), currentIndex = 0, positionMs = 37_000L, playing = false)
            advanceUntilIdle()
            api.savedPayloads.clear()

            // Remote updates queue on Web while still targeting same track s1 (within 5-min auto-sync interval).
            val sameTrackSummary = PlaybackCheckpointSummary(
                revision = 30L,
                updatedAt = 12_000L,
                trackId = "s1",
                positionSec = 99.0,
                deviceId = "web-desktop",
                deviceLabel = "Web",
            )
            api.remoteSyncCheckpoint = sameTrackSummary
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = sameTrackSummary,
                queueTrackIds = listOf("s1", "s2", "s3"),
                queueIndex = 0,
                track = s1,
                queueTracks = listOf(s1, s2, s3),
                unavailableTrackIds = emptyList(),
            )

            // Sidebar global refresh forces syncState -> silently syncs queue & preserves local 37_000ms for same track.
            model.refresh()
            advanceUntilIdle()
            assertEquals(1, player.restoredCalls.size)
            assertEquals(listOf("s1", "s2", "s3"), player.restoredCalls.last().first.map { it.id })
            assertEquals(0, player.restoredCalls.last().second)
            assertEquals(37_000L, player.restoredCalls.last().third)
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)
            assertEquals(0, api.savedPayloads.size)

            // Remote switches to a different track s2 -> next global refresh resets position to 0ms.
            val newTrackSummary = sameTrackSummary.copy(revision = 31L, trackId = "s2", positionSec = 80.0)
            api.remoteSyncCheckpoint = newTrackSummary
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = newTrackSummary,
                queueTrackIds = listOf("s1", "s2", "s3"),
                queueIndex = 1,
                track = s2,
                queueTracks = listOf(s1, s2, s3),
                unavailableTrackIds = emptyList(),
            )
            model.refresh()
            advanceUntilIdle()
            assertEquals(2, player.restoredCalls.size)
            assertEquals(1, player.restoredCalls.last().second)
            assertEquals(0L, player.restoredCalls.last().third)
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)
            assertEquals(0, api.savedPayloads.size)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun coldStartRetriesAnAppliedRevisionWhenTheLocalQueueOrderWasNotSaved() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val storage = CheckpointMemoryStorage()
        val api = CheckpointTestApi()
        val queue = listOf(song("trk_youtube_abcDEF123_4"), song("next"), song("last"))
        val summary = PlaybackCheckpointSummary(17L, 20_000L, queue.first().id, 0.0, "web", "Web")
        api.remoteSyncCheckpoint = summary
        api.remoteDetail = PlaybackCheckpointDetail(summary, queue.map { it.id }, 0, queue.first(), queue, emptyList())
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)

        suspend fun restartWith(localQueue: List<Song>, verify: (ClientViewModel, CheckpointTestPlayer) -> Unit) {
            val player = CheckpointTestPlayer().apply {
                state.value = PlaybackSnapshot(localQueue.first(), localQueue, 0, positionMs = 12_345L)
            }
            val model = ClientViewModel(
                connections = CheckpointTestConnections(connection), player = player, ioDispatcher = dispatcher,
                checkpointStore = JsonPlaybackCheckpointStore(storage),
            )
            try {
                advanceUntilIdle()
                verify(model, player)
            } finally {
                model.viewModelScope.cancel()
            }
        }

        try {
            val oldOrder = listOf(queue[0], queue[2], queue[1])
            repeat(2) {
                // The checkpoint receipt survives restart even when only the older local queue was saved.
                restartWith(oldOrder) { model, player ->
                    assertEquals(listOf(Triple(queue, 0, 12_345L)), player.restoredCalls)
                    assertEquals("Web", model.state.value.syncedQueueSourceLabel)
                }
            }
            assertEquals(2, api.checkpointDetailReads)
            val matchingLegacyQueue = listOf(song("yt:abcDEF123_4"), queue[1], queue[2])
            restartWith(matchingLegacyQueue) { model, player ->
                assertTrue(player.restoredCalls.isEmpty())
                assertEquals("Web", model.state.value.syncedQueueSourceLabel)
            }
            assertEquals(2, api.checkpointDetailReads)
            assertTrue(api.savedPayloads.isEmpty())
        } finally {
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun coldStartRespectsLocalTakeoverUntilACloudRevisionAdvances() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val storage = CheckpointMemoryStorage()
        val api = CheckpointTestApi()
        val webSong = song("web")
        val localSong = song("local")
        val summary = PlaybackCheckpointSummary(25L, 20_000L, webSong.id, 0.0, "web", "Web")
        val remote = PlaybackCheckpointDetail(summary, listOf(webSong.id), 0, webSong, listOf(webSong), emptyList())
        api.remoteSyncCheckpoint = summary
        api.remoteDetail = remote
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val firstPlayer = CheckpointTestPlayer()
        val firstModel = ClientViewModel(
            connections = CheckpointTestConnections(connection), player = firstPlayer, ioDispatcher = dispatcher,
            checkpointStore = JsonPlaybackCheckpointStore(storage),
        )

        try {
            advanceUntilIdle()
            assertEquals("Web", firstModel.state.value.syncedQueueSourceLabel)

            val localSelection = PlaybackSnapshot(localSong, listOf(localSong), 0)
            firstPlayer.state.value = localSelection
            runCurrent()
            assertNull(firstModel.state.value.syncedQueueSourceLabel)
            firstModel.viewModelScope.cancel()
            assertTrue(api.savedPayloads.isEmpty())

            val restartedPlayer = CheckpointTestPlayer().apply { state.value = localSelection }
            val restartedModel = ClientViewModel(
                connections = CheckpointTestConnections(connection), player = restartedPlayer, ioDispatcher = dispatcher,
                checkpointStore = JsonPlaybackCheckpointStore(storage),
            )
            try {
                advanceUntilIdle()
                assertEquals(localSong, restartedPlayer.state.value.current)
                assertTrue(restartedPlayer.restoredCalls.isEmpty())
                assertNull(restartedModel.state.value.syncedQueueSourceLabel)
                assertEquals(1, api.checkpointDetailReads)

                val nextSummary = summary.copy(revision = 26L)
                api.remoteSyncCheckpoint = nextSummary
                api.remoteDetail = remote.copy(summary = nextSummary)
                restartedModel.refresh()
                advanceUntilIdle()
                assertEquals(webSong, restartedPlayer.state.value.current)
                assertEquals("Web", restartedModel.state.value.syncedQueueSourceLabel)
                assertEquals(2, api.checkpointDetailReads)
            } finally {
                restartedModel.viewModelScope.cancel()
            }
        } finally {
            firstModel.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun initialSyncFailureClosesEntryWindowSoLaterFiveMinuteSyncNeverAutoSwitches() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        api.failNextSyncState = true
        val s1 = song("s1")
        val remoteSummary = PlaybackCheckpointSummary(
            revision = 40L,
            updatedAt = 20_000L,
            trackId = "s1",
            positionSec = 10.0,
            deviceId = "web-desktop",
            deviceLabel = "Web",
        )
        api.remoteSyncCheckpoint = remoteSummary
        api.remoteDetail = PlaybackCheckpointDetail(
            summary = remoteSummary,
            queueTrackIds = listOf("s1"),
            queueIndex = 0,
            track = s1,
            queueTracks = listOf(s1),
            unavailableTrackIds = emptyList(),
        )
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        var clock = 10_000L
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { clock },
            checkpointStore = store,
        )
        try {
            // Initial syncState fails -> closes initial entry window.
            advanceUntilIdle()
            assertEquals(0, player.restoredCalls.size)
            assertNull(model.state.value.syncedQueueSourceLabel)

            // 6 minutes later, ordinary light reconciliation succeeds -> must NOT auto-switch queue.
            clock += 6 * 60_000L
            model.setUiVisible(true)
            advanceUntilIdle()
            assertEquals(0, player.restoredCalls.size)
            assertNull(model.state.value.syncedQueueSourceLabel)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun autoSyncMatchingExistingSnapshotStillClearsSourceLabelOnNaturalAutoAdvance() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val s1 = song("s1")
        val s2 = song("s2")
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val connections = CheckpointTestConnections(connection)
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { 10_000L },
            checkpointStore = store,
        )
        try {
            advanceUntilIdle()
            // Local player already has the exact same snapshot [s1, s2] at index 0, 20_000ms (paused).
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1, s2), currentIndex = 0, positionMs = 20_000L, playing = false)
            advanceUntilIdle()

            val sameSnapshotSummary = PlaybackCheckpointSummary(
                revision = 50L,
                updatedAt = 25_000L,
                trackId = "s1",
                positionSec = 10.0,
                deviceId = "web-desktop",
                deviceLabel = "Web",
            )
            api.remoteSyncCheckpoint = sameSnapshotSummary
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = sameSnapshotSummary,
                queueTrackIds = listOf("s1", "s2"),
                queueIndex = 0,
                track = s1,
                queueTracks = listOf(s1, s2),
                unavailableTrackIds = emptyList(),
            )
            // Global refresh restores the identical PlaybackSnapshot (StateFlow deduplicates re-emission).
            model.refresh()
            advanceUntilIdle()
            assertEquals("Web", model.state.value.syncedQueueSourceLabel)

            // Player naturally auto-advances to s2 without calling beginPlaybackCommand() -> label must clear.
            player.state.value = PlaybackSnapshot(current = s2, queue = listOf(s1, s2), currentIndex = 1, positionMs = 0L, playing = true)
            advanceUntilIdle()
            assertNull(model.state.value.syncedQueueSourceLabel)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun removingInactiveSavedAccountClearsItsCheckpointStoreWithoutTouchingActiveAccount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Android")
        val api = CheckpointTestApi()
        val player = CheckpointTestPlayer()
        val network = SessionNetwork(InstanceAddress.parse("https://music.example"))
        val auth = AuthSession(Account("acct-1", "alice", "member"), csrfToken = "csrf-1", mustChangePassword = false)
        val connection = ActiveConnection(network, api, auth)
        val inactiveAccount = SavedAccountSummary(
            accountKey = "acct-key-2",
            origin = "https://music.example",
            accountId = "acct-2",
            username = "bob",
            displayName = "Bob",
        )
        val activeAccount = SavedAccountSummary(
            accountKey = "acct-key-1",
            origin = "https://music.example",
            accountId = "acct-1",
            username = "alice",
            displayName = "Alice",
            active = true,
        )
        val connections = CheckpointTestConnections(
            current = connection,
            accounts = mutableListOf(activeAccount, inactiveAccount),
            activeKey = activeAccount.accountKey,
        )
        val activeIdentity = HistoryIdentity("https://music.example", "acct-1")
        val inactiveIdentity = HistoryIdentity("https://music.example", "acct-2")
        store.writeAppliedCheckpoint(activeIdentity, AppliedPlaybackCheckpoint(3L))
        store.writeAppliedCheckpoint(inactiveIdentity, AppliedPlaybackCheckpoint(9L))

        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { 10_000L },
            checkpointStore = store,
        )
        try {
            advanceUntilIdle()
            model.removeSavedAccount(inactiveAccount.accountKey, deleteDownloads = false)
            advanceUntilIdle()
            assertNull(store.readAppliedCheckpoint(inactiveIdentity))
            assertEquals(3L, store.readAppliedCheckpoint(activeIdentity)?.revision)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }
}

private class CheckpointMemoryStorage : HistoryStorage {
    private val map = mutableMapOf<String, String>()
    override fun read(key: String): String? = synchronized(map) { map[key] }
    override fun write(key: String, value: String) { synchronized(map) { map[key] = value } }
    override fun remove(key: String) { synchronized(map) { map.remove(key) } }
}

private class CheckpointTestApi : AccountApi {
    val savedPayloads = mutableListOf<PlaybackCheckpointPayload>()
    var afterCheckpointWrite: ((PlaybackCheckpointPayload) -> Unit)? = null
    var remoteSyncCheckpoint: PlaybackCheckpointSummary? = null
    var remoteDetail: PlaybackCheckpointDetail? = null
    var failNextSyncState: Boolean = false
    var checkpointDetailReads = 0
        private set
    private var nextRevision = 1L

    override fun syncState(): AccountSyncState {
        if (failNextSyncState) {
            failNextSyncState = false
            throw ApiFailure(Failure.NETWORK)
        }
        return AccountSyncState(1L, 1L, remoteSyncCheckpoint)
    }
    override fun getPlaybackCheckpoint(): PlaybackCheckpointDetail? {
        checkpointDetailReads++
        return remoteDetail
    }
    override fun savePlaybackCheckpoint(payload: PlaybackCheckpointPayload): PlaybackCheckpointSummary {
        savedPayloads += payload
        afterCheckpointWrite?.invoke(payload)
        return PlaybackCheckpointSummary(
            revision = nextRevision++,
            updatedAt = 1000L + nextRevision,
            trackId = payload.trackId,
            positionSec = payload.positionSec,
            deviceId = payload.deviceId,
            deviceLabel = payload.deviceLabel,
        )
    }
    override fun clearPlaybackCheckpoint() { remoteSyncCheckpoint = null; remoteDetail = null }
    override fun songs(query: String, offset: Int) = SongPage(emptyList(), 0, false)
    override fun favorites(): List<Song> = emptyList()
    override fun albums(offset: Int, language: String) = AlbumPage(emptyList(), 0, false)
    override fun album(id: String) = throw ApiFailure(Failure.REQUEST)
    override fun song(id: String) = throw ApiFailure(Failure.REQUEST)
    override fun changePassword(current: String, replacement: String) = Unit
    override fun logout() = Unit
}

private class CheckpointTestConnections(
    override var current: ActiveConnection?,
    private val accounts: MutableList<SavedAccountSummary> = mutableListOf(),
    private val activeKey: String? = null,
) : Connections {
    override val invalidations = MutableSharedFlow<ClientNotice>(extraBufferCapacity = 1)
    override val lastOrigin = "https://music.example"
    override val activeAccountKey: String? get() = activeKey
    override val savedAccounts: List<SavedAccountSummary> get() = accounts.toList()
    override suspend fun removeSavedAccount(accountKey: String) {
        accounts.removeAll { it.accountKey == accountKey }
    }
    override suspend fun restore() = current
    override suspend fun login(address: String, username: String, password: String) = current!!
    override suspend fun changePassword(current: String, replacement: String) = Unit
    override suspend fun logout() { current?.network?.retire(); current = null }
}

private class CheckpointTestPlayer : PlaybackGateway {
    override val state = MutableStateFlow(PlaybackSnapshot())
    override val imageLoader: ImageLoader? = null
    val restoredCalls = mutableListOf<Triple<List<Song>, Int, Long>>()
    override suspend fun connect(connection: ActiveConnection) = Unit
    override fun play(songs: List<Song>, index: Int) { state.value = PlaybackSnapshot(songs[index], songs, index, playing = true) }
    override fun restoreQueue(songs: List<Song>, currentIndex: Int, positionMs: Long, shuffle: Boolean, repeatMode: Int) {
        restoredCalls += Triple(songs, currentIndex, positionMs)
        state.value = PlaybackSnapshot(songs[currentIndex], songs, currentIndex, positionMs = positionMs, playing = false)
    }
    override fun clearQueue() { state.value = PlaybackSnapshot() }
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
