package com.arcinks.flaretune.offline

import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.putSongRelations
import com.arcinks.flaretune.data.readLyricInterludes
import com.arcinks.flaretune.data.readSongRelations
import com.arcinks.flaretune.data.writeAtomically
import com.arcinks.flaretune.model.AvailabilityStatus
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.LyricWord
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongRelations
import com.arcinks.flaretune.model.TrackAvailability
import com.arcinks.flaretune.model.TrackCapabilities
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID

internal fun offlineHash(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

/** Reserve only space already free on the download volume. A later write can still fail. */
@android.annotation.SuppressLint("UsableSpace")
internal fun File.immediatelyUsableBytes(): Long = usableSpace

internal data class DownloadRecord(
    val song: Song,
    val status: OfflineDownloadStatus = OfflineDownloadStatus.QUEUED,
    val lyricsStatus: OfflineLyricsStatus = OfflineLyricsStatus.QUEUED,
    val lyricsReference: String? = null,
    val lyrics: LyricDocument? = null,
    val mobileOnce: Boolean = false,
    val completedBytes: Long = 0,
    val previousSong: Song? = null,
    val previousBytes: Long = 0,
    val previousLyrics: LyricDocument? = null,
    val intentId: String = UUID.randomUUID().toString(),
)

internal data class OfflineIndex(
    val songs: Map<String, Song> = emptyMap(),
    val downloads: Map<String, DownloadRecord> = emptyMap(),
    val playlists: List<PlaylistDetail> = emptyList(),
    val pendingLyrics: Pair<String, String?>? = null,
)

internal class OfflineStore(val directory: File, private val address: InstanceAddress? = null) {
    private val file = directory.resolve("library.json")
    val downloads = directory.resolve("downloads")
    val covers = directory.resolve("covers")
    fun complete(key: String) = downloads.resolve("${offlineHash(key)}.audio")
    fun partial(key: String, intentId: String) = downloads.resolve("${offlineHash(key)}-$intentId.part")
    fun cover(url: String) = covers.resolve(offlineHash(url))

    fun read(): OfflineIndex {
        val json = try { JSONObject(file.readText()) }
        catch (_: java.io.FileNotFoundException) { return OfflineIndex() }
        if (json.optInt("version") != 1) throw IOException("Unsupported offline index")
        val songs = json.rows("songs").map(::readSong).mapNotNull { song ->
            OfflineMediaRepository.mediaKey(song)?.let { it to song }
        }.toMap()
        val downloads = json.rows("downloads").map { row ->
            val song = readSong(row.getJSONObject("song"))
            val status = OfflineDownloadStatus.valueOf(row.getString("status"))
            val record = DownloadRecord(
                song = song,
                status = if (status == OfflineDownloadStatus.DOWNLOADING) OfflineDownloadStatus.QUEUED else status,
                lyricsStatus = OfflineLyricsStatus.valueOf(row.getString("lyricsStatus")),
                lyricsReference = row.text("lyricsReference"),
                lyrics = row.optJSONObject("lyrics")?.let(::readLyrics),
                completedBytes = row.optLong("completedBytes"),
                previousSong = row.optJSONObject("previousSong")?.let(::readSong),
                previousBytes = row.optLong("previousBytes"),
                previousLyrics = row.optJSONObject("previousLyrics")?.let(::readLyrics),
                intentId = row.text("intentId")?.takeIf { it.matches(INTENT_ID) } ?: UUID.randomUUID().toString(),
                // A mobile exception applies only while its initiating app process is alive.
            )
            song.id to record
        }.toMap()
        return OfflineIndex(songs, downloads, json.rows("playlists").map { readPlaylist(it, address) },
            json.text("pendingLyricsSong")?.let { it to json.text("pendingLyricsReference") })
    }

    fun write(index: OfflineIndex) {
        val json = JSONObject().put("version", 1)
            .put("pendingLyricsSong", index.pendingLyrics?.first)
            .put("pendingLyricsReference", index.pendingLyrics?.second)
            .put("songs", JSONArray(index.songs.values.map(::writeSong)))
            .put("playlists", JSONArray(index.playlists.map { writePlaylist(it, address) }))
            .put("downloads", JSONArray(index.downloads.values.map { record ->
                JSONObject().put("song", writeSong(record.song))
                    .put("status", record.status.name).put("lyricsStatus", record.lyricsStatus.name)
                    .put("lyricsReference", record.lyricsReference).put("lyrics", record.lyrics?.let(::writeLyrics))
                    .put("completedBytes", record.completedBytes).put("previousBytes", record.previousBytes)
                    .put("previousSong", record.previousSong?.let(::writeSong))
                    .put("previousLyrics", record.previousLyrics?.let(::writeLyrics))
                    .put("intentId", record.intentId)
            }))
        file.writeAtomically(json.toString().toByteArray(Charsets.UTF_8))
    }
}

private val INTENT_ID = Regex("[a-f0-9-]{36}")

internal fun JSONObject.text(key: String): String? = (opt(key) as? String)?.takeUnless { it.isBlank() }
internal fun JSONObject.rows(key: String): List<JSONObject> = optJSONArray(key)?.let { rows ->
    List(rows.length()) { i -> rows.getJSONObject(i) }
}.orEmpty()

internal fun writeSong(song: Song): JSONObject = JSONObject()
    .put("id", song.id).put("title", song.title).put("artist", song.artist).put("album", song.album)
    .put("duration", song.durationSeconds).put("cover", song.coverUrl?.takeIf { it.startsWith("https://") })
    .put("language", song.language).put("mediaType", song.mediaType).put("recordingVersion", song.recordingVersion)
    .put("capabilities", JSONObject()
        .put("stream", song.capabilities.stream)
        .put("seek", song.capabilities.seek)
        .put("cacheable", song.capabilities.cacheable)
        .put("offline", song.capabilities.offline))
    .put("availability", JSONObject()
        .put("status", song.availability.status.wire)
        .put("reason", song.availability.reason))
    .put("size", song.audioSizeBytes).put("sha", song.audioSha256)
    .put("gain", song.trackGainDb).put("peak", song.trackPeak)
    .put("trackNumber", song.trackNumber).put("discNumber", song.discNumber)
    .putSongRelations(song.id, SongRelations(song.source, song.artists, song.artistId, song.albumId))

internal fun readSong(row: JSONObject): Song {
    val id = row.getString("id")
    val relations = row.readSongRelations(id)
    val cap = row.optJSONObject("capabilities")
    val capabilities = if (cap != null) {
        TrackCapabilities(
            stream = cap.optBoolean("stream", true),
            seek = cap.optBoolean("seek", true),
            cacheable = cap.optBoolean("cacheable", true),
            offline = cap.optBoolean("offline", true),
        )
    } else TrackCapabilities()
    val avail = row.optJSONObject("availability")
    val availability = if (avail != null) {
        TrackAvailability(AvailabilityStatus.fromWire(avail.text("status")), avail.text("reason"))
    } else TrackAvailability()
    return Song(
        id = id, title = row.getString("title"), artist = row.getString("artist"), album = row.getString("album"),
        durationSeconds = row.optDouble("duration", 0.0), audioUrl = "", coverUrl = row.text("cover"),
        language = row.text("language"), source = relations.source, artists = relations.artists,
        artistId = relations.artistId, albumId = relations.albumId,
        mediaType = row.text("mediaType") ?: "audio",
        recordingVersion = row.text("recordingVersion"),
        capabilities = capabilities,
        availability = availability,
        audioSizeBytes = (row.opt("size") as? Number)?.toLong(), audioSha256 = row.text("sha"),
        trackGainDb = (row.opt("gain") as? Number)?.toDouble(), trackPeak = (row.opt("peak") as? Number)?.toDouble(),
        trackNumber = (row.opt("trackNumber") as? Number)?.toInt(),
        discNumber = (row.opt("discNumber") as? Number)?.toInt(),
    )
}

private fun writePlaylist(detail: PlaylistDetail, address: InstanceAddress?): JSONObject {
    return writePlaylistSummary(detail.playlist.forOfflineBrowsing(address).copy(songCount = detail.entries.size))
        .put("entries", JSONArray(detail.entries.map { entry ->
            JSONObject().put("song", writeSong(entry.song.forOfflineBrowsing(address))).put("order", entry.sortOrder).put("addedAt", entry.addedAt)
        }))
}

private fun readPlaylist(row: JSONObject, address: InstanceAddress?): PlaylistDetail {
    val entries = row.rows("entries").map { entry ->
        PlaylistSong(readSong(entry.getJSONObject("song")).forOfflineBrowsing(address), entry.getInt("order"), entry.getLong("addedAt"))
    }
    return PlaylistDetail(readPlaylistSummary(row).forOfflineBrowsing(address), entries)
}

internal fun writePlaylistSummary(playlist: PlaylistSummary): JSONObject = JSONObject()
    .put("id", playlist.id).put("name", playlist.name).put("kind", playlist.kind)
    .put("description", playlist.description).put("revision", playlist.revision).put("songCount", playlist.songCount)
    .put("createdAt", playlist.createdAt).put("updatedAt", playlist.updatedAt)
    .put("cover", playlist.customCoverUrl).put("coverRevision", playlist.coverRevision)
    .put("previewCovers", JSONArray(playlist.previewCovers))

internal fun readPlaylistSummary(row: JSONObject): PlaylistSummary {
    val covers = row.optJSONArray("previewCovers")
    return PlaylistSummary(
        id = row.getString("id"), name = row.getString("name"), kind = row.getString("kind"),
        description = row.optString("description"), songCount = row.optInt("songCount", 0), revision = row.optLong("revision"),
        previewCovers = covers?.let { (0 until it.length()).map(it::getString) }.orEmpty(),
        customCoverUrl = row.text("cover"), coverRevision = row.optLong("coverRevision"),
        createdAt = row.optLong("createdAt"), updatedAt = row.optLong("updatedAt"),
    )
}

private fun writeLyrics(document: LyricDocument): JSONObject = JSONObject()
    .put("instrumental", document.instrumental).put("syncMode", document.syncMode)
    .put("translationState", document.translationState.name).put("translationLanguage", document.translationLanguage)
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
