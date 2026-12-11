package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LibraryItemKind
import com.arcinks.flaretune.model.LibraryItemRef
import com.arcinks.flaretune.model.PersonalLibrary
import com.arcinks.flaretune.model.PlaylistDetail
import com.arcinks.flaretune.model.PlaylistMutationResult
import com.arcinks.flaretune.model.PlaylistShelf
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.PlaylistTarget
import com.arcinks.flaretune.model.PlaylistTargetResult
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.ClientUiState
import com.arcinks.flaretune.ui.PlaybackFeedbackKind
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

internal data class LibraryUpdate(
    val summary: PlaylistSummary? = null,
    val detail: PlaylistDetail? = null,
    val shelf: PlaylistShelf? = null,
    val deletedId: String? = null,
    val results: List<PlaylistTargetResult> = emptyList(),
    val complete: Boolean = true,
    val refreshRemote: Boolean = true,
    val personalLibrary: PersonalLibrary? = null,
)

/** Validates library commands before handing them to the ViewModel's account-scoped mutation pipeline. */
internal class LibraryEditActions(
    private val mutable: MutableStateFlow<ClientUiState>,
    private val current: () -> ActiveConnection?,
    private val online: (ActiveConnection) -> Boolean,
    private val emitPlaybackFeedback: (PlaybackFeedbackKind) -> Unit,
    private val mutate: (LibraryItemRef?, suspend (ActiveConnection) -> LibraryUpdate) -> Unit,
) {
    private var pendingCreate: Pair<Triple<String, String, List<String>>, String>? = null

    fun clearPendingCreate() {
        pendingCreate = null
    }

    private fun mutateLibrary(itemRef: LibraryItemRef? = null, operation: suspend (ActiveConnection) -> LibraryUpdate) =
        mutate(itemRef, operation)

    fun dismissLibraryMutationNotice() {
        if (mutable.value.libraryMutationBusy) return
        pendingCreate = null
        mutable.value = mutable.value.copy(libraryMutationNotice = null,
            libraryMutationConflict = false, libraryMutationResults = emptyList())
    }

    fun setLibraryItemSaved(ref: LibraryItemRef, saved: Boolean) {
        val library = mutable.value.personalLibrary ?: return
        if (ref.kind == LibraryItemKind.PLAYLIST || library.hasItem(ref) == saved) return
        mutateLibrary(itemRef = ref) {
            LibraryUpdate(personalLibrary = it.api.setLibraryItemSaved(ref, saved), refreshRemote = false)
        }
    }

    fun replacePersonalLibraryOrder(items: List<LibraryItemRef>, expectedRevision: Long) {
        val library = mutable.value.personalLibrary ?: return
        val original = library.items.map { it.ref }
        if (library.revision != expectedRevision || items == original ||
            items.size != original.size || items.toSet() != original.toSet()) return
        mutateLibrary {
            LibraryUpdate(personalLibrary = it.api.updatePersonalLibraryOrder(items.toList(), expectedRevision))
        }
    }

    fun replacePlaylistShelfOrder(ids: List<String>) {
        val shelf = mutable.value.playlistShelf ?: return
        val byId = shelf.items.associateBy { it.id }
        if (mutable.value.libraryMutationConflict || ids.size != byId.size || ids.toSet() != byId.keys) return
        mutateLibrary {
            val result = it.api.updatePlaylistShelf(ids.map { id -> byId.getValue(id) }, shelf.revision)
            LibraryUpdate(shelf = result.shelf, complete = result.outcome in setOf("applied", "noop"))
        }
    }

    private fun PlaylistMutationResult.update() = LibraryUpdate(playlist, detail, shelf,
        complete = outcome == "applied" || outcome == "noop")

    fun createPlaylist(name: String, description: String, songIds: List<String>) {
        if (current() == null || mutable.value.libraryMutationBusy) return
        val payload = Triple(name.trim(), description.trim(), songIds.distinct().toList())
        if (pendingCreate?.first != payload) pendingCreate = payload to UUID.randomUUID().toString()
        val key = pendingCreate!!.second
        mutateLibrary { connection ->
            connection.api.createPlaylist(payload.first, payload.second, payload.third, key).update()
        }
    }

    fun updatePlaylist(playlist: PlaylistSummary, name: String, description: String) {
        if (playlist.kind == "favorite") return
        mutateLibrary { it.api.updatePlaylist(playlist.id, playlist.revision, name, description).update() }
    }

    fun deletePlaylist(playlist: PlaylistSummary) {
        if (playlist.kind == "favorite") return
        mutateLibrary {
            val result = it.api.deletePlaylist(playlist.id, playlist.revision)
            val complete = result.outcome in setOf("applied", "noop")
            if (complete && result.deletedPlaylistId != playlist.id) throw ApiFailure(Failure.INVALID_RESPONSE)
            LibraryUpdate(shelf = result.shelf, deletedId = result.deletedPlaylistId.takeIf { complete }, complete = complete)
        }
    }

    fun toggleFavorite(song: Song) {
        val connection = current() ?: return
        if (!online(connection)) {
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK)
            return
        }
        val remove = song.id in mutable.value.favoriteSongIds
        val known = mutable.value.playlists.find { it.kind == "favorite" }
        mutateLibrary {
            val favorite = known ?: it.api.playlists().firstOrNull { row -> row.kind == "favorite" }
                ?: throw ApiFailure(Failure.INVALID_RESPONSE)
            if (remove) it.api.removePlaylistSong(favorite.id, song.id, favorite.revision).update()
            else {
                val result = it.api.addPlaylistSongs(listOf(PlaylistTarget(favorite.id, favorite.revision)), listOf(song.id))
                LibraryUpdate(results = result.results, complete = result.outcome in setOf("applied", "noop"))
            }
        }
    }

    fun addFavorites(songs: List<Song>) {
        val connection = current() ?: return
        if (!online(connection)) {
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK)
            return
        }
        val ids = songs.map { it.id }.distinct()
        if (ids.isEmpty() || mutable.value.libraryMutationBusy) return
        val snapshot = mutable.value
        val toAdd = ids.filterNot { it in snapshot.favoriteSongIds }
        if (toAdd.isEmpty()) {
            mutable.value = snapshot.copy(
                libraryMutationNotice = null,
                libraryMutationVersion = snapshot.libraryMutationVersion + 1,
            )
            emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITED_BATCH)
            return
        }
        val known = snapshot.playlists.find { it.kind == "favorite" }
        mutateLibrary { owner ->
            var favorite = known ?: owner.api.playlists().firstOrNull { row -> row.kind == "favorite" }
                ?: throw ApiFailure(Failure.INVALID_RESPONSE)
            var lastResults = emptyList<PlaylistTargetResult>()
            var allComplete = true
            for (batch in toAdd.chunked(100)) {
                val result = owner.api.addPlaylistSongs(listOf(PlaylistTarget(favorite.id, favorite.revision)), batch)
                lastResults = result.results
                if (result.outcome !in setOf("applied", "noop")) {
                    allComplete = false
                    break
                }
                val nextRevision = result.results.firstOrNull { it.playlistId == favorite.id }?.revision
                if (nextRevision != null) {
                    favorite = favorite.copy(revision = nextRevision)
                } else if (toAdd.size > 100) {
                    favorite = owner.api.playlist(favorite.id).playlist
                }
            }
            if (allComplete) emitPlaybackFeedback(PlaybackFeedbackKind.FAVORITED_BATCH)
            LibraryUpdate(results = lastResults, complete = allComplete)
        }
    }

    fun addPlaylistSongs(playlistIds: List<String>, songIds: List<String>) {
        val ids = playlistIds.distinct()
        val songs = songIds.distinct()
        if (ids.isEmpty() || songs.isEmpty() || songs.size > 100 || ids.size * songs.size > 500) return
        val summaries = mutable.value.playlists.associateBy { it.id }
        val targets = ids.map { id -> summaries[id]?.let { PlaylistTarget(id, it.revision) } ?: return }
        mutateLibrary {
            val result = it.api.addPlaylistSongs(targets, songs)
            LibraryUpdate(results = result.results, complete = result.outcome in setOf("applied", "noop"))
        }
    }

    fun removePlaylistSong(playlistId: String, songId: String) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        if (selected.id != playlistId || selected.kind == "favorite" || snapshot.playlistLoading ||
            snapshot.playlistNotice != null || snapshot.selectedPlaylistEntries.none { it.song.id == songId }
        ) return
        mutateLibrary { it.api.removePlaylistSong(playlistId, songId, selected.revision).update() }
    }

    fun removePlaylistSongs(songIds: List<String>) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        if (snapshot.playlistLoading || snapshot.playlistNotice != null) return
        val remove = songIds.toSet()
        val ids = snapshot.selectedPlaylistEntries.map { it.song.id }.filterNot { it in remove }
        mutateLibrary { it.api.replacePlaylistSongs(selected.id, ids, selected.revision).update() }
    }

    fun replacePlaylistOrder(songIds: List<String>) {
        val snapshot = mutable.value
        val selected = snapshot.selectedPlaylist ?: return
        val currentIds = snapshot.selectedPlaylistEntries.map { it.song.id }
        if (snapshot.playlistLoading || snapshot.playlistNotice != null || snapshot.libraryMutationConflict ||
            songIds.size != currentIds.size || songIds.toSet().size != songIds.size ||
            songIds.toSet() != currentIds.toSet()) return
        mutateLibrary { it.api.replacePlaylistSongs(selected.id, songIds.toList(), selected.revision).update() }
    }

    fun movePlaylistShelf(fromIndex: Int, toIndex: Int) {
        val shelf = mutable.value.playlistShelf ?: return
        if (fromIndex !in shelf.items.indices || toIndex !in shelf.items.indices || fromIndex == toIndex) return
        val items = shelf.items.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
        mutateLibrary {
            val result = it.api.updatePlaylistShelf(items, shelf.revision)
            LibraryUpdate(shelf = result.shelf, complete = result.outcome in setOf("applied", "noop"))
        }
    }
}
