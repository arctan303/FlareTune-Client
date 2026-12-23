package com.arcinks.flaretune.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.BasicAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistLinkIndex
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private data class ArtistMergeProposal(val artist: Artist, val detach: Boolean)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ArtistMergeDialog(artist: Artist, aliases: List<Artist>, actions: ClientActions, onDismiss: () -> Unit) {
    val requestedId = artist.id ?: return
    var query by remember { mutableStateOf(artist.name) }
    var index by remember { mutableStateOf<ArtistLinkIndex?>(null) }
    var loading by remember { mutableStateOf(true) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    var readVersion by remember { mutableIntStateOf(0) }
    var proposal by remember { mutableStateOf<ArtistMergeProposal?>(null) }
    var representativeTitles by remember { mutableStateOf<List<String>>(emptyList()) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(query, readVersion) {
        loading = true
        if (readVersion == 0 && query != artist.name) delay(200)
        try {
            index = actions.loadArtistLinks(query)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            index = null
            error = R.string.ft_artist_merge_error
        } finally {
            loading = false
        }
    }

    LaunchedEffect(proposal) {
        representativeTitles = emptyList()
        val selected = proposal?.takeUnless { it.detach }?.artist?.id ?: return@LaunchedEffect
        try {
            representativeTitles = actions.previewArtistLink(selected).map { it.title }.take(3)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // The candidate name and source still identify the proposed merge.
        }
    }

    val current = index
    val canonicalId = if (current == null) artist.canonicalArtistId ?: requestedId else current.links[requestedId] ?: requestedId
    val groupMembers = current?.groups.orEmpty().values.flatMap { group ->
        group.members.map { member ->
            Artist(member.name.ifBlank { member.id }, coverUrl = member.coverUrl, id = member.id,
                source = member.source, knownSongCount = null, knownAlbumCount = null)
        }
    }
    val knownArtists = (listOf(artist) + aliases + current?.artists.orEmpty() + groupMembers)
        .filter { it.id != null }.associateBy { it.id!! }
    val canonicalName = knownArtists[canonicalId]?.name
        ?: current?.groups?.get(canonicalId)?.name ?: artist.name
    val currentLinks = current?.links.orEmpty()
    val linked = currentLinks.filterValues { it == canonicalId }.keys
    val candidates = current?.artists.orEmpty().filter { candidate ->
        val id = candidate.id ?: return@filter false
        // A group may merge into another root. A member must be unlinked first.
        id != canonicalId && id !in currentLinks &&
            (candidate.canonicalArtistId == null || candidate.canonicalArtistId == id)
    }

    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - 48.dp).coerceAtLeast(200.dp)
    FlareDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        dismissOnBackPress = !saving,
        dismissOnClickOutside = !saving,
    ) { dismissDialog ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("artist_merge_dialog"),
        ) {
            Column(Modifier.padding(FlareTokens.SpaceXl), verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd)) {
                Text(stringResource(R.string.ft_artist_merge), style = MaterialTheme.typography.headlineSmall)
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        proposal = null
                        error = null
                        loading = true
                    },
                    enabled = !saving,
                    singleLine = true,
                    label = { Text(stringResource(R.string.ft_artist_merge_search)) },
                    trailingIcon = if (loading) {
                        { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("artist_merge_search"),
                )
                error?.let { message -> Text(stringResource(message), color = MaterialTheme.colorScheme.error) }
                if (!loading && current == null) {
                    TextButton(onClick = { error = null; readVersion++ }) { Text(stringResource(R.string.ft_retry)) }
                }
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 250.dp).weight(1f, fill = false)) {
                    if (linked.isNotEmpty()) {
                        item { Text(stringResource(R.string.ft_artist_merge_existing), style = MaterialTheme.typography.labelLarge) }
                    }
                    items(linked.toList(), key = { "linked:$it" }) { id ->
                        val alias = knownArtists[id] ?: Artist(id, id = id)
                        ListItem(
                            headlineContent = { Text(alias.name) }, supportingContent = { Text(artistMergeSource(alias)) },
                            trailingContent = {
                                TextButton(
                                    onClick = { proposal = ArtistMergeProposal(alias, detach = true) },
                                    enabled = !saving && !loading,
                                ) { Text(stringResource(R.string.ft_artist_merge_unlink)) }
                            },
                            modifier = Modifier.testTag("artist_merge_linked_$id"),
                        )
                    }
                    items(candidates, key = { "candidate:${it.id}" }) { candidate ->
                        ListItem(
                            headlineContent = { Text(candidate.name) },
                            supportingContent = { Text(artistMergeSource(candidate)) },
                            modifier = Modifier.testTag("artist_merge_candidate_${candidate.id}")
                                .clickable(enabled = !saving && !loading) { proposal = ArtistMergeProposal(candidate, detach = false) },
                        )
                    }
                    if (!loading && linked.isEmpty() && candidates.isEmpty() && current != null) {
                        item { Text(stringResource(R.string.ft_artist_merge_none)) }
                    }
                }
                proposal?.let { selected ->
                    val prompt = if (selected.detach) R.string.ft_artist_merge_unlink_from else R.string.ft_artist_merge_link_with
                    Text(stringResource(prompt, selected.artist.name, canonicalName), style = MaterialTheme.typography.titleSmall)
                    if (representativeTitles.isNotEmpty()) Text(representativeTitles.joinToString(" · "))
                    Text(stringResource(R.string.ft_artist_merge_shared), style = MaterialTheme.typography.bodySmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = { dismissDialog(onDismiss) }, enabled = !saving) { Text(stringResource(R.string.ft_close)) }
                    val selected = proposal
                    val targetId = selected?.artist?.id
                    if (selected != null && targetId != null && current != null) {
                        Button(
                            enabled = !loading && !saving,
                            modifier = Modifier.testTag("artist_merge_confirm"),
                            onClick = {
                                saving = true
                                error = null
                                scope.launch {
                                    try {
                                        actions.saveArtistLink(targetId, canonicalId.takeUnless { selected.detach }, current.revision)
                                        dismissDialog(onDismiss)
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: Exception) {
                                        if ((failure as? ApiFailure)?.httpStatus == 409) {
                                            error = R.string.ft_artist_merge_conflict
                                            proposal = null
                                            readVersion++
                                        } else {
                                            error = R.string.ft_artist_merge_error
                                        }
                                    } finally {
                                        saving = false
                                    }
                                }
                            },
                        ) {
                            InlineBusyButtonContent(
                                busy = saving,
                                label = stringResource(if (selected.detach) R.string.ft_artist_merge_unlink else R.string.ft_artist_merge_apply),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun artistMergeSource(artist: Artist): String {
    val source = artist.source?.takeIf(String::isNotBlank) ?: sourceFromEntityId(artist.id) ?: return ""
    if (source == "local") return stringResource(R.string.ft_artist_merge_local)
    LocalMusicSourceNames.current[source]?.takeIf(String::isNotBlank)?.let { return it }
    val label = musicSourceName(source)
    return label.takeUnless { it == source.uppercase() } ?: source
}
