package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.PlaybackSnapshot
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID
import kotlin.math.floor

const val MAX_CHECKPOINT_QUEUE_TRACKS = 50
internal const val CHECKPOINT_SYNC_DEBOUNCE_MS = 1_800L
private const val MAX_CHECKPOINT_POSITION_SEC = 86_400.0
private const val MAX_CHECKPOINT_DEVICE_ID_LENGTH = 128
private const val MAX_CHECKPOINT_DEVICE_LABEL_LENGTH = 120
private const val CHECKPOINT_DEVICE_ID_KEY = "playback_checkpoint_device_id_v1"
private val CHECKPOINT_TRACK_ID_REGEX = Regex("^[A-Za-z0-9_-]{1,256}$")

data class PlaybackCheckpointSummary(
    val revision: Long,
    val updatedAt: Long,
    val trackId: String,
    val positionSec: Double,
    val deviceId: String,
    val deviceLabel: String,
)

data class PlaybackCheckpointDetail(
    val summary: PlaybackCheckpointSummary,
    val queueTrackIds: List<String>,
    val queueIndex: Int,
    val track: Song?,
    val queueTracks: List<Song>,
    val unavailableTrackIds: List<String>,
)

data class PlaybackCheckpointPayload(
    val trackId: String,
    val positionSec: Double,
    val queueTrackIds: List<String>,
    val queueIndex: Int,
    val deviceId: String,
    val deviceLabel: String,
)

data class CheckpointResumePlan(
    val songs: List<Song>,
    val targetIndex: Int,
    val positionMs: Long,
    val skippedCount: Int,
    val targetTrackReplaced: Boolean,
)

internal fun isCheckpointTrackIdValid(id: String): Boolean = CHECKPOINT_TRACK_ID_REGEX.matches(id)

internal fun sanitizeCheckpointDeviceText(value: String, maxLength: Int): String =
    value.filterNot { it.code < 32 || it.code == 127 }.trim().take(maxLength)

internal fun defaultAndroidDeviceLabel(): String = "Android"

/**
 * Builds a bounded, server-compatible checkpoint payload from a local playback snapshot.
 * Quantizes position to whole seconds so minor drift never causes redundant writes.
 */
internal fun buildPlaybackCheckpointPayload(
    snapshot: PlaybackSnapshot,
    deviceId: String,
    deviceLabel: String,
): PlaybackCheckpointPayload? {
    val current = snapshot.current ?: return null
    val trackId = current.id.trim()
    if (!isCheckpointTrackIdValid(trackId)) return null

    val positionSec = (snapshot.positionMs.coerceAtLeast(0L) / 1000.0)
        .let { if (it.isFinite()) floor(it).coerceIn(0.0, MAX_CHECKPOINT_POSITION_SEC) else 0.0 }

    val queueIds = LinkedHashSet<String>(MAX_CHECKPOINT_QUEUE_TRACKS)
    val rawQueue = snapshot.queue
    if (rawQueue.isNotEmpty()) {
        // Window around currentIndex so long queues still include the active track within the 50-item cap.
        val anchor = snapshot.currentIndex.takeIf { it in rawQueue.indices }
            ?: rawQueue.indexOfFirst { it.id == trackId }.takeIf { it >= 0 }
            ?: 0
        val start = if (rawQueue.size <= MAX_CHECKPOINT_QUEUE_TRACKS) 0
        else (anchor - MAX_CHECKPOINT_QUEUE_TRACKS / 2).coerceIn(0, rawQueue.size - MAX_CHECKPOINT_QUEUE_TRACKS)
        for (i in start until rawQueue.size) {
            val id = rawQueue[i].id.trim()
            if (isCheckpointTrackIdValid(id)) {
                queueIds.add(id)
                if (queueIds.size >= MAX_CHECKPOINT_QUEUE_TRACKS) break
            }
        }
    }
    if (trackId !in queueIds) {
        if (queueIds.size >= MAX_CHECKPOINT_QUEUE_TRACKS) {
            val trimmed = listOf(trackId) + queueIds.take(MAX_CHECKPOINT_QUEUE_TRACKS - 1)
            queueIds.clear()
            queueIds.addAll(trimmed)
        } else {
            queueIds.add(trackId)
        }
    }
    val orderedIds = queueIds.toList()
    val queueIndex = orderedIds.indexOf(trackId).coerceAtLeast(0)
    return PlaybackCheckpointPayload(
        trackId = trackId,
        positionSec = positionSec,
        queueTrackIds = orderedIds,
        queueIndex = queueIndex,
        deviceId = sanitizeCheckpointDeviceText(deviceId, MAX_CHECKPOINT_DEVICE_ID_LENGTH),
        deviceLabel = sanitizeCheckpointDeviceText(deviceLabel, MAX_CHECKPOINT_DEVICE_LABEL_LENGTH),
    )
}

