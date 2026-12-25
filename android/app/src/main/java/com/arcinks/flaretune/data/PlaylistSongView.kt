package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.ui.PlaylistSongSortMode
import java.text.Normalizer
import java.util.Locale

internal data class PlaylistSongView(
    val sources: List<String>,
    val visible: List<PlaylistSong>,
)

private fun Song.playlistSource(): String = source?.trim()?.takeIf { it.isNotEmpty() }
    ?: sourceFromEntityId(id) ?: "local"

private fun normalized(value: String): String = Normalizer.normalize(value, Normalizer.Form.NFKC).lowercase(Locale.ROOT)

private val spaces = Regex("\\s+")

/** Membership stays intact. Visibility, playability and removal are separate decisions. */
internal fun playlistSongView(
    entries: List<PlaylistSong>,
    sort: PlaylistSongSortMode,
    source: String = "",
    query: String = "",
): PlaylistSongView {
    val terms = normalized(query).split(spaces).filter { it.isNotBlank() }
    val sources = mutableSetOf<String>()
    val visible = entries.filter { entry ->
        val song = entry.song
        val key = song.playlistSource()
        sources += key
        if (source.isNotEmpty() && key != source) return@filter false
        if (terms.isEmpty()) return@filter true
        val text = normalized(buildString {
            append(song.title).append(' ').append(song.artist).append(' ').append(song.album)
            song.artists.forEach { append(' ').append(it.name) }
        })
        terms.all { text.contains(it) }
    }
    // If the last member is removed, keep that filter until the user switches back.
    if (source.isNotEmpty()) sources += source
    return PlaylistSongView(
        sources.sortedWith(compareBy<String> { it != "local" }.thenBy { it }),
        sortPlaylistEntries(visible, sort),
    )
}
