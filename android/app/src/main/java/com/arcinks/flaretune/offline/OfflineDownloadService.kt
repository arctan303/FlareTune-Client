package com.arcinks.flaretune.offline

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.arcinks.flaretune.ClientApplication
import com.arcinks.flaretune.MainActivity
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.AppLocale
import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticOperation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal data class OfflineDownloadProgress(val token: String, val completed: Int, val total: Int)

/** Provides Android's foreground lifetime to the existing account-bound download worker. */
internal class OfflineDownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val media get() = (application as ClientApplication).offlineMedia
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private var observer: Job? = null
    private var token: String? = null
    private var lastStartId = 0

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val requested = intent?.getStringExtra(EXTRA_TOKEN)
        when (intent?.action) {
            START -> startDownloads(requested)
            PAUSE, CANCEL -> if (requested != null && requested == token && media.downloadProgress.value?.token == requested) {
                scope.launch {
                    try {
                        media.controlForegroundDownloads(requested, cancel = intent.action == CANCEL)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        DiagnosticEvents.record(DiagnosticOperation.LOCAL, DiagnosticEvents.failure(error))
                    }
                    stopIfIdle()
                }
            } else stopIfIdle()
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    private fun startDownloads(requested: String?) {
        val progress = media.downloadProgress.value?.takeIf { it.token == requested }
        if (progress == null && token != null) {
            stopIfIdle()
            return
        }
        try {
            val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
            ServiceCompat.startForeground(this, ID, notification(progress), type)
        } catch (_: IllegalStateException) {
            requested?.let(media::releaseForegroundDownloads)
            stopSelfResult(lastStartId)
            return
        } catch (_: SecurityException) {
            requested?.let(media::releaseForegroundDownloads)
            stopSelfResult(lastStartId)
            return
        }
        if (progress == null || !media.activateForegroundDownloads(progress.token)) {
            stopIfIdle()
            return
        }
        token = progress.token
        observer?.cancel()
        observer = scope.launch {
            media.downloadProgress.collect { next ->
                if (next?.token != progress.token) {
                    stopIfIdle()
                    return@collect
                }
                if (Build.VERSION.SDK_INT < 33 ||
                    ContextCompat.checkSelfPermission(this@OfflineDownloadService, Manifest.permission.POST_NOTIFICATIONS) ==
                    PackageManager.PERMISSION_GRANTED
                ) notifications.notify(ID, notification(next))
            }
        }
    }

    private fun stopIfIdle() {
        if (media.downloadProgress.value == null && stopSelfResult(lastStartId)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        token?.let(media::releaseForegroundDownloads)
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        token?.let(media::releaseForegroundDownloads)
        super.onDestroy()
    }

    private fun notification(progress: OfflineDownloadProgress?): Notification {
        val localized = AppLocale.wrap(this)
        val title = localized.getString(R.string.ft_offline_downloaded)
        if (Build.VERSION.SDK_INT >= 26 && notifications.getNotificationChannel(CHANNEL) == null) {
            notifications.createNotificationChannel(NotificationChannel(CHANNEL, title, NotificationManager.IMPORTANCE_LOW))
        }
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply {
                if (progress != null) {
                    setContentText(localized.getString(R.string.ft_download_progress, progress.completed, progress.total))
                    setProgress(progress.total, progress.completed, false)
                    addAction(0, localized.getString(R.string.ft_pause), action(PAUSE, progress.token))
                    addAction(0, localized.getString(R.string.ft_cancel), action(CANCEL, progress.token))
                }
            }
            .build()
    }

    private fun action(action: String, token: String): PendingIntent = PendingIntent.getService(
        this, 0,
        Intent(this, OfflineDownloadService::class.java).setAction(action).putExtra(EXTRA_TOKEN, token)
            // PendingIntent equality ignores extras. Old buttons must retain their old token.
            .setData(Uri.fromParts("flaretune-download", token, null)),
        PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        private const val START = "startOfflineDownloads"
        private const val PAUSE = "pauseOfflineDownloads"
        private const val CANCEL = "cancelOfflineDownloads"
        private const val EXTRA_TOKEN = "downloadBatch"
        private const val CHANNEL = "offline-downloads"
        private const val ID = 61

        fun start(context: Context, token: String): Boolean = try {
            val intent = Intent(context, OfflineDownloadService::class.java).setAction(START).putExtra(EXTRA_TOKEN, token)
            ContextCompat.startForegroundService(context, intent)
            true
        } catch (_: IllegalStateException) {
            false
        } catch (_: SecurityException) {
            false
        }
    }
}
