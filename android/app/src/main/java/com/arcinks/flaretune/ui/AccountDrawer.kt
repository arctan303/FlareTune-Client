package com.arcinks.flaretune.ui

import com.arcinks.flaretune.ui.theme.FlareTokens
import android.os.SystemClock
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.SavedAccountSummary
import com.arcinks.flaretune.playback.SleepTimerMode
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.delay
import java.net.URI
import java.util.Locale

internal val LocalOpenAccountDrawer = staticCompositionLocalOf<(() -> Unit)?> { null }
internal val LocalAccountImageLoader = staticCompositionLocalOf<ImageLoader?> { null }

/**
 * Circular (or rounded) account avatar rendering the authenticated user image when available,
 * falling back cleanly to the account's first character.
 */
@Composable
internal fun AccountAvatarBadge(
    label: String,
    avatarUrl: String?,
    size: Dp,
    filled: Boolean,
    textStyle: TextStyle,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    contentDescription: String? = null,
) {
    val loader = LocalAccountImageLoader.current
    val initial = label.trim().take(1).uppercase(Locale.ROOT).ifEmpty { "F" }
    val bgColor = if (filled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
    }
    val fgColor = if (filled) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.primary
    }
    var imageLoaded by remember(avatarUrl, loader) { mutableStateOf(false) }
    Box(
        modifier
            .size(size)
            .clip(shape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        if (!imageLoaded) {
            Text(
                text = initial,
                style = textStyle,
                fontWeight = FontWeight.Bold,
                color = fgColor,
            )
        }
        val avatarRequest = rememberCoverImageRequest(avatarUrl, loader, size)
        if (loader != null && avatarRequest != null) {
            SessionArtwork(
                model = avatarRequest,
                imageLoader = loader,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { imageLoaded = true },
                onError = { imageLoaded = false },
            )
        }
    }
}

internal fun formatAccountOriginHost(origin: String): String {
    val trimmed = origin.trim()
    if (trimmed.isEmpty()) return ""
    val parsed = runCatching { URI(trimmed) }.getOrNull()
    val host = parsed?.host?.takeIf { it.isNotBlank() }
    val port = parsed?.port ?: -1
    return when {
        host != null && port > 0 -> "$host:$port"
        host != null -> host
        else -> trimmed.removePrefix("https://").removePrefix("http://").substringBefore('/')
    }
}

internal fun formatSleepRemainingText(remainingMs: Long): String {
    val totalSeconds = ((remainingMs.coerceAtLeast(0L) + 999L) / 1000L).toInt()
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    return if (hours > 0) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}

@Composable
internal fun rememberLiveSleepTimerSubtitle(): String? {
    val sleepState by rememberSleepTimerState()
    var nowMs by remember(sleepState) { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleepState.mode, sleepState.endElapsedRealtimeMs) {
        if (sleepState.mode == SleepTimerMode.TIMED && sleepState.endElapsedRealtimeMs != null) {
            while (true) {
                nowMs = SystemClock.elapsedRealtime()
                delay(1000L)
            }
        }
    }
    return when (sleepState.mode) {
        SleepTimerMode.OFF -> null
        SleepTimerMode.END_OF_TRACK -> stringResource(R.string.ft_sleep_timer_active_track)
        SleepTimerMode.TIMED -> {
            val end = sleepState.endElapsedRealtimeMs ?: return null
            val remaining = (end - nowMs).coerceAtLeast(0L)
            val text = formatSleepRemainingText(remaining)
            if (sleepState.finishCurrentTrackAfterTimer) {
                stringResource(R.string.ft_sleep_timer_remaining_after_track, text)
            } else {
                stringResource(R.string.ft_sleep_timer_remaining, text)
            }
        }
    }
}

/**
 * Airy Muse-inspired left drawer paired with push-aside shell translation:
 * clean identity header, grouped listening & account rows, and an anchored
 * 3-control bottom pill bar (Settings · Sleep timer · Refresh).
 */
