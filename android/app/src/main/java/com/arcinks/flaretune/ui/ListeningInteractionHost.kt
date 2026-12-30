package com.arcinks.flaretune.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.*
import java.util.Locale

internal sealed interface SongMenuSource {
    /** Feed or search results: "Play" inserts the track right after the current one (插播). */
    data class Feed(val fromSearch: Boolean = false) : SongMenuSource
    /** The track currently shown in the player bar. */
    data object Player : SongMenuSource
    /** Playlist detail: "Play" follows the visible (filtered or sorted) playlist order. */
    data class Playlist(
        val id: String,
        val orderedSongs: List<Song>? = null,
        val index: Int = -1,
    ) : SongMenuSource
    data object History : SongMenuSource
    data class Queue(val index: Int, val orderedSongs: List<Song>) : SongMenuSource
    /** Collection-like lists (album, artist, favorites, all songs, rankings): "Play" replaces the queue. */
    data class Collection(
        val origin: ListeningOrigin? = null,
        val orderedSongs: List<Song> = emptyList(),
        val index: Int = -1,
    ) : SongMenuSource
}

private data class SongMenuTarget(val song: Song, val source: SongMenuSource)
private data class PlaylistMenuTarget(
    val playlist: PlaylistSummary,
    val viewIds: List<String>? = null,
    val sources: List<String> = emptyList(),
    val selectedSource: String = "",
    val onSelectSource: ((String) -> Unit)? = null,
)

private fun ClientUiState.interactionOwner(): String = navigationIdentity ?: instanceUrl + "\n" + username

private fun ClientUiState.canRemovePlaylistSong(playlistId: String, songId: String): Boolean =
    selectedPlaylist?.let { it.id == playlistId && it.kind != "favorite" } == true &&
        !playlistLoading && playlistNotice == null && selectedPlaylistEntries.any { it.song.id == songId }

/** One action surface for rows, shelves, the queue and the full-screen player. */
internal data class ListeningInteractions(
    val song: (Song) -> Unit,
    val songInContext: (Song, SongMenuSource) -> Unit = { track, _ -> song(track) },
    val createPlaylist: (List<String>) -> Unit,
    val saveQueueAsPlaylist: (List<Song>, String) -> Unit = { songs, _ -> createPlaylist(extractSaveablePlaylistTrackIds(songs)) },
    val addToPlaylists: (List<Song>) -> Unit,
    val playlist: (PlaylistSummary) -> Unit,
    val artists: () -> Unit,
    val albums: (String) -> Unit,
    val statistics: () -> Unit,
    val clearHistory: () -> Unit,
    val clearQueue: () -> Unit,
    val feedback: (String) -> Unit = {},
    val pendingPlaylistMultiSelect: State<Pair<String, Long>?> = mutableStateOf(null),
    val requestPlaylistMultiSelect: (PlaylistSummary) -> Unit = {},
    val clearPendingPlaylistMultiSelect: () -> Unit = {},
    val batchAddToPlaylists: (List<Song>, () -> Unit) -> Unit = { songs, _ -> addToPlaylists(songs) },
    val removeSongsFromPlaylist: (List<Song>, () -> Unit) -> Unit = { _, _ -> },
    val removeSongsFromFavorites: (List<Song>, () -> Unit) -> Unit = { _, _ -> },
    val playlistView: (
        PlaylistSummary,
        List<PlaylistSong>,
        List<String>,
        String,
        ((String) -> Unit)?,
    ) -> Unit = { target, _, _, _, _ -> playlist(target) },
    val removeHistoryEntry: (String, () -> Unit) -> Unit = { _, remove -> remove() },
)
internal val LocalListeningInteractions = staticCompositionLocalOf<ListeningInteractions?> { null }

internal fun listeningArtistNames(raw: String): List<String> = raw
    .replace(Regex("\\s+(feat\\.?|ft\\.?|featuring|with|vs\\.?|v\\.s\\.?|x)\\s+", RegexOption.IGNORE_CASE), " / ")
    .replace(Regex("[&,;、•·\\\\|]"), " / ").split('/')
    .map(String::trim).filter { Regex("[\\p{L}\\p{N}]").containsMatchIn(it) }
    .distinctBy { it.lowercase(Locale.ROOT) }

private enum class ListeningConfirmation { DELETE_PLAYLIST, CLEAR_HISTORY, CLEAR_QUEUE, REMOVE_SONG, REMOVE_SONGS, REMOVE_FAVORITES }

internal class PlaylistCoverPickerViewModel : ViewModel() {
    data class Selection(val owner: String, val playlistId: String, val uri: Uri)

