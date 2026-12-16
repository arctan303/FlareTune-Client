package com.arcinks.flaretune.model

/** An opaque server-owned entity reference, not a display-name or prefix-parsed identity. */
data class SongArtist(val id: String? = null, val name: String, val source: String? = null)

/** Safe metadata only; suitable for queue/history snapshots without signed URLs. */
data class SongRelations(
    val source: String? = null,
    val artists: List<SongArtist> = emptyList(),
    val artistId: String? = null,
    val albumId: String? = null,
)

val Song.relations: SongRelations get() = SongRelations(source, artists, artistId, albumId)

/** Route using opaque server IDs uniformly across all sources. */
fun Song.relatedArtists(): List<Artist> {
    val identified = artists.mapNotNull { reference ->
        val id = reference.id?.takeIf(::validOpaqueEntityId) ?: return@mapNotNull null
        Artist(reference.name, coverUrl = coverUrl, id = id, knownSongCount = null, knownAlbumCount = null, source = reference.source ?: source)
    }.distinctBy { it.id }
    if (identified.isNotEmpty()) return identified
    val primaryId = artistId?.takeIf(::validOpaqueEntityId)
    if (primaryId != null) {
        val name = artists.firstOrNull()?.name ?: splitSongArtistNames(artist).firstOrNull()
        if (!name.isNullOrBlank()) {
            return listOf(Artist(name, coverUrl = coverUrl, id = primaryId, knownSongCount = null, knownAlbumCount = null, source = source))
        }
    }
    val names = artists.map { it.name }.ifEmpty { splitSongArtistNames(artist) }
    return names.filter { it.isNotBlank() }.distinct().map {
        Artist(it, coverUrl = coverUrl, knownSongCount = null, knownAlbumCount = null, source = source)
    }
}

fun Song.relatedAlbum(): Album? {
    val target = albumId?.takeIf(::validOpaqueEntityId) ?: return null
    // A recording can be reassigned across sources. Only the placeholder label uses
    // known album namespaces. Navigation still passes the entire server ID unchanged.
    fun hasPrefix(prefix: String) = target.length > prefix.length && target.startsWith(prefix)
    val albumSource = when {
        hasPrefix("alb_loc_") -> "local"
        hasPrefix("alb_youtube_") || hasPrefix("yt:album:") -> "youtube"
        else -> source
    }
    return Album(target, album, artist, coverUrl, knownTrackCount = null, source = albumSource)
}

/** Fresh media remains authoritative. Only a same-song reference can fill omitted relationships. */
fun mergeSongRelations(fresh: Song, previous: Song, preferPrevious: Boolean = false): Song {
    if (fresh.id != previous.id) return fresh
    val preferred = if (preferPrevious) previous else fresh
    val fallback = if (preferPrevious) fresh else previous
    return fresh.copy(
        source = preferred.source ?: fallback.source,
        artists = preferred.artists.ifEmpty { fallback.artists },
        artistId = preferred.artistId ?: fallback.artistId,
        albumId = preferred.albumId ?: fallback.albumId,
    )
}

internal fun validOpaqueEntityId(id: String): Boolean =
    id.isNotBlank() && id.length <= 3200 && id == id.trim() && id !in setOf(".", "..") &&
        !id.startsWith("../") && !id.startsWith("..\\") && "/../" !in id && "\\..\\" !in id &&
        !id.endsWith("/..") && !id.endsWith("\\..") &&
        id.none { it.code < 32 || it.code == 127 }

private fun splitSongArtistNames(raw: String): List<String> = raw
    .replace(Regex("\\s+(feat\\.?|ft\\.?|featuring|with|vs\\.?|v\\.s\\.?|x)\\s+", RegexOption.IGNORE_CASE), " / ")
    .replace(Regex("[&,;、•·\\\\|]"), " / ").split('/')
    .map(String::trim).filter { Regex("[\\p{L}\\p{N}]").containsMatchIn(it) }.distinct()
