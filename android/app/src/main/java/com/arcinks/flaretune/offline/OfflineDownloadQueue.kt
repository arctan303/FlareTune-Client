package com.arcinks.flaretune.offline

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.arcinks.flaretune.data.ActiveConnection
import com.arcinks.flaretune.data.ApiFailure
import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticOperation
import com.arcinks.flaretune.data.DiagnosticResult
import com.arcinks.flaretune.data.Failure
import com.arcinks.flaretune.data.LyricLaneBusy
import com.arcinks.flaretune.data.LyricRequestLane
import com.arcinks.flaretune.data.needsFailureGrace
import com.arcinks.flaretune.model.LyricDocument
import com.arcinks.flaretune.model.LyricTranslationStatus
import com.arcinks.flaretune.model.Song
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.Request
import okhttp3.Response
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest

internal val OfflineDownloadStatus.runnable: Boolean get() = this == OfflineDownloadStatus.QUEUED || this == OfflineDownloadStatus.DOWNLOADING
internal val OfflineLyricsStatus.runnable: Boolean get() = this == OfflineLyricsStatus.QUEUED || this == OfflineLyricsStatus.PENDING

/** Audio and lyrics advance independently. Two audio workers share the account queue; lyrics stay serial. */
@OptIn(UnstableApi::class)
internal class OfflineDownloadQueue(private val requests: LyricRequestLane? = null) {
    private val worker = Mutex()