internal fun checkpointSyncFingerprint(payload: PlaybackCheckpointPayload): String =
    "${payload.trackId}|${payload.queueIndex}|${payload.queueTrackIds.joinToString(",")}"

/**
 * Resolves a remote checkpoint into a playable local queue and target position.
 * Gracefully skips deleted or source-unavailable tracks; returns null if nothing is playable.
 * Preserves local playback position when targeting the same track already loaded locally;
 * starts at 0ms when switching to a different track.
 */
internal fun resolveCheckpointResumePlan(
    detail: PlaybackCheckpointDetail,
    localCurrentTrackId: String? = null,
    localPositionMs: Long = 0L,
): CheckpointResumePlan? {
    val unavailableSet = detail.unavailableTrackIds.toSet()
    val byId = LinkedHashMap<String, Song>()
    detail.queueTracks.forEach { song -> if (song.id !in byId) byId[song.id] = song }
    detail.track?.let { song -> if (song.id !in byId) byId[song.id] = song }

    val orderedIds = detail.queueTrackIds.ifEmpty { listOf(detail.summary.trackId) }
    val playableIndexed = mutableListOf<Pair<Int, Song>>()
    val seenPlayable = HashSet<String>()
    orderedIds.forEachIndexed { index, id ->
        val song = byId[id]
        if (song != null && song.canPlay && id !in unavailableSet && seenPlayable.add(song.id)) {
            playableIndexed += index to song
        }
    }
    if (playableIndexed.isEmpty()) {
        val fallback = detail.track?.takeIf { it.canPlay && it.id !in unavailableSet } ?: return null
        val positionMs = if (localCurrentTrackId != null && localCurrentTrackId == fallback.id && localPositionMs > 0L) {
            localPositionMs
        } else {
            0L
        }
        return CheckpointResumePlan(
            songs = listOf(fallback),
            targetIndex = 0,
            positionMs = positionMs,
            skippedCount = unavailableSet.size.coerceAtLeast((orderedIds.size - 1).coerceAtLeast(0)),
            targetTrackReplaced = fallback.id != detail.summary.trackId,
        )
    }

    val songs = playableIndexed.map { it.second }
    val exactTarget = songs.indexOfFirst { it.id == detail.summary.trackId }
    val targetIndex = if (exactTarget >= 0) {
        exactTarget
    } else {
        playableIndexed.indexOfFirst { it.first >= detail.queueIndex }.takeIf { it >= 0 } ?: 0
    }
    val targetReplaced = exactTarget < 0
    val targetSong = songs[targetIndex]
    val positionMs = if (localCurrentTrackId != null && localCurrentTrackId == targetSong.id && localPositionMs > 0L) {
        localPositionMs
    } else {
        0L
    }
    val omittedFromQueue = (orderedIds.distinct().size - songs.size).coerceAtLeast(0)
    val skippedCount = maxOf(omittedFromQueue, unavailableSet.size)
    return CheckpointResumePlan(
        songs = songs,
        targetIndex = targetIndex,
        positionMs = positionMs,
        skippedCount = skippedCount,
        targetTrackReplaced = targetReplaced,
    )
}

