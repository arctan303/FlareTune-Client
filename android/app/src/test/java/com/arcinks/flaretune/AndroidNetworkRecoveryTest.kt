package com.arcinks.flaretune

import androidx.lifecycle.viewModelScope
import coil.ImageLoader
import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import com.arcinks.flaretune.playback.PlaybackGateway
import com.arcinks.flaretune.ui.ClientScreen
import com.arcinks.flaretune.ui.MainDestination
import com.arcinks.flaretune.ui.PlaybackSnapshot
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.*
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@OptIn(ExperimentalCoroutinesApi::class)
class AndroidNetworkRecoveryTest {
    private lateinit var server: MockWebServer
    private lateinit var base: OkHttpClient
    private lateinit var tlsServer: HandshakeCertificates
    private val tokenA = "A".repeat(43)
    private val tokenB = "B".repeat(43)
    private val proofHexA = "a".repeat(64)
    private val proofHexB = "b".repeat(64)

    @Before
    fun setup() {
        val certificate = HeldCertificate.Builder()
            .commonName("localhost")
            .addSubjectAlternativeName("localhost")
            .addSubjectAlternativeName("127.0.0.1")
            .addSubjectAlternativeName("::1")
            .build()
        tlsServer = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        val clientTls = HandshakeCertificates.Builder().addTrustedCertificate(certificate.certificate).build()
        server = MockWebServer().apply { useHttps(tlsServer.sslSocketFactory(), false); start() }
        base = OkHttpClient.Builder()
            .sslSocketFactory(clientTls.sslSocketFactory(), clientTls.trustManager)
            .connectTimeout(2, TimeUnit.SECONDS)
            .readTimeout(2, TimeUnit.SECONDS)
            .build()
    }

    @After
    fun teardown() {
        SessionNetwork.clearBackoffForOrigin(InstanceAddress.parse(server.url("/").toString()).origin)
        server.shutdown()
        base.dispatcher.executorService.shutdownNow()
        base.connectionPool.evictAll()
    }

