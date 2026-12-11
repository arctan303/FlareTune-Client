package com.arcinks.flaretune.data

internal object SongIdSearch {
    private const val prefix = "id:"
    private val stableId = Regex("[A-Za-z0-9_-]{1,256}")

    fun normalize(query: String): String {
        val trimmed = query.trim()
        if (!isExact(trimmed)) return trimmed.take(200)
        return id(trimmed)?.let { "$prefix$it" } ?: if (trimmed.length <= 260) trimmed else prefix
    }

    fun isExact(query: String): Boolean = query.startsWith(prefix, ignoreCase = true)

    fun id(query: String): String? =
        query.takeIf(::isExact)?.substring(prefix.length)?.trim()?.takeIf(stableId::matches)

    fun reference(id: String): String? = "$prefix$id".takeIf { stableId.matches(id) }
}
