package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import com.arcinks.flaretune.model.*
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlayEventRepositoryTest {
    private val a = HistoryIdentity("https://music.example", "account-A")
    private val b = HistoryIdentity("https://music.example", "account-B")
    private fun song(id: String = "song") = Song(id, "Song", audioUrl = "https://private.invalid/audio?token=SECRET_URL", coverUrl = "https://private.invalid/cover?csrf=SECRET_CSRF")

    @Test fun retryPersistsTheActualOriginAndReceiptRevisionStaysBoundToItsOwner() = runTest {
        val store = JsonPlayEventStore(Memory())
        val api = Api().apply { reply = { events -> PlayEventReceipt(1, events.map { it.eventId }, historyRevision = 12) } }
        val first = connection("account-A", api)
        val second = connection("account-B", api)
        val repo = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 1000 })
        val origin = ListeningOrigin("playlist", "p_one")
        try {
            repo.bind(a, first) { true }; runCurrent()
            repo.record(song(), ListeningMode.REPEAT, origin); runCurrent()
            val saved = store.read(a).single()
            assertEquals(origin, saved.origin)
            assertEquals(ListeningMode.REPEAT, saved.mode)
            repo.clear()
            repo.bind(a, first) { true }; runCurrent()
            repo.flush(); runCurrent()
            assertEquals(saved, api.calls.single().single())
            assertEquals(a to 12L, repo.historyRevision.value)
            repo.bind(b, second) { true }; runCurrent()
            assertNull(repo.historyRevision.value)
            assertTrue(repo.pending.value.isEmpty())
        } finally { repo.clear(); first.network.retire(); second.network.retire() }
    }

    @Test fun failuresRetryTheSameDurableEventIdAndOnlyServerAcknowledgementRemovesIt() = runTest {
        val backend = Memory(); val store = JsonPlayEventStore(backend)
        val api = Api()
        api.reply = { events -> if (api.calls.size == 1) throw ApiFailure(Failure.NETWORK) else PlayEventReceipt(0, events.map { it.eventId }) }
        val connection = connection("account-A", api)
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { testScheduler.currentTime + 1000 }, { "stable_event" })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            repository.record(song()); runCurrent()
            assertEquals("stable_event", store.read(a).single().eventId)
            assertFalse(backend.values.values.joinToString().contains("SECRET"))
            repository.flush(); runCurrent()
            assertEquals(1, repository.pending.value.size)
            assertEquals(ClientNotice.NETWORK, repository.notice.value)
            advanceTimeBy(30_000); runCurrent()
            assertEquals(listOf("stable_event", "stable_event"), api.calls.map { it.single().eventId })
            assertTrue(repository.pending.value.isEmpty())
            assertTrue(store.read(a).isEmpty())
        } finally { repository.clear(); connection.network.retire() }
    }

    @Test fun batchesNeverExceedTwentyFiveAndPartialForeignAckCannotStarveOrDeleteLaterEvents() = runTest {
        val store = JsonPlayEventStore(Memory())
        val initial = (0 until 26).map { PlayEvent("e_$it", "song-$it", 1000L + it) }
        store.write(a, initial)
        val api = Api()
        api.reply = { events -> if (api.calls.size == 1) PlayEventReceipt(1, listOf(events.first().eventId, "e_25")) else PlayEventReceipt(0, emptyList()) }
        val connection = connection("account-A", api)
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 2000 }, { "unused" })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            assertEquals(listOf(25, 1), api.calls.map { it.size })
            assertEquals("e_25", api.calls.last().single().eventId)
            assertEquals(25, repository.pending.value.size)
            assertTrue(repository.pending.value.any { it.eventId == "e_25" })
            assertFalse(repository.pending.value.any { it.eventId == "e_0" })
        } finally { repository.clear(); connection.network.retire() }
    }

    @Test fun unknownLegacyEventStaysOnDiskAndDoesNotBlockLaterEvents() = runTest {
        val store = JsonPlayEventStore(Memory())
        val unknown = PlayEvent("old_unknown", "old:unrecognized", 1000)
        val known = PlayEvent("old_youtube", "yt:abcDEF123_4", 1001)
        val current = PlayEvent("new_local", "trk_loc_new", 1002)
        store.write(a, listOf(unknown, known, current))
        val api = Api().apply { uploadId = { id -> id.takeUnless { it.startsWith("old:") } } }
        val connection = connection("account-A", api)
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 2000 })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            repository.flush(); runCurrent()
            assertEquals(listOf(known, current), api.calls.single())
            assertEquals(listOf(unknown), store.read(a))
            advanceTimeBy(600_000); runCurrent()
            assertEquals(1, api.calls.size)
            assertEquals(listOf(unknown), repository.pending.value)
        } finally { repository.clear(); connection.network.retire() }
    }

    @Test fun retirementPreservesOwnerPendingForLaterLoginAndNeverLoadsItIntoAnotherAccount() = runTest {
        val backend = Memory(); val store = JsonPlayEventStore(backend)
        val api = Api(); val ca = connection("account-A", api); val cb = connection("account-B", Api())
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 1000 }, { "owned_event" })
        try {
            repository.bind(a, ca) { true }; runCurrent(); repository.record(song()); runCurrent()
            repository.clear(); runCurrent()
            assertTrue(repository.pending.value.isEmpty()); assertEquals(1, store.read(a).size)
            repository.bind(b, cb) { true }; runCurrent()
            assertTrue(repository.pending.value.isEmpty())
            repository.bind(a, ca) { true }; runCurrent()
            assertEquals("owned_event", repository.pending.value.single().eventId)
            assertTrue(backend.values.keys.all { it.matches(Regex("play_events_v1_[a-f0-9]{64}")) })
            assertEquals(0, api.calls.size)
        } finally { repository.clear(); ca.network.retire(); cb.network.retire() }
    }

    @Test fun unreadableDiskIsNotOverwrittenAndNoBatchIsSentUntilOwnerStateCanBeRead() = runTest {
        val backend = Memory()
        val key = listeningStorageKey("play_events_v1", a)
        backend.values[key] = "corrupt_PRIVATE_COOKIE_CANARY"
        val api = Api(); val connection = connection("account-A", api)
        val repository = PlayEventRepository(JsonPlayEventStore(backend), backgroundScope, StandardTestDispatcher(testScheduler), { 1000 }, { "pending_event" })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            repository.record(song()); runCurrent(); repository.flush(); runCurrent()
            assertEquals(ClientNotice.STORAGE_FAILED, repository.notice.value)
            assertEquals("corrupt_PRIVATE_COOKIE_CANARY", backend.values[key])
            assertTrue(api.calls.isEmpty())
            backend.values.remove(key)
            repository.flush(); runCurrent()
            assertEquals("pending_event", api.calls.single().single().eventId)
            assertTrue(repository.pending.value.isEmpty())
        } finally { repository.clear(); connection.network.retire() }
    }

    @Test fun delayedOldNetworkAckCannotMutateTheNextAccountOrEraseOldUnconfirmedDisk() = runBlocking {
        val store = JsonPlayEventStore(Memory())
        val entered = CountDownLatch(1); val release = CountDownLatch(1); val completed = CountDownLatch(1)
        val apiA = Api().apply { reply = { events ->
            entered.countDown()
            try { check(release.await(5, TimeUnit.SECONDS)); PlayEventReceipt(events.size, events.map { it.eventId }) }
            finally { completed.countDown() }
        } }
        val ca = connection("account-A", apiA); val cb = connection("account-B", Api())
        val active = AtomicReference(ca)
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val repository = PlayEventRepository(store, scope, Dispatchers.IO)
        try {
            repository.bind(a, ca) { active.get() === ca }; repository.record(song("a-song"))
            withTimeout(5000) { repository.pending.first { it.any { event -> event.songId == "a-song" } } }
            repository.flush()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            active.set(cb); repository.bind(b, cb) { active.get() === cb }; repository.record(song("b-song"))
            withTimeout(5000) { repository.pending.first { it.size == 1 && it.single().songId == "b-song" } }
            release.countDown(); assertTrue(completed.await(5, TimeUnit.SECONDS))
            withTimeout(5000) { while (store.read(b).none { it.songId == "b-song" }) delay(10) }
            delay(50)
            assertEquals("b-song", repository.pending.value.single().songId)
            assertEquals("a-song", store.read(a).single().songId)
        } finally { release.countDown(); repository.clear(); scope.cancel(); ca.network.retire(); cb.network.retire() }
    }

    @Test fun eventCodecRejectsUnknownFieldsAndInvalidIdsWithoutReplacingExistingBytes() {
        val backend = Memory(); val store = JsonPlayEventStore(backend)
        store.write(a, listOf(PlayEvent("event", "song", 1000)))
        val key = backend.values.keys.single(); val valid = backend.values.getValue(key)
        backend.values[key] = JSONObject(valid).put("cookie", "PRIVATE_CANARY").toString()
        assertEquals(Failure.STORAGE, assertThrows(ApiFailure::class.java) { store.read(a) }.failure)
        backend.values[key] = valid
        assertEquals(Failure.STORAGE, assertThrows(ApiFailure::class.java) { store.write(a, listOf(PlayEvent("bad!", "song", 1000))) }.failure)
        assertEquals(valid, backend.values[key])
    }

    @Test fun legacyPendingKeepsItsIdAndNewStreamContinuesAcrossEmptyQueueAndRepositoryRestart() = runTest {
        val backend = Memory()
        val store = JsonPlayEventStore(backend)
        val legacy = PlayEvent("offline_old_random_id", "legacy-song", 1000)
        store.write(a, listOf(legacy))
        val api = Api()
        val connection = connection("account-A", api)
        val dispatcher = StandardTestDispatcher(testScheduler)
        val first = PlayEventRepository(store, backgroundScope, dispatcher, { 2000 })
        val restarted = PlayEventRepository(JsonPlayEventStore(backend), backgroundScope, dispatcher, { 3000 })
        try {
            first.bind(a, connection) { true }; runCurrent()
            first.record(song("first-new")); runCurrent()
            val initial = store.load(a)
            assertEquals(legacy, initial.events.first())
            val prefix = "offline_v2_${initial.stream}_"
            assertTrue(checkNotNull(initial.stream).matches(Regex("[a-f0-9]{32}")))
            assertEquals(listOf(legacy.eventId, prefix + "1"), initial.events.map { it.eventId })
            first.flush(); runCurrent()
            assertEquals(initial.events, api.calls.single())
            assertEquals(initial.copy(events = emptyList()), store.load(a))
            first.clear()
            restarted.bind(a, connection) { true }; runCurrent()
            restarted.record(song("second-new")); runCurrent()
            assertEquals(prefix + "2", store.read(a).single().eventId)
        } finally { first.clear(); restarted.clear(); connection.network.retire() }
    }

    @Test fun noSequencedPlayUploadsBeforeAtomicQueueAndSequenceCommit() = runTest {
        val backend = Memory()
        val store = JsonPlayEventStore(backend)
        val api = Api()
        val connection = connection("account-A", api)
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 1000 })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            backend.writesFail = true
            repository.record(song()); runCurrent()
            repository.flush(); runCurrent()
            assertEquals(ClientNotice.STORAGE_FAILED, repository.notice.value)
            assertTrue(api.calls.isEmpty())
            assertTrue(store.read(a).isEmpty())
            backend.writesFail = false
            api.reply = { events ->
                val committed = store.load(a)
                assertEquals(committed.events, events)
                assertEquals(1L, committed.lastSequence)
                PlayEventReceipt(events.size, events.map { it.eventId })
            }
            repository.flush(); runCurrent()
            assertEquals(1, api.calls.size)
            assertTrue(store.read(a).isEmpty())
        } finally { repository.clear(); connection.network.retire() }
    }

    @Test fun deferredEventsStayQueuedDuringSourceOutageWhileAcceptedAndRejectedAreCleared() = runTest {
        val backend = Memory()
        val store = JsonPlayEventStore(backend)
        val initial = listOf(
            PlayEvent("e_acc", "song-acc", 1000L),
            PlayEvent("e_def", "song-def", 1001L),
            PlayEvent("e_rej", "song-rej", 1002L),
        )
        store.write(a, initial)
        val api = Api()
        api.reply = { events ->
            if (api.calls.size == 1) {
                PlayEventReceipt(
                    recorded = 1,
                    acceptedEventIds = listOf("e_acc"),
                    deferredEventIds = listOf("e_def"),
                    rejectedEventIds = listOf("e_rej"),
                )
            } else {
                PlayEventReceipt(1, events.map { it.eventId })
            }
        }
        val connection = connection("account-A", api)
        val repository = PlayEventRepository(store, backgroundScope, StandardTestDispatcher(testScheduler), { 2000 }, { "unused" })
        try {
            repository.bind(a, connection) { true }; runCurrent()
            repository.flush(); runCurrent()
            // Deferred event must not loop immediately in the first drain, and stays persisted on disk.
            assertEquals(1, api.calls.size)
            assertEquals(listOf("e_def"), repository.pending.value.map { it.eventId })
            assertEquals(listOf("e_def"), store.read(a).map { it.eventId })

            // When flushed later after source recovery, the deferred event succeeds and clears.
            repository.flush(); runCurrent()
            assertEquals(2, api.calls.size)
            assertEquals(listOf("e_def"), api.calls.last().map { it.eventId })
            assertTrue(repository.pending.value.isEmpty())
            assertTrue(store.read(a).isEmpty())
        } finally { repository.clear(); connection.network.retire() }
    }

    private class Memory : HistoryStorage {
        val values = ConcurrentHashMap<String, String>()
        var writesFail = false
        override fun read(key: String): String? = values[key]
        override fun write(key: String, value: String) { check(!writesFail); values[key] = value }
        override fun remove(key: String) { values.remove(key) }
    }
    private class Api : AccountApi {
        val calls = CopyOnWriteArrayList<List<PlayEvent>>()
        var uploadId: (String) -> String? = { it }
        var reply: (List<PlayEvent>) -> PlayEventReceipt = { PlayEventReceipt(it.size, it.map { event -> event.eventId }) }
        override fun storedTrackIdForPlayEvent(id: String): String? = uploadId(id)
        override fun submitPlayEvents(events: List<PlayEvent>): PlayEventReceipt { calls += events.toList(); return reply(events) }
        override fun songs(query: String, offset: Int) = SongPage(emptyList(), offset, false)
        override fun favorites() = emptyList<Song>()
        override fun changePassword(current: String, replacement: String) {}
        override fun logout() {}
    }
    private fun connection(id: String, api: AccountApi): ActiveConnection = ActiveConnection(
        SessionNetwork(InstanceAddress.parse("https://music.example")), api,
        AuthSession(Account(id, "listener", "Listener"), "csrf-fixture", false),
    )
}
