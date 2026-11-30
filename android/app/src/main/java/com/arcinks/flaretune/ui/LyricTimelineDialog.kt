package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun LyricTimelineDialog(
    song: Song,
    positionMs: Long,
    load: suspend () -> LyricTimeline,
    save: suspend (deltaMs: Int, etag: String) -> LyricTimelineSave,
    onDismiss: () -> Unit,
    onSaved: (LyricTimelineSave) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var timeline by remember(song.id) { mutableStateOf<LyricTimeline?>(null) }
    var delta by remember(song.id) { mutableIntStateOf(0) }
    var request by remember(song.id) { mutableIntStateOf(0) }
    var loading by remember(song.id) { mutableStateOf(true) }
    var saving by remember(song.id) { mutableStateOf(false) }
    var message by remember(song.id) { mutableStateOf<Int?>(null) }
    var changed by remember(song.id) { mutableStateOf(false) }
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
    RegisterModalOverlay()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.ft_timeline_title)) },
        text = {
            Column(
                Modifier.fillMaxWidth()
                    .heightIn(max = 375.dp)
                    .verticalScroll(rememberScrollState())
                    .animateContentSize(FlareMotion.standardTween()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(song.title, style = MaterialTheme.typography.titleSmall)
                Text(stringResource(R.string.ft_timeline_shared))
                AnimatedVisibility(
                    visible = loading,
                    enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                    exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                ) {
                    Text(stringResource(R.string.ft_timeline_loading))
                }
                AnimatedVisibility(
                    visible = message != null,
                    enter = expandVertically(FlareMotion.standardTween()) + fadeIn(FlareMotion.fastTween()),
                    exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                ) {
                    message?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
                }
                if (preview != null) {
                    val label = when {
                        delta < 0 -> stringResource(R.string.ft_timeline_early_amount, -delta)
                        delta > 0 -> stringResource(R.string.ft_timeline_late_amount, delta)
                        else -> stringResource(R.string.ft_timeline_no_shift)
                    }
                    Text(
                        label,
                        style = MaterialTheme.typography.titleSmall.copy(fontFeatureSettings = "tnum"),
                    )
                    Slider(
                        value = delta.toFloat(),
                        onValueChange = { value ->
                            val next = (value / 50f).roundToInt() * 50
                            if (preview.allows(next)) delta = next
                        },
                        valueRange = -5000f..5000f,
                        steps = 199,
                        enabled = !saving && !loading && !changed,
                        modifier = Modifier.testTag("lyric_timeline_slider"),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(
                            onClick = { delta -= 50 },
                            enabled = !saving && !loading && !changed && preview.allows(delta - 50),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.ft_timeline_earlier)) }
                        TextButton(
                            onClick = { delta += 50 },
                            enabled = !saving && !loading && !changed && preview.allows(delta + 50),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.ft_timeline_later)) }
                    }
                    if (valid) TimelinePreview(preview, positionMs, delta)
                    AnimatedVisibility(
                        visible = !valid,
                        enter = expandVertically(FlareMotion.fastTween()) + fadeIn(FlareMotion.fastTween()),
                        exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                    ) {
                        Text(stringResource(R.string.ft_timeline_bounds), color = MaterialTheme.colorScheme.error)
                    }
                }
                AnimatedVisibility(
                    visible = !loading && message != null && (preview == null || changed),
                    enter = expandVertically(FlareMotion.fastTween()) + fadeIn(FlareMotion.fastTween()),
                    exit = shrinkVertically(FlareMotion.fastTween()) + fadeOut(FlareMotion.fastTween()),
                ) {
                    TextButton(
                        onClick = { request++ },
                        enabled = !saving,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.ft_retry)) }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = preview != null && valid && delta != 0 && !loading && !saving && !changed,
                onClick = {
                    val current = preview ?: return@TextButton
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
                modifier = Modifier.heightIn(min = 48.dp).testTag("lyric_timeline_save"),
            ) {
                Text(stringResource(if (saving) R.string.ft_timeline_saving else R.string.ft_timeline_save))
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !saving,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.ft_cancel)) }
        },
    )
}

@Composable
private fun TimelinePreview(preview: LyricTimeline, positionMs: Long, deltaMs: Int) {
    val timed = remember(preview) { preview.document.lines.filter { it.timeSeconds != null } }
    val position = (positionMs - deltaMs) / 1000.0
    val active = timed.indexOfLast { requireNotNull(it.timeSeconds) <= position }
    val start = (active - 1).coerceAtLeast(0)
    for (index in start until (start + 3).coerceAtMost(timed.size)) {
        val line = timed[index]
        val current = index == active
        val tone = if (current) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
        val safeTime = (requireNotNull(line.timeSeconds) * 1000 + deltaMs).roundToInt().coerceAtLeast(0)
        val lyric = if (current) {
            val activeWord = line.words.indexOfLast { it.startTimeSeconds <= position }
            androidx.compose.ui.text.buildAnnotatedString {
                line.words.takeIf { it.isNotEmpty() }?.forEachIndexed { wordIndex, word ->
                    if (wordIndex == activeWord) {
                        pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold))
                        append(word.text)
                        pop()
                    } else append(word.text)
                } ?: append(line.text)
            }
        } else androidx.compose.ui.text.AnnotatedString(line.text)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "${formatTime(safeTime.toLong())}.${(safeTime % 1000).toString().padStart(3, '0')}",
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = tone,
            )
            Text(lyric, color = tone, modifier = Modifier.weight(1f))
        }
    }
}
