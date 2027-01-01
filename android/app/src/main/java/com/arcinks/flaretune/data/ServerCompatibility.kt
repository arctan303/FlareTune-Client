package com.arcinks.flaretune.data

import android.content.Context

/** The hidden client API generation this Android client is built against. */
const val ADAPTED_CLIENT_API_VERSION: Int = 1

/** Default API generation assumed when a server omits or returns an invalid clientApiVersion. */
const val DEFAULT_CLIENT_API_VERSION: Int = 1

enum class ServerVersionDirection { SERVER_NEWER, SERVER_OLDER }

data class ServerCompatNotice(
    val serverApiVersion: Int,
    val adaptedApiVersion: Int,
    val direction: ServerVersionDirection,
    val serverVersion: String? = null,
) {
    val comboKey: String get() = "$serverApiVersion::$adaptedApiVersion"
}

/**
 * Parses `/api/instance/status`'s optional `clientApiVersion` integer field.
 * Missing, null, non-integer, or non-positive values default to [DEFAULT_CLIENT_API_VERSION] (1),
 * ensuring zero-change compatibility with existing 1.1.x servers.
 */
fun normalizeClientApiVersion(raw: Any?): Int = when (raw) {
    is Int -> if (raw > 0) raw else DEFAULT_CLIENT_API_VERSION
    is Long -> if (raw in 1L..Int.MAX_VALUE.toLong()) raw.toInt() else DEFAULT_CLIENT_API_VERSION
    is Double -> if (raw.isFinite() && raw >= 1.0 && raw <= Int.MAX_VALUE.toDouble() && raw == raw.toInt().toDouble()) {
        raw.toInt()
    } else {
        DEFAULT_CLIENT_API_VERSION
    }
    else -> DEFAULT_CLIENT_API_VERSION
}

/**
 * Soft compatibility check based on the hidden `clientApiVersion` integer generation.
 * Missing or invalid values default to 1; equal generations never prompt and never hard-block.
 */
fun evaluateServerCompatibility(
    serverApiVersion: Int?,
    serverVersion: String? = null,
    adaptedApiVersion: Int = ADAPTED_CLIENT_API_VERSION,
): ServerCompatNotice? {
    val effectiveServerApi = serverApiVersion?.takeIf { it > 0 } ?: DEFAULT_CLIENT_API_VERSION
    val direction = when {
        effectiveServerApi > adaptedApiVersion -> ServerVersionDirection.SERVER_NEWER
        effectiveServerApi < adaptedApiVersion -> ServerVersionDirection.SERVER_OLDER
        else -> return null
    }
    return ServerCompatNotice(
        serverApiVersion = effectiveServerApi,
        adaptedApiVersion = adaptedApiVersion,
        direction = direction,
        serverVersion = serverVersion?.trim()?.takeIf(String::isNotEmpty),
    )
}

interface ServerCompatStore {
    fun readDismissedCombo(): String?
    fun writeDismissedCombo(combo: String?)
}

class AndroidServerCompatStore(context: Context) : ServerCompatStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun readDismissedCombo(): String? = prefs.getString(KEY_DISMISSED_COMBO, null)?.takeIf(String::isNotBlank)

    override fun writeDismissedCombo(combo: String?) {
        if (combo.isNullOrBlank()) prefs.edit().remove(KEY_DISMISSED_COMBO).apply()
        else prefs.edit().putString(KEY_DISMISSED_COMBO, combo).apply()
    }

    private companion object {
        const val PREFS_NAME = "server_compat_prefs"
        const val KEY_DISMISSED_COMBO = "dismissed_combo"
    }
}
