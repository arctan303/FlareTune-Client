package com.arcinks.flaretune.ui

import com.arcinks.flaretune.model.Song
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal const val MAX_PLAYLIST_NAME_CODE_POINTS = 40
internal const val MAX_PLAYLIST_TRACK_IDS = 500
private const val MAX_TRACK_ID_LENGTH = 256

/**
 * Extracts ordered, deduplicated, API-valid track IDs from a playback queue or history queue snapshot.
 * Preserves first-occurrence order and enforces the server's track ID and 500-item playlist limits.
 */
internal fun extractSaveablePlaylistTrackIds(
    songs: List<Song>,
    limit: Int = MAX_PLAYLIST_TRACK_IDS,
): List<String> {
    if (songs.isEmpty() || limit <= 0) return emptyList()
    val seen = LinkedHashSet<String>(songs.size.coerceAtMost(limit))
    for (song in songs) {
        val id = song.id
        if (!isValidPlaylistTrackId(id)) continue
        seen.add(id)
        if (seen.size >= limit) break
    }
    return seen.toList()
}

internal fun isValidPlaylistTrackId(id: String): Boolean =
    id.isNotBlank() &&
        id.length <= MAX_TRACK_ID_LENGTH &&
        id == id.trim() &&
        id !in setOf(".", "..") &&
        !id.startsWith("../") &&
        !id.startsWith("..\\") &&
        "/../" !in id &&
        "\\..\\" !in id &&
        !id.endsWith("/..") &&
        !id.endsWith("\\..") &&
        id.none { it.code < 32 || it.code == 127 }

internal fun formatDefaultQueuePlaylistName(
    prefix: String,
    timestampMs: Long,
    locale: Locale = Locale.getDefault(),
): String {
    val cleanPrefix = prefix.trim()
    val date = SimpleDateFormat("yyyy-MM-dd", locale).format(Date(timestampMs))
    val combined = if (cleanPrefix.isEmpty()) date else "$cleanPrefix · $date"
    return truncateToCodePoints(combined, MAX_PLAYLIST_NAME_CODE_POINTS)
}

internal fun truncateToCodePoints(value: String, maxCodePoints: Int): String {
    if (maxCodePoints <= 0) return ""
    if (value.codePointCount(0, value.length) <= maxCodePoints) return value
    val endIndex = value.offsetByCodePoints(0, maxCodePoints)
    return value.substring(0, endIndex).trimEnd()
}
