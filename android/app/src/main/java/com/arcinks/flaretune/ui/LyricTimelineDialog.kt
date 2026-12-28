package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.currentSurfaceStyle
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Compact bottom frosted calibration bar that previews lyric timing shifts directly on the
 * full-screen synced lyrics without obscuring them behind a modal dialog.
 */
@Composable
internal fun LyricTimelineBar(
    song: Song,
    playing: Boolean,
    onTogglePlay: (() -> Unit)?,
    load: suspend () -> LyricTimeline,
    save: suspend (deltaMs: Int, etag: String) -> LyricTimelineSave,
    onPreviewDeltaChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onSaved: (LyricTimelineSave) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var timeline by remember(song.id, song.recordingVersion) { mutableStateOf<LyricTimeline?>(null) }
    var delta by remember(song.id, song.recordingVersion) { mutableIntStateOf(0) }
    var request by remember(song.id, song.recordingVersion) { mutableIntStateOf(0) }
    var loading by remember(song.id, song.recordingVersion) { mutableStateOf(true) }
    var saving by remember(song.id, song.recordingVersion) { mutableStateOf(false) }
    var message by remember(song.id, song.recordingVersion) { mutableStateOf<Int?>(null) }
    var changed by remember(song.id, song.recordingVersion) { mutableStateOf(false) }

    BackHandler(enabled = !saving) {
        onDismiss()
    }

    DisposableEffect(song.id) {
        onDispose { onPreviewDeltaChange(0) }
    }

    LaunchedEffect(song.id, request) {
        loading = true
        message = null
        try {
            timeline = load()
            changed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            message = if ((error as? ApiFailure)?.httpStatus in setOf(404, 422))
                R.string.ft_timeline_unavailable else R.string.ft_timeline_load_failed
        } finally {
            loading = false
        }
    }

    val preview = timeline
    val valid = preview?.allows(delta) == true
    LaunchedEffect(delta, valid, preview) {
        onPreviewDeltaChange(if (preview != null && valid) delta else 0)
    }

    val shape = RoundedCornerShape(22.dp)
    val surfaceStyle = currentSurfaceStyle()
    val legibilityTint = Color(0xFF101116).copy(alpha = if (surfaceStyle == AppSurfaceStyle.CLEAR) 0.24f else 0.14f)
    val label = when {
        delta < 0 -> stringResource(R.string.ft_timeline_early_amount, -delta)
        delta > 0 -> stringResource(R.string.ft_timeline_late_amount, delta)
        else -> stringResource(R.string.ft_timeline_no_shift)
    }
    val earlierDesc = stringResource(R.string.ft_timeline_earlier)
    val laterDesc = stringResource(R.string.ft_timeline_later)
    val controlsEnabled = preview != null && !saving && !loading && !changed

    Column(
        modifier = modifier
            .widthIn(max = 600.dp)
            .fillMaxWidth()
            .flareGlassSurface(shape = shape, dark = true, elevation = 14.dp)
            .background(legibilityTint)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .animateContentSize(FlareMotion.fastTween())
            .testTag("lyric_timeline_bar"),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        // Row 1: Play/Pause + live offset readout (tap to reset) + Cancel & Save
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (onTogglePlay != null) {
                val playDesc = stringResource(if (playing) R.string.ft_pause else R.string.ft_play)
                Box(
                    Modifier
                        .size(FlareTokens.TouchTargetMin)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = onTogglePlay)
                        .testTag("lyric_timeline_play_toggle"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(34.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.13f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            if (playing) ClientIcons.Pause else ClientIcons.Play,
                            contentDescription = playDesc,
                            modifier = Modifier.size(18.dp),
                            tint = Color.White,
                        )
                    }
                }
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .then(
                        if (controlsEnabled && delta != 0) {
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(role = Role.Button) { delta = 0 }
                                .padding(horizontal = 4.dp, vertical = 2.dp)
                        } else {
                            Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                        },
                    )
                    .testTag("lyric_timeline_readout"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White.copy(alpha = 0.72f),
                    )
                    Text(
                        text = stringResource(R.string.ft_timeline_loading),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.SemiBold,
                        color = if (delta != 0) Color(0xFFE4E4E7) else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            TextButton(
                onClick = onDismiss,
                enabled = !saving,
                colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.80f)),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("lyric_timeline_cancel"),
            ) {
                Text(stringResource(R.string.ft_cancel))
            }
            Button(
                enabled = preview != null && valid && delta != 0 && !loading && !saving && !changed,
                onClick = {
                    val current = preview ?: return@Button
                    val shift = delta
                    saving = true
                    message = null
                    scope.launch {
                        try {
                            onSaved(save(shift, current.etag))
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            val status = (error as? ApiFailure)?.httpStatus
                            changed = status == 409 || status == 412
                            message = when {
                                changed -> R.string.ft_timeline_conflict
                                status == 422 -> R.string.ft_timeline_bounds
                                else -> R.string.ft_timeline_save_failed
                            }
                        } finally {
                            saving = false
                        }
                    }
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = Color.Black,
                    disabledContainerColor = if (saving) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.16f),
                    disabledContentColor = if (saving) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.42f),
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("lyric_timeline_save"),
            ) {
                InlineBusyButtonContent(
                    busy = saving,
                    label = stringResource(R.string.ft_timeline_save),
                    busyLabel = stringResource(R.string.ft_timeline_saving),
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Row 2: Precision -50ms / Timeline Slider / +50ms
        if (preview != null) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                TimelineStepPill(
                    label = "-50ms",
                    description = earlierDesc,
                    enabled = controlsEnabled && preview.allows(delta - 50),
                    tag = "lyric_timeline_earlier",
                    onClick = { delta -= 50 },
                )
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Box(
                        Modifier
                            .width(2.dp)
                            .height(12.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.34f)),
                    )
                    Slider(
                        value = delta.toFloat(),
                        onValueChange = { value ->
                            val next = (value / 50f).roundToInt() * 50
                            if (preview.allows(next)) delta = next
                        },
                        valueRange = -5000f..5000f,
                        steps = 199,
                        enabled = controlsEnabled,
                        colors = SliderDefaults.colors(
                            thumbColor = Color.White,
                            activeTrackColor = Color.White.copy(alpha = 0.85f),
                            inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                            activeTickColor = Color.Transparent,
                            inactiveTickColor = Color.Transparent,
                        ),
                        modifier = Modifier.fillMaxWidth().testTag("lyric_timeline_slider"),
                    )
                }
                TimelineStepPill(
                    label = "+50ms",
                    description = laterDesc,
                    enabled = controlsEnabled && preview.allows(delta + 50),
                    tag = "lyric_timeline_later",
                    onClick = { delta += 50 },
                )
            }
        }

        // Row 3: Compact error / conflict / bounds warning + retry (hidden during normal calibration)
        val errorMessageRes = when {
            loading -> null
            message != null -> message
            preview != null && !valid -> R.string.ft_timeline_bounds
            else -> null
        }
        val showRetry = !loading && message != null && message != R.string.ft_timeline_unavailable && (preview == null || changed)
        if (errorMessageRes != null || showRetry) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                errorMessageRes?.let { resId ->
                    Text(
                        text = stringResource(resId),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color(0xFFFF8A80),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                }
                if (showRetry) {
                    TextButton(
                        onClick = { request++ },
                        enabled = !saving,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("lyric_timeline_retry"),
                    ) {
                        Text(stringResource(R.string.ft_retry), fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

@Composable
private fun TimelineStepPill(
    label: String,
    description: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .heightIn(min = FlareTokens.TouchTargetMin)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description }
            .testTag(tag),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .heightIn(min = 32.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (enabled) 0.14f else 0.06f))
                .padding(horizontal = 10.dp, vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                fontWeight = FontWeight.SemiBold,
                color = Color.White.copy(alpha = if (enabled) 0.94f else 0.36f),
                maxLines = 1,
            )
        }
    }
}
