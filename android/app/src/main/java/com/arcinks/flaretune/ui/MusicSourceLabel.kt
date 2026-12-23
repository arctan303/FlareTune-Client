package com.arcinks.flaretune.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.res.stringResource
import com.arcinks.flaretune.R

/** Display names reported by `GET /api/sources`; unknown providers fall back to their ID. */
internal val LocalMusicSourceNames = staticCompositionLocalOf<Map<String, String>> { emptyMap() }

/** Source is a display hint only. Identity and routing always use the host ID. */
@Composable
internal fun musicSourceName(source: String?): String {
    val key = source?.trim().orEmpty()
    if (key.isEmpty()) return ""
    LocalMusicSourceNames.current[key]?.takeIf(String::isNotBlank)?.let { return it }
    return when (key) {
        "local" -> stringResource(R.string.ft_playlist_source_local)
        "youtube" -> "YouTube Music"
        "kugou" -> "酷狗音乐"
        else -> key.uppercase()
    }
}

@Composable
internal fun withMusicSource(text: String, source: String?): String {
    val label = musicSourceName(source)
    return when {
        label.isBlank() -> text
        text.isBlank() -> label
        else -> "$text · $label"
    }
}