    var selection by mutableStateOf<Selection?>(null)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningInteractionHost(
    state: ClientUiState,
    actions: ClientActions,
    imageLoader: ImageLoader?,
    onNavigateToContent: () -> Unit = {},
    onOpenLyricTimeline: ((Song) -> Unit)? = null,
    onOpenLyricWorkbench: ((Song) -> Unit)? = null,
    onFeedback: (String) -> Unit = {},
    playerOrientationLabel: Int? = null,
    onTogglePlayerOrientation: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    var song by remember { mutableStateOf<SongMenuTarget?>(null) }
    var editingSong by remember { mutableStateOf<Song?>(null) }
    val owner = state.interactionOwner()
    var playerSleepTimerOpen by remember(owner, state.screen) { mutableStateOf(false) }
    var targetSongs by remember { mutableStateOf<List<Song>?>(null) }
    var playlistOptions by remember { mutableStateOf<PlaylistMenuTarget?>(null) }
    var formOpen by remember { mutableStateOf(false) }
    var formPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var initialIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var initialDraftName by remember { mutableStateOf("") }
    var draftSubmitFeedback by remember { mutableStateOf<String?>(null) }
    var pickerTarget by remember { mutableStateOf<PlaylistSummary?>(null) }
    var waitingPickerId by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf<ListeningConfirmation?>(null) }
    var confirmingPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var confirmingSong by remember { mutableStateOf<SongMenuTarget?>(null) }
    var confirmingSongs by remember { mutableStateOf<List<Song>>(emptyList()) }
    var onBatchRemoveSuccess by remember { mutableStateOf<(() -> Unit)?>(null) }
    var onBatchAddSuccess by remember { mutableStateOf<(() -> Unit)?>(null) }
    val pendingPlaylistMultiSelectState = remember { mutableStateOf<Pair<String, Long>?>(null) }
    var multiSelectNonce by remember { mutableLongStateOf(0L) }
    var artistChoices by remember { mutableStateOf<List<Artist>>(emptyList()) }
    var artistsOpen by remember { mutableStateOf(false) }
    var albumsOpen by remember { mutableStateOf(false) }
    var submittedVersion by remember { mutableStateOf<Long?>(null) }
    var keepSheetOpenAfterMutation by remember { mutableStateOf(false) }
    var pendingFeedback by remember { mutableStateOf<String?>(null) }
    var coverTargetOwner by rememberSaveable { mutableStateOf<String?>(null) }
    var coverTargetPlaylistId by rememberSaveable { mutableStateOf<String?>(null) }
    val coverSelection = viewModel<PlaylistCoverPickerViewModel>()
    var coverAccountResolved by remember { mutableStateOf(state.screen != ClientScreen.RESTORING) }
    val songActionsDismiss = remember { FlareSheetDismissHandle() }
    val targetDismiss = remember { FlareSheetDismissHandle() }
    val playlistOptionsDismiss = remember { FlareSheetDismissHandle() }
    val pickerDismiss = remember { FlareSheetDismissHandle() }
    val draftDialogDismiss = remember { FlareSheetDismissHandle() }
    val confirmDialogDismiss = remember { FlareSheetDismissHandle() }
    val latestState by rememberUpdatedState(state)

