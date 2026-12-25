package com.arcinks.flaretune

import com.arcinks.flaretune.data.AccountApi
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.SessionBrowsingCache
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.ArtistGroupCandidates
import com.arcinks.flaretune.model.ArtistGroupList
import com.arcinks.flaretune.model.ArtistGroupMutation
import com.arcinks.flaretune.model.ArtistPhotoAutomaticResult
import com.arcinks.flaretune.model.ArtistPhotoCandidate
import com.arcinks.flaretune.model.ArtistPhotoWorkspace
import com.arcinks.flaretune.model.CatalogArtistDetail
import com.arcinks.flaretune.model.CatalogEntityCandidate
import com.arcinks.flaretune.model.CatalogTrackDetail
import com.arcinks.flaretune.model.CatalogTrackPatch
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.isGroupArtistId
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.MainDestination
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext

/** Handles artist group, fixed artist photo, and catalog-admin mutations outside the ViewModel god class. */
internal class ArtistManagementActions(
    private val mutable: MutableStateFlow<ClientUiState>,
    private val ioDispatcher: CoroutineDispatcher,
    private val current: () -> ActiveConnection?,
    private val online: (ActiveConnection) -> Boolean,
    private val generation: () -> Long,
    private val valid: (Long, ActiveConnection) -> Boolean,
    private val getArtistGroupsRevision: () -> Long,
    private val setArtistGroupsRevision: (Long) -> Unit,
    private val artistCoverCache: MutableMap<String, String>,
    private val getBrowsing: () -> SessionBrowsingCache,
    private val setBrowsing: (SessionBrowsingCache) -> Unit,
    private val cacheBrowsing: (ActiveConnection, (SessionBrowsingCache) -> SessionBrowsingCache) -> Unit,
    private val refreshPersonalLibrary: () -> Unit,
    private val closeArtist: () -> Unit,
    private val loadArtist: (Boolean) -> Unit,
    private val loadArtists: (Boolean) -> Unit,
    private val renderHistoryExtras: () -> Unit,
    private val hasHistoryExtras: () -> Boolean,
    private val currentPlaybackQueue: () -> Pair<Song?, List<Song>>,
    private val rememberQueuedEdit: (Song, (Song) -> Song) -> Unit,
) {
    suspend fun <T> request(operation: (AccountApi) -> T): T {
        val connection = current() ?: throw ApiFailure(Failure.RETIRED)
        if (!online(connection)) throw ApiFailure(Failure.NETWORK)
        val ticket = generation()
        val result = withContext(ioDispatcher) { operation(connection.api) }
        if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
        return result
    }

    suspend fun loadArtistGroups(): ArtistGroupList =
        request { it.artistGroups() }.also(::publishArtistGroupList)

    fun publishArtistGroupList(list: ArtistGroupList) {
        if (list.revision < getArtistGroupsRevision()) return
        setArtistGroupsRevision(list.revision)
        mutable.value = mutable.value.copy(artistGroups = list.groups, artistGroupsRevision = list.revision)
        current()?.let { connection ->
            cacheBrowsing(connection) { it.copy(artistGroups = list.groups, artistGroupsRevision = list.revision) }
        }
    }

    suspend fun loadArtistGroupCandidates(query: String): ArtistGroupCandidates =
        request { it.artistGroupCandidates(query) }

    fun artistDetailGroupId(artist: Artist): String? =
        artist.canonicalArtistId?.takeIf(::isGroupArtistId) ?: artist.id?.takeIf(::isGroupArtistId)

    private fun invalidateArtistDetails(ids: Set<String>) {
        if (ids.isEmpty()) return
        val browsing = getBrowsing()
        setBrowsing(
            browsing.copy(
                artistDetails = browsing.artistDetails.filterValues { detail ->
                    val groupId = artistDetailGroupId(detail.artist)
                    detail.artist.id !in ids && detail.artist.canonicalArtistId !in ids &&
                        (groupId == null || groupId !in ids) && detail.members.none { it.id in ids }
                },
            ),
        )
    }

    private fun refreshArtistListIfVisible() {
        val destination = mutable.value.destination
        if (destination == MainDestination.DISCOVER ||
            (destination == MainDestination.SEARCH && mutable.value.query.isNotBlank())) {
            loadArtists(true)
        }
    }

    private fun applyArtistGroupMutation(
        mutation: ArtistGroupMutation,
        targetGroupId: String,
        previous: ArtistGroup?,
        dissolved: Boolean = mutation.dissolved,
    ) {
        val group = mutation.group
        val ui = mutable.value
        val groups = when {
            dissolved -> ui.artistGroups.filterNot { it.id == targetGroupId }
            group != null -> if (ui.artistGroups.any { it.id == group.id }) {
                ui.artistGroups.map { if (it.id == group.id) group else it }
            } else ui.artistGroups + group
            else -> ui.artistGroups
        }
        val revision = maxOf(getArtistGroupsRevision(), mutation.revision).also(setArtistGroupsRevision)
        val affected = buildSet {
            add(targetGroupId)
            previous?.let { add(it.id); it.members.forEach { member -> add(member.id) } }
            group?.let { add(it.id); it.members.forEach { member -> add(member.id) } }
        }
        if (dissolved) {
            artistCoverCache.remove("id:$targetGroupId")
        } else if (group != null) {
            val cover = group.coverUrl
            if (cover.isNullOrBlank()) artistCoverCache.remove("id:${group.id}")
            else artistCoverCache["id:${group.id}"] = cover
        }
        invalidateArtistDetails(affected)
        val groupMemberIds = group?.members?.map { it.id }?.toSet().orEmpty()
        fun Artist.withGroupChanges(): Artist {
            val inAffected = id in affected || canonicalArtistId in affected
            if (!inAffected) return this
            if (dissolved) {
                val leftGroup = id == targetGroupId || canonicalArtistId == targetGroupId
                if (!leftGroup) return this
                return copy(
                    canonicalArtistId = if (id == targetGroupId) canonicalArtistId else null,
                    canonicalSource = if (id == targetGroupId) canonicalSource else null,
                    merged = false,
                    sources = emptyList(),
                    coverUrl = if (id == targetGroupId) coverUrl else null,
                    photo = if (id == targetGroupId) photo else null,
                    photoAttribution = if (id == targetGroupId) photoAttribution else null,
                )
            }
            if (group != null) {
                val isGroupItself = id == group.id || canonicalArtistId == group.id
                val isMember = id != null && id in groupMemberIds
                if (isGroupItself || isMember) {
                    return copy(
                        canonicalArtistId = if (id == group.id) canonicalArtistId else group.id,
                        canonicalSource = if (id == group.id) canonicalSource else null,
                        name = group.name.takeIf(String::isNotBlank) ?: name,
                        coverUrl = group.coverUrl ?: coverUrl,
                        photo = group.photo ?: photo,
                        photoAttribution = group.photo?.attribution ?: photoAttribution,
                        merged = true,
                        sources = group.sources.takeIf { it.isNotEmpty() } ?: sources,
                    )
                }
                if (canonicalArtistId == targetGroupId && id != targetGroupId) {
                    return copy(
                        canonicalArtistId = null,
                        canonicalSource = null,
                        merged = false,
                        sources = emptyList(),
                    )
                }
            }
            return this
        }
        val updatedSelected = ui.selectedArtist?.withGroupChanges()
        val updatedGroup = when {
            dissolved && ui.artistGroup?.id == targetGroupId -> null
            !dissolved && group != null && ui.artistGroup?.id == group.id -> group
            else -> ui.artistGroup
        }
        mutable.value = ui.copy(
            selectedArtist = updatedSelected,
            artists = ui.artists.map { it.withGroupChanges() },
            continueListeningArtists = ui.continueListeningArtists.map { it.withGroupChanges() },
            artistGroup = updatedGroup,
            artistGroups = groups,
            artistGroupsRevision = revision,
        )
        current()?.let { connection ->
            cacheBrowsing(connection) { it.copy(artistGroups = groups, artistGroupsRevision = revision) }
        }
        refreshPersonalLibrary()
        if (dissolved && ui.selectedArtist?.id == targetGroupId) {
            closeArtist()
        } else if (updatedSelected != null && (updatedSelected.id in affected || updatedSelected.canonicalArtistId in affected)) {
            loadArtist(true)
        }
        if (hasHistoryExtras()) renderHistoryExtras()
        refreshArtistListIfVisible()
    }

    suspend fun createArtistGroup(
        expectedRevision: Long,
        memberIds: List<String>,
        name: String?,
        aliases: List<String>,
    ): ArtistGroupMutation {
        val mutation = request { it.createArtistGroup(expectedRevision, memberIds, name, aliases) }
        applyArtistGroupMutation(mutation, mutation.group?.id.orEmpty(), previous = null)
        return mutation
    }

    suspend fun updateArtistGroup(
        groupId: String,
        expectedRevision: Long,
        name: String?,
        aliases: List<String>?,
    ): ArtistGroupMutation {
        val previous = mutable.value.artistGroups.firstOrNull { it.id == groupId }
            ?: mutable.value.artistGroup?.takeIf { it.id == groupId }
        val mutation = request { it.updateArtistGroup(groupId, expectedRevision, name, aliases) }
        applyArtistGroupMutation(mutation, groupId, previous)
        return mutation
    }

    suspend fun dissolveArtistGroup(groupId: String, expectedRevision: Long) {
        val previous = mutable.value.artistGroups.firstOrNull { it.id == groupId }
            ?: mutable.value.artistGroup?.takeIf { it.id == groupId }
        val result = request { it.dissolveArtistGroup(groupId, expectedRevision) }
        applyArtistGroupMutation(
            ArtistGroupMutation(revision = result.revision, group = null, dissolved = true),
            groupId, previous, dissolved = true,
        )
    }

    suspend fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        val previous = mutable.value.artistGroups.firstOrNull { it.id == groupId }
            ?: mutable.value.artistGroup?.takeIf { it.id == groupId }
        val mutation = request { it.addArtistGroupMember(groupId, expectedRevision, artistId) }
        applyArtistGroupMutation(mutation, groupId, previous)
        return mutation
    }

    suspend fun removeArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation {
        val previous = mutable.value.artistGroups.firstOrNull { it.id == groupId }
            ?: mutable.value.artistGroup?.takeIf { it.id == groupId }
        val mutation = request { it.removeArtistGroupMember(groupId, expectedRevision, artistId) }
        applyArtistGroupMutation(mutation, groupId, previous)
        return mutation
    }

    suspend fun loadArtistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace =
        request { it.artistPhotoWorkspace(artistId) }

    suspend fun loadArtistPhotoCandidates(artistId: String, query: String?): List<ArtistPhotoCandidate> =
        request { it.artistPhotoCandidates(artistId, query) }

    suspend fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult {
        val result = request { it.automaticArtistPhoto(artistId, expectedRevision) }
        applyArtistPhotoWorkspace(artistId, ArtistPhotoWorkspace(result.revision, result.managed, result.photo, result.mode))
        return result
    }

    suspend fun selectArtistPhoto(
        artistId: String,
        candidate: ArtistPhotoCandidate,
        expectedRevision: Long,
    ): ArtistPhotoWorkspace {
        val workspace = request { it.selectArtistPhoto(artistId, candidate, expectedRevision) }
        applyArtistPhotoWorkspace(artistId, workspace)
        return workspace
    }

    private fun applyArtistPhotoWorkspace(targetId: String, workspace: ArtistPhotoWorkspace) {
        val photo = workspace.photo
        val cover = photo?.url
        if (cover.isNullOrBlank()) artistCoverCache.remove("id:$targetId") else artistCoverCache["id:$targetId"] = cover
        val groupHint = mutable.value.artistGroup?.takeIf { it.id == targetId }
            ?: mutable.value.artistGroups.firstOrNull { it.id == targetId }
        val affected = buildSet {
            add(targetId)
            groupHint?.members?.forEach { add(it.id) }
        }
        invalidateArtistDetails(affected)
        val ui = mutable.value
        fun Artist.withPhoto(): Artist = if (id == targetId || canonicalArtistId == targetId) copy(
            coverUrl = cover?.takeIf(String::isNotBlank) ?: coverUrl,
            photo = photo ?: this.photo,
            photoAttribution = if (photo != null) photo.attribution else photoAttribution,
        ) else this
        val updatedGroup = ui.artistGroup?.let { group ->
            if (group.id != targetId) group else group.copy(
                coverUrl = cover?.takeIf(String::isNotBlank) ?: group.coverUrl,
                photo = photo ?: group.photo,
            )
        }
        val updatedGroups = ui.artistGroups.map { group ->
            if (group.id != targetId) group else group.copy(
                coverUrl = cover?.takeIf(String::isNotBlank) ?: group.coverUrl,
                photo = photo ?: group.photo,
            )
        }
        val updatedLibrary = ui.personalLibrary?.let { library ->
            if (cover.isNullOrBlank()) library
            else library.copy(
                items = library.items.map { item ->
                    if (item.ref.kind == LibraryItemKind.ARTIST &&
                        (item.ref.id == targetId || item.canonicalArtistId == targetId || item.ref.id in affected)
                    ) item.copy(coverUrl = cover) else item
                },
            )
        }
        mutable.value = ui.copy(
            selectedArtist = ui.selectedArtist?.withPhoto(),
            artists = ui.artists.map { it.withPhoto() },
            continueListeningArtists = ui.continueListeningArtists.map { it.withPhoto() },
            artistGroup = updatedGroup,
            artistGroups = updatedGroups,
            personalLibrary = updatedLibrary,
        )
        current()?.let { connection ->
            cacheBrowsing(connection) { it.copy(artistGroups = updatedGroups, personalLibrary = updatedLibrary ?: it.personalLibrary) }
        }
        if (hasHistoryExtras()) renderHistoryExtras()
        val selected = mutable.value.selectedArtist
        if (selected != null && (selected.id == targetId || selected.canonicalArtistId == targetId)) {
            loadArtist(true)
        }
        refreshArtistListIfVisible()
    }

    suspend fun loadCatalogArtist(artistId: String): CatalogArtistDetail = request {
        it.getCatalogArtist(artistId)
    }

    suspend fun saveCatalogArtistDisplayName(
        artistId: String,
        displayName: String,
        expectedUpdatedAt: String,
    ): CatalogArtistDetail {
        val updated = request { it.updateCatalogArtistDisplayName(artistId, displayName, expectedUpdatedAt) }
        val resolvedName = updated.displayName.ifBlank { updated.originalName }
        val browsing = getBrowsing()
        setBrowsing(
            browsing.copy(
                artistDetails = browsing.artistDetails.filterValues { detail ->
                    detail.artist.id != artistId && detail.artist.canonicalArtistId != artistId
                },
            ),
        )
        val ui = mutable.value
        fun Artist.withRenamedArtist(): Artist =
            if (id == artistId || canonicalArtistId == artistId) copy(name = resolvedName) else this
        mutable.value = ui.copy(
            selectedArtist = ui.selectedArtist?.withRenamedArtist(),
            artists = ui.artists.map { it.withRenamedArtist() },
            continueListeningArtists = ui.continueListeningArtists.map { it.withRenamedArtist() },
        )
        if (ui.selectedArtist != null) loadArtist(true)
        if (ui.destination == MainDestination.DISCOVER || (ui.destination == MainDestination.SEARCH && ui.query.isNotBlank())) {
            loadArtists(true)
        }
        return updated
    }

    suspend fun loadCatalogTrack(trackId: String): CatalogTrackDetail = request {
        it.getCatalogTrack(trackId)
    }

    suspend fun saveCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song {
        val updated = request { it.updateCatalogTrack(trackId, patch) }
        fun Song.mergeEdited(): Song = if (id != updated.id) this else copy(
            title = updated.title.ifBlank { title },
            artist = updated.artist,
            album = updated.album,
            language = updated.language,
            artists = updated.artists,
            artistId = updated.artistId,
            albumId = updated.albumId,
            coverUrl = if (patch.updateCoverRef || updated.coverUrl != null) updated.coverUrl else coverUrl,
            cataloged = updated.cataloged ?: cataloged,
        )
        val ui = mutable.value
        val (liveCurrent, liveQueue) = currentPlaybackQueue()
        fun rememberEdit(original: Song) {
            if (original.id == updated.id) rememberQueuedEdit(original) { it.mergeEdited() }
        }
        liveCurrent?.let(::rememberEdit)
        liveQueue.forEach(::rememberEdit)
        val updatedPlayback = ui.playback.copy(
            current = ui.playback.current?.mergeEdited(),
            queue = ui.playback.queue.map { it.mergeEdited() },
        )
        mutable.value = ui.copy(
            songs = ui.songs.map { it.mergeEdited() },
            homeLibrarySongs = ui.homeLibrarySongs.map { it.mergeEdited() },
            discoverySongs = ui.discoverySongs.map { it.mergeEdited() },
            continueListeningSongs = ui.continueListeningSongs.map { it.mergeEdited() },
            favoriteSongs = ui.favoriteSongs.map { it.mergeEdited() },
            playlistSongs = ui.playlistSongs.map { it.mergeEdited() },
            selectedPlaylistEntries = ui.selectedPlaylistEntries.map { entry -> entry.copy(song = entry.song.mergeEdited()) },
            albumSongs = ui.albumSongs.map { it.mergeEdited() },
            artistSongs = ui.artistSongs.map { it.mergeEdited() },
            playHistory = ui.playHistory.map { it.mergeEdited() },
            playback = updatedPlayback,
        )
        val browsing = getBrowsing()
        setBrowsing(browsing.copy(artistDetails = emptyMap(), albumDetails = emptyMap()))
        return updated
    }

    suspend fun searchLocalCatalogArtists(query: String): List<CatalogEntityCandidate> = request {
        it.searchLocalCatalogArtists(query)
    }

    suspend fun searchLocalCatalogAlbums(query: String): List<CatalogEntityCandidate> = request {
        it.searchLocalCatalogAlbums(query)
    }

    suspend fun createLocalCatalogArtist(name: String): CatalogEntityCandidate = request {
        it.createLocalCatalogArtist(name)
    }

    suspend fun createLocalCatalogAlbum(title: String, artistId: String?): CatalogEntityCandidate = request {
        it.createLocalCatalogAlbum(title, artistId)
    }

    suspend fun uploadCatalogCover(bytes: ByteArray, mimeType: String): String = request {
        it.uploadCatalogCover(bytes, mimeType)
    }
}
