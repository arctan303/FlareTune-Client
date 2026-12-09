package com.arcinks.flaretune.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.arcinks.flaretune.offline.OfflineDownloadStatus
import com.arcinks.flaretune.offline.OfflineMediaRepository
import com.arcinks.flaretune.playback.canOfferSpeakerOutput
import java.util.Locale

internal sealed interface SongMenuSource {
    data object Browse : SongMenuSource
    data object Player : SongMenuSource
    data class Playlist(val id: String) : SongMenuSource
    data object History : SongMenuSource
    data class Queue(val index: Int, val orderedSongs: List<Song>) : SongMenuSource
}

private data class SongMenuTarget(val song: Song, val source: SongMenuSource)

private fun ClientUiState.interactionOwner(): String = navigationIdentity ?: instanceUrl + "\n" + username

private fun ClientUiState.canRemovePlaylistSong(playlistId: String, songId: String): Boolean =
    offline.connected && selectedPlaylist?.let { it.id == playlistId && it.kind != "favorite" } == true &&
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
)
internal val LocalListeningInteractions = staticCompositionLocalOf<ListeningInteractions?> { null }

internal data class ArtistPhotoLookup(val owner: String, val online: Boolean, val actions: ClientActions)
internal val LocalArtistPhotoLookup = compositionLocalOf<ArtistPhotoLookup?> { null }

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
    content: @Composable () -> Unit,
) {
    var song by remember { mutableStateOf<SongMenuTarget?>(null) }
    val owner = state.interactionOwner()
    var speakerOutputOpen by remember(owner, state.screen) { mutableStateOf(false) }
    var lyricManagementSong by remember(owner, state.screen, state.playback.current?.id,
        state.playback.current?.recordingVersion) { mutableStateOf<Song?>(null) }
    var downloadToDelete by remember(state.navigationIdentity, state.screen) { mutableStateOf<String?>(null) }
    var targetSongs by remember { mutableStateOf<List<Song>?>(null) }
    var playlistOptions by remember { mutableStateOf<PlaylistSummary?>(null) }
    var formOpen by remember { mutableStateOf(false) }
    var formPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var initialIds by remember { mutableStateOf<List<String>>(emptyList()) }
    var initialDraftName by remember { mutableStateOf("") }
    var draftSubmitFeedback by remember { mutableStateOf<String?>(null) }
    var orderPlaylist by remember { mutableStateOf<PlaylistSummary?>(null) }
    var waitingOrderId by remember { mutableStateOf<String?>(null) }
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
    val orderDismiss = remember { FlareSheetDismissHandle() }
    val playlistOptionsDismiss = remember { FlareSheetDismissHandle() }
    val pickerDismiss = remember { FlareSheetDismissHandle() }
    val draftDialogDismiss = remember { FlareSheetDismissHandle() }
    val confirmDialogDismiss = remember { FlareSheetDismissHandle() }
    val latestState by rememberUpdatedState(state)

    fun closeEditors() {
        speakerOutputOpen = false
        song = null; targetSongs = null; playlistOptions = null; formOpen = false
        formPlaylist = null; initialIds = emptyList(); initialDraftName = ""; draftSubmitFeedback = null; orderPlaylist = null; waitingOrderId = null
        pickerTarget = null; waitingPickerId = null; confirm = null; confirmingPlaylist = null; confirmingSong = null
        confirmingSongs = emptyList(); onBatchRemoveSuccess = null; onBatchAddSuccess = null
        submittedVersion = null; keepSheetOpenAfterMutation = false; pendingFeedback = null
        actions.closePlaylistSongPicker()
    }
    fun closeEditorsAnimated() {
        val handles = listOfNotNull(
            song?.let { songActionsDismiss },
            targetSongs?.let { targetDismiss },
            orderPlaylist?.let { orderDismiss },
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
    fun openOrderEditor(target: PlaylistSummary) {
        beginIntent()
        val current = latestState
        if (current.selectedPlaylist?.id == target.id && !current.playlistLoading) {
            orderPlaylist = current.selectedPlaylist
        } else {
            waitingOrderId = target.id
            actions.openPlaylist(target)
        }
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
    LaunchedEffect(state.libraryMutationVersion) {
        val previous = submittedVersion
        if (previous != null && state.libraryMutationVersion > previous) {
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
        if (orderPlaylist != null && orderPlaylist?.id != state.selectedPlaylist?.id) orderPlaylist = null
        if (waitingOrderId != null && waitingOrderId == state.selectedPlaylist?.id && !state.playlistLoading && state.playlistNotice == null) {
            orderPlaylist = state.selectedPlaylist; waitingOrderId = null
        }
        if (pickerTarget != null && pickerTarget?.id != state.selectedPlaylist?.id) {
            pickerTarget = null; actions.closePlaylistSongPicker()
        }
        if (waitingPickerId == state.selectedPlaylist?.id && waitingPickerId != null && !state.playlistLoading && state.playlistNotice == null) {
            pickerTarget = state.selectedPlaylist; waitingPickerId = null
            actions.searchPlaylistSongs("")
        } else if (state.selectedPlaylist == null && !state.playlistLoading) {
            waitingPickerId = null; waitingOrderId = null
        }
    }
    val latestFeedback by rememberUpdatedState(onFeedback)
    val offlineFeedbackText = stringResource(R.string.ft_offline_needs_network)
    val noSaveableQueueTracksText = stringResource(R.string.ft_queue_save_no_tracks)
    val queueSavedFeedbackText = stringResource(R.string.ft_feedback_queue_saved_playlist)
    val interactions = remember(actions, owner, offlineFeedbackText, noSaveableQueueTracksText, queueSavedFeedbackText) {
        ListeningInteractions(
            song = { beginIntent(); song = SongMenuTarget(it, SongMenuSource.Browse) },
            songInContext = { track, source -> beginIntent(); song = SongMenuTarget(track, source) },
            createPlaylist = { ids -> beginIntent(); initialIds = ids; initialDraftName = ""; draftSubmitFeedback = null; formPlaylist = null; formOpen = true },
            saveQueueAsPlaylist = { songs, defaultName ->
                if (!latestState.offline.connected) {
                    latestFeedback(offlineFeedbackText)
                } else {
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
            playlist = { beginIntent(); playlistOptions = it },
            artists = { artistsOpen = true; actions.refreshArtists() },
            albums = { query -> albumsOpen = true; actions.searchAlbums(query) },
            statistics = { actions.refreshPlayStats() },
            clearHistory = { confirm = ListeningConfirmation.CLEAR_HISTORY },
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
                    confirmingSongs = songsToRemove
                    onBatchRemoveSuccess = onRemoved
                    confirm = ListeningConfirmation.REMOVE_SONGS
                }
            },
            removeSongsFromFavorites = { songsToRemove, onRemoved ->
                if (songsToRemove.isNotEmpty() && !latestState.libraryMutationBusy) {
                    beginIntent()
                    confirmingSongs = songsToRemove
                    onBatchRemoveSuccess = onRemoved
                    confirm = ListeningConfirmation.REMOVE_FAVORITES
                }
            },
        )
    }
    val artistPhotoLookup = remember(state.interactionOwner(), state.offline.connected, actions) {
        ArtistPhotoLookup(state.interactionOwner(), state.offline.connected, actions)
    }
    CompositionLocalProvider(
        LocalListeningInteractions provides interactions,
        LocalArtistPhotoLookup provides artistPhotoLookup,
    ) { content() }
    if (state.screen != ClientScreen.LIBRARY) return
    if (speakerOutputOpen) {
        actions.speakerPlayback?.let { controller ->
            SpeakerOutputSheet(
                song = state.playback.current,
                online = state.offline.connected,
                controller = controller,
                loadDevices = actions::loadSpeakerSettings,
                onDismiss = { speakerOutputOpen = false },
            )
        }
    }

    lyricManagementSong?.let { selected ->
        val lyricState by rememberLyricState()
        val latestSong by rememberUpdatedState(latestState.playback.current)
        val refreshed = stringResource(R.string.ft_lyric_management_refreshed)
        val replaced = stringResource(R.string.ft_lyric_management_replaced)
        val offlineError = stringResource(R.string.ft_lyric_management_offline_error)
        LyricManagementSheet(
            online = state.offline.connected,
            hasTiming = lyricState.songId == selected.id && lyricState.status == LyricStatus.READY &&
                lyricState.syncMode in setOf("line", "word"),
            refresh = { actions.refreshPublishedLyrics(selected) },
            rescrape = { actions.rescrapeLyrics(selected) },
            onAdjustTiming = {
                lyricManagementSong = null
                latestSong?.takeIf { it.id == selected.id && it.recordingVersion == selected.recordingVersion }
                    ?.let { onOpenLyricTimeline?.invoke(it) }
            },
            onSearch = {
                lyricManagementSong = null
                latestSong?.takeIf { it.id == selected.id && it.recordingVersion == selected.recordingVersion }
                    ?.let { onOpenLyricWorkbench?.invoke(it) }
            },
            onDismiss = { lyricManagementSong = null },
            onComplete = { replacement, offlineCopyUpdated ->
                lyricManagementSong = null
                onFeedback(if (!offlineCopyUpdated) offlineError else if (replacement) replaced else refreshed)
            },
        )
    }

    song?.let { target ->
        val selected = target.song
        val online = state.offline.connected
        val playlistId = (target.source as? SongMenuSource.Playlist)?.id
        val playable = if (online) selected.takeIf { it.canPlay }
            else if (playlistId != null) state.offline.playlists.firstOrNull { it.playlist.id == playlistId }
                ?.songs?.firstOrNull { it.id == selected.id }
            else state.offline.playableSongs.firstOrNull { it.id == selected.id }
        val downloadSupported = OfflineMediaRepository.supportsOffline(selected)
        val isDownloaded = state.offline.downloadedSongs.any {
            it.id == selected.id && (selected.recordingVersion == null || it.recordingVersion == selected.recordingVersion)
        }
        val activeDownload = state.offline.downloads.firstOrNull {
            it.song.id == selected.id && it.status != OfflineDownloadStatus.COMPLETE
        }
        val canRetryDownload = activeDownload?.status in setOf(
            OfflineDownloadStatus.PAUSED,
            OfflineDownloadStatus.FAILED,
            OfflineDownloadStatus.NO_SPACE,
        )
        val relatedArtists = selected.relatedArtists().filter { it.id != null }
        val relatedAlbum = selected.relatedAlbum()
        val current = state.playback.current
        val isCurrentRecording = current?.id == selected.id && current.recordingVersion == selected.recordingVersion
        val fromPlayer = target.source == SongMenuSource.Player
        val speakerController = if (fromPlayer && isCurrentRecording) actions.speakerPlayback else null
        val speakerStatus = speakerController?.state?.collectAsState()?.value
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
            SongMenuSource.Browse, SongMenuSource.Player -> null
        }
        val historyRemovedFeedback = stringResource(R.string.ft_feedback_history_removed)
        val isFavorite = selected.id in state.favoriteSongIds
        val favoriteFeedback = stringResource(
            if (isFavorite) R.string.ft_feedback_unfavorited else R.string.ft_feedback_favorited,
        )
        val playNextFeedback = stringResource(R.string.ft_feedback_play_next)
        val enqueuedFeedback = stringResource(R.string.ft_feedback_enqueued)
        val context = LocalContext.current
        val copiedFeedback = stringResource(R.string.ft_feedback_song_info_copied)
        SongActionsSheet(
            song = selected, favorite = isFavorite,
            busy = state.libraryMutationBusy, notice = state.libraryMutationNotice,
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
            onEnqueue = {
                playable?.let { item ->
                    if (playlistId != null) actions.enqueuePlaylistSongs(playlistId, listOf(item))
                    else {
                        actions.enqueue(listOf(item))
                        onFeedback(enqueuedFeedback)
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
            onManageLyrics = if (fromPlayer && isCurrentRecording) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        lyricManagementSong = latestState.playback.current?.takeIf {
                            it.id == selected.id && it.recordingVersion == selected.recordingVersion
                        }
                    }
                }
            } else null,
            onSpeakerOutput = if (speakerController != null &&
                (selected.canOfferSpeakerOutput() || speakerStatus?.locked == true)) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        speakerOutputOpen = true
                    }
                }
            } else null,
            onAdjustTimeline = run {
                val lyricState by rememberLyricState()
                if (!fromPlayer && online && current?.id == selected.id &&
                    lyricState.songId == selected.id && lyricState.status == LyricStatus.READY &&
                    lyricState.syncMode in setOf("line", "word")
                ) {
                    {
                        songActionsDismiss.dismiss {
                            song = null
                            latestState.playback.current?.takeIf { it.id == selected.id }
                                ?.let { onOpenLyricTimeline?.invoke(it) }
                        }
                    }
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
                            SongMenuSource.History -> submit(feedback = historyRemovedFeedback) {
                                actions.removeHistory(selected.id)
                            }
                            is SongMenuSource.Queue -> if (latestState.playback.queue == source.orderedSongs) {
                                actions.removeQueueItemIfUnchanged(source.index, source.orderedSongs)
                            }
                            SongMenuSource.Browse, SongMenuSource.Player -> Unit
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
            dismissHandle = songActionsDismiss,
            onDownload = if (!isDownloaded && activeDownload == null && downloadSupported && (online || playable != null)) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        actions.requestDownload(DownloadTarget.Track(playable ?: selected))
                    }
                }
            } else null,
            downloadUnsupported = !downloadSupported,
            downloadStatus = activeDownload?.status,
            onRetryDownload = if (canRetryDownload && online) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        actions.retryDownload(selected.id)
                    }
                }
            } else null,
            isDownloaded = isDownloaded,
            onDeleteDownload = if (isDownloaded) {
                {
                    songActionsDismiss.dismiss {
                        song = null
                        downloadToDelete = selected.id
                    }
                }
            } else null,
            online = online,
            localPlayable = playable != null,
        )
    }
    state.offline.downloadedSongs.firstOrNull { it.id == downloadToDelete }?.let { downloaded ->
        OfflineDeleteDownloadDialog(downloaded, onDismiss = { downloadToDelete = null }) {
            actions.deleteDownload(downloaded.id)
        }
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
    orderPlaylist?.let { target ->
        PlaylistOrderSheet(
            playlist = state.selectedPlaylist?.takeIf { it.id == target.id } ?: target,
            entries = state.selectedPlaylistEntries, busy = state.libraryMutationBusy,
            notice = state.libraryMutationNotice, conflict = state.libraryMutationConflict,
            onSubmit = { ids -> submit { actions.replacePlaylistOrder(ids) } },
            onDismiss = { if (!state.libraryMutationBusy) { orderPlaylist = null; if (state.libraryMutationConflict) actions.refreshPlaylist() } },
            dismissHandle = orderDismiss,
        )
    }
    playlistOptions?.let { target ->
        val detailTarget = state.selectedPlaylist?.takeIf { it.id == target.id }
        val latestTarget = detailTarget
            ?: state.playlists.firstOrNull { it.id == target.id }
            ?: target
        val networkRequired = stringResource(R.string.ft_offline_needs_network)
        fun requirePlaylistConnection(edit: () -> Unit): () -> Unit = {
            if (latestState.offline.connected) {
                edit()
            } else {
                playlistOptionsDismiss.dismiss {
                    playlistOptions = null
                    onFeedback(networkRequired)
                }
            }
        }
        PlaylistActionsSheet(
            playlist = latestTarget,
            loader = imageLoader,
            busy = state.libraryMutationBusy,
            detailTracks = state.selectedPlaylistEntries.takeIf { detailTarget != null },
            detailLoading = detailTarget != null && state.playlistLoading,
            resolveTracksOnPlayback = state.playlistFromCache || !state.offline.connected,
            onPlayAll = {
                actions.playPlaylist(latestTarget)
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onShuffle = {
                actions.playPlaylist(latestTarget, true)
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onEnqueue = {
                actions.enqueuePlaylist(latestTarget)
                playlistOptionsDismiss.dismiss { playlistOptions = null }
            },
            onAddSongs = requirePlaylistConnection {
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
            onEditOrder = requirePlaylistConnection {
                playlistOptionsDismiss.dismiss {
                    playlistOptions = null
                    openOrderEditor(latestTarget)
                }
            },
            onEditInfo = if (latestTarget.kind != "favorite") {
                requirePlaylistConnection {
                    playlistOptionsDismiss.dismiss {
                        formPlaylist = latestTarget
                        formOpen = true
                        playlistOptions = null
                    }
                }
            } else null,
            onChangeCover = if (latestTarget.kind != "favorite") {
                requirePlaylistConnection {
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
                requirePlaylistConnection { submit { actions.clearPlaylistCover(latestTarget) } }
            } else null,
            onDelete = if (latestTarget.kind != "favorite") {
                requirePlaylistConnection {
                    playlistOptionsDismiss.dismiss {
                        confirmingPlaylist = latestTarget
                        playlistOptions = null
                        confirm = ListeningConfirmation.DELETE_PLAYLIST
                    }
                }
            } else null,
            onDismiss = { if (!state.libraryMutationBusy) playlistOptions = null },
            dismissHandle = playlistOptionsDismiss,
            onDownload = if (state.offline.connected) {
                {
                    playlistOptionsDismiss.dismiss {
                        playlistOptions = null
                        actions.requestDownload(DownloadTarget.Playlist(latestTarget))
                    }
                }
            } else null,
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
                        ListeningConfirmation.CLEAR_HISTORY -> stringResource(R.string.ft_listening_clear_history_message)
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
                        ListeningConfirmation.REMOVE_SONGS -> if (confirmingSongs.isNotEmpty()) {
                            submit(feedback = removedFeedbackText) { actions.removePlaylistSongs(confirmingSongs.map { it.id }) }
                        }
                        ListeningConfirmation.REMOVE_FAVORITES -> if (confirmingSongs.isNotEmpty()) {
                            submit(feedback = removedFavoritesFeedback) { actions.removePlaylistSongs(confirmingSongs.map { it.id }) }
                        }
                        ListeningConfirmation.CLEAR_HISTORY -> {
                            actions.clearHistory()
                            confirmDialogDismiss.dismiss { confirm = null }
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
    if (artistsOpen) CompositionLocalProvider(LocalArtistPhotoLookup provides artistPhotoLookup) {
        ArtistBrowseSheet(state, actions, imageLoader) { artistsOpen = false }
    }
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
                LazyColumn(
                    Modifier.fillMaxSize(),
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
                        LoadMore(
                            loading = state.pickerLoadingMore,
                            enabled = !state.pickerLoading,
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
