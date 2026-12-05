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
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** Handles a Wi-Fi wakeup when Android has reclaimed the app process between download attempts. */
internal class OfflineDownloadJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val app = application as ClientApplication
        running?.cancel()
        running = scope.launch {
            val retry = try {
                if (!app.offlineMedia.backgroundNetworkAvailable()) true
                else {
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
                }
            } catch (cancelled: CancellationException) {
                // The account binding can retire just the transfer while this OS job is still active.
                currentCoroutineContext().ensureActive()
                false
            } catch (_: Exception) { true }
            if (retry && params.extras.getBoolean(JOB_ALLOW_MOBILE) && !app.offlineMedia.backgroundNetworkAvailable() &&
                app.offlineMedia.revertExpiredMobileJob()) return@launch
            running = null
            app.offlineMedia.finishBackgroundAttempt(retry) { jobFinished(params, it) }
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