    suspend fun run(
        connection: ActiveConnection,
        canContinue: (Boolean) -> Boolean,
        read: () -> List<DownloadRecord>,
        replace: (DownloadRecord, DownloadRecord) -> Boolean,
        replaceVersion: (DownloadRecord, Song) -> Boolean,
        preparePartial: (DownloadRecord, String) -> File?,
        openPartial: (DownloadRecord, File, Boolean) -> FileOutputStream?,
        promote: (String, () -> FileOutputStream?, () -> Boolean) -> Boolean,
        finalize: (DownloadRecord, File, Long) -> Boolean,
        saveCover: suspend (String?) -> Unit,
        changed: () -> Unit,
    ) = worker.withLock {
        coroutineScope {
            val audioClaims = mutableSetOf<String>()
            val deferredAudio = mutableSetOf<String>()
            repeat(2) {
                launch {
                    while (true) {
                        val candidate = synchronized(audioClaims) {
                            read().firstOrNull {
                                it.status.runnable && it.song.id !in audioClaims && it.song.id !in deferredAudio &&
                                    canContinue(it.mobileOnce)
                            }?.also { audioClaims.add(it.song.id) }
                        } ?: break
                        try {
                            fun current() = read().firstOrNull { it.song.id == candidate.song.id }
                            val loading = candidate.copy(status = OfflineDownloadStatus.DOWNLOADING)
                            if (candidate != loading && !replace(candidate, loading)) continue
                            val transferStarted = System.nanoTime()
                            DiagnosticEvents.record(DiagnosticOperation.DOWNLOAD, DiagnosticResult.STARTED)
                            var expectedVersion = candidate.song.recordingVersion
                            fun mayTransfer(): Boolean = current()?.let {
                                it.intentId == candidate.intentId && it.song.recordingVersion == expectedVersion &&
                                    it.status == OfflineDownloadStatus.DOWNLOADING && canContinue(it.mobileOnce)
                            } == true
                            val status = try {
                                if (!mayTransfer()) throw TransferInterrupted()
                                val song = resolveDownload(connection, loading.song)
                                currentCoroutineContext().ensureActive()
                                val key = requireNotNull(OfflineMediaRepository.mediaKey(song))
                                val latest = current()?.takeIf { it.intentId == candidate.intentId &&
                                    it.song.recordingVersion == expectedVersion && it.status == OfflineDownloadStatus.DOWNLOADING }
                                    ?: throw TransferInterrupted()
                                if (expectedVersion != null && song.recordingVersion != expectedVersion) {
                                    if (replaceVersion(latest, song)) continue
                                    throw TransferInterrupted()
                                }
                                val resolved = latest.copy(song = song)
                                if (resolved != latest && !replace(latest, resolved)) throw TransferInterrupted()
                                expectedVersion = song.recordingVersion
                                if (!mayTransfer()) throw TransferInterrupted()
                                val pending = preparePartial(resolved, key) ?: throw TransferInterrupted()
                                fun open(append: Boolean) = openPartial(resolved, pending, append)
                                val knownSize = song.audioSizeBytes
                                if (knownSize != null) {
                                    if (pending.length() > knownSize) pending.delete()
                                    if ((knownSize - pending.length()) > requireNotNull(pending.parentFile).immediatelyUsableBytes()) throw InsufficientSpace()
                                }
                                val completedBytes = if (knownSize != null && pending.length() == knownSize) {
                                    knownSize
                                } else if (knownSize != null && promote(key, { open(false) }, ::mayTransfer)) {
                                    knownSize
                                } else {
                                    transfer(connection, song, pending, ::open, ::mayTransfer, changed)
                                }
                                if (!mayTransfer()) throw TransferInterrupted()
                                if (completedBytes <= 0 || pending.length() != completedBytes) throw IOException("Incomplete media")
                                val sha = song.audioSha256
                                if (sha != null && !matchesSha256(pending, sha)) {
                                    pending.delete()
                                    throw IOException("Invalid media digest")
                                }
                                if (!finalize(resolved, pending, completedBytes)) throw TransferInterrupted()
                                saveCover(song.coverUrl)
                                OfflineDownloadStatus.COMPLETE
                            } catch (cancelled: CancellationException) {
                                DiagnosticEvents.record(DiagnosticOperation.DOWNLOAD, DiagnosticResult.CANCELLED)
                                current()?.takeIf {
                                    it.intentId == candidate.intentId && it.song.recordingVersion == expectedVersion &&
                                        it.status == OfflineDownloadStatus.DOWNLOADING
                                }?.let { replace(it, it.copy(status = OfflineDownloadStatus.QUEUED)) }
                                throw cancelled
                            } catch (_: InsufficientSpace) {
                                OfflineDownloadStatus.NO_SPACE
                            } catch (_: TransferInterrupted) {
                                OfflineDownloadStatus.QUEUED
                            } catch (error: Exception) {
                                DiagnosticEvents.record(DiagnosticOperation.DOWNLOAD, DiagnosticEvents.failure(error),
                                    status = (error as? ApiFailure)?.httpStatus)
                                if (mayTransfer()) OfflineDownloadStatus.FAILED else OfflineDownloadStatus.QUEUED
                            }
                            val outcome = when (status) {
                                OfflineDownloadStatus.COMPLETE -> DiagnosticResult.COMPLETE
                                OfflineDownloadStatus.NO_SPACE -> DiagnosticResult.NO_SPACE
                                OfflineDownloadStatus.FAILED -> DiagnosticResult.FAILED
                                else -> DiagnosticResult.QUEUED
                            }
                            DiagnosticEvents.record(DiagnosticOperation.DOWNLOAD, outcome,
                                durationMs = (System.nanoTime() - transferStarted) / 1_000_000)
                            val latest = current()
                            if (latest != null && latest.intentId == candidate.intentId &&
                                latest.song.recordingVersion == expectedVersion && latest.status == OfflineDownloadStatus.DOWNLOADING) {
                                replace(latest, latest.copy(status = status))
                            }
                            if (status == OfflineDownloadStatus.QUEUED) {
                                // An interrupted transfer's replacement belongs to the next drain.
                                synchronized(audioClaims) { deferredAudio.add(candidate.song.id) }
                                break
                            }
                        } finally {
                            synchronized(audioClaims) { audioClaims.remove(candidate.song.id) }
                        }
                    }
                }
            }
            launch {
                while (true) {
                    val candidate = read().firstOrNull { it.lyricsStatus.runnable || it.lyricsStatus == OfflineLyricsStatus.PAUSED } ?: break
                    if (!candidate.lyricsStatus.runnable || !canContinue(candidate.mobileOnce)) break
                    if (!lyrics(connection, candidate, canContinue, read, replace)) break
                }
            }
        }
    }

    fun actionable(records: Collection<DownloadRecord>, canContinue: (Boolean) -> Boolean): Boolean =
        records.any { it.status.runnable && canContinue(it.mobileOnce) } || records.firstOrNull {
            it.lyricsStatus.runnable || it.lyricsStatus == OfflineLyricsStatus.PAUSED
        }?.let { it.lyricsStatus.runnable && canContinue(it.mobileOnce) } == true

    private fun resolveDownload(connection: ActiveConnection, target: Song): Song {
        val song = connection.api.song(target.id)
        if (song.id != target.id || !OfflineMediaRepository.supportsOffline(song) ||
            !OfflineMediaRepository.isManagedAudioUrl(connection, song.audioUrl) ||
            OfflineMediaRepository.mediaKey(song) == null
        ) throw IOException("Invalid media")
        return song
    }

    private fun mediaRequest(connection: ActiveConnection, url: String, version: String?): Request.Builder = Request.Builder().url(url)
        .header("X-FlareTune-Expected-Account", connection.auth.account.id).header("Accept-Encoding", "identity").apply {
            version?.let { header("If-Match", ifMatchHeader(it)) }
        }

