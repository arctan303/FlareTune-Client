package com.arcinks.flaretune.ui

import com.arcinks.flaretune.ui.theme.FlareTokens
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.SystemClock
import android.provider.MediaStore
import android.text.format.Formatter
import android.view.WindowManager
import android.widget.Toast
import com.arcinks.flaretune.BuildConfig
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.graphics.createBitmap
import androidx.core.os.ConfigurationCompat
import coil.ImageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.AppLanguage
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.data.AppThemeMode
import com.arcinks.flaretune.data.AppUpdateError
import com.arcinks.flaretune.data.BluetoothLyricsMode
import com.arcinks.flaretune.data.ListeningPreferenceChange
import com.arcinks.flaretune.data.SavedAccountSummary
import com.arcinks.flaretune.playback.SleepTimerMode
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
                        .semantics { contentDescription = settingsDesc }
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
private fun SettingsSleepTimerRow(
    onClick: () -> Unit,
) {
    val sleepSubtitle = rememberLiveSleepTimerSubtitle()
    SettingsActionRow(
        icon = ClientIcons.SleepTimer,
        title = stringResource(R.string.ft_drawer_sleep_timer),
        subtitle = sleepSubtitle,
        tag = "settings_sleep_timer",
        onClick = onClick,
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun rememberDockSafeBringIntoViewSpec(bottomInset: Dp): BringIntoViewSpec {
    val bottomInsetPx = with(LocalDensity.current) { bottomInset.toPx() }
    val base = LocalBringIntoViewSpec.current
    return remember(bottomInsetPx, base) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(
                offset: Float,
                size: Float,
                containerSize: Float,
            ): Float {
                val safeContainer = (containerSize - bottomInsetPx).coerceAtLeast(size)
                return base.calculateScrollDistance(offset, size, safeContainer)
            }
        }
    }
}

private enum class SettingsCategory {
    PROFILE_ACCOUNTS,
    PLAYBACK,
    STORAGE,
    ABOUT,
}

/**
 * Secondary Settings & Account management page pushed onto the shell overlay stack.
 * Uses a clean, flat split-pane layout on wide viewports and a single-column drill-down on compact viewports.
 */