@Composable
internal fun SpotifyAccountDrawer(
    state: ClientUiState,
    actions: ClientActions,
    tabletMode: Boolean,
    topInset: Dp,
    bottomInset: Dp,
    onClose: () -> Unit,
    onOpenFavorites: () -> Unit = {},
    onOpenQueue: () -> Unit = {},
    onOpenStats: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dark = isFlareDarkTheme()
    val containerColor = if (tabletMode) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.background
    val dividerColor = FlareTokens.dividerColor()
    val pillColor = if (dark || tabletMode) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainer
    val drawerShape = if (tabletMode) RoundedCornerShape(18.dp) else RoundedCornerShape(0.dp)

    val accountName = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } }
    val activeSummary = state.savedAccounts.firstOrNull { it.active }
    val accountMeta = remember(state.username, state.instanceUrl, activeSummary) {
        val user = activeSummary?.username?.ifBlank { state.username } ?: state.username
        val host = formatAccountOriginHost(activeSummary?.origin?.ifBlank { state.instanceUrl } ?: state.instanceUrl)
        listOfNotNull(
            user.takeIf { it.isNotBlank() }?.let { "@$it" },
            host.takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    val otherAccounts = remember(state.savedAccounts) {
        state.savedAccounts.filter { !it.active }
    }
    val sleepSubtitle = rememberLiveSleepTimerSubtitle()
    val hasUpdate = state.appUpdate.availableRelease != null

    Surface(
        modifier = modifier
            .fillMaxHeight()
            .testTag("account_drawer"),
        shape = drawerShape,
        color = containerColor,
        tonalElevation = if (dark || !tabletMode) 0.dp else 4.dp,
        shadowElevation = if (tabletMode) 12.dp else 0.dp,
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(
                    top = if (tabletMode) 16.dp else maxOf(topInset, 16.dp),
                    bottom = if (tabletMode) 16.dp else maxOf(bottomInset, 16.dp),
                ),
        ) {
            Column(
                Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            onClose()
                            onOpenSettings()
                        }
                        .padding(horizontal = 12.dp, vertical = 14.dp)
                        .testTag("drawer_header"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    AccountAvatarBadge(
                        label = accountName,
                        avatarUrl = state.avatarUrl,
                        size = 48.dp,
                        filled = true,
                        textStyle = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            accountName,
                            style = MaterialTheme.typography.titleLarge.copy(fontSize = 20.sp),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (accountMeta.isNotBlank()) {
                            Spacer(Modifier.height(2.dp))
                            Text(
                                accountMeta,
                                style = MaterialTheme.typography.bodySmall.copy(fontSize = 13.sp),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                Spacer(Modifier.height(12.dp))
                DrawerGroupLabel(stringResource(R.string.ft_drawer_group_listening))

                DrawerMenuItem(
                    icon = ClientIcons.StarFilled,
                    label = stringResource(R.string.ft_liked_songs),
                    tag = "drawer_favorites",
                    onClick = {
                        onClose()
                        onOpenFavorites()
                    },
                )
                DrawerMenuItem(
                    icon = ClientIcons.Queue,
                    label = stringResource(R.string.ft_queue),
                    tag = "drawer_queue",
                    onClick = {
                        onClose()
                        onOpenQueue()
                    },
                )
                DrawerMenuItem(
                    icon = ClientIcons.History,
                    label = stringResource(R.string.ft_drawer_recent_plays),
                    tag = "drawer_history",
                    onClick = {
                        onClose()
                        onOpenHistory()
                    },
                )
                DrawerMenuItem(
                    icon = ClientIcons.Stats,
                    label = stringResource(R.string.ft_drawer_statistics),
                    tag = "drawer_stats",
                    onClick = {
                        onClose()
                        onOpenStats()
                    },
                )

                HorizontalDivider(
                    color = dividerColor,
                    thickness = 0.6.dp,
                    modifier = Modifier.padding(horizontal = 22.dp, vertical = 14.dp),
                )

                DrawerGroupLabel(stringResource(R.string.ft_drawer_group_accounts))

                otherAccounts.forEach { account ->
                    DrawerSavedAccountRow(
                        account = account,
                        enabled = !state.busy,
                        onClick = {
                            onClose()
                            actions.switchAccount(account.accountKey)
                        },
                    )
                }

                val addAccountEnabled = !state.busy
                val addAccountAlpha = if (addAccountEnabled) 0.80f else 0.38f
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 2.dp)
                        .heightIn(min = 52.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable(enabled = addAccountEnabled, role = Role.Button) {
                            onClose()
                            actions.beginAddAccount()
                        }
                        .padding(horizontal = 12.dp, vertical = 11.dp)
                        .testTag("drawer_add_account"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ClientIcons.Plus,
                        contentDescription = null,
                        modifier = Modifier.size(21.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = addAccountAlpha),
                    )
                    Spacer(Modifier.width(15.dp))
                    Text(
                        stringResource(R.string.ft_add_account),
                        style = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.5.sp),
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = addAccountAlpha),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Anchored 3-control bottom pill bar (Settings · Sleep timer · Refresh)
            val settingsDesc = stringResource(R.string.ft_drawer_settings)
            // The red update dot is purely visual, so surface it to TalkBack on the settings pill.
            val updateAvailableDesc = stringResource(R.string.ft_drawer_settings_update_badge)
            val refreshDesc = stringResource(if (state.libraryRefreshing) R.string.ft_library_refresh_running else R.string.ft_refresh)
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(pillColor)
                        .clickable(role = Role.Button) {
                            onClose()
                            onOpenSettings()
                        }
                        .semantics {
                            contentDescription = settingsDesc
                            if (hasUpdate) stateDescription = updateAvailableDesc
                        }
                        .testTag("drawer_settings"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        ClientIcons.Settings,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurface,
                    )
                    if (hasUpdate) {
                        Box(
                            Modifier
                                .align(Alignment.TopEnd)
                                .padding(11.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary),
                        )
                    }
                }

                Row(
                    Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .clip(CircleShape)
                        .background(pillColor)
                        .clickable(role = Role.Button) {
                            onClose()
                            onOpenSleepTimer()
                        }
                        .padding(horizontal = 14.dp, vertical = 10.dp)
                        .testTag("drawer_sleep_timer"),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        ClientIcons.SleepTimer,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = if (sleepSubtitle != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                    )
                    Spacer(Modifier.width(7.dp))
                    Text(
                        sleepSubtitle ?: stringResource(R.string.ft_drawer_sleep_timer),
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 14.sp),
                        fontWeight = FontWeight.Medium,
                        color = if (sleepSubtitle != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                val refreshEnabled = !state.libraryRefreshing
                Box(
                    Modifier
                        .size(48.dp)
                        .clip(CircleShape)
                        .background(pillColor)
                        .clickable(enabled = refreshEnabled, role = Role.Button) {
                            onClose()
                            actions.refresh()
                        }
                        .semantics { contentDescription = refreshDesc }
                        .testTag("account_refresh"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (state.libraryRefreshing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                    } else {
                        Icon(
                            ClientIcons.Refresh,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrawerGroupLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.5.sp),
        fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.padding(start = 22.dp, end = 20.dp, top = 6.dp, bottom = 8.dp),
    )
}


@Composable
private fun DrawerSavedAccountRow(
    account: SavedAccountSummary,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val label = account.displayName.ifBlank { account.username }
    val meta = remember(account.username, account.origin) {
        val host = formatAccountOriginHost(account.origin)
        if (host.isNotBlank()) "@${account.username} · $host" else "@${account.username}"
    }
    val rowAlpha = if (enabled) 1f else 0.42f
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("drawer_account_${account.accountKey}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AccountAvatarBadge(
            label = label,
            avatarUrl = null,
            size = 34.dp,
            filled = false,
            textStyle = MaterialTheme.typography.labelLarge,
            modifier = Modifier.graphicsLayer { alpha = rowAlpha },
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = rowAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (account.isDeleted || account.isDisabled || account.needsReauth) {
            Spacer(Modifier.width(8.dp))
            val statusRes = when {
                account.isDeleted -> R.string.ft_account_deleted
                account.isDisabled -> R.string.ft_account_disabled
                else -> R.string.ft_account_reauth_required
            }
            Text(
                stringResource(statusRes),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error.copy(alpha = rowAlpha),
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun DrawerMenuItem(
    icon: ImageVector,
    label: String,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 2.dp)
            .heightIn(min = 54.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(22.dp),
            tint = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.width(15.dp))
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Clean modal bottom sheet for configuring Sleep Timer durations or canceling active timer.
 */
@Composable
internal fun SleepTimerSheet(
    actions: ClientActions,
    hasCurrentTrack: Boolean = true,
    onDismiss: () -> Unit,
) {
    val sleepState by rememberSleepTimerState()
    val liveSubtitle = rememberLiveSleepTimerSubtitle()
    val durations = remember { listOf(15, 30, 45, 60) }
    var customOpen by remember { mutableStateOf(false) }
    var customMinutesInput by remember { mutableStateOf("") }
    val parsedCustomMinutes = customMinutesInput.trim().toIntOrNull()?.takeIf { it in 1..480 }

    FlareModalSheet(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("sleep_timer_sheet"),
    ) {
        val sheetDismiss = LocalFlareSheetDismiss.current
        val dismissSheet: () -> Unit = { sheetDismiss?.invoke(onDismiss) ?: onDismiss() }
        FlareSheetHeader(
            title = stringResource(R.string.ft_sleep_timer_title),
            subtitle = liveSubtitle ?: stringResource(R.string.ft_sleep_timer_subtitle),
            onClose = onDismiss,
        )
        Column(
            Modifier
                .fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            durations.chunked(2).forEach { pair ->
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    pair.forEach { minutes ->
                        SleepTimerPresetChip(
                            label = androidx.compose.ui.res.pluralStringResource(R.plurals.ft_sleep_timer_minutes, minutes, minutes),
                            tag = "sleep_timer_$minutes",
                            modifier = Modifier.weight(1f),
                            onClick = {
                                actions.setSleepTimer(minutes)
                                dismissSheet()
                            },
                        )
                    }
                }
            }

            SleepTimerOptionRow(
                label = stringResource(R.string.ft_sleep_timer_custom),
                selected = customOpen,
                tag = "sleep_timer_custom",
                onClick = { customOpen = !customOpen },
            )
            AnimatedVisibility(
                visible = customOpen,
                enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = customMinutesInput,
                        onValueChange = { raw ->
                            val digits = raw.filter(Char::isDigit).take(3)
                            customMinutesInput = digits
                        },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.ft_sleep_timer_custom_hint)) },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number,
                            imeAction = ImeAction.Done,
                        ),
                        keyboardActions = KeyboardActions(
                            onDone = {
                                parsedCustomMinutes?.let { mins ->
                                    actions.setSleepTimer(mins)
                                    dismissSheet()
                                }
                            },
                        ),
                        modifier = Modifier.weight(1f).testTag("sleep_timer_custom_input"),
                    )
                    Button(
                        onClick = {
                            parsedCustomMinutes?.let { mins ->
                                actions.setSleepTimer(mins)
                                dismissSheet()
                            }
                        },
                        enabled = parsedCustomMinutes != null,
                        modifier = Modifier.heightIn(min = 52.dp).testTag("sleep_timer_custom_confirm"),
                    ) {
                        Text(stringResource(R.string.ft_sleep_timer_custom_start))
                    }
                }
            }

            HorizontalDivider(
                color = FlareTokens.dividerColor(),
                modifier = Modifier.padding(vertical = 2.dp),
            )

            val endOfTrackEnabled = hasCurrentTrack || sleepState.mode != SleepTimerMode.OFF
            val endOfTrackAlpha = if (endOfTrackEnabled) 1f else 0.38f
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 54.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(enabled = endOfTrackEnabled) {
                        actions.setSleepTimerFinishCurrentTrack(!sleepState.stopAfterCurrentTrack)
                    }
                    .padding(horizontal = 12.dp, vertical = 10.dp)
                    .testTag("sleep_timer_end_of_track"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(
                        stringResource(R.string.ft_sleep_timer_end_of_track),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = endOfTrackAlpha),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        stringResource(R.string.ft_sleep_timer_end_of_track_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = endOfTrackAlpha),
                    )
                }
                Switch(
                    checked = sleepState.stopAfterCurrentTrack,
                    onCheckedChange = null,
                    enabled = endOfTrackEnabled,
                )
            }

            AnimatedVisibility(
                visible = sleepState.mode != SleepTimerMode.OFF,
                enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
            ) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    HorizontalDivider(color = FlareTokens.dividerColor())
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 50.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .clickable(role = Role.Button) {
                                actions.cancelSleepTimer()
                                dismissSheet()
                            }
                            .padding(horizontal = 12.dp, vertical = 12.dp)
                            .testTag("sleep_timer_off"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.ft_sleep_timer_turn_off),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

@Composable
private fun SleepTimerPresetChip(
    label: String,
    tag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag(tag),
    ) {
        Box(
            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 13.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SleepTimerOptionRow(
    label: String,
    selected: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    val optionBg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.14f) else Color.Transparent,
        animationSpec = FlareMotion.fastTween(),
        label = "sleep_option_bg",
    )
    val optionFg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = FlareMotion.fastTween(),
        label = "sleep_option_fg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(optionBg)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = optionFg,
            modifier = Modifier.weight(1f),
        )
        if (selected) {
            Icon(
                ClientIcons.Check,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

