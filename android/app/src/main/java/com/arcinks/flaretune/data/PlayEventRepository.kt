package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.ListeningMode
import com.arcinks.flaretune.model.ListeningOrigin
import com.arcinks.flaretune.model.PlayEvent
import com.arcinks.flaretune.model.PlayEventReceipt
import com.arcinks.flaretune.model.Song
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

interface PlayEventStore {
    fun load(identity: HistoryIdentity): StoredPlayEvents
    fun save(identity: HistoryIdentity, state: StoredPlayEvents)
    fun read(identity: HistoryIdentity): List<PlayEvent> = load(identity).events
    fun write(identity: HistoryIdentity, events: List<PlayEvent>) = save(identity, load(identity).copy(events = events))
}

data class StoredPlayEvents(
    val events: List<PlayEvent> = emptyList(),
    val stream: String? = null,
    val lastSequence: Long = 0,
)

private const val MAX_SEQUENCE = 9_007_199_254_740_991L
private val playStreamPattern = Regex("[0-9a-f]{32}")
private val sequencedEventPattern = Regex("offline_v2_([0-9a-f]{32})_([1-9][0-9]{0,15})")
private val playEventOrder = compareBy<PlayEvent> { it.playedAt }.thenBy { it.eventId }

/** Event-only owner-keyed persistence, with no metadata URLs, cookies or result references. */
class JsonPlayEventStore(private val storage: HistoryStorage) : PlayEventStore {
    override fun load(identity: HistoryIdentity): StoredPlayEvents = localStateOperation {
        val raw = storage.read(listeningStorageKey("play_events_v1", identity)) ?: return@localStateOperation StoredPlayEvents()
        if (raw.toByteArray(Charsets.UTF_8).size > 2 * 1024 * 1024) localStateFailure()
        val data = JSONObject(raw)
        val stream = when (data.opt("version")) {
            1 -> { exactKeys(data, setOf("version", "events")); null }
            2 -> {
                exactKeys(data, setOf("version", "events", "stream", "last_sequence"))
                localString(data, "stream")
            }
            else -> localStateFailure()
        }
        val lastSequence = if (stream == null) 0 else localLong(data, "last_sequence")
        val rows = data.optJSONArray("events") ?: localStateFailure()
        if (rows.length() > 10_000) localStateFailure()
        val events = (0 until rows.length()).map { index ->
            val row = rows.optJSONObject(index) ?: localStateFailure()
            val fields = mutableSetOf("event_id", "song_id", "played_at")
            val mode = if (row.has("mode")) {
                fields += "mode"
                ListeningMode.entries.firstOrNull { it.wire == localString(row, "mode") } ?: localStateFailure()
            } else null
            val origin = if (row.has("origin_kind") || row.has("origin_id")) {
                fields += setOf("origin_kind", "origin_id")
                ListeningOrigin(localString(row, "origin_kind"), localString(row, "origin_id"))
            } else null
            exactKeys(row, fields)
            validPlayEvent(PlayEvent(localString(row, "event_id"), localString(row, "song_id"),
                localLong(row, "played_at"), mode, origin))
        }
        validatePlayState(StoredPlayEvents(events.sortedWith(playEventOrder), stream, lastSequence))
    }
    override fun save(identity: HistoryIdentity, state: StoredPlayEvents) = localStateOperation {
        val (events, stream, lastSequence) = validatePlayState(state)
        val key = listeningStorageKey("play_events_v1", identity)
        if (events.isEmpty() && stream == null) { storage.remove(key); return@localStateOperation }
        val rows = JSONArray(events.map { event ->
            validPlayEvent(event)
            JSONObject().put("event_id", event.eventId).put("song_id", event.songId).put("played_at", event.playedAt)
                .put("mode", event.mode?.wire).put("origin_kind", event.origin?.kind).put("origin_id", event.origin?.id)
        })
        val data = JSONObject().put("version", if (stream == null) 1 else 2).put("events", rows)
        if (stream != null) data.put("stream", stream).put("last_sequence", lastSequence)
        val raw = data.toString()
        if (raw.toByteArray(Charsets.UTF_8).size > 2 * 1024 * 1024) localStateFailure()
        storage.write(key, raw)
    }
}

