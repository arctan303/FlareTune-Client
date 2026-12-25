package com.arcinks.flaretune.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.ScrollState
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import coil.ImageLoader
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.SongIdSearch
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSong
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.PlaylistTargetResult
import com.arcinks.flaretune.model.Song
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

internal fun copySongIdToClipboard(context: Context, song: Song): Boolean {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return false
    val reference = SongIdSearch.reference(song.id) ?: return false
    clipboard.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.ft_song_action_copy_id), reference))
    return true
}

private enum class SongActionPage(val title: Int) {
    INFORMATION(R.string.ft_song_action_information),
    ARTISTS(R.string.ft_choose_artist),
    LYRICS(R.string.ft_song_action_lyric_tools),
}

internal data class SongLyricTools(
    val refresh: suspend () -> Boolean,
    val rescrape: suspend () -> Boolean,
    val onOpenWorkbench: (() -> Unit)?,
    val onComplete: (replaced: Boolean, offlineCopyUpdated: Boolean) -> Unit,
)

/** Pure UI: the owner performs mutations, supplies busy/errors, and closes on success. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SongActionsSheet(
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
    online: Boolean = true,
    localPlayable: Boolean = song.canPlay,
    onAdjustTimeline: (() -> Unit)? = null,
    lyricTools: SongLyricTools? = null,
    onCopyId: (() -> Unit)? = null,
    onOpenSleepTimer: (() -> Unit)? = null,
    onEditSongInfo: (() -> Unit)? = null,
    onSelectArtist: ((Artist) -> Unit)? = null,
) {
    var showFavoriteGuidance by remember(song.id) { mutableStateOf(false) }
    var pendingAction by remember(song.id) { mutableStateOf<String?>(null) }
    var page by rememberSaveable(song.id, song.recordingVersion) { mutableStateOf<SongActionPage?>(null) }
    var confirmingRescrape by remember(song.id, song.recordingVersion) { mutableStateOf(false) }
    var lyricWorking by remember(song.id, song.recordingVersion) { mutableStateOf<LyricManagementOperation?>(null) }
    var lyricError by remember(song.id, song.recordingVersion) { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val sheetBusy = busy || lyricWorking != null
    LaunchedEffect(busy) { if (!busy) pendingAction = null }
    LaunchedEffect(page, lyricTools != null) {
        if (page == SongActionPage.LYRICS && lyricTools == null) onDismiss()
    }
    fun navigateBack() {
        if (sheetBusy) return
        lyricError = null
        when {
            confirmingRescrape -> confirmingRescrape = false
            page == SongActionPage.ARTISTS -> page = SongActionPage.INFORMATION
            else -> page = null
        }
    }
    fun executeLyricAction(operation: LyricManagementOperation) {
        val tools = lyricTools ?: return
        if (!online || busy || lyricWorking != null) return
        lyricWorking = operation
        lyricError = null
        scope.launch {
            val result = try {
                if (operation == LyricManagementOperation.RESCRAPE) tools.rescrape() else tools.refresh()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                lyricError = when ((error as? ApiFailure)?.code) {
                    "LYRIC_RESCRAPE_NOT_FOUND" -> R.string.ft_lyric_management_no_match
                    "LYRIC_RESULT_CHANGED" -> R.string.ft_lyric_management_changed
                    "LYRIC_ONLINE_DISABLED" -> R.string.ft_lyric_management_lookup_disabled
                    else -> if (operation == LyricManagementOperation.RESCRAPE)
                        R.string.ft_lyric_management_rescrape_failed else R.string.ft_timeline_load_failed
                }
                lyricWorking = null
                return@launch
            }
            tools.onComplete(operation == LyricManagementOperation.RESCRAPE, result)
        }
    }
    val subtitle = remember(song.artist, song.durationSeconds) {
        listOfNotNull(
            song.artist.takeIf { it.isNotBlank() },
            song.durationSeconds.takeIf { it > 0 }?.let { formatTime((it * 1000).toLong()) },
        ).joinToString(" · ")
    }
    SongActionSheetFrame(
        page = page,
        busy = sheetBusy,
        onDismiss = onDismiss,
        dismissHandle = dismissHandle,
        onNavigateBack = if (page != null) ::navigateBack else null,
    ) { shownPage ->
        Row(
            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
        ) {
            if (shownPage != null) {
                ActionIcon(
                    icon = ClientIcons.ChevronLeft,
                    description = stringResource(R.string.ft_back),
                    onClick = ::navigateBack,
                    enabled = !sheetBusy,
                    modifier = Modifier.testTag("song_actions_back"),
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    shownPage?.let { stringResource(it.title) } ?: song.title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val headingSubtitle = if (shownPage == null) subtitle else song.title
                if (headingSubtitle.isNotBlank()) {
                    Text(
                        headingSubtitle,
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
                enabled = !sheetBusy,
                modifier = Modifier.testTag("song_actions_close"),
            )
        }
        HorizontalDivider(color = FlareTokens.dividerColor())
        notice?.let { Notice(it) }
        val context = LocalContext.current
        when (shownPage) {
            SongActionPage.INFORMATION -> {
                val songArtists = remember(song.artists, song.artist, song.artistId, song.source) {
                    val structured = song.artists.filter { it.name.isNotBlank() }.map {
                        Artist(id = it.id, name = it.name.trim(), source = it.source ?: song.source)
                    }
                    if (structured.isNotEmpty()) structured
                    else if (song.artist.isNotBlank()) listOf(Artist(id = song.artistId, name = song.artist.trim(), source = song.source))
                    else emptyList()
                }
                val artistTrailing = when {
                    songArtists.size == 1 -> songArtists[0].name
                    songArtists.size == 2 -> "${songArtists[0].name} / ${songArtists[1].name}"
                    songArtists.size > 2 -> stringResource(R.string.ft_artists_count_summary, songArtists[0].name, songArtists.size)
                    else -> song.artist
                }
                val infoSource = musicSourceName(song.source)
                val infoDuration = if (song.durationSeconds > 0) {
                    val total = song.durationSeconds.toLong()
                    String.format(java.util.Locale.US, "%d:%02d", total / 60, total % 60)
                } else ""
                val infoSize = song.audioSizeBytes?.takeIf { it > 0 }?.let { bytes ->
                    if (bytes >= 1024L * 1024L) {
                        String.format(java.util.Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
                    } else {
                        "${maxOf(1L, (bytes + 512L) / 1024L)} KB"
                    }
                }.orEmpty()
                val infoAudio = listOf(infoDuration, infoSize).filter(String::isNotBlank).joinToString(" · ")
                val infoGain = song.trackGainDb?.let { db ->
                    val sign = if (db > 0) "+" else ""
                    String.format(java.util.Locale.US, "%s%.1f dB", sign, db)
                }.orEmpty()
                if (artistAvailable) {
                    LibraryActionRow(
                        label = R.string.ft_song_info_artist_label,
                        icon = ClientIcons.Artist,
                        enabled = !busy && online,
                        tag = "song_action_artist",
                        onClick = {
                            if (songArtists.size > 1) page = SongActionPage.ARTISTS
                            else onArtist()
                        },
                        opensPage = true,
                        trailingText = artistTrailing.takeIf(String::isNotBlank),
                    )
                }
                if (albumAvailable) {
                    LibraryActionRow(
                        label = R.string.ft_album,
                        icon = ClientIcons.Disc,
                        enabled = !busy && online,
                        tag = "song_action_album",
                        onClick = onAlbum,
                        opensPage = true,
                        trailingText = song.album.takeIf(String::isNotBlank),
                    )
                }
                if (infoSource.isNotBlank()) {
                    SongInfoDetailRow(R.string.ft_song_info_source, ClientIcons.Globe, infoSource)
                }
                if (infoAudio.isNotBlank()) {
                    SongInfoDetailRow(R.string.ft_song_info_audio, ClientIcons.Storage, infoAudio)
                }
                if (infoGain.isNotBlank()) {
                    SongInfoDetailRowText("ReplayGain", ClientIcons.Equalizer, infoGain)
                }
                HorizontalDivider(color = FlareTokens.dividerColor())
                LibraryActionRow(R.string.ft_library_copy_song_info, ClientIcons.Copy, !busy, "song_action_copy_info", {
                    if (onCopyInfo != null) onCopyInfo() else copySongInfoToClipboard(context, song)
                })
                if (SongIdSearch.reference(song.id) != null) {
                    LibraryActionRow(R.string.ft_song_action_copy_id, ClientIcons.Hash, !busy, "song_action_copy_id", {
                        if (onCopyId != null) onCopyId() else copySongIdToClipboard(context, song)
                    })
                }
                onEditSongInfo?.let {
                    LibraryActionRow(
                        R.string.ft_catalog_edit_song_info,
                        ClientIcons.Edit,
                        !busy && online,
                        "song_action_edit_info",
                        it,
                    )
                }
                return@SongActionSheetFrame
            }
            SongActionPage.ARTISTS -> {
                val songArtists = remember(song.artists, song.artist, song.artistId, song.source) {
                    song.artists.filter { it.name.isNotBlank() }.map {
                        Artist(id = it.id, name = it.name.trim(), source = it.source ?: song.source)
                    }
                }
                songArtists.forEach { artist ->
                    SongInfoSelectableRow(
                        label = artist.name,
                        icon = ClientIcons.Artist,
                        enabled = !busy && online,
                        tag = "artist_chooser_${artist.id ?: artist.name}",
                        onClick = { onSelectArtist?.invoke(artist) ?: onArtist() },
                    )
                }
                return@SongActionSheetFrame
            }
            SongActionPage.LYRICS -> {
                SongLyricToolRows(
                    online = online,
                    busy = sheetBusy,
                    working = lyricWorking,
                    confirmingRescrape = confirmingRescrape,
                    errorMessage = lyricError,
                    onRefresh = { executeLyricAction(LyricManagementOperation.REFRESH) },
                    onRequestRescrape = { lyricError = null; confirmingRescrape = true },
                    onConfirmRescrape = { executeLyricAction(LyricManagementOperation.RESCRAPE) },
                    onCancelRescrape = ::navigateBack,
                    onAdjustTimeline = onAdjustTimeline,
                    onOpenWorkbench = lyricTools?.onOpenWorkbench,
                )
                return@SongActionSheetFrame
            }
            null -> Unit
        }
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
        LibraryActionRow(R.string.ft_library_quick_playlist, ClientIcons.PlaylistAdd, !busy && online, "song_action_playlist", onAddToPlaylist)
        LibraryActionRow(
            R.string.ft_song_action_information, ClientIcons.Disc, !busy, "song_action_information",
            { page = SongActionPage.INFORMATION }, opensPage = true,
        )
        when {
            lyricTools != null -> LibraryActionRow(
                R.string.ft_song_action_lyric_tools, ClientIcons.Lyrics, !busy, "song_action_lyric_tools",
                { page = SongActionPage.LYRICS }, opensPage = true,
            )
            onAdjustTimeline != null -> LibraryActionRow(
                R.string.ft_timeline_title, ClientIcons.Lyrics, !busy, "song_action_lyric_timeline", onAdjustTimeline,
            )
        }
        onOpenSleepTimer?.let {
            LibraryActionRow(
                R.string.ft_sleep_timer_title, ClientIcons.SleepTimer, !busy, "song_action_sleep_timer", it,
                detail = rememberLiveSleepTimerSubtitle(),
            )
        }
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
    }
}

@Composable
private fun SongActionSheetFrame(
    page: SongActionPage?,
    busy: Boolean,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle?,
    onNavigateBack: (() -> Unit)?,
    content: @Composable ColumnScope.(SongActionPage?) -> Unit,
) {
    val rootScroll = rememberScrollState()
    val offset = with(LocalDensity.current) { 24.dp.roundToPx() } *
        if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    FlareModalSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy,
        dismissHandle = dismissHandle,
        blockDismiss = busy,
        onNavigateBack = onNavigateBack,
        modifier = Modifier.testTag("song_actions_sheet"),
    ) {
        AnimatedContent(
            targetState = page,
            modifier = Modifier.fillMaxWidth().clipToBounds(),
            transitionSpec = { secondaryPageTransition(forward = targetState != null, offsetPx = offset) },
            label = "song_actions_page",
        ) { shownPage ->
            LibrarySheetContent(
                scrollState = if (shownPage == null) rootScroll else rememberScrollState(),
                modifier = Modifier.blockInactivePage(shownPage == page),
            ) { content(shownPage) }
        }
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
    initialName: String = "",
) {
    val id = playlist?.id
    val baseRevision by rememberSaveable(id) { mutableStateOf(playlist?.revision) }
    var name by rememberSaveable(id, initialName) { mutableStateOf(playlist?.name ?: initialName) }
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

private enum class PlaylistActionsSubpage {
    MAIN,
    SORT,
    FILTER,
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
    onEditInfo: (() -> Unit)? = null,
    onChangeCover: (() -> Unit)? = null,
    onResetCover: (() -> Unit)? = null,
    onDelete: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    resolveTracksOnPlayback: Boolean = false,
    sortSelected: PlaylistSongSortMode? = null,
    onSelectSort: ((PlaylistSongSortMode) -> Unit)? = null,
    sources: List<String> = emptyList(),
    selectedSource: String = "",
    onSelectSource: ((String) -> Unit)? = null,
) {
    val isFav = playlist.kind == "favorite"
    val name = playlist.displayName()
    val previewCovers = remember(playlist) { playlist.previewCovers }
    val subtitle = remember(playlist.songCount, playlist.description) {
        playlist.description.takeIf { it.isNotBlank() }
    }
    var pendingAction by remember(playlist.id) { mutableStateOf<String?>(null) }
    var subpage by remember(playlist.id) { mutableStateOf(PlaylistActionsSubpage.MAIN) }
    LaunchedEffect(busy) { if (!busy) pendingAction = null }
    BackHandler(enabled = subpage != PlaylistActionsSubpage.MAIN) {
        subpage = PlaylistActionsSubpage.MAIN
    }
    LibrarySheet(busy, onDismiss, "playlist_actions_sheet", dismissHandle = dismissHandle) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val closeSheet: () -> Unit = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() }
        val trackCount = detailTracks?.size ?: playlist.songCount
        val canManageTracks = !busy && !detailLoading
        val canPlay = if (detailTracks != null) {
            canManageTracks && detailTracks.any { resolveTracksOnPlayback || it.canPlay }
        } else {
            !busy && trackCount > 0
        }
        val showSortEntry = detailTracks != null && sortSelected != null && onSelectSort != null && trackCount > 1
        val showFilterEntry = detailTracks != null && onSelectSource != null && (sources.size > 1 || selectedSource.isNotEmpty())

        AnimatedContent(
            targetState = subpage,
            transitionSpec = {
                if (targetState != PlaylistActionsSubpage.MAIN) {
                    (slideInHorizontally(tween(200)) { it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { -it / 6 } + fadeOut(tween(140)))
                } else {
                    (slideInHorizontally(tween(200)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { it / 6 } + fadeOut(tween(140)))
                }
            },
            label = "playlist_actions_subpage",
        ) { page ->
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
            ) {
                when (page) {
                    PlaylistActionsSubpage.MAIN -> {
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
                            ActionIcon(
                                icon = ClientIcons.Close,
                                description = stringResource(R.string.ft_close),
                                onClick = closeSheet,
                                enabled = !busy,
                                modifier = Modifier.testTag("playlist_actions_close"),
                            )
                        }
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
                            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                            verticalAlignment = Alignment.Top,
                        ) {
                            SongQuickActionTile(
                                label = stringResource(R.string.ft_quick_play_all),
                                icon = ClientIcons.Play,
                                enabled = canPlay,
                                tag = "playlist_menu_play",
                                onClick = onPlayAll,
                                modifier = Modifier.weight(1f),
                            )
                            SongQuickActionTile(
                                label = stringResource(R.string.ft_quick_shuffle),
                                icon = ClientIcons.Shuffle,
                                enabled = canPlay,
                                tag = "playlist_menu_shuffle",
                                onClick = onShuffle,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (showSortEntry && sortSelected != null) {
                            val currentSortLabel = stringResource(playlistTrackSortLabels.getValue(sortSelected))
                            LibraryActionRow(
                                label = R.string.ft_sort_label,
                                icon = ClientIcons.Sort,
                                enabled = canManageTracks,
                                tag = "playlist_sort_button",
                                onClick = { subpage = PlaylistActionsSubpage.SORT },
                                opensPage = true,
                                trailingText = currentSortLabel,
                            )
                        }
                        if (showFilterEntry) {
                            val currentSourceLabel = if (selectedSource.isEmpty()) {
                                stringResource(R.string.ft_all)
                            } else {
                                musicSourceName(selectedSource)
                            }
                            LibraryActionRow(
                                label = R.string.ft_filter_label,
                                icon = ClientIcons.Filter,
                                enabled = canManageTracks,
                                tag = "playlist_filter_button",
                                onClick = { subpage = PlaylistActionsSubpage.FILTER },
                                opensPage = true,
                                trailingText = currentSourceLabel,
                            )
                        }
                        LibraryActionRow(
                            R.string.ft_listening_enqueue,
                            ClientIcons.PlaylistAdd,
                            canPlay,
                            "playlist_menu_enqueue",
                            onEnqueue,
                        )
                        LibraryActionRow(
                            R.string.ft_listening_add_songs,
                            ClientIcons.Plus,
                            !busy,
                            "playlist_menu_add",
                            onAddSongs,
                        )
                        LibraryActionRow(
                            R.string.ft_multiselect_manage,
                            ClientIcons.Check,
                            canManageTracks && trackCount > 0,
                            "playlist_menu_multiselect",
                            onMultiSelect,
                        )
                        if (!isFav) {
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
                                HorizontalDivider(color = FlareTokens.dividerColor())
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

                    PlaylistActionsSubpage.SORT -> {
                        PlaylistSubmenuHeader(
                            title = stringResource(R.string.ft_sort_label),
                            onBack = { subpage = PlaylistActionsSubpage.MAIN },
                            onClose = closeSheet,
                            enabled = !busy,
                        )
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        if (sortSelected != null && onSelectSort != null) {
                            playlistTrackSortLabels.forEach { (mode, labelRes) ->
                                PlaylistSubmenuOptionRow(
                                    label = stringResource(labelRes),
                                    selected = sortSelected == mode,
                                    enabled = canManageTracks,
                                    tag = "playlist_sort_option_${mode.name}",
                                    onClick = { onSelectSort(mode) },
                                )
                            }
                        }
                    }

                    PlaylistActionsSubpage.FILTER -> {
                        PlaylistSubmenuHeader(
                            title = stringResource(R.string.ft_filter_label),
                            onBack = { subpage = PlaylistActionsSubpage.MAIN },
                            onClose = closeSheet,
                            enabled = !busy,
                        )
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        if (onSelectSource != null) {
                            (listOf("") + sources).forEach { key ->
                                PlaylistSubmenuOptionRow(
                                    label = if (key.isEmpty()) stringResource(R.string.ft_all) else musicSourceName(key),
                                    selected = selectedSource == key,
                                    enabled = canManageTracks,
                                    tag = "playlist_source_" + key.ifEmpty { "all" },
                                    onClick = { onSelectSource(key) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistSubmenuHeader(
    title: String,
    onBack: () -> Unit,
    onClose: () -> Unit,
    enabled: Boolean,
    backTag: String = "playlist_submenu_back",
    closeTag: String = "playlist_actions_close",
) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ActionIcon(
            icon = ClientIcons.ChevronLeft,
            description = stringResource(R.string.ft_back),
            onClick = onBack,
            enabled = enabled,
            modifier = Modifier.testTag(backTag),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ActionIcon(
            icon = ClientIcons.Close,
            description = stringResource(R.string.ft_close),
            onClick = onClose,
            enabled = enabled,
            modifier = Modifier.testTag(closeTag),
        )
    }
}

@Composable
private fun PlaylistSubmenuOptionRow(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val rowInteraction = remember { MutableInteractionSource() }
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = FlareTokens.TouchTargetMin)
            .flarePressScale(enabled = enabled, pressedScale = 0.98f, interactionSource = rowInteraction)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(vertical = FlareTokens.SpaceMd)
            .testTag(tag)
            .semantics { this.selected = selected },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                ClientIcons.Check,
                null,
                Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

private enum class AllSongsActionsSubpage {
    MAIN,
    SORT,
    FILTER,
}

private val allSongsSortOptions = listOf(
    "desc" to R.string.ft_listening_sort_newest,
    "asc" to R.string.ft_listening_sort_oldest,
)

private fun allSongsSortLabelRes(sort: String): Int =
    allSongsSortOptions.firstOrNull { it.first == sort }?.second ?: R.string.ft_listening_sort_newest

/**
 * Actions menu for the All Songs page, aligned with [PlaylistActionsSheet]:
 * quick play/shuffle tiles, list actions, and Sort / Filter subpages.
 */
