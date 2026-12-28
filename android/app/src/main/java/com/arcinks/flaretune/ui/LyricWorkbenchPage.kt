package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.model.LyricCandidate
import com.arcinks.flaretune.model.LyricCandidatePreview
import com.arcinks.flaretune.model.LyricSearchQuery
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.currentSurfaceStyle
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.util.Locale

private const val LYRIC_INSPECTION_BATCH_SIZE = 4

// The API has deduplicated and ranked these summaries. Reordering the cards
// as previews arrive must never change which source is checked next.
internal fun initialLyricInspections(candidates: List<LyricCandidate>): List<LyricCandidate> {
    val seen = mutableMapOf<String, Int>()
    val first = mutableListOf<LyricCandidate>()
    val second = mutableListOf<LyricCandidate>()
    val rest = mutableListOf<LyricCandidate>()
    for (candidate in candidates) {
        val count = seen[candidate.source] ?: 0
        seen[candidate.source] = count + 1
        when (count) {
            0 -> first.add(candidate)
            1 -> second.add(candidate)
            else -> rest.add(candidate)
        }
    }
    val rounds = first + second
    return rounds + rest.take((LYRIC_INSPECTION_BATCH_SIZE - rounds.size).coerceAtLeast(0))
}

internal fun nextLyricInspectionBatch(plan: List<LyricCandidate>, checked: Set<LyricCandidate>) =
    plan.filterNot { it in checked }.take(LYRIC_INSPECTION_BATCH_SIZE)

internal fun rankLyricCandidates(
    candidates: List<LyricCandidate>,
    inspections: Map<LyricCandidate, Result<LyricCandidatePreview>>,
): List<LyricCandidate> {
    val scored = candidates.mapNotNull { match ->
        val checked = inspections[match]?.getOrNull()
        checked?.takeIf { it.score != null }?.let { match to it }
    }.toMap()
    // Tier 0: inspected with score; Tier 1: unchecked; Tier 2: failed or unqualified (score == null).
    fun tier(candidate: LyricCandidate): Int = when {
        candidate in scored -> 0
        candidate !in inspections -> 1
        else -> 2
    }
    return candidates.sortedWith(
        compareBy<LyricCandidate> { tier(it) }
            .thenByDescending { scored[it]?.score }
            .thenByDescending { scored[it]?.versionPoints }
            .thenBy { scored[it]?.durationDeltaSeconds ?: Double.POSITIVE_INFINITY },
    )
}

private enum class LyricWorkbenchStage { SEARCH, RESULTS }

internal sealed interface LyricWorkbenchPreviewState {
    data object None : LyricWorkbenchPreviewState
    data class Loading(val candidateKey: String) : LyricWorkbenchPreviewState
    data class Ready(val candidateKey: String, val preview: LyricCandidatePreview) : LyricWorkbenchPreviewState
    data class Failed(val candidateKey: String, val onRetry: () -> Unit) : LyricWorkbenchPreviewState
}

/**
 * Compact bottom frosted lyric workbench bar modeled after [LyricTimelineBar]:
 * - Stage 1 (SEARCH): title + artist inputs and search action.
 * - Stage 2 (RESULTS): Web-style horizontal candidate cards that update the full-screen player's
 *   live synced lyrics viewport as the user selects different candidates.
 */