    private fun jsonResponse(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun sessionJson(
        accountId: String = "acc-a",
        username: String = "listener",
        displayName: String = "Listener A",
        offlineDeviceToken: String? = null,
    ): String {
        val tokenField = offlineDeviceToken?.let { ""","offlineDeviceToken":"$it"""" }.orEmpty()
        return """{"ok":true,"data":{"authenticated":true,"mustChangePassword":false,"csrfToken":"csrf-1","user":{"accountId":"$accountId","username":"$username","displayName":"$displayName"}$tokenField}}"""
    }

    private class MemoryHistoryStorage : HistoryStorage {
        private val map = linkedMapOf<String, String>()
        @Synchronized override fun read(key: String): String? = map[key]
        @Synchronized override fun write(key: String, value: String) { map[key] = value }
        @Synchronized override fun remove(key: String) { map.remove(key) }
        @Synchronized fun putRaw(key: String, value: String) { map[key] = value }
        @Synchronized fun keys(): Set<String> = map.keys.toSet()
    }

    // -------------------------------------------------------------------------
    // NET-01: Timeout/failure then recovery on single refresh, concurrency coalescing, backoff expiry
    // -------------------------------------------------------------------------

    @Test
    fun net01_rateLimitAndD1QuotaBackoffExpireAndAllowRetry() {
        val clock = AtomicLong(1_000_000L)
        val address = InstanceAddress.parse(server.url("/").toString())
        val network = SessionNetwork(address, baseClient = base, nowMs = { clock.get() })
        val api = FlareTuneApi(network)

        // 429 with Retry-After: 5 seconds
        server.enqueue(
            MockResponse()
                .setResponseCode(429)
                .setHeader("Retry-After", "5")
                .setHeader("Content-Type", "application/json")
                .setBody("""{"ok":false,"error":"RATE_LIMITED"}"""),
        )
        val firstErr = assertThrows(ApiFailure::class.java) { api.checkReady() }
        assertEquals(Failure.RATE_LIMITED, firstErr.failure)
        assertEquals(429, firstErr.httpStatus)
        assertEquals(1, server.requestCount)

        // Before deadline: blocked locally without hitting network
        clock.addAndGet(2_000L)
        val blockedErr = assertThrows(ApiFailure::class.java) { api.checkReady() }
        assertEquals(Failure.RATE_LIMITED, blockedErr.failure)
        assertEquals(1, server.requestCount)

        // After deadline expires: next attempt succeeds
        clock.addAndGet(4_000L)
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        api.checkReady()
        assertEquals(2, server.requestCount)

        // 503 D1_READ_QUOTA_EXCEEDED with Retry-After: 3 seconds
        server.enqueue(
            MockResponse()
                .setResponseCode(503)
                .setHeader("Retry-After", "3")
                .setHeader("Content-Type", "application/json")
                .setBody("""{"ok":false,"error":"D1_READ_QUOTA_EXCEEDED"}"""),
        )
        val quotaErr = assertThrows(ApiFailure::class.java) { api.checkReady() }
        assertTrue(quotaErr.isD1QuotaExceeded)
        assertEquals(3, server.requestCount)

        // Advance past quota deadline -> retry succeeds
        clock.addAndGet(4_000L)
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        api.checkReady()
        assertEquals(4, server.requestCount)
    }

    @Test
    fun fixedArtistPhotoUrlsKeepTheirRevisionQueryInBrowsingSnapshots() {
        val storage = MemoryHistoryStorage()
        val store = BrowsingSnapshotStore(storage)
        val origin = "https://music.example"
        val identity = HistoryIdentity(origin, "acc-photo")
        val fixed = Artist("Singer", id = "art_loc_1", coverUrl = "$origin/media/artist-photos/art_loc_1?v=7")
        val signed = fixed.copy(id = "art_loc_2", coverUrl = "$origin/media/artist-photos/art_loc_2?token=secret")
        store.save(identity, BrowsingSnapshot(updatedAtMs = 1L, continueListeningArtists = listOf(fixed, signed)))
        val loaded = requireNotNull(store.load(identity))
        assertEquals(fixed.coverUrl, loaded.continueListeningArtists.first().coverUrl)
        assertNull(loaded.continueListeningArtists.last().coverUrl)
    }

    @Test
    fun net01_timeoutThenSingleManualRefreshRecoversAndLoadsContent() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val origin = "https://music.example"
        val accountKey = SavedAccount.key(origin, "acc-a")
        val summary = SavedAccountSummary(
            accountKey = accountKey,
            origin = origin,
            accountId = "acc-a",
            username = "listener",
            displayName = "Listener A",
            hasLocalSession = true,
        )
        val storage = MemoryHistoryStorage()
        val snapshots = BrowsingSnapshotStore(storage)
        val cachedSong = Song("trk_loc_old", "Cached Song", "Artist A", "Album A", 180.0, "")
        snapshots.save(HistoryIdentity(origin, "acc-a"), BrowsingSnapshot(updatedAtMs = 100L, homeLibrarySongs = listOf(cachedSong)))

        val freshSong = Song("trk_loc_new", "Fresh Song", "Artist A", "Album A", 200.0, "https://music.example/media/new.mp3")
        val playlist = PlaylistSummary("pl_a", "A Playlist", "playlist", songCount = 1)
        val api = object : NetTestAccountApi(listOf(freshSong)) {
            var deleted = false
            var reads = 0
            override fun playlists() = if (deleted) emptyList() else listOf(playlist)
            override fun playlist(id: String): PlaylistDetail {
                reads++
                return PlaylistDetail(playlist, listOf(PlaylistSong(freshSong)))
            }
            override fun deletePlaylist(id: String, expectedRevision: Long): PlaylistDeleteResult {
                deleted = true
                return PlaylistDeleteResult("applied", id, PlaylistShelf(1L, 1L, emptyList()))
            }
        }
        val verifyAttempts = AtomicInteger(0)
        var failVerify = true
        val activeConn = ActiveConnection(
            SessionNetwork(InstanceAddress.parse(origin)),
            api,
            AuthSession(Account("acc-a", "listener", "Listener A"), "csrf-1", false),
        )
        val connections = object : Connections {
            override var current: ActiveConnection? = null
            override val lastOrigin: String = origin
            override val invalidations = kotlinx.coroutines.flow.MutableSharedFlow<ClientNotice>()
            override val savedAccounts: List<SavedAccountSummary>
                get() = listOf(summary.copy(active = current != null))
            override val selectedAccountKey: String = accountKey
            override suspend fun restore(): ActiveConnection? = verifySelectedAccount()
            override suspend fun verifySelectedAccount(): ActiveConnection? {
                verifyAttempts.incrementAndGet()
                if (failVerify) throw ApiFailure(Failure.NETWORK)
                current = activeConn
                return activeConn
            }
            override suspend fun login(address: String, username: String, password: String) = activeConn
            override suspend fun changePassword(current: String, replacement: String) {}
            override suspend fun logout() {}
        }

        val model = ClientViewModel(
            connections = connections,
            player = NetTestPlayback(),
            ioDispatcher = dispatcher,
            browsingSnapshots = snapshots,
        )
        try {
            advanceUntilIdle()
            // Cold start offline: entered LIBRARY with cached content, verify failed once
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)
            assertEquals(listOf("trk_loc_old"), model.state.value.homeLibrarySongs.map { it.id })
            assertEquals(1, verifyAttempts.get())
            assertNull(connections.current)
            assertFalse(model.state.value.libraryRefreshing)

            // Network recovers: single sidebar refresh() triggers recovery + content fetch
            failVerify = false
            model.refresh()
            advanceUntilIdle()
            assertEquals(2, verifyAttempts.get())
            assertSame(activeConn, connections.current)
            assertFalse(model.state.value.libraryRefreshing)
            assertTrue(model.state.value.homeLibrarySongs.any { it.id == "trk_loc_new" })
            val owner = HistoryIdentity(origin, "acc-a")
            model.openPlaylist(playlist)
            advanceUntilIdle()
            assertEquals(freshSong.id, snapshots.load(owner)?.playlistDetails?.single()?.entries?.single()?.song?.id)
            model.closePlaylist()
            val readsBeforeLoss = api.reads
            model.onConnectivityChanged(false)
            model.refresh()
            advanceUntilIdle()
            assertEquals(true, model.state.value.libraryRefreshFeedback?.offline)
            assertSame(activeConn, connections.current)
            model.openPlaylist(playlist)
            advanceUntilIdle()
            assertEquals(readsBeforeLoss, api.reads)
            assertEquals(freshSong.id, model.state.value.playlistSongs.single().id)
            model.onConnectivityChanged(true)
            advanceUntilIdle()
            model.deletePlaylist(playlist)
            runCurrent()
            assertTrue(api.deleted)
            assertFalse(model.state.value.libraryMutationBusy)
            // Switching away cancels all pending debounced writes.
            model.beginAddAccount()
            val afterDelete = requireNotNull(snapshots.load(owner))
            assertTrue(afterDelete.playlistDetails.isEmpty())
            assertTrue(afterDelete.playlists.isEmpty())
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun net01_concurrentForegroundNetworkAndRefreshCoalesceForSameAccount() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val origin = "https://music.example"
        val accountKey = SavedAccount.key(origin, "acc-a")
        val summary = SavedAccountSummary(
            accountKey = accountKey,
            origin = origin,
            accountId = "acc-a",
            username = "listener",
            displayName = "Listener A",
            hasLocalSession = true,
        )
        val api = NetTestAccountApi(listOf(Song("trk_loc_1", "Song 1", audioUrl = "https://music.example/media/1.mp3")))
        val activeConn = ActiveConnection(
            SessionNetwork(InstanceAddress.parse(origin)),
            api,
            AuthSession(Account("acc-a", "listener", "Listener A"), "csrf-1", false),
        )
        val gate = CompletableDeferred<Unit>()
        val verifyCalls = AtomicInteger(0)
        val connections = object : Connections {
            override var current: ActiveConnection? = null
            override val lastOrigin: String = origin
            override val invalidations = kotlinx.coroutines.flow.MutableSharedFlow<ClientNotice>()
            override val savedAccounts: List<SavedAccountSummary>
                get() = listOf(summary.copy(active = current != null))
            override val selectedAccountKey: String = accountKey
            override suspend fun restore(): ActiveConnection? = verifySelectedAccount()
            override suspend fun verifySelectedAccount(): ActiveConnection? {
                val n = verifyCalls.incrementAndGet()
                if (n == 1) throw ApiFailure(Failure.NETWORK)
                gate.await()
                current = activeConn
                return activeConn
            }
            override suspend fun login(address: String, username: String, password: String) = activeConn
            override suspend fun changePassword(current: String, replacement: String) {}
            override suspend fun logout() {}
        }

        val model = ClientViewModel(connections, NetTestPlayback(), dispatcher)
        try {
            advanceUntilIdle()
            assertEquals(1, verifyCalls.get())
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)

            // Fire foreground + network + manual refresh concurrently
            model.onForegroundResume()
            model.onConnectivityChanged(false)
            model.onConnectivityChanged(true)
            model.refresh()
            runCurrent()
            // Coalesced into ONE in-flight recovery attempt
            assertEquals(2, verifyCalls.get())

            gate.complete(Unit)
            advanceUntilIdle()
            assertEquals(2, verifyCalls.get())
            assertSame(activeConn, connections.current)
            assertFalse(model.state.value.libraryRefreshing)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    // -------------------------------------------------------------------------
    // NET-02: Snapshot sanitization, corruption isolation, cross-origin same username, late response guard
    // -------------------------------------------------------------------------

    @Test
    fun net02_snapshotSanitizesSignedUrlsAndCorruptSnapshotDiscardsOnlyOwnAccount() {
        val storage = MemoryHistoryStorage()
        val store = BrowsingSnapshotStore(storage)
        val idA = HistoryIdentity("https://a.example", "acc-1")
        val idB = HistoryIdentity("https://b.example", "acc-1")

        val songA = Song(
            id = "trk_loc_a",
            title = "Song A",
            artist = "Artist A",
            album = "Album A",
            durationSeconds = 210.0,
            audioUrl = "https://a.example/media/secret.mp3?token=temp-signed",
            coverUrl = "https://a.example/media/covers/a.jpg?sig=ephemeral",
        )
        val songAValidCover = songA.copy(
            id = "trk_loc_a2",
            coverUrl = "https://a.example/media/covers/clean.jpg",
        )
        val songB = Song(
            id = "trk_loc_b",
            title = "Song B",
            artist = "Artist B",
            album = "Album B",
            durationSeconds = 180.0,
            audioUrl = "https://b.example/media/b.mp3",
            coverUrl = "/media/covers/b.jpg",
        )

        store.save(idA, BrowsingSnapshot(updatedAtMs = 1000L, homeLibrarySongs = listOf(songA, songAValidCover)))
        store.save(idB, BrowsingSnapshot(updatedAtMs = 2000L, homeLibrarySongs = listOf(songB)))

        // Verify audioUrl and signed query coverUrl are stripped, clean same-origin /media/ cover kept
        val loadedA = store.load(idA)!!
        assertEquals(2, loadedA.homeLibrarySongs.size)
        assertEquals("", loadedA.homeLibrarySongs[0].audioUrl)
        assertNull(loadedA.homeLibrarySongs[0].coverUrl)
        assertEquals("", loadedA.homeLibrarySongs[1].audioUrl)
        assertEquals("https://a.example/media/covers/clean.jpg", loadedA.homeLibrarySongs[1].coverUrl)

        val loadedB = store.load(idB)!!
        assertEquals(listOf("trk_loc_b"), loadedB.homeLibrarySongs.map { it.id })
        assertEquals("https://b.example/media/covers/b.jpg", loadedB.homeLibrarySongs[0].coverUrl)

        // Corrupt account A's snapshot -> A returns null and is removed, B remains intact
        val keyA = listeningStorageKey("browsing_snapshot_v1", idA)
        storage.putRaw(keyA, "{corrupt json!!!")
        assertNull(store.load(idA))
        assertFalse(keyA in storage.keys())

        val stillB = store.load(idB)
        assertNotNull(stillB)
        assertEquals(listOf("trk_loc_b"), stillB!!.homeLibrarySongs.map { it.id })
    }

    @Test
    fun net02_offlineSwitchSameUsernameAcrossOriginsIsolatesContentAndBlocksLateResponse() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val originA = "https://a.example"
        val originB = "https://b.example"
        val keyA = SavedAccount.key(originA, "same-id")
        val keyB = SavedAccount.key(originB, "same-id")
        val summaryA = SavedAccountSummary(keyA, originA, "same-id", "alex", "Alex A", hasLocalSession = true)
        val summaryB = SavedAccountSummary(keyB, originB, "same-id", "alex", "Alex B", hasLocalSession = true)

        val storage = MemoryHistoryStorage()
        val snapshots = BrowsingSnapshotStore(storage)
        snapshots.save(
            HistoryIdentity(originA, "same-id"),
            BrowsingSnapshot(
                updatedAtMs = 100L,
                homeLibrarySongs = listOf(Song("trk_a", "Only In A", audioUrl = "")),
                playlists = listOf(PlaylistSummary("pl_a", "A Playlist", "playlist")),
            ),
        )
        // Account B has NO cached snapshot (tests cold-switch empty state)

        val delayedAGate = CompletableDeferred<Unit>()
        val apiA = NetTestAccountApi(listOf(Song("trk_a_live", "Live A", audioUrl = "https://a.example/media/a.mp3")))
        val connA = ActiveConnection(
            SessionNetwork(InstanceAddress.parse(originA)),
            apiA,
            AuthSession(Account("same-id", "alex", "Alex A"), "csrf-a", false),
        )
        var selectedKey = keyA
        val connections = object : Connections {
            override var current: ActiveConnection? = null
            override val lastOrigin: String get() = if (selectedKey == keyA) originA else originB
            override val invalidations = kotlinx.coroutines.flow.MutableSharedFlow<ClientNotice>()
            override val savedAccounts: List<SavedAccountSummary>
                get() = listOf(
                    summaryA.copy(active = current != null && selectedKey == keyA),
                    summaryB.copy(active = current != null && selectedKey == keyB),
                )
            override val selectedAccountKey: String get() = selectedKey
            override fun selectLocalAccount(accountKey: String): SavedAccountSummary? {
                selectedKey = accountKey
                current = null
                return if (accountKey == keyA) summaryA else summaryB
            }
            override suspend fun restore(): ActiveConnection? = verifySelectedAccount()
            override suspend fun verifySelectedAccount(): ActiveConnection? {
                return if (selectedKey == keyA) {
                    delayedAGate.await()
                    if (selectedKey != keyA) throw ApiFailure(Failure.RETIRED)
                    current = connA
                    connA
                } else {
                    throw ApiFailure(Failure.NETWORK)
                }
            }
            override suspend fun login(address: String, username: String, password: String) = connA
            override suspend fun changePassword(current: String, replacement: String) {}
            override suspend fun logout() {}
        }

        val player = NetTestPlayback()
        val model = ClientViewModel(connections, player, dispatcher, browsingSnapshots = snapshots)
        try {
            // Advance enough for local entry of A, while A's verify is still suspended on delayedAGate
            runCurrent()
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)
            assertEquals(listOf("trk_a"), model.state.value.homeLibrarySongs.map { it.id })
            assertEquals("Alex A", model.state.value.accountName)

            // Switch to B while A's verification is still in flight
            model.switchAccount(keyB)
            // B's local restore has not run yet. A must already be inaccessible.
            val switching = model.state.value
            assertEquals(ClientScreen.RESTORING, switching.screen)
            assertTrue(switching.busy)
            assertEquals(originB, switching.instanceUrl)
            assertEquals("Alex B", switching.accountName)
            assertTrue(switching.homeLibrarySongs.isEmpty())
            assertTrue(switching.playlists.isEmpty())
            runCurrent()
            // Now release A's delayed verification response
            delayedAGate.complete(Unit)
            advanceUntilIdle()

            // Must show B (empty cache, Alex B) and NEVER leak A's songs or playlists!
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)
            assertEquals("Alex B", model.state.value.accountName)
            assertEquals(originB, model.state.value.instanceUrl)
            assertTrue(model.state.value.homeLibrarySongs.isEmpty())
            assertTrue(model.state.value.playlists.isEmpty())
            assertNull(connections.current)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    // -------------------------------------------------------------------------
    // NET-03: Untrusted 401, offlineDeviceToken issuance, disabled/deleted states, local removal
    // -------------------------------------------------------------------------

    @Test
    fun net03_untrustedNonJson401PreservesCredentialsAndDoesNotInferDeletion() = runBlocking {
        val store = MemorySessions()
        val manager = ConnectionManager(store, base)
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse(sessionJson()).setHeader(
                "Set-Cookie",
                "$SESSION_COOKIE_NAME=$tokenA; Path=/; HttpOnly; Secure; Max-Age=3600; SameSite=Strict",
            ),
        )
        val conn = manager.login(server.url("/").toString(), "listener", "password")
        repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }

