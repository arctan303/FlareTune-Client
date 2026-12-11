package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricTranslationStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal class LyricLaneBusy : Exception()

internal fun LyricDocument.needsFailureGrace(attempts: Int, limit: Int = 4): Boolean =
    !instrumental && translationSupported && !resultRef.isNullOrBlank() &&
        translationState == LyricTranslationStatus.FAILED && attempts < limit

/** A fresh lyrics GET can start work. Route both app callers through the same pending result. */
class LyricRequestLane internal constructor(
    private val restorePending: (ActiveConnection) -> Pair<String, String?>? = { null },
    private val rememberPending: (ActiveConnection, Pair<String, String?>?) -> Unit = { _, _ -> },
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = { System.nanoTime() / 1_000_000L },
    internal val lyricsCache: LyricsCache? = null,
) {
    private data class Pending(val song: String, val reference: String?, val grace: Int = 0)
    private data class Result(val document: LyricDocument, val at: Long)

    private val lock = Mutex()
    private var owner: ActiveConnection? = null
    private var pending: Pending? = null
    private val recent = linkedMapOf<String, Result>()

    internal suspend fun invalidateCalibratedSong(connection: ActiveConnection, song: String) {
        lock.withLock {
            withContext(io) {
                if (!connection.network.isActive) return@withContext
                if (owner === connection) {
                    recent.remove(song)
                    if (pending?.song == song) savePending(connection, null)
                } else if (restorePending(connection)?.first == song) {
                    rememberPending(connection, null)
                }
            }
        }
    }

    internal suspend fun read(
        connection: ActiveConnection,
        song: String,
        reference: String?,
        translate: Boolean = false,
        current: () -> Boolean = { true },
    ): LyricDocument = lock.withLock {
        // Capture pending even if the UI switches tracks while a blocking request is on the wire.
        withContext(NonCancellable + io) {
            if (!current() || !connection.network.isActive || connection.auth.mustChangePassword) {
                throw CancellationException("Lyrics owner expired")
            }
            if (owner !== connection) {
                owner = connection
                recent.clear()
                pending = restorePending(connection)?.let { (id, ref) -> Pending(id, ref) }
            }
            val held = pending
            val previous = recent[song]
            if (!translate && reference != null && previous?.document?.resultRef == reference &&
                now() - previous.at < POLL_INTERVAL_MS) return@withContext previous.document
            if (held != null && (held.song != song || translate)) {
                if (!translate && previous != null && previous.document.translationState != LyricTranslationStatus.PENDING) {
                    return@withContext previous.document
                }
                if (recent[held.song]?.let { now() - it.at < POLL_INTERVAL_MS } == true) throw LyricLaneBusy()
                continuePending(connection, held, current)
                if (pending != null) throw LyricLaneBusy()
            } else if (!translate && held?.song == song && previous != null && now() - previous.at < POLL_INTERVAL_MS) {
                return@withContext previous.document
            }
            if (!current() || !connection.network.isActive) throw CancellationException("Lyrics owner expired")
            val sameSong = pending?.takeIf { !translate && it.song == song }
            if (sameSong == null) fetch(connection, song, reference, translate)
            else readHeld(connection, sameSong, current)
        }
    }

    private fun continuePending(connection: ActiveConnection, held: Pending, current: () -> Boolean) {
        try {
            readHeld(connection, held, current)
        } catch (error: ApiFailure) {
            if (error.failure in setOf(Failure.NETWORK, Failure.NOT_READY, Failure.SESSION_EXPIRED, Failure.RETIRED)) {
                throw error
            } else {
                checkCurrent(connection, current)
                if (pending?.song == held.song) savePending(connection, null)
            }
        }
    }

    private fun readHeld(connection: ActiveConnection, held: Pending, current: () -> Boolean): LyricDocument {
        try {
            return fetch(connection, held.song, held.reference, translate = false)
        } catch (error: ApiFailure) {
            if (pending !== held || !error.isStaleLyricReference()) throw error
            if (held.reference == null) failFreshSelection(connection, held.song, error, current)
            checkCurrent(connection, current)
            // Retire just the invalid reference. The song keeps priority if the fresh lookup is interrupted.
            recent.remove(held.song)
            savePending(connection, held.copy(reference = null))
            try {
                return fetch(connection, held.song, null, translate = false)
            } catch (fresh: ApiFailure) {
                // The caller must not schedule a second fresh lookup for this conflict.
                if (fresh.isStaleLyricReference()) failFreshSelection(connection, held.song, fresh, current)
                throw fresh
            }
        }
    }

    private fun checkCurrent(connection: ActiveConnection, current: () -> Boolean) {
        if (owner !== connection || !connection.network.isActive || connection.auth.mustChangePassword || !current()) {
            throw CancellationException("Lyrics owner expired")
        }
    }

    private fun ApiFailure.isStaleLyricReference() =
        httpStatus == 409 && code in setOf("LYRIC_RESULT_RETIRED", "LYRIC_RESULT_CHANGED")

    private fun failFreshSelection(
        connection: ActiveConnection,
        song: String,
        error: ApiFailure,
        current: () -> Boolean,
    ): Nothing {
        checkCurrent(connection, current)
        recent.remove(song)
        savePending(connection, null)
        throw ApiFailure(Failure.INVALID_RESPONSE, error.httpStatus, FRESH_SELECTION_CONFLICT)
    }

    private fun fetch(connection: ActiveConnection, song: String, reference: String?, translate: Boolean): LyricDocument {
        val document = if (translate) connection.api.translateLyrics(song, requireNotNull(reference)) else connection.api.lyrics(song, reference)
        recent.remove(song)
        recent[song] = Result(document, now())
        if (recent.size > 24) recent.remove(recent.keys.first())
        val grace = pending?.takeIf { it.song == song }?.grace ?: 0
        val next = when {
            document.translationState == LyricTranslationStatus.PENDING -> Pending(song, document.resultRef ?: reference)
            !translate && document.needsFailureGrace(grace) -> Pending(song, document.resultRef, grace + 1)
            else -> null
        }
        savePending(connection, next)
        return document
    }

    private fun savePending(connection: ActiveConnection, next: Pending?) {
        if (pending == next) return
        pending = next
        if (connection.network.isActive) runCatching { rememberPending(connection, next?.let { it.song to it.reference }) }
    }

    companion object {
        private const val POLL_INTERVAL_MS = 3000L
        private const val FRESH_SELECTION_CONFLICT = "LYRIC_FRESH_SELECTION_CONFLICT"
    }
}