@Composable
internal fun SettingsScreen(
    state: ClientUiState,
    actions: ClientActions,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
    onOpenSleepTimer: () -> Unit,
    unauthenticated: Boolean = false,
) {
    val context = LocalContext.current
    val listeningInteractions = LocalListeningInteractions.current
    var activeCategory by rememberSaveable(state.navigationIdentity, unauthenticated) {
        mutableStateOf<SettingsCategory?>(null)
    }
    LaunchedEffect(unauthenticated) {
        if (!unauthenticated) actions.refreshMusicSources()
    }
    var pendingRemove by remember { mutableStateOf<SavedAccountSummary?>(null) }
    var editingNickname by remember { mutableStateOf(false) }
    var changingPassword by remember(state.navigationIdentity) { mutableStateOf(false) }
    var showAvatarViewer by remember { mutableStateOf(false) }

    val avatarPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            showAvatarViewer = false
            actions.setAccountAvatar(uri.toString())
        }
    }
    val launchAvatarPicker = {
        avatarPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
    }
    val versionName = BuildConfig.VERSION_NAME.ifBlank { "FlareTune" }
    val showSavedAccountsCategory = !unauthenticated || state.savedAccounts.isNotEmpty()
    val defaultCategory = if (showSavedAccountsCategory) SettingsCategory.PROFILE_ACCOUNTS else SettingsCategory.PLAYBACK

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("settings_screen"),
    ) {
        val splitPane = maxWidth >= 840.dp
        val effectiveDetailCategory = activeCategory?.takeIf {
            it != SettingsCategory.PROFILE_ACCOUNTS || showSavedAccountsCategory
        } ?: defaultCategory

        BackHandler(
            enabled = LocalSecondaryPageActive.current && !splitPane &&
                activeCategory != null &&
                !editingNickname &&
                !changingPassword &&
                !showAvatarViewer &&
                pendingRemove == null &&
                !state.appUpdate.dialogVisible,
        ) {
            activeCategory = null
        }

        val headerTitle = if (splitPane || activeCategory == null) {
            stringResource(R.string.ft_settings_title)
        } else {
            when (effectiveDetailCategory) {
                SettingsCategory.PROFILE_ACCOUNTS -> stringResource(
                    if (unauthenticated) R.string.ft_saved_accounts else R.string.ft_settings_section_accounts,
                )
                SettingsCategory.PLAYBACK -> stringResource(R.string.ft_settings_section_playback)
                SettingsCategory.STORAGE -> stringResource(R.string.ft_settings_section_storage)
                SettingsCategory.ABOUT -> stringResource(R.string.ft_settings_section_about)
            }
        }

        Column(Modifier.fillMaxSize()) {
            Surface(
                color = MaterialTheme.colorScheme.background,
                tonalElevation = 0.dp,
            ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(top = topInset, bottom = 6.dp, start = 8.dp, end = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = {
                            if (!splitPane && activeCategory != null) {
                                activeCategory = null
                            } else {
                                onBack()
                            }
                        },
                        modifier = Modifier.size(48.dp).testTag("settings_back"),
                    ) {
                        Icon(ClientIcons.ChevronLeft, contentDescription = stringResource(R.string.ft_back))
                    }
                    Spacer(Modifier.width(4.dp))
                    AnimatedContent(
                        targetState = headerTitle,
                        transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                        label = "settings_header_title",
                    ) { title ->
                        Text(
                            title,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            val dockSafeBringIntoViewSpec = rememberDockSafeBringIntoViewSpec(bottomInset)
            Box(
                Modifier.fillMaxSize(),
                contentAlignment = Alignment.TopCenter,
            ) {
                @OptIn(ExperimentalFoundationApi::class)
                CompositionLocalProvider(LocalBringIntoViewSpec provides dockSafeBringIntoViewSpec) {
                    if (splitPane) {
                        Column(Modifier.fillMaxSize()) {
                            HorizontalDivider(
                                color = FlareTokens.dividerColor(),
                                thickness = 0.8.dp,
                            )
                            Row(Modifier.fillMaxSize()) {
                                Column(
                                    Modifier
                                        .width(308.dp)
                                        .fillMaxHeight()
                                        .verticalScroll(rememberScrollState())
                                        .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 24.dp + bottomInset)
                                        .testTag("settings_split_nav"),
                                ) {
                                    SettingsDirectoryPane(
                                        state = state,
                                        actions = actions,
                                        selectedCategory = effectiveDetailCategory,
                                        showChevrons = false,
                                        unauthenticated = unauthenticated,
                                        onSelectCategory = { activeCategory = it },
                                    )
                                }
                                VerticalDivider(
                                    modifier = Modifier.fillMaxHeight().testTag("settings_split_divider"),
                                    thickness = 0.8.dp,
                                    color = FlareTokens.dividerColor(),
                                )
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .padding(horizontal = 28.dp),
                                    contentAlignment = Alignment.TopStart,
                                ) {
                                    AnimatedContent(
                                        targetState = effectiveDetailCategory,
                                        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) },
                                        contentAlignment = Alignment.TopStart,
                                        modifier = Modifier
                                            .widthIn(max = 680.dp)
                                            .fillMaxWidth()
                                            .fillMaxHeight(),
                                        label = "settings_split_detail_transition",
                                    ) { category ->
                                        Column(
                                            Modifier
                                                .fillMaxSize()
                                                .verticalScroll(rememberScrollState())
                                                .padding(top = 16.dp, bottom = 24.dp + bottomInset)
                                                .testTag("settings_scroll_content"),
                                            verticalArrangement = Arrangement.spacedBy(18.dp),
                                        ) {
                                            SettingsDetailPane(
                                                category = category,
                                                splitPane = true,
                                                state = state,
                                                actions = actions,
                                                listeningInteractions = listeningInteractions,
                                                versionName = versionName,
                                                unauthenticated = unauthenticated,
                                                onCloseSettings = onBack,
                                                onOpenSleepTimer = onOpenSleepTimer,
                                                onShowAvatarViewer = { showAvatarViewer = true },
                                                onEditNickname = {
                                                    actions.dismissProfileNotice()
                                                    editingNickname = true
                                                },
                                                onPendingRemove = { pendingRemove = it },
                                                onChangePassword = { changingPassword = true },
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val density = LocalDensity.current
                        val forwardSign = if (androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl) -1 else 1
                        val slideOffsetPx = with(density) { 52.dp.roundToPx() } * forwardSign
                        AnimatedContent(
                            targetState = activeCategory,
                            transitionSpec = {
                                secondaryPageTransition(
                                    forward = targetState != null,
                                    offsetPx = slideOffsetPx,
                                )
                            },
                            contentAlignment = Alignment.TopCenter,
                            modifier = Modifier
                                .widthIn(max = 600.dp)
                                .fillMaxWidth()
                                .fillMaxHeight(),
                            label = "settings_category_transition",
                        ) { category ->
                            Column(
                                Modifier
                                    .fillMaxSize()
                                    .verticalScroll(rememberScrollState())
                                    .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp + bottomInset)
                                    .testTag("settings_scroll_content"),
                                verticalArrangement = Arrangement.spacedBy(18.dp),
                            ) {
                                if (category == null) {
                                    SettingsDirectoryPane(
                                        state = state,
                                        actions = actions,
                                        selectedCategory = null,
                                        showChevrons = true,
                                        unauthenticated = unauthenticated,
                                        onSelectCategory = { activeCategory = it },
                                    )
                                } else {
                                    SettingsDetailPane(
                                        category = category,
                                        splitPane = false,
                                        state = state,
                                        actions = actions,
                                        listeningInteractions = listeningInteractions,
                                        versionName = versionName,
                                        unauthenticated = unauthenticated,
                                        onCloseSettings = onBack,
                                        onOpenSleepTimer = onOpenSleepTimer,
                                        onShowAvatarViewer = { showAvatarViewer = true },
                                        onEditNickname = {
                                            actions.dismissProfileNotice()
                                            editingNickname = true
                                        },
                                        onPendingRemove = { pendingRemove = it },
                                        onChangePassword = { changingPassword = true },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    pendingRemove?.let { target ->
        RemoveSavedAccountDialog(target, actions) { pendingRemove = null }
    }
    if (!unauthenticated && changingPassword) {
        ChangeOwnPasswordDialog(state, actions) { changingPassword = false }
    }

    if (!unauthenticated && editingNickname) {
        EditNicknameDialog(
            initialValue = if (state.accountName == state.username) "" else state.accountName,
            onDismiss = { editingNickname = false },
            onSave = { nextName ->
                editingNickname = false
                actions.updateDisplayName(nextName)
            },
        )
    }

    if (showAvatarViewer) {
        AvatarViewerDialog(
            label = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } },
            username = state.username,
            avatarUrl = state.avatarUrl,
            onDismiss = { showAvatarViewer = false },
            onChangeAvatar = {
                actions.dismissProfileNotice()
                launchAvatarPicker()
            },
        )
    }

    val dialogRelease = state.appUpdate.availableRelease
    if (state.appUpdate.dialogVisible && dialogRelease != null) {
        AppUpdateDialog(
            state = state.appUpdate,
            fallbackVersionName = versionName,
            release = dialogRelease,
            onDismiss = actions::dismissAppUpdateDialog,
            onDownload = actions::startAppUpdateDownload,
            onCancelDownload = actions::cancelAppUpdateDownload,
            onInstall = actions::installDownloadedAppUpdate,
        )
    }
}

@Composable
private fun EditNicknameDialog(
    initialValue: String,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var draft by remember(initialValue) { mutableStateOf(initialValue) }
    FlareDialog(onDismissRequest = onDismiss) { dismiss ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().testTag("edit_nickname_dialog"),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(
                    stringResource(R.string.ft_profile_edit_nickname),
                    style = MaterialTheme.typography.headlineSmall,
                )
                OutlinedTextField(
                    value = draft,
                    onValueChange = { if (it.length <= 80) draft = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.ft_profile_nickname_label)) },
                    supportingText = { Text(stringResource(R.string.ft_profile_nickname_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { dismiss { onSave(draft.trim()) } }),
                    modifier = Modifier.fillMaxWidth().testTag("edit_nickname_input"),
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = { dismiss(onDismiss) },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.ft_cancel))
                    }
                    TextButton(
                        onClick = { dismiss { onSave(draft.trim()) } },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("edit_nickname_confirm"),
                    ) {
                        Text(stringResource(R.string.ft_library_save))
                    }
                }
            }
        }
    }
}

@Composable
private fun appUpdateStatusSubtitle(state: AppUpdateState): String? {
    val latestVersion = state.availableRelease?.versionName.orEmpty()
    return when (state.status) {
        AppUpdateStatus.IDLE -> null
        AppUpdateStatus.CHECKING -> stringResource(R.string.ft_settings_update_checking)
        AppUpdateStatus.UP_TO_DATE -> stringResource(R.string.ft_settings_update_up_to_date)
        AppUpdateStatus.NO_RELEASE_FOUND -> stringResource(R.string.ft_settings_update_none)
        AppUpdateStatus.AVAILABLE -> stringResource(R.string.ft_settings_update_available, latestVersion)
        AppUpdateStatus.DOWNLOADING -> {
            if (state.totalBytes > 0L) {
                val pct = ((state.downloadedBytes * 100L) / state.totalBytes).toInt().coerceIn(0, 100)
                stringResource(R.string.ft_settings_update_downloading, pct)
            } else {
                stringResource(R.string.ft_settings_update_downloading_unknown)
            }
        }
        AppUpdateStatus.READY_TO_INSTALL -> stringResource(R.string.ft_settings_update_ready, latestVersion)
        AppUpdateStatus.INSTALL_PERMISSION_REQUIRED -> stringResource(R.string.ft_settings_update_permission_required)
        AppUpdateStatus.FAILED -> appUpdateErrorMessage(state.errorKind)
    }
}

@Composable
private fun appUpdateErrorMessage(error: AppUpdateError?): String = when (error) {
    AppUpdateError.REPOSITORY_UNAVAILABLE -> stringResource(R.string.ft_settings_update_error_unavailable)
    AppUpdateError.NO_APK_ASSET -> stringResource(R.string.ft_settings_update_error_no_apk)
    AppUpdateError.INTEGRITY_MISMATCH -> stringResource(R.string.ft_settings_update_error_integrity)
    AppUpdateError.INVALID_PACKAGE -> stringResource(R.string.ft_settings_update_error_invalid_package)
    AppUpdateError.INSTALL_FAILED -> stringResource(R.string.ft_settings_update_error_install)
    AppUpdateError.STORAGE -> stringResource(R.string.ft_settings_update_error_storage)
    AppUpdateError.NETWORK, null -> stringResource(R.string.ft_settings_update_error_network)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppUpdateDialog(
    state: AppUpdateState,
    fallbackVersionName: String,
    release: com.arcinks.flaretune.data.AppUpdateRelease,
    onDismiss: () -> Unit,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstall: () -> Unit,
) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val currentVersion = state.currentVersion.ifBlank { fallbackVersionName }
    val language = ConfigurationCompat.getLocales(LocalConfiguration.current)[0]?.language
    val releaseNotes = remember(release.body, language) { release.notesFor(language) }

    FlareDialog(onDismissRequest = onDismiss) { dismissDialog ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().testTag("app_update_dialog"),
        ) {
            Column(
                modifier = Modifier
                    .padding(24.dp)
                    .heightIn(max = 560.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = stringResource(R.string.ft_update_dialog_title),
                        style = MaterialTheme.typography.headlineSmall,
                        modifier = Modifier.weight(1f),
                    )
                    if (release.isPrerelease) {
                        Surface(
                            shape = CircleShape,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.testTag("app_update_prerelease_badge"),
                        ) {
                            Text(
                                text = stringResource(R.string.ft_update_prerelease_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                            )
                        }
                    }
                }

                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.ft_update_current_version_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = currentVersion,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.testTag("app_update_current_version"),
                                    )
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.ft_update_latest_version_label),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Text(
                                        text = release.versionName,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.testTag("app_update_latest_version"),
                                    )
                                }
                            }
                            if (release.apkSizeBytes > 0L) {
                                Text(
                                    text = stringResource(
                                        R.string.ft_update_apk_size,
                                        Formatter.formatShortFileSize(context, release.apkSizeBytes),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    if (state.status == AppUpdateStatus.DOWNLOADING) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (state.totalBytes > 0L) {
                                val fraction = (state.downloadedBytes.toFloat() / state.totalBytes.toFloat()).coerceIn(0f, 1f)
                                val pct = (fraction * 100f).toInt().coerceIn(0, 100)
                                LinearProgressIndicator(
                                    progress = { fraction },
                                    modifier = Modifier.fillMaxWidth().testTag("app_update_progress"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.ft_update_download_progress,
                                        Formatter.formatShortFileSize(context, state.downloadedBytes),
                                        Formatter.formatShortFileSize(context, state.totalBytes),
                                        pct,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                LinearProgressIndicator(
                                    modifier = Modifier.fillMaxWidth().testTag("app_update_progress"),
                                )
                                Text(
                                    text = stringResource(
                                        R.string.ft_update_download_progress_unknown,
                                        Formatter.formatShortFileSize(context, state.downloadedBytes),
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    } else if (state.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = stringResource(R.string.ft_update_permission_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(12.dp).testTag("app_update_permission_hint"),
                            )
                        }
                    } else if (state.status == AppUpdateStatus.FAILED) {
                        Text(
                            text = appUpdateErrorMessage(state.errorKind),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("app_update_error"),
                        )
                    } else if (release.supportsInAppDownload && release.apkDownloadUrl.isNullOrBlank()) {
                        Text(
                            text = stringResource(R.string.ft_update_no_apk_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = stringResource(R.string.ft_update_notes_title),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = releaseNotes.ifBlank { stringResource(R.string.ft_update_notes_empty) },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("app_update_notes"),
                        )
                    }
                }

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.status == AppUpdateStatus.DOWNLOADING -> {
                            OutlinedButton(
                                onClick = onCancelDownload,
                                modifier = Modifier.fillMaxWidth().testTag("app_update_cancel_button"),
                            ) {
                                Text(stringResource(R.string.ft_update_action_cancel_download))
                            }
                        }
                        state.status == AppUpdateStatus.READY_TO_INSTALL -> {
                            Button(
                                onClick = onInstall,
                                modifier = Modifier.fillMaxWidth().testTag("app_update_install_button"),
                            ) {
                                Text(stringResource(R.string.ft_update_action_install))
                            }
                        }
                        state.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED -> {
                            Button(
                                onClick = onInstall,
                                modifier = Modifier.fillMaxWidth().testTag("app_update_grant_permission_button"),
                            ) {
                                Text(stringResource(R.string.ft_update_action_grant_permission))
                            }
                        }
                        release.supportsInAppDownload && !release.apkDownloadUrl.isNullOrBlank() -> {
                            Button(
                                onClick = onDownload,
                                modifier = Modifier.fillMaxWidth().testTag("app_update_download_button"),
                            ) {
                                Text(
                                    stringResource(
                                        if (state.status == AppUpdateStatus.FAILED) {
                                            R.string.ft_update_action_retry_download
                                        } else {
                                            R.string.ft_update_action_download
                                        },
                                    ),
                                )
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val safeHtmlUrl = release.htmlUrl.trim().takeIf { it.startsWith("https://", ignoreCase = true) }
                        if (safeHtmlUrl != null) {
                            TextButton(
                                onClick = { runCatching { uriHandler.openUri(safeHtmlUrl) } },
                                modifier = Modifier.weight(1f, fill = false).testTag("app_update_open_release_button"),
                            ) {
                                Text(stringResource(R.string.ft_update_action_open_release))
                            }
                        } else {
                            Spacer(Modifier.width(1.dp))
                        }
                        TextButton(
                            onClick = { dismissDialog(onDismiss) },
                            modifier = Modifier.testTag("app_update_dismiss_button"),
                        ) {
                            Text(
                                stringResource(
                                    if (state.status == AppUpdateStatus.DOWNLOADING) {
                                        R.string.ft_close
                                    } else {
                                        R.string.ft_update_later
                                    },
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AvatarViewerDialog(
    label: String,
    username: String,
    avatarUrl: String?,
    onDismiss: () -> Unit,
    onChangeAvatar: () -> Unit,
) {
    val context = LocalContext.current
    val imageLoader = LocalAccountImageLoader.current
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismiss)
    var saving by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val enterAnim = remember { Animatable(0f) }
    RegisterModalOverlay()
    LaunchedEffect(Unit) {
        enterAnim.animateTo(1f, FlareMotion.standardTween())
    }
    val dismissAnimated: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                enterAnim.animateTo(0f, FlareMotion.fastTween())
                latestOnDismiss()
            }
        }
    }

    Dialog(
        onDismissRequest = dismissAnimated,
        properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
    ) {
        val dialogView = androidx.compose.ui.platform.LocalView.current
        SideEffect {
            (dialogView.parent as? androidx.compose.ui.window.DialogWindowProvider)?.window?.apply {
                configureEdgeToEdgeOverlayWindow(this)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
                setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                if (attributes.width != WindowManager.LayoutParams.MATCH_PARENT ||
                    attributes.height != WindowManager.LayoutParams.MATCH_PARENT
                ) {
                    setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                }
                setWindowAnimations(0)
            }
        }
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer { alpha = enterAnim.value }
                .background(Color.Black.copy(alpha = 0.92f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = dismissAnimated,
                )
                .statusBarsPadding()
                .padding(24.dp)
                .testTag("avatar_viewer_dialog"),
        ) {
            IconButton(
                onClick = dismissAnimated,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .size(48.dp)
                    .testTag("avatar_viewer_close"),
            ) {
                Icon(
                    ClientIcons.Close,
                    contentDescription = stringResource(R.string.ft_close),
                    tint = Color.White,
                )
            }

            Column(
                Modifier
                    .align(Alignment.Center)
                    .graphicsLayer {
                        val p = enterAnim.value
                        val s = 0.92f + 0.08f * p
                        scaleX = s
                        scaleY = s
                    }
                    .clickable(enabled = false) {}
                    .widthIn(max = 340.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                AccountAvatarBadge(
                    label = label,
                    avatarUrl = avatarUrl,
                    size = 280.dp,
                    filled = true,
                    shape = RoundedCornerShape(24.dp),
                    textStyle = MaterialTheme.typography.displayLarge,
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(
                        onClick = onChangeAvatar,
                        enabled = !saving && !closing,
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        modifier = Modifier.testTag("avatar_viewer_change"),
                    ) {
                        Icon(ClientIcons.Background, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.ft_profile_change_avatar))
                    }
                    if (!avatarUrl.isNullOrBlank()) {
                        Button(
                            onClick = {
                                if (saving || closing) return@Button
                                saving = true
                                scope.launch {
                                    val saved = saveAvatarToGallery(context, imageLoader, avatarUrl, username)
                                    saving = false
                                    val msgRes = if (saved) R.string.ft_profile_avatar_saved else R.string.ft_profile_avatar_save_failed
                                    Toast.makeText(context, msgRes, Toast.LENGTH_SHORT).show()
                                }
                            },
                            enabled = !saving && !closing,
                            modifier = Modifier.testTag("avatar_viewer_save"),
                        ) {
                            if (saving) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(ClientIcons.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(R.string.ft_profile_save_avatar))
                        }
                    }
                }
            }
        }
    }
}

private suspend fun saveAvatarToGallery(
    context: Context,
    imageLoader: ImageLoader?,
    avatarUrl: String,
    username: String,
): Boolean = withContext(Dispatchers.IO) {
    val loader = imageLoader ?: return@withContext false
    val result = runCatching {
        loader.execute(
            ImageRequest.Builder(context)
                .data(avatarUrl)
                .allowHardware(false)
                .build(),
        )
    }.getOrNull() as? SuccessResult ?: return@withContext false
    val bitmap = drawableToBitmap(result.drawable) ?: return@withContext false
    val safeUser = username.ifBlank { "user" }.replace(Regex("[^A-Za-z0-9_-]"), "_")
    val filename = "FlareTune_Avatar_${safeUser}_${System.currentTimeMillis()}.png"
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, filename)
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/FlareTune")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
    }
    val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    } else {
        MediaStore.Images.Media.EXTERNAL_CONTENT_URI
    }
    var insertedUri: Uri? = null
    runCatching {
        val uri = resolver.insert(collection, values) ?: return@runCatching false
        insertedUri = uri
        resolver.openOutputStream(uri)?.use { out ->
            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) {
                throw IllegalStateException("compress failed")
            }
        } ?: throw IllegalStateException("null output stream")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        }
        true
    }.getOrElse {
        insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
        false
    }
}

private fun drawableToBitmap(drawable: Drawable): Bitmap? {
    if (drawable is BitmapDrawable) {
        drawable.bitmap?.let { bmp -> if (!bmp.isRecycled) return bmp }
    }
    val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: 512
    val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: 512
    val bitmap = createBitmap(width, height)
    val canvas = Canvas(bitmap)
    drawable.setBounds(0, 0, canvas.width, canvas.height)
    drawable.draw(canvas)
    return bitmap
}

@Composable
private fun pluralStringOrEmptyHistory(count: Int): String? = if (count > 0) {
    androidx.compose.ui.res.pluralStringResource(R.plurals.ft_track_count, count, count)
} else {
    null
}

@Composable
internal fun SettingsSectionCard(
    title: String? = null,
    tag: String? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val dark = isFlareDarkTheme()
    val borderColor = if (dark) Color.White.copy(alpha = 0.08f) else Color.Black.copy(alpha = 0.06f)
    Column(
        modifier = (if (tag != null) Modifier.testTag(tag) else Modifier).fillMaxWidth(),
    ) {
        if (!title.isNullOrBlank()) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp),
            )
        }
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
            border = BorderStroke(0.75.dp, borderColor),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
internal fun SettingsDivider(horizontalPadding: Dp = 16.dp) {
    HorizontalDivider(
        color = FlareTokens.dividerColor(),
        thickness = 0.6.dp,
        modifier = Modifier.padding(horizontal = horizontalPadding),
    )
}

@Composable
private fun SettingsDirectoryPane(
    state: ClientUiState,
    actions: ClientActions,
    selectedCategory: SettingsCategory?,
    showChevrons: Boolean,
    unauthenticated: Boolean = false,
    onSelectCategory: (SettingsCategory) -> Unit,
) {
    if (showChevrons) {
        // Compact phone Settings home: grouped inset cards (Scheme A).
        val displayName = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } }
        val meta = remember(state.username, state.instanceUrl) {
            listOfNotNull(
                state.username.takeIf { it.isNotBlank() }?.let { "@$it" },
                formatAccountOriginHost(state.instanceUrl).takeIf { it.isNotBlank() },
            ).joinToString(" · ")
        }
        val themeLabel = when (state.themeMode) {
            AppThemeMode.LIGHT -> stringResource(R.string.ft_settings_theme_light)
            AppThemeMode.DARK -> stringResource(R.string.ft_settings_theme_dark)
            AppThemeMode.SYSTEM -> stringResource(R.string.ft_settings_theme_system)
        }
        val surfaceLabel = when (state.surfaceStyle) {
            AppSurfaceStyle.FROSTED -> stringResource(R.string.ft_settings_surface_frosted)
            AppSurfaceStyle.CLEAR -> stringResource(R.string.ft_settings_surface_clear)
        }
        val versionSummary = state.appUpdate.currentVersion.ifBlank { BuildConfig.VERSION_NAME.ifBlank { "FlareTune" } }
        val aboutTrailing = when {
            versionSummary == "FlareTune" -> null
            versionSummary.startsWith("v", ignoreCase = true) -> versionSummary
            else -> "v$versionSummary"
        }

        Column(Modifier.fillMaxWidth()) {
            if (!unauthenticated) {
                SettingsSectionCard {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onSelectCategory(SettingsCategory.PROFILE_ACCOUNTS) }
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("settings_category_profile_accounts"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AccountAvatarBadge(
                            label = displayName,
                            avatarUrl = state.avatarUrl,
                            size = 50.dp,
                            filled = true,
                            textStyle = MaterialTheme.typography.titleMedium,
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                displayName,
                                style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.5.sp),
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (meta.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    meta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(
                            ClientIcons.ChevronRight,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
            }

            SettingsSectionCard {
                var needsDivider = false
                if (unauthenticated && state.savedAccounts.isNotEmpty()) {
                    SettingsCategoryRow(
                        icon = ClientIcons.Artist,
                        title = stringResource(R.string.ft_saved_accounts),
                        showChevron = true,
                        tag = "settings_category_profile_accounts",
                        onClick = { onSelectCategory(SettingsCategory.PROFILE_ACCOUNTS) },
                    )
                    needsDivider = true
                }
                if (needsDivider) SettingsDivider()
                SettingsCategoryRow(
                    icon = ClientIcons.Lyrics,
                    title = stringResource(R.string.ft_settings_section_playback),
                    trailingSummary = "$themeLabel · $surfaceLabel",
                    showChevron = true,
                    tag = "settings_category_playback",
                    onClick = { onSelectCategory(SettingsCategory.PLAYBACK) },
                )
                SettingsDivider()
                SettingsCategoryRow(
                    icon = ClientIcons.Trash,
                    title = stringResource(R.string.ft_settings_section_storage),
                    showChevron = true,
                    tag = "settings_category_storage",
                    onClick = { onSelectCategory(SettingsCategory.STORAGE) },
                )
                SettingsDivider()
                SettingsCategoryRow(
                    icon = ClientIcons.Settings,
                    title = stringResource(R.string.ft_settings_section_about),
                    trailingSummary = aboutTrailing,
                    showChevron = true,
                    tag = "settings_category_about",
                    onClick = { onSelectCategory(SettingsCategory.ABOUT) },
                )
            }

            if (!unauthenticated && selectedCategory == null) {
                state.profileNotice?.let { notice ->
                    Notice(notice, Modifier.padding(horizontal = 4.dp, vertical = 10.dp))
                }
            }

            if (!unauthenticated) {
                Spacer(Modifier.height(18.dp))
                SettingsSectionCard {
                    val alpha = if (!state.busy) 1f else 0.45f
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clickable(enabled = !state.busy, role = Role.Button, onClick = actions::logout)
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                            .testTag("sign_out"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(R.string.ft_sign_out),
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.error.copy(alpha = alpha),
                        )
                    }
                }
            }
        }
        return
    }

    // Wide split-pane left directory column
    Column(Modifier.fillMaxWidth()) {
        if (!unauthenticated || state.savedAccounts.isNotEmpty()) {
            SettingsCategoryRow(
                icon = ClientIcons.Artist,
                title = stringResource(if (unauthenticated) R.string.ft_saved_accounts else R.string.ft_settings_section_accounts),
                selected = selectedCategory == SettingsCategory.PROFILE_ACCOUNTS,
                showChevron = false,
                tag = "settings_category_profile_accounts",
                onClick = { onSelectCategory(SettingsCategory.PROFILE_ACCOUNTS) },
            )
        }
        SettingsCategoryRow(
            icon = ClientIcons.Lyrics,
            title = stringResource(R.string.ft_settings_section_playback),
            selected = selectedCategory == SettingsCategory.PLAYBACK,
            showChevron = false,
            tag = "settings_category_playback",
            onClick = { onSelectCategory(SettingsCategory.PLAYBACK) },
        )
        SettingsCategoryRow(
            icon = ClientIcons.Trash,
            title = stringResource(R.string.ft_settings_section_storage),
            selected = selectedCategory == SettingsCategory.STORAGE,
            showChevron = false,
            tag = "settings_category_storage",
            onClick = { onSelectCategory(SettingsCategory.STORAGE) },
        )
        SettingsCategoryRow(
            icon = ClientIcons.Settings,
            title = stringResource(R.string.ft_settings_section_about),
            selected = selectedCategory == SettingsCategory.ABOUT,
            showChevron = false,
            tag = "settings_category_about",
            onClick = { onSelectCategory(SettingsCategory.ABOUT) },
        )

        if (!unauthenticated && selectedCategory == null) {
            state.profileNotice?.let { notice ->
                Notice(notice, Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }

        if (!unauthenticated) {
            Spacer(Modifier.height(8.dp))
            SettingsDivider(horizontalPadding = 12.dp)
            Spacer(Modifier.height(4.dp))

            SettingsActionRow(
                icon = ClientIcons.Logout,
                title = stringResource(R.string.ft_sign_out),
                tint = MaterialTheme.colorScheme.error,
                tag = "sign_out",
                enabled = !state.busy,
                onClick = actions::logout,
            )
        }
    }
}

@Composable
private fun SettingsDetailPane(
    category: SettingsCategory,
    splitPane: Boolean,
    state: ClientUiState,
    actions: ClientActions,
    listeningInteractions: ListeningInteractions?,
    versionName: String,
    unauthenticated: Boolean = false,
    onCloseSettings: () -> Unit = {},
    onOpenSleepTimer: () -> Unit,
    onShowAvatarViewer: () -> Unit,
    onEditNickname: () -> Unit,
    onPendingRemove: (SavedAccountSummary) -> Unit,
    onChangePassword: () -> Unit,
) {
    val activeDisplayName = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } }
    val activeMeta = remember(state.username, state.instanceUrl) {
        listOfNotNull(
            state.username.takeIf { it.isNotBlank() }?.let { "@$it" },
            formatAccountOriginHost(state.instanceUrl).takeIf { it.isNotBlank() },
        ).joinToString(" · ")
    }
    val resolvedVersionName = state.appUpdate.currentVersion.ifBlank { versionName }

    when (category) {
        SettingsCategory.PROFILE_ACCOUNTS -> {
            if (!unauthenticated) {
                SettingsSectionCard(title = stringResource(R.string.ft_settings_section_profile)) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable(enabled = !state.busy && !state.profileBusy, onClick = onShowAvatarViewer)
                            .padding(horizontal = 16.dp, vertical = 14.dp)
                            .testTag("settings_profile_avatar"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AccountAvatarBadge(
                            label = activeDisplayName,
                            avatarUrl = state.avatarUrl,
                            size = 56.dp,
                            filled = true,
                            textStyle = MaterialTheme.typography.headlineSmall,
                            contentDescription = stringResource(R.string.ft_profile_view_avatar),
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = activeDisplayName,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("settings_profile_name"),
                            )
                            if (activeMeta.isNotBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = activeMeta,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (state.profileBusy) {
                            Spacer(Modifier.width(12.dp))
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp).testTag("settings_profile_busy"),
                                strokeWidth = 2.dp,
                            )
                        } else {
                            Icon(
                                ClientIcons.ChevronRight,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    state.profileNotice?.let { notice ->
                        Notice(notice, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    }
                    SettingsDivider()
                    SettingsActionRow(
                        icon = ClientIcons.Edit,
                        title = stringResource(R.string.ft_profile_edit_nickname),
                        subtitle = state.accountName.takeIf { it.isNotBlank() && it != state.username },
                        enabled = !state.profileBusy && !state.busy,
                        tag = "settings_edit_nickname",
                        onClick = onEditNickname,
                    )
                    SettingsDivider()
                    SettingsActionRow(
                        icon = ClientIcons.Settings,
                        title = stringResource(R.string.ft_settings_change_password),
                        enabled = !state.busy,
                        tag = "settings_change_password",
                        onClick = onChangePassword,
                    )
                }
            }
            SettingsSectionCard(title = stringResource(if (unauthenticated) R.string.ft_saved_accounts else R.string.ft_settings_section_accounts)) {
                val accounts = state.savedAccounts
                if (accounts.isEmpty()) {
                    val fallbackLabel = state.accountName.ifBlank { state.username }
                    if (fallbackLabel.isNotBlank()) {
                        SettingsInfoRow(
                            title = fallbackLabel,
                            subtitle = listOfNotNull(
                                state.username.takeIf { it.isNotBlank() }?.let { "@$it" },
                                formatAccountOriginHost(state.instanceUrl).takeIf { it.isNotBlank() },
                            ).joinToString(" · "),
                            trailingText = stringResource(R.string.ft_account_current),
                        )
                    }
                } else {
                    accounts.forEachIndexed { index, account ->
                        if (index > 0) SettingsDivider()
                        val label = account.displayName.ifBlank { account.username }
                        val host = formatAccountOriginHost(account.origin)
                        val subline = if (host.isNotBlank()) "@${account.username} · $host" else "@${account.username}"
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .heightIn(min = 56.dp)
                                .clickable(enabled = !state.busy && (unauthenticated || !account.active)) {
                                    actions.switchAccount(account.accountKey)
                                    if (unauthenticated) onCloseSettings()
                                }
                                .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp)
                                .testTag("settings_account_${account.accountKey}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            AccountAvatarBadge(
                                label = label,
                                avatarUrl = if (account.active) state.avatarUrl else null,
                                size = 34.dp,
                                filled = account.active,
                                textStyle = MaterialTheme.typography.titleSmall,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        label,
                                        style = MaterialTheme.typography.bodyLarge,
                                        fontWeight = if (account.active) FontWeight.SemiBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false),
                                    )
                                    if (account.active) {
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                                        ) {
                                            Text(
                                                stringResource(R.string.ft_account_current),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    } else if (account.isDeleted || account.isDisabled || account.needsReauth) {
                                        val statusRes = when {
                                            account.isDeleted -> R.string.ft_account_deleted
                                            account.isDisabled -> R.string.ft_account_disabled
                                            else -> R.string.ft_account_reauth_required
                                        }
                                        Surface(
                                            shape = RoundedCornerShape(6.dp),
                                            color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                        ) {
                                            Text(
                                                stringResource(statusRes),
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.error,
                                                maxLines = 1,
                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                                            )
                                        }
                                    }
                                }
                                Text(
                                    subline,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(
                                onClick = { onPendingRemove(account) },
                                enabled = !state.busy,
                                modifier = Modifier.size(48.dp).testTag("settings_remove_account_${account.accountKey}"),
                            ) {
                                Icon(
                                    ClientIcons.Trash,
                                    contentDescription = stringResource(R.string.ft_remove_account),
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }

                if (!unauthenticated) {
                    SettingsDivider()
                    SettingsActionRow(
                        icon = ClientIcons.Plus,
                        title = stringResource(R.string.ft_add_account),
                        tag = "settings_add_account",
                        enabled = !state.busy,
                        onClick = actions::beginAddAccount,
                    )
                    if (!splitPane) {
                        SettingsDivider()
                        SettingsActionRow(
                            icon = ClientIcons.Logout,
                            title = stringResource(R.string.ft_sign_out),
                            tint = MaterialTheme.colorScheme.error,
                            tag = "sign_out",
                            enabled = !state.busy,
                            onClick = actions::logout,
                        )
                    }
                }
            }
        }

        SettingsCategory.PLAYBACK -> {
            val prefsEnabled = !state.listeningPreferencesBusy
            Column(
                modifier = Modifier.fillMaxWidth().testTag("ft_settings_section_playback"),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                SettingsSectionCard(title = stringResource(R.string.ft_settings_group_appearance)) {
                    SettingsLanguageSelectorRow(
                        selected = state.appLanguage,
                        onSelect = actions::setAppLanguage,
                    )
                    SettingsDivider()
                    SettingsThemeSelectorRow(
                        selected = state.themeMode,
                        onSelect = actions::setThemeMode,
                    )
                    SettingsDivider()
                    SettingsSurfaceStyleSelectorRow(
                        selected = state.surfaceStyle,
                        onSelect = actions::setSurfaceStyle,
                    )
                    if (!unauthenticated && state.musicSources.count { it.status != "disabled" } >= 2) {
                        SettingsDivider()
                        SettingsSwitchRow(
                            icon = ClientIcons.Filter,
                            title = stringResource(R.string.ft_settings_show_source_badges),
                            subtitle = null,
                            checked = state.showSourceBadges,
                            onCheckedChange = actions::setShowSourceBadges,
                            tag = "settings_show_source_badges_switch",
                        )
                    }
                }

                if (!unauthenticated) {
                    SettingsSectionCard(title = stringResource(R.string.ft_settings_group_playback_audio)) {
                        AudioPlaybackSettingsRows(
                            state.audioSettings,
                            actions,
                            showOnlineQuality = state.musicSources.any { it.isExternal },
                        )
                        state.audioSettingsNotice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
                        SettingsDivider()
                        SettingsSleepTimerRow(onClick = onOpenSleepTimer)
                    }

                    if (state.listeningPreferencesLocal) {
                        Text(
                            stringResource(R.string.ft_settings_listening_preferences_local),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 6.dp),
                        )
                    }
                    state.listeningPreferencesNotice?.let { Notice(it, Modifier.padding(horizontal = 6.dp)) }

                    SettingsSectionCard(title = stringResource(R.string.ft_settings_group_lyrics_display)) {
                        SettingsSwitchRow(
                            icon = ClientIcons.Lyrics,
                            title = stringResource(R.string.ft_settings_lyric_interludes),
                            subtitle = null,
                            checked = state.listeningPreferences.showLyricInterludes,
                            onCheckedChange = { actions.setListeningPreference(ListeningPreferenceChange.LyricInterludes(it)) },
                            tag = "settings_lyric_interludes_switch",
                            enabled = prefsEnabled,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            icon = ClientIcons.Translate,
                            title = stringResource(R.string.ft_settings_translation_title),
                            subtitle = null,
                            checked = state.translationEnabled,
                            onCheckedChange = actions::setTranslationEnabled,
                            tag = "settings_translation_switch",
                        )
                        SettingsDivider()
                        SettingsBluetoothLyricsSelectorRow(
                            selected = state.bluetoothLyricsMode,
                            onSelect = actions::setBluetoothLyricsMode,
                        )
                        SettingsDivider()
                        SettingsSwitchRow(
                            icon = ClientIcons.Sun,
                            title = stringResource(R.string.ft_settings_keep_screen_on_title),
                            subtitle = null,
                            checked = state.keepScreenOnEnabled,
                            onCheckedChange = actions::setKeepScreenOnEnabled,
                            tag = "settings_keep_screen_on_switch",
                        )
                    }
                }
            }
        }

        SettingsCategory.STORAGE -> {
            SettingsSectionCard(tag = "ft_settings_section_storage") {
                val cacheSubtitle = when (state.imageCacheClearResult) {
                    ImageCacheClearResult.CLEARING -> stringResource(R.string.ft_settings_clear_cover_cache_clearing)
                    ImageCacheClearResult.CLEARED -> stringResource(R.string.ft_settings_clear_cover_cache_done)
                    ImageCacheClearResult.FAILED -> stringResource(R.string.ft_settings_clear_cover_cache_failed)
                    ImageCacheClearResult.UNAVAILABLE -> stringResource(R.string.ft_settings_clear_cover_cache_unavailable)
                    null -> null
                }
                SettingsActionRow(
                    icon = ClientIcons.Trash,
                    title = stringResource(R.string.ft_settings_clear_cover_cache),
                    subtitle = cacheSubtitle,
                    subtitleColor = when (state.imageCacheClearResult) {
                        ImageCacheClearResult.CLEARED -> MaterialTheme.colorScheme.primary
                        ImageCacheClearResult.FAILED -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    enabled = state.imageCacheClearResult != ImageCacheClearResult.CLEARING,
                    tag = "settings_clear_cache",
                    onClick = actions::clearImageCache,
                )
                if (!unauthenticated && listeningInteractions != null) {
                    SettingsDivider()
                    SettingsActionRow(
                        icon = ClientIcons.History,
                        title = stringResource(if (state.accountHistorySynced) R.string.ft_settings_clear_account_history else R.string.ft_settings_clear_history),
                        subtitle = pluralStringOrEmptyHistory(state.playHistory.size),
                        enabled = state.playHistory.isNotEmpty(),
                        tag = "settings_clear_history",
                        onClick = listeningInteractions.clearHistory,
                    )
                }
            }
        }

        SettingsCategory.ABOUT -> {
            SettingsSectionCard(tag = "ft_settings_section_about") {
                if (!unauthenticated && state.instanceUrl.isNotBlank()) {
                    SettingsInfoRow(
                        icon = ClientIcons.Globe,
                        title = stringResource(R.string.ft_settings_current_instance),
                        subtitle = state.instanceUrl,
                    )
                    SettingsDivider()
                    if (state.isAdmin) {
                        SettingsWebRow(
                            state = state,
                            path = "/settings/admin/system",
                            label = R.string.ft_settings_open_admin_web,
                            tag = "settings_open_admin_web",
                        )
                        SettingsDivider()
                    }
                }
                SettingsInfoRow(
                    icon = ClientIcons.Settings,
                    title = stringResource(R.string.ft_settings_version),
                    subtitle = resolvedVersionName,
                )
                SettingsDivider()
                SettingsSwitchRow(
                    icon = ClientIcons.Refresh,
                    title = stringResource(R.string.ft_settings_include_prereleases_title),
                    subtitle = null,
                    checked = state.appUpdate.includePrereleases,
                    onCheckedChange = actions::setIncludePrereleaseUpdates,
                    tag = "settings_include_prereleases_switch",
                )
                SettingsDivider()
                val updateState = state.appUpdate
                val updateSubtitle = appUpdateStatusSubtitle(updateState)
                val updateSubtitleColor = when (updateState.status) {
                    AppUpdateStatus.AVAILABLE,
                    AppUpdateStatus.READY_TO_INSTALL -> MaterialTheme.colorScheme.primary
                    AppUpdateStatus.FAILED -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurfaceVariant
                }
                val hasPendingDialogAction = updateState.availableRelease != null && (
                    updateState.status == AppUpdateStatus.AVAILABLE ||
                        updateState.status == AppUpdateStatus.DOWNLOADING ||
                        updateState.status == AppUpdateStatus.READY_TO_INSTALL ||
                        updateState.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED
                    )
                SettingsActionRow(
                    icon = ClientIcons.Download,
                    title = stringResource(R.string.ft_settings_check_update_title),
                    subtitle = updateSubtitle,
                    subtitleColor = updateSubtitleColor,
                    enabled = updateState.status != AppUpdateStatus.CHECKING,
                    tag = "settings_check_updates",
                    onClick = {
                        if (hasPendingDialogAction) {
                            actions.openAppUpdateDialog()
                        } else {
                            actions.checkForAppUpdate()
                        }
                    },
                )
                SettingsDivider()
                SettingsActionRow(
                    icon = ClientIcons.Copy,
                    title = stringResource(R.string.ft_crash_share),
                    subtitle = if (state.crashLogAvailable) null else stringResource(R.string.ft_crash_none),
                    enabled = state.crashLogAvailable,
                    tag = "settings_export_crash_logs",
                    titleMaxLines = 2,
                    onClick = actions::exportCrashLogs,
                )
                state.crashLogNotice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
            }
        }
    }
}

@Composable
private fun SettingsCategoryRow(
    icon: ImageVector,
    title: String,
    tag: String,
    trailingSummary: String? = null,
    selected: Boolean = false,
    showChevron: Boolean = true,
    onClick: () -> Unit,
) {
    val contentTint by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
        animationSpec = FlareMotion.fastTween(),
        label = "settings_category_tint",
    )
    val rowBg by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else Color.Transparent,
        animationSpec = FlareMotion.fastTween(),
        label = "settings_category_bg",
    )
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(if (showChevron) 0.dp else 10.dp))
            .background(rowBg)
            .semantics { if (!showChevron) this.selected = selected }
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = if (showChevron) 16.dp else 12.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = contentTint,
        )
        Spacer(Modifier.width(14.dp))
        Text(
            title,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = contentTint,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        if (!trailingSummary.isNullOrBlank()) {
            Spacer(Modifier.width(8.dp))
            Text(
                trailingSummary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 132.dp),
            )
        }
        if (showChevron) {
            Spacer(Modifier.width(6.dp))
            Icon(
                ClientIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
            )
        }
    }
}

internal data class SettingsDropdownOption<T>(
    val value: T,
    val label: String,
    val tag: String,
    val icon: ImageVector? = null,
)

@Composable
internal fun <T> SettingsDropdownRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    selected: T,
    options: List<SettingsDropdownOption<T>>,
    rowTag: String,
    triggerTag: String,
    enabled: Boolean = true,
    onSelect: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val selectedOption = options.firstOrNull { it.value == selected } ?: options.first()
    val fontScale = LocalDensity.current.fontScale
    val rowAlpha = if (enabled) 1f else 0.45f

    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .testTag(rowTag),
        verticalAlignment = Alignment.Top,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.padding(top = 14.dp).size(20.dp),
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
        )
        Spacer(Modifier.width(14.dp))
        BoxWithConstraints(Modifier.weight(1f)) {
            val availableWidth = maxWidth
            val stackVertically = availableWidth < 260.dp || (fontScale >= 1.45f && availableWidth < 360.dp)
            val titleContent: @Composable (Modifier) -> Unit = { titleMod ->
                Column(titleMod) {
                    Text(
                        title,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
                        modifier = Modifier.fillMaxWidth().testTag("${rowTag}_title"),
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = rowAlpha),
                        )
                    }
                }
            }
            val triggerContent: @Composable () -> Unit = {
                var anchorBounds by remember { mutableStateOf(Rect.Zero) }
                Box(
                    Modifier
                        .heightIn(min = 48.dp)
                        .onGloballyPositioned { coords ->
                            if (coords.isAttached) {
                                anchorBounds = coords.boundsInWindow()
                            }
                        }
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = enabled, role = Role.DropdownList) { expanded = true }
                        .testTag(triggerTag),
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.04f * rowAlpha),
                        modifier = Modifier
                            .heightIn(min = 38.dp)
                            .widthIn(max = if (stackVertically) availableWidth else 176.dp)
                            .border(
                                width = 0.8.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f * rowAlpha),
                                shape = RoundedCornerShape(10.dp),
                            ),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            selectedOption.icon?.let { optionIcon ->
                                Icon(
                                    optionIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = rowAlpha),
                                )
                            }
                            Text(
                                selectedOption.label,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = rowAlpha),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            Icon(
                                ClientIcons.ChevronDown,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = rowAlpha),
                            )
                        }
                    }
                    FlareGlassDropdownMenu(
                        expanded = expanded,
                        onDismissRequest = { expanded = false },
                        anchorBoundsInWindow = anchorBounds,
                    ) {
                        options.forEach { option ->
                            val isSelected = option.value == selected
                            FlareGlassMenuItem(
                                text = {
                                    Text(
                                        option.label,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                                        color = if (isSelected) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        },
                                    )
                                },
                                leadingIcon = option.icon?.let { optionIcon ->
                                    {
                                        Icon(
                                            optionIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = if (isSelected) {
                                                MaterialTheme.colorScheme.primary
                                            } else {
                                                MaterialTheme.colorScheme.onSurfaceVariant
                                            },
                                        )
                                    }
                                },
                                trailingIcon = if (isSelected) {
                                    {
                                        Icon(
                                            ClientIcons.Check,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                } else {
                                    null
                                },
                                selected = isSelected,
                                onClick = {
                                    expanded = false
                                    onSelect(option.value)
                                },
                                modifier = Modifier
                                    .heightIn(min = 48.dp)
                                    .semantics { this.selected = isSelected }
                                    .testTag(option.tag),
                            )
                        }
                    }
                }
            }

            if (stackVertically) {
                Column(
                    Modifier.fillMaxWidth().padding(top = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    titleContent(Modifier.fillMaxWidth())
                    triggerContent()
                }
            } else {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    titleContent(Modifier.weight(1f).padding(end = 12.dp, top = 4.dp, bottom = 4.dp))
                    triggerContent()
                }
            }
        }
    }
}