    fun closeEditors() {
        song = null; targetSongs = null; playlistOptions = null; formOpen = false
        formPlaylist = null; initialIds = emptyList(); initialDraftName = ""; draftSubmitFeedback = null
        pickerTarget = null; waitingPickerId = null; confirm = null; confirmingPlaylist = null; confirmingSong = null
        confirmingSongs = emptyList(); onBatchRemoveSuccess = null; onBatchAddSuccess = null
        submittedVersion = null; keepSheetOpenAfterMutation = false; pendingFeedback = null
        actions.closePlaylistSongPicker()
    }
    fun closeEditorsAnimated() {
        val handles = listOfNotNull(
            song?.let { songActionsDismiss },
            targetSongs?.let { targetDismiss },
            playlistOptions?.let { playlistOptionsDismiss },
            pickerTarget?.let { pickerDismiss },
            if (formOpen) draftDialogDismiss else null,
            confirm?.let { confirmDialogDismiss },
        )
        val activeHandle = handles.lastOrNull { it.dismissWithAction != null }
        if (activeHandle != null) {
            activeHandle.dismiss { closeEditors() }
        } else {
            closeEditors()
        }
    }
    fun submit(
        keepSheetOpen: Boolean = false,
        feedback: String? = null,
        work: () -> Unit,
    ) {
        if (latestState.libraryMutationBusy) return
        submittedVersion = latestState.libraryMutationVersion
        keepSheetOpenAfterMutation = keepSheetOpen
        pendingFeedback = feedback
        work()
    }
    fun beginIntent() {
        actions.dismissLibraryMutationNotice()
        submittedVersion = null
        keepSheetOpenAfterMutation = false
        pendingFeedback = null
    }
    fun openSongPicker(target: PlaylistSummary) {
        beginIntent()
        val current = latestState
        if (current.selectedPlaylist?.id == target.id && !current.playlistLoading && current.playlistNotice == null) {
            pickerTarget = current.selectedPlaylist
            actions.searchPlaylistSongs("")
        } else {
            waitingPickerId = target.id
            actions.openPlaylist(target)
        }
    }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        val targetOwner = coverTargetOwner
        val targetId = coverTargetPlaylistId
        // Keep only outstanding launches in saved state. A delivered URI is process-local.
        coverTargetPlaylistId = null
        coverTargetOwner = null
        if (uri != null && targetOwner != null && targetId != null) {
            coverSelection.selection = PlaylistCoverPickerViewModel.Selection(targetOwner, targetId, uri)
        }
    }
    val pickedCover = coverSelection.selection
    val coverPlaylist = state.playlists.firstOrNull { it.id == pickedCover?.playlistId }
        ?: state.selectedPlaylist?.takeIf { it.id == pickedCover?.playlistId && it.name.isNotBlank() }
    LaunchedEffect(state.screen, owner, coverPlaylist, pickedCover, state.libraryMutationBusy) {
        // Only initial restoration can inherit a picker request from a prior Activity.
        if (state.screen == ClientScreen.RESTORING && !coverAccountResolved) return@LaunchedEffect
        coverAccountResolved = true
        if (state.screen != ClientScreen.LIBRARY || coverTargetOwner != owner) {
            // Reserve the launcher until its result arrives, even after invalidating the target.
            coverTargetPlaylistId = null
        }
        if (state.screen != ClientScreen.LIBRARY || pickedCover == null || pickedCover.owner != owner) {
            coverSelection.selection = null
            return@LaunchedEffect
        }

        val playlist = coverPlaylist ?: return@LaunchedEffect
        if (state.libraryMutationBusy) return@LaunchedEffect
        coverSelection.selection = null
        if (playlist.kind != "favorite") {
            submit { actions.setPlaylistCoverForOwner(playlist, pickedCover.uri.toString(), pickedCover.owner) }
        }
    }
    LaunchedEffect(state.screen, owner) {
        closeEditors()
        artistChoices = emptyList()
        artistsOpen = false; albumsOpen = false
    }
    LaunchedEffect(state.libraryMutationVersion, state.libraryMutationBusy, state.libraryMutationNotice,
        state.libraryMutationConflict) {
        val previous = submittedVersion
        if (previous != null && !state.libraryMutationBusy &&
            (state.libraryMutationNotice != null || state.libraryMutationConflict)) {
            submittedVersion = null
            pendingFeedback = null
            keepSheetOpenAfterMutation = false
        } else if (previous != null && state.libraryMutationVersion > previous) {
            val feedbackText = pendingFeedback
            val keepOpen = keepSheetOpenAfterMutation
            val removeCallback = onBatchRemoveSuccess
            val addCallback = onBatchAddSuccess
            pendingFeedback = null
            keepSheetOpenAfterMutation = false
            submittedVersion = null
            onBatchRemoveSuccess = null
            onBatchAddSuccess = null
            if (!keepOpen) {
                closeEditorsAnimated()
            }
            removeCallback?.invoke()
            addCallback?.invoke()
            if (feedbackText != null) onFeedback(feedbackText)
        }
    }
    LaunchedEffect(state.selectedPlaylist?.id, state.playlistLoading, state.selectedPlaylistEntries, waitingPickerId) {
        if (pickerTarget != null && pickerTarget?.id != state.selectedPlaylist?.id) {
            pickerTarget = null; actions.closePlaylistSongPicker()
        }
        if (waitingPickerId == state.selectedPlaylist?.id && waitingPickerId != null && !state.playlistLoading && state.playlistNotice == null) {
            pickerTarget = state.selectedPlaylist; waitingPickerId = null
            actions.searchPlaylistSongs("")
        } else if (state.selectedPlaylist == null && !state.playlistLoading) {
            waitingPickerId = null
        }
    }
    val latestFeedback by rememberUpdatedState(onFeedback)
    val noSaveableQueueTracksText = stringResource(R.string.ft_queue_save_no_tracks)
    val queueSavedFeedbackText = stringResource(R.string.ft_feedback_queue_saved_playlist)
    val interactions = remember(actions, owner, noSaveableQueueTracksText, queueSavedFeedbackText) {
        ListeningInteractions(
            song = { beginIntent(); song = SongMenuTarget(it, SongMenuSource.Feed()) },
            songInContext = { track, source -> beginIntent(); song = SongMenuTarget(track, source) },
            createPlaylist = { ids -> beginIntent(); initialIds = ids; initialDraftName = ""; draftSubmitFeedback = null; formPlaylist = null; formOpen = true },
            saveQueueAsPlaylist = { songs, defaultName ->
                val saveable = extractSaveablePlaylistTrackIds(songs)
                if (saveable.isEmpty()) {
                    latestFeedback(noSaveableQueueTracksText)
                } else if (!latestState.libraryMutationBusy) {
                    beginIntent()
                    initialIds = saveable
                    initialDraftName = truncateToCodePoints(defaultName.trim(), MAX_PLAYLIST_NAME_CODE_POINTS)
                    draftSubmitFeedback = queueSavedFeedbackText
                    formPlaylist = null
                    formOpen = true
                }
            },
            addToPlaylists = { songs -> beginIntent(); onBatchAddSuccess = null; targetSongs = songs.distinctBy { it.id } },
            batchAddToPlaylists = { songs, onAdded ->
                if (songs.isNotEmpty() && !latestState.libraryMutationBusy) {
                    beginIntent()
                    onBatchAddSuccess = onAdded
                    targetSongs = songs.distinctBy { it.id }
                }
            },
            playlist = { beginIntent(); playlistOptions = PlaylistMenuTarget(it) },
            playlistView = { target, entries, sources, selectedSource, onSelectSource ->
                beginIntent()
                playlistOptions = PlaylistMenuTarget(target, entries.map { it.song.id }, sources, selectedSource, onSelectSource)
            },
            artists = { artistsOpen = true; actions.refreshArtists() },
            albums = { query -> albumsOpen = true; actions.searchAlbums(query) },
            statistics = { actions.refreshPlayStats() },
            clearHistory = { beginIntent(); confirm = ListeningConfirmation.CLEAR_HISTORY },
            removeHistoryEntry = { feedback, remove ->
                beginIntent()
                submit(feedback = feedback, work = remove)
            },
            clearQueue = { confirm = ListeningConfirmation.CLEAR_QUEUE },
            feedback = { message -> latestFeedback(message) },
            pendingPlaylistMultiSelect = pendingPlaylistMultiSelectState,
            requestPlaylistMultiSelect = { target ->
                onNavigateToContent()
                if (latestState.selectedPlaylist?.id != target.id) {
                    actions.openPlaylist(target)
                }
                pendingPlaylistMultiSelectState.value = target.id to (++multiSelectNonce)
            },
            clearPendingPlaylistMultiSelect = { pendingPlaylistMultiSelectState.value = null },
            removeSongsFromPlaylist = { songsToRemove, onRemoved ->
                if (songsToRemove.isNotEmpty() && !latestState.libraryMutationBusy) {
                    beginIntent()
                    confirmingPlaylist = latestState.selectedPlaylist
                    confirmingSongs = songsToRemove
                    onBatchRemoveSuccess = onRemoved
                    confirm = ListeningConfirmation.REMOVE_SONGS
                }
            },
            removeSongsFromFavorites = { songsToRemove, onRemoved ->
                if (songsToRemove.isNotEmpty() && !latestState.libraryMutationBusy) {
                    beginIntent()
                    confirmingPlaylist = latestState.selectedPlaylist
                    confirmingSongs = songsToRemove
                    onBatchRemoveSuccess = onRemoved
                    confirm = ListeningConfirmation.REMOVE_FAVORITES
                }
            },
        )
    }
    CompositionLocalProvider(
        LocalListeningInteractions provides interactions,
    ) { content() }
    if (state.screen != ClientScreen.LIBRARY) return

    song?.let { target ->
        val selected = target.song
        val online = true
        val playlistId = (target.source as? SongMenuSource.Playlist)?.id
        val playable = selected.takeIf { it.canPlay || (it.availability.isAvailable && it.capabilities.stream) }
        val relatedArtists = selected.relatedArtists().filter { it.id != null }
        val relatedAlbum = selected.relatedAlbum()
        val current = state.playback.current
        val isCurrentRecording = current?.id == selected.id && current.recordingVersion == selected.recordingVersion
        val fromPlayer = target.source == SongMenuSource.Player
        fun openLyricTool(open: (Song) -> Unit) {
            songActionsDismiss.dismiss {
                song = null
                latestState.playback.current?.takeIf {
                    it.id == selected.id && it.recordingVersion == selected.recordingVersion
                }?.let(open)
            }
        }
        val lyricTools = if (fromPlayer && isCurrentRecording) {
            val refreshed = stringResource(R.string.ft_lyric_management_refreshed)
            val replaced = stringResource(R.string.ft_lyric_management_replaced)
            SongLyricTools(
                refresh = { actions.refreshPublishedLyrics(selected) },
                rescrape = { actions.rescrapeLyrics(selected) },
                onOpenWorkbench = onOpenLyricWorkbench?.let { open -> { openLyricTool(open) } },
                onComplete = { replacement ->
                    songActionsDismiss.dismiss {
                        song = null
                        onFeedback(if (replacement) replaced else refreshed)
                    }
                },
            )
        } else null
        val removeLabel = when (val source = target.source) {
            is SongMenuSource.Playlist -> R.string.ft_library_remove_song.takeIf {
                state.canRemovePlaylistSong(source.id, selected.id)
            }
            SongMenuSource.History -> R.string.ft_listening_remove_history.takeIf {
                state.playHistory.any { it.id == selected.id }
            }
            is SongMenuSource.Queue -> R.string.ft_queue_remove_song.takeIf {
                state.playback.queue == source.orderedSongs && source.orderedSongs.getOrNull(source.index) == selected
            }
            else -> null
        }
        val historyRemovedFeedback = stringResource(R.string.ft_feedback_history_removed)
        val isFavorite = selected.id in state.favoriteSongIds
        val favoriteFeedback = stringResource(
            if (isFavorite) R.string.ft_feedback_unfavorited else R.string.ft_feedback_favorited,
        )
        val playNextFeedback = stringResource(R.string.ft_feedback_play_next)
        val context = LocalContext.current
        val copiedFeedback = stringResource(R.string.ft_feedback_song_info_copied)
        val copiedIdFeedback = stringResource(R.string.ft_song_action_id_copied)
        SongActionsSheet(
            song = selected, favorite = isFavorite,
            busy = state.libraryMutationBusy, notice = state.libraryMutationNotice,
            onPlay = {
                playable?.let { item ->
                    when (val source = target.source) {
                        is SongMenuSource.Queue ->
                            if (state.playback.queue == source.orderedSongs) actions.selectQueueItem(source.index)
                        is SongMenuSource.Collection ->
                            if (source.index in source.orderedSongs.indices) {
                                actions.playCollectionSongs(source.origin, source.orderedSongs, source.index)
                            }
                        is SongMenuSource.Playlist -> {
                            val ordered = source.orderedSongs
                            if (ordered != null && source.index in ordered.indices) {
                                actions.playPlaylistSongs(source.id, ordered, source.index)
                            } else {
                                actions.playPlaylistSong(source.id, item)
                            }
                        }
                        SongMenuSource.History -> actions.playHistorySong(item)
                        is SongMenuSource.Feed -> actions.playFromDiscovery(item, emptyList(), source.fromSearch)
                        SongMenuSource.Player -> actions.playSingleAsNext(item)
                    }
                    songActionsDismiss.dismiss { song = null }
                }
            },
            onToggleFavorite = {
                submit(keepSheetOpen = true, feedback = favoriteFeedback) { actions.toggleFavorite(selected) }
            },
            onPlayNext = {
                playable?.let { item ->
                    if (playlistId != null) actions.enqueuePlaylistSongs(playlistId, listOf(item), next = true)
                    else {
                        actions.playNext(item)
                        onFeedback(playNextFeedback)
                    }
                    songActionsDismiss.dismiss { song = null }
                }
            },
            onAddToPlaylist = {
                songActionsDismiss.dismiss {
                    song = null
                    targetSongs = listOf(selected)
                    beginIntent()
                }
            },
            onArtist = {
                songActionsDismiss.dismiss {
                    song = null
                    if (relatedArtists.size == 1) {
                        onNavigateToContent()
                        actions.openArtist(relatedArtists.single())
                    } else if (relatedArtists.isNotEmpty()) {
                        artistChoices = relatedArtists
                    }
                }
            },
            onSelectArtist = { chosen ->
                songActionsDismiss.dismiss {
                    song = null
                    onNavigateToContent()
                    actions.openArtist(chosen)
                }
            },
            onAlbum = {
                songActionsDismiss.dismiss {
                    song = null
                    relatedAlbum?.let {
                        onNavigateToContent()
                        actions.openAlbum(it)
                    }
                }
            },
            onDismiss = { if (!state.libraryMutationBusy) song = null },
            lyricTools = lyricTools,
            onAdjustTimeline = run {
                val lyricState by rememberLyricState()
                if (online && isCurrentRecording && onOpenLyricTimeline != null &&
                    lyricState.songId == selected.id && lyricState.status == LyricStatus.READY &&
                    lyricState.syncMode in setOf("line", "word")
                ) {
                    { openLyricTool(onOpenLyricTimeline) }
                } else null
            },
            removeLabel = removeLabel,
            onRemoveFromPlaylist = removeLabel?.let {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        when (val source = target.source) {
                            is SongMenuSource.Playlist -> if (latestState.canRemovePlaylistSong(source.id, selected.id)) {
                                confirmingSong = target
                                beginIntent()
                                confirm = ListeningConfirmation.REMOVE_SONG
                            }
                            SongMenuSource.History -> interactions.removeHistoryEntry(historyRemovedFeedback) {
                                actions.removeHistory(selected.id)
                            }
                            is SongMenuSource.Queue -> if (latestState.playback.queue == source.orderedSongs) {
                                actions.removeQueueItemIfUnchanged(source.index, source.orderedSongs)
                            }
                            else -> Unit
                        }
                    }
                }
            },
            artistAvailable = relatedArtists.isNotEmpty(),
            albumAvailable = relatedAlbum != null,
            onCopyInfo = {
                copySongInfoToClipboard(context, selected)
                onFeedback(copiedFeedback)
                songActionsDismiss.dismiss { song = null }
            },
            onCopyId = {
                if (copySongIdToClipboard(context, selected)) {
                    onFeedback(copiedIdFeedback)
                    songActionsDismiss.dismiss { song = null }
                }
            },
            onEditSongInfo = if (state.isAdmin && state.canAdminEditSong(selected)) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        editingSong = selected
                    }
                }
            } else null,
            onOpenSleepTimer = if (fromPlayer && isCurrentRecording) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        playerSleepTimerOpen = true
                    }
                }
            } else null,
            dismissHandle = songActionsDismiss,
            online = online,
            localPlayable = playable != null,
            playerOrientationLabel = if (fromPlayer && isCurrentRecording) playerOrientationLabel else null,
            onTogglePlayerOrientation = if (fromPlayer && isCurrentRecording && onTogglePlayerOrientation != null) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        onTogglePlayerOrientation()
                    }
                }
            } else null,
        )
    }
    if (playerSleepTimerOpen) {
        SleepTimerSheet(actions, state.playback.current != null, { playerSleepTimerOpen = false })
    }
    editingSong?.let { trackToEdit ->
        val songSavedFeedback = stringResource(R.string.ft_catalog_song_info_saved)
        EditSongInfoDialog(
            song = trackToEdit,
            actions = actions,
            loader = imageLoader,
            onSaved = { onFeedback(songSavedFeedback) },
            onDismiss = { editingSong = null },
        )
    }
    targetSongs?.let { selected ->
        PlaylistTargetSheet(
            songCount = selected.size, playlists = state.playlists, busy = state.libraryMutationBusy,
            notice = state.libraryMutationNotice, conflict = state.libraryMutationConflict,
            onSubmit = { ids -> submit { actions.addPlaylistSongs(ids, selected.map { it.id }) } },
            onCreate = {
                targetDismiss.dismiss {
                    initialIds = selected.map { it.id }
                    initialDraftName = ""
                    draftSubmitFeedback = null
                    targetSongs = null
                    formPlaylist = null
                    formOpen = true
                    beginIntent()
                }
            },
            onDismiss = { if (!state.libraryMutationBusy) { targetSongs = null; onBatchAddSuccess = null } },
            results = state.libraryMutationResults,
            dismissHandle = targetDismiss,
        )
    }
    if (formOpen) PlaylistDraftDialog(
        playlist = formPlaylist, initialName = initialDraftName, busy = state.libraryMutationBusy,
        notice = state.libraryMutationNotice, conflict = state.libraryMutationConflict,
        onSubmit = { name, description ->
            submit(feedback = draftSubmitFeedback) {
                val target = formPlaylist
                if (target == null) actions.createPlaylist(name, description, initialIds)
                else actions.updatePlaylist(target, name, description)
            }
        },
        onDismiss = { if (!state.libraryMutationBusy) { formOpen = false; initialDraftName = ""; draftSubmitFeedback = null; onBatchAddSuccess = null } },
        dismissHandle = draftDialogDismiss,
    )
    playlistOptions?.let { options ->
        val target = options.playlist
        val detailTarget = state.selectedPlaylist?.takeIf { it.id == target.id }
        val detailTracks = if (options.viewIds != null) {
            val byId = state.selectedPlaylistEntries.takeIf { detailTarget != null }.orEmpty().associateBy { it.song.id }
            options.viewIds.mapNotNull(byId::get)
        } else state.selectedPlaylistEntries.takeIf { detailTarget != null }
        val latestTarget = detailTarget
            ?: state.playlists.firstOrNull { it.id == target.id }
            ?: target
        val viewSongs = detailTracks.orEmpty().filter { it.canPlay }.map { it.song }
        PlaylistActionsSheet(
            playlist = latestTarget,
            loader = imageLoader,
            busy = state.libraryMutationBusy,
            detailTracks = detailTracks,
            detailLoading = detailTarget != null && state.playlistLoading,
            resolveTracksOnPlayback = false,
            sortSelected = if (detailTracks != null) state.playlistSongSort else null,
            onSelectSort = if (detailTracks != null) {
                { mode ->
                    actions.selectPlaylistSongSort(mode)
                    playlistOptionsDismiss.dismiss { playlistOptions = null }
                }
            } else null,
            sources = options.sources,
            selectedSource = options.selectedSource,
            onSelectSource = options.onSelectSource?.let { callback ->
                { next ->
                    callback(next)
                    playlistOptionsDismiss.dismiss { playlistOptions = null }
                }
            },
            onPlayAll = {
                // The detail menu's play/shuffle follow the current source/search/sort view,
                // while the library shelf menu still plays the complete playlist.
                if (options.viewIds != null) {
                    if (viewSongs.isNotEmpty()) actions.playPlaylistView(latestTarget, viewSongs)
                } else actions.playPlaylist(latestTarget)
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onShuffle = {
                if (options.viewIds != null) {
                    if (viewSongs.isNotEmpty()) actions.playPlaylistView(latestTarget, viewSongs, shuffle = true)
                } else actions.playPlaylist(latestTarget, true)
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onEnqueue = {
                if (options.viewIds == null) {
                    actions.enqueuePlaylist(latestTarget)
                } else {
                    if (viewSongs.isNotEmpty()) actions.enqueuePlaylistSongs(target.id, viewSongs)
                }
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onAddSongs = {
                playlistOptionsDismiss.dismiss {
                    playlistOptions = null
                    openSongPicker(latestTarget)
                }
            },
            onMultiSelect = {
                playlistOptionsDismiss.dismiss {
                    playlistOptions = null
                    interactions.requestPlaylistMultiSelect(latestTarget)
                }
            },
            onEditInfo = if (latestTarget.kind != "favorite") {
                {
                    playlistOptionsDismiss.dismiss {
                        formPlaylist = latestTarget
                        formOpen = true
                        playlistOptions = null
                    }
                }
            } else null,
            onChangeCover = if (latestTarget.kind != "favorite") {
                {
                    if (coverTargetOwner == null) {
                        coverSelection.selection = null
                        coverTargetOwner = owner
                        coverTargetPlaylistId = latestTarget.id
                        playlistOptionsDismiss.dismiss {
                            playlistOptions = null
                            coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        }
                    }
                }
            } else null,
            onResetCover = if (latestTarget.kind != "favorite" && latestTarget.customCoverUrl != null) {
                { submit { actions.clearPlaylistCover(latestTarget) } }
            } else null,
            onDelete = if (latestTarget.kind != "favorite") {
                {
                    playlistOptionsDismiss.dismiss {
                        confirmingPlaylist = latestTarget
                        playlistOptions = null
                        confirm = ListeningConfirmation.DELETE_PLAYLIST
                    }
                }
            } else null,
            onDismiss = { if (!state.libraryMutationBusy) playlistOptions = null },
            dismissHandle = playlistOptionsDismiss,
        )
    }
    pickerTarget?.let { target ->
        PlaylistSongPickerSheet(state, actions, imageLoader,
            onSubmit = { ids -> submit { actions.addPlaylistSongs(listOf(target.id), ids) } },
            onDismiss = { if (!state.libraryMutationBusy) { pickerTarget = null; actions.closePlaylistSongPicker() } },
            dismissHandle = pickerDismiss,
        )
    }
    confirm?.let { operation ->
        val removedFeedbackText = stringResource(R.string.ft_feedback_removed_playlist_songs)
        val removedFavoritesFeedback = stringResource(R.string.ft_feedback_removed_favorites)
        val title = stringResource(when (operation) {
            ListeningConfirmation.DELETE_PLAYLIST -> R.string.ft_listening_delete_playlist
            ListeningConfirmation.CLEAR_HISTORY -> R.string.ft_listening_clear_history
            ListeningConfirmation.CLEAR_QUEUE -> R.string.ft_listening_clear_queue
            ListeningConfirmation.REMOVE_SONG -> R.string.ft_listening_remove_song
            ListeningConfirmation.REMOVE_SONGS -> R.string.ft_listening_remove_song
            ListeningConfirmation.REMOVE_FAVORITES -> R.string.ft_batch_dock_unfavorite
        })
        FlareAlertDialog(
            onDismissRequest = { if (!state.libraryMutationBusy) { confirm = null; onBatchRemoveSuccess = null } },
            dismissOnBackPress = !state.libraryMutationBusy,
            dismissOnClickOutside = !state.libraryMutationBusy,
            dismissHandle = confirmDialogDismiss,
            title = { Text(title) }, text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(when (operation) {
                        ListeningConfirmation.DELETE_PLAYLIST -> stringResource(R.string.ft_listening_delete_message, confirmingPlaylist?.name.orEmpty())
                        ListeningConfirmation.CLEAR_HISTORY -> stringResource(if (state.accountHistorySynced)
                            R.string.ft_listening_clear_account_history_message else R.string.ft_listening_clear_history_message)
                        ListeningConfirmation.CLEAR_QUEUE -> stringResource(R.string.ft_listening_clear_queue_message)
                        ListeningConfirmation.REMOVE_SONG -> stringResource(R.string.ft_listening_remove_message, confirmingSong?.song?.title.orEmpty())
                        ListeningConfirmation.REMOVE_SONGS -> pluralStringResource(R.plurals.ft_listening_remove_songs_message, confirmingSongs.size, confirmingSongs.size)
                        ListeningConfirmation.REMOVE_FAVORITES -> pluralStringResource(R.plurals.ft_listening_remove_favorites_message, confirmingSongs.size, confirmingSongs.size)
                    })
                    state.libraryMutationNotice?.let { Notice(it) }
                }
            }, dismissButton = {
                TextButton(
                    onClick = { confirmDialogDismiss.dismiss { confirm = null; onBatchRemoveSuccess = null } },
                    enabled = !state.libraryMutationBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.ft_library_cancel)) }
            },
            confirmButton = {
                TextButton(
                    enabled = !state.libraryMutationBusy,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("listening_confirm"),
                    onClick = {
                    when (operation) {
                        ListeningConfirmation.DELETE_PLAYLIST -> confirmingPlaylist?.let { target -> submit { actions.deletePlaylist(target) } }
                        ListeningConfirmation.REMOVE_SONG -> confirmingSong?.let { target ->
                            val source = target.source as? SongMenuSource.Playlist
                            if (source != null && latestState.canRemovePlaylistSong(source.id, target.song.id)) {
                                submit(feedback = removedFeedbackText) { actions.removePlaylistSong(source.id, target.song.id) }
                            } else {
                                confirmDialogDismiss.dismiss {
                                    confirm = null
                                    confirmingSong = null
                                }
                            }
                        }
                        ListeningConfirmation.REMOVE_SONGS, ListeningConfirmation.REMOVE_FAVORITES -> {
                            val current = latestState.selectedPlaylist
                            val target = confirmingPlaylist
                            if (target != null && current?.id == target.id && current.revision == target.revision &&
                                !latestState.playlistLoading && latestState.playlistNotice == null &&
                                !latestState.libraryMutationConflict && confirmingSongs.isNotEmpty()
                            ) {
                                val feedback = if (operation == ListeningConfirmation.REMOVE_FAVORITES) removedFavoritesFeedback else removedFeedbackText
                                submit(feedback = feedback) { actions.removePlaylistSongs(confirmingSongs.map { it.id }) }
                            } else {
                                confirmDialogDismiss.dismiss {
                                    confirm = null
                                    onBatchRemoveSuccess = null
                                }
                            }
                        }
                        ListeningConfirmation.CLEAR_HISTORY -> {
                            submit { actions.clearHistory() }
                        }
                        ListeningConfirmation.CLEAR_QUEUE -> {
                            actions.clearQueue()
                            confirmDialogDismiss.dismiss { confirm = null }
                        }
                    }
                }) {
                    InlineBusyButtonContent(
                        busy = state.libraryMutationBusy,
                        label = title,
                    )
                }
            },
        )
    }
    if (artistChoices.isNotEmpty()) FlareModalSheet(onDismissRequest = { artistChoices = emptyList() }) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        Column(Modifier.fillMaxWidth().navigationBarsPadding().nestedScroll(absorbBottom).verticalScroll(rememberScrollState())) {
            FlareSheetHeader(title = stringResource(R.string.ft_listening_artists), onClose = { artistChoices = emptyList() })
            artistChoices.forEach { artist ->
                ListeningMenuRow(artist.name, "artist_chooser_" + (artist.id ?: artist.name)) {
                    val finishOpen = {
                        artistChoices = emptyList()
                        onNavigateToContent()
                        actions.openArtist(artist)
                    }
                    sheetDismiss?.invoke(finishOpen) ?: finishOpen()
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
    if (artistsOpen) ArtistBrowseSheet(state, actions, imageLoader) { artistsOpen = false }
    if (albumsOpen) ListeningAlbumSearchSheet(state, actions, imageLoader) { albumsOpen = false }
}

@Composable
internal fun ListeningMenuRow(label: String, tag: String, enabled: Boolean = true, action: () -> Unit) {
    TextButton(onClick = action, enabled = enabled, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp)) {
        Text(label, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun PlaylistSongPickerSheet(
    state: ClientUiState, actions: ClientActions, loader: ImageLoader?,
    onSubmit: (List<String>) -> Unit, onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    var selected by remember { mutableStateOf<Set<String>>(emptySet()) }
    FlareModalSheet(
        onDismissRequest = onDismiss,
        sheetGesturesEnabled = !state.libraryMutationBusy,
        dismissHandle = dismissHandle,
    ) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        Column(Modifier.fillMaxWidth().fillMaxHeight(.90f).navigationBarsPadding().nestedScroll(absorbBottom).testTag("playlist_song_picker")) {
            FlareSheetHeader(
                title = stringResource(R.string.ft_listening_add_songs),
                subtitle = if (selected.isNotEmpty()) stringResource(R.string.ft_listening_selected_count, selected.size) else null,
                onClose = onDismiss,
                closeEnabled = !state.libraryMutationBusy,
            )
            SubmittedCatalogSearchField(
                committed = state.pickerQuery,
                label = stringResource(R.string.ft_search_hint),
                onSubmit = actions::searchPlaylistSongs,
                clearTag = "playlist_song_picker_clear",
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("playlist_song_picker_query"),
            )
            Column(Modifier.padding(horizontal = 16.dp)) {
                state.pickerNotice?.let { Notice(it) }
                state.libraryMutationNotice?.let { Notice(it) }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                val pickerListState = rememberLazyListState()
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = pickerListState,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    if (!state.pickerLoading && state.pickerSongs.isEmpty()) {
                        item {
                            EmptyContent(
                                message = stringResource(R.string.ft_empty_search),
                                retry = null,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 32.dp),
                            )
                        }
                    }
                    items(state.pickerSongs, key = { it.id }) { candidate ->
                        val checked = candidate.id in selected
                        val toggleEnabled = !state.libraryMutationBusy && (checked || selected.size < 100)
                        val toggle = { if (checked) selected = selected - candidate.id else if (selected.size < 100) selected = selected + candidate.id }
                        Row(
                            Modifier.fillMaxWidth()
                                .animateItem()
                                .clip(RoundedCornerShape(10.dp))
                                .toggleable(
                                    value = checked,
                                    enabled = toggleEnabled,
                                    role = Role.Checkbox,
                                    onValueChange = { toggle() },
                                )
                                .padding(vertical = 8.dp)
                                .testTag("picker_song_" + candidate.id),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = null,
                                enabled = toggleEnabled,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Artwork(candidate, loader, Modifier.size(44.dp), radius = 10.dp, decodeSize = 44.dp)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(candidate.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(candidate.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    if (state.pickerHasMore) item {
                        AutoLoadMore(
                            listState = pickerListState,
                            hasMore = state.pickerHasMore,
                            loading = state.pickerLoading,
                            loadingMore = state.pickerLoadingMore,
                            failed = state.pickerNotice.blocksAutoLoadMore(),
                            load = actions::loadMorePlaylistSongs,
                            tag = "playlist_picker_more",
                        )
                    }
                }
                if (state.pickerLoading) {
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).fillMaxWidth())
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ft_listening_selected_count, selected.size), Modifier.weight(1f))
                TextButton(
                    onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                    enabled = !state.libraryMutationBusy,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.ft_library_cancel)) }
                Button(
                    onClick = { onSubmit(selected.toList()) },
                    enabled = selected.isNotEmpty() && !state.libraryMutationBusy && !state.libraryMutationConflict,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("playlist_picker_submit"),
                ) { Text(stringResource(R.string.ft_listening_add_songs)) }
            }
        }
    }
}

internal fun ClientUiState.canAdminEditSong(song: Song): Boolean {
    if (song.canAdminEditCatalog) return true
    return sequenceOf(
        songs,
        homeLibrarySongs,
        discoverySongs,
        continueListeningSongs,
        favoriteSongs,
        playlistSongs,
        albumSongs,
        artistSongs,
        playHistory,
    ).any { list -> list.any { it.id == song.id && it.cataloged == true } }
}
