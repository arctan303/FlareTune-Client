package com.arcinks.flaretune

import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.HistoryIdentity
import com.arcinks.flaretune.data.LyricRequestLane
import com.arcinks.flaretune.data.LyricsCache
import com.arcinks.flaretune.data.LyricsCoordinator
import com.arcinks.flaretune.data.isCacheableTerminalLyrics
import com.arcinks.flaretune.model.LyricCandidate
import com.arcinks.flaretune.model.LyricCandidatePreview
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricSearchQuery
import com.arcinks.flaretune.model.LyricTimeline
import com.arcinks.flaretune.model.LyricTimelineSave
import com.arcinks.flaretune.model.LyricWorkspace
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.LyricCandidateSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Serializes published-lyric edits and keeps the local lyrics cache in sync. */
internal class LyricWorkbenchActions(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val lyrics: LyricsCoordinator,
    private val lyricRequests: LyricRequestLane?,
    private val lyricsCache: LyricsCache?,
    private val currentLyricConnection: (Song) -> ActiveConnection,
    private val generation: () -> Long,
    private val valid: (Long, ActiveConnection) -> Boolean,
) {
    private val publishedLyricMutex = Mutex()

    suspend fun loadLyricTimeline(song: Song): LyricTimeline {
        val connection = currentLyricConnection(song)
        val preview = withContext(ioDispatcher) { connection.api.lyricTimeline(song.id) }
        if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        return preview
    }

    private suspend fun readCurrentLyricWorkspace(song: Song, connection: ActiveConnection): LyricWorkspace {
        val workspace = withContext(ioDispatcher) { connection.api.lyricWorkspace(song.id) }
        if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        if (song.recordingVersion != null && workspace.recordingVersion != song.recordingVersion) {
            throw ApiFailure(Failure.REQUEST, 409, "LYRIC_RESULT_CHANGED")
        }
        return workspace
    }

    suspend fun refreshPublishedLyrics(song: Song): Boolean {
        val connection = currentLyricConnection(song)
        return publishedLyricMutex.withLock {
            if (currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
            val document = readCurrentLyricWorkspace(song, connection).document
            val offlineCopyUpdated = updateOfflineLyrics(connection, song, document)
            lyrics.showPublishedLyrics(connection, song, document)
            offlineCopyUpdated
        }
    }

    suspend fun rescrapeLyrics(song: Song): Boolean =
        savePublishedLyrics(song, refreshCalibrationReference = false) { connection ->
            val workspace = readCurrentLyricWorkspace(song, connection)
            withContext(ioDispatcher) { connection.api.rescrapeLyrics(song.id, workspace) }
        }

    suspend fun searchLyricCandidates(song: Song, query: LyricSearchQuery): LyricCandidateSession {
        val connection = currentLyricConnection(song)
        val ticket = generation()
        val workspace = readCurrentLyricWorkspace(song, connection)
        if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
        val results = withContext(ioDispatcher) { connection.api.searchLyricCandidates(song.id, query) }
        if (!valid(ticket, connection) || currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
        return LyricCandidateSession(song.id, query, workspace, results, ticket)
    }

    suspend fun inspectLyricCandidates(
        song: Song,
        session: LyricCandidateSession,
        candidates: List<LyricCandidate>,
    ): Map<LyricCandidate, Result<LyricCandidatePreview>> {
        val connection = currentLyricConnection(song)
        candidates.forEach { requireLyricCandidateSession(song, session, it, connection) }
        val previews = withContext(ioDispatcher) { connection.api.inspectLyricCandidates(song.id, session.query, candidates) }
        if (currentLyricConnection(song) !== connection || !valid(session.ownerGeneration, connection)) {
            throw ApiFailure(Failure.RETIRED)
        }
        return previews
    }

    suspend fun applyLyricCandidate(
        song: Song,
        session: LyricCandidateSession,
        candidate: LyricCandidate,
    ): Boolean = savePublishedLyrics(song, refreshCalibrationReference = false) { connection ->
        requireLyricCandidateSession(song, session, candidate, connection)
        withContext(ioDispatcher) { connection.api.applyLyricCandidate(song.id, session.workspace, session.query, candidate) }
    }

    private fun requireLyricCandidateSession(
        song: Song,
        session: LyricCandidateSession,
        candidate: LyricCandidate,
        connection: ActiveConnection,
    ) {
        if (!valid(session.ownerGeneration, connection) || session.songId != song.id ||
            (song.recordingVersion != null && session.workspace.recordingVersion != song.recordingVersion) ||
            candidate !in session.results.candidates
        ) throw ApiFailure(Failure.RETIRED)
    }

    suspend fun saveLyricTimeline(song: Song, deltaMs: Int, etag: String): LyricTimelineSave {
        return LyricTimelineSave(savePublishedLyrics(song, refreshCalibrationReference = true) { connection ->
            withContext(ioDispatcher) { connection.api.saveLyricTimeline(song.id, deltaMs, etag) }.document
        })
    }

    private suspend fun savePublishedLyrics(
        song: Song,
        refreshCalibrationReference: Boolean,
        save: suspend (ActiveConnection) -> LyricDocument,
    ): Boolean {
        val connection = currentLyricConnection(song)
        val ticket = generation()
        // A confirmed write must refresh its offline copy even if the player advances.
        val pending = scope.async {
            try {
                publishedLyricMutex.withLock {
                    if (!valid(ticket, connection) || currentLyricConnection(song) !== connection) throw ApiFailure(Failure.RETIRED)
                    val document = save(connection)
                    if (!valid(ticket, connection)) throw ApiFailure(Failure.RETIRED)
                    val offlineCopyUpdated = updateOfflineLyrics(connection, song, document)
                    if (refreshCalibrationReference) lyrics.refreshAfterCalibration(connection, song, document)
                    else lyrics.showPublishedLyrics(connection, song, document)
                    Result.success(offlineCopyUpdated)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        }
        return pending.await().getOrThrow()
    }

    private suspend fun updateOfflineLyrics(connection: ActiveConnection, song: Song, document: LyricDocument): Boolean =
        try {
            lyricRequests?.invalidateCalibratedSong(connection, song.id)
            lyricsCache?.let { cache ->
                withContext(ioDispatcher) {
                    val identity = HistoryIdentity(connection.network.address.origin, connection.auth.account.id).normalized()
                    if (document.isCacheableTerminalLyrics()) {
                        val expectedEpoch = cache.epoch(identity)
                        cache.putIfEpoch(identity, expectedEpoch, song.id, song.recordingVersion, document)
                    } else {
                        cache.remove(identity, song.id)
                    }
                }
            }
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
}
