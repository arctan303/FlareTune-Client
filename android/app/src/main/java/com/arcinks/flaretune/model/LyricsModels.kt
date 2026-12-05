package com.arcinks.flaretune.model


data class LyricWord(val text: String, val startTimeSeconds: Double, val endTimeSeconds: Double)

data class LyricInterlude(val timeSeconds: Double, val endTimeSeconds: Double)

data class LyricLine(
    val text: String,
    val translation: String? = null,
    val timeSeconds: Double? = null,
    val endTimeSeconds: Double? = null,
    val words: List<LyricWord> = emptyList(),
)

data class LyricTimeline(val etag: String, val document: LyricDocument) {
    // The server clips optional interludes. Only sung lines and words limit calibration.
    private val bounds = document.lines.flatMap { line ->
        listOfNotNull(line.timeSeconds, line.endTimeSeconds) +
            line.words.flatMap { listOf(it.startTimeSeconds, it.endTimeSeconds) }
    }.let { (it.minOrNull() ?: 0.0) to (it.maxOrNull() ?: 0.0) }

    fun allows(deltaMs: Int): Boolean {
        val seconds = deltaMs / 1000.0
        // Match the server's tolerance for the rounding error of sequential offsets.
        val roundingToleranceSeconds = 1e-10
        return deltaMs in -5000..5000 &&
            bounds.first + seconds >= -roundingToleranceSeconds &&
            bounds.second + seconds <= 86400 + roundingToleranceSeconds
    }
}

data class LyricTimelineSave(val offlineCopyUpdated: Boolean)

enum class LyricStatus { IDLE, LOADING, INSTRUMENTAL, READY, EMPTY, FAILED }
enum class LyricTranslationStatus { IDLE, PENDING, READY, FAILED, UNAVAILABLE, NOT_NEEDED }

data class LyricWorkspace(
    val recordingVersion: String,
    val revision: Long,
    val etag: String?,
    val document: LyricDocument,
)

data class LyricSearchQuery(val title: String, val artist: String)

data class LyricCandidate(
    val source: String,
    val providerLyricId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
)

data class LyricCandidateSearchResult(
    val candidates: List<LyricCandidate>,
    val sourceNames: Map<String, String> = emptyMap(),
    val partial: Boolean = false,
)

data class LyricCandidatePreview(
    val lines: List<LyricLine>,
    val syncMode: String,
    val score: Int?,
    val versionPoints: Int,
    val syncPoints: Int,
    val translationPoints: Int,
    val versionEvidence: String,
    val translationAvailable: Boolean,
    val translationLanguage: String?,
    val rankingUsesSearch: Boolean = false,
    val durationDeltaSeconds: Double? = null,
    val interludes: List<LyricInterlude> = emptyList(),
)

data class LyricDocument(
    val lines: List<LyricLine> = emptyList(),
    val instrumental: Boolean = false,
    val resultRef: String? = null,
    val translationState: LyricTranslationStatus = LyricTranslationStatus.UNAVAILABLE,
    val translationSupported: Boolean = false,
    val sourceId: String? = null,
    val syncMode: String = "none",
    val translationLanguage: String? = null,
    val translationTargetLanguage: String? = null,
    val interludes: List<LyricInterlude> = emptyList(),
)

data class LyricState(
    val songId: String? = null,
    val status: LyricStatus = LyricStatus.IDLE,
    val lines: List<LyricLine> = emptyList(),
    val activeLyricIndex: Int = -1,
    val translationState: LyricTranslationStatus = LyricTranslationStatus.UNAVAILABLE,
    val translationSupported: Boolean = false,
    val syncMode: String = "none",
    val polling: Boolean = false,
    val notice: ClientNotice? = null,
    val translationLanguage: String? = null,
    val translationTargetLanguage: String? = null,
    val interludes: List<LyricInterlude> = emptyList(),
)
