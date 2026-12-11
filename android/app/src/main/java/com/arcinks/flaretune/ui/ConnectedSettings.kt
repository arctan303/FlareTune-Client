package com.arcinks.flaretune.ui

import android.content.ActivityNotFoundException
import android.net.Uri
import androidx.browser.customtabs.CustomTabsIntent

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.InstanceAddress
import com.arcinks.flaretune.model.SpeakerSettingsStatus
import com.arcinks.flaretune.model.SiteSettingsStatus
import kotlinx.coroutines.CancellationException

@Composable
internal fun rememberSettingsResumeCount(): Int {
    var resumes by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { resumes++ }
    return resumes
}

internal suspend fun <T> connectedSettingResult(operation: suspend () -> T): Result<T> = try {
    Result.success(operation())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}

@Composable
internal fun ChangeOwnPasswordDialog(state: ClientUiState, actions: ClientActions, onDismiss: () -> Unit) {
    var oldPassword by remember { mutableStateOf("") }
    var newPassword by remember { mutableStateOf("") }
    var confirmation by remember { mutableStateOf("") }
    var shown by remember { mutableStateOf(false) }
    var submitted by remember { mutableStateOf(false) }
    var validationError by remember { mutableStateOf<Int?>(null) }
    val keyboard = LocalSoftwareKeyboardController.current
    val editable = !state.busy && state.offline.connected

    FlareDialog(
        onDismissRequest = { if (!state.busy) onDismiss() },
        dismissOnBackPress = !state.busy,
        dismissOnClickOutside = !state.busy,
    ) { dismiss ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().testTag("change_own_password_dialog"),
        ) {
            Column(
                Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.ft_settings_change_password), style = MaterialTheme.typography.headlineSmall)
                Text(
                    stringResource(R.string.ft_settings_change_password_effect),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                )
                SecretField(
                    oldPassword, { oldPassword = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_current_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_current_password"),
                )
                SecretField(
                    newPassword, { newPassword = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_new_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_new_password"),
                )
                SecretField(
                    confirmation, { confirmation = it; validationError = null; submitted = false },
                    stringResource(R.string.ft_confirm_password), editable, shown, { shown = !shown },
                    Modifier.testTag("settings_password_confirmation"),
                )
                validationError?.let {
                    Text(stringResource(it), color = MaterialTheme.colorScheme.error)
                }
                if (submitted && !state.busy) state.notice?.let { Notice(it) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                    TextButton(onClick = { dismiss(onDismiss) }, enabled = !state.busy, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.ft_cancel))
                    }
                    Button(
                        onClick = {
                            submitted = false
                            validationError = when {
                                newPassword.codePointCount(0, newPassword.length) < 8 ||
                                    newPassword.toByteArray(Charsets.UTF_8).size > 1024 ->
                                    R.string.ft_settings_password_length
                                newPassword == oldPassword -> R.string.ft_settings_password_reused
                                newPassword != confirmation -> R.string.ft_password_mismatch
                                else -> null
                            }
                            if (validationError == null) {
                                keyboard?.hide()
                                val old = oldPassword
                                val replacement = newPassword
                                oldPassword = ""
                                newPassword = ""
                                confirmation = ""
                                shown = false
                                submitted = true
                                actions.changePassword(old, replacement)
                            }
                        },
                        enabled = editable && oldPassword.isNotEmpty() && newPassword.isNotEmpty() && confirmation.isNotEmpty(),
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_submit_password"),
                    ) {
                        Text(stringResource(if (state.busy) R.string.ft_settings_working else R.string.ft_change_action))
                    }
                }
            }
        }
    }
}

