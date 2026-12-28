package com.arcinks.flaretune.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.Album
import com.arcinks.flaretune.model.Artist
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.SourceWarning
import com.arcinks.flaretune.model.sourceFromEntityId
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.flareGlassSurface

/** Display names reported by `GET /api/sources`; unknown providers fall back to their ID. */
internal val LocalMusicSourceNames = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

/** Controls whether dense consumption feeds show `R2`/`YT`/`KG` source badges. */
internal val LocalShowSourceBadges = staticCompositionLocalOf { true }

/** Full display name for settings, filter menus, and detail rows (never overridden by raw "local"). */
@Composable
internal fun musicSourceName(source: String?): String {
    val key = source?.trim().orEmpty()
    if (key.isEmpty()) return ""
    if (key == "local" || key == "r2") return stringResource(R.string.ft_playlist_source_local)
    LocalMusicSourceNames.current[key]?.takeIf(String::isNotBlank)?.let { return it }
    return when (key) {
        "youtube" -> "YouTube Music"
        "kugou" -> stringResource(R.string.ft_source_kugou)
        else -> key.uppercase()
    }
}

/** Language-invariant short source badge for dense feeds (`R2`, `YT`, `KG`). */
@Composable
internal fun shortMusicSourceLabel(source: String?): String {
    val key = source?.trim().orEmpty()
    if (key.isEmpty()) return ""
    return when (key) {
        "local", "r2" -> "R2"
        "youtube" -> "YT"
        "kugou" -> "KG"
        else -> key.uppercase()
    }
}

@Composable
internal fun withMusicSource(text: String, source: String?, forceShow: Boolean = false): String {
    if (!forceShow && !LocalShowSourceBadges.current) return text
    val label = shortMusicSourceLabel(source)
    return when {
        label.isBlank() -> text
        text.isBlank() -> label
        else -> "$text · $label"
    }
}

/** Source key for catalog rows; falls back to unified ID prefixes when the server omits `source`. */
internal fun Song.catalogSourceKey(): String? =
    source?.trim()?.takeIf(String::isNotEmpty) ?: sourceFromEntityId(id)

internal fun Album.catalogSourceKey(): String? =
    source?.trim()?.takeIf(String::isNotEmpty) ?: sourceFromEntityId(id)

internal fun Artist.catalogSourceKeys(): List<String> = buildList {
    sources.forEach { raw -> raw.trim().takeIf(String::isNotEmpty)?.let(::add) }
    (source?.trim()?.takeIf(String::isNotEmpty) ?: sourceFromEntityId(id))?.let(::add)
    canonicalSource?.trim()?.takeIf(String::isNotEmpty)?.let(::add)
}

/**
 * Sources offered by catalog filters: enabled providers plus every source visible in the loaded
 * catalog data, and the active selection. Disabling a source only stops online search and
 * playback; tracks already ingested from it stay browsable, searchable, and filterable, so the
 * filter list must not depend on `/api/sources` (enabled providers) alone.
 */
internal fun catalogFilterSourceIds(
    enabledIds: List<String>,
    selected: String,
    present: Iterable<String?>,
): List<String> = buildList {
    val seen = HashSet<String>()
    fun include(raw: String?) {
        val id = raw?.trim().orEmpty()
        if (id.isNotEmpty() && seen.add(id)) add(id)
    }
    enabledIds.forEach(::include)
    present.forEach(::include)
    include(selected)
}

private val SourceWarningAmber = Color(0xFFF59E0B)

/**
 * Unified compact source filter trigger + dropdown menu shared by Discover, Search, and Artist Detail.
 * Displays an icon when unfiltered and a highlighted short badge (`R2`/`YT`/`KG`) when active.
 */
