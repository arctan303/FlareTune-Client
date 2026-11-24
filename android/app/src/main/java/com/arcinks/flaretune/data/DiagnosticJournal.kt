package com.arcinks.flaretune.data

import java.io.File
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.UUID
import javax.net.ssl.SSLException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

internal enum class DiagnosticOperation {
    APP, REFRESH, LOCAL, PLAYLISTS, CATALOG, DETAIL, LISTENING, OFFLINE_PLAYLISTS, OFFLINE_AUDIO,
    INSTANCE, AUTH, ACCOUNT, SONGS, ALBUMS, ARTISTS, PERSONAL_LIBRARY, PLAY_STATS,
    LYRICS, LYRICS_TRANSLATION, LYRICS_TIMELINE, OTHER_API, PLAYBACK, DOWNLOAD, OFFLINE_LYRICS,
}

internal enum class DiagnosticResult {
    STARTED, OK, PARTIAL, OFFLINE, FAILED, CANCELLED, TIMEOUT, DNS, CONNECT, TLS, IO,
    INVALID_RESPONSE, HTTP_ERROR, SESSION_EXPIRED, RETIRED, STORAGE, WAITING, RETRYING,
    SKIPPED, BUFFERING, READY, QUEUED, COMPLETE, NO_SPACE, PAUSED, UNAVAILABLE,
}

/** The only data accepted here are fixed categories, numeric measurements and an app-generated attempt ID. */
internal object DiagnosticEvents {
    internal class Attempt { val id: UUID = UUID.randomUUID() }

    private val attempt = ThreadLocal<Attempt?>()
    @Volatile private var journal: DiagnosticJournal? = null

    fun install(journal: DiagnosticJournal?) { this.journal = journal }
    fun context(value: Attempt? = attempt.get()) = attempt.asContextElement(value)
    fun enabled(): Boolean = journal != null

    fun record(operation: DiagnosticOperation, result: DiagnosticResult, status: Int? = null,
               durationMs: Long? = null, playerCode: Int? = null) {
        journal?.offer(buildString {
            append(System.currentTimeMillis()).append(' ').append(operation.name).append(' ').append(result.name)
            attempt.get()?.let { append(" attempt=").append(it.id) }
            status?.takeIf { it in 100..599 }?.let { append(" http=").append(it) }
            durationMs?.coerceAtLeast(0)?.let { append(" duration_ms=").append(it) }
            playerCode?.let { append(" player_code=").append(it) }
            append('\n')
        })
    }

    fun failure(error: Exception): DiagnosticResult = when (error) {
        is ApiFailure -> when (error.failure) {
            Failure.INVALID_RESPONSE -> DiagnosticResult.INVALID_RESPONSE
            Failure.SESSION_EXPIRED -> DiagnosticResult.SESSION_EXPIRED
            Failure.RETIRED -> DiagnosticResult.RETIRED
            Failure.STORAGE -> DiagnosticResult.STORAGE
            else -> if (error.httpStatus != null) DiagnosticResult.HTTP_ERROR else DiagnosticResult.FAILED
        }
        is SocketTimeoutException -> DiagnosticResult.TIMEOUT
        is UnknownHostException -> DiagnosticResult.DNS
        is ConnectException -> DiagnosticResult.CONNECT
        is SSLException -> DiagnosticResult.TLS
        is IOException -> DiagnosticResult.IO
        else -> DiagnosticResult.FAILED
    }
}

/** Two rotating segments, written off the calling thread. Export snapshots are serialized with writes. */
internal class DiagnosticJournal(
    private val directory: File,
    private val exportDirectory: File,
    scope: CoroutineScope,
    private val segmentBytes: Long = 256L * 1024,
) {
    private val active = directory.resolve("events.txt")
    private val previous = directory.resolve("events.previous.txt")
    private val pending = ArrayDeque<String>()
    private val signal = Channel<Unit>(Channel.CONFLATED)

    init {
        scope.launch(Dispatchers.IO) {
            for (update in signal) flush()
        }
    }

    fun offer(event: String) {
        synchronized(pending) {
            if (pending.size == 128) pending.removeFirst()
            pending.addLast(event)
        }
        signal.trySend(Unit)
    }

    @Synchronized private fun flush() {
        val batch = synchronized(pending) { pending.toList().also { pending.clear() } }
        for (event in batch) runCatching { append(event) }
    }

    private fun append(event: String) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Diagnostic directory unavailable")
        val bytes = event.toByteArray(Charsets.UTF_8)
        if (bytes.size > segmentBytes) return
        if (active.length() + bytes.size > segmentBytes) {
            if (previous.exists() && !previous.delete()) throw IOException("Unable to rotate diagnostics")
            if (!active.renameTo(previous)) throw IOException("Unable to rotate diagnostics")
        }
        active.appendBytes(bytes)
    }

    @Synchronized fun prepareExport(crashReport: File?, versionCode: Int): File? {
        flush()
        if (active.length() == 0L && previous.length() == 0L && crashReport == null) return null
        if (!exportDirectory.isDirectory && !exportDirectory.mkdirs()) throw IOException("Export directory unavailable")
        // Use a per-export filename so repeated shares cannot change a file already handed to a receiver.
        val export = File.createTempFile("flaretune-diagnostics-", ".txt", exportDirectory)
        try {
            export.outputStream().buffered().use { output ->
                output.write("FlareTune diagnostics, version_code=$versionCode\n".toByteArray(Charsets.UTF_8))
                listOf(previous, active, crashReport).filterNotNull().filter(File::isFile).forEach { source ->
                    source.inputStream().use { it.copyTo(output) }
                }
            }
        } catch (failure: IOException) {
            export.delete()
            throw failure
        }
        // Keep recent exports usable by the chooser while bounding the number of cached copies.
        exportDirectory.listFiles { file -> file.name.startsWith("flaretune-diagnostics-") }
            ?.filter { it != export }?.sortedByDescending(File::lastModified)?.drop(2)?.forEach { it.delete() }
        return export
    }
}
