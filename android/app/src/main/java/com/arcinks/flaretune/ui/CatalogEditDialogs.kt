package com.arcinks.flaretune.ui

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.ArtistGroup
import com.arcinks.flaretune.model.CatalogArtistDetail
import com.arcinks.flaretune.model.CatalogEntityCandidate
import com.arcinks.flaretune.model.CatalogTrackDetail
import com.arcinks.flaretune.model.CatalogTrackPatch
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.isGroupArtistId
import com.arcinks.flaretune.ui.theme.FlareTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun EditArtistDisplayNameDialog(
    artist: Artist,
    actions: ClientActions,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val targetId = artist.canonicalArtistId ?: artist.id ?: return
    var detail by remember(targetId) { mutableStateOf<CatalogArtistDetail?>(null) }
    var draft by remember(targetId) { mutableStateOf(artist.name) }
    var loading by remember(targetId) { mutableStateOf(true) }
    var saving by remember(targetId) { mutableStateOf(false) }
    var error by remember(targetId) { mutableStateOf<Int?>(null) }
    var readVersion by remember(targetId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(targetId, readVersion) {
        loading = true
        try {
            val loaded = actions.loadCatalogArtist(targetId)
            detail = loaded
            draft = loaded.displayName.ifBlank { loaded.originalName }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            detail = null
            error = R.string.ft_catalog_edit_error
        } finally {
            loading = false
        }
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
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("edit_artist_name_dialog"),
        ) {
            Column(
                Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            ) {
                Text(stringResource(R.string.ft_catalog_edit_artist_name), style = MaterialTheme.typography.headlineSmall)
                if (loading && detail == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                } else {
                    detail?.let { current ->
                        Text(
                            stringResource(R.string.ft_catalog_original_name, current.originalName),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            if (it.length <= 256) {
                                draft = it
                                error = null
                            }
                        },
                        label = { Text(stringResource(R.string.ft_catalog_display_name_label)) },
                        singleLine = true,
                        enabled = !saving && detail != null,
                        modifier = Modifier.fillMaxWidth().testTag("artist_display_name_input"),
                    )
                }
                error?.let { message ->
                    Text(
                        stringResource(message),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("catalog_edit_error"),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = { dismissDialog(onDismiss) },
                        enabled = !saving,
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.ft_cancel)) }
                    Button(
                        onClick = {
                            val current = detail ?: return@Button
                            scope.launch {
                                saving = true
                                error = null
                                try {
                                    actions.saveCatalogArtistDisplayName(current.id, draft.trim(), current.updatedAt)
                                    onSaved()
                                    dismissDialog(onDismiss)
                                } catch (cancelled: CancellationException) {
                                    throw cancelled
                                } catch (failure: ApiFailure) {
                                    error = if (failure.httpStatus == 409) {
                                        readVersion++
                                        R.string.ft_catalog_edit_conflict
                                    } else {
                                        R.string.ft_catalog_edit_error
                                    }
                                } catch (_: Exception) {
                                    error = R.string.ft_catalog_edit_error
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        enabled = !saving && !loading && detail != null,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("catalog_edit_save"),
                    ) { Text(stringResource(R.string.ft_library_save)) }
                }
            }
        }
    }
}

@Composable
internal fun EditArtistGroupDialog(
    artist: Artist,
    groupHint: ArtistGroup?,
    actions: ClientActions,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val groupId = groupHint?.id?.takeIf(::isGroupArtistId)
        ?: artist.id?.takeIf(::isGroupArtistId)
        ?: artist.canonicalArtistId?.takeIf(::isGroupArtistId)
        ?: return
    var group by remember(groupId) { mutableStateOf(groupHint?.takeIf { it.id == groupId }) }
    var revision by remember(groupId) { mutableStateOf<Long?>(null) }
    var draft by remember(groupId) { mutableStateOf(group?.name?.ifBlank { artist.name } ?: artist.name) }
    var loading by remember(groupId) { mutableStateOf(true) }
    var saving by remember(groupId) { mutableStateOf(false) }
    var error by remember(groupId) { mutableStateOf<Int?>(null) }
    var confirmingDissolve by remember(groupId) { mutableStateOf(false) }
    var readVersion by remember(groupId) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(groupId, readVersion) {
        loading = true
        try {
            val index = actions.loadArtistLinks("")
            val loaded = index.groups[groupId]
            if (loaded != null) {
                group = loaded
                revision = index.revision
                if (readVersion == 0) draft = loaded.name.ifBlank { artist.name }
            } else if (revision == null) {
                error = R.string.ft_catalog_edit_error
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = R.string.ft_catalog_edit_error
        } finally {
            loading = false
        }
    }

    fun runMutation(onSuccess: () -> Unit, block: suspend (Long) -> Unit) {
        val currentRevision = revision ?: return
        scope.launch {
            saving = true
            error = null
            try {
                block(currentRevision)
                onSaved()
                onSuccess()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: ApiFailure) {
                error = if (failure.httpStatus == 409) {
                    readVersion++
                    R.string.ft_catalog_edit_conflict
                } else {
                    R.string.ft_catalog_edit_error
                }
            } catch (_: Exception) {
                error = R.string.ft_catalog_edit_error
            } finally {
                saving = false
            }
        }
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
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("edit_artist_group_dialog"),
        ) {
            Column(
                Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
            ) {
                Text(stringResource(R.string.ft_artist_group_title), style = MaterialTheme.typography.headlineSmall)
                if (loading && group == null) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        CircularProgressIndicator(Modifier.size(28.dp))
                    }
                } else {
                    OutlinedTextField(
                        value = draft,
                        onValueChange = {
                            if (it.length <= 256) {
                                draft = it
                                error = null
                            }
                        },
                        label = { Text(stringResource(R.string.ft_catalog_display_name_label)) },
                        singleLine = true,
                        enabled = !saving && group != null,
                        modifier = Modifier.fillMaxWidth().testTag("artist_group_name_input"),
                    )
                    val currentGroup = group
                    if (currentGroup != null && currentGroup.members.isNotEmpty()) {
                        Text(stringResource(R.string.ft_artist_group_cover), style = MaterialTheme.typography.titleSmall)
                        currentGroup.members.forEach { member ->
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(member.name.ifBlank { member.id }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val sourceLabel = musicSourceName(member.source)
                                    if (sourceLabel.isNotBlank()) {
                                        Text(sourceLabel, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                val selectedCover = currentGroup.coverSourceArtistId == member.id
                                TextButton(
                                    onClick = {
                                        runMutation(onSuccess = {}) { expectedRevision ->
                                            val updated = actions.saveArtistGroup(
                                                groupId, expectedRevision, coverSourceArtistId = member.id,
                                            )
                                            group = updated.group ?: group
                                            revision = updated.revision
                                        }
                                    },
                                    enabled = !saving && !loading && !selectedCover,
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_cover_${member.id}"),
                                ) {
                                    Text(stringResource(if (selectedCover) R.string.ft_catalog_cover_label else R.string.ft_artist_group_use_cover))
                                }
                            }
                        }
                    }
                    error?.let { message ->
                        Text(
                            stringResource(message),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("artist_group_edit_error"),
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
                            enabled = !saving,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) { Text(stringResource(R.string.ft_cancel)) }
                        if (confirmingDissolve) {
                            Button(
                                onClick = {
                                    runMutation(onSuccess = { dismissDialog(onDismiss) }) { expectedRevision ->
                                        actions.dissolveArtistGroup(groupId, expectedRevision)
                                    }
                                },
                                enabled = !saving && !loading && group != null,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_dissolve_confirm"),
                            ) { Text(stringResource(R.string.ft_artist_group_dissolve)) }
                        } else {
                            TextButton(
                                onClick = { confirmingDissolve = true },
                                enabled = !saving && !loading && group != null,
                                modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_dissolve"),
                            ) { Text(stringResource(R.string.ft_artist_group_dissolve)) }
                        }
                        Button(
                            onClick = {
                                runMutation(onSuccess = { dismissDialog(onDismiss) }) { expectedRevision ->
                                    val updated = actions.saveArtistGroup(
                                        groupId, expectedRevision, name = draft.trim(),
                                    )
                                    group = updated.group ?: group
                                    revision = updated.revision
                                }
                            },
                            enabled = !saving && !loading && group != null && draft.trim().isNotEmpty(),
                            modifier = Modifier.heightIn(min = 48.dp).testTag("artist_group_save"),
                        ) { Text(stringResource(R.string.ft_library_save)) }
                    }
                }
            }
        }
    }
}

private val catalogLanguageOptions = listOf(
    "" to R.string.ft_catalog_language_untagged,
    "zh" to R.string.ft_song_lang_zh,
    "ja" to R.string.ft_song_lang_ja,
    "en" to R.string.ft_song_lang_en,
    "ko" to R.string.ft_song_lang_ko,
    "instrumental" to R.string.ft_song_lang_instrumental,
    "other" to R.string.ft_song_lang_other,
)

private enum class SongEditStep { MAIN, PICK_ARTIST, PICK_ALBUM, PICK_LANGUAGE }

internal data class PendingCoverUpload(
    val bytes: ByteArray,
    val mimeType: String,
    val previewUri: Uri? = null,
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun EditSongInfoDialog(
    song: Song,
    actions: ClientActions,
    loader: ImageLoader? = null,
    initialPendingCover: PendingCoverUpload? = null,
    onSaved: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    var step by remember(song.id) { mutableStateOf(SongEditStep.MAIN) }
    var detail by remember(song.id) { mutableStateOf<CatalogTrackDetail?>(null) }
    var title by remember(song.id) { mutableStateOf(song.title) }
    var language by remember(song.id) { mutableStateOf(song.language.orEmpty()) }
    var createArtistExpanded by remember(song.id) { mutableStateOf(false) }
    var createArtistDraft by remember(song.id) { mutableStateOf("") }
    var createAlbumExpanded by remember(song.id) { mutableStateOf(false) }
    var createAlbumDraft by remember(song.id) { mutableStateOf("") }

    // Structured local artist/album state (used only for local `trk_loc_*` tracks)
    var selectedArtists by remember(song.id) { mutableStateOf<List<CatalogEntityCandidate>>(emptyList()) }
    var initialArtistIds by remember(song.id) { mutableStateOf<List<String>>(emptyList()) }
    var artistQuery by remember(song.id) { mutableStateOf("") }
    var artistResults by remember(song.id) { mutableStateOf<List<CatalogEntityCandidate>>(emptyList()) }
    var artistSearching by remember(song.id) { mutableStateOf(false) }

    var selectedAlbum by remember(song.id) { mutableStateOf<CatalogEntityCandidate?>(null) }
    var initialAlbumId by remember(song.id) { mutableStateOf<String?>(null) }
    var albumCleared by remember(song.id) { mutableStateOf(false) }
    var albumQuery by remember(song.id) { mutableStateOf("") }
    var albumResults by remember(song.id) { mutableStateOf<List<CatalogEntityCandidate>>(emptyList()) }
    var albumSearching by remember(song.id) { mutableStateOf(false) }
    var creatingEntity by remember(song.id) { mutableStateOf(false) }

    // Cover state (supported for both local and third-party cataloged tracks)
    var pendingCover by remember(song.id) { mutableStateOf(initialPendingCover) }
    var uploadedCoverRef by remember(song.id) { mutableStateOf<String?>(null) }
    var removeCover by remember(song.id) { mutableStateOf(false) }

    var loading by remember(song.id) { mutableStateOf(true) }
    var saving by remember(song.id) { mutableStateOf(false) }
    var error by remember(song.id) { mutableStateOf<Int?>(null) }
    var readVersion by remember(song.id) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()

    val pickCoverLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    val mime = context.contentResolver.getType(uri)?.lowercase() ?: "image/jpeg"
                    val normalizedMime = when (mime) {
                        "image/png", "image/webp", "image/jpeg", "image/jpg" -> mime
                        else -> "image/jpeg"
                    }
                    val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                    if (bytes != null && bytes.isNotEmpty() && bytes.size <= 10 * 1024 * 1024) {
                        PendingCoverUpload(bytes, normalizedMime, uri)
                    } else null
                }.getOrNull()
            }
            if (loaded != null) {
                pendingCover = loaded
                uploadedCoverRef = null
                removeCover = false
                error = null
            } else {
                error = R.string.ft_catalog_cover_upload_error
            }
        }
    }

    LaunchedEffect(song.id, readVersion) {
        loading = true
        try {
            val loaded = actions.loadCatalogTrack(song.id)
            detail = loaded
            title = loaded.title
            language = loaded.language.orEmpty()
            if (loaded.isLocal) {
                val seededArtists = loaded.artists
                    .filter { !it.id.isNullOrBlank() && it.id.startsWith("art_loc_") }
                    .map { CatalogEntityCandidate(id = it.id!!, name = it.name, source = "local") }
                    .ifEmpty {
                        loaded.artistId?.takeIf { it.startsWith("art_loc_") }?.let { id ->
                            listOf(CatalogEntityCandidate(id = id, name = loaded.artist.ifBlank { id }, source = "local"))
                        }.orEmpty()
                    }
                selectedArtists = seededArtists
                initialArtistIds = seededArtists.map { it.id }
                val seededAlbum = loaded.albumId?.takeIf { it.startsWith("alb_loc_") }?.let { id ->
                    CatalogEntityCandidate(id = id, name = loaded.album.ifBlank { id }, source = "local")
                }
                selectedAlbum = seededAlbum
                initialAlbumId = seededAlbum?.id
                albumCleared = false
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            detail = null
            error = R.string.ft_catalog_edit_error
        } finally {
            loading = false
        }
    }

    val isLocal = detail?.isLocal ?: song.isLocalCatalogTrack

    LaunchedEffect(step, isLocal, artistQuery) {
        if (step != SongEditStep.PICK_ARTIST || !isLocal) return@LaunchedEffect
        artistSearching = true
        if (artistQuery.isNotBlank()) delay(200)
        try {
            artistResults = actions.searchLocalCatalogArtists(artistQuery.trim())
                .filter { it.source == "local" && it.name.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            artistResults = emptyList()
        } finally {
            artistSearching = false
        }
    }

    LaunchedEffect(step, isLocal, albumQuery) {
        if (step != SongEditStep.PICK_ALBUM || !isLocal) return@LaunchedEffect
        albumSearching = true
        if (albumQuery.isNotBlank()) delay(200)
        try {
            albumResults = actions.searchLocalCatalogAlbums(albumQuery.trim())
                .filter { it.source == "local" && it.name.isNotBlank() }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            albumResults = emptyList()
        } finally {
            albumSearching = false
        }
    }

    val currentCoverUrl = if (removeCover) null else (detail?.coverUrl ?: song.coverUrl)
    val canRemoveCover = pendingCover == null && !removeCover &&
        (if (isLocal) !currentCoverUrl.isNullOrBlank() else (detail?.customCover == true || !currentCoverUrl.isNullOrBlank()))

    val maxHeight = (LocalConfiguration.current.screenHeightDp.dp - 48.dp).coerceAtLeast(280.dp)
    val offsetPx = with(LocalDensity.current) { 24.dp.roundToPx() } *
        if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1

    FlareDialog(
        onDismissRequest = {
            if (!saving && !creatingEntity) {
                if (step != SongEditStep.MAIN) step = SongEditStep.MAIN else onDismiss()
            }
        },
        dismissOnBackPress = !saving && !creatingEntity,
        dismissOnClickOutside = !saving && !creatingEntity,
    ) { dismissDialog ->
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = Modifier.fillMaxWidth().heightIn(max = maxHeight).testTag("edit_song_info_dialog"),
        ) {
            AnimatedContent(
                targetState = step,
                transitionSpec = {
                    secondaryPageTransition(forward = targetState != SongEditStep.MAIN, offsetPx = offsetPx)
                },
                label = "edit_song_step",
            ) { currentStep ->
                when (currentStep) {
                    SongEditStep.MAIN -> {
                        Column(
                            Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                        ) {
                            Text(stringResource(R.string.ft_catalog_edit_song_info), style = MaterialTheme.typography.headlineSmall)
                            if (loading && detail == null) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                                    CircularProgressIndicator(Modifier.size(28.dp))
                                }
                            } else {
                                // Cover section (both local and third-party cataloged tracks)
                                Row(
                                    Modifier.fillMaxWidth().testTag("song_edit_cover_section"),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Box(
                                        Modifier.size(56.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        val previewModel: Any? = pendingCover?.previewUri ?: currentCoverUrl
                                        if (loader != null && previewModel != null) {
                                            SessionArtwork(
                                                model = previewModel,
                                                imageLoader = loader,
                                                contentDescription = null,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        } else {
                                            Icon(
                                                ClientIcons.Disc,
                                                contentDescription = null,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(24.dp),
                                            )
                                        }
                                    }
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            stringResource(R.string.ft_catalog_cover_label),
                                            style = MaterialTheme.typography.labelLarge,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedButton(
                                                onClick = {
                                                    pickCoverLauncher.launch(
                                                        PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                                                    )
                                                },
                                                enabled = !saving && detail != null,
                                                modifier = Modifier.heightIn(min = 40.dp).testTag("song_edit_pick_cover"),
                                            ) { Text(stringResource(R.string.ft_catalog_cover_replace)) }
                                            if (pendingCover != null) {
                                                TextButton(
                                                    onClick = { pendingCover = null; uploadedCoverRef = null },
                                                    enabled = !saving,
                                                    modifier = Modifier.heightIn(min = 40.dp).testTag("song_edit_cancel_cover"),
                                                ) { Text(stringResource(R.string.ft_cancel)) }
                                            } else if (canRemoveCover) {
                                                TextButton(
                                                    onClick = { removeCover = true },
                                                    enabled = !saving && detail != null,
                                                    modifier = Modifier.heightIn(min = 40.dp).testTag("song_edit_remove_cover"),
                                                ) { Text(stringResource(R.string.ft_catalog_cover_remove)) }
                                            } else if (removeCover) {
                                                TextButton(
                                                    onClick = { removeCover = false },
                                                    enabled = !saving,
                                                    modifier = Modifier.heightIn(min = 40.dp).testTag("song_edit_undo_remove_cover"),
                                                ) { Text(stringResource(R.string.ft_cancel)) }
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = title,
                                    onValueChange = {
                                        if (it.length <= 256) {
                                            title = it
                                            error = null
                                        }
                                    },
                                    label = { Text(stringResource(R.string.ft_catalog_song_title_label)) },
                                    singleLine = true,
                                    enabled = !saving && detail != null,
                                    modifier = Modifier.fillMaxWidth().testTag("song_edit_title_input"),
                                )

                                if (isLocal) {
                                    CatalogPickerEntryRow(
                                        label = stringResource(R.string.ft_artist_label),
                                        value = selectedArtists.joinToString(" / ") { it.name }.ifBlank { "-" },
                                        enabled = !saving && detail != null,
                                        tag = "song_edit_open_artist_picker",
                                        onClick = {
                                            artistQuery = ""
                                            error = null
                                            step = SongEditStep.PICK_ARTIST
                                        },
                                    )
                                    CatalogPickerEntryRow(
                                        label = stringResource(R.string.ft_album_label),
                                        value = selectedAlbum?.name?.ifBlank { null } ?: "-",
                                        enabled = !saving && detail != null,
                                        tag = "song_edit_open_album_picker",
                                        onClick = {
                                            albumQuery = ""
                                            error = null
                                            step = SongEditStep.PICK_ALBUM
                                        },
                                    )
                                } else {
                                    Column(
                                        Modifier.fillMaxWidth().testTag("song_edit_readonly_origin"),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Text(
                                            "${stringResource(R.string.ft_artist_label)}: ${(detail?.artist ?: song.artist).ifBlank { "-" }}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                        Text(
                                            "${stringResource(R.string.ft_album_label)}: ${(detail?.album ?: song.album).ifBlank { "-" }}",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                }

                                // Drift-free language selector (navigates to PICK_LANGUAGE sub-step inside dialog)
                                val selectedLangLabelRes = catalogLanguageOptions.firstOrNull { it.first == language }?.second
                                    ?: R.string.ft_catalog_language_untagged
                                CatalogPickerEntryRow(
                                    label = stringResource(R.string.ft_catalog_language_label),
                                    value = stringResource(selectedLangLabelRes),
                                    enabled = !saving && detail != null,
                                    tag = "song_edit_lang_dropdown",
                                    onClick = {
                                        error = null
                                        step = SongEditStep.PICK_LANGUAGE
                                    },
                                )
                            }
                            error?.let { message ->
                                Text(
                                    stringResource(message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("catalog_edit_error"),
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                TextButton(
                                    onClick = { dismissDialog(onDismiss) },
                                    enabled = !saving,
                                    modifier = Modifier.heightIn(min = 48.dp),
                                ) { Text(stringResource(R.string.ft_cancel)) }
                                Button(
                                    onClick = {
                                        val current = detail ?: return@Button
                                        val cleanTitle = title.trim()
                                        if (cleanTitle.isEmpty()) return@Button
                                        scope.launch {
                                            saving = true
                                            error = null
                                            try {
                                                val resolvedCoverRef: String? = when {
                                                    pendingCover != null -> {
                                                        val cached = uploadedCoverRef
                                                        if (cached != null) cached else {
                                                            val upload = pendingCover!!
                                                            actions.uploadCatalogCover(upload.bytes, upload.mimeType).also {
                                                                uploadedCoverRef = it
                                                            }
                                                        }
                                                    }
                                                    removeCover -> null
                                                    else -> null
                                                }
                                                val updateCover = pendingCover != null || removeCover
                                                val cleanLang = language.trim().ifEmpty { null }
                                                val newArtistIds = selectedArtists.map { it.id }
                                                val artistIdsChanged = current.isLocal && newArtistIds != initialArtistIds
                                                val albumIdChanged = current.isLocal && (
                                                    (selectedAlbum != null && selectedAlbum?.id != initialAlbumId) ||
                                                        (albumCleared && initialAlbumId != null)
                                                    )
                                                val patch = CatalogTrackPatch(
                                                    title = cleanTitle.takeIf { it != current.title },
                                                    artistIds = if (artistIdsChanged) newArtistIds else null,
                                                    albumId = if (albumIdChanged) selectedAlbum?.id else null,
                                                    updateAlbumId = albumIdChanged,
                                                    language = cleanLang,
                                                    updateLanguage = cleanLang != current.language?.trim()?.ifEmpty { null },
                                                    coverRef = resolvedCoverRef,
                                                    updateCoverRef = updateCover,
                                                    expectedUpdatedAt = current.updatedAt,
                                                )
                                                // The server rejects an archived-track update without an edit;
                                                // an unchanged form closes without spending a write or showing an error.
                                                if (patch.title == null && patch.artistIds == null && patch.albumId == null &&
                                                    !patch.updateAlbumId && !patch.updateLanguage && !patch.updateCoverRef) {
                                                    dismissDialog(onDismiss)
                                                    return@launch
                                                }
                                                actions.saveCatalogTrack(current.id, patch)
                                                onSaved()
                                                dismissDialog(onDismiss)
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (failure: ApiFailure) {
                                                error = if (failure.httpStatus == 409) {
                                                    readVersion++
                                                    R.string.ft_catalog_edit_conflict
                                                } else {
                                                    R.string.ft_catalog_edit_error
                                                }
                                            } catch (_: Exception) {
                                                error = R.string.ft_catalog_edit_error
                                            } finally {
                                                saving = false
                                            }
                                        }
                                    },
                                    enabled = !saving && !loading && detail != null && title.isNotBlank(),
                                    modifier = Modifier.heightIn(min = 48.dp).testTag("catalog_edit_save"),
                                ) { Text(stringResource(R.string.ft_library_save)) }
                            }
                        }
                    }

                    SongEditStep.PICK_ARTIST -> {
                        val trimmed = artistQuery.trim()
                        val filteredCandidates = artistResults.filter { cand -> selectedArtists.none { it.id == cand.id } }
                        val hasExactMatch = trimmed.isNotEmpty() && (
                            artistResults.any { it.name.equals(trimmed, ignoreCase = true) } ||
                                selectedArtists.any { it.name.equals(trimmed, ignoreCase = true) }
                            )
                        Column(
                            Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { if (!creatingEntity) step = SongEditStep.MAIN },
                                    modifier = Modifier.testTag("song_edit_picker_back"),
                                ) {
                                    Icon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back))
                                }
                                Text(
                                    stringResource(R.string.ft_catalog_pick_local_artist),
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                TextButton(
                                    onClick = { if (!creatingEntity) step = SongEditStep.MAIN },
                                    modifier = Modifier.testTag("song_edit_picker_done"),
                                ) { Text(stringResource(R.string.ft_done)) }
                            }
                            if (selectedArtists.isNotEmpty()) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    selectedArtists.forEachIndexed { index, chosen ->
                                        InputChip(
                                            selected = true,
                                            onClick = {
                                                if (!creatingEntity && index > 0) {
                                                    selectedArtists = selectedArtists.toMutableList().apply {
                                                        val item = removeAt(index)
                                                        add(index - 1, item)
                                                    }
                                                }
                                            },
                                            label = { Text(chosen.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            trailingIcon = {
                                                IconButton(
                                                    onClick = {
                                                        if (!creatingEntity) {
                                                            selectedArtists = selectedArtists.filterNot { it.id == chosen.id }
                                                        }
                                                    },
                                                    modifier = Modifier.size(20.dp).testTag("song_edit_artist_remove_${chosen.id}"),
                                                ) {
                                                    Icon(ClientIcons.Close, stringResource(R.string.ft_remove), Modifier.size(14.dp))
                                                }
                                            },
                                            modifier = Modifier.testTag("song_edit_artist_chip_${chosen.id}"),
                                        )
                                    }
                                }
                            }
                            OutlinedTextField(
                                value = artistQuery,
                                onValueChange = { if (it.length <= 256) { artistQuery = it; error = null } },
                                label = { Text(stringResource(R.string.ft_catalog_search_local_artist)) },
                                singleLine = true,
                                enabled = !creatingEntity,
                                trailingIcon = if (artistSearching) {
                                    { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                                } else null,
                                modifier = Modifier.fillMaxWidth().testTag("song_edit_artist_search"),
                            )
                            if (trimmed.isNotEmpty() && !hasExactMatch && !artistSearching) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            creatingEntity = true
                                            error = null
                                            try {
                                                val created = actions.createLocalCatalogArtist(trimmed)
                                                if (selectedArtists.none { it.id == created.id }) {
                                                    selectedArtists = selectedArtists + created
                                                }
                                                artistQuery = ""
                                                createArtistExpanded = false
                                                createArtistDraft = ""
                                                step = SongEditStep.MAIN
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                error = R.string.ft_catalog_edit_error
                                            } finally {
                                                creatingEntity = false
                                            }
                                        }
                                    },
                                    enabled = !creatingEntity,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("song_edit_artist_create"),
                                ) {
                                    Text(stringResource(R.string.ft_catalog_create_local_artist, trimmed))
                                }
                            } else if (trimmed.isEmpty()) {
                                if (!createArtistExpanded) {
                                    OutlinedButton(
                                        onClick = { createArtistExpanded = true; error = null },
                                        enabled = !creatingEntity,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("song_edit_artist_create_toggle"),
                                    ) {
                                        Text(stringResource(R.string.ft_catalog_new_local_artist_action))
                                    }
                                } else {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = createArtistDraft,
                                            onValueChange = { if (it.length <= 256) { createArtistDraft = it; error = null } },
                                            label = { Text(stringResource(R.string.ft_catalog_new_local_artist_hint)) },
                                            singleLine = true,
                                            enabled = !creatingEntity,
                                            modifier = Modifier.weight(1f).testTag("song_edit_artist_create_input"),
                                        )
                                        Button(
                                            onClick = {
                                                val name = createArtistDraft.trim()
                                                if (name.isEmpty()) return@Button
                                                scope.launch {
                                                    creatingEntity = true
                                                    error = null
                                                    try {
                                                        val created = actions.createLocalCatalogArtist(name)
                                                        if (selectedArtists.none { it.id == created.id }) {
                                                            selectedArtists = selectedArtists + created
                                                        }
                                                        createArtistExpanded = false
                                                        createArtistDraft = ""
                                                        step = SongEditStep.MAIN
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (_: Exception) {
                                                        error = R.string.ft_catalog_edit_error
                                                    } finally {
                                                        creatingEntity = false
                                                    }
                                                }
                                            },
                                            enabled = !creatingEntity && createArtistDraft.isNotBlank(),
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("song_edit_artist_create_confirm"),
                                        ) { Text(stringResource(R.string.ft_create)) }
                                    }
                                }
                            }
                            if (filteredCandidates.isNotEmpty()) {
                                Column(Modifier.fillMaxWidth()) {
                                    filteredCandidates.take(8).forEach { candidate ->
                                        ListItem(
                                            headlineContent = { Text(candidate.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .testTag("song_edit_artist_candidate_${candidate.id}")
                                                .clickable(enabled = !creatingEntity) {
                                                    selectedArtists = selectedArtists + candidate
                                                    artistQuery = ""
                                                },
                                        )
                                    }
                                }
                            }
                            error?.let { message ->
                                Text(
                                    stringResource(message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("catalog_edit_error"),
                                )
                            }
                        }
                    }

                    SongEditStep.PICK_ALBUM -> {
                        val trimmed = albumQuery.trim()
                        val filteredCandidates = albumResults.filter { it.id != selectedAlbum?.id }
                        val hasExactMatch = trimmed.isNotEmpty() && (
                            albumResults.any { it.name.equals(trimmed, ignoreCase = true) } ||
                                selectedAlbum?.name?.equals(trimmed, ignoreCase = true) == true
                            )
                        Column(
                            Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceMd),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { if (!creatingEntity) step = SongEditStep.MAIN },
                                    modifier = Modifier.testTag("song_edit_picker_back"),
                                ) {
                                    Icon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back))
                                }
                                Text(
                                    stringResource(R.string.ft_catalog_pick_local_album),
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f),
                                )
                                if (selectedAlbum != null) {
                                    TextButton(
                                        onClick = {
                                            if (!creatingEntity) {
                                                selectedAlbum = null
                                                albumCleared = true
                                                step = SongEditStep.MAIN
                                            }
                                        },
                                        modifier = Modifier.testTag("song_edit_album_clear"),
                                    ) { Text(stringResource(R.string.ft_remove)) }
                                }
                            }
                            OutlinedTextField(
                                value = albumQuery,
                                onValueChange = { if (it.length <= 256) { albumQuery = it; error = null } },
                                label = { Text(stringResource(R.string.ft_catalog_search_local_album)) },
                                singleLine = true,
                                enabled = !creatingEntity,
                                trailingIcon = if (albumSearching) {
                                    { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp) }
                                } else null,
                                modifier = Modifier.fillMaxWidth().testTag("song_edit_album_search"),
                            )
                            if (trimmed.isNotEmpty() && !hasExactMatch && !albumSearching) {
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            creatingEntity = true
                                            error = null
                                            try {
                                                val created = actions.createLocalCatalogAlbum(
                                                    trimmed,
                                                    selectedArtists.firstOrNull()?.id,
                                                )
                                                selectedAlbum = created
                                                albumCleared = false
                                                albumQuery = ""
                                                createAlbumExpanded = false
                                                createAlbumDraft = ""
                                                step = SongEditStep.MAIN
                                            } catch (cancelled: CancellationException) {
                                                throw cancelled
                                            } catch (_: Exception) {
                                                error = R.string.ft_catalog_edit_error
                                            } finally {
                                                creatingEntity = false
                                            }
                                        }
                                    },
                                    enabled = !creatingEntity,
                                    modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("song_edit_album_create"),
                                ) {
                                    Text(stringResource(R.string.ft_catalog_create_local_album, trimmed))
                                }
                            } else if (trimmed.isEmpty()) {
                                if (!createAlbumExpanded) {
                                    OutlinedButton(
                                        onClick = { createAlbumExpanded = true; error = null },
                                        enabled = !creatingEntity,
                                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).testTag("song_edit_album_create_toggle"),
                                    ) {
                                        Text(stringResource(R.string.ft_catalog_new_local_album_action))
                                    }
                                } else {
                                    Row(
                                        Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        OutlinedTextField(
                                            value = createAlbumDraft,
                                            onValueChange = { if (it.length <= 256) { createAlbumDraft = it; error = null } },
                                            label = { Text(stringResource(R.string.ft_catalog_new_local_album_hint)) },
                                            singleLine = true,
                                            enabled = !creatingEntity,
                                            modifier = Modifier.weight(1f).testTag("song_edit_album_create_input"),
                                        )
                                        Button(
                                            onClick = {
                                                val albumTitle = createAlbumDraft.trim()
                                                if (albumTitle.isEmpty()) return@Button
                                                scope.launch {
                                                    creatingEntity = true
                                                    error = null
                                                    try {
                                                        val created = actions.createLocalCatalogAlbum(
                                                            albumTitle,
                                                            selectedArtists.firstOrNull()?.id,
                                                        )
                                                        selectedAlbum = created
                                                        albumCleared = false
                                                        createAlbumExpanded = false
                                                        createAlbumDraft = ""
                                                        step = SongEditStep.MAIN
                                                    } catch (cancelled: CancellationException) {
                                                        throw cancelled
                                                    } catch (_: Exception) {
                                                        error = R.string.ft_catalog_edit_error
                                                    } finally {
                                                        creatingEntity = false
                                                    }
                                                }
                                            },
                                            enabled = !creatingEntity && createAlbumDraft.isNotBlank(),
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("song_edit_album_create_confirm"),
                                        ) { Text(stringResource(R.string.ft_create)) }
                                    }
                                }
                            }
                            if (filteredCandidates.isNotEmpty()) {
                                Column(Modifier.fillMaxWidth()) {
                                    filteredCandidates.take(8).forEach { candidate ->
                                        ListItem(
                                            headlineContent = { Text(candidate.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            supportingContent = candidate.subtitle?.let { sub ->
                                                { Text(sub, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                                            },
                                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(10.dp))
                                                .testTag("song_edit_album_candidate_${candidate.id}")
                                                .clickable(enabled = !creatingEntity) {
                                                    selectedAlbum = candidate
                                                    albumCleared = false
                                                    albumQuery = ""
                                                    step = SongEditStep.MAIN
                                                },
                                        )
                                    }
                                }
                            }
                            error?.let { message ->
                                Text(
                                    stringResource(message),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.testTag("catalog_edit_error"),
                                )
                            }
                        }
                    }

                    SongEditStep.PICK_LANGUAGE -> {
                        Column(
                            Modifier.padding(FlareTokens.SpaceXl).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(FlareTokens.SpaceSm),
                        ) {
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(
                                    onClick = { step = SongEditStep.MAIN },
                                    modifier = Modifier.testTag("song_edit_picker_back"),
                                ) {
                                    Icon(ClientIcons.ChevronLeft, stringResource(R.string.ft_back))
                                }
                                Text(
                                    stringResource(R.string.ft_catalog_language_label),
                                    style = MaterialTheme.typography.titleLarge,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            catalogLanguageOptions.forEach { (code, labelRes) ->
                                val selected = language == code
                                ListItem(
                                    headlineContent = { Text(stringResource(labelRes)) },
                                    trailingContent = if (selected) {
                                        { Icon(ClientIcons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                                    } else null,
                                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .testTag("song_edit_lang_" + code.ifEmpty { "none" })
                                        .clickable {
                                            language = code
                                            step = SongEditStep.MAIN
                                        },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CatalogPickerEntryRow(
    label: String,
    value: String,
    enabled: Boolean,
    tag: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 52.dp)
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                value,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Icon(
            ClientIcons.ChevronRight,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp),
        )
    }
}