interface PlaybackCheckpointStore {
    fun deviceId(): String
    fun deviceLabel(): String
    fun readAppliedRevision(identity: HistoryIdentity): Long
    fun writeAppliedRevision(identity: HistoryIdentity, revision: Long)
    fun clearAccount(identity: HistoryIdentity)
}

/**
 * Per-account isolated store for cross-device playback checkpoint applied-revision state,
 * plus a stable account-agnostic device ID.
 */
class JsonPlaybackCheckpointStore(
    private val storage: HistoryStorage,
    private val deviceLabelProvider: () -> String = ::defaultAndroidDeviceLabel,
) : PlaybackCheckpointStore {
    private val lock = Any()
    @Volatile private var cachedDeviceId: String? = null

    override fun deviceId(): String {
        cachedDeviceId?.let { return it }
        return synchronized(lock) {
            cachedDeviceId?.let { return@synchronized it }
            val existing = runCatching { storage.read(CHECKPOINT_DEVICE_ID_KEY) }.getOrNull()
                ?.let { sanitizeCheckpointDeviceText(it, MAX_CHECKPOINT_DEVICE_ID_LENGTH) }
                ?.takeIf { it.isNotBlank() }
            val resolved = existing ?: "android-${UUID.randomUUID()}".take(MAX_CHECKPOINT_DEVICE_ID_LENGTH).also { created ->
                runCatching { storage.write(CHECKPOINT_DEVICE_ID_KEY, created) }
            }
            cachedDeviceId = resolved
            resolved
        }
    }

    override fun deviceLabel(): String =
        sanitizeCheckpointDeviceText(deviceLabelProvider(), MAX_CHECKPOINT_DEVICE_LABEL_LENGTH).ifBlank { "Android" }

    override fun readAppliedRevision(identity: HistoryIdentity): Long = synchronized(lock) {
        val raw = runCatching { storage.read(accountKey(identity)) }.getOrNull() ?: return@synchronized 0L
        runCatching {
            val doc = JSONObject(raw)
            if (doc.optInt("version", -1) != 1) return@runCatching 0L
            val applied = if (doc.has("appliedRevision")) doc.optLong("appliedRevision", 0L)
            else doc.optLong("dismissedRevision", 0L)
            applied.coerceAtLeast(0L)
        }.getOrDefault(0L)
    }

    override fun writeAppliedRevision(identity: HistoryIdentity, revision: Long) {
        if (revision <= 0L) return
        synchronized(lock) {
            val current = readAppliedRevision(identity)
            if (revision <= current) return
            val payload = JSONObject()
                .put("version", 1)
                .put("appliedRevision", revision)
                .toString()
            runCatching { storage.write(accountKey(identity), payload) }
        }
    }

    override fun clearAccount(identity: HistoryIdentity) {
        synchronized(lock) {
            runCatching { storage.remove(accountKey(identity)) }
        }
    }

    private fun accountKey(identity: HistoryIdentity): String {
        val normalized = identity.normalized()
        val payload = "FlareTune.Checkpoint.v1|${normalized.origin.length}:${normalized.origin}|${normalized.accountId.length}:${normalized.accountId}"
        val digest = MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8))
        return "checkpoint_v1_" + digest.joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}

class InMemoryPlaybackCheckpointStore(
    private val fixedDeviceId: String = "android-test-device",
    private val fixedDeviceLabel: String = "Android",
) : PlaybackCheckpointStore {
    private val applied = mutableMapOf<HistoryIdentity, Long>()

    override fun deviceId(): String = fixedDeviceId
    override fun deviceLabel(): String = fixedDeviceLabel

    override fun readAppliedRevision(identity: HistoryIdentity): Long = synchronized(applied) {
        applied[identity.normalized()] ?: 0L
    }

    override fun writeAppliedRevision(identity: HistoryIdentity, revision: Long) {
        synchronized(applied) {
            val key = identity.normalized()
            val prev = applied[key] ?: 0L
            if (revision > prev) applied[key] = revision
        }
    }

    override fun clearAccount(identity: HistoryIdentity) {
        synchronized(applied) { applied.remove(identity.normalized()) }
    }
}
