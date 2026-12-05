package com.arcinks.flaretune.model

enum class SpeakerCommandOutcome { SENT, FAILED, UNCERTAIN }

data class SpeakerCommandReceipt(
    val outcome: SpeakerCommandOutcome,
    val audioId: String? = null,
)

enum class SpeakerTransportStatus { PLAYING, PAUSED, IDLE }

data class SpeakerStatusReceipt(
    val matched: Boolean?,
    val audioId: String?,
    val status: SpeakerTransportStatus?,
)