@Composable
private fun SettingsThemeSelectorRow(
    selected: AppThemeMode,
    onSelect: (AppThemeMode) -> Unit,
) {
    val options = listOf(
        SettingsDropdownOption(
            value = AppThemeMode.LIGHT,
            label = stringResource(R.string.ft_settings_theme_light),
            tag = "settings_theme_light",
            icon = ClientIcons.Sun,
        ),
        SettingsDropdownOption(
            value = AppThemeMode.DARK,
            label = stringResource(R.string.ft_settings_theme_dark),
            tag = "settings_theme_dark",
            icon = ClientIcons.Moon,
        ),
        SettingsDropdownOption(
            value = AppThemeMode.SYSTEM,
            label = stringResource(R.string.ft_settings_theme_system),
            tag = "settings_theme_system",
            icon = ClientIcons.Settings,
        ),
    )
    SettingsDropdownRow(
        icon = ClientIcons.Theme,
        title = stringResource(R.string.ft_settings_theme_title),
        selected = selected,
        options = options,
        rowTag = "settings_theme",
        triggerTag = "settings_theme_trigger",
        onSelect = onSelect,
    )
}

@Composable
private fun SettingsSurfaceStyleSelectorRow(
    selected: AppSurfaceStyle,
    onSelect: (AppSurfaceStyle) -> Unit,
) {
    val options = listOf(
        SettingsDropdownOption(
            value = AppSurfaceStyle.FROSTED,
            label = stringResource(R.string.ft_settings_surface_frosted),
            tag = "settings_surface_frosted",
        ),
        SettingsDropdownOption(
            value = AppSurfaceStyle.CLEAR,
            label = stringResource(R.string.ft_settings_surface_clear),
            tag = "settings_surface_clear",
        ),
    )
    SettingsDropdownRow(
        icon = ClientIcons.Theme,
        title = stringResource(R.string.ft_settings_surface_title),
        selected = selected,
        options = options,
        rowTag = "settings_surface_style",
        triggerTag = "settings_surface_style_trigger",
        onSelect = onSelect,
    )
}

