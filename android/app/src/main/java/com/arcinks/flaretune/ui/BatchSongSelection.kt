package com.arcinks.flaretune.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.ListeningOrigin
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.flareGlassSurface

internal enum class BatchRemoveMode { NONE, PLAYLIST, FAVORITE, HISTORY }

internal data class DockMultiSelectAction(
    val tag: String,
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val destructive: Boolean = false,
)

internal data class DockMultiSelectConfig(
    val ownerKey: String,
    val actions: List<DockMultiSelectAction>,
)

@Stable
internal class DockMultiSelectHost {
    var activeConfig by mutableStateOf<DockMultiSelectConfig?>(null)
        private set

    private var activeDispatch: ((String) -> Unit)? = null

    fun update(config: DockMultiSelectConfig, onAction: (String) -> Unit) {
        activeDispatch = onAction
        if (activeConfig != config) {
            activeConfig = config
        }
    }

    fun dispatch(tag: String) {
        activeDispatch?.invoke(tag)
    }

    fun unregister(ownerKey: String) {
        if (activeConfig?.ownerKey == ownerKey) {
            activeConfig = null
            activeDispatch = null
        }
    }

    fun retainOwner(expectedOwnerKey: String?) {
        val current = activeConfig?.ownerKey ?: return
        if (current != expectedOwnerKey) {
            activeConfig = null
            activeDispatch = null
        }
    }
}

internal val LocalDockMultiSelectHost = staticCompositionLocalOf<DockMultiSelectHost?> { null }

@Stable
internal class SongMultiSelectState {
    var active by mutableStateOf(false)
    var selectedIds by mutableStateOf<Set<String>>(emptySet())

    fun enter(initialId: String? = null) {
        active = true
        if (!initialId.isNullOrBlank()) {
            selectedIds = selectedIds + initialId
        }
    }

    fun exit() {
        active = false
        selectedIds = emptySet()
    }

    fun toggle(id: String) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
    }

    fun allSelected(visibleIds: List<String>): Boolean =
        visibleIds.isNotEmpty() && visibleIds.all { it in selectedIds }

    fun toggleSelectAll(visibleIds: List<String>) {
        if (visibleIds.isEmpty()) return
        selectedIds = if (allSelected(visibleIds)) {
            selectedIds - visibleIds.toSet()
        } else {
            selectedIds + visibleIds
        }
    }

    fun prune(validIds: Set<String>) {
        if (selectedIds.isNotEmpty()) {
            val pruned = selectedIds.intersect(validIds)
            if (pruned.size != selectedIds.size) selectedIds = pruned
        }
    }

    fun selectedSongs(available: List<Song>): List<Song> {
        if (selectedIds.isEmpty()) return emptyList()
        return available.filter { it.id in selectedIds }.distinctBy { it.id }
    }
}

@Composable
internal fun rememberSongMultiSelectState(): SongMultiSelectState = remember { SongMultiSelectState() }

