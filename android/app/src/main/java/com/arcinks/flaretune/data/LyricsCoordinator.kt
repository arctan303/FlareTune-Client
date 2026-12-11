package com.arcinks.flaretune.data

import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricLine
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.LyricStatus
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.model.canRequestLyricTranslation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Account-isolated local cache for terminal lyric results. */
interface LyricsCache {
    fun epoch(identity: HistoryIdentity): Long = 0L
    fun get(identity: HistoryIdentity, songId: String, recordingVersion: String?): LyricDocument?
    fun put(identity: HistoryIdentity, songId: String, recordingVersion: String?, document: LyricDocument, etag: String? = null)
    fun putIfEpoch(
        identity: HistoryIdentity,
        expectedEpoch: Long,
        songId: String,
        recordingVersion: String?,
        document: LyricDocument,
        etag: String? = null,
        admit: () -> Boolean = { true },
    ): Boolean {
        if (!admit() || epoch(identity) != expectedEpoch) return false
        put(identity, songId, recordingVersion, document, etag)
        return true
    }
    fun remove(identity: HistoryIdentity, songId: String)
    fun clearAccount(identity: HistoryIdentity)
    fun clearAll()
}

fun LyricDocument.isCacheableTerminalLyrics(): Boolean {
    if (instrumental) return true
    return translationState != LyricTranslationStatus.PENDING &&
        translationState != LyricTranslationStatus.FAILED
}

/**
 * Owns one ephemeral lyric result for the current song and authenticated session.
 * The UI receives display state only; result references never leave this owner.
 */
