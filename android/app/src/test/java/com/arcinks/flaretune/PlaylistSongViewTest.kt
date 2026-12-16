package com.arcinks.flaretune

import com.arcinks.flaretune.data.playlistSongView
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SongArtist
import com.arcinks.flaretune.ui.PlaylistSongSortMode
import org.junit.Assert.*
import org.junit.Test

class PlaylistSongViewTest {
    private val defaults = PlaylistSongSortMode.DEFAULT
    private val entries = List(500) { index ->
        val source = listOf(null, "youtube", "kg", "local")[index % 4]
        PlaylistSong(
            Song(
                id = if (index == 0) "trk_youtube_legacy" else "song-$index",
                title = "夜曲", artist = "周杰伦", album = "November",
                artists = listOf(SongArtist(name = "Jay Chou")),
                audioUrl = if (index == 1) "" else "/track/$index",
                source = source,
            ),
            sortOrder = index, addedAt = index * 1000L,
        )
    }

    @Test fun combinedFiltersKeepDistinctRecordsAndDoNotChangeMembershipOrder() {
        val view = playlistSongView(entries, PlaylistSongSortMode.REVERSED, source = "youtube", query = "夜曲 ＪＡＹ november")
        assertEquals(listOf("local", "kg", "youtube"), view.sources)
        assertEquals(126, view.visible.size)
        assertEquals(listOf("song-1", "trk_youtube_legacy"), view.visible.takeLast(2).map { it.song.id })
        assertFalse(view.visible[view.visible.lastIndex - 1].canPlay)
        assertEquals((0..499).toList(), entries.map { it.sortOrder })
        assertEquals(entries, playlistSongView(entries, defaults, query = "周杰伦").visible)
        assertEquals(125, playlistSongView(entries, defaults, source = "kg").visible.size)
        assertTrue(playlistSongView(entries, defaults, query = "no match").visible.isEmpty())
    }

    @Test fun deletingLastMemberOfAnActiveSourceNeverWidensTheNextBulkAction() {
        val remaining = entries.drop(2).take(2)
        val empty = playlistSongView(remaining, defaults, source = "youtube")
        assertTrue(empty.visible.isEmpty())
        assertEquals(listOf("local", "kg", "youtube"), empty.sources)
        assertEquals(remaining, playlistSongView(remaining, defaults).visible)
    }
}
