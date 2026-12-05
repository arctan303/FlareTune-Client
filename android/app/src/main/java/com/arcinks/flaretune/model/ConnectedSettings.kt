package com.arcinks.flaretune.model

data class SpeakerSettingsDevice(
    val id: String,
    val name: String,
    val hardware: String,
    val supported: Boolean,
)

data class SpeakerSettingsStatus(
    val connected: Boolean,
    val needsReconnect: Boolean,
    val devices: List<SpeakerSettingsDevice>,
)

data class SiteSettingsStatus(
    val name: String?,
    val youtubeEnabled: Boolean,
    val youtubeConnected: Boolean,
    val youtubeNeedsReconnect: Boolean,
    val onlineLyricsEnabled: Boolean,
    val automaticTranslationEnabled: Boolean,
)