class LyricsCoordinator(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val pollIntervalMs: Long = 3000,
    private val maxPollAttempts: Int = 20,
    private val savedLyrics: suspend (ActiveConnection, Song) -> LyricDocument? = { _, _ -> null },
    private val requests: LyricRequestLane? = null,
    private val lyricsCache: LyricsCache? = requests?.lyricsCache,
) {
    init {
        require(pollIntervalMs >= 0)
        require(maxPollAttempts >= 0)
    }

    private val lock = Any()
    private val mutableState = MutableStateFlow(LyricState())
    val state: StateFlow<LyricState> = mutableState.asStateFlow()
    private var connection: ActiveConnection? = null
    private var song: Song? = null
    private var generation = 0L
    private var positionMs = 0L
    private var resultRef: String? = null
    private var allowRefRefreshForTranslation = false
    private var job: Job? = null

    fun activate(connection: ActiveConnection?, song: Song?) = synchronized(lock) {
        if (connection == null || song == null || !connection.network.isActive ||
            connection.auth.mustChangePassword
        ) {
            clearLocked()
            return@synchronized
        }
        val sameSong = this.song?.id == song.id && this.song?.recordingVersion == song.recordingVersion
        val sameIdentity = sameIdentity(this.connection, connection)
        val sameLanguage = languageKey(this.song?.language) == languageKey(song.language)
        this.song = song
        this.connection = connection
        if (sameSong && sameIdentity && sameLanguage) return@synchronized

        invalidateRequestLocked()
        resultRef = null
        allowRefRefreshForTranslation = false
        if (!sameSong || !sameIdentity) positionMs = 0L
        if (song.language == "instrumental") {
            showInstrumentalLocked(song.id)
        } else {
            mutableState.value = LyricState(songId = song.id, status = LyricStatus.LOADING)
            startLocked(connection, song.id, reference = null, translate = false)
        }
    }

    fun updatePosition(positionMs: Long) = synchronized(lock) {
        val active = connection ?: return@synchronized
        if (!active.network.isActive) {
            clearLocked()
            return@synchronized
        }
        this.positionMs = positionMs.coerceAtLeast(0)
        val current = mutableState.value
        val nextIndex = activeIndex(current)
        if (nextIndex != current.activeLyricIndex) {
            mutableState.value = current.copy(activeLyricIndex = nextIndex)
        }
    }

    fun retry() = synchronized(lock) {
        val active = usableConnectionLocked() ?: return@synchronized
        val currentSong = song ?: return@synchronized
        if (currentSong.language == "instrumental" || mutableState.value.status == LyricStatus.INSTRUMENTAL) {
            showInstrumentalLocked(currentSong.id)
            return@synchronized
        }
        mutableState.value = mutableState.value.copy(
            status = if (mutableState.value.lines.isEmpty()) LyricStatus.LOADING else LyricStatus.READY,
            polling = false,
            notice = null,
        )
        startLocked(active, currentSong.id, reference = resultRef, translate = false, bypassCache = true)
    }

    fun requestTranslation() = synchronized(lock) {
        val active = usableConnectionLocked() ?: return@synchronized
        val currentSong = song ?: return@synchronized
        val current = mutableState.value
        val reference = resultRef
        if (reference == null && !allowRefRefreshForTranslation) return@synchronized
        if (job?.isActive == true || !current.canRequestLyricTranslation) return@synchronized
        startLocked(active, currentSong.id, reference, translate = true, bypassCache = true)
    }

    fun refreshAfterCalibration(active: ActiveConnection, adjustedSong: Song, document: LyricDocument) {
        val owner = identityOf(active)
        val expectedEpoch = lyricsCache?.epoch(owner) ?: 0L
        synchronized(lock) {
            val current = song ?: return@synchronized
            if (!sameIdentity(connection, active) || !active.network.isActive ||
                current.id != adjustedSong.id || current.recordingVersion != adjustedSong.recordingVersion
            ) return@synchronized
            showDocumentLocked(current.id, document, false, allowRefRefresh = true)
            startLocked(active, current.id, reference = null, translate = false, savedCalibration = document, bypassCache = true)
            syncCacheLocked(active, owner, expectedEpoch, adjustedSong, document, generation)
        }
    }

    fun showPublishedLyrics(active: ActiveConnection, target: Song, document: LyricDocument) {
        val owner = identityOf(active)
        val expectedEpoch = lyricsCache?.epoch(owner) ?: 0L
        synchronized(lock) {
            val current = song ?: return@synchronized
            if (!sameIdentity(connection, active) || !active.network.isActive ||
                current.id != target.id || current.recordingVersion != target.recordingVersion
            ) return@synchronized
            invalidateRequestLocked()
            showDocumentLocked(current.id, document, false, allowRefRefresh = true)
            val ticket = generation
            syncCacheLocked(active, owner, expectedEpoch, target, document, ticket)
            if (document.translationState == LyricTranslationStatus.PENDING && resultRef != null) {
                startLocked(active, current.id, reference = resultRef, translate = false, bypassCache = true)
            }
        }
    }

    fun clear() = synchronized(lock) { clearLocked() }

    private fun identityOf(active: ActiveConnection) =
        HistoryIdentity(active.network.address.origin, active.auth.account.id).normalized()

    private fun syncCacheLocked(
        active: ActiveConnection,
        owner: HistoryIdentity,
        expectedEpoch: Long,
        target: Song,
        document: LyricDocument,
        ticket: Long,
    ) {
        val cache = lyricsCache ?: return
        val songId = target.id
        val version = target.recordingVersion
        scope.launch(ioDispatcher) {
            runCatching {
                if (document.isCacheableTerminalLyrics()) {
                    cache.putIfEpoch(owner, expectedEpoch, songId, version, document) {
                        synchronized(lock) { currentLocked(ticket, active, songId) }
                    }
                } else if (synchronized(lock) { currentLocked(ticket, active, songId) }) {
                    cache.remove(owner, songId)
                }
            }
        }
    }

    private fun languageKey(language: String?) = language?.takeUnless { it.isBlank() }

    private fun sameIdentity(left: ActiveConnection?, right: ActiveConnection): Boolean =
        left != null && left.network === right.network &&
            left.auth.account.id == right.auth.account.id &&
            left.auth.csrfToken == right.auth.csrfToken &&
            left.auth.mustChangePassword == right.auth.mustChangePassword

    private fun usableConnectionLocked(): ActiveConnection? {
        val active = connection ?: return null
        if (!active.network.isActive || active.auth.mustChangePassword) {
            clearLocked()
            return null
        }
        return active
    }

    private fun invalidateRequestLocked() {
        generation++
        job?.cancel()
        job = null
    }

    private fun clearLocked() {
        invalidateRequestLocked()
        connection = null
        song = null
        resultRef = null
        allowRefRefreshForTranslation = false
        positionMs = 0L
        mutableState.value = LyricState()
    }

    private fun currentLocked(ticket: Long, expected: ActiveConnection, songId: String): Boolean {
        if (ticket != generation || song?.id != songId || !sameIdentity(connection, expected)) return false
        if (!expected.network.isActive || expected.auth.mustChangePassword) {
            clearLocked()
            return false
        }
        return true
    }

    private fun showInstrumentalLocked(songId: String) {
        resultRef = null
        allowRefRefreshForTranslation = false
        mutableState.value = LyricState(
            songId = songId,
            status = LyricStatus.INSTRUMENTAL,
            lines = listOf(LyricLine("纯音乐，请欣赏", timeSeconds = 0.0)),
            activeLyricIndex = 0,
            translationState = LyricTranslationStatus.NOT_NEEDED,
        )
    }

    private fun activeIndex(current: LyricState): Int {
        if (current.status == LyricStatus.INSTRUMENTAL) return 0
        if (current.status != LyricStatus.READY || current.syncMode == "none") return -1
        val seconds = positionMs.toDouble() / 1000.0
        return current.lines.indexOfLast { line ->
            line.timeSeconds?.let { it.isFinite() && it <= seconds } == true
        }
    }

    private fun startLocked(
        active: ActiveConnection,
        songId: String,
        reference: String?,
        translate: Boolean,
        savedCalibration: LyricDocument? = null,
        bypassCache: Boolean = false,
    ) {
        invalidateRequestLocked()
        val ticket = generation
        mutableState.value = mutableState.value.copy(polling = translate, notice = null)
        // Lazy start installs the owner before an immediate dispatcher can run it.
        val next = scope.launch(start = CoroutineStart.LAZY) {
            try {
                readAndPoll(active, songId, ticket, reference, translate, savedCalibration, bypassCache)
            } finally {
                synchronized(lock) {
                    if (currentLocked(ticket, active, songId)) {
                        mutableState.value = mutableState.value.copy(polling = false)
                        job = null
                    }
                }
            }
        }
        job = next
        next.start()
    }

    private suspend fun readAndPoll(
        active: ActiveConnection,
        songId: String,
        ticket: Long,
        initialReference: String?,
        initialTranslation: Boolean,
        savedCalibration: LyricDocument?,
        bypassCache: Boolean,
    ) {
        var reference = initialReference
        var translate = initialTranslation
        var recoveredReference = false
        var pollAttempts = 0
        var failedGraceAttempts = 0
        var laneWaitAttempts = 0
        val maxFailedGraceChecks = minOf(maxPollAttempts, 4)
        val owner = identityOf(active)
        val cacheEpoch = lyricsCache?.epoch(owner) ?: 0L
        if (!bypassCache && !initialTranslation && initialReference == null && savedCalibration == null) {
            val currentSong = synchronized(lock) { song?.takeIf { currentLocked(ticket, active, songId) } }
            val local = if (currentSong == null) null else try { savedLyrics(active, currentSong) }
                catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
            if (local != null) {
                synchronized(lock) {
                    if (!currentLocked(ticket, active, songId)) return
                    showDocumentLocked(songId, local, false, fromDisk = true, allowRefRefresh = true)
                }
                if (local.isCacheableTerminalLyrics() || !active.network.onlineVerified.value) return
            } else if (currentSong != null && lyricsCache != null) {
                val cached = try {
                    withContext(ioDispatcher) {
                        lyricsCache.get(owner, currentSong.id, currentSong.recordingVersion)
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { null }
                if (cached != null && cached.isCacheableTerminalLyrics()) {
                    synchronized(lock) {
                        if (!currentLocked(ticket, active, songId)) return
                        showDocumentLocked(songId, cached, false, fromDisk = true, allowRefRefresh = true)
                    }
                    return
                }
            }
        }
        while (true) {
            if (!synchronized(lock) { currentLocked(ticket, active, songId) }) return
            val resolvingRefForTranslation = translate && reference == null
            val document = try {
                if (requests != null) requests.read(active, songId, reference, translate = translate && !resolvingRefForTranslation) {
                    synchronized(lock) { currentLocked(ticket, active, songId) }
                } else withContext(ioDispatcher) {
                    // Blocking transports may complete after cancellation. This check
                    // also prevents queued IO work from starting with a retired session.
                    if (!synchronized(lock) { currentLocked(ticket, active, songId) }) {
                        throw CancellationException("Lyric request retired")
                    }
                    if (translate && !resolvingRefForTranslation) active.api.translateLyrics(songId, requireNotNull(reference))
                    else active.api.lyrics(songId, reference)
                }
            } catch (_: LyricLaneBusy) {
                synchronized(lock) {
                    if (!currentLocked(ticket, active, songId)) return
                    val previous = mutableState.value
                    if (laneWaitAttempts >= maxPollAttempts) {
                        mutableState.value = previous.copy(
                            status = if (previous.lines.isEmpty()) LyricStatus.FAILED else LyricStatus.READY,
                            polling = false, notice = ClientNotice.NOT_READY,
                        )
                        return
                    }
                    mutableState.value = previous.copy(polling = true)
                }
                laneWaitAttempts++
                delay(pollIntervalMs)
                continue
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val failure = error as? ApiFailure
                if (!translate && !initialTranslation && reference == null && failure?.failure in setOf(Failure.NETWORK, Failure.NOT_READY)) {
                    val currentSong = synchronized(lock) { song?.takeIf { currentLocked(ticket, active, songId) } }
                    val saved = savedCalibration ?: if (currentSong == null) null else try { savedLyrics(active, currentSong) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { null }
                    if (saved != null) {
                        synchronized(lock) {
                            if (currentLocked(ticket, active, songId)) showDocumentLocked(songId, saved, false, fromDisk = true)
                        }
                        return
                    }
                }
                val retiredReference = failure?.httpStatus == 409 &&
                    failure.code in setOf("LYRIC_RESULT_RETIRED", "LYRIC_RESULT_CHANGED")
                if (reference != null && retiredReference && !recoveredReference) {
                    val stillCurrent = synchronized(lock) {
                        if (!currentLocked(ticket, active, songId)) false
                        else {
                            resultRef = null
                            true
                        }
                    }
                    if (!stillCurrent) return
                    // One fresh chain selection per explicit operation, including its
                    // whole polling window. Repeated 409s cannot form a reload loop.
                    recoveredReference = true
                    reference = null
                    translate = false
                    continue
                }
                val cacheEmptyForSong = synchronized(lock) {
                    if (!currentLocked(ticket, active, songId)) return
                    if (failure?.failure in setOf(Failure.SESSION_EXPIRED, Failure.RETIRED)) {
                        clearLocked()
                        return
                    }
                    val invalidReference = retiredReference ||
                        (failure?.httpStatus == 400 && failure.code == "LYRIC_RESULT_INVALID")
                    if (reference != null && invalidReference) {
                        resultRef = null
                    }
                    if (failure?.httpStatus == 404 && failure.reason == "lyrics_not_found") {
                        resultRef = null
                        allowRefRefreshForTranslation = false
                        mutableState.value = LyricState(songId = songId, status = LyricStatus.EMPTY)
                        song
                    } else {
                        val previous = mutableState.value
                        val translationOperation = initialTranslation ||
                            (reference != null && (previous.translationState == LyricTranslationStatus.PENDING || previous.polling))
                        val keepOriginal = translationOperation && !invalidReference &&
                            previous.status == LyricStatus.READY && previous.lines.isNotEmpty() &&
                            failure?.failure != Failure.FORBIDDEN &&
                            !(failure?.httpStatus == 404 && failure.reason == "song_not_found")
                        mutableState.value = if (keepOriginal) previous.copy(
                            translationState = LyricTranslationStatus.FAILED,
                            polling = false, notice = safeNotice(error),
                        ) else previous.copy(status = LyricStatus.FAILED, activeLyricIndex = -1,
                            polling = false, notice = safeNotice(error))
                        null
                    }
                }
                if (cacheEmptyForSong != null && lyricsCache != null) {
                    withContext(ioDispatcher) {
                        runCatching {
                            lyricsCache.putIfEpoch(
                                identity = owner,
                                expectedEpoch = cacheEpoch,
                                songId = cacheEmptyForSong.id,
                                recordingVersion = cacheEmptyForSong.recordingVersion,
                                document = LyricDocument(translationState = LyricTranslationStatus.UNAVAILABLE),
                            ) {
                                synchronized(lock) { currentLocked(ticket, active, songId) }
                            }
                        }
                    }
                }
                return
            }

            if (resolvingRefForTranslation) {
                val freshRef = document.resultRef?.takeIf { it.isNotBlank() }
                if (!document.instrumental && document.translationSupported && freshRef != null &&
                    document.translationState in setOf(LyricTranslationStatus.IDLE, LyricTranslationStatus.FAILED)
                ) {
                    reference = freshRef
                    continue
                }
            }

            val nextReference = document.resultRef?.takeIf { it.isNotBlank() }
            val pending = !document.instrumental &&
                document.translationState == LyricTranslationStatus.PENDING
            val pendingPoll = pending && nextReference != null && pollAttempts < maxPollAttempts
            val initialFailedGracePoll = !initialTranslation && document.needsFailureGrace(failedGraceAttempts, maxFailedGraceChecks)
            val pollAgain = pendingPoll || initialFailedGracePoll
            val currentSong = synchronized(lock) {
                if (!currentLocked(ticket, active, songId)) return
                showDocumentLocked(songId, document, pollAgain)
                song
            }
            if (!pollAgain) {
                if (currentSong != null && lyricsCache != null) {
                    withContext(ioDispatcher) {
                        runCatching {
                            if (document.isCacheableTerminalLyrics()) {
                                lyricsCache.putIfEpoch(
                                    identity = owner,
                                    expectedEpoch = cacheEpoch,
                                    songId = currentSong.id,
                                    recordingVersion = currentSong.recordingVersion,
                                    document = document,
                                ) {
                                    synchronized(lock) { currentLocked(ticket, active, songId) }
                                }
                            } else if (bypassCache && synchronized(lock) { currentLocked(ticket, active, songId) }) {
                                lyricsCache.remove(owner, currentSong.id)
                            }
                        }
                    }
                }
                return
            }
            delay(pollIntervalMs)
            if (initialFailedGracePoll) failedGraceAttempts++ else pollAttempts++
            reference = nextReference
            translate = false
        }
    }

    private fun showDocumentLocked(
        songId: String,
        document: LyricDocument,
        polling: Boolean,
        fromDisk: Boolean = false,
        allowRefRefresh: Boolean = false,
    ) {
        if (document.instrumental) {
            showInstrumentalLocked(songId)
            return
        }
        resultRef = document.resultRef?.takeIf { it.isNotBlank() }
        allowRefRefreshForTranslation = allowRefRefresh
        val next = LyricState(
            songId = songId,
            status = if (document.lines.isEmpty()) LyricStatus.EMPTY else LyricStatus.READY,
            lines = document.lines.toList(),
            translationState = document.translationState,
            translationSupported = document.translationSupported,
            syncMode = document.syncMode,
            polling = polling,
            notice = if (!fromDisk && document.translationState == LyricTranslationStatus.PENDING && resultRef == null)
                ClientNotice.INVALID_RESPONSE else null,
            translationLanguage = document.translationLanguage,
            translationTargetLanguage = document.translationTargetLanguage,
            interludes = document.interludes.toList(),
        )
        mutableState.value = next.copy(activeLyricIndex = activeIndex(next))
    }

    private fun safeNotice(error: Exception): ClientNotice = when ((error as? ApiFailure)?.failure) {
        Failure.INVALID_URL -> ClientNotice.INVALID_URL
        Failure.NOT_READY -> ClientNotice.NOT_READY
        Failure.NETWORK -> ClientNotice.NETWORK
        Failure.INVALID_LOGIN -> ClientNotice.INVALID_LOGIN
        Failure.SESSION_EXPIRED, Failure.RETIRED -> ClientNotice.SESSION_EXPIRED
        Failure.RATE_LIMITED -> ClientNotice.RATE_LIMITED
        Failure.INVALID_RESPONSE -> ClientNotice.INVALID_RESPONSE
        Failure.STORAGE -> ClientNotice.STORAGE_FAILED
        Failure.FORBIDDEN -> ClientNotice.FORBIDDEN
        else -> ClientNotice.REQUEST_FAILED
    }
}
