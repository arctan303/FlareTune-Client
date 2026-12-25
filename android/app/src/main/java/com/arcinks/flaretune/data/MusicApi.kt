package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.*

data class AccountSyncState(
    val catalogRevision: Long,
    val libraryRevision: Long,
    val playbackCheckpoint: PlaybackCheckpointSummary? = null,
    val historyRevision: Long? = null,
)

data class TrackAdmissionResult(
    val trackIds: List<String> = emptyList(),
    val admitted: List<String> = emptyList(),
    val alreadyAdmitted: List<String> = emptyList(),
)

interface MusicApi {
    fun songs(query: String, offset: Int): SongPage
    fun songs(query: String, offset: Int, language: String): SongPage = songs(query, offset)
    fun songs(query: String, offset: Int, language: String, sort: String): SongPage = songs(query, offset, language)
    fun songs(query: String, offset: Int, language: String, sort: String, cursor: String? = null, source: String? = null): SongPage =
        songs(query, offset, language, sort)
    fun recentLibrarySongs(): SongPage = songs("", 0, "all", "desc")
    fun favorites(): List<Song>
    fun albums(offset: Int = 0): AlbumPage = throw ApiFailure(Failure.REQUEST)
    fun albums(offset: Int, language: String): AlbumPage = albums(offset)
    fun albums(offset: Int, language: String, cursor: String?): AlbumPage = albums(offset, language)
    fun albums(offset: Int, language: String, cursor: String?, source: String?): AlbumPage = albums(offset, language, cursor)
    fun album(id: String): AlbumDetail = throw ApiFailure(Failure.REQUEST)
    fun playlists(): List<PlaylistSummary> = throw ApiFailure(Failure.REQUEST)
    fun playlist(id: String): PlaylistDetail = throw ApiFailure(Failure.REQUEST)
    fun song(id: String): Song = throw ApiFailure(Failure.REQUEST)
    fun resolveSongs(ids: List<String>): List<Song> = ids.map { song(it) }
    fun storedTrackIdForResolve(id: String): String? = id
    fun storedTrackIdForPlayEvent(id: String): String? = id
    fun lyrics(songId: String, resultRef: String? = null): LyricDocument = throw ApiFailure(Failure.REQUEST)
    fun translateLyrics(resultRef: String): LyricDocument = throw ApiFailure(Failure.REQUEST)
    fun translateLyrics(songId: String, resultRef: String): LyricDocument = translateLyrics(resultRef)
    fun lyricTimeline(songId: String): LyricTimeline = throw ApiFailure(Failure.REQUEST)
    fun lyricWorkspace(songId: String): LyricWorkspace = throw ApiFailure(Failure.REQUEST)
    fun rescrapeLyrics(songId: String, workspace: LyricWorkspace): LyricDocument = throw ApiFailure(Failure.REQUEST)
    fun searchLyricCandidates(songId: String, query: LyricSearchQuery): LyricCandidateSearchResult =
        throw ApiFailure(Failure.REQUEST)
    fun inspectLyricCandidate(songId: String, query: LyricSearchQuery, candidate: LyricCandidate): LyricCandidatePreview =
        throw ApiFailure(Failure.REQUEST)
    fun inspectLyricCandidates(
        songId: String, query: LyricSearchQuery, candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> = throw ApiFailure(Failure.REQUEST)
    fun applyLyricCandidate(
        songId: String, workspace: LyricWorkspace, query: LyricSearchQuery, candidate: LyricCandidate,
    ): LyricDocument = throw ApiFailure(Failure.REQUEST)
    fun saveLyricTimeline(songId: String, deltaMs: Int, etag: String): LyricTimeline =
        throw ApiFailure(Failure.REQUEST)

    fun createPlaylist(name: String, description: String = "", songIds: List<String> = emptyList(), idempotencyKey: String? = null): PlaylistMutationResult = throw ApiFailure(Failure.REQUEST)
    fun updatePlaylist(id: String, expectedRevision: Long, name: String? = null, description: String? = null): PlaylistMutationResult = throw ApiFailure(Failure.REQUEST)
    fun deletePlaylist(id: String, expectedRevision: Long): PlaylistDeleteResult = throw ApiFailure(Failure.REQUEST)
    fun replacePlaylistSongs(id: String, songIds: List<String>, expectedRevision: Long, name: String? = null, description: String? = null): PlaylistMutationResult = throw ApiFailure(Failure.REQUEST)
    fun removePlaylistSong(id: String, songId: String, expectedRevision: Long): PlaylistMutationResult = throw ApiFailure(Failure.REQUEST)
    fun removePlaylistSongs(id: String, songIds: List<String>, expectedRevision: Long): PlaylistMutationResult = throw ApiFailure(Failure.REQUEST)
    fun addPlaylistSongs(targets: List<PlaylistTarget>, songIds: List<String>): PlaylistAddResult = throw ApiFailure(Failure.REQUEST)
    fun playlistShelf(): PlaylistShelf = throw ApiFailure(Failure.REQUEST)
    fun updatePlaylistShelf(items: List<ShelfItem>, expectedRevision: Long): ShelfMutationResult = throw ApiFailure(Failure.REQUEST)
    fun personalLibrary(): PersonalLibrary? = null
    fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean): PersonalLibrary = throw ApiFailure(Failure.REQUEST)
    fun updatePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long): PersonalLibrary = throw ApiFailure(Failure.REQUEST)
    /** Client composition of the modern index and complete favorite detail, not a new server route. */
    fun favoriteMembership(songIds: List<String>): FavoriteMembership = throw ApiFailure(Failure.REQUEST)

    fun artists(query: String = "", offset: Int = 0, language: String = "all"): ArtistPage = throw ApiFailure(Failure.REQUEST)
    fun artists(query: String, offset: Int, language: String, cursor: String?): ArtistPage = artists(query, offset, language)
    fun artists(query: String, offset: Int, language: String, cursor: String?, source: String?): ArtistPage =
        artists(query, offset, language, cursor)
    fun artist(name: String, offset: Int = 0): ArtistDetail = throw ApiFailure(Failure.REQUEST)
    fun artist(id: String, offset: Int, cursor: String?): ArtistDetail = artist(id, offset)
    fun artist(id: String, offset: Int, cursor: String?, visit: Boolean): ArtistDetail = artist(id, offset, cursor)
    fun artist(id: String, offset: Int, cursor: String?, visit: Boolean, source: String?): ArtistDetail =
        artist(id, offset, cursor, visit)
    fun sources(): List<MusicSource> = emptyList()
    fun admitTrack(trackId: String): TrackAdmissionResult = TrackAdmissionResult()
    fun artistGroups(): ArtistGroupList = throw ApiFailure(Failure.REQUEST)
    fun artistGroupCandidates(query: String = ""): ArtistGroupCandidates = throw ApiFailure(Failure.REQUEST)
    fun createArtistGroup(
        expectedRevision: Long,
        memberIds: List<String>,
        name: String? = null,
        aliases: List<String> = emptyList(),
    ): ArtistGroupMutation = throw ApiFailure(Failure.REQUEST)
    fun updateArtistGroup(
        groupId: String,
        expectedRevision: Long,
        name: String? = null,
        aliases: List<String>? = null,
    ): ArtistGroupMutation = throw ApiFailure(Failure.REQUEST)
    fun dissolveArtistGroup(groupId: String, expectedRevision: Long): ArtistGroupDissolveResult =
        throw ApiFailure(Failure.REQUEST)
    fun addArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation =
        throw ApiFailure(Failure.REQUEST)
    fun removeArtistGroupMember(groupId: String, expectedRevision: Long, artistId: String): ArtistGroupMutation =
        throw ApiFailure(Failure.REQUEST)
    fun getCatalogArtist(artistId: String): CatalogArtistDetail = throw ApiFailure(Failure.REQUEST)
    fun updateCatalogArtistDisplayName(artistId: String, displayName: String, expectedUpdatedAt: String): CatalogArtistDetail =
        throw ApiFailure(Failure.REQUEST)
    fun getCatalogTrack(trackId: String): CatalogTrackDetail = throw ApiFailure(Failure.REQUEST)
    fun updateCatalogTrack(trackId: String, patch: CatalogTrackPatch): Song = throw ApiFailure(Failure.REQUEST)
    fun searchLocalCatalogArtists(query: String = ""): List<CatalogEntityCandidate> = throw ApiFailure(Failure.REQUEST)
    fun searchLocalCatalogAlbums(query: String = ""): List<CatalogEntityCandidate> = throw ApiFailure(Failure.REQUEST)
    fun createLocalCatalogArtist(name: String): CatalogEntityCandidate = throw ApiFailure(Failure.REQUEST)
    fun createLocalCatalogAlbum(title: String, artistId: String? = null): CatalogEntityCandidate = throw ApiFailure(Failure.REQUEST)
    fun uploadCatalogCover(bytes: ByteArray, mimeType: String): String = throw ApiFailure(Failure.REQUEST)
    fun browseAlbums(query: String = "", offset: Int = 0, language: String = "all", artist: String? = null): AlbumPage = throw ApiFailure(Failure.REQUEST)
    fun browseAlbums(query: String, offset: Int, language: String, artist: String?, cursor: String?): AlbumPage =
        browseAlbums(query, offset, language, artist)
    fun browseAlbums(query: String, offset: Int, language: String, artist: String?, cursor: String?, source: String?): AlbumPage =
        browseAlbums(query, offset, language, artist, cursor)
    fun artistPhotoWorkspace(artistId: String): ArtistPhotoWorkspace = throw ApiFailure(Failure.REQUEST)
    fun artistPhotoCandidates(artistId: String, query: String? = null): List<ArtistPhotoCandidate> =
        throw ApiFailure(Failure.REQUEST)
    fun automaticArtistPhoto(artistId: String, expectedRevision: Long): ArtistPhotoAutomaticResult =
        throw ApiFailure(Failure.REQUEST)
    fun selectArtistPhoto(artistId: String, candidateId: String, expectedRevision: Long): ArtistPhotoWorkspace =
        throw ApiFailure(Failure.REQUEST)
    fun artistCoverById(id: String): String? = artist(id, 0, null).artist.coverUrl
    fun languageCounts(): Map<String, Int> = throw ApiFailure(Failure.REQUEST)
    fun languageCounts(includeUntagged: Boolean): Map<String, Int> = languageCounts()
    fun randomSongs(limit: Int = 20, exclude: List<String> = emptyList()): List<Song> = throw ApiFailure(Failure.REQUEST)
    fun spotlightArtist(exclude: List<String> = emptyList()): SpotlightArtist? = throw ApiFailure(Failure.REQUEST)
    fun playStats(limit: Int = 20, summaryOnly: Boolean = false): PlayStats = throw ApiFailure(Failure.REQUEST)
    fun playStats(limit: Int = 20, summaryOnly: Boolean = false, days: Int?): PlayStats =
        if (days == null) playStats(limit, summaryOnly) else throw ApiFailure(Failure.REQUEST)
    fun submitPlayEvents(events: List<PlayEvent>): PlayEventReceipt = throw ApiFailure(Failure.REQUEST)
    fun accountHistory(): AccountHistory = throw ApiFailure(Failure.REQUEST)
    fun removeAccountHistory(kind: HistoryKind, ids: List<String>?, expectedRevision: Long): AccountHistory =
        throw ApiFailure(Failure.REQUEST)

    fun imageSlot(purpose: String, targetId: String): ImageSlot = throw ApiFailure(Failure.REQUEST)
    fun uploadPlaylistCover(bytes: ByteArray): UserImage = throw ApiFailure(Failure.REQUEST)
    fun setPlaylistCover(id: String, imageId: String?, revision: Long): ImageSlot = throw ApiFailure(Failure.REQUEST)
    fun uploadAvatar(bytes: ByteArray): UserImage = throw ApiFailure(Failure.REQUEST)
    fun setAvatar(imageId: String?, revision: Long): ImageSlot = throw ApiFailure(Failure.REQUEST)
    fun updateDisplayName(displayName: String): Account = throw ApiFailure(Failure.REQUEST)
    fun discardUserImage(id: String): Unit = throw ApiFailure(Failure.REQUEST)
}

interface AccountApi : MusicApi {
    fun syncState(): AccountSyncState? = null
    fun getListeningPreferences(): ListeningPreferences? = null
    fun saveListeningPreference(change: ListeningPreferenceChange): Boolean = false
    fun getPlaybackCheckpoint(): PlaybackCheckpointDetail? = null
    fun savePlaybackCheckpoint(payload: PlaybackCheckpointPayload): PlaybackCheckpointSummary = throw ApiFailure(Failure.REQUEST)
    fun clearPlaybackCheckpoint(): Unit = throw ApiFailure(Failure.REQUEST)
    fun changePassword(current: String, replacement: String)
    fun logout()
    fun canManageSiteSettings(): Boolean = false
    fun readSiteSettings(): SiteSettingsStatus = throw ApiFailure(Failure.REQUEST)
}