    private suspend fun transfer(
        connection: ActiveConnection,
        song: Song,
        pending: File,
        open: (Boolean) -> FileOutputStream?,
        permitted: () -> Boolean,
        changed: () -> Unit,
    ): Long {
        val knownBytes = song.audioSizeBytes
        val offset = if (knownBytes != null) pending.length() else 0L
        if (knownBytes == null && pending.exists()) pending.delete()
        val version = requireNotNull(song.recordingVersion)
        val request = mediaRequest(connection, song.audioUrl, version).apply {
            if (offset > 0) header("Range", "bytes=$offset-")
        }.build()
        val coroutine = currentCoroutineContext()
        return connection.network.apiClient.newCall(request).executeCancellable { response ->
            val (responseOffset, expectedTotal) = verifyResponseDetails(response, version, offset, knownBytes)
            val input = response.body?.byteStream() ?: throw IOException("Missing media body")
            (open(responseOffset > 0) ?: throw TransferInterrupted()).use { out ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var written = responseOffset
                var lastReport = written
                while (written < expectedTotal) {
                    coroutine.ensureActive()
                    if (!permitted()) throw TransferInterrupted()
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), expectedTotal - written).toInt())
                    if (count == -1) throw IOException("Truncated download")
                    coroutine.ensureActive()
                    if (!permitted()) throw TransferInterrupted()
                    out.write(buffer, 0, count)
                    written += count
                    if (written - lastReport >= 256 * 1024) {
                        changed()
                        lastReport = written
                    }
                }
                if (input.read() != -1) {
                    out.channel.truncate(responseOffset)
                    throw IOException("Invalid media length")
                }
                out.fd.sync()
                expectedTotal
            }
        }
    }

    internal fun verifyResponse(response: Response, version: String, offset: Long, bytes: Long): Long =
        verifyResponseDetails(response, version, offset, bytes).first

    private fun verifyResponseDetails(response: Response, version: String, offset: Long, bytes: Long?): Pair<Long, Long> {
        if (!etagMatches(response.header("ETag"), version)) throw IOException("Media version changed")
        val contentLength = response.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }
        if (bytes == null) {
            if (response.code == 200 && contentLength != null) return 0L to contentLength
            throw IOException("Invalid media range")
        }
        if (response.code == 200 && contentLength == bytes) return 0L to bytes
        if (response.code == 206 && offset in 1..<bytes &&
            response.header("Content-Range") == "bytes $offset-${bytes - 1}/$bytes" &&
            contentLength == bytes - offset) return offset to bytes
        throw IOException("Invalid media range")
    }

    fun copyCache(source: DataSource, key: String, expectedSize: Long,
        open: () -> FileOutputStream?, permitted: () -> Boolean): Boolean {
        return try {
            val spec = DataSpec.Builder().setUri(Uri.parse(key)).setKey(key).setLength(expectedSize).build()
            source.open(spec)
            (open() ?: throw TransferInterrupted()).use { out ->
                val buffer = ByteArray(COPY_BUFFER_SIZE)
                var remaining = expectedSize
                while (remaining > 0) {
                    if (!permitted()) throw TransferInterrupted()
                    val read = source.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                    if (read == C.RESULT_END_OF_INPUT) throw IOException("Cache is incomplete")
                    out.write(buffer, 0, read)
                    remaining -= read
                }
                out.fd.sync()
            }
            permitted()
        } catch (_: IOException) { false }
        finally {
            runCatching { source.close() }
        }
    }

    private suspend fun matchesSha256(file: File, expected: String): Boolean {
        val digest = MessageDigest.getInstance("SHA-256")
        val coroutine = currentCoroutineContext()
        file.inputStream().use { input ->
            val buffer = ByteArray(COPY_BUFFER_SIZE)
            while (true) {
                coroutine.ensureActive()
                val count = input.read(buffer)
                if (count == -1) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }.equals(expected, true)
    }

    private suspend fun lyrics(
        connection: ActiveConnection,
        first: DownloadRecord,
        canContinue: (Boolean) -> Boolean,
        read: () -> List<DownloadRecord>,
        replace: (DownloadRecord, DownloadRecord) -> Boolean,
    ): Boolean {
        var recoveredReference = false
        var retryFresh = false
        var graceAttempts = 0
        repeat(MAX_POLLS + 1) { attempt ->
            currentCoroutineContext().ensureActive()
            val current = read().firstOrNull { it.intentId == first.intentId && it.lyricsStatus.runnable } ?: return true
            if (!canContinue(current.mobileOnce)) return false
            val reference = if (retryFresh) null else current.lyricsReference
            retryFresh = false
            val document = try {
                if (current.song.language == "instrumental") LyricDocument(instrumental = true,
                    translationState = LyricTranslationStatus.NOT_NEEDED)
                else if (requests == null) connection.api.lyrics(current.song.id, reference)
                else requests.read(connection, current.song.id, reference) {
                    read().any { it.intentId == current.intentId && it.lyricsStatus.runnable && canContinue(it.mobileOnce) }
                }
            } catch (_: LyricLaneBusy) {
                if (attempt == MAX_POLLS) {
                    updateLyrics(read, replace, current, OfflineLyricsStatus.PAUSED, reference, null)
                    return false
                }
                delay(POLL_INTERVAL_MS)
                return@repeat
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: ApiFailure) {
                if (!canContinue(current.mobileOnce) || error.failure in setOf(Failure.NETWORK, Failure.RETIRED, Failure.SESSION_EXPIRED, Failure.NOT_READY)) return false
                if (!recoveredReference && reference != null && error.httpStatus == 409 &&
                    error.code in setOf("LYRIC_RESULT_RETIRED", "LYRIC_RESULT_CHANGED")) {
                    recoveredReference = true
                    retryFresh = true
                    return@repeat
                }
                if (error.httpStatus == 404 && error.reason == "lyrics_not_found") LyricDocument()
                else {
                    updateLyrics(read, replace, current, OfflineLyricsStatus.FAILED, null, null)
                    return true
                }
            } catch (_: Exception) {
                updateLyrics(read, replace, current, OfflineLyricsStatus.FAILED, null, null)
                return true
            }
            if (!canContinue(current.mobileOnce)) return false
            val nextReference = document.resultRef ?: reference
            val grace = document.needsFailureGrace(graceAttempts)
            if (grace) graceAttempts++
            val pending = document.translationState == LyricTranslationStatus.PENDING || grace
            val status = when {
                !pending -> OfflineLyricsStatus.COMPLETE
                attempt == MAX_POLLS -> OfflineLyricsStatus.PAUSED
                else -> OfflineLyricsStatus.PENDING
            }
            if (!updateLyrics(read, replace, current, status, nextReference, document)) return true
            if (!pending) return true
            if (status == OfflineLyricsStatus.PAUSED) return false
            delay(POLL_INTERVAL_MS)
        }
        return false
    }

    private fun updateLyrics(
        read: () -> List<DownloadRecord>, replace: (DownloadRecord, DownloadRecord) -> Boolean,
        expected: DownloadRecord, status: OfflineLyricsStatus, reference: String?, document: LyricDocument?,
    ): Boolean {
        repeat(3) {
            val latest = read().firstOrNull { it.intentId == expected.intentId && it.lyricsStatus.runnable } ?: return false
            if (expected.song.recordingVersion != null && latest.song.recordingVersion != expected.song.recordingVersion) return false
            if (latest.lyricsReference != expected.lyricsReference || latest.lyrics != expected.lyrics ||
                latest.lyricsStatus != expected.lyricsStatus
            ) return false
            val after = latest.copy(lyricsStatus = status, lyricsReference = reference,
                lyrics = document?.takeIf { it.instrumental || it.lines.isNotEmpty() || status == OfflineLyricsStatus.COMPLETE }
                    ?.copy(resultRef = null) ?: latest.lyrics)
            if (latest == after) return true
            if (replace(latest, after)) {
                if (latest.lyricsStatus != status) {
                    val outcome = when (status) {
                        OfflineLyricsStatus.COMPLETE -> DiagnosticResult.COMPLETE
                        OfflineLyricsStatus.PENDING -> DiagnosticResult.WAITING
                        OfflineLyricsStatus.FAILED -> DiagnosticResult.FAILED
                        OfflineLyricsStatus.PAUSED -> DiagnosticResult.PAUSED
                        OfflineLyricsStatus.QUEUED -> DiagnosticResult.QUEUED
                    }
                    DiagnosticEvents.record(DiagnosticOperation.OFFLINE_LYRICS, outcome)
                }
                return true
            }
        }
        return false
    }

    private class TransferInterrupted : IOException()
    private class InsufficientSpace : IOException()

    companion object {
        private const val COPY_BUFFER_SIZE = 64 * 1024
        private const val MAX_POLLS = 20
        private const val POLL_INTERVAL_MS = 3_000L
    }
}

/** Keep close and file writes within the worker while cancelling a blocked socket as soon as its job stops. */
internal suspend fun <T> Call.executeCancellable(block: (Response) -> T): T = coroutineScope {
    val abort = launch(start = CoroutineStart.UNDISPATCHED) {
        try { awaitCancellation() } finally { this@executeCancellable.cancel() }
    }
    try {
        ensureActive()
        execute().use(block)
    } catch (error: IOException) {
        ensureActive()
        throw error
    } finally {
        abort.cancel()
    }
}
