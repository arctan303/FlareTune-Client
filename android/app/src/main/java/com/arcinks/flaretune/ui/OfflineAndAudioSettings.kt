package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.SavedAccountSummary
import com.arcinks.flaretune.offline.RetainedDownloads
import com.arcinks.flaretune.playback.AudioEffectPreset
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import kotlin.math.roundToInt

@Composable
internal fun OfflineStorageSettings(state: ClientUiState, actions: ClientActions, onOpenDownloads: () -> Unit) {
    val offline = state.offline
    var clearCache by rememberSaveable { mutableStateOf(false) }
    SettingsSwitchRow(
        icon = ClientIcons.Music,
        title = stringResource(R.string.ft_offline_cache_enable),
        subtitle = stringResource(R.string.ft_offline_cache_description),
        checked = offline.cacheEnabled,
        onCheckedChange = { actions.setAudioCachePolicy(it, offline.cacheLimitBytes) },
        tag = "settings_audio_cache_switch",
    )
    SettingsDivider()
    val mib = 1024L * 1024
    val cacheLimits = listOf(256L, 512L, 1024L, 2048L, 4096L, 8192L, 20480L).map { it * mib }
    val limits = (cacheLimits + offline.cacheLimitBytes).distinct().sorted()
    SettingsDropdownRow(
        icon = ClientIcons.Storage,
        title = stringResource(R.string.ft_offline_cache_limit),
        selected = offline.cacheLimitBytes,
        options = limits.map { value ->
            val label = if (value % (1024 * mib) == 0L) {
                stringResource(R.string.ft_offline_limit_size, value / (1024 * mib), "GB")
            } else if (value % mib == 0L) {
                stringResource(R.string.ft_offline_limit_size, value / mib, "MB")
            } else fileSize(value)
            SettingsDropdownOption(value, label, "audio_cache_limit_$value")
        },
        rowTag = "settings_audio_cache_limit",
        triggerTag = "settings_audio_cache_limit_trigger",
        enabled = offline.cacheEnabled,
        onSelect = { actions.setAudioCachePolicy(offline.cacheEnabled, it) },
    )
    SettingsDivider()
    SettingsActionRow(
        icon = ClientIcons.Trash,
        title = stringResource(R.string.ft_offline_clear_audio_cache),
        subtitle = stringResource(R.string.ft_offline_cache_usage, fileSize(offline.cacheBytes)),
        enabled = offline.cacheBytes > 0,
        tag = "settings_clear_audio_cache",
        onClick = { clearCache = true },
    )
    SettingsDivider()
    SettingsActionRow(
        icon = ClientIcons.Download,
        title = stringResource(R.string.ft_offline_manage_downloads),
        subtitle = stringResource(R.string.ft_offline_download_usage, fileSize(offline.downloadBytes)),
        tag = "settings_manage_downloads",
        onClick = onOpenDownloads,
    )
    if (offline.retained.isNotEmpty()) {
        SettingsDivider()
        RetainedDownloadSettings(state, actions)
    } else {
        state.offlineNotice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    }
    if (clearCache) {
        OfflineStorageConfirmation(
            title = stringResource(R.string.ft_offline_clear_audio_cache),
            description = stringResource(R.string.ft_offline_clear_audio_body, fileSize(offline.cacheBytes)),
            confirmLabel = stringResource(R.string.ft_offline_clear_audio_cache),
            tag = "confirm_audio_cache_clear",
            onDismiss = { clearCache = false },
            onConfirm = actions::clearAudioCache,
        )
    }
}

@Composable
internal fun RetainedDownloadsLoginEntry(state: ClientUiState, actions: ClientActions) {
    var open by rememberSaveable { mutableStateOf(false) }
    if (state.offline.retained.isEmpty()) return
    TextButton(
        onClick = { open = true },
        enabled = !state.busy,
        modifier = Modifier.heightIn(min = 48.dp).testTag("login_retained_downloads"),
    ) { Text(stringResource(R.string.ft_offline_retained_title)) }
    if (open) {
        val retainedDismiss = remember { FlareSheetDismissHandle() }
        FlareAlertDialog(
            onDismissRequest = { open = false },
            dismissHandle = retainedDismiss,
            title = { Text(stringResource(R.string.ft_offline_retained_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    RetainedDownloadSettings(state, actions, showHeading = false)
                }
            },
            confirmButton = {
                TextButton(onClick = { retainedDismiss.dismiss { open = false } }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.ft_close))
                }
            },
        )
    }
}

