package com.arcinks.flaretune.model

data class SiteSettingsStatus(
    val name: String?,
    val youtubeEnabled: Boolean,
    val youtubeConnected: Boolean,
    val youtubeNeedsReconnect: Boolean,
    val onlineLyricsEnabled: Boolean,
    val automaticTranslationEnabled: Boolean,
)