@Composable
internal fun SourceFilterMenuButton(
    sourceIds: List<String>,
    selectedSource: String,
    onSelect: (String) -> Unit,
    testTag: String,
    modifier: Modifier = Modifier,
    warnings: List<SourceWarning> = emptyList(),
    onRetry: (() -> Unit)? = null,
    onHero: Boolean = false,
    compact: Boolean = false,
    glassTrigger: Boolean = false,
    idleSurfaceColor: Color = Color.Transparent,
    idleIconTint: Color = MaterialTheme.colorScheme.onSurface,
) {
    val uniqueIds = remember(sourceIds) { sourceIds.map(String::trim).filter(String::isNotEmpty).distinct() }
    if (uniqueIds.size < 2) return
    var menuOpen by remember(testTag) { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }
    val active = selectedSource.isNotEmpty()
    val warningsBySource = remember(warnings, uniqueIds) {
        warnings.filter { it.source in uniqueIds }.associateBy { it.source }
    }
    val hasWarnings = warningsBySource.isNotEmpty()
    val triggerSize = if (compact) 40.dp else FlareTokens.TouchTargetMin
    val iconSize = if (compact) 18.dp else 24.dp

    Box(
        modifier.onGloballyPositioned { coords ->
            if (coords.isAttached) {
                anchorBounds = coords.boundsInWindow()
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        if (active) {
            if (glassTrigger) {
                Box(
                    Modifier.height(triggerSize)
                        .widthIn(min = triggerSize)
                        .flareGlassSurface(shape = CircleShape, elevation = 10.dp)
                        .clickable { menuOpen = true }
                        .testTag(testTag)
                        .semantics { selected = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .padding(horizontal = 6.dp)
                            .height(if (compact) 30.dp else 34.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            shortMusicSourceLabel(selectedSource),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 10.dp),
                        )
                    }
                    if (hasWarnings) {
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .padding(top = if (compact) 4.dp else 6.dp, end = if (compact) 4.dp else 6.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(SourceWarningAmber),
                        )
                    }
                }
            } else {
                val containerColor = if (onHero) Color.White.copy(alpha = 0.28f) else MaterialTheme.colorScheme.primaryContainer
                val contentColor = if (onHero) Color.White else MaterialTheme.colorScheme.onPrimaryContainer
                Box(
                    Modifier.height(triggerSize)
                        .widthIn(min = triggerSize)
                        .clip(CircleShape)
                        .clickable { menuOpen = true }
                        .testTag(testTag)
                        .semantics { selected = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Surface(
                        color = containerColor,
                        shape = CircleShape,
                        modifier = Modifier.height(if (compact) 32.dp else 36.dp),
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Row(
                                Modifier.padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    shortMusicSourceLabel(selectedSource),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = contentColor,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                    if (hasWarnings) {
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .padding(top = if (compact) 4.dp else 6.dp, end = if (compact) 4.dp else 6.dp)
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(SourceWarningAmber),
                        )
                    }
                }
            }
        } else if (glassTrigger) {
            Box(
                Modifier.size(triggerSize)
                    .flareGlassSurface(shape = CircleShape, elevation = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.size(triggerSize)
                        .testTag(testTag)
                        .semantics { selected = false },
                ) {
                    Box {
                        Icon(
                            ClientIcons.Sort,
                            stringResource(R.string.ft_artist_source_filter),
                            Modifier.size(iconSize),
                            tint = idleIconTint,
                        )
                        if (hasWarnings) {
                            Box(
                                Modifier.size(7.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(SourceWarningAmber),
                            )
                        }
                    }
                }
            }
        } else {
            Surface(color = idleSurfaceColor, shape = CircleShape) {
                IconButton(
                    onClick = { menuOpen = true },
                    modifier = Modifier.size(triggerSize)
                        .testTag(testTag)
                        .semantics { selected = false },
                ) {
                    Box {
                        Icon(
                            ClientIcons.Sort,
                            stringResource(R.string.ft_artist_source_filter),
                            Modifier.size(iconSize),
                            tint = idleIconTint,
                        )
                        if (hasWarnings) {
                            Box(
                                Modifier.size(7.dp)
                                    .align(Alignment.TopEnd)
                                    .clip(CircleShape)
                                    .background(SourceWarningAmber),
                            )
                        }
                    }
                }
            }
        }
        FlareGlassDropdownMenu(
            expanded = menuOpen,
            onDismissRequest = { menuOpen = false },
            anchorBoundsInWindow = anchorBounds,
        ) {
            FlareGlassMenuItem(
                text = { Text(stringResource(R.string.ft_all), fontWeight = if (!active) FontWeight.SemiBold else FontWeight.Medium) },
                trailingIcon = if (!active) {
                    { Icon(ClientIcons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                } else null,
                selected = !active,
                onClick = {
                    onSelect("")
                    menuOpen = false
                },
                modifier = Modifier.testTag("${testTag}_all"),
            )
            uniqueIds.forEach { src ->
                val warning = warningsBySource[src]
                val displayName = musicSourceName(src).ifEmpty { src }
                val isSelected = selectedSource == src
                FlareGlassMenuItem(
                    text = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(
                                displayName,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            )
                            if (warning != null) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Box(Modifier.size(6.dp).clip(CircleShape).background(SourceWarningAmber))
                                    Text(
                                        stringResource(
                                            if (warning.isTimeout) R.string.ft_source_status_timeout
                                            else R.string.ft_source_status_unavailable,
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = SourceWarningAmber,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    },
                    trailingIcon = if (isSelected) {
                        { Icon(ClientIcons.Check, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) }
                    } else null,
                    selected = isSelected,
                    onClick = {
                        onSelect(src)
                        menuOpen = false
                    },
                    modifier = Modifier.testTag("${testTag}_$src"),
                )
            }
            if (hasWarnings && onRetry != null) {
                val singleSource = warningsBySource.keys.singleOrNull()
                val retryLabel = if (singleSource != null) {
                    stringResource(R.string.ft_retry_source, musicSourceName(singleSource).ifEmpty { singleSource })
                } else {
                    stringResource(R.string.ft_retry_failed_sources)
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = FlareTokens.dividerColor())
                FlareGlassMenuItem(
                    text = {
                        Text(
                            retryLabel,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    leadingIcon = { Icon(ClientIcons.Refresh, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary) },
                    onClick = {
                        menuOpen = false
                        onRetry()
                    },
                    modifier = Modifier.testTag("${testTag}_retry"),
                )
            }
        }
    }
}
