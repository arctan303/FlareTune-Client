package com.arcinks.flaretune

import com.arcinks.flaretune.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DiagnosticJournalTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun rotationKeepsTheMostRecentEventsWithinTwoSegments() {
        val storage = folder.newFolder("segments")
        val exports = folder.newFolder("rotation-exports")
        val scope = CoroutineScope(SupervisorJob())
        val journal = DiagnosticJournal(storage, exports, scope, segmentBytes = 180)
        try {
            DiagnosticEvents.install(journal)
            repeat(24) { duration -> DiagnosticEvents.record(DiagnosticOperation.PLAYBACK, DiagnosticResult.READY, durationMs = duration.toLong()) }
            val export = requireNotNull(journal.prepareExport(null, 42)).readText()
            assertEquals(2, storage.listFiles()?.size)
            assertTrue(storage.listFiles().orEmpty().sumOf { it.length() } <= 360)
            assertTrue(export.contains("duration_ms=23\n"))
            assertFalse(export.contains("duration_ms=0\n"))
        } finally {
            DiagnosticEvents.install(null)
            scope.cancel()
        }
    }

    @Test fun networkFailureSurvivesReopenWithAttemptAndWithoutRequestOrResponseData() = runBlocking {
        val storage = folder.newFolder("private")
        val exports = folder.newFolder("exports")
        val scope = CoroutineScope(SupervisorJob())
        val journal = DiagnosticJournal(storage, exports, scope)
        try {
            DiagnosticEvents.install(journal)
            val client = OkHttpClient.Builder().addInterceptor { chain ->
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(403).message("private-reason")
                    .body("""{"error":"private_token","lyrics":"private-lyrics"}""".toResponseBody())
                    .addHeader("X-Private", "private-response-header").build()
            }.build()
            val api = FlareTuneApi(SessionNetwork(InstanceAddress.parse("https://private-instance.invalid"), "private-cookie", client))
            val attempt = DiagnosticEvents.Attempt()
            withContext(DiagnosticEvents.context(attempt)) {
                DiagnosticEvents.record(DiagnosticOperation.REFRESH, DiagnosticResult.STARTED)
                val error = runCatching { api.lyrics("private-song-id", "private-result-ref") }.exceptionOrNull()
                assertEquals(403, (error as? ApiFailure)?.httpStatus)
            }
            val first = requireNotNull(journal.prepareExport(null, 42))
            val reopened = DiagnosticJournal(storage, exports, scope)
            val second = requireNotNull(reopened.prepareExport(null, 42))
            assertNotEquals(first, second)
            assertEquals(first.readText(), second.readText())
            val output = second.readText()
            assertTrue(output.contains("REFRESH STARTED attempt=${attempt.id}"))
            assertTrue(output.contains("LYRICS HTTP_ERROR attempt=${attempt.id} http=403 duration_ms="))
            assertFalse(output.contains("private"))
        } finally {
            DiagnosticEvents.install(null)
            scope.cancel()
        }
    }
}
