package com.arcinks.flaretune.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import coil.ImageLoader
import com.arcinks.flaretune.data.sortPlaylistEntries
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.PlaylistTargetResult
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.offline.OfflineDownloadStatus
import com.arcinks.flaretune.ui.theme.FlareTokens

/** Formats "Title - Artist" (or just title if artist is blank) for one-click song sharing/copying. */
internal fun formatSongCopyText(song: Song): String {
    val title = song.title.trim()
    val artist = song.artist.trim()
    return if (artist.isNotEmpty()) "$title - $artist" else title
}

/** Copies formatted song metadata to the Android system clipboard. */
internal fun copySongInfoToClipboard(context: Context, song: Song): String {
    val text = formatSongCopyText(song)
    val clipboard = context.getSystemService(ClipboardManager::class.java)
    clipboard?.setPrimaryClip(ClipData.newPlainText(song.title, text))
    return text
}

/** Pure UI: the owner performs mutations, supplies busy/errors, and closes on success. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SongActionsSheet(
    song: Song,
    favorite: Boolean,
    busy: Boolean,
    notice: ClientNotice?,
    onToggleFavorite: () -> Unit,
    onPlayNext: () -> Unit,
    onEnqueue: () -> Unit,
    onAddToPlaylist: () -> Unit,
    onArtist: () -> Unit,
    onAlbum: () -> Unit,
    onDismiss: () -> Unit,
    onRemoveFromPlaylist: (() -> Unit)? = null,
    artistAvailable: Boolean = song.artist.isNotBlank(),
    albumAvailable: Boolean = song.album.isNotBlank(),
    onCopyInfo: (() -> Unit)? = null,
    dismissHandle: FlareSheetDismissHandle? = null,
    removeLabel: Int? = R.string.ft_library_remove_song,
    onDownload: (() -> Unit)? = null,
    downloadUnsupported: Boolean = false,
    downloadStatus: OfflineDownloadStatus? = null,
    onRetryDownload: (() -> Unit)? = null,
    isDownloaded: Boolean = false,
    onDeleteDownload: (() -> Unit)? = null,
    online: Boolean = true,
    localPlayable: Boolean = song.canPlay,
    onAdjustTimeline: (() -> Unit)? = null,
    onManageLyrics: (() -> Unit)? = null,
    onSpeakerOutput: (() -> Unit)? = null,
) {
    var showFavoriteGuidance by remember(song.id) { mutableStateOf(false) }
    var pendingAction by remember(song.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(busy) { if (!busy) pendingAction = null }
    val subtitle = remember(song.artist, song.durationSeconds) {
        listOfNotNull(
            song.artist.takeIf { it.isNotBlank() },
            song.durationSeconds.takeIf { it > 0 }?.let { formatTime((it * 1000).toLong()) },
        ).joinToString(" · ")
    }
    LibrarySheet(busy, onDismiss, "song_actions_sheet", dismissHandle = dismissHandle) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    song.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle.isNotBlank()) {
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val sheetDismiss = LocalFlareSheetDismiss.current
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_close),
                onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                enabled = !busy,
                modifier = Modifier.testTag("song_actions_close"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        notice?.let { Notice(it) }
        Row(
            Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            verticalAlignment = Alignment.Top,
        ) {
            SongQuickActionTile(
                label = stringResource(R.string.ft_library_quick_next),
                icon = ClientIcons.Next,
                enabled = !busy && localPlayable,
                tag = "song_action_next",
                onClick = onPlayNext,
                modifier = Modifier.weight(1f),
            )
            SongQuickActionTile(
                label = stringResource(R.string.ft_library_quick_playlist),
                icon = ClientIcons.PlaylistAdd,
                enabled = !busy && online,
                tag = "song_action_playlist",
                onClick = onAddToPlaylist,
                modifier = Modifier.weight(1f),
            )
            SongQuickActionTile(
                label = stringResource(if (favorite) R.string.ft_library_quick_favorited else R.string.ft_library_quick_favorite),
                icon = if (favorite) ClientIcons.StarFilled else ClientIcons.Star,
                enabled = !busy,
                selected = favorite,
                loading = busy && pendingAction == "favorite",
                stateText = stringResource(if (favorite) R.string.ft_library_unfavorite else R.string.ft_library_favorite),
                tag = "song_action_favorite",
                onClick = {
                    if (online) {
                        pendingAction = "favorite"
                        onToggleFavorite()
                    } else {
                        showFavoriteGuidance = true
                    }
                },
                modifier = Modifier.weight(1f),
            )
        }
        if (!online) {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        ClientIcons.Offline,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(
                            if (showFavoriteGuidance) R.string.ft_offline_favorite_needs_network
                            else R.string.ft_offline_online_actions_unavailable,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                }
            }
        }
        LibraryActionRow(R.string.ft_library_enqueue, ClientIcons.Queue, !busy && localPlayable, "song_action_enqueue", onEnqueue)
        onManageLyrics?.let {
            LibraryActionRow(R.string.ft_lyric_management_title, ClientIcons.Lyrics, !busy, "song_action_manage_lyrics", it)
        }
        onSpeakerOutput?.let {
            LibraryActionRow(R.string.ft_speaker_output_title, ClientIcons.VolumeHigh, !busy, "song_action_speaker_output", it)
        }
        onAdjustTimeline?.let {
            LibraryActionRow(R.string.ft_timeline_title, ClientIcons.Lyrics, !busy, "song_action_lyric_timeline", it)
        }
        when {
            downloadUnsupported -> {
                LibraryActionRow(
                    R.string.ft_offline_download_unsupported,
                    ClientIcons.Download,
                    false,
                    "song_action_download",
                    {},
                )
            }
            downloadStatus != null -> {
                val statusLabel = stringResource(
                    R.string.ft_offline_status_in_queue,
                    stringResource(downloadStatusLabel(downloadStatus)),
                )
                val rowInteraction = remember { MutableInteractionSource() }
                val rowEnabled = !busy && onRetryDownload != null
                Row(
                    Modifier.fillMaxWidth()
                        .heightIn(min = FlareTokens.TouchTargetMin)
                        .flarePressScale(enabled = rowEnabled, pressedScale = 0.98f, interactionSource = rowInteraction)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(
                            interactionSource = rowInteraction,
                            indication = LocalIndication.current,
                            enabled = rowEnabled,
                            role = Role.Button,
                        ) {
                            onRetryDownload?.invoke()
                        }
                        .padding(vertical = FlareTokens.SpaceMd)
                        .testTag("song_action_download"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
                ) {
                    val rowAlpha = if (rowEnabled) 1f else 0.55f
                    Icon(
                        ClientIcons.Download,
                        contentDescription = null,
                        modifier = Modifier.size(24.dp),
                        tint = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
                    )
                    Text(
                        statusLabel,
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
            onDownload != null -> {
                LibraryActionRow(
                    R.string.ft_offline_download,
                    ClientIcons.Download,
                    !busy,
                    "song_action_download",
                    {
                        pendingAction = "download"
                        onDownload()
                    },
                    loading = busy && pendingAction == "download",
                )
            }
        }
        if (isDownloaded && onDeleteDownload != null) {
            LibraryActionRow(
                R.string.ft_offline_delete_download,
                ClientIcons.Trash,
                !busy,
                "song_action_delete_download",
                {
                    pendingAction = "delete_download"
                    onDeleteDownload()
                },
                destructive = true,
                loading = busy && pendingAction == "delete_download",
            )
        }
        if (artistAvailable) LibraryActionRow(R.string.ft_library_view_artist, ClientIcons.Artist, !busy && online, "song_action_artist", onArtist)
        if (albumAvailable) LibraryActionRow(R.string.ft_library_view_album, ClientIcons.Disc, !busy && online, "song_action_album", onAlbum)
        if (removeLabel != null && onRemoveFromPlaylist != null) {
            LibraryActionRow(
                removeLabel,
                ClientIcons.Trash,
                !busy,
                "song_action_remove",
                {
                    pendingAction = "remove"
                    onRemoveFromPlaylist()
                },
                destructive = true,
                loading = busy && pendingAction == "remove",
            )
        }
        val context = LocalContext.current
        LibraryActionRow(
            R.string.ft_library_copy_song_info,
            ClientIcons.Copy,
            !busy,
            "song_action_copy_info",
            onClick = {
                if (onCopyInfo != null) {
                    onCopyInfo()
                } else {
                    copySongInfoToClipboard(context, song)
                }
            },
        )
    }
}

@Composable
private fun SongQuickActionTile(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    loading: Boolean = false,
    stateText: String? = null,
) {
    val tileShape = RoundedCornerShape(14.dp)
    val targetContainerColor = when {
        loading -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        !enabled -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        selected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
        else -> MaterialTheme.colorScheme.surfaceVariant
    }
    val targetIconTint = when {
        loading -> MaterialTheme.colorScheme.primary
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val targetLabelTint = when {
        loading -> MaterialTheme.colorScheme.primary
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = .38f)
        selected -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurface
    }
    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = FlareMotion.fastTween(),
        label = "quick_action_bg",
    )
    val iconTint by animateColorAsState(
        targetValue = targetIconTint,
        animationSpec = FlareMotion.fastTween(),
        label = "quick_action_icon_tint",
    )
    val labelTint by animateColorAsState(
        targetValue = targetLabelTint,
        animationSpec = FlareMotion.fastTween(),
        label = "quick_action_label_tint",
    )
    val starPulse = remember { Animatable(1f) }
    var prevSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (selected != prevSelected) {
            prevSelected = selected
            if (selected) {
                starPulse.snapTo(1.22f)
                starPulse.animateTo(1f, FlareMotion.SnappyFloatSpring)
            }
        }
    }
    val tileInteraction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .heightIn(min = FlareTokens.TouchTargetMin)
            .flarePressScale(enabled = enabled, pressedScale = 0.96f, interactionSource = tileInteraction)
            .clip(tileShape)
            .clickable(
                interactionSource = tileInteraction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics {
                this.selected = selected
                if (!stateText.isNullOrBlank()) stateDescription = stateText
            }
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            color = containerColor,
            shape = tileShape,
            modifier = Modifier.fillMaxWidth().height(56.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = iconTint,
                    )
                } else {
                    Icon(
                        icon,
                        contentDescription = null,
                        modifier = Modifier
                            .size(22.dp)
                            .graphicsLayer {
                                scaleX = starPulse.value
                                scaleY = starPulse.value
                            },
                        tint = iconTint,
                    )
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = labelTint,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistDraftDialog(
    playlist: PlaylistSummary? = null,
    busy: Boolean,
    notice: ClientNotice?,
    conflict: Boolean = false,
    onSubmit: (String, String) -> Unit,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    val id = playlist?.id
    val baseRevision by rememberSaveable(id) { mutableStateOf(playlist?.revision) }
    var name by rememberSaveable(id) { mutableStateOf(playlist?.name.orEmpty()) }
    var description by rememberSaveable(id) { mutableStateOf(playlist?.description.orEmpty()) }
    val stale = conflict || baseRevision != playlist?.revision
    val protected = playlist?.kind == "favorite"
    val nameCount = name.trim().codePointLength()
    val descriptionCount = description.trim().codePointLength()
    val valid = nameCount in 1..40 && descriptionCount <= 300 && !protected
    val editable = !busy && !stale && !protected
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - 48.dp).coerceAtLeast(160.dp)
    FlareDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        dismissOnBackPress = !busy,
        dismissOnClickOutside = !busy,
        dismissHandle = dismissHandle,
    ) { dismiss ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("playlist_draft_dialog"),
        ) {
            Column(Modifier.padding(FlareTokens.SpaceXl), verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase)) {
                Text(
                    stringResource(if (playlist == null) R.string.ft_library_create_playlist else R.string.ft_library_edit_playlist),
                    style = MaterialTheme.typography.headlineSmall,
                )
                Column(
                    Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                ) {
                    if (stale) LibraryConflict()
                    if (protected) Text(stringResource(R.string.ft_library_favorite_protected), color = MaterialTheme.colorScheme.error)
                    notice?.let { Notice(it) }
                    OutlinedTextField(
                        value = name, onValueChange = { name = it }, enabled = editable,
                        label = { Text(stringResource(R.string.ft_library_playlist_name)) }, singleLine = true,
                        isError = nameCount > 40,
                        supportingText = { Text(stringResource(R.string.ft_library_character_count, nameCount, 40)) },
                        modifier = Modifier.fillMaxWidth().testTag("playlist_name"),
                    )
                    OutlinedTextField(
                        value = description, onValueChange = { description = it }, enabled = editable,
                        label = { Text(stringResource(R.string.ft_library_playlist_description)) }, minLines = 3,
                        isError = descriptionCount > 300,
                        supportingText = { Text(stringResource(R.string.ft_library_character_count, descriptionCount, 300)) },
                        modifier = Modifier.fillMaxWidth().testTag("playlist_description"),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { dismiss(onDismiss) }, enabled = !busy, modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_draft_cancel")) {
                        Text(stringResource(R.string.ft_library_cancel))
                    }
                    TextButton(
                        enabled = !busy && !stale && valid,
                        onClick = { onSubmit(name.trim(), description.trim()) },
                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_draft_save"),
                    ) {
                        InlineBusyButtonContent(
                            busy = busy,
                            label = stringResource(R.string.ft_library_save),
                        )
                    }
                }
            }
        }
    }
}
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlaylistTargetSheet(
    songCount: Int,
    playlists: List<PlaylistSummary>,
    busy: Boolean,
    notice: ClientNotice?,
    conflict: Boolean,
    onSubmit: (List<String>) -> Unit,
    onCreate: () -> Unit,
    onDismiss: () -> Unit,
    results: List<PlaylistTargetResult> = emptyList(),
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    val choices = playlists.distinctBy { it.id }
    val byId = choices.associateBy { it.id }
    val selected = remember { mutableStateListOf<String>() }
    val selectionBase = remember { mutableStateMapOf<String, Long>() }
    // The owner clears current results when retrying. Keep acknowledgements for this open sheet,
    // so a successful target is never retried or treated as a stale pending draft after refresh.
    val acknowledgements = remember { mutableStateMapOf<String, PlaylistTargetResult>() }
    val successes = results.filter { it.playlistId in selected && it.outcome in setOf("applied", "noop") }
    SideEffect {
        successes.forEach { if (acknowledgements[it.playlistId] != it) acknowledgements[it.playlistId] = it }
    }
    val completed = acknowledgements.keys + successes.map { it.playlistId }
    val pendingSelection = selected.filter { it !in completed }
    val stale = conflict || results.any { it.error.equals("REVISION_CONFLICT", ignoreCase = true) } ||
        pendingSelection.any { it !in byId || selectionBase[it] != byId[it]?.revision }
    val validSongCount = songCount in 1..100
    val maxTargets = if (validSongCount) minOf(50, 500 / songCount) else 0
    val pendingIds = choices.filter { it.id in pendingSelection }.map { it.id }
    val valid = validSongCount && pendingIds.isNotEmpty() && selected.size <= maxTargets && pendingSelection.all { it in byId }
    val visibleResults = (acknowledgements.values + results).associateBy { it.playlistId }.values
    LibrarySheet(busy, onDismiss, "playlist_target_sheet", dismissHandle = dismissHandle) {
        Text(stringResource(R.string.ft_library_choose_playlists), style = MaterialTheme.typography.titleLarge)
        Text(stringResource(R.string.ft_library_target_count, selected.size, maxTargets), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!validSongCount) Text(stringResource(R.string.ft_library_invalid_song_count), color = MaterialTheme.colorScheme.error)
        if (stale) LibraryConflict()
        notice?.let { Notice(it) }
        if (choices.isEmpty()) Text(stringResource(R.string.ft_library_no_playlists), Modifier.padding(vertical = FlareTokens.SpaceMd))
        choices.forEach { playlist ->
            val checked = playlist.id in selected
            val enabled = !busy && !stale && playlist.id !in completed && validSongCount && (checked || selected.size < maxTargets)
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin)
                    .toggleable(value = checked, enabled = enabled, role = Role.Checkbox) {
                        if (checked) {
                            selected.remove(playlist.id)
                            selectionBase.remove(playlist.id)
                        } else {
                            selectionBase[playlist.id] = playlist.revision
                            selected.add(playlist.id)
                        }
                    }.testTag("playlist_target_" + playlist.id).padding(vertical = FlareTokens.SpaceSm),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            ) {
                Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(playlist.displayName(), style = MaterialTheme.typography.bodyLarge)
                    Text(pluralStringResource(R.plurals.ft_library_song_count, playlist.songCount, playlist.songCount), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        visibleResults.forEach { result ->
            val label = byId[result.playlistId]?.displayName()
                ?: stringResource(R.string.ft_library_unknown_playlist)
            val message = when {
                result.outcome == "applied" -> R.string.ft_library_target_applied
                result.outcome == "noop" -> R.string.ft_library_target_noop
                result.error.equals("REVISION_CONFLICT", ignoreCase = true) -> R.string.ft_library_target_conflict
                result.error == "PLAYLIST_SONG_LIMIT_REACHED" -> R.string.ft_library_target_full
                result.error == "PLAYLIST_NOT_FOUND" -> R.string.ft_library_target_missing
                else -> R.string.ft_library_target_failed
            }
            Text(
                stringResource(message, label),
                color = if (result.outcome == "failed") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.testTag("playlist_target_result_" + result.playlistId).semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TextButton(onClick = onCreate, enabled = !busy, modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_target_create")) {
            Text(stringResource(R.string.ft_library_create_playlist))
        }
        Button(
            enabled = !busy && !stale && valid,
            onClick = { onSubmit(pendingIds) },
            modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_target_submit"),
        ) {
            InlineBusyButtonContent(
                busy = busy,
                label = stringResource(R.string.ft_library_add_selected),
            )
        }
        LibraryCloseButton(!busy, "playlist_target_cancel", onDismiss)
    }
}

private class PlaylistOrderController(
    val draft: androidx.compose.runtime.snapshots.SnapshotStateList<PlaylistSong>,
    val stale: Boolean,
    val valid: Boolean,
    val canEdit: Boolean,
    val modified: Boolean,
    val draggedIdState: MutableState<String?>,
) {
    var draggedId: String?
        get() = draggedIdState.value
        set(value) { draggedIdState.value = value }
}

@Composable
private fun rememberPlaylistOrderController(
    playlist: PlaylistSummary,
    entries: List<PlaylistSong>,
    busy: Boolean,
    conflict: Boolean,
): PlaylistOrderController {
    // Keep complete membership, including unavailable tracks. Playback projections are unsuitable here.
    val initial = remember(playlist.id) { entries.toList() }
    val initialIds = remember(initial) { initial.map { it.song.id } }
    val baseRevision by rememberSaveable(playlist.id) { mutableStateOf(playlist.revision) }
    val draft = remember(playlist.id) { mutableStateListOf<PlaylistSong>().apply { addAll(initial) } }
    val stale = conflict || baseRevision != playlist.revision || initial != entries
    val valid = draft.map { it.song.id }.distinct().size == draft.size
    val canEdit = !busy && !stale
    val modified by remember(initialIds) { derivedStateOf { draft.map { it.song.id } != initialIds } }
    val draggedIdState = remember(playlist.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(canEdit) { if (!canEdit) draggedIdState.value = null }
    return PlaylistOrderController(
        draft = draft,
        stale = stale,
        valid = valid,
        canEdit = canEdit,
        modified = modified,
        draggedIdState = draggedIdState,
    )
}

@Composable
private fun PlaylistOrderListContent(
    controller: PlaylistOrderController,
    busy: Boolean,
    notice: ClientNotice?,
    modifier: Modifier = Modifier,
) {
    val draft = controller.draft
    val canEdit = controller.canEdit
    val haptic = LocalHapticFeedback.current
    val listState = rememberLazyListState()
    val reorder = rememberListReorderState(
        listState = listState,
        keys = { draft.map { it.song.id } },
        onMove = { from, to -> draft.add(to, draft.removeAt(from)) },
        onStart = { controller.draggedId = it },
        onFinish = { _, original, commit ->
            if (!commit) original.forEachIndexed { target, id ->
                val from = draft.indexOfFirst { it.song.id == id }
                if (from >= 0 && from != target) draft.add(target, draft.removeAt(from))
            }
            controller.draggedId = null
        },
    )
    LaunchedEffect(canEdit) {
        if (!canEdit) reorder.finish(commit = false)
    }
    LazyColumn(
        modifier = modifier.reorderListInput(reorder, canEdit).testTag("playlist_order_list"),
        state = listState,
        userScrollEnabled = controller.draggedId == null,
        verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
    ) {
        if (controller.stale) item(key = "order-stale") { LibraryConflict() }
        if (notice != null) item(key = "order-notice") { Notice(notice) }
        if (!controller.valid) item(key = "order-invalid") {
            Text(stringResource(R.string.ft_library_invalid_membership), color = MaterialTheme.colorScheme.error)
        }
        if (draft.isEmpty()) item(key = "order-empty") {
            EmptyContent(
                message = stringResource(R.string.ft_library_empty_playlist),
                retry = null,
                modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
            )
        }
        itemsIndexed(draft, key = { _, entry -> entry.song.id }) { index, entry ->
            val id = entry.song.id
            val dragging = controller.draggedId == id
            val dragScale by animateFloatAsState(
                targetValue = if (dragging) 1.015f else 1f,
                animationSpec = FlareMotion.SnappyFloatSpring,
                label = "order_drag_scale",
            )
            val dragElevation by animateDpAsState(
                targetValue = if (dragging) 8.dp else 0.dp,
                animationSpec = FlareMotion.fastTween(),
                label = "order_drag_elevation",
            )
            val dragCorner by animateDpAsState(
                targetValue = if (dragging) 12.dp else 0.dp,
                animationSpec = FlareMotion.fastTween(),
                label = "order_drag_corner",
            )
            val rowBg by animateColorAsState(
                targetValue = if (dragging) MaterialTheme.colorScheme.surfaceContainer else Color.Transparent,
                animationSpec = FlareMotion.fastTween(),
                label = "order_drag_bg",
            )
            val handleTint by animateColorAsState(
                targetValue = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = FlareMotion.fastTween(),
                label = "order_drag_handle_tint",
            )
            val dragShape = RoundedCornerShape(dragCorner)
            Box(
                Modifier.fillMaxWidth()
                    .animateItem(
                        fadeInSpec = FlareMotion.fastTween(),
                        fadeOutSpec = FlareMotion.fastTween(),
                        placementSpec = if (dragging || !canEdit) null else FlareMotion.snappySpring(),
                    )
                    .reorderItem(reorder, id)
                    .graphicsLayer {
                        scaleX = dragScale
                        scaleY = dragScale
                    }
                    .testTag("playlist_order_entry_" + id),
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .then(if (dragElevation > 0.dp) Modifier.shadow(dragElevation, dragShape) else Modifier)
                        .clip(dragShape)
                        .background(rowBg),
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            entry.song.title,
                            style = MaterialTheme.typography.bodyLarge,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        val dragLabel = stringResource(R.string.ft_library_drag_song, entry.song.title)
                        Box(
                            Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_order_drag_" + id)
                                .semantics { contentDescription = dragLabel; if (!canEdit) disabled() }
                                .reorderHandle(reorder, id, canEdit),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(ClientIcons.DragHandle, null, tint = handleTint)
                        }
                    }
                    if (entry.song.artist.isNotBlank()) Text(entry.song.artist, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!entry.canPlay) Text(stringResource(entry.song.availabilityStatusRes(R.string.ft_library_unavailable_member)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.ft_library_position, index + 1, draft.size), style = MaterialTheme.typography.labelMedium, modifier = Modifier.weight(1f))
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                draft.add(index - 1, draft.removeAt(index))
                            },
                            enabled = canEdit && controller.draggedId == null && index > 0,
                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_order_up_" + id),
                        ) { Icon(ClientIcons.ChevronDown, stringResource(R.string.ft_library_move_up, entry.song.title), Modifier.rotate(180f)) }
                        IconButton(
                            onClick = {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                draft.add(index + 1, draft.removeAt(index))
                            },
                            enabled = canEdit && controller.draggedId == null && index < draft.lastIndex,
                            modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("playlist_order_down_" + id),
                        ) { Icon(ClientIcons.ChevronDown, stringResource(R.string.ft_library_move_down, entry.song.title)) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
fun PlaylistOrderDialog(
    playlist: PlaylistSummary,
    entries: List<PlaylistSong>,
    busy: Boolean,
    notice: ClientNotice?,
    conflict: Boolean,
    onSubmit: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    val controller = rememberPlaylistOrderController(playlist, entries, busy, conflict)
    val orderDialogDismiss = remember { FlareSheetDismissHandle() }
    FlareAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        dismissOnBackPress = !busy,
        dismissOnClickOutside = !busy,
        dismissHandle = orderDialogDismiss,
        modifier = Modifier.testTag("playlist_order_dialog"),
        title = { Text(stringResource(R.string.ft_library_order_title, playlist.displayName())) },
        text = {
            PlaylistOrderListContent(
                controller = controller,
                busy = busy,
                notice = notice,
                modifier = Modifier.fillMaxWidth().heightIn(max = 480.dp),
            )
        },
        confirmButton = {
            TextButton(
                enabled = controller.canEdit && controller.valid && controller.modified && controller.draggedId == null,
                onClick = { onSubmit(controller.draft.map { it.song.id }) },
                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_save"),
            ) {
                InlineBusyButtonContent(
                    busy = busy,
                    label = stringResource(R.string.ft_library_save),
                )
            }
        },
        dismissButton = {
            TextButton(onClick = { orderDialogDismiss.dismiss(onDismiss) }, enabled = !busy, modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_cancel")) {
                Text(stringResource(R.string.ft_library_cancel))
            }
        },
    )
}

@Composable
internal fun PlaylistActionsSheet(
    playlist: PlaylistSummary,
    loader: ImageLoader?,
    busy: Boolean,
    detailTracks: List<PlaylistSong>?,
    detailLoading: Boolean,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onEnqueue: () -> Unit,
    onAddSongs: () -> Unit,
    onMultiSelect: () -> Unit,
    onEditOrder: () -> Unit,
    onEditInfo: (() -> Unit)? = null,
    onChangeCover: (() -> Unit)? = null,
    onResetCover: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    onDownload: (() -> Unit)? = null,
    resolveTracksOnPlayback: Boolean = false,
) {
    val isFav = playlist.kind == "favorite"
    val name = playlist.displayName()
    val previewCovers = remember(playlist) { playlist.previewCovers }
    val subtitle = remember(playlist.songCount, playlist.description) {
        playlist.description.takeIf { it.isNotBlank() }
    }
    var pendingAction by remember(playlist.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(busy) { if (!busy) pendingAction = null }
    LibrarySheet(busy, onDismiss, "playlist_actions_sheet", dismissHandle = dismissHandle) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
        ) {
            PlaylistCoverArt(
                name = name,
                customCoverUrl = playlist.customCoverUrl,
                previewCovers = previewCovers,
                isFavorite = isFav,
                loader = loader,
                fallbackIcon = if (isFav) ClientIcons.Heart else ClientIcons.Music,
                modifier = Modifier.size(56.dp),
                radius = 10.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(
                        pluralStringResource(R.plurals.ft_library_song_count, playlist.songCount, playlist.songCount),
                        subtitle,
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val sheetDismiss = LocalFlareSheetDismiss.current
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_close),
                onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                enabled = !busy,
                modifier = Modifier.testTag("playlist_actions_close"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        val trackCount = detailTracks?.size ?: playlist.songCount
        val canManageTracks = !busy && !detailLoading
        if (detailTracks != null) {
            LibraryActionRow(
                R.string.ft_listening_enqueue,
                ClientIcons.PlaylistAdd,
                canManageTracks && detailTracks.any { resolveTracksOnPlayback || it.canPlay },
                "playlist_menu_enqueue",
                onEnqueue,
            )
        } else {
            Row(
                Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                verticalAlignment = Alignment.Top,
            ) {
                SongQuickActionTile(
                    label = stringResource(R.string.ft_quick_play_all),
                    icon = ClientIcons.Play,
                    enabled = !busy && trackCount > 0,
                    tag = "playlist_menu_play",
                    onClick = onPlayAll,
                    modifier = Modifier.weight(1f),
                )
                SongQuickActionTile(
                    label = stringResource(R.string.ft_quick_shuffle),
                    icon = ClientIcons.Shuffle,
                    enabled = !busy && trackCount > 0,
                    tag = "playlist_menu_shuffle",
                    onClick = onShuffle,
                    modifier = Modifier.weight(1f),
                )
                SongQuickActionTile(
                    label = stringResource(R.string.ft_quick_enqueue),
                    icon = ClientIcons.Queue,
                    enabled = !busy && trackCount > 0,
                    tag = "playlist_menu_enqueue",
                    onClick = onEnqueue,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            LibraryActionRow(R.string.ft_listening_add_songs, ClientIcons.Plus, !busy, "playlist_menu_add", onAddSongs)
        }
        onDownload?.let {
            LibraryActionRow(
                R.string.ft_offline_download,
                ClientIcons.Download,
                canManageTracks && trackCount > 0,
                "playlist_menu_download",
                {
                    pendingAction = "download"
                    it()
                },
                loading = busy && pendingAction == "download",
            )
        }
        LibraryActionRow(R.string.ft_multiselect_manage, ClientIcons.Check, canManageTracks && trackCount > 0, "playlist_menu_multiselect", onMultiSelect)
        LibraryActionRow(R.string.ft_listening_edit_order, ClientIcons.DragHandle, canManageTracks && trackCount > 1, "playlist_menu_order", onEditOrder)
        if (!isFav) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            onEditInfo?.let {
                LibraryActionRow(R.string.ft_listening_edit_playlist, ClientIcons.Edit, !busy, "playlist_menu_edit", it)
            }
            onChangeCover?.let {
                LibraryActionRow(R.string.ft_listening_change_cover, ClientIcons.Background, !busy, "playlist_menu_cover", it)
            }
            onResetCover?.let {
                LibraryActionRow(
                    R.string.ft_listening_reset_cover,
                    ClientIcons.Refresh,
                    !busy,
                    "playlist_menu_reset_cover",
                    {
                        pendingAction = "reset_cover"
                        it()
                    },
                    loading = busy && pendingAction == "reset_cover",
                )
            }
            onDelete?.let {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                LibraryActionRow(
                    R.string.ft_listening_delete_playlist,
                    ClientIcons.Trash,
                    !busy,
                    "playlist_menu_delete",
                    {
                        pendingAction = "delete"
                        it()
                    },
                    destructive = true,
                    loading = busy && pendingAction == "delete",
                )
            }
        }
    }
}

@Composable
internal fun AlbumActionsSheet(
    album: Album,
    coverSong: Song?,
    trackCount: Int,
    loading: Boolean,
    online: Boolean,
    loader: ImageLoader?,
    onEnqueue: () -> Unit,
    onDownload: (() -> Unit)?,
    downloadUnsupported: Boolean,
    onMultiSelect: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    savedToLibrary: Boolean? = null,
    saveToLibraryEnabled: Boolean = false,
    onToggleLibrary: () -> Unit = {},
    saveLibraryNotice: ClientNotice? = null,
) {
    val hasTracks = trackCount > 0 && !loading
    val metaParts = listOfNotNull(
        album.artist.takeIf { it.isNotBlank() },
        trackCount.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.ft_library_song_count, it, it) },
    ).joinToString(" · ")
    LibrarySheet(false, onDismiss, "album_actions_sheet", dismissHandle = dismissHandle) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
        ) {
            if (coverSong != null) {
                Artwork(
                    song = coverSong.copy(coverUrl = album.coverUrl ?: coverSong.coverUrl),
                    loader = loader,
                    modifier = Modifier.size(56.dp),
                    radius = 10.dp,
                    placeholderSize = 24.dp,
                    decodeSize = 56.dp,
                )
            } else {
                PlaylistCoverArt(
                    name = album.title,
                    customCoverUrl = album.coverUrl,
                    previewCovers = emptyList(),
                    isFavorite = false,
                    loader = loader,
                    fallbackIcon = ClientIcons.Disc,
                    modifier = Modifier.size(56.dp),
                    radius = 10.dp,
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    album.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (metaParts.isNotBlank()) {
                    Text(
                        metaParts,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            val sheetDismiss = LocalFlareSheetDismiss.current
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_close),
                onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                modifier = Modifier.testTag("album_actions_close"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        if (savedToLibrary != null) {
            val label = if (savedToLibrary) R.string.ft_personal_library_remove else R.string.ft_personal_library_add
            LibraryActionRow(
                label, if (savedToLibrary) ClientIcons.StarFilled else ClientIcons.Star,
                saveToLibraryEnabled, "album_toggle_library", onToggleLibrary,
            )
            saveLibraryNotice?.let { Notice(it) }
        }
        if (downloadUnsupported) {
            LibraryActionRow(
                R.string.ft_offline_download_unsupported,
                ClientIcons.Download,
                false,
                "album_download",
                {},
            )
        } else if (onDownload != null) {
            LibraryActionRow(
                R.string.ft_offline_download,
                ClientIcons.Download,
                online && hasTracks,
                "album_download",
                onDownload,
            )
        }
        LibraryActionRow(R.string.ft_listening_enqueue, ClientIcons.Queue, hasTracks, "album_enqueue", onEnqueue)
        LibraryActionRow(R.string.ft_multiselect_manage, ClientIcons.Check, hasTracks, "album_multiselect", onMultiSelect)
        if (onAddToPlaylist != null) {
            LibraryActionRow(
                R.string.ft_listening_add_to_playlist,
                ClientIcons.PlaylistAdd,
                online && hasTracks,
                "album_add_to_playlist",
                onAddToPlaylist,
            )
        }
    }
}

@Composable
internal fun ArtistActionsSheet(
    artist: Artist,
    avatarUrl: String?,
    hasSongs: Boolean,
    loading: Boolean,
    online: Boolean,
    loader: ImageLoader?,
    onPlay: () -> Unit,
    onShuffle: () -> Unit,
    onEnqueue: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    savedToLibrary: Boolean? = null,
    saveToLibraryEnabled: Boolean = false,
    onToggleLibrary: () -> Unit = {},
    saveLibraryNotice: ClientNotice? = null,
    onMergeArtist: (() -> Unit)? = null,
) {
    val canPlaySongs = hasSongs && !loading
    LibrarySheet(false, onDismiss, "artist_actions_sheet", dismissHandle = dismissHandle) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
        ) {
            val avatarPx = with(LocalDensity.current) { 56.dp.roundToPx() }
            val avatarReq = rememberCoverImageRequestPx(avatarUrl, loader, avatarPx)
            Box(
                Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                if (loader != null && avatarReq != null) {
                    SessionArtwork(
                        model = avatarReq,
                        imageLoader = loader,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(
                        ClientIcons.Artist,
                        contentDescription = null,
                        modifier = Modifier.size(26.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    artist.name,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(R.string.ft_artist_label),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val sheetDismiss = LocalFlareSheetDismiss.current
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_close),
                onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                modifier = Modifier.testTag("artist_actions_close"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        LibraryActionRow(R.string.ft_play, ClientIcons.Play, canPlaySongs, "artist_menu_play", onPlay)
        LibraryActionRow(R.string.ft_quick_shuffle, ClientIcons.Shuffle, canPlaySongs, "artist_menu_shuffle", onShuffle)
        LibraryActionRow(R.string.ft_listening_enqueue, ClientIcons.Queue, canPlaySongs, "artist_enqueue", onEnqueue)
        if (onAddToPlaylist != null) {
            LibraryActionRow(
                R.string.ft_listening_add_to_playlist,
                ClientIcons.PlaylistAdd,
                online && canPlaySongs,
                "artist_add_to_playlist",
                onAddToPlaylist,
            )
        }
        if (savedToLibrary != null) {
            val label = if (savedToLibrary) R.string.ft_personal_library_remove else R.string.ft_personal_library_add
            LibraryActionRow(
                label,
                if (savedToLibrary) ClientIcons.StarFilled else ClientIcons.Star,
                saveToLibraryEnabled,
                "artist_menu_toggle_library",
                onToggleLibrary,
            )
            saveLibraryNotice?.let { Notice(it) }
        }
        if (onMergeArtist != null) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
            LibraryActionRow(
                R.string.ft_artist_merge,
                ClientIcons.Merge,
                online,
                "artist_merge_action",
                onMergeArtist,
            )
        }
    }
}

@Composable
internal fun FavoritesActionsSheet(
    trackCount: Int,
    previewCovers: List<String>,
    leadCover: String?,
    loading: Boolean,
    online: Boolean,
    loader: ImageLoader?,
    onDownload: () -> Unit,
    onEnqueue: () -> Unit,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    val hasTracks = trackCount > 0 && !loading
    LibrarySheet(false, onDismiss, "favorites_actions_sheet", dismissHandle = dismissHandle) {
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
        ) {
            PlaylistCoverArt(
                name = stringResource(R.string.ft_liked_songs),
                customCoverUrl = if (previewCovers.size >= 4) null else leadCover,
                previewCovers = previewCovers,
                isFavorite = true,
                loader = loader,
                fallbackIcon = ClientIcons.Heart,
                modifier = Modifier.size(56.dp),
                radius = 10.dp,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    stringResource(R.string.ft_liked_songs),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    pluralStringResource(R.plurals.ft_library_song_count, trackCount, trackCount),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            val sheetDismiss = LocalFlareSheetDismiss.current
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_close),
                onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                modifier = Modifier.testTag("favorites_actions_close"),
            )
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        LibraryActionRow(R.string.ft_offline_download, ClientIcons.Download, online && hasTracks, "favorites_download", onDownload)
        LibraryActionRow(R.string.ft_listening_enqueue, ClientIcons.Queue, hasTracks, "favorites_enqueue", onEnqueue)
    }
}

@Composable
private fun PlaylistOrderQuickSortRow(
    controller: PlaylistOrderController,
    modifier: Modifier = Modifier,
) {
    val enabled = controller.canEdit && controller.draggedId == null && controller.draft.size > 1
    fun applyDraftSort(next: List<PlaylistSong>) {
        if (next.map { it.song.id } == controller.draft.map { it.song.id }) return
        controller.draft.clear()
        controller.draft.addAll(next)
    }
    Row(
        modifier = modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OutlinedButton(
            onClick = { applyDraftSort(sortPlaylistEntries(controller.draft.toList(), PlaylistSongSortMode.TITLE)) },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_quick_title"),
        ) { Text(stringResource(R.string.ft_quick_sort_by_title), maxLines = 1) }
        OutlinedButton(
            onClick = { applyDraftSort(sortPlaylistEntries(controller.draft.toList(), PlaylistSongSortMode.ARTIST)) },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_quick_artist"),
        ) { Text(stringResource(R.string.ft_quick_sort_by_artist), maxLines = 1) }
        OutlinedButton(
            onClick = { applyDraftSort(sortPlaylistEntries(controller.draft.toList(), PlaylistSongSortMode.DURATION)) },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_quick_duration"),
        ) { Text(stringResource(R.string.ft_quick_sort_by_duration), maxLines = 1) }
        OutlinedButton(
            onClick = { applyDraftSort(controller.draft.toList().asReversed()) },
            enabled = enabled,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_quick_reverse"),
        ) { Text(stringResource(R.string.ft_quick_sort_reverse), maxLines = 1) }
    }
}

@Composable
internal fun PlaylistOrderSheet(
    playlist: PlaylistSummary,
    entries: List<PlaylistSong>,
    busy: Boolean,
    notice: ClientNotice?,
    conflict: Boolean,
    onSubmit: (List<String>) -> Unit,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    val controller = rememberPlaylistOrderController(playlist, entries, busy, conflict)
    FlareModalSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy && controller.draggedId == null,
        dismissHandle = dismissHandle,
        modifier = Modifier.testTag("playlist_order_dialog"),
    ) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val absorbBottom = rememberAbsorbBottomOverscroll()
        val maxSheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.84f).coerceIn(360.dp, 680.dp)
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).navigationBarsPadding().nestedScroll(absorbBottom),
        ) {
            FlareSheetHeader(
                title = stringResource(R.string.ft_library_order_title, playlist.displayName()),
                subtitle = pluralStringResource(R.plurals.ft_library_song_count, controller.draft.size, controller.draft.size),
                onClose = onDismiss,
                closeEnabled = !busy,
            )
            PlaylistOrderQuickSortRow(
                controller = controller,
                modifier = Modifier.padding(horizontal = FlareTokens.SpaceXl, vertical = FlareTokens.SpaceXs),
            )
            PlaylistOrderListContent(
                controller = controller,
                busy = busy,
                notice = notice,
                modifier = Modifier.weight(1f, fill = false).fillMaxWidth().padding(horizontal = FlareTokens.SpaceXl),
            )
            Row(
                Modifier.fillMaxWidth().padding(horizontal = FlareTokens.SpaceXl, vertical = FlareTokens.SpaceMd),
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(
                    onClick = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() },
                    enabled = !busy,
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_cancel"),
                ) { Text(stringResource(R.string.ft_library_cancel)) }
                Button(
                    enabled = controller.canEdit && controller.valid && controller.modified && controller.draggedId == null,
                    onClick = { onSubmit(controller.draft.map { it.song.id }) },
                    modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("playlist_order_save"),
                ) {
                    InlineBusyButtonContent(
                        busy = busy,
                        label = stringResource(R.string.ft_library_save),
                    )
                }
            }
        }
    }
}

private enum class LyricManagementOperation { REFRESH, RESCRAPE }

@Composable
internal fun LyricManagementSheet(
    online: Boolean,
    hasTiming: Boolean,
    refresh: suspend () -> Boolean,
    rescrape: suspend () -> Boolean,
    onAdjustTiming: () -> Unit,
    onSearch: () -> Unit,
    onDismiss: () -> Unit,
    onComplete: (replaced: Boolean, offlineCopyUpdated: Boolean) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var confirmingRescrape by remember { mutableStateOf(false) }
    var working by remember { mutableStateOf<LyricManagementOperation?>(null) }
    var errorMessage by remember { mutableStateOf<Int?>(null) }
    val busy = working != null

    LibrarySheet(busy, onDismiss, "lyric_management_sheet", blockDismissWhileBusy = true) {
        val dismiss = LocalFlareSheetDismiss.current
        fun execute(operation: LyricManagementOperation) {
            if (working != null) return
            working = operation
            errorMessage = null
            scope.launch {
                val result = try {
                    if (operation == LyricManagementOperation.RESCRAPE) rescrape() else refresh()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    errorMessage = when ((error as? ApiFailure)?.code) {
                        "LYRIC_RESCRAPE_NOT_FOUND" -> R.string.ft_lyric_management_no_match
                        "LYRIC_RESULT_CHANGED" -> R.string.ft_lyric_management_changed
                        "LYRIC_ONLINE_DISABLED" -> R.string.ft_lyric_management_lookup_disabled
                        else -> if (operation == LyricManagementOperation.RESCRAPE)
                            R.string.ft_lyric_management_rescrape_failed else R.string.ft_timeline_load_failed
                    }
                    working = null
                    return@launch
                }
                val complete = { onComplete(operation == LyricManagementOperation.RESCRAPE, result) }
                dismiss?.invoke(complete) ?: complete()
            }
        }

        Text(
            stringResource(if (confirmingRescrape) R.string.ft_lyric_management_rescrape else R.string.ft_lyric_management_title),
            style = MaterialTheme.typography.titleLarge,
        )
        if (confirmingRescrape) {
            Text(stringResource(R.string.ft_lyric_management_confirm), style = MaterialTheme.typography.bodyMedium)
            Button(
                enabled = online && !busy,
                onClick = { execute(LyricManagementOperation.RESCRAPE) },
                modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag("lyric_management_confirm"),
            ) {
                InlineBusyButtonContent(
                    busy = working == LyricManagementOperation.RESCRAPE,
                    label = stringResource(R.string.ft_lyric_management_rescrape),
                    busyLabel = stringResource(R.string.ft_lyric_management_rescraping),
                )
            }
        } else {
            LibraryActionRow(
                label = R.string.ft_lyric_management_refresh,
                icon = ClientIcons.Refresh,
                enabled = online && !busy,
                tag = "lyric_management_refresh",
                onClick = { execute(LyricManagementOperation.REFRESH) },
                loading = working == LyricManagementOperation.REFRESH,
                loadingLabel = R.string.ft_timeline_loading,
            )
            LibraryActionRow(R.string.ft_lyric_management_rescrape, ClientIcons.Sparkles, online && !busy, "lyric_management_rescrape", {
                errorMessage = null
                confirmingRescrape = true
            })
            LibraryActionRow(R.string.ft_timeline_title, ClientIcons.SleepTimer, online && hasTiming && !busy, "lyric_management_timeline", {
                dismiss?.invoke(onAdjustTiming) ?: onAdjustTiming()
            })
            LibraryActionRow(R.string.ft_lyric_workbench_search, ClientIcons.Search, online && !busy, "lyric_management_search", {
                dismiss?.invoke(onSearch) ?: onSearch()
            })
        }
        val status = if (working == null) {
            errorMessage ?: R.string.ft_offline_needs_network.takeUnless { online }
        } else {
            null
        }
        status?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        if (confirmingRescrape) {
            TextButton(
                enabled = !busy,
                onClick = { confirmingRescrape = false; errorMessage = null },
                modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin),
            ) { Text(stringResource(R.string.ft_cancel)) }
        } else {
            LibraryCloseButton(!busy, "lyric_management_close", onDismiss)
        }
    }
}

@Composable
private fun LibrarySheet(
    busy: Boolean,
    onDismiss: () -> Unit,
    tag: String,
    dismissHandle: FlareSheetDismissHandle? = null,
    blockDismissWhileBusy: Boolean = false,
    content: @Composable ColumnScope.() -> Unit,
) {
    FlareModalSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy,
        dismissHandle = dismissHandle,
        blockDismiss = busy && blockDismissWhileBusy,
        modifier = Modifier.testTag(tag),
    ) {
        val absorbBottom = rememberAbsorbBottomOverscroll()
        val maxSheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.86f).coerceIn(360.dp, 720.dp)
        Column(
            Modifier.fillMaxWidth().heightIn(max = maxSheetHeight).nestedScroll(absorbBottom).verticalScroll(rememberScrollState())
                .navigationBarsPadding().padding(horizontal = FlareTokens.SpaceXl, vertical = FlareTokens.SpaceMd),
            verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm), content = content,
        )
    }
}

@Composable
private fun LibraryActionRow(
    label: Int,
    icon: ImageVector,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
    destructive: Boolean = false,
    loading: Boolean = false,
    loadingLabel: Int? = null,
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin)
            .flarePressScale(enabled = enabled, pressedScale = 0.98f, interactionSource = rowInteraction)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag(tag)
            .padding(vertical = FlareTokens.SpaceMd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
    ) {
        val baseColor = when {
            destructive -> MaterialTheme.colorScheme.error
            loading -> MaterialTheme.colorScheme.primary
            else -> MaterialTheme.colorScheme.onSurface
        }
        val color = baseColor.copy(alpha = if (enabled || loading) 1f else .38f)
        if (loading) {
            Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = color)
            }
        } else {
            Icon(icon, null, Modifier.size(24.dp), tint = color)
        }
        Text(
            text = stringResource(if (loading && loadingLabel != null) loadingLabel else label),
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            modifier = Modifier
                .weight(1f)
                .then(if (loading) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier),
        )
    }
}

@Composable
internal fun InlineBusyButtonContent(
    busy: Boolean,
    label: String,
    busyLabel: String = stringResource(R.string.ft_library_saving),
    fontWeight: FontWeight? = null,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = if (busy) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
    ) {
        if (busy) {
            CircularProgressIndicator(
                modifier = Modifier.size(16.dp),
                strokeWidth = 2.dp,
                color = LocalContentColor.current,
            )
        }
        Text(
            text = if (busy) busyLabel else label,
            fontWeight = fontWeight,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun LibraryCloseButton(enabled: Boolean, tag: String, onClick: () -> Unit) {
    val sheetDismiss = LocalFlareSheetDismiss.current
    TextButton(
        onClick = { sheetDismiss?.invoke(onClick) ?: onClick() },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).testTag(tag),
    ) {
        Text(stringResource(R.string.ft_library_cancel))
    }
}

@Composable
private fun LibraryConflict() {
    Text(
        stringResource(R.string.ft_library_conflict), color = MaterialTheme.colorScheme.error,
        modifier = Modifier.testTag("library_conflict").semantics { liveRegion = LiveRegionMode.Polite },
    )
}

private fun String.codePointLength(): Int = codePointCount(0, length)
