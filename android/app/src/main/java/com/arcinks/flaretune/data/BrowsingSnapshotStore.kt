package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.LibraryItem
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.relations
import org.json.JSONArray
import org.json.JSONObject

/**
 * Bounded, display-only browsing snapshot for offline cold start and account switching.
 * Never persists cookies, CSRF tokens, passwords, offline device proofs, or signed media URLs.
 */
data class BrowsingSnapshot(
    val version: Int = CURRENT_VERSION,
    val updatedAtMs: Long = 0L,
    val homeLibrarySongs: List<Song> = emptyList(),
    val discoverySongs: List<Song> = emptyList(),
    val continueListeningSongs: List<Song> = emptyList(),
    val continueListeningPlaylists: List<PlaylistSummary> = emptyList(),
    val continueListeningArtists: List<Artist> = emptyList(),
    val playlists: List<PlaylistSummary> = emptyList(),
    val personalLibrary: PersonalLibrary? = null,
    val favoriteSongIds: Set<String> = emptySet(),
    val playlistDetails: List<PlaylistDetail> = emptyList(),
) {
    val isEmpty: Boolean
        get() = homeLibrarySongs.isEmpty() &&
            discoverySongs.isEmpty() &&
            continueListeningSongs.isEmpty() &&
            continueListeningPlaylists.isEmpty() &&
            continueListeningArtists.isEmpty() &&
            playlists.isEmpty() &&
            personalLibrary == null &&
            favoriteSongIds.isEmpty() &&
            playlistDetails.isEmpty()

    companion object {
        const val CURRENT_VERSION = 1
    }
}

class BrowsingSnapshotStore(private val storage: HistoryStorage) {
    @Synchronized
    fun load(identity: HistoryIdentity): BrowsingSnapshot? {
        val normalized = runCatching { identity.normalized() }.getOrNull() ?: return null
        val key = listeningStorageKey(STORAGE_PREFIX, normalized)
        val raw = runCatching { storage.read(key) }.getOrNull() ?: return null
        return try {
            decode(raw, normalized.origin)
        } catch (_: Exception) {
            // Corrupt snapshot: discard only this account's snapshot, never affecting other accounts.
            runCatching { storage.remove(key) }
            null
        }
    }

    @Synchronized
    fun save(
        identity: HistoryIdentity,
        snapshot: BrowsingSnapshot,
        shouldCommit: () -> Boolean = { true },
    ) {
        if (!shouldCommit()) return
        val normalized = runCatching { identity.normalized() }.getOrNull() ?: return
        val key = listeningStorageKey(STORAGE_PREFIX, normalized)
        val bounded = boundSnapshot(snapshot, normalized.origin)
        if (bounded.isEmpty) return
        var candidate = bounded
        while (true) {
            val encoded = encode(candidate, normalized.origin).toString()
            if (encoded.toByteArray(Charsets.UTF_8).size <= MAX_BYTES) {
                if (!shouldCommit()) return
                runCatching { storage.write(key, encoded) }
                return
            }
            if (candidate.playlistDetails.isNotEmpty()) {
                candidate = candidate.copy(playlistDetails = candidate.playlistDetails.dropLast(1))
            } else if (candidate.homeLibrarySongs.size > 10 || candidate.playlists.size > 20) {
                candidate = candidate.copy(
                    homeLibrarySongs = candidate.homeLibrarySongs.take(10),
                    discoverySongs = candidate.discoverySongs.take(10),
                    continueListeningSongs = candidate.continueListeningSongs.take(10),
                    playlists = candidate.playlists.take(20),
                )
            } else {
                return
            }
        }
    }

    @Synchronized
    fun clear(identity: HistoryIdentity) {
        val normalized = runCatching { identity.normalized() }.getOrNull() ?: return
        val key = listeningStorageKey(STORAGE_PREFIX, normalized)
        runCatching { storage.remove(key) }
    }

