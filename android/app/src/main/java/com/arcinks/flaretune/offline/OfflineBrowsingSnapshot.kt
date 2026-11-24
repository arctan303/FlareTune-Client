package com.arcinks.flaretune.offline

import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.AlbumDetail
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistDetail
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemSource
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlayStats
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SpotlightArtist
import com.arcinks.flaretune.model.libraryRef
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.Locale

/** The already read catalog for one bound account. Media availability comes from the media repository. */
internal data class OfflineBrowsingSnapshot(
    val playlists: List<PlaylistSummary>? = null,
    val playlistShelf: PlaylistShelf? = null,
    val personalLibrary: PersonalLibrary? = null,
    val personalLibraryUnsupported: Boolean = false,
    val playlistDetails: List<PlaylistDetail> = emptyList(),
    val deletedPlaylistIds: Set<String> = emptySet(),
    val homeLibrarySongs: List<Song> = emptyList(),
    val continueListeningSongs: List<Song> = emptyList(),
    val discoverySongs: List<Song> = emptyList(),
    val spotlightArtist: SpotlightArtist? = null,
    val homePlayStats: PlayStats? = null,
    val languageCounts: Map<String, Int> = emptyMap(),
    val songsByLanguage: Map<String, List<Song>> = emptyMap(),
    val albumsByLanguage: Map<String, List<Album>> = emptyMap(),
    val artistsByLanguage: Map<String, List<Artist>> = emptyMap(),
    val albumDetails: Map<String, AlbumDetail> = emptyMap(),
    val artistDetails: Map<String, ArtistDetail> = emptyMap(),
    val searchSongs: List<Song> = emptyList(),
    val searchAlbums: List<Album> = emptyList(),
    val searchArtists: List<Artist> = emptyList(),
) {
    fun search(query: String, localSongs: List<Song> = emptyList()): OfflineBrowsingSearch {
        val terms = query.trim().lowercase(Locale.ROOT).split(WHITESPACE).filter(String::isNotEmpty)
        if (terms.isEmpty()) return OfflineBrowsingSearch()
        fun matches(vararg values: String): Boolean {
            val text = values.joinToString(" ").lowercase(Locale.ROOT)
            return terms.all { it in text }
        }

        val savedItems = personalLibrary?.items.orEmpty()
        val savedAlbums = savedItems.mapNotNull { item ->
            if (item.ref.kind != LibraryItemKind.ALBUM) return@mapNotNull null
            item.title?.let { Album(item.ref.id, it, item.subtitle.orEmpty(), item.coverUrl, knownTrackCount = null) }
        }
        val savedArtists = savedItems.mapNotNull { item ->
            if (item.ref.kind != LibraryItemKind.ARTIST) return@mapNotNull null
            val local = item.ref.source == LibraryItemSource.LOCAL
            val name = item.title ?: if (local) item.ref.id else return@mapNotNull null
            Artist(name, coverUrl = item.coverUrl, id = item.ref.id.takeUnless { local }, knownSongCount = null, knownAlbumCount = null)
        }
        val songCatalog = sequenceOf(
            playlistDetails.asSequence().flatMap { it.entries.asSequence().map { entry -> entry.song } },
            searchSongs.asSequence(),
            albumDetails.values.asSequence().flatMap { it.songs.asSequence() },
            artistDetails.values.asSequence().flatMap { it.songs.asSequence() },
            (homeLibrarySongs + continueListeningSongs + discoverySongs + spotlightArtist?.songs.orEmpty()).asSequence(),
            homePlayStats?.songs.orEmpty().asSequence().map { it.song },
            songsByLanguage.values.asSequence().flatMap { it.asSequence() },
            localSongs.asSequence(),
        ).flatten()
        val albumCatalog = albumDetails.values.asSequence().map { it.album } + searchAlbums.asSequence() +
            artistDetails.values.asSequence().flatMap { it.albums.asSequence() } +
            albumsByLanguage.values.asSequence().flatMap { it.asSequence() } + savedAlbums.asSequence()
        val artistCatalog = artistDetails.values.asSequence().map { it.artist } + searchArtists.asSequence() +
            artistsByLanguage.values.asSequence().flatMap { it.asSequence() } + savedArtists.asSequence()
        return OfflineBrowsingSearch(
            songs = songCatalog.distinctBy(Song::id).filter { song ->
                matches(song.title, song.artist, song.album, song.artists.joinToString(" ") { it.name })
            }.toList(),
            playlists = (playlists ?: playlistDetails.map { it.playlist }).filter { matches(it.name, it.description) },
            albums = albumCatalog.distinctBy(Album::id).filter { matches(it.title, it.artist) }.toList(),
            artists = artistCatalog.distinctBy { it.libraryRef().key }.filter { matches(it.name) }.toList(),
        )
    }

    fun forStorage(address: InstanceAddress, previous: OfflineBrowsingSnapshot = OfflineBrowsingSnapshot()): OfflineBrowsingSnapshot = copy(
        playlists = if (playlists === previous.playlists) playlists else playlists?.map { it.forOfflineBrowsing(address) },
        personalLibrary = if (personalLibrary === previous.personalLibrary) personalLibrary else personalLibrary?.let { library ->
            library.copy(items = library.items.map { it.copy(coverUrl = offlineBrowseImage(it.coverUrl, address)) })
        },
        playlistDetails = emptyList(),
        homeLibrarySongs = if (homeLibrarySongs === previous.homeLibrarySongs) homeLibrarySongs else homeLibrarySongs.metadata(address),
        continueListeningSongs = if (continueListeningSongs === previous.continueListeningSongs) continueListeningSongs else continueListeningSongs.metadata(address),
        discoverySongs = if (discoverySongs === previous.discoverySongs) discoverySongs else discoverySongs.metadata(address),
        spotlightArtist = if (spotlightArtist === previous.spotlightArtist) spotlightArtist else spotlightArtist?.let {
            it.copy(songs = it.songs.metadata(address), photoUrl = offlineBrowseImage(it.photoUrl, address), coverUrl = offlineBrowseImage(it.coverUrl, address))
        },
        homePlayStats = if (homePlayStats === previous.homePlayStats) homePlayStats else homePlayStats?.let {
            it.copy(songs = it.songs.map { row -> row.copy(song = row.song.forOfflineBrowsing(address)) })
        },
        songsByLanguage = songsByLanguage.mapChanged(previous.songsByLanguage) { it.metadata(address) },
        albumsByLanguage = albumsByLanguage.mapChanged(previous.albumsByLanguage) { rows -> rows.map { it.forOfflineBrowsing(address) } },
        artistsByLanguage = artistsByLanguage.mapChanged(previous.artistsByLanguage) { rows -> rows.map { it.forOfflineBrowsing(address) } },
        albumDetails = albumDetails.mapChanged(previous.albumDetails) { detail ->
            detail.copy(album = detail.album.forOfflineBrowsing(address), songs = detail.songs.metadata(address))
        },
        artistDetails = artistDetails.mapChanged(previous.artistDetails) { detail ->
            detail.copy(artist = detail.artist.forOfflineBrowsing(address), songs = detail.songs.metadata(address),
                albums = detail.albums.map { it.forOfflineBrowsing(address) })
        },
        searchSongs = if (searchSongs === previous.searchSongs) searchSongs else searchSongs.take(MAX_SEARCH_ROWS).metadata(address),
        searchAlbums = if (searchAlbums === previous.searchAlbums) searchAlbums else searchAlbums.take(MAX_SEARCH_ROWS).map { it.forOfflineBrowsing(address) },
        searchArtists = if (searchArtists === previous.searchArtists) searchArtists else searchArtists.take(MAX_SEARCH_ROWS).map { it.forOfflineBrowsing(address) },
    )

    fun withoutDeletedPlaylists(ids: Set<String>): OfflineBrowsingSnapshot {
        if (ids.isEmpty()) return this
        return copy(
            deletedPlaylistIds = ids,
            playlists = playlists?.filterNot { it.id in ids },
            playlistShelf = playlistShelf?.let { shelf -> shelf.copy(items = shelf.items.filterNot { it.id in ids }) },
            personalLibrary = personalLibrary?.let { library ->
                library.copy(items = library.items.filterNot { it.ref.kind == LibraryItemKind.PLAYLIST && it.ref.id in ids })
            },
            playlistDetails = playlistDetails.filterNot { it.playlist.id in ids },
        )
    }
}

