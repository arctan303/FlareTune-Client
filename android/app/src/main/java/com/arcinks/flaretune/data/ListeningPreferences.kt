package com.arcinks.flaretune.data

import org.json.JSONObject

enum class SongClickAction(internal val wireValue: String) {
    INSERT("insert"), REPLACE("replace"),
}

data class ListeningPreferences(
    // Retired in the UI (song taps now follow each list's context), but still part of the
    // server/shared listening-preferences schema (server/shared/listeningPreferences.js) and
    // persisted local JSON. Keep reading/writing it so existing accounts and devices round-trip
    // cleanly; remove only together with a server-side migration.
    val songClickAction: SongClickAction = SongClickAction.INSERT,
    val showLyricInterludes: Boolean = true,
)

sealed interface ListeningPreferenceChange {
    data class SongClick(val value: SongClickAction) : ListeningPreferenceChange
    data class LyricInterludes(val value: Boolean) : ListeningPreferenceChange
}

internal fun ListeningPreferences.updated(change: ListeningPreferenceChange): ListeningPreferences = when (change) {
    is ListeningPreferenceChange.SongClick -> copy(songClickAction = change.value)
    is ListeningPreferenceChange.LyricInterludes -> copy(showLyricInterludes = change.value)
}

internal fun readListeningPreferences(json: JSONObject): ListeningPreferences = ListeningPreferences(
    songClickAction = SongClickAction.entries.firstOrNull { it.wireValue == json.opt("songClickAction") }
        ?: SongClickAction.INSERT,
    showLyricInterludes = json.opt("showLyricInterludes") as? Boolean ?: true,
)

class JsonListeningPreferencesStore(private val storage: HistoryStorage) {
    fun read(identity: HistoryIdentity): ListeningPreferences = localStateOperation {
        val raw = storage.read(key(identity)) ?: return@localStateOperation ListeningPreferences()
        readListeningPreferences(boundedLocalJson(raw))
    }

    fun write(identity: HistoryIdentity, preferences: ListeningPreferences) = localStateOperation {
        val json = JSONObject()
            .put("songClickAction", preferences.songClickAction.wireValue)
            .put("showLyricInterludes", preferences.showLyricInterludes)
        writeLocalJson(storage, key(identity), json)
    }

    fun clear(identity: HistoryIdentity) = localStateOperation {
        storage.remove(key(identity))
    }

    private fun key(identity: HistoryIdentity) = listeningStorageKey("listening_preferences_v1", identity)
}
