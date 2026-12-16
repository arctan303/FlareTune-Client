package com.arcinks.flaretune.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.arcinks.flaretune.R

/** Source is a display hint only. Identity and routing always use the host ID. */
@Composable
internal fun musicSourceName(source: String?): String = when (source) {
    "local" -> stringResource(R.string.ft_playlist_source_local)
    "youtube" -> "YouTube Music"
    else -> source.orEmpty().uppercase()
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