@Composable
internal fun MultiSelectTopBar(
    selectedCount: Int,
    allSelected: Boolean,
    tagPrefix: String,
    onSelectAllToggle: () -> Unit,
    onExit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 2.dp,
        modifier = modifier.fillMaxWidth().testTag("${tagPrefix}_multiselect_bar"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 58.dp)
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ActionIcon(
                icon = ClientIcons.Close,
                description = stringResource(R.string.ft_exit_multiselect),
                onClick = onExit,
                modifier = Modifier.testTag("${tagPrefix}_multiselect_close"),
            )
            Text(
                text = stringResource(R.string.ft_listening_selected_count, selectedCount),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .testTag("${tagPrefix}_multiselect_count"),
            )
            TextButton(
                onClick = onSelectAllToggle,
                modifier = Modifier
                    .heightIn(min = FlareTokens.TouchTargetMin)
                    .testTag("${tagPrefix}_multiselect_select_all"),
            ) {
                Text(
                    text = stringResource(if (allSelected) R.string.ft_clear_selection else R.string.ft_select_all),
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Registers batch song actions into [LocalDockMultiSelectHost] while multi-select is active,
 * replacing the main navigation dock in-place without covering list content.
 */
@Composable
internal fun BindBatchSongActions(
    ownerKey: String,
    visible: Boolean,
    selectedSongs: List<Song>,
    state: ClientUiState,
    actions: ClientActions,
    removeMode: BatchRemoveMode = BatchRemoveMode.NONE,
    allowMetadataOnlyPlayback: Boolean = false,
    playlistId: String? = null,
    playOrigin: ListeningOrigin? = null,
    onExitMultiSelect: () -> Unit,
) {
    val host = LocalDockMultiSelectHost.current
    val active = visible && LocalSecondaryPageActive.current
    val interaction = LocalListeningInteractions.current
    var pendingHistoryMutationVersion by remember(ownerKey, state.navigationIdentity, active) {
        mutableStateOf<Long?>(null)
    }
    val unavailableText = stringResource(R.string.ft_feedback_track_unavailable)
    val enqueueText = stringResource(R.string.ft_feedback_enqueued_batch)
    val historyRemovedText = stringResource(R.string.ft_feedback_history_removed)
    val noticeErrorText = state.libraryMutationNotice?.let { stringResource(clientNoticeMessageRes(it)) }

    LaunchedEffect(state.libraryMutationVersion, state.libraryMutationBusy, state.libraryMutationNotice,
        state.libraryMutationConflict, pendingHistoryMutationVersion, active) {
        val pending = pendingHistoryMutationVersion ?: return@LaunchedEffect
        if (!active || state.libraryMutationConflict || state.libraryMutationNotice != null) {
            pendingHistoryMutationVersion = null
            if (active && !state.libraryMutationBusy && noticeErrorText != null) {
                interaction?.feedback?.invoke(noticeErrorText)
                actions.dismissLibraryMutationNotice()
            }
        } else if (!state.libraryMutationBusy && state.libraryMutationVersion > pending) {
            pendingHistoryMutationVersion = null
            interaction?.feedback?.invoke(historyRemovedText)
            onExitMultiSelect()
        }
    }

    val enabled = selectedSongs.isNotEmpty() && !state.libraryMutationBusy
    val removeEnabled = enabled && (removeMode != BatchRemoveMode.HISTORY || pendingHistoryMutationVersion == null)
    val playLabel = stringResource(R.string.ft_play)
    val enqueueLabel = stringResource(R.string.ft_batch_dock_enqueue)
    val playlistLabel = stringResource(R.string.ft_batch_dock_add_to_playlist)
    val removeLabel = when (removeMode) {
        BatchRemoveMode.NONE -> null
        BatchRemoveMode.PLAYLIST -> stringResource(R.string.ft_batch_dock_remove_playlist)
        BatchRemoveMode.FAVORITE -> stringResource(R.string.ft_batch_dock_unfavorite)
        BatchRemoveMode.HISTORY -> stringResource(R.string.ft_batch_dock_remove_history)
    }

    val config = remember(ownerKey, enabled, removeEnabled, playLabel, enqueueLabel, playlistLabel, removeLabel) {
        val items = buildList {
            add(DockMultiSelectAction("batch_action_play", playLabel, ClientIcons.Play, enabled))
            add(DockMultiSelectAction("batch_action_enqueue", enqueueLabel, ClientIcons.Queue, enabled))
            add(DockMultiSelectAction("batch_action_playlist", playlistLabel, ClientIcons.PlaylistAdd, enabled))
            if (removeLabel != null) {
                add(DockMultiSelectAction("batch_action_remove", removeLabel, ClientIcons.Trash, removeEnabled, destructive = true))
            }
        }
        DockMultiSelectConfig(ownerKey = ownerKey, actions = items)
    }

    val latestDispatch by rememberUpdatedState<(String) -> Unit> { tag ->
        when (tag) {
            "batch_action_play" -> {
                val playable = if (allowMetadataOnlyPlayback) selectedSongs else selectedSongs.filter { it.canPlay }
                if (playable.isEmpty()) {
                    interaction?.feedback?.invoke(unavailableText)
                } else {
                    when {
                        playlistId != null -> actions.playPlaylistSongs(playlistId, playable)
                        playOrigin != null -> actions.playCollectionSongs(playOrigin, playable)
                        else -> actions.playSongs(playable, 0)
                    }
                    onExitMultiSelect()
                }
            }
            "batch_action_enqueue" -> {
                val playable = if (allowMetadataOnlyPlayback) selectedSongs else selectedSongs.filter { it.canPlay }
                if (playable.isEmpty()) {
                    interaction?.feedback?.invoke(unavailableText)
                } else {
                    if (playlistId == null) {
                        actions.enqueue(playable)
                        interaction?.feedback?.invoke(enqueueText)
                    } else actions.enqueuePlaylistSongs(playlistId, playable)
                    onExitMultiSelect()
                }
            }
            "batch_action_playlist" -> {
                interaction?.batchAddToPlaylists?.invoke(selectedSongs, onExitMultiSelect)
            }
            "batch_action_remove" -> {
                when (removeMode) {
                    BatchRemoveMode.PLAYLIST -> interaction?.removeSongsFromPlaylist?.invoke(selectedSongs, onExitMultiSelect)
                    BatchRemoveMode.FAVORITE -> interaction?.removeSongsFromFavorites?.invoke(selectedSongs, onExitMultiSelect)
                    BatchRemoveMode.HISTORY -> {
                        val ids = selectedSongs.map { it.id }.filter(String::isNotBlank).distinct()
                        if (removeEnabled && pendingHistoryMutationVersion == null && ids.isNotEmpty() &&
                            actions.removeHistorySongs(ids)) {
                            pendingHistoryMutationVersion = state.libraryMutationVersion
                        }
                    }
                    BatchRemoveMode.NONE -> Unit
                }
            }
        }
    }

    SideEffect {
        if (active) {
            host?.update(config) { tag -> latestDispatch(tag) }
        } else {
            host?.unregister(ownerKey)
        }
    }

    DisposableEffect(host, ownerKey) {
        onDispose { host?.unregister(ownerKey) }
    }
}

@Composable
internal fun DockMultiSelectBar(
    config: DockMultiSelectConfig,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
    dockHeight: Dp = FlareTokens.CompactNavHeight,
    wideStyle: Boolean = false,
) {
    val barShape = RoundedCornerShape(if (wideStyle) FlareTokens.WideDockRadius else FlareTokens.CompactNavRadius)
    Box(
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .flareGlassSurface(
                shape = barShape,
                elevation = if (wideStyle) 14.dp else 12.dp,
            )
            .testTag("batch_song_action_bar"),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxSize().padding(
                horizontal = if (wideStyle) 8.dp else 4.dp,
                vertical = if (wideStyle) 4.dp else 2.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            config.actions.forEach { action ->
                DockMultiSelectActionItem(
                    action = action,
                    onAction = onAction,
                    modifier = Modifier.weight(1f),
                    wideStyle = wideStyle,
                )
            }
        }
    }
}

@Composable
internal fun DockMultiSelectActionItem(
    action: DockMultiSelectAction,
    onAction: (String) -> Unit,
    modifier: Modifier = Modifier,
    wideStyle: Boolean = false,
) {
    val targetTint = when {
        !action.enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        action.destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val tint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = FlareMotion.fastTween(),
        label = "dock_multiselect_tint",
    )
    val itemInteraction = remember(action.tag) { MutableInteractionSource() }
    Column(
        modifier
            .fillMaxHeight()
            .heightIn(min = FlareTokens.TouchTargetMin)
            .flarePressScale(
                enabled = action.enabled,
                pressedScale = 0.93f,
                interactionSource = itemInteraction,
            )
            .clip(RoundedCornerShape(if (wideStyle) 16.dp else 12.dp))
            .clickable(
                interactionSource = itemInteraction,
                indication = null,
                enabled = action.enabled,
                role = Role.Button,
                onClick = { onAction(action.tag) },
            )
            .padding(horizontal = 4.dp, vertical = if (wideStyle) 4.dp else 2.dp)
            .testTag(action.tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(
            action.icon,
            contentDescription = null,
            modifier = Modifier.size(if (wideStyle) 24.dp else 22.dp),
            tint = tint,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = action.label,
            style = MaterialTheme.typography.labelMedium.let {
                if (wideStyle) it.copy(fontSize = 13.sp, lineHeight = 16.sp)
                else it.copy(fontSize = 12.sp, lineHeight = 15.sp)
            },
            fontWeight = FontWeight.Medium,
            color = tint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

/**
 * Compact 3+1 dock's circular primary action: same glass orb geometry as [CompactSearchOrb],
 * swapping the search/vinyl content for the scene's primary batch action (Play).
 */
@Composable
internal fun DockMultiSelectPrimaryOrb(
    action: DockMultiSelectAction,
    onAction: (String) -> Unit,
    dark: Boolean,
    dockHeight: Dp,
) {
    val targetTint = when {
        !action.enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        action.destructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val tint by animateColorAsState(
        targetValue = targetTint,
        animationSpec = FlareMotion.fastTween(),
        label = "dock_multiselect_orb_tint",
    )
    val itemInteraction = remember(action.tag) { MutableInteractionSource() }
    Box(
        Modifier
            .size(dockHeight)
            .flareGlassSurface(shape = CircleShape, dark = dark, elevation = 12.dp)
            .flarePressScale(
                enabled = action.enabled,
                pressedScale = 0.92f,
                interactionSource = itemInteraction,
            )
            .clip(CircleShape)
            .clickable(
                interactionSource = itemInteraction,
                indication = null,
                enabled = action.enabled,
                role = Role.Button,
                onClick = { onAction(action.tag) },
            )
            .testTag(action.tag),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Icon(
                action.icon,
                contentDescription = null,
                modifier = Modifier.size(24.dp),
                tint = tint,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                text = action.label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp, lineHeight = 15.sp),
                fontWeight = FontWeight.Medium,
                color = tint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
        }
    }
}
