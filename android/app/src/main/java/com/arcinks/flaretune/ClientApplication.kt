package com.arcinks.flaretune

import android.app.Application
import android.content.ClipData
import android.content.Intent
import androidx.core.content.FileProvider
import com.arcinks.flaretune.data.AndroidCoverImageProcessor
import com.arcinks.flaretune.data.AndroidListeningLocalStorage
import com.arcinks.flaretune.data.AndroidPlaybackHistoryStore
import com.arcinks.flaretune.data.AndroidPlaybackQueueStore
import com.arcinks.flaretune.data.AndroidSessionStore
import com.arcinks.flaretune.data.AndroidTranslationPreferences
import com.arcinks.flaretune.data.AndroidAppUpdateInstaller
import com.arcinks.flaretune.data.ConnectionManager
import com.arcinks.flaretune.data.DiagnosticEvents
import com.arcinks.flaretune.data.DiagnosticJournal
import com.arcinks.flaretune.data.DiagnosticOperation
import com.arcinks.flaretune.data.DiagnosticResult
import com.arcinks.flaretune.data.GitHubAppUpdateRepository
import com.arcinks.flaretune.data.LyricsDiagnostics
import com.arcinks.flaretune.data.PlaybackHistoryRepository
import com.arcinks.flaretune.data.PlaybackQueueRepository
import com.arcinks.flaretune.playback.PlaybackRuntime
import com.arcinks.flaretune.data.OfflineSessionVerification
import com.arcinks.flaretune.offline.OfflineMediaRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ClientApplication : Application() {
    // Applied before anything resolves resources so a saved interface language wins over the device locale.
    override fun attachBaseContext(base: android.content.Context) {
        super.attachBaseContext(com.arcinks.flaretune.data.AppLocale.wrap(base))
    }

    override fun onCreate() {
        super.onCreate()
        crashJournal.install()
        DiagnosticEvents.install(diagnosticJournal)
        DiagnosticEvents.record(DiagnosticOperation.APP, DiagnosticResult.STARTED)
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            LyricsDiagnostics.install { android.util.Log.d("FlareTuneLyrics", it) }
        } else LyricsDiagnostics.install(null)
        scope.launch(Dispatchers.IO) {
            com.arcinks.flaretune.data.AppLocale.syncWithSystem(this@ClientApplication)
            translationPreferences.prewarm()
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val offlineMedia by lazy { OfflineMediaRepository(this) }
    internal val crashJournal by lazy { com.arcinks.flaretune.data.CrashJournal(noBackupFilesDir.resolve("crash_journal"), cacheDir.resolve("crash_export")) }
    private val diagnosticJournal by lazy {
        DiagnosticJournal(noBackupFilesDir.resolve("diagnostics"), cacheDir.resolve("crash_export"), scope)
    }

    internal suspend fun shareCrashLogs(): Boolean {
        val file = withContext(Dispatchers.IO) {
            diagnosticJournal.prepareExport(crashJournal.prepareExport(), BuildConfig.VERSION_CODE)
        } ?: return false
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).apply { clipData = ClipData.newRawUri("FlareTune diagnostics", uri) }
        startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        return true
    }
    val connections by lazy {
        ConnectionManager(AndroidSessionStore(this), onOfflineAccountRevoked = offlineMedia::revoke, enableOfflineRecovery = true).also { manager ->
            // Register when the real application first needs a session, independently of any Activity.
            scope.launch { manager.invalidations.collect { if (manager.current == null) playbackRuntime.clear() } }
            scope.launch {
                combine(
                    manager.activeConnections,
                    manager.verificationRequests,
                    manager.verificationEpochs,
                    offlineMedia.networkAvailable,
                ) { active, _, _, connected ->
                    active to connected
                }.collectLatest { (active, connected) ->
                    if (active == null || !connected || active.auth.mustChangePassword) return@collectLatest
                    var wait = 5_000L
                    while (manager.current === active && active.network.isActive) {
                        val verdict = try { manager.verifyRestored(active) }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { OfflineSessionVerification.UNREACHABLE }
                        if (verdict == OfflineSessionVerification.VERIFIED) {
                            playEvents.flush()
                            break
                        }
                        if (verdict != OfflineSessionVerification.UNREACHABLE) break
                        delay(maxOf(wait, active.network.quotaRetryAfterMs() ?: 0L))
                        wait = (wait * 2).coerceAtMost(120_000L)
                    }
                }
            }
        }
    }
    val systemMediaFavorites by lazy { com.arcinks.flaretune.data.SystemMediaFavoriteChanges() }
    val coverImageProcessor by lazy { com.arcinks.flaretune.data.AndroidCoverImageProcessor(this) }
    val translationPreferences by lazy { AndroidTranslationPreferences(this) }
    val history by lazy { PlaybackHistoryRepository(AndroidPlaybackHistoryStore(this), scope) }
    val queueRepository by lazy { PlaybackQueueRepository(AndroidPlaybackQueueStore(this), scope) }
    private val listeningLocalStorage by lazy { com.arcinks.flaretune.data.AndroidListeningLocalStorage(this) }
    val searchHistoryStore by lazy { com.arcinks.flaretune.data.SearchHistoryStore(listeningLocalStorage) }
    val discoveryCache by lazy { com.arcinks.flaretune.data.DiscoveryCache(listeningLocalStorage) }
    val playEvents by lazy { com.arcinks.flaretune.data.PlayEventRepository(com.arcinks.flaretune.data.JsonPlayEventStore(listeningLocalStorage), scope) }
    val playlistPreferences by lazy { com.arcinks.flaretune.data.JsonPlaylistPreferencesStore(listeningLocalStorage) }
    val listeningPreferences by lazy { com.arcinks.flaretune.data.JsonListeningPreferencesStore(listeningLocalStorage) }
    val historyExtras by lazy { com.arcinks.flaretune.data.ListeningHistoryExtrasRepository(com.arcinks.flaretune.data.JsonListeningHistoryExtrasStore(listeningLocalStorage), scope) }
    val playbackCheckpointStore by lazy { com.arcinks.flaretune.data.JsonPlaybackCheckpointStore(listeningLocalStorage) }
    val appUpdater by lazy {
        GitHubAppUpdateRepository(
            cacheDir = cacheDir,
            expectedPackageName = packageName,
            currentVersionCode = BuildConfig.VERSION_CODE.toLong(),
            supportsInAppDownload = !BuildConfig.IS_DEBUG_PACKAGE,
            archiveValidator = GitHubAppUpdateRepository.androidArchiveValidator(
                context = this,
                expectedPackageName = packageName,
                minVersionCode = BuildConfig.VERSION_CODE.toLong(),
            ),
        )
    }
    val appUpdateInstaller by lazy { AndroidAppUpdateInstaller(this) }
    val appLanguagePreferences by lazy { com.arcinks.flaretune.data.AndroidAppLanguagePreferences(this) }
    val playbackRuntime by lazy { PlaybackRuntime(this, history, queueRepository, playEvents, offlineMedia = offlineMedia) }
}