@Composable
internal fun AllSongsActionsSheet(
    leadSong: Song?,
    trackCount: Int,
    canPlay: Boolean,
    loading: Boolean,
    loader: ImageLoader?,
    sort: String,
    onSelectSort: (String) -> Unit,
    sources: List<String>,
    selectedSource: String,
    onSelectSource: (String) -> Unit,
    onPlayAll: () -> Unit,
    onShuffle: () -> Unit,
    onEnqueue: () -> Unit,
    onMultiSelect: () -> Unit,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    var subpage by remember { mutableStateOf(AllSongsActionsSubpage.MAIN) }
    BackHandler(enabled = subpage != AllSongsActionsSubpage.MAIN) {
        subpage = AllSongsActionsSubpage.MAIN
    }
    LibrarySheet(false, onDismiss, "all_songs_actions_sheet", dismissHandle = dismissHandle) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val closeSheet: () -> Unit = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() }
        val hasTracks = trackCount > 0 && !loading
        val canPlayNow = hasTracks && canPlay
        val showSortEntry = trackCount > 1
        val showFilterEntry = sources.size > 1 || selectedSource.isNotEmpty()

        AnimatedContent(
            targetState = subpage,
            transitionSpec = {
                if (targetState != AllSongsActionsSubpage.MAIN) {
                    (slideInHorizontally(tween(200)) { it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { -it / 6 } + fadeOut(tween(140)))
                } else {
                    (slideInHorizontally(tween(200)) { -it / 5 } + fadeIn(tween(180))) togetherWith
                        (slideOutHorizontally(tween(160)) { it / 6 } + fadeOut(tween(140)))
                }
            },
            label = "all_songs_actions_subpage",
        ) { page ->
            Column(
                Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
            ) {
                when (page) {
                    AllSongsActionsSubpage.MAIN -> {
                        Row(
                            Modifier.fillMaxWidth().padding(bottom = FlareTokens.SpaceXs),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                        ) {
                            if (leadSong != null) {
                                Artwork(
                                    song = leadSong,
                                    loader = loader,
                                    modifier = Modifier.size(56.dp),
                                    radius = 10.dp,
                                    placeholderSize = 24.dp,
                                    decodeSize = 56.dp,
                                )
                            } else {
                                PlaylistCoverArt(
                                    name = stringResource(R.string.ft_all_songs),
                                    customCoverUrl = null,
                                    previewCovers = emptyList(),
                                    isFavorite = false,
                                    loader = loader,
                                    fallbackIcon = ClientIcons.Music,
                                    modifier = Modifier.size(56.dp),
                                    radius = 10.dp,
                                )
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    stringResource(R.string.ft_all_songs),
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
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            ActionIcon(
                                icon = ClientIcons.Close,
                                description = stringResource(R.string.ft_close),
                                onClick = closeSheet,
                                modifier = Modifier.testTag("all_songs_actions_close"),
                            )
                        }
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        Row(
                            Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
                            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                            verticalAlignment = Alignment.Top,
                        ) {
                            SongQuickActionTile(
                                label = stringResource(R.string.ft_quick_play_all),
                                icon = ClientIcons.Play,
                                enabled = canPlayNow,
                                tag = "all_songs_menu_play",
                                onClick = onPlayAll,
                                modifier = Modifier.weight(1f),
                            )
                            SongQuickActionTile(
                                label = stringResource(R.string.ft_quick_shuffle),
                                icon = ClientIcons.Shuffle,
                                enabled = canPlayNow && trackCount > 1,
                                tag = "all_songs_menu_shuffle",
                                onClick = onShuffle,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (showSortEntry) {
                            LibraryActionRow(
                                label = R.string.ft_sort_label,
                                icon = ClientIcons.Sort,
                                enabled = hasTracks,
                                tag = "all_songs_menu_sort",
                                onClick = { subpage = AllSongsActionsSubpage.SORT },
                                opensPage = true,
                                trailingText = stringResource(allSongsSortLabelRes(sort)),
                            )
                        }
                        if (showFilterEntry) {
                            val currentSourceLabel = if (selectedSource.isEmpty()) {
                                stringResource(R.string.ft_all)
                            } else {
                                musicSourceName(selectedSource)
                            }
                            LibraryActionRow(
                                label = R.string.ft_filter_label,
                                icon = ClientIcons.Filter,
                                // Stay reachable on an empty filtered page so the user can switch back to All.
                                enabled = !loading,
                                tag = "all_songs_menu_filter",
                                onClick = { subpage = AllSongsActionsSubpage.FILTER },
                                opensPage = true,
                                trailingText = currentSourceLabel,
                            )
                        }
                        LibraryActionRow(
                            R.string.ft_listening_enqueue,
                            ClientIcons.PlaylistAdd,
                            canPlayNow,
                            "all_songs_menu_enqueue",
                            onEnqueue,
                        )
                        LibraryActionRow(
                            R.string.ft_multiselect_manage,
                            ClientIcons.Check,
                            hasTracks,
                            "all_songs_menu_multiselect",
                            onMultiSelect,
                        )
                    }

                    AllSongsActionsSubpage.SORT -> {
                        PlaylistSubmenuHeader(
                            title = stringResource(R.string.ft_sort_label),
                            onBack = { subpage = AllSongsActionsSubpage.MAIN },
                            onClose = closeSheet,
                            enabled = true,
                            backTag = "all_songs_submenu_back",
                            closeTag = "all_songs_actions_close",
                        )
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        allSongsSortOptions.forEach { (key, labelRes) ->
                            PlaylistSubmenuOptionRow(
                                label = stringResource(labelRes),
                                selected = sort == key,
                                enabled = hasTracks,
                                tag = "all_songs_sort_option_$key",
                                onClick = { onSelectSort(key) },
                            )
                        }
                    }

                    AllSongsActionsSubpage.FILTER -> {
                        PlaylistSubmenuHeader(
                            title = stringResource(R.string.ft_filter_label),
                            onBack = { subpage = AllSongsActionsSubpage.MAIN },
                            onClose = closeSheet,
                            enabled = true,
                            backTag = "all_songs_submenu_back",
                            closeTag = "all_songs_actions_close",
                        )
                        HorizontalDivider(color = FlareTokens.dividerColor())
                        (listOf("") + sources).forEach { key ->
                            PlaylistSubmenuOptionRow(
                                label = if (key.isEmpty()) stringResource(R.string.ft_all) else musicSourceName(key),
                                selected = selectedSource == key,
                                enabled = !loading,
                                tag = "all_songs_source_" + key.ifEmpty { "all" },
                                onClick = { onSelectSource(key) },
                            )
                        }
                    }
                }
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
    onMultiSelect: () -> Unit,
    onAddToPlaylist: (() -> Unit)?,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    savedToLibrary: Boolean? = null,
    saveToLibraryEnabled: Boolean = false,
    onToggleLibrary: () -> Unit = {},
    saveLibraryNotice: ClientNotice? = null,
    onPlay: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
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
        HorizontalDivider(color = FlareTokens.dividerColor())
        if (onPlay != null && onShuffle != null) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                verticalAlignment = Alignment.Top,
            ) {
                SongQuickActionTile(
                    label = stringResource(R.string.ft_play),
                    icon = ClientIcons.Play,
                    enabled = hasTracks,
                    tag = "album_menu_play",
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                )
                SongQuickActionTile(
                    label = stringResource(R.string.ft_quick_shuffle),
                    icon = ClientIcons.Shuffle,
                    enabled = hasTracks,
                    tag = "album_menu_shuffle",
                    onClick = onShuffle,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (savedToLibrary != null) {
            val label = if (savedToLibrary) R.string.ft_personal_library_remove else R.string.ft_personal_library_add
            LibraryActionRow(
                label, if (savedToLibrary) ClientIcons.StarFilled else ClientIcons.Star,
                saveToLibraryEnabled, "album_toggle_library", onToggleLibrary,
            )
            saveLibraryNotice?.let { Notice(it) }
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
        HorizontalDivider(color = FlareTokens.dividerColor())
        Row(
            Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
            horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            verticalAlignment = Alignment.Top,
        ) {
            SongQuickActionTile(
                label = stringResource(R.string.ft_play),
                icon = ClientIcons.Play,
                enabled = canPlaySongs,
                tag = "artist_menu_play",
                onClick = onPlay,
                modifier = Modifier.weight(1f),
            )
            SongQuickActionTile(
                label = stringResource(R.string.ft_quick_shuffle),
                icon = ClientIcons.Shuffle,
                enabled = canPlaySongs,
                tag = "artist_menu_shuffle",
                onClick = onShuffle,
                modifier = Modifier.weight(1f),
            )
        }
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
            HorizontalDivider(color = FlareTokens.dividerColor())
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
    onEnqueue: () -> Unit,
    onDismiss: () -> Unit,
    dismissHandle: FlareSheetDismissHandle? = null,
    onPlay: (() -> Unit)? = null,
    onShuffle: (() -> Unit)? = null,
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
        HorizontalDivider(color = FlareTokens.dividerColor())
        if (onPlay != null && onShuffle != null) {
            Row(
                Modifier.fillMaxWidth().padding(vertical = FlareTokens.SpaceXs),
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                verticalAlignment = Alignment.Top,
            ) {
                SongQuickActionTile(
                    label = stringResource(R.string.ft_play),
                    icon = ClientIcons.Play,
                    enabled = hasTracks,
                    tag = "favorites_menu_play",
                    onClick = onPlay,
                    modifier = Modifier.weight(1f),
                )
                SongQuickActionTile(
                    label = stringResource(R.string.ft_quick_shuffle),
                    icon = ClientIcons.Shuffle,
                    enabled = hasTracks,
                    tag = "favorites_menu_shuffle",
                    onClick = onShuffle,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        LibraryActionRow(R.string.ft_listening_enqueue, ClientIcons.Queue, hasTracks, "favorites_enqueue", onEnqueue)
    }
}

private enum class LyricManagementOperation { REFRESH, RESCRAPE }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SongLyricToolRows(
    online: Boolean,
    busy: Boolean,
    working: LyricManagementOperation?,
    confirmingRescrape: Boolean,
    errorMessage: Int?,
    onRefresh: () -> Unit,
    onRequestRescrape: () -> Unit,
    onConfirmRescrape: () -> Unit,
    onCancelRescrape: () -> Unit,
    onAdjustTimeline: (() -> Unit)?,
    onOpenWorkbench: (() -> Unit)?,
) {
    val actionsEnabled = online && !busy && !confirmingRescrape
    LibraryActionRow(
        label = R.string.ft_lyric_management_refresh,
        icon = ClientIcons.Refresh,
        enabled = actionsEnabled,
        tag = "lyric_management_refresh",
        onClick = onRefresh,
        loading = working == LyricManagementOperation.REFRESH,
        loadingLabel = R.string.ft_timeline_loading,
    )
    AnimatedContent(
        targetState = confirmingRescrape,
        transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
        label = "lyric_rescrape_confirm_row",
    ) { confirming ->
        if (!confirming) {
            LibraryActionRow(
                R.string.ft_lyric_management_rescrape, ClientIcons.Sparkles, actionsEnabled,
                "lyric_management_rescrape", onRequestRescrape,
            )
        } else {
            val rescraping = working == LyricManagementOperation.RESCRAPE
            val cancelEnabled = !busy
            val confirmEnabled = online && !busy
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = FlareTokens.TouchTargetMin)
                    .padding(vertical = FlareTokens.SpaceXs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
            ) {
                Icon(
                    imageVector = ClientIcons.Sparkles,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = stringResource(
                            if (rescraping) R.string.ft_lyric_management_rescraping
                            else R.string.ft_lyric_management_confirm_title,
                        ),
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (!rescraping) {
                        Text(
                            text = stringResource(R.string.ft_lyric_management_confirm_short),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(FlareTokens.TouchTargetMin)
                            .clip(CircleShape)
                            .clickable(
                                enabled = cancelEnabled,
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.ft_cancel),
                                onClick = onCancelRescrape,
                            )
                            .testTag("lyric_management_cancel"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = if (cancelEnabled) 0.10f else 0.05f)),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = ClientIcons.Close,
                                contentDescription = stringResource(R.string.ft_cancel),
                                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (cancelEnabled) 0.85f else 0.35f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .size(FlareTokens.TouchTargetMin)
                            .clip(CircleShape)
                            .clickable(
                                enabled = confirmEnabled,
                                role = Role.Button,
                                onClickLabel = stringResource(R.string.ft_lyric_management_rescrape),
                                onClick = onConfirmRescrape,
                            )
                            .testTag("lyric_management_confirm"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        rescraping -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.18f)
                                        confirmEnabled -> MaterialTheme.colorScheme.onSurface
                                        else -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.14f)
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (rescraping) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                            } else {
                                Icon(
                                    imageVector = ClientIcons.Check,
                                    contentDescription = stringResource(R.string.ft_lyric_management_rescrape),
                                    tint = if (confirmEnabled) MaterialTheme.colorScheme.surface
                                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
                                    modifier = Modifier.size(18.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (working == null) {
        val status = errorMessage ?: R.string.ft_offline_needs_network.takeUnless { online }
        status?.let {
            Text(
                stringResource(it),
                style = MaterialTheme.typography.bodyMedium,
                color = if (errorMessage != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
    }
    LibraryActionRow(
        R.string.ft_timeline_title, ClientIcons.SleepTimer, actionsEnabled && onAdjustTimeline != null,
        "lyric_management_timeline", { onAdjustTimeline?.invoke() },
    )
    onOpenWorkbench?.let {
        LibraryActionRow(
            R.string.ft_lyric_workbench_title, ClientIcons.Translate, actionsEnabled,
            "lyric_management_workbench", it,
        )
    }
}

@Composable
private fun LibrarySheet(
    busy: Boolean,
    onDismiss: () -> Unit,
    tag: String,
    dismissHandle: FlareSheetDismissHandle? = null,
    scrollState: ScrollState = rememberScrollState(),
    onNavigateBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    FlareModalSheet(
        onDismissRequest = { if (!busy) onDismiss() },
        sheetGesturesEnabled = !busy,
        dismissHandle = dismissHandle,
        onNavigateBack = onNavigateBack,
        modifier = Modifier.testTag(tag),
    ) { LibrarySheetContent(scrollState, content = content) }
}

@Composable
private fun LibrarySheetContent(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val absorbBottom = rememberAbsorbBottomOverscroll()
    val maxSheetHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.86f).coerceIn(360.dp, 720.dp)
    Column(
        modifier.fillMaxWidth().heightIn(max = maxSheetHeight).nestedScroll(absorbBottom).verticalScroll(scrollState)
            .navigationBarsPadding().padding(horizontal = FlareTokens.SpaceXl, vertical = FlareTokens.SpaceMd),
        verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm), content = content,
    )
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
    opensPage: Boolean = false,
    detail: String? = null,
    trailingText: String? = null,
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
            .then(
                if (trailingText != null) Modifier.semantics { stateDescription = trailingText } else Modifier,
            )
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
        Column(Modifier.weight(1f)) {
            Text(
                text = stringResource(if (loading && loadingLabel != null) loadingLabel else label),
                style = MaterialTheme.typography.bodyLarge,
                color = color,
                modifier = if (loading) Modifier.semantics { liveRegion = LiveRegionMode.Polite } else Modifier,
            )
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (trailingText != null) {
            Text(
                text = trailingText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 190.dp),
            )
        }
        if (opensPage) Icon(ClientIcons.ChevronRight, null, Modifier.size(18.dp), tint = if (trailingText != null) MaterialTheme.colorScheme.onSurfaceVariant else color)
    }
}

@Composable
private fun SongInfoDetailRow(label: Int, icon: ImageVector, value: String) =
    SongInfoDetailRowText(stringResource(label), icon, value)

@Composable
private fun SongInfoDetailRowText(label: String, icon: ImageVector, value: String) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = FlareTokens.TouchTargetMin).padding(vertical = FlareTokens.SpaceMd),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FlareTokens.SpaceBase),
    ) {
        Icon(icon, null, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.weight(1f))
        Text(
            value,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 200.dp),
        )
    }
}

@Composable
private fun SongInfoSelectableRow(
    label: String,
    icon: ImageVector,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val rowInteraction = remember { MutableInteractionSource() }
    val color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .38f)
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
        Icon(icon, null, Modifier.size(24.dp), tint = color)
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(ClientIcons.ChevronRight, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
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
