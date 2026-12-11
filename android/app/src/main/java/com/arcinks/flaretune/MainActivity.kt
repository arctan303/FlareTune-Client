package com.arcinks.flaretune

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.drawToBitmap
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arcinks.flaretune.data.AppLocale
import com.arcinks.flaretune.data.GoogleAuthPkce
import com.arcinks.flaretune.offline.OfflineDownloadService
import com.arcinks.flaretune.playback.AndroidPlaybackGateway
import com.arcinks.flaretune.ui.ClientActions
import com.arcinks.flaretune.ui.ClientApp
import com.arcinks.flaretune.ui.SplashHandoffMetrics
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var model: ClientViewModel
    private val downloadNotificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            val app = application as ClientApplication
            app.offlineMedia.downloadProgress.value?.let { OfflineDownloadService.start(app, it.token) }
        }
    }
    // Baseline of the last applied language change, so recreation does not loop on configuration change.
    private var appliedLanguageToken = -1L
    private var splashHandoff by mutableStateOf<SplashHandoffMetrics?>(null)
    private var systemSplashRemoved by mutableStateOf(true)
    private var composeSplashDrawn = false
    private var pendingSystemSplashRemoval: (() -> Unit)? = null
    private var systemSplashFallbackRunnable: Runnable? = null

    private fun removePendingSystemSplash() {
        systemSplashFallbackRunnable?.let { window.decorView.removeCallbacks(it) }
        systemSplashFallbackRunnable = null
        val removal = pendingSystemSplashRemoval
        pendingSystemSplashRemoval = null
        removal?.invoke()
        systemSplashRemoved = true
    }

    private fun scheduleSystemSplashRemoval() {
        if (pendingSystemSplashRemoval == null) return
        window.decorView.postOnAnimation { removePendingSystemSplash() }
    }

    private fun onComposeSplashFirstFrameDrawn(handoffApplied: Boolean) {
        composeSplashDrawn = true
        val needsHandoffFrame = splashHandoff != null
        if (pendingSystemSplashRemoval != null && (!needsHandoffFrame || handoffApplied)) {
            scheduleSystemSplashRemoval()
        } else if (!systemSplashRemoved && pendingSystemSplashRemoval == null) {
            // Compose already drew frame 0; if the launcher/am-start skipped OnExitAnimationListener,
            // release the handoff gate after a brief grace window instead of stalling cold open.
            systemSplashFallbackRunnable?.let { window.decorView.removeCallbacks(it) }
            val fallback = Runnable { removePendingSystemSplash() }
            systemSplashFallbackRunnable = fallback
            window.decorView.postDelayed(fallback, 96L)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val playColdOpenSplash = savedInstanceState == null
        val waitsForAndroid12Splash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && playColdOpenSplash
        systemSplashRemoved = !waitsForAndroid12Splash
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView ->
                if (systemSplashRemoved) {
                    // A late platform callback must never change the size of an already visible emblem.
                    splashView.remove()
                    return@setOnExitAnimationListener
                }
                val iconView = splashView.iconView
                val metrics = if (iconView != null && iconView.width > 0 && iconView.height > 0) {
                    val iconLoc = IntArray(2)
                    iconView.getLocationInWindow(iconLoc)
                    val visualW = (iconView.width * iconView.scaleX).coerceAtLeast(1f)
                    val visualH = (iconView.height * iconView.scaleY).coerceAtLeast(1f)
                    // Drawing the icon view preserves the system drawable's actual insets and mask.
                    val iconBitmap = if (iconView.width.toLong() * iconView.height <= 1_000_000L) {
                        runCatching { iconView.drawToBitmap().asImageBitmap() }.getOrNull()
                    } else {
                        null
                    }
                    SplashHandoffMetrics(
                        iconWidthPx = visualW.roundToInt(),
                        iconHeightPx = visualH.roundToInt(),
                        centerXInWindow = iconLoc[0] + visualW / 2f,
                        centerYInWindow = iconLoc[1] + visualH / 2f,
                        iconBitmap = iconBitmap,
                    )
                } else {
                    null
                }
                splashHandoff = metrics
                pendingSystemSplashRemoval = { runCatching { splashView.remove() } }
                if (metrics == null && composeSplashDrawn) {
                    scheduleSystemSplashRemoval()
                } else {
                    // Bounded safety net so the system splash view can never linger if Compose skips drawing.
                    systemSplashFallbackRunnable?.let { window.decorView.removeCallbacks(it) }
                    val fallback = Runnable { removePendingSystemSplash() }
                    systemSplashFallbackRunnable = fallback
                    window.decorView.postDelayed(fallback, 200L)
                }
            }
        }
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val app = application as ClientApplication
        val factory = object : ViewModelProvider.Factory {
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T {
                @Suppress("UNCHECKED_CAST")
                return ClientViewModel(
                    app.connections,
                    AndroidPlaybackGateway(app, app.playbackRuntime),
                    history = app.history,
                    queueRepository = app.queueRepository,
                    translationPreferences = app.translationPreferences,
                    coverImageProcessor = app.coverImageProcessor,
                    searchHistoryStore = app.searchHistoryStore,
                    discoveryCache = app.discoveryCache,
                    savedStateHandle = extras.createSavedStateHandle(),
                    systemMediaFavorites = app.systemMediaFavorites,
                    historyExtras = app.historyExtras,
                    checkpointStore = app.playbackCheckpointStore,
                    playlistPreferences = app.playlistPreferences,
                    listeningPreferencesStore = app.listeningPreferences,
                    appUpdater = app.appUpdater,
                    appUpdateInstaller = app.appUpdateInstaller,
                    appVersionName = BuildConfig.VERSION_NAME,
                    appLanguagePreferences = app.appLanguagePreferences,
                    offlineMedia = app.offlineMedia,
                    hasCrashLogs = com.arcinks.flaretune.data.DiagnosticEvents::enabled,
                    shareCrashLogs = app::shareCrashLogs,
                ) as T
            }
        }
        model = ViewModelProvider(this, factory)[ClientViewModel::class.java]
        val actions = object : ClientActions by model {
            override fun confirmDownload(requestId: Long, allowMobileOnce: Boolean) {
                model.confirmDownload(requestId, allowMobileOnce)
                requestDownloadNotifications()
            }
        }
        handleIncomingIntent(intent)
        setContent {
            val state by model.state.collectAsStateWithLifecycle()
            LaunchedEffect(state.googleAuthLaunchUrl) {
                val url = state.googleAuthLaunchUrl ?: return@LaunchedEffect
                model.consumeGoogleAuthLaunch()
                launchGoogleAuthBrowser(url)
            }
            LaunchedEffect(state.languageChangeToken) {
                if (appliedLanguageToken < 0L) {
                    appliedLanguageToken = state.languageChangeToken
                } else if (appliedLanguageToken != state.languageChangeToken) {
                    appliedLanguageToken = state.languageChangeToken
                    recreate()
                }
            }
            FlareTuneTheme(themeMode = state.themeMode) {
                ClientApp(
                    state = state,
                    actions = actions,
                    imageLoader = model.imageLoader,
                    positionMsFlow = model.playbackPositionMs,
                    sleepTimerFlow = model.sleepTimerFlow,
                    lyricStateFlow = model.lyricStateFlow,
                    playColdOpenSplash = playColdOpenSplash,
                    splashHandoff = splashHandoff,
                    systemSplashRemoved = systemSplashRemoved,
                    onSplashFirstFrameDrawn = ::onComposeSplashFirstFrameDrawn,
                )
            }
        }
    }

    private fun requestDownloadNotifications() {
        if (Build.VERSION.SDK_INT < 33 ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        ) return
        val preferences = getPreferences(MODE_PRIVATE)
        if (preferences.getBoolean("download_notification_requested", false)) return
        preferences.edit { putBoolean("download_notification_requested", true) }
        downloadNotificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (::model.isInitialized) {
            model.onForegroundResume()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        model.saveNavigationState()
        super.onSaveInstanceState(outState)
    }

    override fun onStart() { super.onStart(); model.setUiVisible(true) }
    override fun onStop() { model.setUiVisible(false); super.onStop() }
    override fun onDestroy() {
        removePendingSystemSplash()
        super.onDestroy()
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        val data = incoming?.data ?: return
        if (!GoogleAuthPkce.isCallbackUri(data)) return
        incoming.data = null
        model.handleGoogleAuthCallback(
            code = data.getQueryParameter("code"),
            error = data.getQueryParameter("error"),
        )
    }

    private fun launchGoogleAuthBrowser(url: String) {
        val uri = Uri.parse(url)
        try {
            CustomTabsIntent.Builder()
                .setShowTitle(true)
                .build()
                .launchUrl(this, uri)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, uri))
            } catch (_: ActivityNotFoundException) {
                model.reportGoogleAuthLaunchFailed()
            }
        }
    }
}
