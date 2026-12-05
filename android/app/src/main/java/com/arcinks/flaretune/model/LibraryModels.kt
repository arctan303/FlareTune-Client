package com.arcinks.flaretune.model

data class PlaylistSummary(
    val id: String,
    val name: String,
    val kind: String,
    val description: String = "",
    val songCount: Int = 0,
    val revision: Long = 0,
    val previewCovers: List<String> = emptyList(),
    val customCoverUrl: String? = null,
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val coverRevision: Long = 0,
)

/** Membership and the custom image slot have separate server revisions. */
internal fun PlaylistSummary.mergeRevisions(incoming: PlaylistSummary): PlaylistSummary {
    val members = if (incoming.revision >= revision) incoming else this
    val cover = mergeCoverRevision(incoming)
    return members.mergeCoverRevision(cover)
}

internal fun PlaylistSummary.mergeCoverRevision(incoming: PlaylistSummary): PlaylistSummary {
    require(id == incoming.id)
    return if (incoming.coverRevision >= coverRevision) {
        copy(customCoverUrl = incoming.customCoverUrl, coverRevision = incoming.coverRevision)
    } else this
}

data class PlaylistSong(val song: Song, val sortOrder: Int = 0, val addedAt: Long = 0) {
    val canPlay: Boolean get() = song.canPlay
}

data class PlaylistDetail(val playlist: PlaylistSummary, val entries: List<PlaylistSong>) {
    val songs: List<Song> get() = entries.map { it.song }.filter { it.canPlay }
    val songIds: List<String> get() = entries.map { it.song.id }
}