    private fun boundSnapshot(snapshot: BrowsingSnapshot, origin: String): BrowsingSnapshot {
        fun cleanSong(song: Song): Song = song.copy(
            audioUrl = "",
            coverUrl = sanitizeSnapshotMediaUrl(song.coverUrl, origin),
        )
        fun cleanPlaylist(playlist: PlaylistSummary): PlaylistSummary = playlist.copy(
            previewCovers = playlist.previewCovers.mapNotNull { sanitizeSnapshotMediaUrl(it, origin) }.take(4),
            customCoverUrl = sanitizeSnapshotMediaUrl(playlist.customCoverUrl, origin),
        )
        fun cleanArtist(artist: Artist): Artist = artist.copy(
            coverUrl = sanitizeSnapshotMediaUrl(artist.coverUrl, origin),
            thumbnailUrl = sanitizeSnapshotMediaUrl(artist.thumbnailUrl, origin),
            photo = null,
            photoAttribution = null,
        )
        val favoriteDetail = snapshot.playlistDetails.firstOrNull { it.playlist.kind == "favorite" }
        val otherDetails = snapshot.playlistDetails.filterNot { it.playlist.kind == "favorite" }.take(MAX_RECENT_PLAYLISTS)
        val combinedDetails = (listOfNotNull(favoriteDetail) + otherDetails).map { detail ->
            PlaylistDetail(
                playlist = cleanPlaylist(detail.playlist),
                entries = detail.entries.take(MAX_PLAYLIST_DETAIL_ENTRIES).map { entry ->
                    PlaylistSong(
                        song = cleanSong(entry.song),
                        sortOrder = entry.sortOrder,
                        addedAt = entry.addedAt,
                    )
                },
            )
        }
        val cleanPersonal = snapshot.personalLibrary?.let { lib ->
            PersonalLibrary(
                revision = lib.revision,
                items = lib.items.take(MAX_PERSONAL_LIBRARY_ITEMS).map { item ->
                    item.copy(coverUrl = sanitizeSnapshotMediaUrl(item.coverUrl, origin))
                },
            )
        }
        return BrowsingSnapshot(
            version = BrowsingSnapshot.CURRENT_VERSION,
            updatedAtMs = snapshot.updatedAtMs.coerceAtLeast(0L),
            homeLibrarySongs = snapshot.homeLibrarySongs.take(MAX_HOME_SONGS).map(::cleanSong),
            discoverySongs = snapshot.discoverySongs.take(MAX_DISCOVERY_SONGS).map(::cleanSong),
            continueListeningSongs = snapshot.continueListeningSongs.take(MAX_CONTINUE_SONGS).map(::cleanSong),
            continueListeningPlaylists = snapshot.continueListeningPlaylists.take(MAX_CONTINUE_COLLECTIONS).map(::cleanPlaylist),
            continueListeningArtists = snapshot.continueListeningArtists.take(MAX_CONTINUE_COLLECTIONS).map(::cleanArtist),
            playlists = snapshot.playlists.take(MAX_PLAYLISTS).map(::cleanPlaylist),
            personalLibrary = cleanPersonal,
            favoriteSongIds = snapshot.favoriteSongIds.take(MAX_FAVORITE_IDS).toSet(),
            playlistDetails = combinedDetails,
        )
    }

    private fun encode(snapshot: BrowsingSnapshot, origin: String): JSONObject = JSONObject()
        .put("version", BrowsingSnapshot.CURRENT_VERSION)
        .put("updatedAtMs", snapshot.updatedAtMs)
        .put("homeLibrarySongs", JSONArray(snapshot.homeLibrarySongs.map { encodeSong(it, origin) }))
        .put("discoverySongs", JSONArray(snapshot.discoverySongs.map { encodeSong(it, origin) }))
        .put("continueListeningSongs", JSONArray(snapshot.continueListeningSongs.map { encodeSong(it, origin) }))
        .put("continueListeningPlaylists", JSONArray(snapshot.continueListeningPlaylists.map { encodePlaylist(it, origin) }))
        .put("continueListeningArtists", JSONArray(snapshot.continueListeningArtists.map { encodeArtist(it, origin) }))
        .put("playlists", JSONArray(snapshot.playlists.map { encodePlaylist(it, origin) }))
        .put("personalLibrary", snapshot.personalLibrary?.let { encodePersonalLibrary(it, origin) } ?: JSONObject.NULL)
        .put("favoriteSongIds", JSONArray(snapshot.favoriteSongIds.toList()))
        .put("playlistDetails", JSONArray(snapshot.playlistDetails.map { encodePlaylistDetail(it, origin) }))

