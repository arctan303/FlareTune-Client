package com.arcinks.flaretune

import com.arcinks.flaretune.data.CrashJournal
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CrashJournalTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun exportsBoundedRecentFramesWithOnlyFixedFields() {
        val storage = folder.newFolder("private")
        val shares = folder.newFolder("exports")
        val journal = CrashJournal(storage, shares)
        assertFalse(journal.available())
        assertNull(journal.prepareExport())
        repeat(15) { line ->
            val error = IllegalStateException("Cookie=secret csrf=secret account=private-account https://media.invalid/lyrics.txt")
            error.stackTrace = arrayOf(
                StackTraceElement("com.arcinks.flaretune.playback.PlaybackService", "prepareMedia", "private-lyrics.txt", line),
                StackTraceElement("other.user.AccountName", "privateKey", "app.kt", line),
            )
            journal.record(error)
        }
        assertTrue(journal.available())
        val exported = requireNotNull(CrashJournal(storage, shares).prepareExport())
        val text = exported.readText()
        assertTrue(text.contains("category=illegal_state"))
        val frames = text.lineSequence().filter { it.contains("#prepareMedia:") }.toList()
        assertEquals((14 downTo 5).map { "com.arcinks.flaretune.playback.PlaybackService#prepareMedia:$it" }, frames)
        assertEquals(10, text.lineSequence().count { it.startsWith("[flaretune-crash]") })
        for (privateText in listOf("Cookie", "csrf", "private-account", "https://", "private-lyrics", "AccountName")) {
            assertFalse(text.contains(privateText))
        }
        assertTrue(exported.length() <= 1024 * 1024)
    }
}
