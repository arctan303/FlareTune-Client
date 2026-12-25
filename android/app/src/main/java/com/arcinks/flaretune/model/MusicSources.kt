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
    val photo: ArtistPhoto? = null,
    val position: Int = 0,
)

/** Aggregated "总歌手" container (`art_grp_*`). */
data class ArtistGroup(
    val id: String,
    val name: String,
    val aliases: List<String> = emptyList(),
    val coverUrl: String? = null,
    val photo: ArtistPhoto? = null,
    val sources: List<String> = emptyList(),
    val members: List<ArtistGroupMember> = emptyList(),
    val createdAt: String? = null,
    val updatedAt: String? = null,
)

data class ArtistGroupList(
    val revision: Long,
    val groups: List<ArtistGroup> = emptyList(),
)

data class ArtistGroupCandidate(
    val id: String,
    val source: String? = null,
    val name: String = "",
    val coverUrl: String? = null,
    val registered: Boolean = false,
    val groupId: String? = null,
)

data class ArtistGroupCandidates(
    val revision: Long,
    val candidates: List<ArtistGroupCandidate> = emptyList(),
)

/** Response of group create/update/member mutations; `dissolved` is set by member removal. */
data class ArtistGroupMutation(
    val revision: Long,
    val group: ArtistGroup? = null,
    val dissolved: Boolean = false,
)

data class ArtistGroupDissolveResult(
    val revision: Long,
    val groupId: String,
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
