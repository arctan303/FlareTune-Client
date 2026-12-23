package com.arcinks.flaretune.model

/** Three local-only tiers shared with the server contract (`shared/audioQuality.js`). */
enum class OnlineAudioQuality(val wire: String) {
    STANDARD("standard"),
    HIGH("high"),
    LOSSLESS("lossless");

    companion object {
        val DEFAULT = HIGH

        fun fromWire(value: String?): OnlineAudioQuality =
            entries.firstOrNull { it.wire == value?.trim()?.lowercase() } ?: DEFAULT
    }
}

/** Local files ignore quality and always stream their original bytes. */
internal fun Song.isLocalSource(): Boolean {
    val key = source?.trim()?.lowercase().orEmpty()
    if (key == "local" || key == "r2") return true
    if (key.isNotEmpty()) return false
    return id.startsWith("trk_loc_")
}

internal fun editOnlineQualityParam(url: String, quality: String?): String {
    if (url.isEmpty()) return url
    val hashIndex = url.indexOf('#')
    val hash = if (hashIndex >= 0) url.substring(hashIndex) else ""
    val base = if (hashIndex >= 0) url.substring(0, hashIndex) else url
    val queryIndex = base.indexOf('?')
    val path = if (queryIndex >= 0) base.substring(0, queryIndex) else base
    val query = if (queryIndex >= 0) base.substring(queryIndex + 1) else ""
    val params = query.split('&').filter { it.isNotEmpty() && it != "quality" && !it.startsWith("quality=") }
    val next = if (quality == null) params else params + "quality=$quality"
    return path + (if (next.isEmpty()) "" else "?" + next.joinToString("&")) + hash
}

internal fun isNetworkMediaUrl(url: String): Boolean =
    url.startsWith("http://", ignoreCase = true) ||
        url.startsWith("https://", ignoreCase = true) ||
        url.startsWith("/")

internal fun withOnlineAudioQuality(audioUrl: String, song: Song, quality: OnlineAudioQuality): String {
    if (audioUrl.isBlank() || song.isLocalSource() || !isNetworkMediaUrl(audioUrl)) return audioUrl
    return editOnlineQualityParam(audioUrl, quality.wire)
}

internal fun stripOnlineAudioQuality(audioUrl: String): String = editOnlineQualityParam(audioUrl, null)
