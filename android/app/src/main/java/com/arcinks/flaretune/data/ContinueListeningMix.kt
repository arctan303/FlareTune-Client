package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.AccountHistory
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ListeningRecord
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import kotlin.math.log2

internal data class ContinueListeningMix(
    val songs: List<Song>,
    val playlists: List<PlaylistSummary>,
    val artists: List<Artist>,
)

private const val MONTH_MS = 30L * 24 * 60 * 60 * 1000

/** Same scoring as Web. A play-count bonus is capped at three hours. */
internal fun buildContinueListeningMix(
    history: AccountHistory,
    playlists: List<PlaylistSummary>,
    now: Long,
    metadataOnly: Boolean = false,
): ContinueListeningMix {
    val cutoff = now - MONTH_MS
    fun ListeningRecord<*>.manualTime() = lastManualAt?.takeIf { it >= cutoff }
    fun ListeningRecord<*>.score(): Double =
        (manualTime() ?: playedAt) + 3_600_000 * log2(playCount.coerceAtLeast(1).toDouble()).coerceAtMost(3.0)
    fun ListeningRecord<*>.revisited() = manualCount >= 2 && manualTime() != null

    data class Entry(val key: String, val record: ListeningRecord<*>, val artist: Artist? = null, val playlist: PlaylistSummary? = null)
    val byId = playlists.associateBy { it.id }
    val candidates = history.artists.filter { it.revisited() && it.item.id != null }.map {
        Entry("artist:" + it.item.id, it, artist = it.item)
    } + history.collections.mapNotNull {
        if (it.item.kind != "playlist" || !it.revisited()) return@mapNotNull null
        val playlist = byId[it.item.id] ?: return@mapNotNull null
        if (playlist.songCount <= 0) return@mapNotNull null
        Entry("playlist:" + playlist.id, it, playlist = playlist)
    }
    val accepted = mutableSetOf<String>()
    val usedEvents = mutableSetOf<String>()
    val artistCards = mutableListOf<Artist>()
    val playlistCards = mutableListOf<PlaylistSummary>()
    for (candidate in candidates.sortedWith(compareByDescending<Entry> { it.record.score() }.thenBy { it.key })) {
        if (candidate.artist != null && artistCards.size >= 4 || candidate.playlist != null && playlistCards.size >= 5) continue
        if (candidate.key in accepted || candidate.record.lastEventId in usedEvents) continue
        accepted += candidate.key
        usedEvents += candidate.record.lastEventId
        candidate.artist?.let(artistCards::add)
        candidate.playlist?.let(playlistCards::add)
    }
    val songs = history.tracks.asSequence()
        .filter { it.playedAt >= cutoff && it.lastEventId !in usedEvents && it.item.id.isNotBlank() }
        .filter { it.item.canPlay || (metadataOnly && it.item.capabilities.stream && it.item.availability.isAvailable) }
        .sortedWith(compareByDescending<ListeningRecord<Song>> { it.manualTime() != null }
            .thenByDescending { it.score() }.thenBy { it.item.id })
        .distinctBy { it.item.id }
        .map { it.item }
        .take(27 - artistCards.size - playlistCards.size)
        .toList()
    return ContinueListeningMix(songs, playlistCards, artistCards)
}