    private fun decode(raw: String, origin: String): BrowsingSnapshot {
        if (raw.toByteArray(Charsets.UTF_8).size > MAX_BYTES) error("Snapshot exceeds byte limit")
        val json = JSONObject(raw)
        if (json.optInt("version", -1) != BrowsingSnapshot.CURRENT_VERSION) error("Unsupported version")
        val updatedAtMs = localLong(json, "updatedAtMs")
        val homeSongs = decodeSongList(json.optJSONArray("homeLibrarySongs") ?: error("missing"), origin, MAX_HOME_SONGS)
        val discoverySongs = decodeSongList(json.optJSONArray("discoverySongs") ?: error("missing"), origin, MAX_DISCOVERY_SONGS)
        val continueSongs = decodeSongList(json.optJSONArray("continueListeningSongs") ?: error("missing"), origin, MAX_CONTINUE_SONGS)
        val continuePlaylists = decodePlaylistList(json.optJSONArray("continueListeningPlaylists") ?: error("missing"), origin, MAX_CONTINUE_COLLECTIONS)
        val continueArtists = decodeArtistList(json.optJSONArray("continueListeningArtists") ?: error("missing"), origin, MAX_CONTINUE_COLLECTIONS)
        val playlists = decodePlaylistList(json.optJSONArray("playlists") ?: error("missing"), origin, MAX_PLAYLISTS)
        val personalLibrary = if (json.isNull("personalLibrary")) null else {
            decodePersonalLibrary(json.optJSONObject("personalLibrary") ?: error("bad personalLibrary"), origin)
        }
        val favArray = json.optJSONArray("favoriteSongIds") ?: error("missing favoriteSongIds")
        if (favArray.length() > MAX_FAVORITE_IDS) error("too many favoriteSongIds")
        val favoriteIds = linkedSetOf<String>()
        for (i in 0 until favArray.length()) {
            val id = favArray.opt(i) as? String ?: error("bad favoriteSongId")
            require(id.isNotBlank() && id.length <= 256)
            favoriteIds += id
        }
        val detailsArray = json.optJSONArray("playlistDetails") ?: error("missing playlistDetails")
        if (detailsArray.length() > MAX_RECENT_PLAYLISTS + 1) error("too many playlistDetails")
        val details = (0 until detailsArray.length()).map { i ->
            decodePlaylistDetail(detailsArray.optJSONObject(i) ?: error("bad playlistDetail"), origin)
        }
        return BrowsingSnapshot(
            version = BrowsingSnapshot.CURRENT_VERSION,
            updatedAtMs = updatedAtMs,
            homeLibrarySongs = homeSongs,
            discoverySongs = discoverySongs,
            continueListeningSongs = continueSongs,
            continueListeningPlaylists = continuePlaylists,
            continueListeningArtists = continueArtists,
            playlists = playlists,
            personalLibrary = personalLibrary,
            favoriteSongIds = favoriteIds,
            playlistDetails = details,
        )
    }

    private fun encodeSong(song: Song, origin: String): JSONObject = JSONObject()
        .put("id", song.id)
        .put("title", song.title)
        .put("artist", song.artist)
        .put("album", song.album)
        .put("durationSeconds", song.durationSeconds)
        .put("coverUrl", sanitizeSnapshotMediaUrl(song.coverUrl, origin) ?: JSONObject.NULL)
        .put("language", song.language ?: JSONObject.NULL)
        .putSongRelations(song.id, song.relations)

    private fun decodeSongList(array: JSONArray, origin: String, limit: Int): List<Song> {
        if (array.length() > limit) error("song list exceeds limit")
        return (0 until array.length()).map { i ->
            decodeSong(array.optJSONObject(i) ?: error("bad song"), origin)
        }
    }

    private fun decodeSong(row: JSONObject, origin: String): Song {
        val id = localString(row, "id").also { require(it.isNotBlank() && it.length <= 256) }
        val links = row.readSongRelations(id)
        val cover = if (row.isNull("coverUrl")) null else sanitizeSnapshotMediaUrl(row.optString("coverUrl"), origin)
        return Song(
            id = id,
            title = localString(row, "title"),
            artist = localString(row, "artist"),
            album = localString(row, "album"),
            durationSeconds = localDuration(row),
            audioUrl = "",
            coverUrl = cover,
            language = localLanguage(row),
            source = links.source,
            artists = links.artists,
            artistId = links.artistId,
            albumId = links.albumId,
        )
    }

