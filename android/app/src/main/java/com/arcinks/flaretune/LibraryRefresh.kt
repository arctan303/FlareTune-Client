package com.arcinks.flaretune

import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticOperation
import com.arcinks.flaretune.data.DiagnosticResult
import com.arcinks.flaretune.ui.LibraryRefreshSection
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.asContextElement
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicReference

/** Tracks existing page loads launched by one explicit, account-scoped refresh. */
internal class LibraryRefresh {
    private val attempt = DiagnosticEvents.Attempt()
    private val jobs = mutableListOf<Pair<LibraryRefreshSection, Job>>()
    private val failed = linkedSetOf<LibraryRefreshSection>()
    private var joined = 0

    fun context() = run.asContextElement(this) + DiagnosticEvents.context(attempt)

    fun launch(scope: CoroutineScope, section: LibraryRefreshSection, block: suspend CoroutineScope.() -> Unit): Job {
        val work = Work()
        return scope.launch(context() + currentWork.asContextElement(work)) {
            val started = System.nanoTime()
            val operation = section.operation()
            DiagnosticEvents.record(operation, DiagnosticResult.STARTED)
            try {
                block()
            } catch (cancelled: CancellationException) {
                work.result.set(DiagnosticResult.CANCELLED)
                throw cancelled
            } finally {
                val result = work.result.get()
                if (result != DiagnosticResult.OK) failed += section
                DiagnosticEvents.record(operation, result, durationMs = (System.nanoTime() - started) / 1_000_000)
            }
        }.also { jobs += section to it }
    }

    fun joinExisting(section: LibraryRefreshSection, job: Job) {
        if (jobs.none { it.second === job }) jobs += section to job
    }

    suspend fun awaitLoads() {
        // Refreshing the playlist summaries can launch a dependent favorites load.
        while (joined < jobs.size) {
            val (section, job) = jobs[joined++]
            job.join()
            if (job.isCancelled) failed += section
        }
    }

    fun failures(): Set<LibraryRefreshSection> = failed.toSet()

    fun report(section: LibraryRefreshSection, succeeded: Boolean) {
        if (!succeeded) failed += section
        DiagnosticEvents.record(section.operation(), if (succeeded) DiagnosticResult.OK else DiagnosticResult.PARTIAL)
    }

    private fun LibraryRefreshSection.operation(): DiagnosticOperation = when (this) {
        LibraryRefreshSection.LOCAL -> DiagnosticOperation.LOCAL
        LibraryRefreshSection.PLAYLISTS -> DiagnosticOperation.PLAYLISTS
        LibraryRefreshSection.CATALOG -> DiagnosticOperation.CATALOG
        LibraryRefreshSection.DETAIL -> DiagnosticOperation.DETAIL
        LibraryRefreshSection.LISTENING -> DiagnosticOperation.LISTENING
        LibraryRefreshSection.OFFLINE_PLAYLISTS -> DiagnosticOperation.OFFLINE_PLAYLISTS
        LibraryRefreshSection.OFFLINE_AUDIO -> DiagnosticOperation.OFFLINE_AUDIO
    }

    private class Work(val result: AtomicReference<DiagnosticResult> = AtomicReference(DiagnosticResult.OK))

    companion object {
        val run = ThreadLocal<LibraryRefresh?>()
        private val currentWork = ThreadLocal<Work?>()

        fun fail(error: Exception? = null) {
            val work = currentWork.get() ?: return
            work.result.compareAndSet(DiagnosticResult.OK, error?.let(DiagnosticEvents::failure) ?: DiagnosticResult.PARTIAL)
        }
    }
}
