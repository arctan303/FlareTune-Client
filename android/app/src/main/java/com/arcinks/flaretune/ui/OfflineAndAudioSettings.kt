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
import com.arcinks.flaretune.model.OnlineAudioQuality
import com.arcinks.flaretune.playback.AudioEffectPreset
import com.arcinks.flaretune.playback.AudioPlaybackSettings
import kotlin.math.roundToInt

@Composable
internal fun RemoveSavedAccountDialog(account: SavedAccountSummary, actions: ClientActions, onDismiss: () -> Unit) {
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
                        actions.removeSavedAccount(account.accountKey)
                    }
                },
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.heightIn(min = 48.dp).testTag("settings_confirm_remove_account"),
            ) { Text(stringResource(R.string.ft_remove)) }
        },
    )
}

@Composable
internal fun AudioPlaybackSettingsRows(
    settings: AudioPlaybackSettings,
    actions: ClientActions,
    showOnlineQuality: Boolean = false,
) {
    if (showOnlineQuality) {
        SettingsDropdownRow(
            icon = ClientIcons.Equalizer,
            title = stringResource(R.string.ft_audio_quality_title),
            subtitle = stringResource(R.string.ft_audio_quality_description),
            selected = settings.onlineQuality,
            options = OnlineAudioQuality.entries.map { tier ->
                SettingsDropdownOption(tier, stringResource(audioQualityLabel(tier)), "settings_quality_${tier.wire}")
            },
            rowTag = "settings_online_quality",
            triggerTag = "settings_online_quality_trigger",
            onSelect = { actions.setAudioSettings(settings.copy(onlineQuality = it)) },
        )
        SettingsDivider()
    }
    SettingsSwitchRow(
        icon = ClientIcons.VolumeHigh,
        title = stringResource(R.string.ft_audio_normalize),
        subtitle = null,
        checked = settings.normalizeVolume,
        onCheckedChange = { actions.setAudioSettings(settings.copy(normalizeVolume = it)) },
        tag = "settings_normalize_volume",
    )
    SettingsDivider()
    SettingsSwitchRow(
        icon = ClientIcons.Crossfade,
        title = stringResource(R.string.ft_audio_crossfade),
        subtitle = null,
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

private fun audioQualityLabel(quality: OnlineAudioQuality): Int = when (quality) {
    OnlineAudioQuality.STANDARD -> R.string.ft_audio_quality_standard
    OnlineAudioQuality.HIGH -> R.string.ft_audio_quality_high
    OnlineAudioQuality.LOSSLESS -> R.string.ft_audio_quality_lossless
}
