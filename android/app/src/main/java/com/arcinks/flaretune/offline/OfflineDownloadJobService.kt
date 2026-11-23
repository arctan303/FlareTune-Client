package com.arcinks.flaretune.offline

import android.app.job.JobParameters
import android.app.job.JobService
import com.arcinks.flaretune.ClientApplication
import com.arcinks.flaretune.data.OfflineSessionVerification
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Handles a Wi-Fi wakeup when Android has reclaimed the app process between download attempts. */
internal class OfflineDownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ClientApplication
        running = scope.launch {
            val retry = try {
                val active = app.connections.restoreLocal()
                when {
                    active == null -> false
                    active.network.onlineVerified.value -> app.offlineMedia.drainInBackground(active)
                    else -> when (app.connections.verifyRestored(active)) {
                        OfflineSessionVerification.VERIFIED -> app.offlineMedia.drainInBackground(active)
                        OfflineSessionVerification.UNREACHABLE -> true
                        else -> false
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) { true }
            jobFinished(params, retry)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