@Composable
internal fun SpeakerConnectionSettings(state: ClientUiState, actions: ClientActions) {
    val active = LocalSecondaryPageActive.current
    val resumes = rememberSettingsResumeCount()
    var status by remember(state.navigationIdentity) { mutableStateOf<SpeakerSettingsStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var refreshDevices by remember { mutableStateOf(false) }
    LaunchedEffect(active, state.navigationIdentity, state.offline.connected, resumes, reload) {
        if (!active) return@LaunchedEffect
        val refresh = refreshDevices
        refreshDevices = false
        if (!state.offline.connected) {
            status = null
            loading = false
            failed = false
            return@LaunchedEffect
        }
        loading = true
        failed = false
        connectedSettingResult {
            if (refresh) actions.refreshSpeakerDevices() else actions.loadSpeakerSettings()
        }.onSuccess { status = it }.onFailure { error ->
            if ((error as? ApiFailure)?.code in setOf("SPEAKER_RECONNECT_REQUIRED", "XIAOMI_AUTH_EXPIRED")) {
                status = SpeakerSettingsStatus(connected = false, needsReconnect = true, devices = emptyList())
            } else {
                failed = true
                if (!refresh) status = null
            }
        }
        loading = false
    }
    val current = status
    val connectionLabel = when {
        !state.offline.connected -> R.string.ft_settings_online_required
        loading -> R.string.ft_settings_working
        failed -> R.string.ft_notice_request_failed
        current?.needsReconnect == true -> R.string.ft_settings_connection_expired
        current?.connected == true -> R.string.ft_settings_connected
        else -> R.string.ft_settings_disconnected
    }
    SettingsSectionCard(
        title = stringResource(R.string.ft_settings_xiaomi_speaker),
        tag = "ft_settings_section_connections",
    ) {
        if (current?.connected == true && !current.needsReconnect) {
            if (current.devices.isEmpty()) {
                SettingsInfoRow(
                    icon = ClientIcons.VolumeHigh,
                    title = stringResource(connectionLabel),
                    subtitle = stringResource(R.string.ft_settings_no_speakers),
                )
            } else {
                current.devices.forEachIndexed { index, device ->
                    if (index > 0) SettingsDivider()
                    val deviceTitle = device.name.ifBlank {
                        device.hardware.ifBlank { stringResource(R.string.ft_settings_xiaomi_speaker) }
                    }
                    val deviceSubtitle = if (device.supported) {
                        listOf(device.hardware.takeIf { it.isNotBlank() }, stringResource(R.string.ft_settings_connected))
                            .filterNotNull()
                            .joinToString(" · ")
                    } else {
                        stringResource(R.string.ft_settings_speaker_unsupported)
                    }
                    SettingsInfoRow(
                        icon = ClientIcons.VolumeHigh,
                        title = deviceTitle,
                        subtitle = deviceSubtitle,
                    )
                }
            }
            SettingsDivider()
            SettingsActionRow(
                icon = ClientIcons.Refresh,
                title = stringResource(R.string.ft_settings_refresh_speakers),
                enabled = !loading && state.offline.connected,
                tag = "settings_refresh_speakers",
                onClick = { loading = true; refreshDevices = true; reload++ },
            )
        } else {
            SettingsInfoRow(
                icon = ClientIcons.VolumeHigh,
                title = stringResource(connectionLabel),
            )
            if (failed) {
                SettingsDivider()
                SettingsActionRow(
                    icon = ClientIcons.Refresh,
                    title = stringResource(R.string.ft_retry),
                    enabled = !loading && state.offline.connected,
                    tag = "settings_retry_speakers",
                    onClick = { loading = true; reload++ },
                )
            }
        }
        SettingsDivider()
        SettingsWebRow(
            state, "/settings/connections", R.string.ft_settings_open_connections_web, "settings_open_connections_web",
        )
        SpeakerOutputRecoveryRow(state, actions)
    }
}

@Composable
internal fun SiteOverviewSettings(state: ClientUiState, actions: ClientActions, onAccessDenied: () -> Unit) {
    val active = LocalSecondaryPageActive.current
    val resumes = rememberSettingsResumeCount()
    var status by remember(state.navigationIdentity) { mutableStateOf<SiteSettingsStatus?>(null) }
    var loading by remember { mutableStateOf(true) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(active, state.navigationIdentity, state.offline.connected, resumes, retry) {
        if (!active) return@LaunchedEffect
        status = null
        loading = true
        if (state.offline.connected) {
            connectedSettingResult { actions.loadSiteSettings() }
                .onSuccess { status = it }
                .onFailure {
                    if ((it as? ApiFailure)?.httpStatus in setOf(401, 403) || (it as? ApiFailure)?.code == "ACCOUNT_MISMATCH") {
                        onAccessDenied()
                    }
                }
        }
        loading = false
    }
    val current = status
    val host = state.instanceUrl
    SettingsInfoRow(
        icon = ClientIcons.Globe,
        title = current?.name?.takeIf { it.isNotBlank() } ?: stringResource(R.string.ft_settings_current_instance),
        subtitle = host,
    )
    if (current != null) {
        val youtubeStatus = when {
            !current.youtubeEnabled -> R.string.ft_settings_status_off
            current.youtubeNeedsReconnect -> R.string.ft_settings_connection_expired
            current.youtubeConnected -> R.string.ft_settings_connected
            else -> R.string.ft_settings_disconnected
        }
        SettingsInfoRow(icon = ClientIcons.Search, title = "YouTube Music", subtitle = stringResource(youtubeStatus))
        SettingsInfoRow(
            icon = ClientIcons.Lyrics,
            title = stringResource(R.string.ft_settings_online_lyrics),
            subtitle = stringResource(if (current.onlineLyricsEnabled) R.string.ft_settings_status_on else R.string.ft_settings_status_off),
        )
        SettingsInfoRow(
            icon = ClientIcons.Translate,
            title = stringResource(R.string.ft_settings_automatic_translation),
            subtitle = stringResource(if (current.automaticTranslationEnabled) R.string.ft_settings_status_on else R.string.ft_settings_status_off),
        )
    } else {
        val statusText = when {
            !state.offline.connected -> R.string.ft_settings_online_required
            loading -> R.string.ft_settings_working
            else -> R.string.ft_notice_request_failed
        }
        Text(stringResource(statusText), modifier = Modifier.padding(horizontal = 16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (!loading && state.offline.connected) {
            SettingsActionRow(
                icon = ClientIcons.Refresh,
                title = stringResource(R.string.ft_retry),
                tag = "settings_site_retry",
                onClick = { loading = true; retry++ },
            )
        }
    }
    SettingsDivider()
    SettingsWebRow(state, "/settings/features/sources", R.string.ft_settings_open_sources_web, "settings_open_sources_web")
    SettingsWebRow(state, "/settings/features/lyrics", R.string.ft_settings_open_lyrics_web, "settings_open_lyrics_web")
    SettingsWebRow(state, "/settings/admin/system", R.string.ft_settings_open_site_web, "settings_open_site_web")
}

@Composable
private fun SettingsWebRow(state: ClientUiState, path: String, label: Int, tag: String) {
    val context = LocalContext.current
    val uriHandler = LocalUriHandler.current
    val url = remember(state.instanceUrl, path) {
        if (state.instanceUrl.isBlank()) null else runCatching {
            InstanceAddress.parse(state.instanceUrl).endpoint(path).toString()
        }.getOrNull()
    }
    var failed by remember(url) { mutableStateOf(false) }
    SettingsActionRow(
        icon = ClientIcons.Globe,
        title = stringResource(label),
        enabled = url != null && state.offline.connected,
        tag = tag,
        onClick = {
            if (url != null) failed = runCatching {
                try {
                    CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, Uri.parse(url))
                } catch (_: ActivityNotFoundException) {
                    uriHandler.openUri(url)
                }
            }.isFailure
        },
    )
    if (failed) Text(stringResource(R.string.ft_notice_request_failed), color = MaterialTheme.colorScheme.error)
}