@Composable
internal fun LyricWorkbenchBar(
    song: Song,
    online: Boolean,
    playing: Boolean,
    onTogglePlay: (() -> Unit)?,
    actions: ClientActions,
    onPreviewStateChange: (LyricWorkbenchPreviewState) -> Unit,
    onDismiss: () -> Unit,
    onSaved: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = key(song.id, song.recordingVersion) { rememberCoroutineScope() }
    var title by rememberSaveable(song.id, song.recordingVersion) { mutableStateOf(song.title.take(300)) }
    var artist by rememberSaveable(song.id, song.recordingVersion) { mutableStateOf(song.artist.take(300)) }
    var stage by remember(song.id, song.recordingVersion) { mutableStateOf(LyricWorkbenchStage.SEARCH) }
    var session by remember(song.id, song.recordingVersion) { mutableStateOf<LyricCandidateSession?>(null) }
    var searchRevision by remember(song.id, song.recordingVersion) { mutableIntStateOf(0) }
    var selected by remember(song.id, song.recordingVersion) { mutableStateOf<LyricCandidate?>(null) }
    var userSelected by remember(song.id, song.recordingVersion) { mutableStateOf(false) }
    var searching by remember(song.id, song.recordingVersion) { mutableStateOf(false) }
    var saving by remember(song.id, song.recordingVersion) { mutableStateOf(false) }
    var searchError by remember(song.id, song.recordingVersion) { mutableStateOf<Int?>(null) }
    var applyError by remember(song.id, song.recordingVersion) { mutableStateOf<Int?>(null) }

    val lookup = session
    val query = LyricSearchQuery(title.trim(), artist.trim())
    val inspections = remember(lookup, searchRevision) { mutableStateMapOf<LyricCandidate, Result<LyricCandidatePreview>>() }
    val automatic = remember(lookup) { initialLyricInspections(lookup?.results?.candidates.orEmpty()) }
    var pendingBatch by remember(lookup, searchRevision) {
        mutableStateOf(nextLyricInspectionBatch(automatic, emptySet()))
    }
    val batch = pendingBatch
    val candidates = if (lookup?.query == query) lookup.results.candidates else emptyList()
    var frozenOrder by remember(lookup, searchRevision) { mutableStateOf<List<LyricCandidate>?>(null) }
    var userScrolledResults by remember(lookup, searchRevision) { mutableStateOf(false) }
    val ranked = remember(candidates, inspections.toMap()) {
        rankLyricCandidates(candidates, inspections)
    }
    val ordered = frozenOrder ?: ranked
    val automaticComplete = candidates.isNotEmpty() && automatic.all { it in inspections }
    LaunchedEffect(lookup, searchRevision, automaticComplete, ranked) {
        if (automaticComplete && frozenOrder == null) {
            frozenOrder = ranked
        }
    }

    val activeCandidate = if (stage == LyricWorkbenchStage.RESULTS) {
        if (userSelected && selected in ordered) selected else ordered.firstOrNull()
    } else {
        null
    }
    val selectedInspection = activeCandidate?.let(inspections::get)
    val preview = selectedInspection?.getOrNull()
    val previewError = selectedInspection?.exceptionOrNull()?.let { lyricWorkbenchError(it, R.string.ft_lyrics_failed) }
    val canSearch = online && !searching && (query.title.isNotEmpty() || query.artist.isNotEmpty())
    val hasCachedResults = lookup?.query == query && candidates.isNotEmpty()

    fun back() {
        if (saving) return
        if (stage == LyricWorkbenchStage.RESULTS) {
            stage = LyricWorkbenchStage.SEARCH
            applyError = null
        } else {
            onDismiss()
        }
    }

    BackHandler(enabled = true) {
        back()
    }

    DisposableEffect(song.id) {
        onDispose { onPreviewStateChange(LyricWorkbenchPreviewState.None) }
    }

    fun search() {
        if (!canSearch || searching) return
        searchRevision += 1
        searching = true
        searchError = null
        applyError = null
        selected = null
        userSelected = false
        session = null
        scope.launch {
            try {
                val result = actions.searchLyricCandidates(song, query)
                ensureActive()
                session = result
                if (result.results.candidates.isNotEmpty()) {
                    stage = LyricWorkbenchStage.RESULTS
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                searchError = lyricWorkbenchError(failure, R.string.ft_lyric_workbench_search_failed)
            } finally {
                searching = false
            }
        }
    }

    LaunchedEffect(lookup, searchRevision, stage, online, batch) {
        if (!online || stage != LyricWorkbenchStage.RESULTS || lookup == null || batch.isEmpty()) return@LaunchedEffect
        try {
            val checked = actions.inspectLyricCandidates(song, lookup, batch)
            ensureActive()
            if (lookup !== session || stage != LyricWorkbenchStage.RESULTS) return@LaunchedEffect
            batch.forEach { match ->
                inspections[match] = checked[match] ?: Result.failure(ApiFailure(Failure.INVALID_RESPONSE))
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Exception) {
            ensureActive()
            if (lookup !== session || stage != LyricWorkbenchStage.RESULTS) return@LaunchedEffect
            if (failure is ApiFailure && failure.failure in setOf(Failure.RETIRED, Failure.SESSION_EXPIRED)) {
                session = null
                stage = LyricWorkbenchStage.SEARCH
                searchError = lyricWorkbenchError(failure, R.string.ft_lyric_workbench_search_failed)
                return@LaunchedEffect
            }
            batch.forEach { inspections[it] = Result.failure(failure) }
        }
        pendingBatch = nextLyricInspectionBatch(automatic, inspections.keys)
    }

    LaunchedEffect(lookup, activeCandidate, batch, online) {
        if (online && lookup != null && activeCandidate != null && batch.isEmpty() && activeCandidate !in inspections) {
            pendingBatch = listOf(activeCandidate)
        }
    }

    val retryCandidate: (LyricCandidate) -> Unit = { target ->
        if (online && batch.isEmpty()) {
            inspections.remove(target)
            pendingBatch = listOf(target)
        }
    }

    LaunchedEffect(stage, activeCandidate, preview, previewError, batch) {
        if (stage != LyricWorkbenchStage.RESULTS || activeCandidate == null) {
            onPreviewStateChange(LyricWorkbenchPreviewState.None)
            return@LaunchedEffect
        }
        val key = "${activeCandidate.source}/${activeCandidate.providerLyricId}"
        val nextState = when {
            preview != null -> LyricWorkbenchPreviewState.Ready(key, preview)
            previewError != null -> LyricWorkbenchPreviewState.Failed(key) { retryCandidate(activeCandidate) }
            activeCandidate in batch || online -> LyricWorkbenchPreviewState.Loading(key)
            else -> LyricWorkbenchPreviewState.None
        }
        onPreviewStateChange(nextState)
    }

    fun apply() {
        val chosen = activeCandidate ?: return
        if (!online || saving || lookup == null || preview == null) return
        selected = chosen
        userSelected = true
        saving = true
        applyError = null
        scope.launch {
            try {
                actions.applyLyricCandidate(song, lookup, chosen)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                val message = lyricWorkbenchError(failure, R.string.ft_lyric_workbench_apply_failed)
                if (message == R.string.ft_lyric_workbench_conflict || message == R.string.ft_lyric_workbench_gone) {
                    selected = null
                    userSelected = false
                    session = null
                    stage = LyricWorkbenchStage.SEARCH
                    searchError = message
                } else {
                    applyError = message
                }
                saving = false
                return@launch
            }
            saving = false
            onSaved()
        }
    }

    val shape = RoundedCornerShape(20.dp)
    val surfaceStyle = currentSurfaceStyle()
    val legibilityTint = Color(0xFF101116).copy(alpha = if (surfaceStyle == AppSurfaceStyle.CLEAR) 0.26f else 0.16f)
    val maxBarWidth = if (stage == LyricWorkbenchStage.RESULTS) 780.dp else 600.dp
    val maxBarHeight = (LocalConfiguration.current.screenHeightDp.dp * 0.48f).coerceAtLeast(180.dp)

    CompositionLocalProvider(LocalContentColor provides Color.White) {
    Column(
        modifier = modifier
            .widthIn(max = maxBarWidth)
            .fillMaxWidth()
            .heightIn(max = maxBarHeight)
            .flareGlassSurface(shape = shape, dark = true, elevation = 14.dp)
            .background(legibilityTint)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 8.dp)
            .animateContentSize(FlareMotion.fastTween())
            .testTag("lyric_workbench_page"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AnimatedContent(
            targetState = stage,
            transitionSpec = { fadeIn(tween(180)) togetherWith fadeOut(tween(140)) },
            label = "lyric_workbench_stage",
        ) { currentStage ->
            if (currentStage == LyricWorkbenchStage.SEARCH) {
                WorkbenchSearchStage(
                    title = title,
                    artist = artist,
                    searching = searching,
                    canSearch = canSearch,
                    online = online,
                    hasCachedResults = hasCachedResults,
                    searchError = searchError,
                    emptyResult = lookup?.query == query && lookup.results.candidates.isEmpty(),
                    onTitleChange = { title = it.take(300); searchError = null },
                    onArtistChange = { artist = it.take(300); searchError = null },
                    onSearch = ::search,
                    onResumeResults = { stage = LyricWorkbenchStage.RESULTS },
                    onDismiss = onDismiss,
                )
            } else {
                val nextBatch = candidates.asSequence()
                    .filter { it !in inspections && it !in batch }
                    .take(LYRIC_INSPECTION_BATCH_SIZE)
                    .toList()
                WorkbenchResultsStage(
                    song = song,
                    lookup = lookup,
                    searchRevision = searchRevision,
                    ordered = ordered,
                    inspections = inspections,
                    batch = batch,
                    nextBatch = nextBatch,
                    activeCandidate = activeCandidate,
                    preview = preview,
                    previewError = previewError,
                    applyError = applyError,
                    online = online,
                    playing = playing,
                    saving = saving,
                    userInteracted = userSelected || userScrolledResults,
                    onTogglePlay = onTogglePlay,
                    onBackToSearch = ::back,
                    onDismiss = { if (!saving) onDismiss() },
                    onSelectCandidate = { match ->
                        if (frozenOrder == null && ordered.isNotEmpty()) {
                            frozenOrder = ordered
                        }
                        applyError = null
                        userSelected = true
                        selected = match
                    },
                    onUserScroll = {
                        userScrolledResults = true
                        if (frozenOrder == null && ordered.isNotEmpty()) {
                            frozenOrder = ordered
                        }
                    },
                    onCheckMore = {
                        if (frozenOrder == null && ordered.isNotEmpty()) {
                            frozenOrder = ordered
                        }
                        pendingBatch = nextBatch
                    },
                    onRetrySelected = { activeCandidate?.let(retryCandidate) },
                    onApply = ::apply,
                )
            }
        }
    }
    }
}

@Composable
private fun WorkbenchSearchStage(
    title: String,
    artist: String,
    searching: Boolean,
    canSearch: Boolean,
    online: Boolean,
    hasCachedResults: Boolean,
    searchError: Int?,
    emptyResult: Boolean,
    onTitleChange: (String) -> Unit,
    onArtistChange: (String) -> Unit,
    onSearch: () -> Unit,
    onResumeResults: () -> Unit,
    onDismiss: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val submit = {
        focus.clearFocus()
        onSearch()
    }
    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedTextColor = Color.White,
        unfocusedTextColor = Color.White,
        disabledTextColor = Color.White.copy(alpha = 0.55f),
        focusedBorderColor = Color.White.copy(alpha = 0.78f),
        unfocusedBorderColor = Color.White.copy(alpha = 0.24f),
        disabledBorderColor = Color.White.copy(alpha = 0.12f),
        focusedLabelColor = Color.White.copy(alpha = 0.88f),
        unfocusedLabelColor = Color.White.copy(alpha = 0.62f),
        disabledLabelColor = Color.White.copy(alpha = 0.42f),
        cursorColor = Color.White,
        focusedContainerColor = Color.White.copy(alpha = 0.08f),
        unfocusedContainerColor = Color.White.copy(alpha = 0.05f),
        disabledContainerColor = Color.White.copy(alpha = 0.03f),
    )

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = stringResource(R.string.ft_lyric_workbench_search),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            if (hasCachedResults) {
                TextButton(
                    onClick = { focus.clearFocus(); onResumeResults() },
                    enabled = !searching,
                    colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.92f)),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    modifier = Modifier
                        .heightIn(min = FlareTokens.TouchTargetMin)
                        .testTag("lyric_workbench_resume_results"),
                ) {
                    Text(stringResource(R.string.ft_lyric_workbench_preview), maxLines = 1)
                    Spacer(Modifier.width(2.dp))
                    Icon(ClientIcons.ChevronRight, null, modifier = Modifier.size(16.dp))
                }
            }
            FrostedCircleIconButton(
                icon = ClientIcons.Close,
                contentDescription = stringResource(R.string.ft_close),
                enabled = !searching,
                onClick = { focus.clearFocus(); onDismiss() },
                modifier = Modifier.testTag("lyric_workbench_close"),
            )
        }

        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val inlineRow = maxWidth >= 480.dp
            if (inlineRow) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = onTitleChange,
                        enabled = !searching,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        label = { Text(stringResource(R.string.ft_lyric_workbench_song), maxLines = 1) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.weight(1f).testTag("lyric_workbench_title"),
                    )
                    OutlinedTextField(
                        value = artist,
                        onValueChange = onArtistChange,
                        enabled = !searching,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        label = { Text(stringResource(R.string.ft_artist_label), maxLines = 1) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier.weight(1f).testTag("lyric_workbench_artist"),
                    )
                    WorkbenchPrimaryPillButton(
                        enabled = canSearch,
                        busy = searching,
                        label = stringResource(R.string.ft_search_action),
                        busyLabel = stringResource(R.string.ft_lyric_workbench_searching),
                        onClick = submit,
                        modifier = Modifier.testTag("lyric_workbench_search"),
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = title,
                        onValueChange = onTitleChange,
                        enabled = !searching,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        label = { Text(stringResource(R.string.ft_lyric_workbench_song), maxLines = 1) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                        modifier = Modifier.fillMaxWidth().testTag("lyric_workbench_title"),
                    )
                    OutlinedTextField(
                        value = artist,
                        onValueChange = onArtistChange,
                        enabled = !searching,
                        singleLine = true,
                        shape = RoundedCornerShape(14.dp),
                        colors = fieldColors,
                        label = { Text(stringResource(R.string.ft_artist_label), maxLines = 1) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { submit() }),
                        modifier = Modifier.fillMaxWidth().testTag("lyric_workbench_artist"),
                    )
                    WorkbenchPrimaryPillButton(
                        enabled = canSearch,
                        busy = searching,
                        label = stringResource(R.string.ft_search_action),
                        busyLabel = stringResource(R.string.ft_lyric_workbench_searching),
                        onClick = submit,
                        modifier = Modifier.fillMaxWidth().testTag("lyric_workbench_search"),
                    )
                }
            }
        }

        val statusMessage = searchError ?: when {
            !online -> R.string.ft_offline_needs_network
            emptyResult -> R.string.ft_lyric_workbench_empty
            else -> null
        }
        statusMessage?.let {
            WorkbenchBarStatus(message = it, error = searchError != null)
        }
    }
}

