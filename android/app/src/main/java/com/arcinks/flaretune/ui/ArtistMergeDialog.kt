package com.arcinks.flaretune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.ArtistGroupCandidate
import com.arcinks.flaretune.model.ArtistGroupMember
import com.arcinks.flaretune.model.ArtistGroupMutation
import com.arcinks.flaretune.model.ArtistPhotoCandidate
import com.arcinks.flaretune.model.ArtistPhotoWorkspace
import com.arcinks.flaretune.model.CatalogArtistDetail
import com.arcinks.flaretune.model.isGroupArtistId
import com.arcinks.flaretune.model.isRegisteredArtistId
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun parseAliases(text: String): List<String> = text
    .split(',', '\n', '，')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinctBy { it.lowercase() }

/** One dialog for artist/group name, aliases, fixed photo and group members. */
@Composable
internal fun ArtistManagerDialog(
    artist: Artist,
    groupHint: ArtistGroup?,
    isAdmin: Boolean,
    actions: ClientActions,
    loader: ImageLoader? = null,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val anchorId = artist.id?.takeIf { isGroupArtistId(it) || it.isRegisteredArtistId() } ?: return
    val initialGroupId = groupHint?.id?.takeIf(::isGroupArtistId)
        ?: artist.canonicalArtistId?.takeIf(::isGroupArtistId)
        ?: anchorId.takeIf(::isGroupArtistId)
    var group by remember(anchorId) { mutableStateOf(groupHint?.takeIf { it.id == initialGroupId }) }
    var groupsRevision by remember(anchorId) { mutableStateOf<Long?>(null) }
    var nameDraft by remember(anchorId) { mutableStateOf(artist.name) }
    var aliasesDraft by remember(anchorId) { mutableStateOf("") }
    var catalogDetail by remember(anchorId) { mutableStateOf<CatalogArtistDetail?>(null) }
    var workspace by remember(anchorId) { mutableStateOf<ArtistPhotoWorkspace?>(null) }
    var photoQuery by remember(anchorId) { mutableStateOf("") }
    var photoCandidates by remember(anchorId) { mutableStateOf<List<ArtistPhotoCandidate>>(emptyList()) }
    var photoSearched by remember(anchorId) { mutableStateOf(false) }
    var photoBusy by remember(anchorId) { mutableStateOf(false) }
    var photoMessage by remember(anchorId) { mutableStateOf<Int?>(null) }
    var memberQuery by remember(anchorId) { mutableStateOf(artist.name) }
    var memberCandidates by remember(anchorId) { mutableStateOf<List<ArtistGroupCandidate>>(emptyList()) }
    var membersLoading by remember(anchorId) { mutableStateOf(false) }
    var pendingMember by remember(anchorId) { mutableStateOf<ArtistGroupCandidate?>(null) }
    var loading by remember(anchorId) { mutableStateOf(true) }
    var saving by remember(anchorId) { mutableStateOf(false) }
    var error by remember(anchorId) { mutableStateOf<Int?>(null) }
    var confirmingDissolve by remember(anchorId) { mutableStateOf(false) }
    var readVersion by remember(anchorId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(anchorId, readVersion) {
        loading = true
        try {
            val listed = actions.loadArtistGroups()
            groupsRevision = listed.revision
            val loaded = listed.groups.firstOrNull { it.id == initialGroupId }
                ?: listed.groups.firstOrNull { candidate -> candidate.members.any { it.id == anchorId } }
            group = loaded
            if (loaded != null) {
                nameDraft = loaded.name
                aliasesDraft = loaded.aliases.joinToString(", ")
                catalogDetail = null
            } else {
                catalogDetail = if (isAdmin) {
                    try { actions.loadCatalogArtist(anchorId) } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { null }
                } else null
                val current = catalogDetail
                nameDraft = current?.displayName?.ifBlank { current.originalName } ?: artist.name
                aliasesDraft = ""
            }
            val photoTarget = loaded?.id ?: anchorId
            workspace = try {
                actions.loadArtistPhotoWorkspace(photoTarget)
            } catch (cancelled: CancellationException) { throw cancelled } catch (failure: ApiFailure) {
                if (failure.httpStatus == 404) null else throw failure
            }
            photoCandidates = emptyList()
            photoSearched = false
            photoMessage = null
            pendingMember = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.ft_artist_merge_error
        } finally {
            loading = false
        }
    }

    LaunchedEffect(anchorId, memberQuery, readVersion) {
        if (memberQuery != artist.name) delay(150)
        membersLoading = true
        try {
            memberCandidates = actions.loadArtistGroupCandidates(memberQuery).candidates
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            memberCandidates = emptyList()
        } finally {
            membersLoading = false
        }
    }

    fun runGroupMutation(
        onSuccess: (ArtistGroupMutation) -> Unit,
        block: suspend () -> ArtistGroupMutation,
    ) {
        scope.launch {
            saving = true
            error = null
            try {
                val mutation = block()
                groupsRevision = mutation.revision
                onSuccess(mutation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiFailure) {
                if (failure.httpStatus == 409 || failure.code in setOf("REVISION_CONFLICT", "ARTIST_ALREADY_LINKED")) {
                    error = R.string.ft_artist_merge_conflict
                    pendingMember = null
                    readVersion++
                } else {
                    error = R.string.ft_artist_merge_error
                }
            } catch (_: Exception) {
                error = R.string.ft_artist_merge_error
            } finally {
                saving = false
            }
        }
    }

    fun runPhotoMutation(block: suspend () -> Unit) {
        scope.launch {
            photoBusy = true
            error = null
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiFailure) {
                if (failure.httpStatus == 409 || failure.code == "ARTIST_PHOTO_CHANGED") {
                    error = R.string.ft_artist_photo_conflict
                    readVersion++
                } else {
                    error = R.string.ft_artist_photo_error
                }
            } catch (_: Exception) {
                error = R.string.ft_artist_photo_error
            } finally {
                photoBusy = false
            }
        }
    }

    val currentGroup = group
    val currentGroupId = currentGroup?.id
    val photoTargetId = currentGroupId ?: anchorId
    val photoUrl = workspace?.photo?.url ?: currentGroup?.coverUrl ?: artist.coverUrl
    val photoAttribution = workspace?.photo?.attribution ?: workspace?.photo?.let { photo ->
        photo.credit?.let { credit -> com.arcinks.flaretune.model.ArtistPhotoAttribution(credit, photo.license.orEmpty(), photo.licenseUrl, photo.pageUrl.orEmpty()) }
    }
    val members = currentGroup?.members.orEmpty()
    val visibleCandidates = memberCandidates.filter { candidate ->
        candidate.id != anchorId && candidate.groupId == null && members.none { it.id == candidate.id }
    }
    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - 48.dp).coerceAtLeast(200.dp)
    val nameInputTag = if (currentGroup != null) "artist_group_name_input" else "artist_display_name_input"
    val saveTag = if (currentGroup != null) "artist_group_save" else "catalog_edit_save"
    val errorTag = if (currentGroup != null) "artist_group_edit_error" else "catalog_edit_error"
    val canSaveName = !saving && !loading && nameDraft.trim().isNotEmpty() &&
        (currentGroup != null && groupsRevision != null || currentGroup == null && isAdmin && catalogDetail != null)

    FlareDialog(
        onDismissRequest = { if (!saving && !photoBusy) onDismiss() },
        dismissOnBackPress = !saving && !photoBusy,
        dismissOnClickOutside = !saving && !photoBusy,
    ) { dismissDialog ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("artist_manager_dialog"),
        ) {
            Column(
                Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            ) {
                Text(stringResource(R.string.ft_artist_merge), style = MaterialTheme.typography.headlineSmall)
                if (loading && currentGroup == null && workspace == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                }
                OutlinedTextField(
                    value = nameDraft,
                    onValueChange = {
                        if (it.length <= 256) {
                            nameDraft = it
                            error = null
                        }
                    },
                    label = { Text(stringResource(R.string.ft_catalog_display_name_label)) },
                    singleLine = true,
                    enabled = !saving && !loading && (currentGroup != null || isAdmin && catalogDetail != null),
                    modifier = Modifier.fillMaxWidth().testTag(nameInputTag),
                )
                catalogDetail?.let { current ->
                    Text(
                        stringResource(R.string.ft_catalog_original_name, current.originalName),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedTextField(
                    value = aliasesDraft,
                    onValueChange = {
                        if (it.length <= 2048) {
                            aliasesDraft = it
                            error = null
                        }
                    },
                    label = { Text(stringResource(R.string.ft_artist_group_aliases_label)) },
                    enabled = !saving && !loading && currentGroup != null,
                    modifier = Modifier.fillMaxWidth().testTag("artist_group_aliases_input"),
                )

                // Fixed photo: preview, server-side automatic match and candidate selection (no upload).
                Text(stringResource(R.string.ft_artist_photo_section), style = MaterialTheme.typography.titleSmall)
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Box(
                        Modifier.size(64.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
                            .testTag("artist_photo_preview"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loader != null && !photoUrl.isNullOrBlank()) {
                            SessionArtwork(
                                model = photoUrl,
                                imageLoader = loader,
                                contentDescription = artist.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(ClientIcons.Artist, null, Modifier.size(28.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        photoAttribution?.let { attribution ->
                            attribution.credit?.takeIf(String::isNotBlank)?.let { credit ->
                                Text(stringResource(R.string.ft_artist_photo_credit, credit),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            attribution.license.takeIf(String::isNotBlank)?.let { license ->
                                Text(stringResource(R.string.ft_artist_photo_license, license),
                                    style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text(
                            when (workspace?.mode) {
                                "automatic" -> stringResource(R.string.ft_artist_photo_auto)
                                "manual" -> stringResource(R.string.ft_artist_photo_section)
                                else -> ""
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = {
                                runPhotoMutation {
                                    val revision = workspace?.revision ?: 0L
                                    val result = actions.automaticArtistPhoto(photoTargetId, revision)
                                    workspace = ArtistPhotoWorkspace(result.revision, result.managed, result.photo, result.mode)
                                    photoMessage = when (result.outcome) {
                                        "updated" -> R.string.ft_artist_photo_auto_updated
                                        "unchanged" -> R.string.ft_artist_photo_auto_unchanged
                                        else -> R.string.ft_artist_photo_auto_no_match
                                    }
                                }
                            },
                            enabled = !saving && !photoBusy && workspace != null,
                            modifier = Modifier.heightIn(min = 40.dp).testTag("artist_photo_auto"),
                        ) { Text(stringResource(R.string.ft_artist_photo_auto)) }
                    }
                }
                photoMessage?.let { message ->
                    Text(stringResource(message), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("artist_photo_message"))
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = photoQuery,
                        onValueChange = { if (it.length <= 200) photoQuery = it },
                        label = { Text(stringResource(R.string.ft_artist_photo_search)) },
                        singleLine = true,
                        enabled = !photoBusy,
                        modifier = Modifier.weight(1f).testTag("artist_photo_search"),
                    )
                    TextButton(
                        onClick = {
                            runPhotoMutation {
                                photoCandidates = actions.loadArtistPhotoCandidates(photoTargetId, photoQuery.trim().takeIf(String::isNotEmpty))
                                photoSearched = true
                            }
                        },
                        enabled = !saving && !photoBusy && workspace != null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("artist_photo_search_submit"),
                    ) { Text(stringResource(R.string.ft_search_action)) }
                }
                if (photoCandidates.isNotEmpty()) {
                    Text(stringResource(R.string.ft_artist_photo_candidates), style = MaterialTheme.typography.labelLarge)
                    photoCandidates.take(16).forEachIndexed { index, candidate ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = !saving && !photoBusy && workspace != null) {
                                val revision = workspace?.revision ?: 0L
                                runPhotoMutation {
                                    val selected = actions.selectArtistPhoto(photoTargetId, candidate.id, revision)
                                    workspace = selected
                                    photoMessage = null
                                }
                            }.padding(vertical = 6.dp).testTag("artist_photo_candidate_$index"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Column(Modifier.weight(1f)) {
                                val source = candidate.source?.takeIf(String::isNotBlank)
                                Text(
                                    listOfNotNull(artistPhotoSourceLabel(source), candidate.albumTitle?.takeIf(String::isNotBlank)).joinToString(" · ").ifBlank { artist.name },
                                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                                )
                                val dimensions = listOfNotNull(candidate.width, candidate.height).takeIf { it.size == 2 }
                                if (dimensions != null) {
                                    Text("${dimensions[0]} × ${dimensions[1]}", style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                } else if (photoSearched && !photoBusy) {
                    Text(stringResource(R.string.ft_artist_photo_empty), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Members: existing members, candidate search, add/merge and removal.
                Text(stringResource(R.string.ft_artist_group_members), style = MaterialTheme.typography.titleSmall)
                members.forEach { member ->
                    MemberRow(
                        member = member,
                        enabled = !saving && !loading && currentGroup != null,
                        onRemove = {
                            val active = currentGroup ?: return@MemberRow
                            val revision = groupsRevision ?: return@MemberRow
                            runGroupMutation(onSuccess = { mutation ->
                                if (mutation.dissolved || member.id == anchorId) {
                                    group = null
                                    nameDraft = artist.name
                                    aliasesDraft = ""
                                    workspace = null
                                    onSaved()
                                    readVersion++
                                } else {
                                    group = mutation.group ?: active
                                }
                            }) {
                                actions.removeArtistGroupMember(active.id, revision, member.id)
                            }
                        },
                    )
                }
                OutlinedTextField(
                    value = memberQuery,
                    onValueChange = {
                        memberQuery = it.take(256)
                        pendingMember = null
                        error = null
                    },
                    singleLine = true,
                    enabled = !saving,
                    label = { Text(stringResource(R.string.ft_artist_merge_search)) },
                    trailingIcon = if (membersLoading) {
                        { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                    } else null,
                    modifier = Modifier.fillMaxWidth().testTag("artist_merge_search"),
                )
                if (visibleCandidates.isNotEmpty()) {
                    Text(stringResource(R.string.ft_artist_group_members), style = MaterialTheme.typography.labelLarge)
                }
                visibleCandidates.take(12).forEach { candidate ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !saving && !loading) {
                            pendingMember = candidate
                            error = null
                        }.padding(vertical = 6.dp).testTag("artist_merge_candidate_${candidate.id}"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(candidate.name.ifBlank { candidate.id })
                            ArtistManagerSourceLine(candidate.source, candidate.id)
                        }
                    }
                }
                if (!membersLoading && visibleCandidates.isEmpty()) {
                    Text(stringResource(R.string.ft_artist_merge_none), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                pendingMember?.let { selected ->
                    val targetName = currentGroup?.name ?: artist.name
                    Text(
                        stringResource(
                            if (currentGroup == null) R.string.ft_artist_merge_link_with else R.string.ft_artist_group_add_member_confirm,
                            selected.name.ifBlank { selected.id }, targetName,
                        ),
                        style = MaterialTheme.typography.titleSmall,
                    )
                    Text(stringResource(R.string.ft_artist_merge_shared), style = MaterialTheme.typography.bodySmall)
                }
                error?.let { message ->
                    Text(
                        stringResource(message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag(errorTag),
                    )
                }
                if (confirmingDissolve) {
                    Text(
                        stringResource(R.string.ft_artist_group_dissolve_confirm),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { dismissDialog(onDismiss) },
                        enabled = !saving && !photoBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.ft_close)) }
                    if (currentGroup != null) {
                        if (confirmingDissolve) {
                            Button(
                                onClick = {
                                    val active = currentGroup
                                    val revision = groupsRevision ?: return@Button
                                    runGroupMutation(onSuccess = {
                                        group = null
                                        onSaved()
                                        dismissDialog(onDismiss)
                                    }) {
                                        actions.dissolveArtistGroup(active.id, revision)
                                        ArtistGroupMutation(revision + 1L, null, dissolved = true)
                                    }
                                },
                                enabled = !saving && !loading,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_dissolve_confirm"),
                            ) { Text(stringResource(R.string.ft_artist_group_dissolve)) }
                        } else {
                            TextButton(
                                onClick = { confirmingDissolve = true },
                                enabled = !saving && !loading,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_dissolve"),
                            ) { Text(stringResource(R.string.ft_artist_group_dissolve)) }
                        }
                    }
                    Button(
                        onClick = {
                            val active = currentGroup
                            if (active != null) {
                                val revision = groupsRevision ?: return@Button
                                runGroupMutation(onSuccess = { mutation ->
                                    val updated = mutation.group
                                    if (updated != null) {
                                        group = updated
                                        nameDraft = updated.name
                                        aliasesDraft = updated.aliases.joinToString(", ")
                                    }
                                    onSaved()
                                }) {
                                    actions.updateArtistGroup(
                                        active.id, revision, nameDraft.trim(), parseAliases(aliasesDraft),
                                    )
                                }
                            } else {
                                val current = catalogDetail ?: return@Button
                                scope.launch {
                                    saving = true
                                    error = null
                                    try {
                                        val updated = actions.saveCatalogArtistDisplayName(current.id, nameDraft.trim(), current.updatedAt)
                                        catalogDetail = updated
                                        onSaved()
                                    } catch (cancelled: CancellationException) {
                                        throw cancelled
                                    } catch (failure: ApiFailure) {
                                        if (failure.httpStatus == 409) {
                                            error = R.string.ft_catalog_edit_conflict
                                            readVersion++
                                        } else {
                                            error = R.string.ft_catalog_edit_error
                                        }
                                    } catch (_: Exception) {
                                        error = R.string.ft_catalog_edit_error
                                    } finally {
                                        saving = false
                                    }
                                }
                            }
                        },
                        enabled = canSaveName,
                        modifier = Modifier.heightIn(min = 48.dp).testTag(saveTag),
                    ) { Text(stringResource(R.string.ft_library_save)) }
                    val selected = pendingMember
                    if (selected != null && groupsRevision != null) {
                        Button(
                            enabled = !loading && !saving,
                            modifier = Modifier.heightIn(min = 48.dp).testTag("artist_merge_confirm"),
                            onClick = {
                                val revision = groupsRevision ?: return@Button
                                val active = currentGroup
                                runGroupMutation(onSuccess = { mutation ->
                                    pendingMember = null
                                    if (active == null) {
                                        val created = mutation.group
                                        group = created
                                        if (created != null) {
                                            nameDraft = created.name
                                            aliasesDraft = created.aliases.joinToString(", ")
                                        }
                                        workspace = null
                                        photoCandidates = emptyList()
                                        photoSearched = false
                                        memberQuery = artist.name
                                        onSaved()
                                        readVersion++
                                    } else {
                                        group = mutation.group ?: active
                                    }
                                }) {
                                    if (active == null) {
                                        actions.createArtistGroup(revision, listOf(anchorId, selected.id))
                                    } else {
                                        actions.addArtistGroupMember(active.id, revision, selected.id)
                                    }
                                }
                            },
                        ) {
                            InlineBusyButtonContent(
                                busy = saving,
                                label = stringResource(if (currentGroup == null) R.string.ft_artist_merge_apply else R.string.ft_artist_group_add_member),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MemberRow(member: ArtistGroupMember, enabled: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().testTag("artist_merge_linked_${member.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(member.name.ifBlank { member.id }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ArtistManagerSourceLine(member.source, member.id)
        }
        TextButton(
            onClick = onRemove,
            enabled = enabled,
            modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_member_remove_${member.id}"),
        ) { Text(stringResource(R.string.ft_artist_group_remove_member)) }
    }
}

@Composable
private fun ArtistManagerSourceLine(source: String?, id: String?) {
    val text = artistManagerSourceText(source, id)
    if (text.isNotEmpty()) {
        Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun artistManagerSourceText(source: String?, id: String?): String {
    val clean = source?.trim().orEmpty().ifBlank { sourceFromEntityId(id).orEmpty() }
    if (clean.isEmpty()) return ""
    if (clean == "local") return stringResource(R.string.ft_artist_merge_local)
    LocalMusicSourceNames.current[clean]?.takeIf(String::isNotBlank)?.let { return it }
    return musicSourceName(clean)
}

@Composable
private fun artistPhotoSourceLabel(source: String?): String = when (val clean = source?.trim()) {
    null, "" -> stringResource(R.string.ft_artist_photo_section)
    "local_album" -> stringResource(R.string.ft_artist_merge_local)
    "commons" -> "Wikimedia Commons"
    "kugou" -> musicSourceName("kugou")
    else -> LocalMusicSourceNames.current[clean]?.takeIf(String::isNotBlank) ?: musicSourceName(clean)
}