        // Proxy / captive portal HTML 401 -> treated as NETWORK, credentials & active session preserved
        server.enqueue(
            MockResponse()
                .setResponseCode(401)
                .setHeader("Content-Type", "text/html")
                .setBody("<html><body>Proxy Auth Required</body></html>"),
        )
        val err = assertThrows(ApiFailure::class.java) { conn.api.favorites() }
        assertEquals(Failure.NETWORK, err.failure)
        assertEquals(401, err.httpStatus)
        assertTrue(conn.network.isActive)
        assertSame(conn, manager.current)
        val saved = store.readAccounts().accounts.single()
        assertFalse(saved.needsReauth)
        assertEquals(AccountRestriction.NONE, saved.restriction)
        assertNotNull(saved.cookie)
    }

    @Test
    fun net03_offlineDeviceProofIssuedAndDisabledDeletedStatesPersistAcrossRestarts() = runBlocking {
        val store = MemorySessions()
        val revokedIdentities = mutableListOf<HistoryIdentity>()
        val manager = ConnectionManager(store, base, onAccountRevoked = { revokedIdentities += it })
        val origin = InstanceAddress.parse(server.url("/").toString()).origin

        // 1. Login
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse(sessionJson("acc-a", "listener", "Listener A")).setHeader(
                "Set-Cookie",
                "$SESSION_COOKIE_NAME=$tokenA; Path=/; HttpOnly; Secure; Max-Age=3600; SameSite=Strict",
            ),
        )
        val conn = manager.login(origin, "listener", "password")
        repeat(2) { server.takeRequest(5, TimeUnit.SECONDS) }

        // 2. First-time proof issuance via ensureOfflineDeviceProof sends X-FlareTune-Expected-Account & X-FlareTune-Offline-Device: 1
        server.enqueue(jsonResponse(sessionJson("acc-a", "listener", "Listener A", offlineDeviceToken = proofHexA)))
        manager.ensureOfflineDeviceProof(conn)
        val proofReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/auth/session", proofReq.path)
        assertEquals("acc-a", proofReq.getHeader("X-FlareTune-Expected-Account"))
        assertEquals("1", proofReq.getHeader("X-FlareTune-Offline-Device"))
        assertEquals(proofHexA, store.readAccounts().accounts.single().offlineDeviceToken)

        // 3. Server reports account disabled on next restore
        val managerAfterRestart = ConnectionManager(store, base, onAccountRevoked = { revokedIdentities += it })
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"authenticated":false,"offlineAccountState":{"accountId":"acc-a","state":"disabled"}}}"""),
        )
        assertNull(managerAfterRestart.restore())
        server.takeRequest(5, TimeUnit.SECONDS)
        val observeReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals(proofHexA, observeReq.getHeader("X-FlareTune-Offline-Device"))

        val disabledSaved = store.readAccounts().accounts.single()
        assertEquals(AccountRestriction.DISABLED, disabledSaved.restriction)
        assertTrue(disabledSaved.needsReauth)
        assertNull(disabledSaved.cookie)
        assertFalse(disabledSaved.canEnterLocally)
        assertEquals(1, revokedIdentities.size)

        // 4. Offline cold start on disabled account NEVER re-opens locally
        val summary = managerAfterRestart.savedAccounts.single()
        assertTrue(summary.isDisabled)
        assertFalse(summary.hasLocalSession)
        assertNull(managerAfterRestart.restore()) // No network request made

        // 5. After admin re-enables, user re-authenticates -> restriction cleared
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse(sessionJson("acc-a", "listener", "Listener A")).setHeader(
                "Set-Cookie",
                "$SESSION_COOKIE_NAME=$tokenB; Path=/; HttpOnly; Secure; Max-Age=3600; SameSite=Strict",
            ),
        )
        managerAfterRestart.login(origin, "listener", "password")
        assertEquals(AccountRestriction.NONE, store.readAccounts().accounts.single().restriction)
        assertFalse(store.readAccounts().accounts.single().needsReauth)

        // 6. Server reports account deleted on next restore
        val managerForDelete = ConnectionManager(store, base, onAccountRevoked = { revokedIdentities += it })
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"authenticated":false,"offlineAccountState":{"accountId":"acc-a","state":"deleted"}}}"""),
        )
        assertNull(managerForDelete.restore())
        val deletedSaved = store.readAccounts().accounts.single()
        assertEquals(AccountRestriction.DELETED, deletedSaved.restriction)
        assertFalse(deletedSaved.canEnterLocally)
        assertTrue(managerForDelete.savedAccounts.single().isDeleted)
    }

    @Test
    fun net03_unknownOrMissingProofNeverGuessesDeleted() = runBlocking {
        val store = MemorySessions()
        val manager = ConnectionManager(store, base)
        val origin = InstanceAddress.parse(server.url("/").toString()).origin
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse(sessionJson("acc-a", "listener", "Listener A")).setHeader(
                "Set-Cookie",
                "$SESSION_COOKIE_NAME=$tokenA; Path=/; HttpOnly; Secure; Max-Age=3600; SameSite=Strict",
            ),
        )
        manager.login(origin, "listener", "password")

        // Restore without proof when server returns plain authenticated:false (no offlineAccountState)
        val second = ConnectionManager(store, base)
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(jsonResponse("""{"ok":true,"data":{"authenticated":false}}"""))
        assertNull(second.restore())

        val saved = store.readAccounts().accounts.single()
        assertTrue(saved.needsReauth)
        assertEquals(AccountRestriction.NONE, saved.restriction)
        assertFalse(saved.isDeleted)
        assertFalse(saved.isDisabled)
    }

    @Test
    fun net03_removingAccountBCleansOnlyBAndLeavesAccountAUsableWithoutAdminDelete() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        val store = MemorySessions()
        val storage = MemoryHistoryStorage()
        val snapshots = BrowsingSnapshotStore(storage)
        val searchHistory = SearchHistoryStore(storage)
        val discoveryCache = DiscoveryCache(storage)
        val origin = InstanceAddress.parse(server.url("/").toString()).origin
        val idA = HistoryIdentity(origin, "acc-a")
        val idB = HistoryIdentity(origin, "acc-b")
        val keyA = SavedAccount.key(origin, "acc-a")
        val keyB = SavedAccount.key(origin, "acc-b")

        // Seed both accounts in SessionStore and local stores
        store.writeAccounts(
            SavedAccountsSnapshot(
                accounts = listOf(
                    SavedAccount(keyA, origin, "acc-a", "alice", "Alice", "$SESSION_COOKIE_NAME=$tokenA; Path=/; HttpOnly; Secure; Max-Age=3600", lastUsedAt = 200L),
                    SavedAccount(keyB, origin, "acc-b", "bob", "Bob", "$SESSION_COOKIE_NAME=$tokenB; Path=/; HttpOnly; Secure; Max-Age=3600", lastUsedAt = 100L),
                ),
                activeAccountKey = keyA,
            ),
        )
        snapshots.save(idA, BrowsingSnapshot(updatedAtMs = 1L, homeLibrarySongs = listOf(Song("trk_a", "Alice Song", audioUrl = ""))))
        snapshots.save(idB, BrowsingSnapshot(updatedAtMs = 1L, homeLibrarySongs = listOf(Song("trk_b", "Bob Song", audioUrl = ""))))
        searchHistory.addTerm(idA, "alice-query")
        searchHistory.addTerm(idB, "bob-query")

        val manager = ConnectionManager(store, base, dispatcher)
        val requestsBefore = server.requestCount
        // Enqueue ready + session for A's startup verification (fail offline to keep A in local mode)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AT_START))

        val model = ClientViewModel(
            connections = manager,
            player = NetTestPlayback(),
            ioDispatcher = dispatcher,
            searchHistoryStore = searchHistory,
            discoveryCache = discoveryCache,
            browsingSnapshots = snapshots,
        )
        try {
            advanceUntilIdle()
            assertEquals(ClientScreen.LIBRARY, model.state.value.screen)
            assertEquals("Alice", model.state.value.accountName)

            val requestsBeforeRemove = server.requestCount
            // Remove account B from device
            model.removeSavedAccount(keyB)
            advanceUntilIdle()

            // No server admin-delete call made!
            assertEquals(requestsBeforeRemove, server.requestCount)
            // B is completely removed from SessionStore & local data
            assertEquals(listOf(keyA), manager.savedAccounts.map { it.accountKey })
            assertNull(snapshots.load(idB))
            assertTrue(searchHistory.load(idB).terms.isEmpty())

            // A remains completely intact and usable!
            assertEquals("Alice", model.state.value.accountName)
            assertEquals(listOf("trk_a"), snapshots.load(idA)?.homeLibrarySongs?.map { it.id })
            assertEquals(listOf("alice-query"), searchHistory.load(idA).terms)
            assertNotNull(store.readAccounts().accounts.single { it.accountKey == keyA }.cookie)
        } finally {
            model.viewModelScope.cancel()
            Dispatchers.resetMain()
        }
    }

    @Test
    fun net03_lateProbeRestrictedAccountDoesNotOverwriteNewerLoginOrWipeCache() = runBlocking {
        val store = MemorySessions()
        val revoked = mutableListOf<HistoryIdentity>()
        val origin = InstanceAddress.parse(server.url("/").toString()).origin
        val keyA = SavedAccount.key(origin, "acc-a")
        store.writeAccounts(
            SavedAccountsSnapshot(
                accounts = listOf(
                    SavedAccount(
                        accountKey = keyA,
                        origin = origin,
                        accountId = "acc-a",
                        username = "listener",
                        displayName = "Listener A",
                        cookie = null,
                        needsReauth = true,
                        offlineDeviceToken = proofHexA,
                    ),
                ),
                activeAccountKey = keyA,
            ),
        )
        val manager = ConnectionManager(store, base, onAccountRevoked = { revoked += it })
        // Enqueue a delayed disabled response for probeRestrictedAccount
        server.enqueue(
            jsonResponse("""{"ok":true,"data":{"authenticated":false,"offlineAccountState":{"accountId":"acc-a","state":"disabled"}}}""")
                .setBodyDelay(350, TimeUnit.MILLISECONDS),
        )
        val pendingProbe = async(Dispatchers.IO) { manager.probeRestrictedAccount(keyA) }
        val probeReq = server.takeRequest(5, TimeUnit.SECONDS)!!
        assertEquals("/api/auth/session", probeReq.path)

        // While the probe is in flight, admin re-enables and user completes fresh login
        server.enqueue(jsonResponse("""{"ok":true,"data":{"state":"ready"}}"""))
        server.enqueue(
            jsonResponse(sessionJson("acc-a", "listener", "Listener A")).setHeader(
                "Set-Cookie",
                "$SESSION_COOKIE_NAME=$tokenB; Path=/; HttpOnly; Secure; Max-Age=3600; SameSite=Strict",
            ),
        )
        val fresh = manager.login(origin, "listener", "password")
        pendingProbe.await()

        // The late disabled probe must NOT revoke the fresh login or call onAccountRevoked!
        assertSame(fresh, manager.current)
        assertTrue(fresh.network.isActive)
        val saved = store.readAccounts().accounts.single()
        assertFalse(saved.needsReauth)
        assertEquals(AccountRestriction.NONE, saved.restriction)
        assertNotNull(saved.cookie)
        assertTrue(revoked.isEmpty())
    }

    @Test
    fun net02_snapshotSaveRespectsCommitGuardAndNeverWritesBackAfterClear() {
        val storage = MemoryHistoryStorage()
        val store = BrowsingSnapshotStore(storage)
        val idA = HistoryIdentity("https://a.example", "acc-a")
        val snapshot = BrowsingSnapshot(
            updatedAtMs = 100L,
            homeLibrarySongs = listOf(Song("trk_a", "Song A", audioUrl = "")),
        )
        store.save(idA, snapshot) { true }
        assertNotNull(store.load(idA))

        store.clear(idA)
        assertNull(store.load(idA))

        // Simulated in-flight save whose session/ticket was invalidated before acquiring the store lock
        store.save(idA, snapshot) { false }
        assertNull(store.load(idA))
    }

    private open class NetTestAccountApi(private val songs: List<Song>) : AccountApi {
        override fun songs(query: String, offset: Int): SongPage = SongPage(songs, offset + 50, false)
        override fun songs(query: String, offset: Int, language: String, sort: String): SongPage = SongPage(songs, offset + 50, false)
        override fun song(id: String): Song = songs.firstOrNull { it.id == id } ?: throw ApiFailure(Failure.REQUEST)
        override fun resolveSongs(ids: List<String>): List<Song> = ids.mapNotNull { id -> songs.firstOrNull { it.id == id } }
        override fun artists(query: String, offset: Int, language: String): ArtistPage = ArtistPage(emptyList(), 0, false, 0)
        override fun artistGroups(): ArtistGroupList = ArtistGroupList(0)
        override fun randomSongs(limit: Int, exclude: List<String>): List<Song> = songs.filterNot { it.id in exclude }.take(limit)
        override fun favorites(): List<Song> = emptyList()
        override fun playlists(): List<PlaylistSummary> = emptyList()
        override fun playlist(id: String): PlaylistDetail = throw ApiFailure(Failure.REQUEST)
        override fun playStats(limit: Int, summaryOnly: Boolean): PlayStats = PlayStats()
        override fun playStats(limit: Int, summaryOnly: Boolean, days: Int?): PlayStats = PlayStats()
        override fun albums(offset: Int): AlbumPage = AlbumPage(emptyList(), offset + 20, false)
        override fun albums(offset: Int, language: String): AlbumPage = AlbumPage(emptyList(), offset + 20, false)
        override fun album(id: String): AlbumDetail = throw ApiFailure(Failure.REQUEST)
        override fun changePassword(current: String, replacement: String) = Unit
        override fun logout() = Unit
    }

    private class NetTestPlayback : PlaybackGateway {
        override val state = MutableStateFlow(PlaybackSnapshot())
        override val imageLoader: ImageLoader? = null
        override suspend fun connect(connection: ActiveConnection) = Unit
        override fun play(songs: List<Song>, index: Int) {
            state.value = PlaybackSnapshot(current = songs[index], queue = songs, currentIndex = index, playing = true)
        }
        override fun stopAndClear() { state.value = PlaybackSnapshot() }
        override fun togglePlay() {}
        override fun next() {}
        override fun previous() {}
        override fun seekTo(positionMs: Long) {}
        override fun toggleShuffle() {}
        override fun cycleRepeat() {}
        override fun select(index: Int) {}
        override fun retry() {}
        override fun release() {}
    }
}