private fun validatePlayState(state: StoredPlayEvents): StoredPlayEvents = state.also {
    val (events, stream, lastSequence) = state
    if (events.size > 10_000 || events.map { it.eventId }.distinct().size != events.size ||
        (stream != null && (!playStreamPattern.matches(stream) || lastSequence !in 1..MAX_SEQUENCE)) ||
        (stream == null && lastSequence != 0L)) localStateFailure()
    if (stream != null && events.any { event ->
        val match = sequencedEventPattern.matchEntire(event.eventId)
        match != null && match.groupValues[1] == stream && match.groupValues[2].toLong() > lastSequence
    }) localStateFailure()
}

private fun validPlayEvent(event: PlayEvent): PlayEvent = event.also {
    if (!it.eventId.matches(Regex("[A-Za-z0-9_-]{1,128}")) || it.songId.isBlank() || it.songId.length > 256 ||
        it.origin != null && it.mode == null || it.songId.any { c -> c.code < 32 || c.code == 127 } || it.playedAt !in 1..MAX_SEQUENCE) localStateFailure()
}

/** Serial disk actor plus separate network jobs: a slow upload never delays recording the next play. */
class PlayEventRepository(
    private val store: PlayEventStore,
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
    private val createId: (() -> String)? = null,
) {
    private val lock = Any()
    private var generation = 0L
    private data class Binding(val generation: Long, val identity: HistoryIdentity, val connection: ActiveConnection,
        val isCurrent: () -> Boolean, var flushing: Boolean = false, var failures: Int = 0)
    private var binding: Binding? = null
    private val queues = mutableMapOf<HistoryIdentity, LinkedHashMap<String, PlayEvent>>()
    private val drafts = mutableMapOf<HistoryIdentity, LinkedHashMap<String, PlayEvent>>()
    private val saved = mutableMapOf<HistoryIdentity, StoredPlayEvents>()
    private var timer: Job? = null
    private var uploadJob: Job? = null
    private val mutablePending = MutableStateFlow<List<PlayEvent>>(emptyList())
    private val mutableNotice = MutableStateFlow<ClientNotice?>(null)
    private val mutableUploading = MutableStateFlow(false)
    private val mutableAcknowledgedAt = MutableStateFlow(0L)
    private val mutableHistoryRevision = MutableStateFlow<Pair<HistoryIdentity, Long>?>(null)
    val historyRevision = mutableHistoryRevision.asStateFlow()
    // Live-only previews are never replayed from disk or inferred from an upload receipt.
    private val mutableQualified = MutableSharedFlow<QualifiedPlay>(extraBufferCapacity = 16)
    internal val qualified = mutableQualified.asSharedFlow()
    val pending: StateFlow<List<PlayEvent>> = mutablePending.asStateFlow()
    val notice: StateFlow<ClientNotice?> = mutableNotice.asStateFlow()
    val uploading: StateFlow<Boolean> = mutableUploading.asStateFlow()
    val lastAcknowledgedAt: StateFlow<Long> = mutableAcknowledgedAt.asStateFlow()
    private sealed interface Command {
        data class Load(val binding: Binding) : Command
        data class Persist(val identity: HistoryIdentity) : Command
        data class Flush(val binding: Binding, val attempted: Set<String> = emptySet()) : Command
        data class Ack(val binding: Binding, val submitted: List<PlayEvent>, val receipt: PlayEventReceipt, val attempted: Set<String>) : Command
        data class Failed(val binding: Binding, val error: Exception) : Command
    }
    private val commands = Channel<Command>(Channel.UNLIMITED)
    private val worker = scope.launch(ioDispatcher) {
        for (command in commands) when (command) {
            is Command.Load -> if (current(command.binding) && ensureLoaded(command.binding.identity)) {
                publish(command.binding.identity)
                schedule(command.binding)
            }
            is Command.Persist -> {
                persist(command.identity)
                synchronized(lock) { binding?.takeIf { it.identity == command.identity } }?.let(::schedule)
            }
            is Command.Flush -> startUpload(command.binding, command.attempted)
            is Command.Ack -> acknowledge(command)
            is Command.Failed -> failed(command)
        }
    }

    fun bind(identity: HistoryIdentity, connection: ActiveConnection, isCurrent: () -> Boolean) {
        val owner = identity.normalized()
        if (owner != HistoryIdentity(connection.network.address.origin, connection.auth.account.id).normalized()) throw ApiFailure(Failure.REQUEST)
        synchronized(lock) {
            if (binding?.connection?.network === connection.network && binding?.identity == owner) return
            generation++
            timer?.cancel(); uploadJob?.cancel()
            val next = Binding(generation, owner, connection, isCurrent)
            binding = next
            mutableHistoryRevision.value = null
            mutablePending.value = emptyList(); mutableNotice.value = null; mutableUploading.value = false; mutableAcknowledgedAt.value = 0
            send(Command.Load(next))
        }
    }

    fun record(song: Song, mode: ListeningMode? = null, origin: ListeningOrigin? = null) {
        synchronized(lock) {
            val owner = binding?.takeIf(::current) ?: return
            val pendingDrafts = drafts.getOrPut(owner.identity) { linkedMapOf() }
            if (pendingDrafts.size + (queues[owner.identity]?.size ?: 0) >= 10_000) { mutableNotice.value = ClientNotice.RATE_LIMITED; return }
            val event = try { validPlayEvent(PlayEvent(createId?.invoke() ?: UUID.randomUUID().toString(), song.id, now(), mode, origin)) }
                catch (_: ApiFailure) { mutableNotice.value = ClientNotice.STORAGE_FAILED; return }
            pendingDrafts[event.eventId] = event
            mutableQualified.tryEmit(QualifiedPlay(owner.identity, event, song))
            mutablePending.value = sorted(owner.identity)
            send(Command.Persist(owner.identity))
        }
    }

    fun flush() { synchronized(lock) { binding?.takeIf(::current)?.let { send(Command.Flush(it)) } } }

    /** Retires network authority and UI immediately; unacknowledged owner-keyed events remain retryable. */
    fun clear() {
        synchronized(lock) {
            generation++
            binding = null
            timer?.cancel(); timer = null
            uploadJob?.cancel(); uploadJob = null
            mutablePending.value = emptyList(); mutableNotice.value = null; mutableUploading.value = false; mutableAcknowledgedAt.value = 0
            mutableHistoryRevision.value = null
        }
    }

    private fun send(command: Command) { if (!worker.isActive || commands.trySend(command).isFailure) mutableNotice.value = ClientNotice.STORAGE_FAILED }
    private fun current(value: Binding): Boolean = synchronized(lock) {
        binding === value && value.generation == generation && value.connection.network.isActive &&
            !value.connection.auth.mustChangePassword && try { value.isCurrent() } catch (_: Exception) { false }
    }
    private fun sorted(identity: HistoryIdentity): List<PlayEvent> =
        (queues[identity]?.values.orEmpty() + drafts[identity]?.values.orEmpty()).sortedWith(playEventOrder)
    private fun publish(identity: HistoryIdentity, error: ClientNotice? = null) {
        synchronized(lock) { binding?.takeIf { it.identity == identity && current(it) }?.let {
            mutablePending.value = sorted(identity)
            mutableNotice.value = error
        } }
    }
    private fun ensureLoaded(identity: HistoryIdentity): Boolean {
        if (identity in saved) return true
        return try {
            val persisted = store.load(identity)
            synchronized(lock) {
                val queue = queues.getOrPut(identity) { linkedMapOf() }
                persisted.events.forEach { queue[it.eventId] = it }
            }
            saved[identity] = persisted
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            publish(identity, ClientNotice.STORAGE_FAILED)
            false
        }
    }
    private fun persist(identity: HistoryIdentity): Boolean {
        if (!ensureLoaded(identity)) return false
        return try {
            val previous = saved.getValue(identity)
            val (existing, added) = synchronized(lock) {
                val committed = queues[identity]?.values.orEmpty().toList()
                committed to drafts[identity]?.values.orEmpty().take(10_000 - committed.size)
            }
            var stream = previous.stream
            var sequence = previous.lastSequence
            if (createId == null && added.isNotEmpty() && (stream == null || sequence > MAX_SEQUENCE - added.size)) {
                stream = UUID.randomUUID().toString().replace("-", "")
                sequence = 0
            }
            val assigned = added.map { event ->
                if (createId != null) event else event.copy(eventId = "offline_v2_${checkNotNull(stream)}_${++sequence}")
            }
            val next = StoredPlayEvents((existing + assigned).sortedWith(playEventOrder), stream, sequence)
            if (next != previous) store.save(identity, next)
            saved[identity] = next
            synchronized(lock) {
                val queue = queues.getValue(identity)
                assigned.forEach { queue[it.eventId] = it }
                added.forEach { drafts[identity]?.remove(it.eventId) }
            }
            publish(identity)
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            publish(identity, ClientNotice.STORAGE_FAILED)
            false
        }
    }
    private fun schedule(value: Binding, retryMs: Long? = null) {
        if (!current(value)) return
        val snapshot = synchronized(lock) { uploadableEvents(value) }
        if (snapshot.isEmpty()) { timer?.cancel(); timer = null; return }
        if (value.flushing) return
        timer?.cancel()
        val wait = retryMs ?: if (snapshot.size >= 10) 0L else (600_000 - (now() - snapshot.first().playedAt)).coerceIn(0, 600_000)
        timer = scope.launch { delay(wait); if (current(value)) send(Command.Flush(value)) }
    }

    // Keep unrecognized legacy IDs in the owner-keyed store without trapping valid events behind them.
    private fun uploadableEvents(value: Binding): List<PlayEvent> =
        queues[value.identity]?.values.orEmpty().filter {
            value.connection.api.storedTrackIdForPlayEvent(it.songId) != null
        }.sortedWith(playEventOrder)

    private fun startUpload(value: Binding, attempted: Set<String>) {
        if (!current(value) || value.flushing || !ensureLoaded(value.identity)) return
        // A request may reach the server even if its response or this process
        // is lost. Only send IDs whose queue and sequence are already durable.
        if (!persist(value.identity)) { schedule(value, 30_000); return }
        val batch = synchronized(lock) {
            uploadableEvents(value).filterNot { it.eventId in attempted }.take(25)
        }
        if (batch.isEmpty()) { schedule(value, 30_000); return }
        synchronized(lock) {
            if (!current(value)) return
            value.flushing = true
            mutableUploading.value = true
        }
        val tried = attempted + batch.map { it.eventId }
        uploadJob = scope.launch(ioDispatcher) {
            try {
                if (!current(value)) return@launch
                val receipt = value.connection.api.submitPlayEvents(batch)
                send(Command.Ack(value, batch, receipt, tried))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                send(Command.Failed(value, error))
            }
        }
    }
    private fun acknowledge(command: Command.Ack) {
        val value = command.binding
        if (!current(value)) return
        val submitted = command.submitted.map { it.eventId }.toSet()
        val accepted = command.receipt.acceptedEventIds.filter { it in submitted }.toSet()
        val rejected = command.receipt.rejectedEventIds.filter { it in submitted && it !in accepted }.toSet()
        val deferred = command.receipt.deferredEventIds.filter { it in submitted && it !in accepted && it !in rejected }.toSet()
        val removed = accepted + rejected
        synchronized(lock) {
            if (!current(value)) return
            removed.forEach { queues[value.identity]?.remove(it) }
            value.flushing = false; value.failures = 0
            mutableUploading.value = false
            if (accepted.isNotEmpty()) mutableAcknowledgedAt.value = now()
            command.receipt.historyRevision?.let { revision ->
                mutableHistoryRevision.value = value.identity to revision
            }
        }
        persist(value.identity)
        val more = synchronized(lock) {
            uploadableEvents(value).any { it.eventId !in command.attempted && it.eventId !in deferred }
        }
        if (more) send(Command.Flush(value, command.attempted)) else schedule(value, 30_000)
    }
    private fun failed(command: Command.Failed) {
        val value = command.binding
        if (!current(value)) return
        val notice = when ((command.error as? ApiFailure)?.failure) {
            Failure.RATE_LIMITED -> ClientNotice.RATE_LIMITED
            Failure.SESSION_EXPIRED, Failure.RETIRED -> ClientNotice.SESSION_EXPIRED
            Failure.SERVER_UPGRADE_REQUIRED -> ClientNotice.SERVER_UPGRADE_REQUIRED
            Failure.SERVER_INCOMPATIBLE -> ClientNotice.SERVER_INCOMPATIBLE
            Failure.CLIENT_UPDATE_REQUIRED -> ClientNotice.CLIENT_UPDATE_REQUIRED
            Failure.FORBIDDEN -> ClientNotice.FORBIDDEN
            else -> ClientNotice.NETWORK
        }
        synchronized(lock) { value.flushing = false; value.failures = (value.failures + 1).coerceAtMost(5); mutableUploading.value = false }
        publish(value.identity, notice)
        val backoff = (30_000L * (1L shl (value.failures - 1))).coerceAtMost(300_000)
        schedule(value, maxOf(backoff, value.connection.network.quotaRetryAfterMs() ?: 0L))
    }
}
