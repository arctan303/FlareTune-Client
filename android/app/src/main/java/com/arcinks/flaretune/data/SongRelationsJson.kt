package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.*
import org.json.JSONArray
import org.json.JSONObject

internal val SONG_RELATION_KEYS = setOf("source", "artists", "artistId", "albumId")

/** The four whitelisted relation fields carry no playback/image URLs or credentials. */
internal fun JSONObject.readSongRelations(songId: String): SongRelations {
    fun text(row: JSONObject, key: String): String? = when (val value = row.opt(key)) {
        null, JSONObject.NULL -> null
        is String -> value
        else -> throw IllegalArgumentException("Invalid relation value")
    }
    val source = text(this, "source")
    fun artistId(value: String?): String? {
        if (value == null) return null
        require(validOpaqueEntityId(value)) { "Invalid artist reference" }
        return value
    }
    val rows = when (val value = opt("artists")) {
        null, JSONObject.NULL -> null
        is JSONArray -> value
        else -> throw IllegalArgumentException("Invalid artist references")
    }
    require(rows == null || rows.length() <= 50) { "Too many artist references" }
    val artists = if (rows == null) emptyList() else (0 until rows.length()).map { index ->
        val row = rows.opt(index) as? JSONObject ?: throw IllegalArgumentException("Invalid artist reference")
        val name = text(row, "name") ?: throw IllegalArgumentException("Missing artist name")
        SongArtist(artistId(text(row, "id")), name, text(row, "source"))
    }.distinctBy { it.id to it.name }
    val result = SongRelations(source, artists, artistId(text(this, "artistId")), text(this, "albumId"))
    require(validSongRelations(songId, result)) { "Invalid relation metadata" }
    return result
}

internal fun validSongRelations(songId: String, relations: SongRelations): Boolean {
    fun validName(name: String) = name.isNotBlank() && name.length <= 300 && name.none { it.code < 32 || it.code == 127 }
    if (songId.isBlank()) return false
    fun validSource(source: String?) = source == null || source.matches(Regex("[A-Za-z0-9_-]{1,64}"))
    if (!validSource(relations.source)) return false
    if (relations.artists.size > 50 || relations.artists.any { !validName(it.name) || !validSource(it.source) ||
            (it.id != null && !validOpaqueEntityId(it.id)) }) return false
    if (relations.artistId != null && !validOpaqueEntityId(relations.artistId)) return false
    return relations.albumId == null || validOpaqueEntityId(relations.albumId)
}

internal fun JSONObject.putSongRelations(songId: String, relations: SongRelations): JSONObject = apply {
    require(validSongRelations(songId, relations)) { "Invalid relation metadata" }
    relations.source?.let { put("source", it) }
    if (relations.artists.isNotEmpty()) put("artists", JSONArray(relations.artists.map {
        JSONObject().put("id", it.id ?: JSONObject.NULL).put("name", it.name).put("source", it.source)
    }))
    relations.artistId?.let { put("artistId", it) }
    relations.albumId?.let { put("albumId", it) }
}
