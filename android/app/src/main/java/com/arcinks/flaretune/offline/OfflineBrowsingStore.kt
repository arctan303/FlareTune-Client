package com.arcinks.flaretune.offline

import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.data.AccountSyncState
import com.arcinks.flaretune.data.readArtistPhotoAttribution
import com.arcinks.flaretune.data.toJson
import com.arcinks.flaretune.data.writeAtomically
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.LibraryItem
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlayStats
import com.arcinks.flaretune.model.PlayStatsWindow
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.RankedSong
import com.arcinks.flaretune.model.ShelfItem
import com.arcinks.flaretune.model.SpotlightArtist
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

/** A browse-cache error must not make the independent download index unreadable. */
internal class OfflineBrowsingStore(directory: File, private val address: InstanceAddress) {
    private val file = directory.resolve("browsing.json")

    fun read(): OfflineBrowsingSnapshot {
        val json = try { JSONObject(file.readText()) }
        catch (_: FileNotFoundException) { return OfflineBrowsingSnapshot() }
        if (json.getInt("version") != 1) throw IOException("Unsupported offline browsing snapshot")
        return OfflineBrowsingSnapshot(
            playlists = json.optJSONArray("playlists")?.objects()?.map { readPlaylistSummary(it) },
            playlistShelf = json.optJSONObject("playlistShelf")?.let(::readShelf),
            personalLibrary = json.optJSONObject("personalLibrary")?.let(::readLibrary),
            personalLibraryUnsupported = json.optBoolean("personalLibraryUnsupported"),
            deletedPlaylistIds = json.optJSONArray("deletedPlaylistIds")?.let { ids ->
                (0 until ids.length()).map(ids::getString).toSet()
            }.orEmpty(),
            homeLibrarySongs = json.rows("homeLibrarySongs").map(::readSong),
            continueListeningSongs = json.rows("continueListeningSongs").map(::readSong),
            continueListeningUpdatedAtMs = json.optLong("continueListeningUpdatedAtMs").takeIf { it > 0 },
            discoverySongs = json.rows("discoverySongs").map(::readSong),
            spotlightArtist = json.optJSONObject("spotlightArtist")?.let(::readSpotlight),
            homePlayStats = json.optJSONObject("homePlayStats")?.let(::readStats),
            languageCounts = json.optJSONObject("languageCounts").decodeValues { key -> getInt(key) },
            songsByLanguage = json.optJSONObject("songsByLanguage").decodeValues { key -> rows(key).map(::readSong) },
            albumsByLanguage = json.optJSONObject("albumsByLanguage").decodeValues { key -> rows(key).map(::readAlbum) },
            artistsByLanguage = json.optJSONObject("artistsByLanguage").decodeValues { key -> rows(key).map(::readArtist) },
            albumDetails = json.optJSONObject("albumDetails").decodeValues { key -> readAlbumDetail(getJSONObject(key)) },
            artistDetails = json.optJSONObject("artistDetails").decodeValues { key -> readArtistDetail(getJSONObject(key)) },
            searchSongs = json.rows("searchSongs").map(::readSong),
            searchAlbums = json.rows("searchAlbums").map(::readAlbum),
            searchArtists = json.rows("searchArtists").map(::readArtist),
            observedSync = json.optJSONObject("observedSync")?.let {
                val catalog = it.optLong("catalogRevision", -1)
                val library = it.optLong("libraryRevision", -1)
                if (catalog >= 0 && library >= 0) AccountSyncState(catalog, library) else null
            },
            syncCheckedAtMs = json.optLong("syncCheckedAtMs").takeIf { it > 0 },
            catalogSlices = json.optJSONObject("catalogSlices").decodeValues {
                val slice = getJSONObject(it)
                CatalogSlice(slice.optLong("revision", -1).takeIf { value -> value >= 0 },
                    slice.optString("nextCursor").takeIf(String::isNotBlank), slice.optInt("nextOffset"))
            },
            appliedLibraryRevision = json.optLong("appliedLibraryRevision", -1).takeIf { it >= 0 },
            artistLinks = json.optJSONObject("artistLinks").decodeValues { key -> getString(key) },
            artistLinksRevision = json.optLong("artistLinksRevision", -1).takeIf { it >= 0 },
        ).forStorage(address)
    }

