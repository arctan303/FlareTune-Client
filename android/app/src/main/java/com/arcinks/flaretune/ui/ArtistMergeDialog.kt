package com.arcinks.flaretune.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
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
import com.arcinks.flaretune.model.ArtistPhotoAttribution
import com.arcinks.flaretune.model.ArtistPhotoCandidate
import com.arcinks.flaretune.model.ArtistPhotoWorkspace
import com.arcinks.flaretune.model.CatalogArtistDetail
import com.arcinks.flaretune.model.isGroupArtistId
import com.arcinks.flaretune.model.isRegisteredArtistId
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class ArtistManageTab { INFO, PHOTO, MEMBERS }

private fun parseAliases(text: String): List<String> = text
    .split(',', '\n', '，')
    .map(String::trim)
    .filter(String::isNotEmpty)
    .distinctBy { it.lowercase() }

/** Responsive dialog: 2-column split on >=600dp, smooth animated 3-tab switcher on phones. */
@OptIn(ExperimentalLayoutApi::class)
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
    var previewCandidate by remember(anchorId) { mutableStateOf<ArtistPhotoCandidate?>(null) }
    var photoSearched by remember(anchorId) { mutableStateOf(false) }
    var photoBusy by remember(anchorId) { mutableStateOf(false) }
    var photoMessage by remember(anchorId) { mutableStateOf<Int?>(null) }
    var photoPickerOpen by remember(anchorId) { mutableStateOf(false) }
    var creditOpen by remember(anchorId) { mutableStateOf(false) }
    var memberQuery by remember(anchorId) { mutableStateOf(artist.name) }
    var memberCandidates by remember(anchorId) { mutableStateOf<List<ArtistGroupCandidate>>(emptyList()) }
    var memberSearched by remember(anchorId) { mutableStateOf(false) }
    var membersLoading by remember(anchorId) { mutableStateOf(false) }
    var pendingMember by remember(anchorId) { mutableStateOf<ArtistGroupCandidate?>(null) }
    var loading by remember(anchorId) { mutableStateOf(true) }
    var saving by remember(anchorId) { mutableStateOf(false) }
    var error by remember(anchorId) { mutableStateOf<Int?>(null) }
    var confirmingDissolve by remember(anchorId) { mutableStateOf(false) }
    var readVersion by remember(anchorId) { mutableIntStateOf(0) }
    var activeTab by remember(anchorId) { mutableStateOf(ArtistManageTab.INFO) }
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
            previewCandidate = null
            photoSearched = false
            photoMessage = null
            creditOpen = false
            pendingMember = null
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.ft_artist_merge_error
        } finally {
            loading = false
        }
    }

    fun searchMembers() {
        if (membersLoading || saving) return
        scope.launch {
            membersLoading = true
            error = null
            try {
                memberCandidates = actions.loadArtistGroupCandidates(memberQuery.trim()).candidates
                memberSearched = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                memberCandidates = emptyList()
                memberSearched = true
                error = R.string.ft_artist_merge_error
            } finally {
                membersLoading = false
            }
        }
    }

    fun runGroupMutation(
        onSuccess: (ArtistGroupMutation) -> Unit,
        block: suspend () -> ArtistGroupMutation,
    ) {
        if (saving) return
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
        if (photoBusy) return
        scope.launch {
            photoBusy = true
            error = null
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiFailure) {
                val targetId = group?.id ?: anchorId
                if (failure.code == "CANDIDATE_EXPIRED") {
                    error = R.string.ft_artist_photo_expired
                    photoCandidates = emptyList()
                    previewCandidate = null
                    photoSearched = false
                    workspace = try {
                        actions.loadArtistPhotoWorkspace(targetId)
                    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { workspace }
                } else if (failure.httpStatus == 409 || failure.code == "ARTIST_PHOTO_CHANGED") {
                    error = R.string.ft_artist_photo_conflict
                    previewCandidate = null
                    workspace = try {
                        actions.loadArtistPhotoWorkspace(targetId)
                    } catch (cancelled: CancellationException) { throw cancelled } catch (_: Exception) { workspace }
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

    val config = LocalConfiguration.current
    val isWide = config.screenWidthDp >= 600
    val currentGroup = group
    val currentGroupId = currentGroup?.id
    val photoTargetId = currentGroupId ?: anchorId
    val photoUrl = workspace?.photo?.url ?: currentGroup?.coverUrl ?: artist.coverUrl
    val photoAttribution = workspace?.photo?.attribution ?: workspace?.photo?.let { photo ->
        photo.credit?.let { credit -> ArtistPhotoAttribution(credit, photo.license.orEmpty(), null, "") }
    }
    val members = currentGroup?.members.orEmpty()
    val visibleCandidates = memberCandidates.filter { candidate ->
        candidate.id != anchorId && candidate.groupId == null && members.none { it.id == candidate.id }
    }
    val maxHeight = (config.screenHeightDp.dp - 48.dp).coerceAtLeast(240.dp)
    val nameInputTag = if (currentGroup != null) "artist_group_name_input" else "artist_display_name_input"
    val saveTag = if (currentGroup != null) "artist_group_save" else "catalog_edit_save"
    val errorTag = if (currentGroup != null) "artist_group_edit_error" else "catalog_edit_error"
    val canSaveName = !saving && !loading && nameDraft.trim().isNotEmpty() &&
        (currentGroup != null && groupsRevision != null || currentGroup == null && isAdmin && catalogDetail != null)

    val identitySection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                shape = RoundedCornerShape(12.dp),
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
                enabled = !saving && !loading && (currentGroup != null || pendingMember != null),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth().testTag("artist_group_aliases_input"),
            )
        }
    }

    val photoSection: @Composable (Boolean) -> Unit = { alwaysShowSearch ->
        val showSearch = alwaysShowSearch || photoPickerOpen
        val activePreview = previewCandidate
        val displayedPhotoUrl = activePreview?.url ?: photoUrl
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .aspectRatio(16f / 9f)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .border(
                        width = if (activePreview != null) 2.dp else 1.dp,
                        color = if (activePreview != null) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
                        },
                        shape = RoundedCornerShape(14.dp),
                    )
                    .testTag("artist_photo_preview"),
                contentAlignment = Alignment.Center,
            ) {
                if (loader != null && !displayedPhotoUrl.isNullOrBlank()) {
                    SessionArtwork(
                        model = displayedPhotoUrl,
                        imageLoader = loader,
                        contentDescription = activePreview?.albumTitle ?: artist.name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    Icon(ClientIcons.Artist, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // Subtle top-left source pill; reflects live preview state or expands attribution on tap.
                if (activePreview != null) {
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(CircleShape)
                            .background(Color(0xCC18181B))
                            .padding(horizontal = 9.dp, vertical = 4.dp)
                            .testTag("artist_photo_preview_badge"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            "${stringResource(R.string.ft_artist_photo_preview_badge)} · ${artistPhotoSourceLabel(activePreview.source)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                } else if (photoAttribution != null) {
                    val pillText = artistPhotoSourceLabel(workspace?.photo?.source)
                    Row(
                        Modifier
                            .align(Alignment.TopStart)
                            .padding(10.dp)
                            .clip(CircleShape)
                            .background(Color(0x940F0F12))
                            .clickable { creditOpen = !creditOpen }
                            .padding(horizontal = 9.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(ClientIcons.Info, null, Modifier.size(12.dp), tint = Color.White)
                        Text(pillText, style = MaterialTheme.typography.labelSmall, color = Color.White)
                    }
                }

                // Frosted icon action capsule in bottom-right corner.
                Row(
                    Modifier
                        .align(Alignment.BottomEnd)
                        .padding(10.dp)
                        .clip(CircleShape)
                        .background(Color(0x940F0F12))
                        .padding(horizontal = 4.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    val autoEnabled = !saving && !photoBusy && workspace?.managed == true
                    Box(
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .clickable(enabled = autoEnabled) {
                                runPhotoMutation {
                                    val revision = workspace?.revision ?: 0L
                                    val result = actions.automaticArtistPhoto(photoTargetId, revision)
                                    workspace = ArtistPhotoWorkspace(result.revision, result.managed, result.photo, result.mode)
                                    previewCandidate = null
                                    creditOpen = false
                                    photoMessage = when (result.outcome) {
                                        "updated" -> R.string.ft_artist_photo_auto_updated
                                        "unchanged" -> R.string.ft_artist_photo_auto_unchanged
                                        else -> R.string.ft_artist_photo_auto_no_match
                                    }
                                }
                            }
                            .testTag("artist_photo_auto"),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (photoBusy) {
                            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.8.dp, color = Color.White)
                        } else {
                            Icon(
                                ClientIcons.Sparkles,
                                contentDescription = stringResource(R.string.ft_artist_photo_auto),
                                tint = Color.White.copy(alpha = if (autoEnabled) 1f else 0.4f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                    if (!alwaysShowSearch) {
                        val pickEnabled = !saving && !photoBusy && workspace?.managed == true
                        Box(
                            Modifier
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(if (photoPickerOpen) Color.White else Color.Transparent)
                                .clickable(enabled = pickEnabled) {
                                    val nextOpen = !photoPickerOpen
                                    photoPickerOpen = nextOpen
                                    if (!nextOpen) previewCandidate = null
                                }
                                .testTag("artist_photo_picker_toggle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                ClientIcons.Image,
                                contentDescription = stringResource(R.string.ft_artist_photo_pick_toggle),
                                tint = (if (photoPickerOpen) Color(0xFF18181B) else Color.White)
                                    .copy(alpha = if (pickEnabled) 1f else 0.4f),
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    }
                }
            }

            // Explicit preview-before-save action bar matching Web: Cancel restores original, Apply commits.
            AnimatedVisibility(visible = activePreview != null) {
                activePreview?.let { candidate ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp)
                            .testTag("artist_photo_preview_actions"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            artistPhotoSourceLabel(candidate.source),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = { previewCandidate = null },
                            enabled = !saving && !photoBusy,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_preview_cancel"),
                        ) {
                            Text(stringResource(R.string.ft_cancel))
                        }
                        Button(
                            onClick = {
                                val revision = workspace?.revision ?: 0L
                                runPhotoMutation {
                                    val selected = actions.selectArtistPhoto(photoTargetId, candidate, revision)
                                    workspace = selected
                                    previewCandidate = null
                                    creditOpen = false
                                    photoMessage = null
                                }
                            },
                            enabled = !saving && !photoBusy && workspace?.managed == true,
                            modifier = Modifier.heightIn(min = FlareTokens.TouchTargetMin).testTag("artist_photo_preview_apply"),
                        ) {
                            InlineBusyButtonContent(
                                busy = photoBusy,
                                label = stringResource(R.string.ft_artist_photo_apply),
                            )
                        }
                    }
                }
            }

            AnimatedVisibility(visible = activePreview == null && creditOpen && photoAttribution != null) {
                photoAttribution?.let { attribution ->
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        ArtistPhotoCredit(attribution, Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    }
                }
            }

            if (workspace != null && workspace?.managed == false) {
                Text(
                    stringResource(R.string.ft_artist_photo_unmanaged),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("artist_photo_unmanaged"),
                )
            }
            photoMessage?.let { message ->
                Text(
                    stringResource(message),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("artist_photo_message"),
                )
            }

            AnimatedVisibility(visible = showSearch && workspace?.managed == true) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val triggerPhotoSearch = {
                        runPhotoMutation {
                            photoCandidates = actions.loadArtistPhotoCandidates(photoTargetId, photoQuery.trim().takeIf(String::isNotEmpty))
                            previewCandidate = null
                            photoSearched = true
                        }
                    }
                    OutlinedTextField(
                        value = photoQuery,
                        onValueChange = { if (it.length <= 200) photoQuery = it },
                        placeholder = { Text(artist.name.ifBlank { stringResource(R.string.ft_artist_photo_search) }) },
                        singleLine = true,
                        enabled = !photoBusy && workspace?.managed == true,
                        shape = RoundedCornerShape(12.dp),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { triggerPhotoSearch() }),
                        trailingIcon = {
                            IconButton(
                                onClick = triggerPhotoSearch,
                                enabled = !saving && !photoBusy && workspace?.managed == true,
                                modifier = Modifier.testTag("artist_photo_search_submit"),
                            ) {
                                Icon(ClientIcons.Search, stringResource(R.string.ft_search_action), Modifier.size(18.dp))
                            }
                        },
                        modifier = Modifier.fillMaxWidth().testTag("artist_photo_search"),
                    )
                    if (photoCandidates.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            photoCandidates.take(16).chunked(3).forEachIndexed { rowIdx, rowItems ->
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    rowItems.forEachIndexed { colIdx, candidate ->
                                        val index = rowIdx * 3 + colIdx
                                        val isSelected = activePreview?.id == candidate.id
                                        Box(
                                            Modifier
                                                .weight(1f)
                                                .aspectRatio(16f / 9f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(MaterialTheme.colorScheme.surfaceVariant)
                                                .then(
                                                    if (isSelected) {
                                                        Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                                    } else {
                                                        Modifier
                                                    },
                                                )
                                                .clickable(enabled = !saving && !photoBusy && workspace?.managed == true) {
                                                    previewCandidate = candidate
                                                    creditOpen = false
                                                    photoMessage = null
                                                }
                                                .testTag("artist_photo_candidate_$index"),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            if (loader != null && candidate.url.isNotBlank()) {
                                                SessionArtwork(
                                                    model = candidate.url,
                                                    imageLoader = loader,
                                                    contentDescription = candidate.albumTitle ?: artist.name,
                                                    contentScale = ContentScale.Crop,
                                                    modifier = Modifier.fillMaxSize(),
                                                )
                                            } else {
                                                Icon(ClientIcons.Artist, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                            if (isSelected) {
                                                Box(
                                                    Modifier
                                                        .align(Alignment.TopEnd)
                                                        .padding(4.dp)
                                                        .size(18.dp)
                                                        .clip(CircleShape)
                                                        .background(MaterialTheme.colorScheme.primary),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Icon(
                                                        ClientIcons.Check,
                                                        contentDescription = null,
                                                        tint = MaterialTheme.colorScheme.onPrimary,
                                                        modifier = Modifier.size(12.dp),
                                                    )
                                                }
                                            }
                                            Box(
                                                Modifier
                                                    .align(Alignment.BottomStart)
                                                    .padding(4.dp)
                                                    .clip(CircleShape)
                                                    .background(Color(0x99000000))
                                                    .padding(horizontal = 5.dp, vertical = 1.dp),
                                            ) {
                                                Text(
                                                    artistPhotoSourceLabel(candidate.source),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = Color.White,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                    }
                                    repeat(3 - rowItems.size) { Spacer(Modifier.weight(1f)) }
                                }
                            }
                        }
                    } else if (photoSearched && !photoBusy) {
                        Text(
                            stringResource(R.string.ft_artist_photo_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    val membersSection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                if (members.isNotEmpty()) "${stringResource(R.string.ft_artist_group_members)} (${members.size})"
                else stringResource(R.string.ft_artist_group_members),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (members.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        members.forEachIndexed { idx, member ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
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
                    }
                }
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
                placeholder = { Text(stringResource(R.string.ft_artist_merge_search)) },
                shape = RoundedCornerShape(12.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { searchMembers() }),
                trailingIcon = {
                    IconButton(
                        onClick = ::searchMembers,
                        enabled = !saving && !membersLoading,
                        modifier = Modifier.testTag("artist_merge_search_submit"),
                    ) {
                        if (membersLoading) {
                            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(ClientIcons.Search, stringResource(R.string.ft_search_action), Modifier.size(18.dp))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("artist_merge_search"),
            )
            if (visibleCandidates.isNotEmpty()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column {
                        visibleCandidates.take(12).forEachIndexed { idx, candidate ->
                            if (idx > 0) HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(enabled = !saving && !loading) {
                                        pendingMember = candidate
                                        error = null
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp)
                                    .testTag("artist_merge_candidate_${candidate.id}"),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Box(
                                    Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(ClientIcons.Artist, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                Column(Modifier.weight(1f)) {
                                    Text(candidate.name.ifBlank { candidate.id }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    ArtistManagerSourceLine(candidate.source, candidate.id)
                                }
                                Box(
                                    Modifier
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surface)
                                        .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), CircleShape),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(ClientIcons.Plus, null, Modifier.size(14.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            } else if (memberSearched && !membersLoading) {
                Text(
                    stringResource(R.string.ft_artist_merge_none),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            pendingMember?.let { selected ->
                val targetName = currentGroup?.name ?: artist.name
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(
                                if (currentGroup == null) R.string.ft_artist_merge_link_with else R.string.ft_artist_group_add_member_confirm,
                                selected.name.ifBlank { selected.id }, targetName,
                            ),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Text(
                            stringResource(R.string.ft_artist_merge_shared),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    FlareDialog(
        onDismissRequest = { if (!saving && !photoBusy) onDismiss() },
        dismissOnBackPress = !saving && !photoBusy,
        dismissOnClickOutside = !saving && !photoBusy,
        maxWidth = if (isWide) 800.dp else 560.dp,
    ) { dismissDialog ->
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("artist_manager_dialog"),
        ) {
            Column(Modifier.fillMaxWidth()) {
                // Header
                Row(
                    Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(
                        Modifier.size(32.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loader != null && !photoUrl.isNullOrBlank()) {
                            SessionArtwork(
                                model = photoUrl,
                                imageLoader = loader,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            Icon(ClientIcons.Artist, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            stringResource(R.string.ft_artist_merge),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            if (members.isNotEmpty()) "${currentGroup?.name ?: artist.name} · ${members.size}"
                            else artist.name,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = { dismissDialog(onDismiss) },
                        enabled = !saving && !photoBusy,
                    ) {
                        Icon(ClientIcons.Close, stringResource(R.string.ft_close), Modifier.size(18.dp))
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))

                if (loading && currentGroup == null && workspace == null) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.5.dp)
                    }
                } else if (isWide) {
                    // Wide (tablet/landscape): 2-column split workbench.
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .padding(horizontal = 20.dp, vertical = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top,
                    ) {
                        Column(
                            Modifier.weight(0.96f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            photoSection(false)
                            identitySection()
                        }
                        VerticalDivider(
                            modifier = Modifier.heightIn(min = 260.dp, max = (maxHeight - 160.dp).coerceAtLeast(260.dp)),
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f),
                        )
                        Column(
                            Modifier.weight(1.04f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            membersSection()
                        }
                    }
                } else {
                    // Phone (<600dp): smooth sliding indicator + directional AnimatedContent tabs.
                    ArtistManageTabBar(
                        activeTab = activeTab,
                        memberCount = members.size,
                        onSelect = { activeTab = it },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    )
                    AnimatedContent(
                        targetState = activeTab,
                        transitionSpec = {
                            val forward = targetState.ordinal >= initialState.ordinal
                            val inAnim = slideInHorizontally(animationSpec = tween(220)) { if (forward) it / 4 else -it / 4 } +
                                fadeIn(animationSpec = tween(200))
                            val outAnim = slideOutHorizontally(animationSpec = tween(180)) { if (forward) -it / 4 else it / 4 } +
                                fadeOut(animationSpec = tween(140))
                            inAnim togetherWith outAnim
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f, fill = false)
                            .animateContentSize(animationSpec = tween(200)),
                        label = "artist_manage_tab_content",
                    ) { tab ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            when (tab) {
                                ArtistManageTab.INFO -> identitySection()
                                ArtistManageTab.PHOTO -> photoSection(true)
                                ArtistManageTab.MEMBERS -> membersSection()
                            }
                        }
                    }
                }

                error?.let { message ->
                    Text(
                        stringResource(message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp).testTag(errorTag),
                    )
                }
                if (confirmingDissolve) {
                    Text(
                        stringResource(R.string.ft_artist_group_dissolve_confirm),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp),
                    )
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f))
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (currentGroup != null) {
                        if (confirmingDissolve) {
                            TextButton(
                                onClick = { confirmingDissolve = false },
                                enabled = !saving && !loading,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_dissolve_cancel"),
                            ) { Text(stringResource(R.string.ft_cancel)) }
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
                            ) { Text(stringResource(R.string.ft_artist_group_dissolve), color = MaterialTheme.colorScheme.error) }
                        }
                    }
                    TextButton(
                        onClick = { dismissDialog(onDismiss) },
                        enabled = !saving && !photoBusy,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.ft_close)) }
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
                        val createMembers = listOf(anchorId, selected.id).distinct()
                        Button(
                            enabled = !loading && !saving && (currentGroup != null || createMembers.size >= 2),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("artist_merge_confirm"),
                            onClick = {
                                val revision = groupsRevision ?: return@Button
                                val active = currentGroup
                                if (active == null && createMembers.size < 2) return@Button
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
                                        previewCandidate = null
                                        photoSearched = false
                                        memberQuery = artist.name
                                        onSaved()
                                        readVersion++
                                    } else {
                                        group = mutation.group ?: active
                                    }
                                }) {
                                    if (active == null) {
                                        actions.createArtistGroup(
                                            revision,
                                            createMembers,
                                            name = nameDraft.trim().takeIf(String::isNotEmpty),
                                            aliases = parseAliases(aliasesDraft),
                                        )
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
private fun ArtistManageTabBar(
    activeTab: ArtistManageTab,
    memberCount: Int,
    onSelect: (ArtistManageTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tabs = listOf(
        ArtistManageTab.INFO to Pair(stringResource(R.string.ft_artist_manage_tab_info), "artist_manage_tab_info"),
        ArtistManageTab.PHOTO to Pair(stringResource(R.string.ft_artist_photo_section), "artist_manage_tab_photo"),
        ArtistManageTab.MEMBERS to Pair(
            if (memberCount > 0) "${stringResource(R.string.ft_artist_group_members)} ($memberCount)"
            else stringResource(R.string.ft_artist_group_members),
            "artist_manage_tab_members",
        ),
    )
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f))
            .padding(3.dp),
    ) {
        val tabWidth = maxWidth / tabs.size
        val indicatorOffset by animateDpAsState(
            targetValue = tabWidth * activeTab.ordinal,
            animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow),
            label = "artist_manage_tab_indicator",
        )
        Box(
            Modifier
                .offset(x = indicatorOffset)
                .width(tabWidth)
                .fillMaxHeight()
                .clip(RoundedCornerShape(9.dp))
                .background(MaterialTheme.colorScheme.surface),
        )
        Row(Modifier.fillMaxSize()) {
            tabs.forEach { (tab, labelAndTag) ->
                val selected = tab == activeTab
                Box(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(9.dp))
                        .clickable { onSelect(tab) }
                        .testTag(labelAndTag.second),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        labelAndTag.first,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun MemberRow(member: ArtistGroupMember, enabled: Boolean, onRemove: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
            .testTag("artist_merge_linked_${member.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(30.dp).clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                member.name.take(1).ifBlank { "?" },
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(Modifier.weight(1f)) {
            Text(member.name.ifBlank { member.id }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            ArtistManagerSourceLine(member.source, member.id)
        }
        IconButton(
            onClick = onRemove,
            enabled = enabled,
            modifier = Modifier.size(48.dp).testTag("artist_group_member_remove_${member.id}"),
        ) {
            Box(
                Modifier
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.onSurface.copy(alpha = 0.1f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    ClientIcons.Minus,
                    contentDescription = stringResource(R.string.ft_artist_group_remove_member),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(14.dp),
                )
            }
        }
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
    "commons" -> "Wikimedia"
    "kugou" -> musicSourceName("kugou")
    else -> LocalMusicSourceNames.current[clean]?.takeIf(String::isNotBlank) ?: musicSourceName(clean)
}