@Composable
private fun SettingsLanguageSelectorRow(
    selected: AppLanguage,
    onSelect: (AppLanguage) -> Unit,
) {
    val options = listOf(
        SettingsDropdownOption(AppLanguage.SYSTEM, stringResource(R.string.ft_settings_language_system), "settings_language_system"),
        SettingsDropdownOption(AppLanguage.ZH_CN, stringResource(R.string.ft_language_zh_cn), "settings_language_zh"),
        SettingsDropdownOption(AppLanguage.ZH_HANT, stringResource(R.string.ft_language_zh_hant), "settings_language_zh_hant"),
        SettingsDropdownOption(AppLanguage.EN, stringResource(R.string.ft_language_en), "settings_language_en"),
        SettingsDropdownOption(AppLanguage.JA, stringResource(R.string.ft_language_ja), "settings_language_ja"),
        SettingsDropdownOption(AppLanguage.KO, stringResource(R.string.ft_language_ko), "settings_language_ko"),
    )
    SettingsDropdownRow(
        icon = ClientIcons.Globe,
        title = stringResource(R.string.ft_settings_language_title),
        selected = selected,
        options = options,
        rowTag = "settings_language",
        triggerTag = "settings_language_trigger",
        onSelect = onSelect,
    )
}

@Composable
private fun SettingsBluetoothLyricsSelectorRow(
    selected: BluetoothLyricsMode,
    onSelect: (BluetoothLyricsMode) -> Unit,
) {
    val options = listOf(
        SettingsDropdownOption(
            BluetoothLyricsMode.OFF,
            stringResource(R.string.ft_settings_bluetooth_lyrics_off),
            "settings_bluetooth_lyrics_off",
        ),
        SettingsDropdownOption(
            BluetoothLyricsMode.BLUETOOTH_AUDIO,
            stringResource(R.string.ft_settings_bluetooth_lyrics_bluetooth_audio),
            "settings_bluetooth_lyrics_bluetooth_audio",
        ),
        SettingsDropdownOption(
            BluetoothLyricsMode.ALWAYS,
            stringResource(R.string.ft_settings_bluetooth_lyrics_always),
            "settings_bluetooth_lyrics_always",
        ),
    )
    SettingsDropdownRow(
        icon = ClientIcons.Lyrics,
        title = stringResource(R.string.ft_settings_bluetooth_lyrics_title),
        subtitle = null,
        selected = selected,
        options = options,
        rowTag = "settings_bluetooth_lyrics",
        triggerTag = "settings_bluetooth_lyrics_trigger",
        onSelect = onSelect,
    )
}

@Composable
internal fun SettingsSwitchRow(
    title: String,
    subtitle: String?,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    tag: String,
    icon: ImageVector? = null,
    enabled: Boolean = true,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            )
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
        )
    }
}

@Composable
internal fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    subtitleColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    tint: Color = MaterialTheme.colorScheme.onSurface,
    enabled: Boolean = true,
    tag: String,
    titleMaxLines: Int = 1,
    onClick: () -> Unit,
) {
    val alpha = if (enabled) 1f else 0.45f
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            icon,
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = tint.copy(alpha = alpha),
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = tint.copy(alpha = alpha),
                maxLines = titleMaxLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = subtitleColor.copy(alpha = alpha),
                )
            }
        }
    }
}

@Composable
internal fun SettingsInfoRow(
    title: String,
    subtitle: String? = null,
    trailingText: String? = null,
    icon: ImageVector? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.width(14.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            if (subtitle != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (!trailingText.isNullOrBlank()) {
            Spacer(Modifier.width(12.dp))
            Surface(
                shape = RoundedCornerShape(6.dp),
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
            ) {
                Text(
                    trailingText,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
        }
    }
}
