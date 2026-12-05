package com.arcinks.flaretune.data

import java.io.File
import java.io.IOException

/** Records fixed diagnostic fields and app code frames, with no exception messages or thread names. */
internal class CrashJournal(directory: File, private val exportDirectory: File) {
    private val journal = directory.resolve("journal.txt")

    fun install() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, failure ->
            try { record(failure) } catch (_: Throwable) {
                // A full disk or memory failure must never interrupt the platform crash handler.
            } finally {
                previous?.uncaughtException(thread, failure)
            }
        }
    }

    fun available() = journal.length() > 0L

    @Synchronized fun record(failure: Throwable) {
        val entry = buildString {
            append("[flaretune-crash] time_ms=").append(System.currentTimeMillis())
            append(" category=").append(category(failure)).append('\n')
            failure.stackTrace.asSequence().filter { frame ->
                frame.className.startsWith("com.arcinks.flaretune.") && SAFE_NAME.matches(frame.className) &&
                    SAFE_NAME.matches(frame.methodName)
            }.take(32).forEach { frame ->
                append(frame.className).append('#').append(frame.methodName).append(':').append(frame.lineNumber).append('\n')
            }
        }
        val saved = readBounded().split(ENTRY_PREFIX).filter(String::isNotBlank).map { ENTRY_PREFIX + it }
        val text = (listOf(entry) + saved).take(10).joinToString("").take(MAX_BYTES)
        journal.writeAtomically(text.toByteArray(Charsets.UTF_8))
    }

    @Synchronized fun prepareExport(): File? {
        val text = readBounded().takeIf(String::isNotBlank) ?: return null
        if (!exportDirectory.isDirectory && !exportDirectory.mkdirs()) throw IOException("Export directory unavailable")
        return exportDirectory.resolve("flaretune-crash-log.txt").also { it.writeText(text) }
    }

    private fun readBounded(): String = try {
        journal.inputStream().use { input ->
            val bytes = ByteArray(MAX_BYTES)
            var length = 0
            while (length < bytes.size) {
                val count = input.read(bytes, length, bytes.size - length)
                if (count < 0) break
                length += count
            }
            String(bytes, 0, length, Charsets.UTF_8)
        }
    } catch (_: java.io.FileNotFoundException) { "" }

    private fun category(failure: Throwable): String = when (failure) {
        is OutOfMemoryError -> "out_of_memory"
        is SecurityException -> "security"
        is IOException -> "io"
        is IllegalArgumentException -> "invalid_argument"
        is IllegalStateException -> "illegal_state"
        is Error -> "fatal"
        is RuntimeException -> "runtime"
        else -> "other"
    }

    companion object {
        private const val ENTRY_PREFIX = "[flaretune-crash]"
        private const val MAX_BYTES = 1024 * 1024
        private val SAFE_NAME = Regex("[A-Za-z0-9_.$]{1,240}")
    }
}