    private fun encodePlaylist(playlist: PlaylistSummary, origin: String): JSONObject = JSONObject()
        .put("id", playlist.id)
        .put("name", playlist.name)
        .put("kind", playlist.kind)
        .put("description", playlist.description)
        .put("songCount", playlist.songCount)
        .put("revision", playlist.revision)
        .put("previewCovers", JSONArray(playlist.previewCovers.mapNotNull { sanitizeSnapshotMediaUrl(it, origin) }.take(4)))
        .put("customCoverUrl", sanitizeSnapshotMediaUrl(playlist.customCoverUrl, origin) ?: JSONObject.NULL)
        .put("createdAt", playlist.createdAt)
        .put("updatedAt", playlist.updatedAt)
        .put("coverRevision", playlist.coverRevision)

    private fun decodePlaylistList(array: JSONArray, origin: String, limit: Int): List<PlaylistSummary> {
        if (array.length() > limit) error("playlist list exceeds limit")
        return (0 until array.length()).map { i ->
            decodePlaylist(array.optJSONObject(i) ?: error("bad playlist"), origin)
        }
    }

    private fun decodePlaylist(row: JSONObject, origin: String): PlaylistSummary {
        val coversArray = row.optJSONArray("previewCovers") ?: JSONArray()
        val covers = (0 until minOf(coversArray.length(), 4)).mapNotNull { i ->
            (coversArray.opt(i) as? String)?.let { sanitizeSnapshotMediaUrl(it, origin) }
        }
        val customCover = if (row.isNull("customCoverUrl")) null else sanitizeSnapshotMediaUrl(row.optString("customCoverUrl"), origin)
        return PlaylistSummary(
            id = localString(row, "id").also { require(it.isNotBlank() && it.length <= 256) },
            name = localString(row, "name"),
            kind = localString(row, "kind"),
            description = row.optString("description", ""),
            songCount = row.optInt("songCount", 0).coerceAtLeast(0),
            revision = row.optLong("revision", 0L).coerceAtLeast(0L),
            previewCovers = covers,
            customCoverUrl = customCover,
            createdAt = row.optLong("createdAt", 0L).coerceAtLeast(0L),
            updatedAt = row.optLong("updatedAt", 0L).coerceAtLeast(0L),
            coverRevision = row.optLong("coverRevision", 0L).coerceAtLeast(0L),
        )
    }

    private fun encodeArtist(artist: Artist, origin: String): JSONObject = JSONObject()
        .put("name", artist.name)
        .put("id", artist.id ?: JSONObject.NULL)
        .put("source", artist.source ?: JSONObject.NULL)
        .put("songCount", artist.songCount)
        .put("albumCount", artist.albumCount)
        .put("coverUrl", sanitizeSnapshotMediaUrl(artist.coverUrl, origin) ?: JSONObject.NULL)

    private fun decodeArtistList(array: JSONArray, origin: String, limit: Int): List<Artist> {
        if (array.length() > limit) error("artist list exceeds limit")
        return (0 until array.length()).map { i ->
            val row = array.optJSONObject(i) ?: error("bad artist")
            Artist(
                name = localString(row, "name"),
                songCount = row.optInt("songCount", 0).coerceAtLeast(0),
                albumCount = row.optInt("albumCount", 0).coerceAtLeast(0),
                coverUrl = if (row.isNull("coverUrl")) null else sanitizeSnapshotMediaUrl(row.optString("coverUrl"), origin),
                id = if (row.isNull("id")) null else row.optString("id").takeIf { it.isNotBlank() },
                source = if (row.isNull("source")) null else row.optString("source").takeIf { it.isNotBlank() },
            )
        }
    }

    private fun encodePersonalLibrary(library: PersonalLibrary, origin: String): JSONObject = JSONObject()
        .put("revision", library.revision)
        .put("items", JSONArray(library.items.map { item ->
            JSONObject()
                .put("kind", item.ref.kind.wire)
                .put("id", item.ref.id)
                .put("source", item.ref.source ?: JSONObject.NULL)
                .put("title", item.title ?: JSONObject.NULL)
                .put("subtitle", item.subtitle ?: JSONObject.NULL)
                .put("coverUrl", sanitizeSnapshotMediaUrl(item.coverUrl, origin) ?: JSONObject.NULL)
                .put("addedAt", item.addedAt ?: JSONObject.NULL)
        }))

