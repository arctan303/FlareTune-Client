package com.arcinks.flaretune.offline

import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.Song

const val DEFAULT_AUDIO_CACHE_BYTES = 2L * 1024 * 1024 * 1024

enum class OfflineDownloadStatus { QUEUED, WAITING_WIFI, WAITING_NETWORK, DOWNLOADING, PAUSED, FAILED, NO_SPACE, COMPLETE }
enum class OfflineLyricsStatus { QUEUED, PENDING, PAUSED, COMPLETE, FAILED }

data class OfflineDownload(
    val song: Song,
    val status: OfflineDownloadStatus,
    val downloadedBytes: Long = 0,
    val totalBytes: Long? = song.audioSizeBytes,
    val lyricsStatus: OfflineLyricsStatus = OfflineLyricsStatus.QUEUED,
)

data class OfflineDownloadEstimate(
    val totalBytes: Long,
    val availableBytes: Long,
    val unknownSizeCount: Int,
    val unsupportedCount: Int,
    val downloadCount: Int,
) {
    val hasEnoughSpace: Boolean get() = totalBytes <= availableBytes
}

/** The storage identifier and byte count deliberately disclose no account or catalog metadata. */
data class RetainedDownloads(val storageKey: String, val bytes: Long)

data class OfflineLibraryState(
    val connected: Boolean = true,
    val wifi: Boolean = false,
    val cacheEnabled: Boolean = true,
    val cacheLimitBytes: Long = DEFAULT_AUDIO_CACHE_BYTES,
    val cacheBytes: Long = 0,
    val downloadBytes: Long = 0,
    val downloads: List<OfflineDownload> = emptyList(),
    val playableSongs: List<Song> = emptyList(),
    val downloadedSongs: List<Song> = emptyList(),
    val playlists: List<PlaylistDetail> = emptyList(),
    val retained: List<RetainedDownloads> = emptyList(),
    internal val playlistCoverFiles: Map<String, String> = emptyMap(),
) {
    internal fun playlistCover(url: String?): String? = playlistCoverFiles[url] ?: url
}