    /** The repository supplies its sanitized snapshot for the bound instance. */
    fun write(saved: OfflineBrowsingSnapshot) {
        val json = JSONObject().put("version", 1)
            .put("playlists", saved.playlists?.let { rows(it, ::writePlaylistSummary) })
            .put("playlistShelf", saved.playlistShelf?.let(::writeShelf))
            .put("personalLibrary", saved.personalLibrary?.let(::writeLibrary))
            .put("personalLibraryUnsupported", saved.personalLibraryUnsupported)
            .put("deletedPlaylistIds", JSONArray(saved.deletedPlaylistIds.toList()))
            .put("homeLibrarySongs", rows(saved.homeLibrarySongs, ::writeSong))
            .put("continueListeningSongs", rows(saved.continueListeningSongs, ::writeSong))
            .put("continueListeningUpdatedAtMs", saved.continueListeningUpdatedAtMs)
            .put("discoverySongs", rows(saved.discoverySongs, ::writeSong))
            .put("spotlightArtist", saved.spotlightArtist?.let(::writeSpotlight))
            .put("homePlayStats", saved.homePlayStats?.let(::writeStats))
            .put("languageCounts", JSONObject(saved.languageCounts))
            .put("songsByLanguage", saved.songsByLanguage.encodeValues { rows(it, ::writeSong) })
            .put("albumsByLanguage", saved.albumsByLanguage.encodeValues { rows(it, ::writeAlbum) })
            .put("artistsByLanguage", saved.artistsByLanguage.encodeValues { rows(it, ::writeArtist) })
            .put("albumDetails", saved.albumDetails.encodeValues(::writeAlbumDetail))
            .put("artistDetails", saved.artistDetails.encodeValues(::writeArtistDetail))
            .put("searchSongs", rows(saved.searchSongs, ::writeSong))
            .put("searchAlbums", rows(saved.searchAlbums, ::writeAlbum))
            .put("searchArtists", rows(saved.searchArtists, ::writeArtist))
            .put("observedSync", saved.observedSync?.let {
                JSONObject().put("catalogRevision", it.catalogRevision).put("libraryRevision", it.libraryRevision)
            })
            .put("syncCheckedAtMs", saved.syncCheckedAtMs)
            .put("catalogSlices", saved.catalogSlices.encodeValues {
                JSONObject().put("revision", it.revision).put("nextCursor", it.nextCursor).put("nextOffset", it.nextOffset)
            })
            .put("appliedLibraryRevision", saved.appliedLibraryRevision)
            .put("artistLinks", JSONObject(saved.artistLinks))
            .put("artistLinksRevision", saved.artistLinksRevision)
        file.writeAtomically(json.toString().toByteArray(Charsets.UTF_8))
    }
}

private fun writeShelf(shelf: PlaylistShelf) = JSONObject().put("revision", shelf.revision).put("updatedAt", shelf.updatedAt)
    .put("items", rows(shelf.items) { item -> JSONObject().put("id", item.id).put("kind", item.kind) })

private fun readShelf(row: JSONObject) = PlaylistShelf(row.getLong("revision"), row.optLong("updatedAt"),
    row.rows("items").map { ShelfItem(it.getString("id"), it.getString("kind")) })

private fun writeLibrary(library: PersonalLibrary) = JSONObject().put("revision", library.revision)
    .put("items", rows(library.items) { item ->
        JSONObject().put("kind", item.ref.kind.wire).put("source", item.ref.source).put("id", item.ref.id)
            .put("title", item.title).put("subtitle", item.subtitle).put("addedAt", item.addedAt)
            .put("cover", item.coverUrl)
    })

private fun readLibrary(row: JSONObject) = PersonalLibrary(row.getLong("revision"), row.rows("items").map { item ->
    val kindWire = item.getString("kind")
    val kind = LibraryItemKind.entries.first { it.wire == kindWire || it.name == kindWire }
    val ref = LibraryItemRef(kind, item.getString("id"), item.text("source"))
    LibraryItem(ref, item.text("title"), item.text("subtitle"), item.text("cover"), item.number("addedAt")?.toLong())
})

private fun writeAlbum(album: Album) = JSONObject().put("id", album.id).put("title", album.title).put("artist", album.artist)
    .put("cover", album.coverUrl).put("trackCount", album.trackCount).put("knownTrackCount", album.knownTrackCount)
    .put("source", album.source).put("artistId", album.artistId)

private fun readAlbum(row: JSONObject) = Album(row.getString("id"), row.getString("title"), row.getString("artist"),
    row.text("cover"), row.getInt("trackCount"), row.number("knownTrackCount")?.toInt(), row.text("source"), row.text("artistId"))

