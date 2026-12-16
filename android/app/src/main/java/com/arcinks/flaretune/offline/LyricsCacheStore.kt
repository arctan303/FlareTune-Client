package com.arcinks.flaretune.offline

import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.LyricsCache
import com.arcinks.flaretune.data.isCacheableTerminalLyrics
import com.arcinks.flaretune.data.readLyricInterludes
import com.arcinks.flaretune.data.writeAtomically
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.LyricWord
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

/**
 * Account-isolated local LRU cache for terminal lyrics documents.
 *
 * Each (origin, accountId) identity owns a separate disk subdirectory and in-memory LRU map so
 * switching accounts, logging out, or removing an account can never leak cached lyrics across
 * identities.
 */
class LyricsCacheStore(
    private val directory: File,
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val maxBytes: Long = DEFAULT_MAX_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
) : LyricsCache {
    init {
        require(maxEntries > 0) { "maxEntries must be positive" }
        require(maxBytes > 0) { "maxBytes must be positive" }
    }

    private data class CachedEntry(
        val songId: String,
        val recordingVersion: String?,
        val etag: String?,
        val document: LyricDocument,
        val sizeBytes: Long,
        var lastAccessedMs: Long,
    )

    private data class DiskEntry(
        val fileKey: String,
        var sizeBytes: Long,
        var lastAccessedMs: Long,
    )

    private val lock = Any()
    private var nextEpoch = 1L
    private var globalClearEpoch = 0L
    private val ownerEpochs = mutableMapOf<String, Long>()
    private val memory = mutableMapOf<String, LinkedHashMap<String, CachedEntry>>()
    private val diskIndex = mutableMapOf<String, LinkedHashMap<String, DiskEntry>>()

    override fun epoch(identity: HistoryIdentity): Long = synchronized(lock) {
        currentEpochLocked(ownerKey(identity))
    }

    override fun get(identity: HistoryIdentity, songId: String, recordingVersion: String?): LyricDocument? = synchronized(lock) {
        if (songId.isBlank()) return@synchronized null
        val owner = ownerKey(identity)
        val fileKey = lyricsCacheHash(songId)
        val expectedVersion = normalizeVersion(recordingVersion)
        val now = clock()

        val memMap = memory[owner]
        val memEntry = memMap?.get(fileKey)
        if (memEntry != null) {
            if (memEntry.songId != songId || memEntry.recordingVersion != expectedVersion ||
                !memEntry.document.isCacheableTerminalLyrics()
            ) {
                removeLocked(owner, fileKey)
                return@synchronized null
            }
            memEntry.lastAccessedMs = now
            diskIndex[owner]?.get(fileKey)?.let { it.lastAccessedMs = now }
            runCatching { entryFile(owner, fileKey).setLastModified(now) }
            return@synchronized memEntry.document
        }

        val target = entryFile(owner, fileKey)
        if (!target.isFile) return@synchronized null
        val parsed = runCatching {
            val json = JSONObject(target.readText())
            if (json.optInt("version") != SCHEMA_VERSION) return@runCatching null
            val storedSongId = json.text("songId") ?: return@runCatching null
            val storedVersion = normalizeVersion(json.text("recordingVersion"))
            val storedEtag = json.text("etag")
            val docJson = json.optJSONObject("document") ?: return@runCatching null
            val document = readLyrics(docJson).copy(resultRef = null)
            CachedEntry(
                songId = storedSongId,
                recordingVersion = storedVersion,
                etag = storedEtag,
                document = document,
                sizeBytes = target.length(),
                lastAccessedMs = now,
            )
        }.getOrNull()

        if (parsed == null || parsed.songId != songId || parsed.recordingVersion != expectedVersion ||
            !parsed.document.isCacheableTerminalLyrics()
        ) {
            removeLocked(owner, fileKey)
            return@synchronized null
        }

        val ownerMemory = memoryMapLocked(owner)
        ownerMemory[fileKey] = parsed
        trimMemoryLocked(ownerMemory)
        diskIndex[owner]?.get(fileKey)?.let { it.lastAccessedMs = now }
        runCatching { target.setLastModified(now) }
        parsed.document
    }

    override fun put(
        identity: HistoryIdentity,
        songId: String,
        recordingVersion: String?,
        document: LyricDocument,
        etag: String?,
    ) = synchronized(lock) {
        putLocked(ownerKey(identity), songId, recordingVersion, document, etag)
    }

    override fun putIfEpoch(
        identity: HistoryIdentity,
        expectedEpoch: Long,
        songId: String,
        recordingVersion: String?,
        document: LyricDocument,
        etag: String?,
        admit: () -> Boolean,
    ): Boolean = synchronized(lock) {
        val owner = ownerKey(identity)
        if (currentEpochLocked(owner) != expectedEpoch || !admit()) return@synchronized false
        putLocked(owner, songId, recordingVersion, document, etag)
        true
    }

    private fun putLocked(
        owner: String,
        songId: String,
        recordingVersion: String?,
        document: LyricDocument,
        etag: String?,
    ) {
        if (songId.isBlank() || !document.isCacheableTerminalLyrics()) return
        val fileKey = lyricsCacheHash(songId)
        val normalizedVersion = normalizeVersion(recordingVersion)
        val normalizedEtag = etag?.takeUnless { it.isBlank() }
        val sanitized = document.copy(resultRef = null)
        val now = clock()

        val payload = JSONObject()
            .put("version", SCHEMA_VERSION)
            .put("songId", songId)
            .put("recordingVersion", normalizedVersion)
            .put("etag", normalizedEtag)
            .put("cachedAtMs", now)
            .put("lastAccessedMs", now)
            .put("document", writeLyrics(sanitized))
            .toString()
            .toByteArray(Charsets.UTF_8)

        if (payload.size.toLong() > maxBytes) {
            removeLocked(owner, fileKey)
            return
        }

        val target = entryFile(owner, fileKey)
        target.writeAtomically(payload)
        runCatching { target.setLastModified(now) }

        val sizeBytes = target.length().takeIf { it > 0L } ?: payload.size.toLong()
        val ownerDisk = diskIndexLocked(owner)
        ownerDisk[fileKey] = DiskEntry(fileKey, sizeBytes, now)

        val ownerMemory = memoryMapLocked(owner)
        ownerMemory[fileKey] = CachedEntry(
            songId = songId,
            recordingVersion = normalizedVersion,
            etag = normalizedEtag,
            document = sanitized,
            sizeBytes = sizeBytes,
            lastAccessedMs = now,
        )

        evictLocked(owner, ownerDisk, ownerMemory, protectedFileKey = fileKey)
        trimMemoryLocked(ownerMemory)
    }

    override fun remove(identity: HistoryIdentity, songId: String) = synchronized(lock) {
        if (songId.isBlank()) return@synchronized
        removeLocked(ownerKey(identity), lyricsCacheHash(songId))
    }

    override fun clearAccount(identity: HistoryIdentity) {
        clearByOwnerKey(ownerKey(identity))
    }

    internal fun clearByOwnerKey(owner: String) = synchronized(lock) {
        ownerEpochs[owner] = nextEpoch++
        memory.remove(owner)
        diskIndex.remove(owner)
        ownerDirectory(owner).deleteRecursively()
        Unit
    }

    override fun clearAll() = synchronized(lock) {
        globalClearEpoch = nextEpoch++
        ownerEpochs.clear()
        memory.clear()
        diskIndex.clear()
        directory.deleteRecursively()
        Unit
    }

    private fun currentEpochLocked(owner: String): Long = maxOf(globalClearEpoch, ownerEpochs[owner] ?: 0L)

    internal fun entryCount(identity: HistoryIdentity): Int = synchronized(lock) {
        diskIndexLocked(ownerKey(identity)).size
    }

    internal fun totalBytes(identity: HistoryIdentity): Long = synchronized(lock) {
        diskIndexLocked(ownerKey(identity)).values.sumOf { it.sizeBytes }
    }

    private fun ownerKey(identity: HistoryIdentity): String = identity.normalized().let {
        lyricsCacheHash(it.origin + "\u0000" + it.accountId)
    }

    private fun ownerDirectory(owner: String): File = directory.resolve(owner)

    private fun entryFile(owner: String, fileKey: String): File = ownerDirectory(owner).resolve("$fileKey.json")

    private fun normalizeVersion(version: String?): String? = version?.takeUnless { it.isBlank() }

    private fun memoryMapLocked(owner: String): LinkedHashMap<String, CachedEntry> =
        memory.getOrPut(owner) { LinkedHashMap(32, 0.75f, true) }

    private fun diskIndexLocked(owner: String): LinkedHashMap<String, DiskEntry> =
        diskIndex.getOrPut(owner) {
            val map = LinkedHashMap<String, DiskEntry>(32, 0.75f, true)
            val dir = ownerDirectory(owner)
            if (dir.isDirectory) {
                dir.listFiles().orEmpty()
                    .filter { it.isFile && it.name.endsWith(".json") }
                    .sortedBy { it.lastModified() }
                    .forEach { file ->
                        val key = file.name.removeSuffix(".json")
                        map[key] = DiskEntry(key, file.length(), file.lastModified())
                    }
            }
            map
        }

    private fun removeLocked(owner: String, fileKey: String) {
        memory[owner]?.remove(fileKey)
        diskIndex[owner]?.remove(fileKey)
        entryFile(owner, fileKey).delete()
    }

    private fun evictLocked(
        owner: String,
        ownerDisk: LinkedHashMap<String, DiskEntry>,
        ownerMemory: LinkedHashMap<String, CachedEntry>,
        protectedFileKey: String,
    ) {
        var total = ownerDisk.values.sumOf { it.sizeBytes }
        val iterator = ownerDisk.entries.iterator()
        while ((ownerDisk.size > maxEntries || total > maxBytes) && iterator.hasNext()) {
            val candidate = iterator.next()
            if (candidate.key == protectedFileKey) continue
            iterator.remove()
            total -= candidate.value.sizeBytes
            ownerMemory.remove(candidate.key)
            entryFile(owner, candidate.key).delete()
        }
    }

    private fun trimMemoryLocked(ownerMemory: LinkedHashMap<String, CachedEntry>) {
        val iterator = ownerMemory.entries.iterator()
        while (ownerMemory.size > maxEntries && iterator.hasNext()) {
            iterator.next()
            iterator.remove()
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 300
        const val DEFAULT_MAX_BYTES = 8L * 1024 * 1024
        private const val SCHEMA_VERSION = 1
    }
}

private fun lyricsCacheHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

private fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeUnless { it.isBlank() }

private fun JSONObject.rows(key: String): List<JSONObject> = optJSONArray(key)?.let { rows ->
    List(rows.length()) { i -> rows.getJSONObject(i) }
}.orEmpty()

private fun writeLyrics(document: LyricDocument): JSONObject = JSONObject()
    .put("instrumental", document.instrumental).put("syncMode", document.syncMode)
    .put("translationState", document.translationState.name)
    .put("translationSupported", document.translationSupported)
    .put("sourceId", document.sourceId)
    .put("translationLanguage", document.translationLanguage)
    .put("translationTarget", document.translationTargetLanguage)
    .put("lines", JSONArray(document.lines.map { line ->
        JSONObject().put("text", line.text).put("translation", line.translation)
            .put("start", line.timeSeconds).put("end", line.endTimeSeconds)
            .put("words", JSONArray(line.words.map { word ->
                JSONObject().put("text", word.text).put("start", word.startTimeSeconds).put("end", word.endTimeSeconds)
            }))
    }))
    .apply {
        if (document.interludes.isNotEmpty()) put("interludes", JSONArray(document.interludes.map { interlude ->
            JSONObject().put("time", interlude.timeSeconds).put("endTime", interlude.endTimeSeconds)
        }))
    }

private fun readLyrics(json: JSONObject): LyricDocument = LyricDocument(
    instrumental = json.optBoolean("instrumental"), syncMode = json.optString("syncMode", "none"),
    translationState = LyricTranslationStatus.valueOf(json.getString("translationState")),
    translationSupported = json.optBoolean("translationSupported", false),
    sourceId = json.text("sourceId"),
    translationLanguage = json.text("translationLanguage"), translationTargetLanguage = json.text("translationTarget"),
    interludes = json.readLyricInterludes(),
    lines = json.rows("lines").map { line ->
        LyricLine(
            line.getString("text"), line.text("translation"), (line.opt("start") as? Number)?.toDouble(),
            (line.opt("end") as? Number)?.toDouble(), line.rows("words").map { word ->
                LyricWord(word.getString("text"), word.getDouble("start"), word.getDouble("end"))
            },
        )
    },
)