internal data class OfflineBrowsingSearch(
    val songs: List<Song> = emptyList(),
    val playlists: List<PlaylistSummary> = emptyList(),
    val albums: List<Album> = emptyList(),
    val artists: List<Artist> = emptyList(),
)

private const val MAX_SEARCH_ROWS = 2_000
private val WHITESPACE = Regex("\\s+")
private val IMAGE_REVISIONS = setOf("v", "rev", "revision")
private val YOUTUBE_IMAGE_HOSTS = setOf("lh3.googleusercontent.com", "i.ytimg.com", "yt3.ggpht.com", "yt3.googleusercontent.com")

private fun <T> Map<String, T>.mapChanged(previous: Map<String, T>, normalize: (T) -> T): Map<String, T> =
    if (this === previous) this else mapValues { (key, value) -> if (value === previous[key]) value else normalize(value) }

private fun List<Song>.metadata(address: InstanceAddress) = map { it.forOfflineBrowsing(address) }

internal fun Song.forOfflineBrowsing(address: InstanceAddress? = null) = copy(audioUrl = "", coverUrl = offlineBrowseImage(coverUrl, address))

internal fun PlaylistSummary.forOfflineBrowsing(address: InstanceAddress? = null) = copy(
    previewCovers = previewCovers.mapNotNull { offlineBrowseImage(it, address) }, customCoverUrl = offlineBrowseImage(customCoverUrl, address),
)

private fun Album.forOfflineBrowsing(address: InstanceAddress) = copy(coverUrl = offlineBrowseImage(coverUrl, address))

private fun Artist.forOfflineBrowsing(address: InstanceAddress) =
    copy(photoUrl = offlineBrowseImage(photoUrl, address), coverUrl = offlineBrowseImage(coverUrl, address))

/** Accept stable art and the bound instance's canonical YouTube image proxy. */
internal fun offlineBrowseImage(raw: String?, address: InstanceAddress?): String? {
    val url = raw?.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.fragment != null) return null
    if (url.encodedPath.startsWith("/media/youtube/audio/")) return null
    if (url.encodedPath == "/media/youtube/image") {
        if (address?.sameOrigin(url) != true || url.queryParameterNames.any { it !in setOf("url", "size") }) return null
        val size = url.queryParameterValues("size")
        if (size.isNotEmpty() && size != listOf("1200")) return null
        val target = url.queryParameterValues("url").singleOrNull()?.toHttpUrlOrNull() ?: return null
        return raw.takeIf {
            target.isHttps && target.host in YOUTUBE_IMAGE_HOSTS && target.port == 443 &&
                target.username.isEmpty() && target.password.isEmpty() && target.query == null && target.fragment == null
        }
    }
    return raw.takeIf { url.queryParameterNames.all { name ->
        name in IMAGE_REVISIONS && url.queryParameterValues(name).all { it?.toLongOrNull() != null }
    } }
}
