package com.arcinks.flaretune.model

/** Source metadata comes from `GET /api/sources`; IDs are never limited to built-in providers. */
data class MusicSource(
    val id: String,
    val displayName: String,
    val isExternal: Boolean = false,
    val status: String = "",
    val connected: Boolean = true,
)

data class ArtistGroupMember(
    val id: String,
    val source: String? = null,
    val sourceId: String? = null,
    val name: String = "",
    val coverUrl: String? = null,
    val thumbnailUrl: String? = null,
    val position: Int = 0,
)

/** Aggregated "总歌手" container (`art_grp_*`). */
data class ArtistGroup(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val coverUrl: String? = null,
    val coverSourceArtistId: String? = null,
    val sources: List<String> = emptyList(),
    val members: List<ArtistGroupMember> = emptyList(),
)

/** Response of `PATCH /api/artist-groups/:id` (and the current group after any group mutation). */
data class ArtistGroupMutation(
    val revision: Long,
    val group: ArtistGroup? = null,
)

private val groupArtistIdPattern = Regex("^art_grp_[A-Za-z0-9_-]{1,128}$")

internal fun isGroupArtistId(id: String?): Boolean = id != null && groupArtistIdPattern.matches(id)

/** A group pin opens all sources; a filtered group page pins the matching single-source member. */
internal fun artistPageLibraryRef(artist: Artist, group: ArtistGroup?, sourceFilter: String): LibraryItemRef {
    if (sourceFilter.isNotEmpty() && group != null) {
        group.members.firstOrNull { it.source == sourceFilter }?.let { member ->
            return LibraryItemRef(LibraryItemKind.ARTIST, member.id, member.source ?: sourceFilter)
        }
    }
    return artist.libraryRef()
}