private fun writeArtist(artist: Artist) = JSONObject().put("name", artist.name).put("id", artist.id)
    .put("songCount", artist.songCount).put("albumCount", artist.albumCount)
    .put("knownSongCount", artist.knownSongCount).put("knownAlbumCount", artist.knownAlbumCount)
    .put("photo", artist.photoUrl).put("cover", artist.coverUrl).put("source", artist.source).put("thumbnail", artist.thumbnailUrl)
    .put("photoAttribution", artist.photoAttribution?.toJson())
    .put("canonicalArtistId", artist.canonicalArtistId)

private fun readArtist(row: JSONObject) = Artist(row.getString("name"), row.getInt("songCount"), row.getInt("albumCount"),
    row.text("photo"), row.text("cover"), row.text("id"),
    row.number("knownSongCount")?.toInt(), row.number("knownAlbumCount")?.toInt(), row.text("source"),
    photoAttribution = row.text("cover")?.let { row.optJSONObject("photoAttribution")?.readArtistPhotoAttribution() },
    thumbnailUrl = row.text("thumbnail"), canonicalArtistId = row.text("canonicalArtistId"))

private fun writeAlbumDetail(detail: AlbumDetail) = JSONObject().put("album", writeAlbum(detail.album))
    .put("songs", rows(detail.songs, ::writeSong))

private fun readAlbumDetail(row: JSONObject) = AlbumDetail(readAlbum(row.getJSONObject("album")), row.rows("songs").map(::readSong))

private fun writeArtistDetail(detail: ArtistDetail) = JSONObject().put("artist", writeArtist(detail.artist))
    .put("songs", rows(detail.songs, ::writeSong)).put("albums", rows(detail.albums, ::writeAlbum))
    .put("nextOffset", detail.nextOffset).put("hasMore", detail.hasMore).put("capped", detail.capped)
    .put("artistAliases", rows(detail.artistAliases, ::writeArtist))

private fun readArtistDetail(row: JSONObject) = ArtistDetail(readArtist(row.getJSONObject("artist")),
    row.rows("songs").map(::readSong), row.getInt("nextOffset"), row.getBoolean("hasMore"), row.optBoolean("capped"),
    row.rows("albums").map(::readAlbum), artistAliases = row.rows("artistAliases").map(::readArtist))

private fun writeSpotlight(artist: SpotlightArtist) = JSONObject().put("artist", artist.artist).put("songCount", artist.songCount)
    .put("songs", rows(artist.songs, ::writeSong))
    .put("photo", artist.photoUrl).put("cover", artist.coverUrl)

private fun readSpotlight(row: JSONObject) = SpotlightArtist(row.getString("artist"), row.getInt("songCount"),
    row.rows("songs").map(::readSong), row.text("photo"), row.text("cover"))

private fun writeStats(stats: PlayStats) = JSONObject().put("summaryOnly", stats.summaryOnly)
    .put("totalPlays", stats.totalPlays).put("totalUniqueSongs", stats.totalUniqueSongs)
    .put("playCounts", stats.playCounts?.let { JSONObject(it) })
    .put("window", stats.window?.let { JSONObject().put("days", it.days).put("from", it.fromMs).put("to", it.toMs) })
    .put("songs", rows(stats.songs) { row ->
        JSONObject().put("song", writeSong(row.song)).put("playCount", row.playCount).put("lastPlayedAt", row.lastPlayedAt)
    })

private fun readStats(row: JSONObject) = PlayStats(
    songs = row.rows("songs").map { RankedSong(readSong(it.getJSONObject("song")), it.getLong("playCount"), it.getLong("lastPlayedAt")) },
    playCounts = row.optJSONObject("playCounts")?.let { counts -> counts.keys().asSequence().associateWith(counts::getLong) },
    totalPlays = row.number("totalPlays")?.toLong(), totalUniqueSongs = row.number("totalUniqueSongs")?.toInt(),
    summaryOnly = row.optBoolean("summaryOnly"),
    window = row.optJSONObject("window")?.let { PlayStatsWindow(it.getInt("days"), it.getLong("from"), it.getLong("to")) },
)

private fun JSONObject.number(key: String) = opt(key) as? Number

private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

private fun <T> rows(values: List<T>, encode: (T) -> JSONObject) = JSONArray(values.map(encode))

private fun <T> Map<String, T>.encodeValues(encode: (T) -> Any) = JSONObject().apply {
    for ((key, value) in this@encodeValues) put(key, encode(value))
}

private fun <T> JSONObject?.decodeValues(decode: JSONObject.(String) -> T): Map<String, T> =
    this?.let { json -> json.keys().asSequence().associateWith { key -> decode(json, key) } }.orEmpty()