@Composable
private fun RetainedDownloadSettings(state: ClientUiState, actions: ClientActions, showHeading: Boolean = true) {
    var pendingKey by rememberSaveable { mutableStateOf<String?>(null) }
    val retained = state.offline.retained
    if (showHeading) {
        SettingsInfoRow(
            title = stringResource(R.string.ft_offline_retained_title),
            subtitle = stringResource(R.string.ft_offline_retained_description),
        )
    } else {
        Text(stringResource(R.string.ft_offline_retained_description), style = MaterialTheme.typography.bodyMedium)
    }
    retained.forEachIndexed { index, group ->
        SettingsActionRow(
            icon = ClientIcons.Trash,
            title = stringResource(R.string.ft_offline_retained_group, fileSize(group.bytes)),
            tag = "retained_downloads_$index",
            titleMaxLines = 2,
            onClick = { pendingKey = group.storageKey },
        )
    }
    state.offlineNotice?.let { Notice(it, Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) }
    retained.firstOrNull { it.storageKey == pendingKey }?.let { group ->
        ConfirmRetainedDownloadClear(group, onDismiss = { pendingKey = null }) {
            actions.clearRetainedDownloads(group.storageKey)
        }
    }
}

@Composable
private fun ConfirmRetainedDownloadClear(group: RetainedDownloads, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    OfflineStorageConfirmation(
        title = stringResource(R.string.ft_offline_retained_clear_title),
        description = stringResource(R.string.ft_offline_retained_clear_body, fileSize(group.bytes)),
        confirmLabel = stringResource(R.string.ft_remove),
        tag = "confirm_retained_downloads_clear",
        onDismiss = onDismiss,
        onConfirm = onConfirm,
    )
}

@Composable
internal fun OfflineStorageConfirmation(
    title: String,
    description: String,
    confirmLabel: String,
    tag: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val confirmDismiss = remember { FlareSheetDismissHandle() }
    FlareAlertDialog(
        onDismissRequest = onDismiss,
        dismissHandle = confirmDismiss,
        title = { Text(title) },
        text = { Text(description, Modifier.verticalScroll(rememberScrollState())) },
        dismissButton = {
            TextButton(onClick = { confirmDismiss.dismiss(onDismiss) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ft_cancel)) }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    confirmDismiss.dismiss {
                        onDismiss()
                        onConfirm()
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp).testTag(tag),
            ) { Text(confirmLabel) }
        },
    )
}

@Composable
internal fun RemoveSavedAccountDialog(account: SavedAccountSummary, actions: ClientActions, onDismiss: () -> Unit) {
    var deleteDownloads by rememberSaveable(account.accountKey) { mutableStateOf(false) }
    val label = account.displayName.ifBlank { account.username }
    val removeDismiss = remember { FlareSheetDismissHandle() }
    FlareAlertDialog(
        onDismissRequest = onDismiss,
        dismissHandle = removeDismiss,
        title = { Text(stringResource(R.string.ft_remove_account_confirm)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.ft_remove_account_body, label))
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .toggleable(value = deleteDownloads, role = Role.Checkbox) { deleteDownloads = it }
                        .testTag("settings_remove_account_downloads"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = deleteDownloads, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
                    Text(stringResource(R.string.ft_offline_remove_account_downloads))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = { removeDismiss.dismiss(onDismiss) }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.ft_cancel)) }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    removeDismiss.dismiss {
                        onDismiss()
                        actions.removeSavedAccount(account.accountKey, deleteDownloads)
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_confirm_remove_account"),
            ) { Text(stringResource(R.string.ft_remove)) }
        },
    )
}

