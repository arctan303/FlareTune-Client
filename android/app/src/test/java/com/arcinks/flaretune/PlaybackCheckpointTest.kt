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

    @Test fun jsonStoreIsolatesDismissedRevisionsPerOriginAndAccountAndKeepsStableDeviceId() {
        val storage = CheckpointMemoryStorage()
        val store = JsonPlaybackCheckpointStore(storage) { "Pixel 9\u0007Pro" }
        val deviceId1 = store.deviceId()
        val deviceId2 = store.deviceId()
        assertTrue(deviceId1.startsWith("android-"))
        assertEquals(deviceId1, deviceId2)
        assertEquals("Pixel 9Pro", store.deviceLabel())

        val acctA = HistoryIdentity("https://music.example", "acct-a")
        val acctB = HistoryIdentity("https://music.example", "acct-b")
        val acctAOtherOrigin = HistoryIdentity("https://other.example", "acct-a")

        store.writeDismissedRevision(acctA, 7L)
        store.writeDismissedRevision(acctB, 2L)
        store.writeDismissedRevision(acctAOtherOrigin, 11L)

        assertEquals(7L, store.readDismissedRevision(acctA))
        assertEquals(2L, store.readDismissedRevision(acctB))
        assertEquals(11L, store.readDismissedRevision(acctAOtherOrigin))

        // Lower revision must not overwrite a higher dismissed revision.
        store.writeDismissedRevision(acctA, 4L)
        assertEquals(7L, store.readDismissedRevision(acctA))

        // Clearing account A does not touch account B, other origin, or deviceId.
        store.clearAccount(acctA)
        assertEquals(0L, store.readDismissedRevision(acctA))
        assertEquals(2L, store.readDismissedRevision(acctB))
        assertEquals(11L, store.readDismissedRevision(acctAOtherOrigin))
        assertEquals(deviceId1, store.deviceId())
    }

    @Test fun payloadBuilderQuantizesPositionCapsTo50CenteredOnCurrentAndDeduplicates() {
        val songs = (1..80).map { song("track_$it") }
        val snap1 = PlaybackSnapshot(current = songs[59], queue = songs, currentIndex = 59, positionMs = 42_150L)
        val snap2 = PlaybackSnapshot(current = songs[59], queue = songs, currentIndex = 59, positionMs = 42_890L)

        val p1 = buildPlaybackCheckpointPayload(snap1, "dev-1", "Pixel")!!
        val p2 = buildPlaybackCheckpointPayload(snap2, "dev-1", "Pixel")!!

        assertEquals(50, p1.queueTrackIds.size)
        assertTrue("track_60" in p1.queueTrackIds)
        assertEquals("track_60", p1.queueTrackIds[p1.queueIndex])
        assertEquals(42.0, p1.positionSec, 0.001)
        assertEquals(checkpointSyncFingerprint(p1), checkpointSyncFingerprint(p2))

        // Invalid or null current track yields null.
        assertNull(buildPlaybackCheckpointPayload(PlaybackSnapshot(), "dev-1", "Pixel"))
        assertNull(buildPlaybackCheckpointPayload(PlaybackSnapshot(current = song("bad/id")), "dev-1", "Pixel"))
    }

    @Test fun resumePlanSkipsUnavailableTracksAndFallsBackCleanly() {
        val t1 = song("t1")
        val t2Unavail = song("t2", canPlay = false)
        val t3 = song("t3")

        // Target track available -> exact index and position.
        val exact = resolveCheckpointResumePlan(
            PlaybackCheckpointDetail(
                summary = PlaybackCheckpointSummary(5L, 1000L, "t1", 65.5, "web-1", "Web"),
                queueTrackIds = listOf("t1", "t2", "t3"),
                queueIndex = 0,
                track = t1,
                queueTracks = listOf(t1, t2Unavail, t3),
                unavailableTrackIds = listOf("t2"),
            ),
        )!!
        assertEquals(listOf("t1", "t3"), exact.songs.map { it.id })
        assertEquals(0, exact.targetIndex)
        assertEquals(65_500L, exact.positionMs)
        assertEquals(1, exact.skippedCount)
        assertFalse(exact.targetTrackReplaced)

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
        )!!
        assertEquals(listOf("t1", "t3"), skippedTarget.songs.map { it.id })
        assertEquals(1, skippedTarget.targetIndex)
        assertEquals(0L, skippedTarget.positionMs)
        assertEquals(1, skippedTarget.skippedCount)
        assertTrue(skippedTarget.targetTrackReplaced)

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
                                    .put("deviceLabel", "Web · Chrome"),
                            ),
                    ).toString(),
                ),
            )
            val sync = api.syncState()!!
            assertEquals(12L, sync.catalogRevision)
            assertEquals(5L, sync.libraryRevision)
            assertEquals(9L, sync.playbackCheckpoint?.revision)
            assertEquals("trk_1", sync.playbackCheckpoint?.trackId)
            assertEquals("Web · Chrome", sync.playbackCheckpoint?.deviceLabel)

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
                                .put("deviceLabel", "Web · Chrome")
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
                                .put("trackId", "trk_1")
                                .put("positionSec", 60.0)
                                .put("deviceId", "android-1")
                                .put("deviceLabel", "Pixel"),
                        ),
                    ).toString(),
                ),
            )
            val saved = api.savePlaybackCheckpoint(
                PlaybackCheckpointPayload("trk_1", 60.0, listOf("trk_1"), 0, "android-1", "Pixel"),
            )
            assertEquals(10L, saved.revision)
            server.takeRequest() // sync-state
            server.takeRequest() // GET checkpoint
            val putReq = server.takeRequest()
            assertEquals("PUT", putReq.method)
            assertEquals("/api/account/playback-checkpoint", putReq.path)
            assertEquals("csrf-123", putReq.getHeader("X-CSRF-Token"))
            assertEquals("FlareTune", putReq.getHeader("X-Requested-With"))
            assertEquals("acct-1", putReq.getHeader("X-FlareTune-Expected-Account"))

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

    @Test fun viewModelSyncThrottlingPauseBackgroundExplicitAndRemoteResumeWithAccountIsolation() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Pixel")
        val api = CheckpointTestApi()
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
            advanceUntilIdle()
            val s1 = song("s1")
            val s2 = song("s2")
            // Start playing -> no checkpoint write yet.
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1, s2), currentIndex = 0, positionMs = 15_200L, playing = true)
            advanceUntilIdle()
            assertEquals(0, api.savedPayloads.size)

            // Pause -> writes 1 checkpoint.
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1, s2), currentIndex = 0, positionMs = 15_400L, playing = false)
            advanceUntilIdle()
            assertEquals(1, api.savedPayloads.size)
            assertEquals("s1", api.savedPayloads.last().trackId)
            assertEquals(15.0, api.savedPayloads.last().positionSec, 0.001)

            // Background with unchanged quantized state -> deduplicated (still 1 write).
            model.setUiVisible(false)
            advanceUntilIdle()
            assertEquals(1, api.savedPayloads.size)

            // Advance position and background -> writes 2nd checkpoint.
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1, s2), currentIndex = 0, positionMs = 30_000L, playing = false)
            advanceUntilIdle()
            model.setUiVisible(false)
            advanceUntilIdle()
            assertEquals(2, api.savedPayloads.size)
            assertEquals(30.0, api.savedPayloads.last().positionSec, 0.001)

            // Explicit manual sync always writes and emits CHECKPOINT_SYNCED.
            model.syncPlaybackCheckpoint()
            advanceUntilIdle()
            assertEquals(3, api.savedPayloads.size)
            assertEquals(PlaybackFeedbackKind.CHECKPOINT_SYNCED, model.state.value.playbackFeedback?.kind)

            // Remote checkpoint from another device discovered via sync-state.
            api.remoteSyncCheckpoint = PlaybackCheckpointSummary(
                revision = 12L,
                updatedAt = 20_000L,
                trackId = "s2",
                positionSec = 50.0,
                deviceId = "web-desktop",
                deviceLabel = "Web · Chrome",
            )
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = api.remoteSyncCheckpoint!!,
                queueTrackIds = listOf("s1", "s2", "s_dead"),
                queueIndex = 1,
                track = s2,
                queueTracks = listOf(s1, s2),
                unavailableTrackIds = listOf("s_dead"),
            )
            clock += 6 * 60_000L
            model.setUiVisible(true)
            advanceUntilIdle()
            assertEquals(12L, model.state.value.remoteCheckpoint?.revision)

            // Resume remote checkpoint -> calls restoreQueue and reports partial skip.
            model.resumeRemoteCheckpoint()
            advanceUntilIdle()
            assertEquals(1, player.restoredCalls.size)
            assertEquals(listOf("s1", "s2"), player.restoredCalls.single().first.map { it.id })
            assertEquals(1, player.restoredCalls.single().second)
            assertEquals(50_000L, player.restoredCalls.single().third)
            assertNull(model.state.value.remoteCheckpoint)
            assertEquals(PlaybackFeedbackKind.CHECKPOINT_RESUMED_PARTIAL, model.state.value.playbackFeedback?.kind)
            assertEquals(1, model.state.value.playbackFeedback?.omittedCount)

            // Dismissed revision persists per account; re-syncing same revision does not re-show banner.
            val identity = HistoryIdentity("https://music.example", "acct-1")
            assertEquals(12L, store.readDismissedRevision(identity))
            clock += 6 * 60_000L
            model.setUiVisible(true)
            advanceUntilIdle()
            assertNull(model.state.value.remoteCheckpoint)

            // Logout clears account-scoped checkpoint store & UI state.
            model.logout()
            advanceUntilIdle()
            assertEquals(0L, store.readDismissedRevision(identity))
            assertNull(model.state.value.remoteCheckpoint)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
            network.retire()
        }
    }

    @Test fun removingInactiveSavedAccountClearsItsCheckpointStoreAndResumingWhilePlayingSkipsRedundantWrite() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = InMemoryPlaybackCheckpointStore(fixedDeviceId = "android-local", fixedDeviceLabel = "Pixel")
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
        store.writeDismissedRevision(activeIdentity, 3L)
        store.writeDismissedRevision(inactiveIdentity, 9L)

        var clock = 10_000L
        val model = ClientViewModel(
            connections = connections,
            player = player,
            ioDispatcher = dispatcher,
            accountSyncClock = { clock },
            checkpointStore = store,
        )
        try {
            advanceUntilIdle()
            // 1. Removing an inactive saved account clears its checkpointStore without affecting the active account.
            model.removeSavedAccount(inactiveAccount.accountKey, deleteDownloads = false)
            advanceUntilIdle()
            assertEquals(0L, store.readDismissedRevision(inactiveIdentity))
            assertEquals(3L, store.readDismissedRevision(activeIdentity))

            // 2. Resuming a remote checkpoint while currently playing must NOT trigger a redundant PUT.
            val s1 = song("s1")
            val s2 = song("s2")
            player.state.value = PlaybackSnapshot(current = s1, queue = listOf(s1), currentIndex = 0, positionMs = 10_000L, playing = true)
            advanceUntilIdle()
            assertEquals(0, api.savedPayloads.size)

            api.remoteSyncCheckpoint = PlaybackCheckpointSummary(
                revision = 15L,
                updatedAt = 30_000L,
                trackId = "s2",
                positionSec = 40.0,
                deviceId = "web-desktop",
                deviceLabel = "Web",
            )
            api.remoteDetail = PlaybackCheckpointDetail(
                summary = api.remoteSyncCheckpoint!!,
                queueTrackIds = listOf("s1", "s2"),
                queueIndex = 1,
                track = s2,
                queueTracks = listOf(s1, s2),
                unavailableTrackIds = emptyList(),
            )
            clock += 6 * 60_000L
            model.setUiVisible(true)
            advanceUntilIdle()
            assertEquals(15L, model.state.value.remoteCheckpoint?.revision)

            model.resumeRemoteCheckpoint()
            advanceUntilIdle()
            assertEquals(1, player.restoredCalls.size)
            assertEquals(0, api.savedPayloads.size)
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
    var remoteSyncCheckpoint: PlaybackCheckpointSummary? = null
    var remoteDetail: PlaybackCheckpointDetail? = null
    private var nextRevision = 1L

    override fun syncState(): AccountSyncState = AccountSyncState(1L, 1L, remoteSyncCheckpoint)
    override fun getPlaybackCheckpoint(): PlaybackCheckpointDetail? = remoteDetail
    override fun savePlaybackCheckpoint(payload: PlaybackCheckpointPayload): PlaybackCheckpointSummary {
        savedPayloads += payload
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
