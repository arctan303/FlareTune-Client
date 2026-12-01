package com.arcinks.flaretune

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.arcinks.flaretune.data.AppLocale
import com.arcinks.flaretune.data.GoogleAuthPkce
import com.arcinks.flaretune.playback.AndroidPlaybackGateway
import com.arcinks.flaretune.ui.ClientApp
import com.arcinks.flaretune.ui.SplashHandoffMetrics
import com.arcinks.flaretune.ui.theme.FlareTuneTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    private lateinit var model: ClientViewModel
    // Baseline of the last applied language change, so recreation does not loop on configuration change.
    private var appliedLanguageToken = -1L
    private var splashHandoff by mutableStateOf<SplashHandoffMetrics?>(null)
    private var systemSplashRemoved by mutableStateOf(true)
    private var expectingColdOpenSplash = false
    private var composeSplashDrawn = false
    private var composeSplashHandoffDrawn = false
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
        if (handoffApplied) {
            composeSplashHandoffDrawn = true
        }
        val needsHandoffFrame = splashHandoff != null
        if (pendingSystemSplashRemoval != null && (!needsHandoffFrame || handoffApplied)) {
            scheduleSystemSplashRemoval()
        } else if (!systemSplashRemoved && pendingSystemSplashRemoval == null) {
            // Compose already drew frame 0; if the launcher/am-start skipped OnExitAnimationListener,
            // release the handoff gate after a brief grace window instead of stalling cold open.
            systemSplashFallbackRunnable?.let { window.decorView.removeCallbacks(it) }
            val fallback = Runnable { removePendingSystemSplash() }
            systemSplashFallbackRunnable = fallback
            window.decorView.postDelayed(fallback, 120L)
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(AppLocale.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val playColdOpenSplash = savedInstanceState == null
        expectingColdOpenSplash = playColdOpenSplash
        val waitsForAndroid12Splash = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && playColdOpenSplash
        systemSplashRemoved = !waitsForAndroid12Splash
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            splashScreen.setOnExitAnimationListener { splashView ->
                val iconView = splashView.iconView
                val metrics = if (iconView != null && iconView.width > 0 && iconView.height > 0) {
                    val iconLoc = IntArray(2)
                    iconView.getLocationInWindow(iconLoc)
                    val innerW = (iconView.width - iconView.paddingLeft - iconView.paddingRight)
                        .coerceAtLeast(1)
                    val innerH = (iconView.height - iconView.paddingTop - iconView.paddingBottom)
                        .coerceAtLeast(1)
                    val visualW = (innerW * iconView.scaleX).coerceAtLeast(1f)
                    val visualH = (innerH * iconView.scaleY).coerceAtLeast(1f)
                    SplashHandoffMetrics(
                        iconWidthPx = visualW.roundToInt(),
                        iconHeightPx = visualH.roundToInt(),
                        centerXInWindow = iconLoc[0] + (iconView.width * iconView.scaleX) / 2f,
                        centerYInWindow = iconLoc[1] + (iconView.height * iconView.scaleY) / 2f,
                    )
                } else {
                    null
                }
                splashHandoff = metrics
                pendingSystemSplashRemoval = { runCatching { splashView.remove() } }
                if (!expectingColdOpenSplash) {
                    scheduleSystemSplashRemoval()
                } else if (metrics == null && composeSplashDrawn) {
                    scheduleSystemSplashRemoval()
                } else if (metrics != null && composeSplashHandoffDrawn) {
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
        if (waitsForAndroid12Splash) {
            // Secondary safety net in case an OEM launcher or warm start skips OnExitAnimationListener.
            val fallback = Runnable { removePendingSystemSplash() }
            systemSplashFallbackRunnable = fallback
            window.decorView.postDelayed(fallback, 200L)
        }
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
                    playlistPreferences = app.playlistPreferences,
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
                    actions = model,
                    imageLoader = model.imageLoader,
                    positionMsFlow = model.playbackPositionMs,
                    sleepTimerFlow = model.sleepTimerFlow,
                    playColdOpenSplash = playColdOpenSplash,
                    splashHandoff = splashHandoff,
                    systemSplashRemoved = systemSplashRemoved,
                    onSplashFirstFrameDrawn = ::onComposeSplashFirstFrameDrawn,
                )
            }
        }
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
