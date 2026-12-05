package com.arcinks.flaretune.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SpeakerSettingsStatus
import com.arcinks.flaretune.playback.SpeakerPlaybackController
import com.arcinks.flaretune.playback.SpeakerPlaybackState
import com.arcinks.flaretune.playback.canOfferSpeakerOutput
import kotlinx.coroutines.CancellationException

@Composable
internal fun SpeakerOutputRecoveryRow(state: ClientUiState, actions: ClientActions) {
    val controller = actions.speakerPlayback ?: return
    val phase by controller.state.collectAsState()
    var expanded by remember(state.navigationIdentity) { mutableStateOf(false) }
    if (phase.locked && phase != SpeakerPlaybackState.CHECKING_CHECKPOINT) {
        SettingsActionRow(
            ClientIcons.VolumeLow,
            stringResource(R.string.ft_speaker_output_manage),
            tag = "settings_speaker_output_recovery",
            onClick = { expanded = true },
        )
    }
    if (expanded) {
        SpeakerOutputSheet(
            song = state.playback.current,
            online = state.offline.connected,
            controller = controller,
            loadDevices = actions::loadSpeakerSettings,
            onDismiss = { expanded = false },
        )
    }
}

@Composable
internal fun SpeakerOutputSheet(
    song: Song?,
    online: Boolean,
    controller: SpeakerPlaybackController,
    loadDevices: suspend () -> SpeakerSettingsStatus,
    onDismiss: () -> Unit,
) {
    val phase by controller.state.collectAsState()
    var devices by remember { mutableStateOf<SpeakerSettingsStatus?>(null) }
    var loading by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(online, retry) {
        devices = null
        loadFailed = false
        loading = online
        if (online) {
            try {
                devices = loadDevices()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = true
            } finally {
                loading = false
            }
        }
    }
    val dismiss = { if (!phase.busy) onDismiss() }
    FlareModalSheet(
        onDismissRequest = dismiss,
        sheetGesturesEnabled = !phase.busy,
        blockDismiss = phase.busy,
        modifier = Modifier.testTag("speaker_output_sheet"),
    ) {
        FlareSheetHeader(
            title = stringResource(if (phase.locked) R.string.ft_speaker_output_manage else R.string.ft_speaker_output_title),
            subtitle = song?.title.takeUnless { phase.locked },
            onClose = dismiss,
            closeEnabled = !phase.busy,
        )
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = 20.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val status = phase.message()
            if (status != null) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 20.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (phase.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(
                        stringResource(status),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (phase.locked) {
                if (!phase.busy && phase !in setOf(SpeakerPlaybackState.PREVIOUS_SESSION,
                        SpeakerPlaybackState.CHECKPOINT_CLEAR_FAILED)) {
                    SettingsActionRow(
                        ClientIcons.VolumeLow,
                        stringResource(R.string.ft_speaker_output_stop),
                        enabled = !phase.busy && online,
                        tag = "speaker_output_stop",
                        titleMaxLines = 2,
                        onClick = controller::stop,
                    )
                }
                if (phase == SpeakerPlaybackState.CHECKPOINT_CLEAR_FAILED) {
                    SettingsActionRow(
                        ClientIcons.Check,
                        stringResource(R.string.ft_retry),
                        tag = "speaker_output_retry_release",
                        onClick = controller::confirmSpeakerStopped,
                    )
                } else if (!phase.busy && (!online || phase in setOf(SpeakerPlaybackState.NOT_VERIFIED,
                        SpeakerPlaybackState.STOP_NOT_VERIFIED, SpeakerPlaybackState.PREVIOUS_SESSION))) {
                    SettingsActionRow(
                        ClientIcons.Check,
                        stringResource(R.string.ft_speaker_output_confirm_quiet),
                        tag = "speaker_output_manual_confirm",
                        titleMaxLines = 3,
                        onClick = controller::confirmSpeakerStopped,
                    )
                }
            } else {
                SpeakerOutputChoices(song, online, devices, loading, loadFailed, { retry++ }, controller)
            }
        }
    }
}

@Composable
private fun SpeakerOutputChoices(
    song: Song?,
    online: Boolean,
    status: SpeakerSettingsStatus?,
    loading: Boolean,
    loadFailed: Boolean,
    retry: () -> Unit,
    controller: SpeakerPlaybackController,
) {
    val available = status?.devices.orEmpty().filter { it.supported }
    val message = when {
        song?.canOfferSpeakerOutput() != true -> R.string.ft_speaker_output_unsupported
        !online -> R.string.ft_offline_needs_network
        loadFailed -> R.string.ft_speaker_output_load_failed
        status?.needsReconnect == true || status?.connected == false -> R.string.ft_speaker_output_connect
        status != null && available.isEmpty() -> R.string.ft_speaker_output_no_devices
        status != null -> R.string.ft_speaker_output_one_song
        else -> null
    }
    if (message != null) {
        Text(
            stringResource(message),
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    if (loading) {
        CircularProgressIndicator(Modifier.padding(horizontal = 20.dp, vertical = 8.dp).size(20.dp))
    }
    if (loadFailed) {
        TextButton(onClick = retry, modifier = Modifier.padding(horizontal = 12.dp).heightIn(min = 48.dp)) {
            Text(stringResource(R.string.ft_retry))
        }
    }
    if (song?.canOfferSpeakerOutput() == true && status?.connected == true && !status.needsReconnect) {
        for (device in available) {
            SettingsActionRow(
                ClientIcons.VolumeHigh,
                device.name.ifBlank { device.hardware },
                subtitle = device.hardware.takeIf { it.isNotBlank() && it != device.name },
                tag = "speaker_output_device",
                onClick = { controller.play(song, device) },
            )
        }
    }
}

private fun SpeakerPlaybackState.message(): Int? = when (this) {
    SpeakerPlaybackState.CHECKING_CHECKPOINT -> R.string.ft_speaker_output_checking_checkpoint
    SpeakerPlaybackState.LOCAL -> null
    SpeakerPlaybackState.UNAVAILABLE -> R.string.ft_speaker_output_unavailable
    SpeakerPlaybackState.UNSUPPORTED -> R.string.ft_speaker_output_unsupported
    SpeakerPlaybackState.REJECTED -> R.string.ft_speaker_output_rejected
    SpeakerPlaybackState.CHECKPOINT_ARM_FAILED -> R.string.ft_speaker_output_arm_failed
    SpeakerPlaybackState.STARTING -> R.string.ft_speaker_output_starting
    SpeakerPlaybackState.PLAYING -> R.string.ft_speaker_output_started
    SpeakerPlaybackState.NOT_VERIFIED -> R.string.ft_speaker_output_start_unverified
    SpeakerPlaybackState.STOPPING -> R.string.ft_speaker_output_stopping
    SpeakerPlaybackState.STOP_NOT_VERIFIED, SpeakerPlaybackState.PREVIOUS_SESSION -> R.string.ft_speaker_output_stop_unverified
    SpeakerPlaybackState.CLEARING_CHECKPOINT -> R.string.ft_speaker_output_clearing_checkpoint
    SpeakerPlaybackState.CHECKPOINT_CLEAR_FAILED -> R.string.ft_speaker_output_clear_failed
    SpeakerPlaybackState.LOCAL_PAUSED -> R.string.ft_speaker_output_local_paused
    SpeakerPlaybackState.LOCAL_PAUSED_TICKET_UNKNOWN -> R.string.ft_speaker_output_local_ticket_unknown
}
