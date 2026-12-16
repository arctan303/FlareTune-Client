package com.arcinks.flaretune

import com.arcinks.flaretune.data.buildContinueListeningMix
import com.arcinks.flaretune.model.*
import org.junit.Assert.*
import org.junit.Test

class ContinueListeningMixTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L
    private fun song(id: String) = Song(id, "Same title", audioUrl = "https://music.example/media/$id")
    private fun <T> row(item: T, event: String, time: Long = now, manual: Long = 1, count: Long = manual.coerceAtLeast(1)) =
        ListeningRecord(item, time, count, manual, time.takeIf { manual > 0 }, event)

    @Test fun onlyRecentAvailableListensCountAndManualPlaysRankFirstWithBoundedFrequencyBonus() {
        val history = AccountHistory(1, listOf(
            row(song("automatic"), "a", manual = 0, count = 5000),
            row(song("stale"), "b", now - 31 * day),
            row(song("recent"), "c", now - 1000),
            row(song("regular"), "d", now - 3_600_000, count = 4),
            row(song("old-hit"), "e", now - day, count = 50000),
            row(song("old-manual"), "f", now - 10_000).copy(lastManualAt = now - 33 * day),
            row(song("disabled").copy(capabilities = TrackCapabilities(stream = false)), "g"),
            row(song("recent"), "h", now - 10_000),
        ))
        val mix = buildContinueListeningMix(history, emptyList(), now)
        assertEquals(listOf("regular", "recent", "old-hit", "automatic", "old-manual"), mix.songs.map { it.id })
        assertEquals(mix, buildContinueListeningMix(history.copy(tracks = history.tracks.reversed()), emptyList(), now))
        assertTrue(mix.playlists.isEmpty())
        assertTrue(mix.artists.isEmpty())
    }

    @Test fun aSingleLoopCanNeverCreateAnEntryCardButTwoExplicitVisitsToATinyPlaylistCan() {
        val list = PlaylistSummary("one", "Likes", "favorite", songCount = 1)
        val playlist = ListeningCollection("playlist", "one", list.name)
        val track = row(song("track"), "shared", count = 240)
        val solo = AccountHistory(2, listOf(track), listOf(row(Artist("Artist", id = "art"), "shared")),
            listOf(row(playlist, "shared", count = 240), row(playlist.copy(kind = "album"), "album", manual = 2)))
        val first = buildContinueListeningMix(solo, listOf(list), now)
        assertEquals(listOf(track.item), first.songs)
        assertTrue(first.playlists.isEmpty())
        assertTrue(first.artists.isEmpty())
        val twice = solo.copy(collections = listOf(row(playlist, "shared", manual = 2, count = 240)))
        val revisited = buildContinueListeningMix(twice, listOf(list), now)
        assertEquals(listOf(list), revisited.playlists)
        assertTrue(revisited.songs.isEmpty())
        assertTrue(buildContinueListeningMix(twice, listOf(list.copy(songCount = 0)), now).playlists.isEmpty())
        assertTrue(buildContinueListeningMix(twice, emptyList(), now).playlists.isEmpty())
        assertTrue(buildContinueListeningMix(twice, listOf(list), now + 31 * day).playlists.isEmpty())
    }

    @Test fun distinctEntrancesShareTheSameEventBudgetAndRespectTheShelfLimits() {
        val lists = (1..9).map { PlaylistSummary("p$it", "Title", "regular", songCount = 2) }
        val history = AccountHistory(1, (1..60).map { row(song("s$it"), "s$it") },
            (1..9).map { row(Artist("Singer", id = "a$it"), "s$it", manual = 2) },
            lists.mapIndexed { index, list ->
                row(ListeningCollection("playlist", list.id, list.name), "s${index+1}", manual = 2)
            })
        val mix = buildContinueListeningMix(history, lists, now)
        assertEquals(4, mix.artists.size)
        assertEquals(5, mix.playlists.size)
        assertEquals(18, mix.songs.size)
        assertFalse(mix.songs.any { it.id in (1..9).map { n -> "s$n" } })
        assertEquals(27, buildContinueListeningMix(history.copy(artists = emptyList()), emptyList(), now).songs.size)
    }
}