@Composable
private fun WorkbenchResultsStage(
    song: Song,
    lookup: LyricCandidateSession?,
    searchRevision: Int,
    ordered: List<LyricCandidate>,
    inspections: Map<LyricCandidate, Result<LyricCandidatePreview>>,
    batch: List<LyricCandidate>,
    nextBatch: List<LyricCandidate>,
    activeCandidate: LyricCandidate?,
    preview: LyricCandidatePreview?,
    previewError: Int?,
    applyError: Int?,
    online: Boolean,
    playing: Boolean,
    saving: Boolean,
    userInteracted: Boolean,
    onTogglePlay: (() -> Unit)?,
    onBackToSearch: () -> Unit,
    onDismiss: () -> Unit,
    onSelectCandidate: (LyricCandidate) -> Unit,
    onUserScroll: () -> Unit,
    onCheckMore: () -> Unit,
    onRetrySelected: () -> Unit,
    onApply: () -> Unit,
) {
    val rowState = rememberLazyListState()
    LaunchedEffect(rowState) {
        rowState.interactionSource.interactions.collect { interaction ->
            if (interaction is DragInteraction.Start) {
                onUserScroll()
            }
        }
    }
    // Keep the viewport anchored at index 0 while automatic ranking reorders candidates before user interaction,
    // preventing LazyListState's key-anchor preservation from dragging the viewport into the middle of the row.
    LaunchedEffect(lookup, searchRevision, ordered, userInteracted) {
        if (!userInteracted && ordered.isNotEmpty()) {
            rowState.scrollToItem(0)
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Row 1: Back to search + Play/Pause + compact title/caveat + white Check apply + Close
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            FrostedCircleIconButton(
                icon = ClientIcons.ChevronLeft,
                contentDescription = stringResource(R.string.ft_back),
                enabled = !saving,
                onClick = onBackToSearch,
                modifier = Modifier.testTag("lyric_workbench_back"),
            )
            if (onTogglePlay != null) {
                FrostedCircleIconButton(
                    icon = if (playing) ClientIcons.Pause else ClientIcons.Play,
                    contentDescription = stringResource(if (playing) R.string.ft_pause else R.string.ft_play),
                    enabled = true,
                    onClick = onTogglePlay,
                    modifier = Modifier.testTag("lyric_workbench_play_toggle"),
                )
            }
            Column(
                modifier = Modifier.weight(1f).padding(horizontal = 4.dp),
                verticalArrangement = Arrangement.spacedBy(1.dp),
            ) {
                val primaryHeader = when {
                    preview != null && preview.score == null -> stringResource(
                        when (preview.versionEvidence) {
                            "drift" -> R.string.ft_lyric_workbench_drift
                            "mismatch" -> R.string.ft_lyric_workbench_mismatch
                            else -> R.string.ft_lyric_workbench_insufficient
                        },
                    )
                    preview?.rankingUsesSearch == true -> stringResource(R.string.ft_lyric_workbench_search_score)
                    lookup?.results?.partial == true -> stringResource(R.string.ft_lyric_workbench_partial)
                    activeCandidate != null && activeCandidate in batch -> stringResource(R.string.ft_lyric_workbench_checking)
                    else -> stringResource(R.string.ft_lyric_workbench_title)
                }
                Text(
                    text = primaryHeader,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    color = Color.White.copy(alpha = 0.90f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            WorkbenchApplyCheckButton(
                enabled = online && !saving && preview != null,
                busy = saving,
                contentDescription = stringResource(R.string.ft_lyric_workbench_apply),
                onClick = onApply,
                modifier = Modifier.testTag("lyric_workbench_apply"),
            )
            FrostedCircleIconButton(
                icon = ClientIcons.Close,
                contentDescription = stringResource(R.string.ft_close),
                enabled = !saving,
                onClick = onDismiss,
                modifier = Modifier.testTag("lyric_workbench_close"),
            )
        }

        // Optional inline error / retry bar
        val errorBanner = applyError ?: previewError ?: R.string.ft_offline_needs_network.takeUnless { online }
        if (errorBanner != null) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    WorkbenchBarStatus(
                        message = errorBanner,
                        error = applyError != null || previewError != null,
                    )
                }
                if (previewError != null && applyError == null) {
                    TextButton(
                        enabled = online && batch.isEmpty(),
                        onClick = onRetrySelected,
                        colors = ButtonDefaults.textButtonColors(contentColor = Color.White.copy(alpha = 0.92f)),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin),
                    ) {
                        Text(stringResource(R.string.ft_retry))
                    }
                }
            }
        }

        // Row 2: Compact horizontal Web-style candidate cards
        LazyRow(
            state = rowState,
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lyric_workbench_content"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(horizontal = 2.dp, vertical = 1.dp),
        ) {
            items(ordered, key = { "${it.source}/${it.providerLyricId}" }) { match ->
                val inspection = inspections[match]
                val checked = inspection?.getOrNull()
                val isSelected = match == activeCandidate
                val isChecking = match in batch
                val isFailed = inspection?.isFailure == true
                WorkbenchCandidateCard(
                    song = song,
                    match = match,
                    lookup = lookup,
                    checked = checked,
                    isSelected = isSelected,
                    isChecking = isChecking,
                    isFailed = isFailed,
                    enabled = online && !saving,
                    onClick = { onSelectCandidate(match) },
                )
            }
            if (batch.isNotEmpty() || nextBatch.isNotEmpty()) {
                item(key = "check_more") {
                    val cardShape = RoundedCornerShape(13.dp)
                    val checkingMore = batch.isNotEmpty()
                    val canCheckMore = online && !checkingMore && !saving && nextBatch.isNotEmpty()
                    Box(
                        modifier = Modifier
                            .widthIn(min = 108.dp)
                            .heightIn(min = 68.dp)
                            .clip(cardShape)
                            .background(Color.White.copy(alpha = 0.05f))
                            .border(1.dp, Color.White.copy(alpha = 0.22f), cardShape)
                            .clickable(enabled = canCheckMore, role = Role.Button, onClick = onCheckMore)
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                            .testTag("lyric_workbench_check_more"),
                        contentAlignment = Alignment.Center,
                    ) {
                        InlineBusyButtonContent(
                            busy = checkingMore,
                            label = stringResource(R.string.ft_lyric_workbench_check_more),
                            busyLabel = stringResource(R.string.ft_lyric_workbench_checking),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun WorkbenchCandidateCard(
    song: Song,
    match: LyricCandidate,
    lookup: LyricCandidateSession?,
    checked: LyricCandidatePreview?,
    isSelected: Boolean,
    isChecking: Boolean,
    isFailed: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val cardShape = RoundedCornerShape(13.dp)
    val accent = Color.White.copy(alpha = 0.88f)
    val containerColor = if (isSelected) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.06f)
    val borderColor = if (isSelected) accent else Color.White.copy(alpha = 0.12f)
    val borderWidth = if (isSelected) 1.5.dp else 0.8.dp

    Column(
        modifier = Modifier
            .width(184.dp)
            .heightIn(min = 68.dp)
            .clip(cardShape)
            .background(containerColor)
            .border(borderWidth, borderColor, cardShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 10.dp, vertical = 7.dp)
            .testTag("lyric_workbench_candidate_${match.providerLyricId}"),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        // Row 1: Source name + compact score pill
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(
                text = lyricSourceName(match, lookup),
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Medium,
                color = if (isSelected) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.72f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (checked != null) {
                val eligible = checked.score != null
                val scoreText = checked.score?.let { stringResource(R.string.ft_lyric_workbench_score, it) }
                    ?: stringResource(R.string.ft_lyric_workbench_ineligible)
                Box(
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(if (eligible) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.10f))
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = scoreText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = if (eligible) accent else Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Row 2: Single-line matched song title
        Text(
            text = match.title.ifBlank { song.title },
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )

        // Row 3: Sync mode & translation facts OR inspection state
        when {
            checked != null -> {
                Text(
                    text = lyricPreviewFacts(checked),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.72f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            isChecking -> {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(11.dp),
                        strokeWidth = 1.5.dp,
                        color = Color.White.copy(alpha = 0.78f),
                    )
                    Text(
                        text = stringResource(R.string.ft_lyric_workbench_checking),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            isFailed -> {
                Text(
                    text = stringResource(R.string.ft_lyric_workbench_check_failed),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            else -> {
                Text(
                    text = stringResource(R.string.ft_lyric_workbench_unchecked),
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.54f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun WorkbenchApplyCheckButton(
    enabled: Boolean,
    busy: Boolean,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val circleColor = when {
        busy -> Color.White.copy(alpha = 0.24f)
        enabled -> Color.White
        else -> Color.White.copy(alpha = 0.16f)
    }
    val iconTint = when {
        busy -> Color.White
        enabled -> Color.Black
        else -> Color.White.copy(alpha = 0.42f)
    }
    Box(
        modifier = modifier
            .size(FlareTokens.TouchTargetMin)
            .clip(CircleShape)
            .clickable(enabled = enabled && !busy, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(circleColor),
            contentAlignment = Alignment.Center,
        ) {
            if (busy) {
                CircularProgressIndicator(
                    modifier = Modifier.size(16.dp),
                    strokeWidth = 2.dp,
                    color = iconTint,
                )
            } else {
                Icon(
                    imageVector = ClientIcons.Check,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(18.dp),
                    tint = iconTint,
                )
            }
        }
    }
}

@Composable
private fun FrostedCircleIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    contentDescription: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .size(FlareTokens.TouchTargetMin)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(CircleShape)
                .background(Color.White.copy(alpha = if (enabled) 0.13f else 0.06f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                modifier = Modifier.size(18.dp),
                tint = Color.White.copy(alpha = if (enabled) 1f else 0.42f),
            )
        }
    }
}

@Composable
private fun WorkbenchPrimaryPillButton(
    enabled: Boolean,
    busy: Boolean,
    label: String,
    busyLabel: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        enabled = enabled,
        onClick = onClick,
        shape = CircleShape,
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = Color.Black,
            disabledContainerColor = if (busy) Color.White.copy(alpha = 0.24f) else Color.White.copy(alpha = 0.16f),
            disabledContentColor = if (busy) Color.White.copy(alpha = 0.92f) else Color.White.copy(alpha = 0.42f),
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
        modifier = modifier.heightIn(min = FlareTokens.TouchTargetMin),
    ) {
        InlineBusyButtonContent(busy = busy, label = label, busyLabel = busyLabel)
    }
}

@Composable
private fun WorkbenchBarStatus(message: Int, error: Boolean) {
    Text(
        text = stringResource(message),
        style = MaterialTheme.typography.bodySmall,
        color = if (error) MaterialTheme.colorScheme.error else Color.White.copy(alpha = 0.72f),
        modifier = Modifier
            .padding(horizontal = 4.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun lyricPreviewFacts(preview: LyricCandidatePreview): String {
    val mode = stringResource(
        when (preview.syncMode) {
            "word" -> R.string.ft_lyric_workbench_word
            "line" -> R.string.ft_lyric_workbench_line
            else -> R.string.ft_lyric_workbench_plain
        },
    )
    val locale = LocalLocale.current.platformLocale
    val translation = when {
        !preview.translationAvailable -> stringResource(R.string.ft_lyric_workbench_no_translation)
        preview.translationLanguage == null -> stringResource(R.string.ft_lyric_workbench_unknown_translation)
        else -> {
            val tag = if (preview.translationLanguage == "zh") "zh-Hans" else preview.translationLanguage
            val language = Locale.forLanguageTag(tag)
            val name = language.getDisplayName(locale).ifBlank { preview.translationLanguage }
            stringResource(R.string.ft_lyric_workbench_translation, name)
        }
    }
    return "$mode · $translation"
}

@Composable
private fun lyricSourceName(candidate: LyricCandidate, session: LyricCandidateSession?): String =
    session?.results?.sourceNames?.get(candidate.source) ?: when (candidate.source) {
        "youtube" -> "YouTube Music"
        "lrclib" -> "LRCLIB"
        "kugou" -> LocalMusicSourceNames.current["kugou"]?.takeIf(String::isNotBlank) ?: musicSourceName("kugou")
        else -> stringResource(R.string.ft_lyric_workbench_custom_source)
    }

private fun lyricWorkbenchError(error: Throwable, fallback: Int): Int {
    val failure = error as? ApiFailure ?: return fallback
    return when {
        failure.code.equals("LYRIC_RESULT_CHANGED", ignoreCase = true) -> R.string.ft_lyric_workbench_conflict
        failure.code.equals("LYRIC_CANDIDATE_NOT_FOUND", ignoreCase = true) ||
            failure.code.equals("candidate_not_found", ignoreCase = true) -> R.string.ft_lyric_workbench_gone
        failure.code.equals("LYRIC_ONLINE_DISABLED", ignoreCase = true) -> R.string.ft_lyric_management_lookup_disabled
        failure.failure == Failure.SERVER_UPGRADE_REQUIRED -> R.string.ft_notice_server_upgrade_required
        failure.failure == Failure.SERVER_INCOMPATIBLE -> R.string.ft_notice_server_incompatible
        failure.failure == Failure.CLIENT_UPDATE_REQUIRED -> R.string.ft_notice_client_update_required
        failure.failure == Failure.NETWORK -> R.string.ft_notice_network
        else -> fallback
    }
}