@Composable
internal fun AudioPlaybackSettingsRows(settings: AudioPlaybackSettings, actions: ClientActions) {
    SettingsSwitchRow(
        icon = ClientIcons.VolumeHigh,
        title = stringResource(R.string.ft_audio_normalize),
        subtitle = stringResource(R.string.ft_audio_normalize_description),
        checked = settings.normalizeVolume,
        onCheckedChange = { actions.setAudioSettings(settings.copy(normalizeVolume = it)) },
        tag = "settings_normalize_volume",
    )
    SettingsDivider()
    SettingsSwitchRow(
        icon = ClientIcons.Crossfade,
        title = stringResource(R.string.ft_audio_crossfade),
        subtitle = stringResource(R.string.ft_audio_crossfade_description),
        checked = settings.crossfadeEnabled,
        onCheckedChange = { actions.setAudioSettings(settings.copy(crossfadeEnabled = it)) },
        tag = "settings_crossfade_switch",
    )
    AnimatedVisibility(
        visible = settings.crossfadeEnabled,
        enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
    ) {
        AudioSettingsSlider(
            title = stringResource(R.string.ft_audio_crossfade_duration),
            valueText = { value -> pluralSeconds(value.roundToInt()) },
            value = settings.crossfadeSeconds.toFloat(),
            range = 1f..12f,
            steps = 10,
            tag = "settings_crossfade_duration",
            onCommit = { actions.setAudioSettings(settings.copy(crossfadeSeconds = it.roundToInt())) },
        )
    }
    SettingsDivider()
    SettingsDropdownRow(
        icon = ClientIcons.Equalizer,
        title = stringResource(R.string.ft_audio_effects),
        selected = settings.effectPreset,
        options = AudioEffectPreset.entries.map { preset ->
            SettingsDropdownOption(preset, stringResource(audioPresetLabel(preset)), "settings_effect_${preset.name.lowercase()}")
        },
        rowTag = "settings_audio_effects",
        triggerTag = "settings_audio_effects_trigger",
        onSelect = { actions.setAudioSettings(settings.copy(effectPreset = it)) },
    )
    AnimatedVisibility(
        visible = settings.effectPreset != AudioEffectPreset.ORIGINAL,
        enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
    ) {
        AudioSettingsSlider(
            title = stringResource(R.string.ft_audio_effect_strength),
            valueText = { stringResource(R.string.ft_audio_effect_percent, (it * 100).roundToInt()) },
            value = settings.effectStrength,
            range = 0f..1f,
            steps = 19,
            tag = "settings_effect_strength",
            onCommit = { actions.setAudioSettings(settings.copy(effectStrength = it)) },
        )
    }
}

@Composable
private fun pluralSeconds(value: Int): String = androidx.compose.ui.res.pluralStringResource(R.plurals.ft_audio_seconds, value, value)

@Composable
private fun AudioSettingsSlider(
    title: String,
    valueText: @Composable (Float) -> String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    tag: String,
    onCommit: (Float) -> Unit,
) {
    var draft by remember(value) { mutableFloatStateOf(value) }
    Column(Modifier.fillMaxWidth().padding(start = 50.dp, end = 16.dp, top = 2.dp, bottom = 10.dp)) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Text(
                valueText(draft),
                style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Slider(
            value = draft,
            onValueChange = { draft = it },
            onValueChangeFinished = { if (draft != value) onCommit(draft) },
            valueRange = range,
            steps = steps,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag(tag).semantics { contentDescription = title },
        )
    }
}

private fun audioPresetLabel(preset: AudioEffectPreset): Int = when (preset) {
    AudioEffectPreset.ORIGINAL -> R.string.ft_audio_effect_original
    AudioEffectPreset.VOCAL -> R.string.ft_audio_effect_vocal
    AudioEffectPreset.BASS -> R.string.ft_audio_effect_bass
    AudioEffectPreset.WIDE -> R.string.ft_audio_effect_wide
}