    private fun decodePersonalLibrary(row: JSONObject, origin: String): PersonalLibrary {
        val revision = localLong(row, "revision")
        val itemsArray = row.optJSONArray("items") ?: error("missing items")
        if (itemsArray.length() > MAX_PERSONAL_LIBRARY_ITEMS) error("too many personalLibrary items")
        val items = (0 until itemsArray.length()).map { i ->
            val item = itemsArray.optJSONObject(i) ?: error("bad item")
            val kind = when (localString(item, "kind")) {
                "playlist" -> LibraryItemKind.PLAYLIST
                "album" -> LibraryItemKind.ALBUM
                "artist" -> LibraryItemKind.ARTIST
                else -> error("unknown library item kind")
            }
            val id = localString(item, "id").also { require(it.isNotBlank() && it.length <= 256) }
            val source = if (item.isNull("source")) null else item.optString("source").takeIf { it.isNotBlank() }
            LibraryItem(
                ref = LibraryItemRef(kind, id, source),
                title = if (item.isNull("title")) null else item.optString("title"),
                subtitle = if (item.isNull("subtitle")) null else item.optString("subtitle"),
                coverUrl = if (item.isNull("coverUrl")) null else sanitizeSnapshotMediaUrl(item.optString("coverUrl"), origin),
                addedAt = if (item.isNull("addedAt")) null else item.optLong("addedAt"),
            )
        }
        return PersonalLibrary(revision, items)
    }

    private fun encodePlaylistDetail(detail: PlaylistDetail, origin: String): JSONObject = JSONObject()
        .put("playlist", encodePlaylist(detail.playlist, origin))
        .put("entries", JSONArray(detail.entries.map { entry ->
            JSONObject()
                .put("song", encodeSong(entry.song, origin))
                .put("sortOrder", entry.sortOrder)
                .put("addedAt", entry.addedAt)
        }))

    private fun decodePlaylistDetail(row: JSONObject, origin: String): PlaylistDetail {
        val playlist = decodePlaylist(row.optJSONObject("playlist") ?: error("bad playlist"), origin)
        val entriesArray = row.optJSONArray("entries") ?: error("missing entries")
        if (entriesArray.length() > MAX_PLAYLIST_DETAIL_ENTRIES) error("too many playlist entries")
        val entries = (0 until entriesArray.length()).map { i ->
            val item = entriesArray.optJSONObject(i) ?: error("bad playlist entry")
            PlaylistSong(
                song = decodeSong(item.optJSONObject("song") ?: error("bad entry song"), origin),
                sortOrder = item.optInt("sortOrder", i),
                addedAt = item.optLong("addedAt", 0L),
            )
        }
        return PlaylistDetail(playlist, entries)
    }

    companion object {
        private const val STORAGE_PREFIX = "browsing_snapshot_v1"
        private const val MAX_BYTES = 512 * 1024
        private const val MAX_HOME_SONGS = 40
        private const val MAX_DISCOVERY_SONGS = 20
        private const val MAX_CONTINUE_SONGS = 20
        private const val MAX_CONTINUE_COLLECTIONS = 12
        private const val MAX_PLAYLISTS = 100
        private const val MAX_PERSONAL_LIBRARY_ITEMS = 120
        private const val MAX_FAVORITE_IDS = 500
        private const val MAX_RECENT_PLAYLISTS = 6
        private const val MAX_PLAYLIST_DETAIL_ENTRIES = 100

        /**
         * Only persists non-signed, same-origin /media/ paths without fragments. Fixed artist photo
         * paths keep their non-secret `?v=<revision>` cache-buster; every other query is dropped.
         */
        internal fun sanitizeSnapshotMediaUrl(raw: String?, origin: String): String? {
            val trimmed = raw?.trim()?.takeIf { it.isNotEmpty() && it.length <= 1024 } ?: return null
            if ('#' in trimmed || trimmed.any { it.code < 0x20 || it.code == 0x7f }) return null
            // Fixed artist photo URLs carry only a non-secret revision cache-buster (`?v=N`).
            val queryStart = trimmed.indexOf('?')
            val base = if (queryStart >= 0) trimmed.substring(0, queryStart) else trimmed
            val query = if (queryStart >= 0) trimmed.substring(queryStart) else ""
            if (query.isNotEmpty() && !Regex("\\?v=\\d{1,18}").matches(query)) return null
            val normalizedOrigin = runCatching { InstanceAddress.parse(origin).origin }.getOrNull() ?: return null
            val normalized = when {
                base.startsWith("/media/") -> "$normalizedOrigin$base"
                base.startsWith("$normalizedOrigin/media/") -> base
                else -> null
            } ?: return null
            return normalized + query
        }
    }
}
