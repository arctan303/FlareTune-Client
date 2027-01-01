package com.arcinks.flaretune.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.ui.graphics.Brush

import android.content.pm.ActivityInfo
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.view.Gravity
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.ReportDrawnWhen
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.zIndex
import coil.ImageLoader
import coil.compose.AsyncImage
import coil.compose.AsyncImagePainter
import coil.request.ImageRequest
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.arcinks.flaretune.R
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.LyricState
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.playback.SleepTimerState
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

private enum class PlayerPanel { NONE, PLAYER, QUEUE }

internal val LocalColdHomeRevealFinished = compositionLocalOf { true }

@Composable
internal fun DefaultAlbumCover(
    modifier: Modifier = Modifier,
    dark: Boolean = isFlareDarkTheme(),
) {
    Image(
        painter = painterResource(
            if (dark) R.drawable.ic_default_album_cover_dark else R.drawable.ic_default_album_cover,
        ),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier,
    )
}

@Composable
internal fun SessionArtwork(
    model: Any?,
    contentDescription: String?,
    imageLoader: ImageLoader,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
    onSuccess: ((AsyncImagePainter.State.Success) -> Unit)? = null,
    onError: ((AsyncImagePainter.State.Error) -> Unit)? = null,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val coverModel = model as? ImageRequest
    val placeholderColor = if (isFlareDarkTheme()) 0x14FFFFFF else 0x0F000000
    // Preserve memory-cached frames and placeholderMemoryCacheKey without flashing a blank crossfade.
    val request = remember(context, model, imageLoader, animatorsEnabled, placeholderColor) {
        val memoryCache = imageLoader.memoryCache
        val hasMemoryFrame = coverModel != null && memoryCache != null && (
            (coverModel.memoryCacheKey != null && memoryCache[coverModel.memoryCacheKey!!] != null) ||
                (coverModel.placeholderMemoryCacheKey != null && memoryCache[coverModel.placeholderMemoryCacheKey!!] != null)
            )
        val builder = coverModel?.newBuilder() ?: ImageRequest.Builder(context).data(model)
        if (hasMemoryFrame) {
            builder.crossfade(0).build()
        } else {
            builder.placeholder(ColorDrawable(placeholderColor))
                .crossfade(if (animatorsEnabled) 180 else 0)
                .build()
        }
    }
    AsyncImage(
        model = request,
        contentDescription = contentDescription,
        imageLoader = imageLoader,
        modifier = modifier,
        contentScale = contentScale,
        onSuccess = { result -> onSuccess?.invoke(result) },
        onError = { result -> onError?.invoke(result) },
    )
}

@Composable
private fun libraryRefreshMessage(feedback: LibraryRefreshFeedback): String {
    if (feedback.offline) {
        return stringResource(if (feedback.failed.isEmpty()) R.string.ft_library_refresh_offline else R.string.ft_library_refresh_local_incomplete)
    }
    if (feedback.failed.isEmpty()) return stringResource(R.string.ft_library_refresh_done)
    val labels = feedback.failed.sortedBy { it.ordinal }.map { section ->
        stringResource(when (section) {
            LibraryRefreshSection.LOCAL -> R.string.ft_library_refresh_local
            LibraryRefreshSection.PLAYLISTS -> R.string.ft_library_refresh_playlists
            LibraryRefreshSection.CATALOG -> R.string.ft_library_refresh_catalog
            LibraryRefreshSection.DETAIL -> R.string.ft_library_refresh_detail
            LibraryRefreshSection.LISTENING -> R.string.ft_library_refresh_listening
        })
    }
    return stringResource(R.string.ft_library_refresh_partial, labels.joinToString(" / "))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClientApp(
    state: ClientUiState,
    actions: ClientActions,
    imageLoader: ImageLoader? = null,
    positionMsFlow: StateFlow<Long>? = null,
    sleepTimerFlow: StateFlow<SleepTimerState>? = null,
    lyricStateFlow: StateFlow<LyricState>? = null,
    playColdOpenSplash: Boolean = false,
    splashHandoff: SplashHandoffMetrics? = null,
    systemSplashRemoved: Boolean = true,
    onSplashFirstFrameDrawn: (Boolean) -> Unit = {},
) {
    val sourceNames = remember(state.musicSources) {
        state.musicSources.associate { it.id to it.displayName }
    }
    CompositionLocalProvider(
        LocalPlaybackPositionMs provides positionMsFlow,
        LocalSleepTimer provides sleepTimerFlow,
        LocalLyricState provides lyricStateFlow,
        LocalMusicSourceNames provides sourceNames,
        LocalShowSourceBadges provides state.showSourceBadges,
    ) {
        ClientAppContent(
            state = state,
            actions = actions,
            imageLoader = imageLoader,
            playColdOpenSplash = playColdOpenSplash,
            splashHandoff = splashHandoff,
            systemSplashRemoved = systemSplashRemoved,
            onSplashFirstFrameDrawn = onSplashFirstFrameDrawn,
        )
    }
}

@Composable
private fun ClientAppContent(
    state: ClientUiState,
    actions: ClientActions,
    imageLoader: ImageLoader?,
    playColdOpenSplash: Boolean,
    splashHandoff: SplashHandoffMetrics?,
    systemSplashRemoved: Boolean,
    onSplashFirstFrameDrawn: (Boolean) -> Unit,
) {
    val playerRegistry = rememberPlayerTransitionRegistry()
    val coroutineScope = rememberCoroutineScope()
    val density = LocalDensity.current
    val context = LocalContext.current
    val splashAnimatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    var splashNonceShown by rememberSaveable { mutableIntStateOf(state.splashNonce) }
    var splashDone by rememberSaveable { mutableStateOf(!playColdOpenSplash) }
    val splashVisible = !splashDone || state.splashNonce != splashNonceShown
    val coldHomeRevealFinished = !playColdOpenSplash || state.splashNonce != 0 || splashDone
    ReportDrawnWhen { !splashVisible && state.screen != ClientScreen.RESTORING }
    val splashExitAnim = remember(state.splashNonce) { Animatable(0f) }
    var splashDestinationDrawn by remember(state.splashNonce, state.screen) { mutableStateOf(false) }
    val waitForPlayerInteraction = playColdOpenSplash && state.splashNonce == 0
    var playerOpened by remember(state.splashNonce, state.navigationIdentity) { mutableStateOf(false) }
    var firstScreenPresented by remember { mutableStateOf(!playColdOpenSplash) }
    LaunchedEffect(splashVisible, waitForPlayerInteraction) {
        if (splashVisible || waitForPlayerInteraction) {
            firstScreenPresented = false
        } else if (!firstScreenPresented) {
            withFrameNanos { }
            delay(320L)
            withFrameNanos { }
            firstScreenPresented = true
        }
    }
    // Cold home owns the first animation window. The mini player already has its own artwork
    // and controls, so the separate full screen can wait for an explicit open or drag.
    val canKeepPlayerMounted = playerOpened || (!waitForPlayerInteraction && firstScreenPresented)
    var lastObservedScreen by remember { mutableStateOf(state.screen) }
    val loginRevealAnim = remember { Animatable(1f) }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, focusManager, keyboardController) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(state.splashNonce) {
        if (state.splashNonce != splashNonceShown) {
            splashDone = false
        }
    }
    LaunchedEffect(state.screen) {
        val prev = lastObservedScreen
        lastObservedScreen = state.screen
        if (prev == ClientScreen.CONNECT && state.screen == ClientScreen.LIBRARY && !splashVisible) {
            loginRevealAnim.snapTo(0f)
            loginRevealAnim.animateTo(
                targetValue = 1f,
                animationSpec = tween(240, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
            )
        } else if (state.screen != ClientScreen.LIBRARY && loginRevealAnim.value < 1f) {
            loginRevealAnim.snapTo(1f)
        }
    }
    var panel by rememberSaveable { mutableStateOf(PlayerPanel.NONE) }
    var queueReturnPanel by rememberSaveable { mutableStateOf(PlayerPanel.NONE) }
    var panelIdentity by rememberSaveable { mutableStateOf<String?>(null) }
    var playerMobileLyricsMode by rememberSaveable { mutableStateOf(false) }
    var lyricTimelineSongKey by rememberSaveable { mutableStateOf<String?>(null) }
    var lyricWorkbenchSongKey by rememberSaveable { mutableStateOf<String?>(null) }
    val currentLyricSongKey = state.playback.current?.let { "${it.id}|${it.recordingVersion.orEmpty()}" }
    var lastLyricNavIdentity by rememberSaveable { mutableStateOf(state.navigationIdentity) }
    LaunchedEffect(state.navigationIdentity, state.screen, currentLyricSongKey) {
        if (lastLyricNavIdentity != state.navigationIdentity) {
            lastLyricNavIdentity = state.navigationIdentity
            lyricTimelineSongKey = null
            lyricWorkbenchSongKey = null
            return@LaunchedEffect
        }
        if (state.screen != ClientScreen.LIBRARY) {
            lyricTimelineSongKey = null
            lyricWorkbenchSongKey = null
            return@LaunchedEffect
        }
        if (currentLyricSongKey != null) {
            if (lyricTimelineSongKey != null && lyricTimelineSongKey != currentLyricSongKey) {
                lyricTimelineSongKey = null
            }
            if (lyricWorkbenchSongKey != null && lyricWorkbenchSongKey != currentLyricSongKey) {
                lyricWorkbenchSongKey = null
            }
        }
    }
    LaunchedEffect(panel, state.screen) {
        if (panel != PlayerPanel.NONE || state.screen == ClientScreen.RESTORING) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }
    var feedbackMessage by remember { mutableStateOf<String?>(null) }
    var feedbackNonce by remember { mutableIntStateOf(0) }
    var feedbackDuration by remember { mutableLongStateOf(1800L) }
    var feedbackMultiline by remember { mutableStateOf(false) }
    LaunchedEffect(feedbackNonce) {
        if (feedbackNonce > 0) {
            delay(feedbackDuration)
            feedbackMessage = null
        }
    }
    val showFeedback: (String) -> Unit = { msg ->
        if (msg.isNotBlank()) {
            feedbackMessage = msg
            feedbackDuration = 1800L
            feedbackMultiline = false
            feedbackNonce++
        }
    }
    var compatUpdateCheckPending by remember { mutableStateOf(false) }
    val compatCheckingText = stringResource(R.string.ft_settings_update_checking)
    val compatUpToDateText = stringResource(R.string.ft_settings_update_up_to_date)
    val compatNoReleaseText = stringResource(R.string.ft_settings_update_none)
    val compatFailedText = appUpdateErrorMessage(state.appUpdate.errorKind)
    val triggerCompatClientUpdateCheck: () -> Unit = {
        val update = state.appUpdate
        val hasPendingDialog = update.availableRelease != null && (
            update.status == AppUpdateStatus.AVAILABLE ||
                update.status == AppUpdateStatus.DOWNLOADING ||
                update.status == AppUpdateStatus.READY_TO_INSTALL ||
                update.status == AppUpdateStatus.INSTALL_PERMISSION_REQUIRED
            )
        when {
            hasPendingDialog -> actions.openAppUpdateDialog()
            update.status == AppUpdateStatus.CHECKING -> {
                compatUpdateCheckPending = true
                showFeedback(compatCheckingText)
            }
            else -> {
                compatUpdateCheckPending = true
                showFeedback(compatCheckingText)
                actions.checkForAppUpdate()
            }
        }
    }
    LaunchedEffect(compatUpdateCheckPending, state.appUpdate.status, state.appUpdate.errorKind) {
        if (!compatUpdateCheckPending) return@LaunchedEffect
        when (state.appUpdate.status) {
            AppUpdateStatus.CHECKING -> Unit
            AppUpdateStatus.UP_TO_DATE -> {
                compatUpdateCheckPending = false
                showFeedback(compatUpToDateText)
            }
            AppUpdateStatus.NO_RELEASE_FOUND -> {
                compatUpdateCheckPending = false
                showFeedback(compatNoReleaseText)
            }
            AppUpdateStatus.FAILED -> {
                compatUpdateCheckPending = false
                showFeedback(compatFailedText)
            }
            AppUpdateStatus.AVAILABLE,
            AppUpdateStatus.DOWNLOADING,
            AppUpdateStatus.READY_TO_INSTALL,
            AppUpdateStatus.INSTALL_PERMISSION_REQUIRED,
            AppUpdateStatus.IDLE -> {
                compatUpdateCheckPending = false
            }
        }
    }
    var lastHandledFeedbackId by rememberSaveable { mutableLongStateOf(0L) }
    val pendingPlaybackFeedback = state.playbackFeedback
    val pendingFeedbackMessage = pendingPlaybackFeedback?.let { event ->
        when (event.kind) {
            PlaybackFeedbackKind.PLAYED_SINGLE_NEXT ->
                stringResource(R.string.ft_feedback_play_single_next)
            PlaybackFeedbackKind.PLAYED_BATCH_NEXT ->
                stringResource(R.string.ft_feedback_play_batch_next)
            PlaybackFeedbackKind.ENQUEUED_BATCH ->
                stringResource(R.string.ft_feedback_enqueued_batch)
            PlaybackFeedbackKind.FAVORITED_BATCH ->
                stringResource(R.string.ft_feedback_favorited_batch)
            PlaybackFeedbackKind.QUEUE_RESTORED ->
                stringResource(R.string.ft_history_queue_restored)
            PlaybackFeedbackKind.QUEUE_RESTORED_PARTIAL ->
                pluralStringResource(R.plurals.ft_history_queue_restored_partial, event.omittedCount, event.omittedCount)
            PlaybackFeedbackKind.TRACK_UNAVAILABLE ->
                stringResource(R.string.ft_feedback_track_unavailable)
            PlaybackFeedbackKind.TRACK_SKIPPED ->
                stringResource(R.string.ft_playback_track_skipped)
            PlaybackFeedbackKind.FAVORITE_NEEDS_NETWORK ->
                stringResource(R.string.ft_offline_favorite_needs_network)
            PlaybackFeedbackKind.NETWORK_REQUIRED ->
                stringResource(R.string.ft_offline_needs_network)
            PlaybackFeedbackKind.QUEUE_RESTORE_UNAVAILABLE ->
                stringResource(R.string.ft_feedback_queue_restore_unavailable)
        }
    }
    LaunchedEffect(pendingPlaybackFeedback?.id) {
        val event = pendingPlaybackFeedback ?: return@LaunchedEffect
        if (event.id == lastHandledFeedbackId) return@LaunchedEffect
        lastHandledFeedbackId = event.id
        pendingFeedbackMessage?.let(showFeedback)
        actions.dismissPlaybackFeedback(event.id)
    }
    val pendingRefresh = state.libraryRefreshFeedback
    val refreshMessage = pendingRefresh?.let { libraryRefreshMessage(it) }
    val refreshingMessage = stringResource(R.string.ft_library_refresh_running)
    LaunchedEffect(state.libraryRefreshing, pendingRefresh?.id) {
        if (pendingRefresh != null) {
            feedbackMessage = refreshMessage
            feedbackDuration = if (pendingRefresh.failed.isEmpty() && !pendingRefresh.offline) 2200L else 5000L
            feedbackMultiline = true
            feedbackNonce++
            actions.dismissLibraryRefreshFeedback(pendingRefresh.id)
        } else if (state.libraryRefreshing) {
            showFeedback(refreshingMessage)
        }
    }
    val playerOverlayVisible = state.screen == ClientScreen.LIBRARY &&
        state.playback.current != null &&
        (panel == PlayerPanel.PLAYER || (panel == PlayerPanel.QUEUE && queueReturnPanel == PlayerPanel.PLAYER))
    var manualLandscapeLocked by rememberSaveable { mutableStateOf(false) }
    val configuration = LocalConfiguration.current
    val orientationContext = LocalContext.current
    val isPhoneDevice = isPhoneDisplay(orientationContext, configuration)
    val isPhoneLandscape = isPhoneLandscapeDisplay(orientationContext, configuration)
    LaunchedEffect(
        state.screen,
        state.playback.current?.id,
        playerOverlayVisible,
        lyricWorkbenchSongKey != null,
        lyricTimelineSongKey != null,
        isPhoneDevice,
        isPhoneLandscape,
    ) {
        if (isPhoneLandscape) {
            lyricTimelineSongKey = null
            lyricWorkbenchSongKey = null
        }
        if (manualLandscapeLocked && (
                !isPhoneDevice ||
                state.screen != ClientScreen.LIBRARY ||
                state.playback.current == null ||
                !playerOverlayVisible ||
                lyricWorkbenchSongKey != null ||
                lyricTimelineSongKey != null
            )
        ) {
            manualLandscapeLocked = false
        }
    }
    val orientationHostView = LocalView.current
    LaunchedEffect(
        manualLandscapeLocked,
        isPhoneDevice,
        orientationHostView,
        playerOverlayVisible,
        lyricWorkbenchSongKey != null,
        lyricTimelineSongKey != null,
    ) {
        val activity = orientationHostView.context as? ComponentActivity ?: return@LaunchedEffect
        val inMultiWindow = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && activity.isInMultiWindowMode
        val desired = resolveDesiredPhoneOrientation(
            isPhoneDevice = isPhoneDevice,
            inMultiWindow = inMultiWindow,
            manualLandscapeLocked = manualLandscapeLocked,
            playerOverlayVisible = playerOverlayVisible,
            lyricWorkbenchActive = lyricWorkbenchSongKey != null,
            lyricTimelineActive = lyricTimelineSongKey != null,
        )
        if (activity.requestedOrientation != desired) {
            activity.requestedOrientation = desired
        }
    }
    val playerOrientationLabel: Int? = when {
        !isPhoneDevice -> null
        !isPhoneLandscape -> R.string.ft_player_landscape_mode
        manualLandscapeLocked -> R.string.ft_player_exit_landscape
        else -> null
    }
    val onTogglePlayerOrientation: (() -> Unit)? = when {
        !isPhoneDevice -> null
        !isPhoneLandscape -> { { manualLandscapeLocked = true } }
        manualLandscapeLocked -> { { manualLandscapeLocked = false } }
        else -> null
    }
    val prewarmContext = LocalContext.current
    val prewarmCoverUrl = if (state.screen == ClientScreen.LIBRARY && !splashVisible && canKeepPlayerMounted) {
        state.playback.current?.coverUrl
    } else {
        null
    }
    LaunchedEffect(prewarmCoverUrl, imageLoader) {
        prewarmClassicPlayerBackdrop(prewarmContext, prewarmCoverUrl, imageLoader)
    }
    val initialConfigWidthDp = LocalConfiguration.current.screenWidthDp.dp
    var rootWidthDp by remember { mutableStateOf(initialConfigWidthDp) }
    val isWideMode = rootWidthDp >= 840.dp
    val playerExpandProgress = remember { Animatable(if (playerOverlayVisible) 1f else 0f) }
    val expandProgressLambda = remember(playerExpandProgress) { { playerExpandProgress.value } }
    var playerDragging by remember { mutableStateOf(false) }
    val activeSettleJob = remember { arrayOfNulls<Job>(1) }
    val dragDrivenTarget = remember { floatArrayOf(Float.NaN) }
    val minTravelPx = with(density) { 260.dp.toPx() }
    fun computeMiniBarTopPx(): Float {
        val rootH = playerRegistry.rootSize.height.toFloat()
        return (playerRegistry.miniBarBounds?.top
            ?: (rootH - with(density) { FlareTokens.CompactMiniPlayerHeight.toPx() }))
            .coerceAtLeast(1f)
    }
    fun computeTravelDistancePx(): Float {
        val rootH = playerRegistry.rootSize.height.toFloat()
        return computeMiniBarTopPx().coerceAtLeast(maxOf(rootH * 0.45f, minTravelPx))
    }
    val latestOverlayVisible by rememberUpdatedState(playerOverlayVisible)
    val canShowPlayer by rememberUpdatedState(state.screen == ClientScreen.LIBRARY && state.playback.current != null)
    val playerSheetMounted = remember(playerExpandProgress) {
        { canShowPlayer && (latestOverlayVisible || playerDragging || playerExpandProgress.value > 0.001f) }
    }
    val latestWideMode by rememberUpdatedState(isWideMode)
    val startSettleAnimation = remember(playerExpandProgress, coroutineScope) {
        { target: Float, initialVelocity: Float ->
            activeSettleJob[0]?.cancel()
            activeSettleJob[0] = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                val remaining = abs(playerExpandProgress.value - target)
                if (remaining > 0.001f) {
                    if (latestWideMode) {
                        playerExpandProgress.animateTo(target, WidePlayerSlideSpring, initialVelocity = initialVelocity)
                    } else {
                        playerExpandProgress.animateTo(target, CompactPlayerSettleSpring, initialVelocity = initialVelocity)
                    }
                } else {
                    playerExpandProgress.snapTo(target)
                }
            }
            Unit
        }
    }
    LaunchedEffect(playerOverlayVisible, state.screen, state.playback.current?.id) {
        if (state.screen != ClientScreen.LIBRARY || state.playback.current == null) {
            playerDragging = false
            activeSettleJob[0]?.cancel()
            activeSettleJob[0] = null
            dragDrivenTarget[0] = Float.NaN
            playerExpandProgress.snapTo(0f)
            return@LaunchedEffect
        }
        if (playerDragging) return@LaunchedEffect
        val target = if (playerOverlayVisible) 1f else 0f
        if (!dragDrivenTarget[0].isNaN() && abs(dragDrivenTarget[0] - target) < 0.01f) {
            dragDrivenTarget[0] = Float.NaN
            return@LaunchedEffect
        }
        dragDrivenTarget[0] = Float.NaN
        startSettleAnimation(target, 0f)
    }
    val onExpandDragStart: () -> Unit = remember(playerExpandProgress, coroutineScope) {
        {
            playerDragging = true
            dragDrivenTarget[0] = Float.NaN
            activeSettleJob[0]?.cancel()
            activeSettleJob[0] = null
            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                playerExpandProgress.stop()
            }
            Unit
        }
    }
    val onExpandDragDelta: (Float) -> Float = remember(playerExpandProgress, coroutineScope, playerRegistry, density) {
        { deltaY ->
            val travel = computeTravelDistancePx()
            val current = playerExpandProgress.value
            val next = (current - deltaY / travel).coerceIn(0f, 1f)
            val consumedDeltaY = -(next - current) * travel
            coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
                playerExpandProgress.snapTo(next)
            }
            consumedDeltaY
        }
    }
    val onExpandDragEnd: (Float) -> Unit = remember(playerExpandProgress, playerRegistry, density, startSettleAnimation) {
        { velocityY ->
            playerDragging = false
            val travel = computeTravelDistancePx()
            val p = playerExpandProgress.value
            val expandFlingVelocityPx = with(density) { 220.dp.toPx() }
            val collapseFlingVelocityPx = with(density) { 220.dp.toPx() }
            val threshold = 0.5f
            val shouldExpand = when {
                velocityY <= -expandFlingVelocityPx -> true
                velocityY >= collapseFlingVelocityPx -> false
                else -> p >= threshold
            }
            val initialVelProgress = (-velocityY / travel).coerceIn(-6f, 6f)
            val wasOverlayVisible = latestOverlayVisible
            val target = if (shouldExpand) 1f else 0f
            dragDrivenTarget[0] = if (shouldExpand != wasOverlayVisible) target else Float.NaN
            startSettleAnimation(target, initialVelProgress)
            if (shouldExpand != wasOverlayVisible) {
                panel = if (shouldExpand) PlayerPanel.PLAYER else PlayerPanel.NONE
                queueReturnPanel = PlayerPanel.NONE
            }
        }
    }

    val systemDark = isFlareDarkTheme()
    val useLightBarIcons = systemDark ||
        playerOverlayVisible ||
        (state.screen == ClientScreen.LIBRARY && panel == PlayerPanel.QUEUE && queueReturnPanel == PlayerPanel.PLAYER)
    val hostView = LocalView.current
    LaunchedEffect(useLightBarIcons, hostView) {
        val activity = hostView.context as? ComponentActivity ?: return@LaunchedEffect
        val barStyle = if (useLightBarIcons) {
            SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        } else {
            SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        }
        activity.enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
        val window = activity.window
        WindowCompat.getInsetsController(window, hostView).apply {
            isAppearanceLightStatusBars = !useLightBarIcons
            isAppearanceLightNavigationBars = !useLightBarIcons
        }
        if (Build.VERSION.SDK_INT >= 29) {
            window.isNavigationBarContrastEnforced = false
        }
        if (Build.VERSION.SDK_INT >= 28) {
            val attrs = window.attributes
            if (attrs.layoutInDisplayCutoutMode != WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) {
                attrs.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                window.attributes = attrs
            }
        }
    }

    // Phone landscape player is a full-screen media surface: hide status + navigation bars so the stage uses the
    // whole window, and let an edge swipe reveal them transiently without relayout. Restored on exit/collapse.
    val landscapeImmersive = isPhoneLandscape && playerOverlayVisible
    val modalOverlayHost = remember { ModalOverlayHost() }
    val modalOverlayCount = modalOverlayHost.activeCount
    DisposableEffect(landscapeImmersive, hostView) {
        val activity = hostView.context as? ComponentActivity
        val controller = activity?.let { WindowCompat.getInsetsController(it.window, hostView) }
        if (landscapeImmersive && controller != null) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.systemBars())
        }
        onDispose {
            if (landscapeImmersive && controller != null) {
                controller.show(WindowInsetsCompat.Type.systemBars())
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_DEFAULT
            }
        }
    }
    // Overlay windows (queue drawer, song menu, dialogs) hide their own system bars; once the overlay count changes
    // re-assert the immersive state on the host window so closing an overlay cannot leave the bars visible.
    LaunchedEffect(landscapeImmersive, modalOverlayCount, hostView) {
        if (!landscapeImmersive) return@LaunchedEffect
        val activity = hostView.context as? ComponentActivity ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(activity.window, hostView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    LaunchedEffect(state.screen, state.navigationIdentity, state.playback.current?.id, state.playbackReady, state.queueRestoring) {
        if (state.screen == ClientScreen.RESTORING) return@LaunchedEffect
        if (state.screen != ClientScreen.LIBRARY) {
            panel = PlayerPanel.NONE; queueReturnPanel = PlayerPanel.NONE; panelIdentity = null
        } else {
            if (panelIdentity != null && panelIdentity != state.navigationIdentity) {
                panel = PlayerPanel.NONE
                queueReturnPanel = PlayerPanel.NONE
            }
            panelIdentity = state.navigationIdentity
            if (state.playbackReady && !state.queueRestoring && state.playback.current == null &&
                (panel == PlayerPanel.PLAYER || (panel == PlayerPanel.QUEUE && queueReturnPanel == PlayerPanel.PLAYER))
            ) {
                panel = PlayerPanel.NONE
                queueReturnPanel = PlayerPanel.NONE
            }
        }
    }
    val queueDismissHandle = remember { FlareSheetDismissHandle() }
    CompositionLocalProvider(
        LocalModalOverlayHost provides modalOverlayHost,
        LocalImmersivePlayerActive provides landscapeImmersive,
        LocalColdHomeRevealFinished provides coldHomeRevealFinished,
    ) {
    ListeningInteractionHost(
        state = state,
        actions = actions,
        imageLoader = imageLoader,
        onNavigateToContent = {
            lyricTimelineSongKey = null
            lyricWorkbenchSongKey = null
            if (panel == PlayerPanel.QUEUE) {
                queueDismissHandle.dismiss {
                    panel = PlayerPanel.NONE
                    queueReturnPanel = PlayerPanel.NONE
                }
            } else {
                panel = PlayerPanel.NONE
            }
        },
        onOpenLyricTimeline = if (isPhoneLandscape) null else { target ->
            lyricWorkbenchSongKey = null
            lyricTimelineSongKey = "${target.id}|${target.recordingVersion.orEmpty()}"
            panel = PlayerPanel.PLAYER
            playerMobileLyricsMode = true
        },
        onOpenLyricWorkbench = if (isPhoneLandscape) null else { target ->
            lyricTimelineSongKey = null
            lyricWorkbenchSongKey = "${target.id}|${target.recordingVersion.orEmpty()}"
            panel = PlayerPanel.PLAYER
            playerMobileLyricsMode = true
        },
        onFeedback = showFeedback,
        playerOrientationLabel = playerOrientationLabel,
        onTogglePlayerOrientation = onTogglePlayerOrientation,
    ) {
    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(
            Modifier.fillMaxSize().onGloballyPositioned {
                val origin = it.positionInRoot()
                playerRegistry.updateRootLayout(origin, it.size)
                val measuredWidthDp = with(density) { it.size.width.toDp() }
                if (abs(measuredWidthDp.value - rootWidthDp.value) > 0.5f) {
                    rootWidthDp = measuredWidthDp
                }
            },
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val splashLifting = splashVisible && splashAnimatorsEnabled && state.screen != ClientScreen.RESTORING
                        val revealingFromLogin = !splashVisible && loginRevealAnim.value < 0.999f
                        if (splashLifting) {
                            val exitFrame = SplashExitMath.evaluate(splashExitAnim.value)
                            translationY = exitFrame.homeTranslationYDp * this.density
                            alpha = exitFrame.homeAlpha
                        } else if (revealingFromLogin) {
                            val t = loginRevealAnim.value.coerceIn(0f, 1f)
                            val s = 0.96f + 0.04f * t
                            scaleX = s
                            scaleY = s
                            alpha = t
                        }
                    },
            ) {
                AnimatedContent(
                    targetState = state.screen,
                    transitionSpec = {
                        val instantForSplashOrLogin =
                            (initialState == ClientScreen.RESTORING && targetState == ClientScreen.LIBRARY) ||
                                (initialState == ClientScreen.CONNECT && targetState == ClientScreen.LIBRARY) ||
                                splashVisible
                        if (instantForSplashOrLogin) {
                            EnterTransition.None togetherWith ExitTransition.None
                        } else {
                            fadeIn(FlareMotion.standardTween()) togetherWith fadeOut(FlareMotion.fastTween())
                        }
                    },
                    label = "root_screen_transition",
                ) { screen ->
                val trackFirstDraw = splashVisible && screen == state.screen && screen != ClientScreen.RESTORING
                Box(
                    Modifier.fillMaxSize().then(
                        if (trackFirstDraw) Modifier.drawWithContent {
                            drawContent()
                            if (size.width > 0f && size.height > 0f && !splashDestinationDrawn) {
                                splashDestinationDrawn = true
                            }
                        } else Modifier,
                    ),
                ) {
                when (screen) {
                    ClientScreen.RESTORING -> RestoringScreen(suppressedBySplash = splashVisible)
                    ClientScreen.CONNECT -> ConnectionScreen(
                        state = state,
                        actions = actions,
                        onCheckCompatClientUpdate = triggerCompatClientUpdateCheck,
                    )
                    ClientScreen.CHANGE_PASSWORD -> PasswordScreen(state, actions)
                    ClientScreen.LIBRARY -> {
                        val lastLibraryState = remember { mutableStateOf(state, referentialEqualityPolicy()) }
                        val libraryState = if (state.screen == ClientScreen.LIBRARY) state else lastLibraryState.value
                        if (state.screen == ClientScreen.LIBRARY) {
                            SideEffect { lastLibraryState.value = state }
                        }
                        val libraryActive = state.screen == ClientScreen.LIBRARY
                        Box(
                            Modifier.fillMaxSize()
                                .focusProperties { canFocus = libraryActive && panel == PlayerPanel.NONE && !splashVisible }
                                .then(
                                    if (!libraryActive || panel != PlayerPanel.NONE) Modifier.clearAndSetSemantics {} else Modifier,
                                ),
                        ) {
                            val miniPlayerActiveState = remember(libraryActive, playerExpandProgress) {
                                derivedStateOf {
                                    libraryActive && panel == PlayerPanel.NONE && !playerDragging && playerExpandProgress.value <= 0.001f
                                }
                            }
                            val miniPlayerActive = remember(miniPlayerActiveState) {
                                { miniPlayerActiveState.value }
                            }
                            BackHandler(enabled = libraryActive && panel == PlayerPanel.NONE && libraryState.selectedArtist == null && libraryState.selectedAlbum == null && libraryState.selectedPlaylist == null && libraryState.destination != MainDestination.HOME) { actions.navigate(MainDestination.HOME) }
                            BackHandler(enabled = libraryActive && panel == PlayerPanel.NONE && libraryState.selectedPlaylist != null) { actions.closePlaylist() }
                            BackHandler(enabled = libraryActive && panel == PlayerPanel.NONE && libraryState.selectedAlbum != null) { actions.closeAlbum() }
                            BackHandler(enabled = libraryActive && panel == PlayerPanel.NONE && libraryState.selectedArtist != null) { actions.closeArtist() }
                            key(libraryState.navigationIdentity) { ListeningShell(
                                state = libraryState,
                                actions = actions,
                                imageLoader = imageLoader,
                                openPlayer = { panel = PlayerPanel.PLAYER },
                                openQueue = {
                                    queueReturnPanel = PlayerPanel.NONE
                                    panel = PlayerPanel.QUEUE
                                },
                                miniPlayerActive = miniPlayerActive,
                                playerTransitionRegistry = playerRegistry,
                                playerExpandProgress = expandProgressLambda,
                                playerSheetMounted = playerSheetMounted,
                                onExpandDragStart = onExpandDragStart,
                                onExpandDragDelta = onExpandDragDelta,
                                onExpandDragEnd = onExpandDragEnd,
                                onCheckCompatClientUpdate = triggerCompatClientUpdateCheck,
                            ) }
                        }
                    }
                }
                }
                }
            }
            val activeSong = state.playback.current
            val sheetActive by remember(state.screen, activeSong != null, playerOverlayVisible, playerDragging) {
                derivedStateOf {
                    state.screen == ClientScreen.LIBRARY &&
                        activeSong != null &&
                        (playerOverlayVisible || playerDragging || playerExpandProgress.value > 0.001f)
                }
            }

            LaunchedEffect(sheetActive, splashVisible, state.splashNonce, state.navigationIdentity) {
                if (sheetActive && !splashVisible) playerOpened = true
            }
            if (state.screen == ClientScreen.LIBRARY && activeSong != null && !splashVisible && (canKeepPlayerMounted || sheetActive)) {
                BackHandler(enabled = panel == PlayerPanel.PLAYER) {
                    if (isPhoneLandscape && manualLandscapeLocked) {
                        manualLandscapeLocked = false
                    } else {
                        playerDragging = false
                        panel = PlayerPanel.NONE
                        queueReturnPanel = PlayerPanel.NONE
                    }
                }
                if (sheetActive) {
                    Box(
                        Modifier.fillMaxSize()
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        if (latestOverlayVisible || playerExpandProgress.value > 0.05f) {
                                            event.changes.forEach { it.consume() }
                                        }
                                    }
                                }
                            }
                            .graphicsLayer {
                                val p = playerExpandProgress.value.coerceIn(0f, 1f)
                                alpha = (if (isWideMode) 0.36f else 0.44f) * p
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                            }
                            .background(Color.Black),
                    )
                }
                val slideStartY = computeMiniBarTopPx()
                val rootHeightPx = playerRegistry.rootSize.height.toFloat().coerceAtLeast(1f)
                val compactSheetShape = remember(playerRegistry, expandProgressLambda, slideStartY) {
                    CompactMorphingSheetShape(playerRegistry, expandProgressLambda) { slideStartY }
                }
                val sheetTranslationYLambda = remember(isWideMode, slideStartY, rootHeightPx, playerExpandProgress) {
                    {
                        val p = playerExpandProgress.value.coerceIn(0f, 1f)
                        (1f - p) * (if (isWideMode) rootHeightPx else slideStartY)
                    }
                }
                Box(
                    Modifier.fillMaxSize()
                        .testTag("full_player_content_host")
                        .layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            layout(constraints.maxWidth, constraints.maxHeight) {
                                if (sheetActive) {
                                    placeable.placeRelative(0, 0)
                                }
                            }
                        }
                        .focusProperties { canFocus = sheetActive }
                        .then(if (!sheetActive) Modifier.clearAndSetSemantics {} else Modifier)
                        .graphicsLayer {
                            val p = playerExpandProgress.value.coerceIn(0f, 1f)
                            val isRest = p >= 0.999f
                            if (isWideMode) {
                                translationY = (1f - p) * size.height
                                clip = false
                                alpha = 1f
                                compositingStrategy = CompositingStrategy.Auto
                            } else {
                                translationY = (1f - p) * slideStartY
                                shape = if (isRest) RectangleShape else compactSheetShape
                                clip = !isRest
                                alpha = (p / 0.14f).coerceIn(0f, 1f)
                                compositingStrategy = if (p in 0.001f..0.139f) {
                                    CompositingStrategy.ModulateAlpha
                                } else {
                                    CompositingStrategy.Auto
                                }
                            }
                        },
                ) {
                    val timelineSavedText = stringResource(R.string.ft_timeline_saved)
                    val workbenchSavedText = stringResource(R.string.ft_lyric_management_replaced)
                    val activeSongKey = "${activeSong.id}|${activeSong.recordingVersion.orEmpty()}"
                    val lyricTimelineActive = lyricTimelineSongKey == activeSongKey
                    val lyricWorkbenchActive = lyricWorkbenchSongKey == activeSongKey
                    NowPlayingScreen(
                        state = state.playback,
                        showLyricInterludes = state.listeningPreferences.showLyricInterludes,
                        translationEnabled = state.translationEnabled,
                        translationNotice = state.translationNotice,
                        keepScreenOnEnabled = state.keepScreenOnEnabled,
                        online = true,
                        actions = actions,
                        imageLoader = imageLoader,
                        onQueue = {
                            lyricTimelineSongKey = null
                            lyricWorkbenchSongKey = null
                            queueReturnPanel = PlayerPanel.PLAYER
                            panel = PlayerPanel.QUEUE
                        },
                        onClose = {
                            lyricTimelineSongKey = null
                            lyricWorkbenchSongKey = null
                            playerDragging = false
                            panel = PlayerPanel.NONE
                            queueReturnPanel = PlayerPanel.NONE
                        },
                        expandProgress = expandProgressLambda,
                        sheetTranslationY = sheetTranslationYLambda,
                        isWideTransition = isWideMode,
                        onCollapseDragStart = onExpandDragStart,
                        onCollapseDragDelta = onExpandDragDelta,
                        onCollapseDragEnd = onExpandDragEnd,
                        transitionRegistry = playerRegistry,
                        mobileLyricsMode = playerMobileLyricsMode,
                        onMobileLyricsModeChange = { playerMobileLyricsMode = it },
                        sheetVisible = playerOverlayVisible,
                        lyricTimelineActive = lyricTimelineActive,
                        onDismissLyricTimeline = { lyricTimelineSongKey = null },
                        onSavedLyricTimeline = {
                            lyricTimelineSongKey = null
                            showFeedback(timelineSavedText)
                        },
                        lyricWorkbenchActive = lyricWorkbenchActive,
                        onDismissLyricWorkbench = { lyricWorkbenchSongKey = null },
                        onSavedLyricWorkbench = {
                            lyricWorkbenchSongKey = null
                            showFeedback(workbenchSavedText)
                        },
                        onExitLandscape = if (isPhoneLandscape && manualLandscapeLocked) {
                            { manualLandscapeLocked = false }
                        } else null,
                    )
                }
                if (!isWideMode && sheetActive) {
                    FlyingArtworkOverlay(
                        song = activeSong,
                        imageLoader = imageLoader,
                        progress = expandProgressLambda,
                        registry = playerRegistry,
                        isWideMode = false,
                    )
                }
            }
            AppUpdateDialogHost(state = state.appUpdate, actions = actions)
            if (state.screen == ClientScreen.LIBRARY && panel == PlayerPanel.QUEUE) {
                var queueReorderOwned by remember { mutableStateOf(false) }
                FlareModalSheet(
                    onDismissRequest = { if (!queueReorderOwned) panel = queueReturnPanel },
                    sheetGesturesEnabled = !queueReorderOwned,
                    dismissHandle = queueDismissHandle,
                ) {
                    val closeQueue: () -> Unit = { panel = queueReturnPanel }
                    QueuePanel(
                        state = state.playback,
                        loader = imageLoader,
                        close = closeQueue,
                        online = true,
                        queueNotice = state.queueNotice,
                        queueNeedsNetwork = false,
                        onRetryRestore = actions::retryQueueRestore,
                        onRemove = actions::removeQueueItem,
                        onMoveIfUnchanged = actions::moveQueueItemIfUnchanged,
                        onReorderOwnershipChanged = { queueReorderOwned = it },
                    ) { index ->
                        actions.selectQueueItem(index)
                    }
                }
            }
            var retainedFeedbackText by remember { mutableStateOf<String?>(null) }
            var retainedFeedbackMultiline by remember { mutableStateOf(false) }
            val toastVisibleState = remember { MutableTransitionState(false) }
            var toastUsesModalDialog by remember { mutableStateOf(false) }
            val toastCurrentlyMounted = toastVisibleState.currentState || toastVisibleState.targetState
            if (feedbackMessage != null) {
                if (!toastCurrentlyMounted) {
                    toastUsesModalDialog = modalOverlayHost.activeCount > 0
                }
                retainedFeedbackText = feedbackMessage
                retainedFeedbackMultiline = feedbackMultiline
            }
            toastVisibleState.targetState = feedbackMessage != null
            val mountToast = feedbackMessage != null || toastVisibleState.currentState || toastVisibleState.targetState
            if (!mountToast && toastUsesModalDialog) {
                toastUsesModalDialog = false
            }
            val renderToastBody: @Composable (Modifier) -> Unit = { toastModifier ->
                AnimatedVisibility(
                    visibleState = toastVisibleState,
                    modifier = toastModifier
                        .statusBarsPadding()
                        .padding(top = 12.dp, start = 24.dp, end = 24.dp),
                    enter = fadeIn(FlareMotion.fastTween()) +
                        slideInVertically(tween(200, easing = FlareMotion.StandardDecelerate)) { -it / 2 },
                    exit = fadeOut(FlareMotion.standardTween()) +
                        slideOutVertically(tween(200, easing = FlareMotion.StandardDecelerate)) { -it / 2 },
                ) {
                    val toastPayload = (retainedFeedbackText ?: "") to retainedFeedbackMultiline
                    AnimatedContent(
                        targetState = toastPayload,
                        transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                        label = "feedback_toast_content",
                    ) { (text, multiline) ->
                        Surface(
                            shape = if (multiline) RoundedCornerShape(20.dp) else CircleShape,
                            color = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                            shadowElevation = 8.dp,
                            modifier = Modifier
                                .semantics { liveRegion = LiveRegionMode.Polite }
                                .testTag("action_feedback_toast"),
                        ) {
                            Text(
                                text = text,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = if (multiline) Int.MAX_VALUE else 1,
                                overflow = if (multiline) TextOverflow.Clip else TextOverflow.Ellipsis,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            )
                        }
                    }
                }
            }
            if (mountToast && retainedFeedbackText != null) {
                if (toastUsesModalDialog) {
                    Dialog(
                        onDismissRequest = {},
                        properties = DialogProperties(
                            dismissOnBackPress = false,
                            dismissOnClickOutside = false,
                            usePlatformDefaultWidth = false,
                            decorFitsSystemWindows = false,
                        ),
                    ) {
                        val dialogView = LocalView.current
                        SideEffect {
                            (dialogView.parent as? DialogWindowProvider)?.window?.apply {
                                addFlags(
                                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                                )
                                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                                setDimAmount(0f)
                                setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                                setGravity(Gravity.TOP or Gravity.CENTER_HORIZONTAL)
                                setLayout(
                                    WindowManager.LayoutParams.WRAP_CONTENT,
                                    WindowManager.LayoutParams.WRAP_CONTENT,
                                )
                            }
                        }
                        renderToastBody(Modifier)
                    }
                } else {
                    renderToastBody(Modifier.align(Alignment.TopCenter).zIndex(20f))
                }
            }
            if (splashVisible) {
                Box(Modifier.fillMaxSize().zIndex(40f)) {
                    key(state.splashNonce) {
                        ColdOpenSplashOverlay(
                            state = state,
                            handoff = if (state.splashNonce == 0) splashHandoff else null,
                            destinationDrawn = splashDestinationDrawn,
                            systemSplashRemoved = if (state.splashNonce == 0) systemSplashRemoved else true,
                            onFirstFrameDrawn = if (state.splashNonce == 0) onSplashFirstFrameDrawn else { _ -> },
                            exitProgressAnim = splashExitAnim,
                            onFinished = {
                                splashNonceShown = state.splashNonce
                                splashDone = true
                            },
                        )
                    }
                }
            }
        }
    }
    }
    }
}

/**
 * Subtle animated 3-bar equalizer for currently-playing tracks:
 * - playing: 3 rounded bars oscillate smoothly at staggered periods
 * - paused: smoothly collapses down to resting baseline dots (~0.20 height), never hard-swapping glyphs
 * - buffering: holds a soft low-amplitude pulse
 * Respects system animator scale (stays static when animations are disabled).
 */
@Composable
internal fun TrackPlayingStateIndicator(
    playing: Boolean,
    buffering: Boolean,
    color: Color = Color.White,
    size: Dp = 13.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val activePlay = playing && !buffering
    val activity = animateFloatAsState(
        targetValue = if (activePlay) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "eq_activity",
    )
    val bufferLift = animateFloatAsState(
        targetValue = if (buffering) 1f else 0f,
        animationSpec = tween(durationMillis = 200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
        label = "eq_buffer",
    )
    // Keep the oscillator alive through the pause animation, without recomposing on each tick.
    val settling = remember(activity) { derivedStateOf { activity.value > 0.01f } }
    val b0: State<Float>?
    val b1: State<Float>?
    val b2: State<Float>?
    if (animatorsEnabled && (activePlay || settling.value)) {
        val infinite = androidx.compose.animation.core.rememberInfiniteTransition(label = "eq_bars")
        b0 = infinite.animateFloat(
            initialValue = 0.28f,
            targetValue = 0.88f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(durationMillis = 460, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "eq_b0",
        )
        b1 = infinite.animateFloat(
            initialValue = 0.96f,
            targetValue = 0.30f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(durationMillis = 590, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "eq_b1",
        )
        b2 = infinite.animateFloat(
            initialValue = 0.42f,
            targetValue = 0.92f,
            animationSpec = androidx.compose.animation.core.infiniteRepeatable(
                animation = tween(durationMillis = 510, easing = androidx.compose.animation.core.FastOutSlowInEasing),
                repeatMode = androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "eq_b2",
        )
    } else {
        b0 = null
        b1 = null
        b2 = null
    }
    val barAlpha = if (buffering) 0.72f else if (activePlay) 0.96f else 0.86f
    Canvas(modifier.size(size)) {
        val resting = 0.20f + 0.14f * bufferLift.value
        val activityFraction = activity.value
        val barW = (this.size.width * 0.22f).coerceAtLeast(1.8.dp.toPx())
        val corner = CornerRadius(barW * 0.5f, barW * 0.5f)
        val gap = (this.size.width - barW * 3f) / 2f
        repeat(3) { idx ->
            val amplitude = when (idx) {
                0 -> b0?.value ?: 0.54f
                1 -> b1?.value ?: 0.94f
                else -> b2?.value ?: 0.70f
            }
            val fraction = resting + (amplitude - resting) * activityFraction
            val h = (this.size.height * fraction).coerceAtLeast(barW)
            val x = idx * (barW + gap)
            drawRoundRect(
                color = color.copy(alpha = barAlpha),
                topLeft = Offset(x, this.size.height - h),
                size = Size(barW, h),
                cornerRadius = corner,
            )
        }
    }
}

/**
 * Subtle bottom-left corner vignette + animated equalizer overlay on track artwork
 * so the cover stays clear and un-muddied while playback state remains unmistakable.
 */
@Composable
internal fun BoxScope.ArtworkBottomLeftPlayingBadge(
    playing: Boolean,
    buffering: Boolean,
    indicatorSize: Dp = 13.dp,
    inset: Dp = 5.dp,
) {
    Box(
        Modifier
            .fillMaxSize()
            .drawWithCache {
                val vignette = Brush.radialGradient(
                    0f to Color.Black.copy(alpha = 0.62f),
                    0.55f to Color.Black.copy(alpha = 0.22f),
                    1f to Color.Transparent,
                    center = Offset(0f, size.height),
                    radius = size.minDimension * 0.78f,
                )
                onDrawBehind { drawRect(vignette) }
            },
    )
    TrackPlayingStateIndicator(
        playing = playing,
        buffering = buffering,
        color = Color.White,
        size = indicatorSize,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .padding(start = inset, bottom = inset),
    )
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun SongRow(
    song: Song,
    imageLoader: ImageLoader?,
    current: Boolean,
    playing: Boolean,
    buffering: Boolean = false,
    modifier: Modifier = Modifier,
    clickEnabled: Boolean = true,
    horizontalPadding: Dp = 16.dp,
    selectionActive: Boolean = false,
    selected: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    menuSource: SongMenuSource = SongMenuSource.Feed(),
    leadingRank: Int? = null,
    unavailableReason: String? = null,
    trailingMeta: String? = null,
    showMenu: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = LocalListeningInteractions.current
    val status = stringResource(if (buffering) R.string.ft_buffering else if (playing) R.string.ft_playing else R.string.ft_paused)
    val contentAlpha = if (!clickEnabled) 0.55f else 1f
    val rowInteraction = remember { MutableInteractionSource() }
    val rowClickable = when {
        selectionActive -> Modifier.toggleable(
            value = selected,
            interactionSource = rowInteraction,
            indication = LocalIndication.current,
            role = Role.Checkbox,
            onValueChange = { onClick() },
        )
        onLongClick != null -> {
            if (!clickEnabled) {
                Modifier
                    .combinedClickable(
                        interactionSource = rowInteraction,
                        indication = null,
                        enabled = true,
                        onClick = {},
                        onLongClick = onLongClick,
                    )
                    .semantics { disabled() }
            } else {
                Modifier.combinedClickable(
                    interactionSource = rowInteraction,
                    indication = LocalIndication.current,
                    enabled = true,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
            }
        }
        else -> Modifier.clickable(
            interactionSource = rowInteraction,
            indication = LocalIndication.current,
            enabled = clickEnabled,
            onClick = onClick,
        )
    }
    val targetRowBg = when {
        selectionActive && selected -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.12f)
        current -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.07f)
        else -> Color.Transparent
    }
    val rowBg by animateColorAsState(
        targetValue = targetRowBg,
        animationSpec = FlareMotion.fastTween(),
        label = "song_row_bg",
    )
    val titleColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
    val baseSubtitle = withMusicSource(song.artist.ifBlank { stringResource(R.string.ft_unknown_artist) }, song.source)
    val durationText = song.durationSeconds.takeIf { it > 0 }?.let { formatTime((it * 1000).toLong()) }
    val inlineSubtitle = if (trailingMeta.isNullOrBlank() && durationText != null) {
        "$baseSubtitle · $durationText"
    } else {
        baseSubtitle
    }
    Row(
        modifier.fillMaxWidth().heightIn(min = 76.dp)
            .flarePressScale(
                enabled = clickEnabled || selectionActive,
                pressedScale = 0.985f,
                interactionSource = rowInteraction,
            )
            .drawBehind {
                if (rowBg.alpha > 0.001f) {
                    val insetX = 8.dp.toPx()
                    val r = 12.dp.toPx()
                    drawRoundRect(
                        color = rowBg,
                        topLeft = androidx.compose.ui.geometry.Offset(insetX, 1.dp.toPx()),
                        size = androidx.compose.ui.geometry.Size(
                            (size.width - insetX * 2f).coerceAtLeast(0f),
                            (size.height - 2.dp.toPx()).coerceAtLeast(0f),
                        ),
                        cornerRadius = androidx.compose.ui.geometry.CornerRadius(r, r),
                    )
                }
            }
            .then(rowClickable)
            .semantics {
                if (unavailableReason != null) stateDescription = unavailableReason
                else if (current) stateDescription = status
                if (selectionActive) this.selected = selected
            }
            .padding(horizontal = horizontalPadding, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (leadingRank != null) {
            Text(
                text = leadingRank.toString(),
                style = MaterialTheme.typography.titleSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = if (leadingRank <= 3) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (current || leadingRank <= 3) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                textAlign = TextAlign.Center,
                maxLines = 1,
                modifier = Modifier.widthIn(min = 24.dp),
            )
        }
        Box(
            Modifier.size(56.dp)
                .clip(RoundedCornerShape(8.dp))
                .graphicsLayer { alpha = contentAlpha },
            contentAlignment = Alignment.Center,
        ) {
            Artwork(
                song,
                imageLoader,
                Modifier.fillMaxSize(),
                radius = 8.dp,
                placeholderSize = 26.dp,
                decodeSize = 56.dp,
            )
            if (current) {
                ArtworkBottomLeftPlayingBadge(
                    playing = playing,
                    buffering = buffering,
                    indicatorSize = 13.dp,
                    inset = 5.dp,
                )
            }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                song.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontSize = 15.5.sp,
                    lineHeight = 21.sp,
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                ),
                color = titleColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                inlineSubtitle,
                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 13.5.sp, lineHeight = 18.sp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        val rightMeta = trailingMeta?.takeIf { it.isNotBlank() }
        if (rightMeta != null) {
            Text(
                rightMeta,
                style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                maxLines = 1,
            )
        }
        if (selectionActive || (showMenu && interaction != null)) {
            AnimatedContent(
                targetState = selectionActive,
                transitionSpec = {
                    (fadeIn(FlareMotion.fastTween()) + scaleIn(FlareMotion.fastTween(), initialScale = 0.82f)) togetherWith
                        (fadeOut(FlareMotion.fastTween()) + scaleOut(FlareMotion.fastTween(), targetScale = 0.82f))
                },
                label = "song_row_trailing_action",
            ) { inSelection ->
                if (inSelection) {
                    Checkbox(
                        checked = selected,
                        onCheckedChange = null,
                        modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("song_check_" + song.id),
                    )
                } else if (showMenu && interaction != null) {
                    ActionIcon(
                        ClientIcons.More,
                        stringResource(R.string.ft_listening_song_actions),
                        { interaction.songInContext(song, menuSource) },
                        modifier = Modifier.testTag("song_more_" + song.id),
                    )
                }
            }
        }
    }
}

@Composable
internal fun Artwork(
    song: Song,
    loader: ImageLoader?,
    modifier: Modifier,
    radius: Dp = 8.dp,
    placeholderSize: Dp = 28.dp,
    decodeSize: Dp = Dp.Unspecified,
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val coverUrl = song.coverUrl?.takeIf { it.isNotBlank() }
    var loadFailed by remember(coverUrl, loader) { mutableStateOf(false) }
    Box(
        modifier.clip(RoundedCornerShape(radius)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (loader == null || coverUrl == null || loadFailed) {
            DefaultAlbumCover(Modifier.fillMaxSize())
        }
        if (loader != null && coverUrl != null) {
            val rawPx = if (decodeSize.isSpecified) {
                with(density) { decodeSize.roundToPx().coerceAtLeast(1) }
            } else {
                0
            }
            val targetPx = quantizeArtworkDecodePx(rawPx)
            val request = remember(context, coverUrl, targetPx, loader) {
                buildCoverImageRequest(
                    context = context,
                    coverUrl = coverUrl,
                    targetPx = targetPx,
                    imageLoader = loader,
                )
            }
            SessionArtwork(
                model = request, imageLoader = loader, contentDescription = null,
                contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                onSuccess = { loadFailed = false },
                onError = { loadFailed = true },
            )
        }
    }
}

internal data class UiQueueEntry(val key: String, val song: Song)

internal class UiQueueEntryKeyGenerator {
    private var nextInstanceId = 0L

    fun nextKey(song: Song): String {
        val instanceId = nextInstanceId++
        return "q-$instanceId-${song.id}"
    }

    fun build(queue: List<Song>): List<UiQueueEntry> =
        queue.map { song -> UiQueueEntry(nextKey(song), song) }
}

internal fun reconcileUiQueueEntries(
    currentEntries: List<UiQueueEntry>,
    incomingQueue: List<Song>,
    keyGenerator: UiQueueEntryKeyGenerator,
): List<UiQueueEntry> {
    if (incomingQueue.isEmpty()) return emptyList()
    val reusableBySongId = LinkedHashMap<String, ArrayDeque<UiQueueEntry>>()
    currentEntries.forEach { entry ->
        reusableBySongId.getOrPut(entry.song.id) { ArrayDeque() }.addLast(entry)
    }
    return incomingQueue.map { song ->
        val pool = reusableBySongId[song.id]
        val existing = if (pool != null && pool.isNotEmpty()) pool.removeFirst() else null
        if (existing != null) {
            if (existing.song == song) existing else existing.copy(song = song)
        } else {
            UiQueueEntry(keyGenerator.nextKey(song), song)
        }
    }
}

internal fun computeQueueCenterScrollOffsetPx(viewportHeightPx: Int, itemHeightPx: Int): Int {
    if (viewportHeightPx <= 0 || itemHeightPx <= 0) return 0
    return ((viewportHeightPx - itemHeightPx) / 2).coerceAtLeast(0)
}

private val QueueRowMinHeight = 72.dp

private data class OptimisticQueueState(
    val expectedIds: List<String>,
    val expectedCurrentIndex: Int,
    val baselineRevision: Long,
)

private fun applyQueueEntryUpdatesInPlace(
    entries: MutableList<UiQueueEntry>,
    target: List<UiQueueEntry>,
) {
    if (entries.size == target.size &&
        entries.indices.all { idx ->
            entries[idx].key == target[idx].key && entries[idx].song == target[idx].song
        }
    ) {
        return
    }
    val targetKeys = target.mapTo(HashSet(target.size)) { it.key }
    for (idx in entries.lastIndex downTo 0) {
        if (entries[idx].key !in targetKeys) {
            entries.removeAt(idx)
        }
    }
    target.forEachIndexed { targetIdx, targetEntry ->
        val existingIdx = entries.indexOfFirst { it.key == targetEntry.key }
        when {
            existingIdx < 0 -> entries.add(targetIdx, targetEntry)
            existingIdx == targetIdx -> {
                if (entries[targetIdx].song != targetEntry.song) {
                    entries[targetIdx] = targetEntry
                }
            }
            else -> {
                val moved = entries.removeAt(existingIdx)
                val updated = if (moved.song == targetEntry.song) moved else targetEntry
                entries.add(targetIdx, updated)
            }
        }
    }
}

@Composable
internal fun QueuePanel(
    state: PlaybackSnapshot,
    loader: ImageLoader?,
    close: () -> Unit,
    online: Boolean = true,
    queueNotice: ClientNotice? = null,
    queueNeedsNetwork: Boolean = false,
    onRetryRestore: (() -> Unit)? = null,
    onRemove: ((Int) -> Unit)? = null,
    onMove: ((Int, Int) -> Unit)? = null,
    onMoveIfUnchanged: ((Int, Int, List<Song>) -> Boolean)? = null,
    onReorderOwnershipChanged: (Boolean) -> Unit = {},
    select: (Int) -> Unit,
) {
    val listeningInteractions = LocalListeningInteractions.current
    val density = LocalDensity.current
    val windowHeight = with(density) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp()
    }
    val sheetHeight = (windowHeight * 0.74f).coerceAtLeast(320.dp)
    val keyGenerator = remember { UiQueueEntryKeyGenerator() }
    val entries = remember {
        mutableStateListOf<UiQueueEntry>().apply {
            addAll(keyGenerator.build(state.queue))
        }
    }
    val listState = rememberLazyListState()
    val absorbBottomOverscroll = rememberAbsorbBottomOverscroll()
    var optimisticState by remember { mutableStateOf<OptimisticQueueState?>(null) }
    var pinnedCurrentKey by remember { mutableStateOf<String?>(null) }
    var snapshotRevision by remember { mutableLongStateOf(0L) }
    var lastObservedSnapshot by remember {
        mutableStateOf(state.queue.map { it.id } to state.currentIndex)
    }
    val initialCenter = remember {
        object {
            var requested = false
            var targetKey: String? = null
        }
    }
    var beforeDragEntries by remember { mutableStateOf(emptyList<UiQueueEntry>()) }
    var pinnedBeforeDrag by remember { mutableStateOf<String?>(null) }
    val reorder = rememberListReorderState(
        listState = listState,
        keys = { entries.map { it.key } },
        onMove = { from, to -> entries.add(to, entries.removeAt(from)) },
        onStart = {
            beforeDragEntries = entries.toList()
            pinnedBeforeDrag = pinnedCurrentKey
            if (pinnedCurrentKey == null) pinnedCurrentKey = entries.getOrNull(state.currentIndex)?.key
        },
        onFinish = { key, original, commit ->
            val from = original.indexOf(key)
            val to = entries.indexOfFirst { it.key == key }
            if (!commit) {
                applyQueueEntryUpdatesInPlace(entries, beforeDragEntries)
                pinnedCurrentKey = pinnedBeforeDrag
            } else if (from >= 0 && to >= 0 && from != to) {
                optimisticState = OptimisticQueueState(
                    expectedIds = entries.map { it.song.id },
                    expectedCurrentIndex = pinnedCurrentKey?.let { current ->
                        entries.indexOfFirst { it.key == current }
                    } ?: state.currentIndex,
                    baselineRevision = snapshotRevision,
                )
                if (onMoveIfUnchanged != null) {
                    if (!onMoveIfUnchanged(from, to, beforeDragEntries.map { it.song })) {
                        optimisticState = null
                        pinnedCurrentKey = null
                        applyQueueEntryUpdatesInPlace(entries, beforeDragEntries)
                    }
                } else {
                    onMove?.invoke(from, to)
                }
            } else if (optimisticState == null) pinnedCurrentKey = null
        },
        onOwnershipChanged = onReorderOwnershipChanged,
    )
    val draggedKey = reorder.activeKey

    val observedSnapshotNow = state.queue.map { it.id } to state.currentIndex
    SideEffect {
        if (observedSnapshotNow != lastObservedSnapshot) {
            lastObservedSnapshot = observedSnapshotNow
            snapshotRevision += 1L
        }
    }

    // Optimistic sync: preserve dragged/reordered instance keys in-place without recreating LazyColumn items or images.
    LaunchedEffect(state.queue, state.currentIndex, draggedKey, optimisticState, snapshotRevision) {
        if (draggedKey != null) return@LaunchedEffect
        val pending = optimisticState
        val incomingIds = state.queue.map { it.id }
        if (pending != null) {
            val snapshotUpdatedSinceCommit = snapshotRevision > pending.baselineRevision
            val orderMatched = incomingIds == pending.expectedIds
            val currentMatched = pending.expectedCurrentIndex < 0 ||
                state.currentIndex == pending.expectedCurrentIndex
            if (snapshotUpdatedSinceCommit && orderMatched && currentMatched) {
                optimisticState = null
                pinnedCurrentKey = null
            } else {
                // Wait briefly for MediaController async commit before reconciling rejected or external updates.
                delay(650L)
                optimisticState = null
                pinnedCurrentKey = null
            }
        }
        val reconciled = reconcileUiQueueEntries(
            currentEntries = entries.toList(),
            incomingQueue = state.queue,
            keyGenerator = keyGenerator,
        )
        applyQueueEntryUpdatesInPlace(entries, reconciled)
    }

    LaunchedEffect(entries.isNotEmpty()) {
        if (entries.isEmpty()) return@LaunchedEffect
        val layout = snapshotFlow { listState.layoutInfo }.first { it.visibleItemsInfo.isNotEmpty() }
        val targetKey = initialCenter.targetKey ?: return@LaunchedEffect
        initialCenter.targetKey = null
        val item = layout.visibleItemsInfo.firstOrNull { it.key == targetKey } ?: return@LaunchedEffect
        if (item.size != with(density) { QueueRowMinHeight.roundToPx() } && !listState.isScrollInProgress) {
            val centerOffset = computeQueueCenterScrollOffsetPx(layout.viewportSize.height, item.size)
            listState.scrollToItem(item.index, -centerOffset)
        }
    }

    val isPhoneLandscape = isPhoneLandscapeDisplay(LocalContext.current, LocalConfiguration.current)
    Column(
        Modifier.fillMaxWidth()
            .then(
                when {
                    isPhoneLandscape -> Modifier.fillMaxSize()
                    entries.isEmpty() -> Modifier.heightIn(max = sheetHeight).navigationBarsPadding()
                    else -> Modifier.height(sheetHeight).navigationBarsPadding()
                },
            )
            .testTag("queue_panel"),
    ) {
        val defaultQueuePlaylistPrefix = stringResource(R.string.ft_queue_save_default_prefix)
        val queueSaveLocale = appLocale()
        val saveableQueueIds = remember(entries.toList()) {
            extractSaveablePlaylistTrackIds(entries.map { it.song })
        }
        FlareSheetHeader(
            title = stringResource(R.string.ft_queue),
            subtitle = pluralStringResource(R.plurals.ft_track_count, entries.size, entries.size),
            onClose = close,
            trailingActions = {
                if (entries.isNotEmpty() && listeningInteractions != null) {
                    ActionIcon(
                        ClientIcons.PlaylistAdd,
                        stringResource(R.string.ft_queue_save_as_playlist),
                        {
                            val defaultName = formatDefaultQueuePlaylistName(
                                defaultQueuePlaylistPrefix,
                                System.currentTimeMillis(),
                                queueSaveLocale,
                            )
                            listeningInteractions.saveQueueAsPlaylist(entries.map { it.song }, defaultName)
                        },
                        enabled = online && saveableQueueIds.isNotEmpty(),
                        modifier = Modifier.testTag("queue_save_as_playlist"),
                    )
                    ActionIcon(
                        ClientIcons.Trash,
                        stringResource(R.string.ft_listening_clear_queue),
                        listeningInteractions.clearQueue,
                        modifier = Modifier.testTag("queue_clear"),
                    )
                }
            },
        )
        if (queueNotice != null) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Notice(queueNotice, Modifier.weight(1f))
                if (entries.isEmpty() && onRetryRestore != null) {
                    TextButton(onClick = onRetryRestore) { Text(stringResource(R.string.ft_retry)) }
                }
            }
        } else if (queueNeedsNetwork) {
            Text(
                stringResource(R.string.ft_offline_needs_network),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        AnimatedContent(
            targetState = entries.isEmpty(),
            transitionSpec = { fadeIn(FlareMotion.standardTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = entries.isNotEmpty()),
            label = "queue_empty_transition",
        ) { isQueueEmpty ->
        if (isQueueEmpty) {
            Box(Modifier.fillMaxWidth().heightIn(min = 160.dp).padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.ft_queue_empty),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                state = listState,
                userScrollEnabled = draggedKey == null,
                modifier = Modifier.fillMaxSize()
                    .layout { measurable, constraints ->
                        // Seed the viewport before LazyColumn composes its first visible items.
                        if (!initialCenter.requested && constraints.hasBoundedHeight && constraints.maxHeight > 0) {
                            initialCenter.requested = true
                            entries.getOrNull(state.currentIndex)?.let { target ->
                                initialCenter.targetKey = target.key
                                val centerOffset = computeQueueCenterScrollOffsetPx(
                                    constraints.maxHeight, QueueRowMinHeight.roundToPx(),
                                )
                                Snapshot.withoutReadObservation {
                                    listState.requestScrollToItem(state.currentIndex, -centerOffset)
                                }
                            }
                        }
                        val placeable = measurable.measure(constraints)
                        layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
                    }
                    .nestedScroll(absorbBottomOverscroll)
                    .reorderListInput(reorder, enabled = onMoveIfUnchanged != null || onMove != null)
                    .testTag("queue_list"),
                contentPadding = PaddingValues(bottom = 16.dp),
            ) {
                itemsIndexed(entries, key = { _, item -> item.key }) { index, entry ->
                    val isDragging = draggedKey == entry.key
                    val dragScale by animateFloatAsState(
                        targetValue = if (isDragging) 1.015f else 1f,
                        animationSpec = FlareMotion.SnappyFloatSpring,
                        label = "queue_drag_scale",
                    )
                    val itemModifier = Modifier
                        .animateItem(
                            fadeInSpec = FlareMotion.fastTween(),
                            fadeOutSpec = FlareMotion.fastTween(),
                            placementSpec = if (isDragging) null else FlareMotion.snappySpring(),
                        )
                        .reorderItem(reorder, entry.key)
                        .graphicsLayer {
                            scaleX = dragScale
                            scaleY = dragScale
                        }

                    val activeCurrentKey = pinnedCurrentKey ?: entries.getOrNull(state.currentIndex)?.key
                    val isCurrent = entry.key == activeCurrentKey

                    SwipeToRemoveQueueRow(
                        entryKey = entry.key,
                        gesturesEnabled = draggedKey == null,
                        modifier = itemModifier,
                        onRemove = {
                            val currentIdx = entries.indexOfFirst { it.key == entry.key }
                            if (currentIdx >= 0) {
                                val currentKeyBeforeRemove = pinnedCurrentKey ?: entries.getOrNull(state.currentIndex)?.key
                                val removedCurrent = currentKeyBeforeRemove == entry.key
                                entries.removeAt(currentIdx)
                                val nextExpectedCurrentKey = when {
                                    entries.isEmpty() -> null
                                    removedCurrent -> entries[currentIdx.coerceAtMost(entries.lastIndex)].key
                                    else -> currentKeyBeforeRemove
                                }
                                pinnedCurrentKey = nextExpectedCurrentKey
                                val expectedCurrentIdx = nextExpectedCurrentKey?.let { key ->
                                    entries.indexOfFirst { it.key == key }
                                } ?: -1
                                optimisticState = OptimisticQueueState(
                                    expectedIds = entries.map { it.song.id },
                                    expectedCurrentIndex = expectedCurrentIdx,
                                    baselineRevision = snapshotRevision,
                                )
                                onRemove?.invoke(currentIdx)
                            }
                        },
                    ) {
                        QueueTrackRow(
                            song = entry.song,
                            entryKey = entry.key,
                            loader = loader,
                            current = isCurrent,
                            playing = state.playing,
                            buffering = state.buffering,
                            dragging = isDragging,
                            dragTag = "queue_drag_" + index,
                            modifier = Modifier.testTag("queue_item_" + index),
                            onClick = { if (draggedKey == null && optimisticState == null) select(index) },
                            onMore = listeningInteractions?.let { interaction ->
                                {
                                    if (draggedKey == null && optimisticState == null && state.queue.getOrNull(index) == entry.song) {
                                        interaction.songInContext(entry.song, SongMenuSource.Queue(index, state.queue))
                                    }
                                }
                            },
                            reorderState = reorder,
                        )
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SwipeToRemoveQueueRow(
    entryKey: String,
    gesturesEnabled: Boolean,
    modifier: Modifier = Modifier,
    onRemove: () -> Unit,
    content: @Composable () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val offsetX = remember(entryKey) { Animatable(0f) }
    var rowWidthPx by remember { mutableFloatStateOf(0f) }
    var removing by remember(entryKey) { mutableStateOf(false) }

    val thresholdCapPx = with(density) { 104.dp.toPx() }
    val minThresholdPx = with(density) { 78.dp.toPx() }
    val flingVelocityPx = with(density) { 820.dp.toPx() }
    val thresholdPx = if (rowWidthPx > 0f) {
        (rowWidthPx * 0.25f).coerceIn(minThresholdPx, thresholdCapPx)
    } else thresholdCapPx

    val latestThresholdPx by rememberUpdatedState(thresholdPx)
    val latestRowWidthPx by rememberUpdatedState(rowWidthPx)
    val latestOnRemove by rememberUpdatedState(onRemove)
    val latestRemoving by rememberUpdatedState(removing)

    // Only recompose on discrete state transitions (idle <-> swiping, armed <-> unarmed, side switch).
    val swipeSide by remember(entryKey) {
        derivedStateOf {
            val x = offsetX.value
            when {
                x < -1f -> -1
                x > 1f -> 1
                else -> 0
            }
        }
    }
    val armed by remember(entryKey) {
        derivedStateOf { abs(offsetX.value) >= latestThresholdPx }
    }

    var wasArmed by remember(entryKey) { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed != wasArmed && abs(offsetX.value) > 0f) {
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
        wasArmed = armed
    }

    val baseBg = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.28f)
    val dangerRed = MaterialTheme.colorScheme.error
    val dangerOnError = MaterialTheme.colorScheme.onError
    val armedBoost by animateFloatAsState(
        targetValue = if (armed) 1f else 0f,
        animationSpec = tween(90),
        label = "swipe_armed_boost",
    )

    Box(
        modifier.fillMaxWidth()
            .clipToBounds()
            .onGloballyPositioned { rowWidthPx = it.size.width.toFloat() },
    ) {
        if (swipeSide != 0) {
            val align = if (swipeSide < 0) Alignment.CenterEnd else Alignment.CenterStart
            Box(
                Modifier.matchParentSize()
                    .drawBehind {
                        val absOffset = abs(offsetX.value)
                        if (absOffset >= 1f) {
                            val thresh = latestThresholdPx.coerceAtLeast(1f)
                            val p = (absOffset / thresh).coerceIn(0f, 1f)
                            val dragColor = lerp(baseBg, dangerRed.copy(alpha = 0.68f), p)
                            val color = lerp(dragColor, dangerRed.copy(alpha = 0.90f), armedBoost)
                            drawRect(color)
                        }
                    }
                    .padding(horizontal = 24.dp),
                contentAlignment = align,
            ) {
                AnimatedTrashIcon(
                    progressProvider = {
                        (abs(offsetX.value) / latestThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                    },
                    armed = armed,
                    tintProvider = {
                        val p = (abs(offsetX.value) / latestThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val alpha = lerp(0.72f + 0.28f * p, 1f, armedBoost)
                        dangerOnError.copy(alpha = alpha)
                    },
                    modifier = Modifier.graphicsLayer {
                        val p = (abs(offsetX.value) / latestThresholdPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
                        val scale = lerp(0.86f + 0.18f * p, 1.14f, armedBoost)
                        scaleX = scale
                        scaleY = scale
                    },
                )
            }
        }

        val tracker = remember { VelocityTracker() }
        // Place pointerInput BEFORE translation graphicsLayer so VelocityTracker receives stable
        // parent-space coordinates instead of oscillating self-translated positions.
        Box(
            Modifier.fillMaxWidth()
                .pointerInput(entryKey, gesturesEnabled) {
                    if (!gesturesEnabled) return@pointerInput
                    detectHorizontalDragGestures(
                        onDragStart = {
                            if (latestRemoving) return@detectHorizontalDragGestures
                            tracker.resetTracking()
                        },
                        onHorizontalDrag = { change, dragAmount ->
                            if (latestRemoving) return@detectHorizontalDragGestures
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            val next = offsetX.value + dragAmount
                            // Gentle rubberband once far past the delete threshold
                            val softLimit = latestThresholdPx * 1.6f
                            val damped = if (abs(next) > softLimit) {
                                sign(next) * (softLimit + (abs(next) - softLimit) * 0.35f)
                            } else next
                            scope.launch { offsetX.snapTo(damped) }
                        },
                        onDragEnd = {
                            if (latestRemoving) return@detectHorizontalDragGestures
                            val vx = tracker.calculateVelocity().x
                            val cur = offsetX.value
                            val thresh = latestThresholdPx
                            val shouldRemove = abs(cur) >= thresh ||
                                (abs(vx) >= flingVelocityPx && abs(cur) >= thresh * 0.35f && sign(vx) == sign(cur))
                            if (shouldRemove && !removing) {
                                removing = true
                                scope.launch {
                                    val dir = if (cur != 0f) sign(cur) else -1f
                                    val width = latestRowWidthPx.takeIf { it > 0f } ?: 1080f
                                    val exitTarget = dir * width
                                    val remainingPx = abs(exitTarget - cur)
                                    val effectiveSpeed = abs(vx).coerceAtLeast(width * 3.5f)
                                    val durationMs = ((remainingPx / effectiveSpeed) * 1000f).roundToInt().coerceIn(90, 180)
                                    offsetX.animateTo(
                                        targetValue = exitTarget,
                                        animationSpec = tween(durationMillis = durationMs, easing = FlareMotion.StandardDecelerate),
                                    )
                                    latestOnRemove()
                                }
                            } else {
                                scope.launch {
                                    offsetX.animateTo(
                                        targetValue = 0f,
                                        animationSpec = FlareMotion.SnappyFloatSpring,
                                        initialVelocity = vx,
                                    )
                                }
                            }
                        },
                        onDragCancel = {
                            if (latestRemoving) return@detectHorizontalDragGestures
                            scope.launch {
                                offsetX.animateTo(0f, FlareMotion.SnappyFloatSpring)
                            }
                        },
                    )
                }
                .graphicsLayer { translationX = offsetX.value },
        ) {
            content()
        }
    }
}

@Composable
private fun QueueTrackRow(
    song: Song,
    entryKey: String = song.id,
    loader: ImageLoader?,
    current: Boolean,
    playing: Boolean,
    buffering: Boolean,
    dragging: Boolean,
    dragTag: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    onMore: (() -> Unit)?,
    reorderState: ListReorderState,
) {
    val status = stringResource(if (buffering) R.string.ft_buffering else if (playing) R.string.ft_playing else R.string.ft_paused)
    val highlightSurface = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f).compositeOver(MaterialTheme.colorScheme.surface)
    val targetRowBg = when {
        dragging -> MaterialTheme.colorScheme.surfaceContainerHighest
        current -> highlightSurface
        else -> MaterialTheme.colorScheme.surface
    }
    val rowBg by animateColorAsState(
        targetValue = targetRowBg,
        animationSpec = FlareMotion.fastTween(),
        label = "queue_row_bg",
    )
    val dragElevation by animateDpAsState(
        targetValue = if (dragging) 8.dp else 0.dp,
        animationSpec = FlareMotion.fastTween(),
        label = "queue_row_elevation",
    )
    val dragCorner by animateDpAsState(
        targetValue = if (dragging) 12.dp else 0.dp,
        animationSpec = FlareMotion.fastTween(),
        label = "queue_row_corner",
    )
    val handleTint by animateColorAsState(
        targetValue = if (dragging) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = FlareMotion.fastTween(),
        label = "queue_handle_tint",
    )
    val rowInteraction = remember { MutableInteractionSource() }
    val rowShape = RoundedCornerShape(dragCorner)
    Row(
        modifier.fillMaxWidth()
            .heightIn(min = QueueRowMinHeight)
            .flarePressScale(enabled = !dragging, pressedScale = 0.985f, interactionSource = rowInteraction)
            .then(if (dragElevation > 0.dp) Modifier.shadow(dragElevation, rowShape) else Modifier)
            .clip(rowShape)
            .background(rowBg)
            .clickable(
                interactionSource = rowInteraction,
                indication = LocalIndication.current,
                enabled = !dragging,
                onClick = onClick,
            )
            .then(if (current) Modifier.semantics { stateDescription = status } else Modifier)
            .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(6.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Artwork(song, loader, Modifier.fillMaxSize(), radius = 6.dp, decodeSize = 48.dp)
            if (current) {
                ArtworkBottomLeftPlayingBadge(
                    playing = playing,
                    buffering = buffering,
                    indicatorSize = 12.dp,
                    inset = 4.dp,
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(
                song.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (current) FontWeight.Bold else FontWeight.Medium,
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val meta = buildString {
                append(withMusicSource(song.artist.ifBlank { stringResource(R.string.ft_unknown_artist) }, song.source))
                if (song.durationSeconds > 0) {
                    append(" · ")
                    append(formatTime((song.durationSeconds * 1000).toLong()))
                }
            }
            Text(
                meta,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onMore != null) {
            ActionIcon(
                icon = ClientIcons.More,
                description = stringResource(R.string.ft_listening_song_actions),
                onClick = onMore,
                modifier = Modifier.testTag("queue_more_" + dragTag.substringAfterLast('_')),
            )
        }
        Box(
            Modifier.width(56.dp).height(52.dp)
                .testTag(dragTag)
                .reorderHandle(reorderState, entryKey),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                ClientIcons.DragHandle,
                contentDescription = stringResource(R.string.ft_reorder),
                tint = handleTint,
                modifier = Modifier.size(26.dp),
            )
        }
    }
}

@Composable
internal fun ActionIcon(
    icon: ImageVector,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    selected: Boolean = false,
    tint: Color = MaterialTheme.colorScheme.onSurface,
) {
    IconButton(onClick = onClick, enabled = enabled, modifier = modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
        Icon(
            icon, contentDescription = description, modifier = Modifier.size(24.dp),
            tint = when {
                !enabled -> tint.copy(alpha = .32f)
                selected -> MaterialTheme.colorScheme.primary
                else -> tint
            },
        )
    }
}

internal fun clientNoticeMessageRes(notice: ClientNotice): Int = when (notice) {
    ClientNotice.INVALID_URL -> R.string.ft_notice_invalid_url
    ClientNotice.NOT_READY -> R.string.ft_notice_not_ready
    ClientNotice.SERVER_UPGRADE_REQUIRED -> R.string.ft_notice_server_upgrade_required
    ClientNotice.NETWORK -> R.string.ft_notice_network
    ClientNotice.INVALID_LOGIN -> R.string.ft_notice_invalid_login
    ClientNotice.SESSION_EXPIRED -> R.string.ft_notice_session_expired
    ClientNotice.ACCOUNT_DISABLED -> R.string.ft_notice_account_disabled
    ClientNotice.ACCOUNT_DELETED -> R.string.ft_notice_account_deleted
    ClientNotice.PASSWORD_CHANGED -> R.string.ft_notice_password_changed
    ClientNotice.CURRENT_PASSWORD_INCORRECT -> R.string.ft_settings_current_password_incorrect
    ClientNotice.REQUEST_FAILED -> R.string.ft_notice_request_failed
    ClientNotice.RATE_LIMITED -> R.string.ft_notice_rate_limited
    ClientNotice.INVALID_RESPONSE -> R.string.ft_notice_invalid_response
    ClientNotice.STORAGE_FAILED -> R.string.ft_notice_storage_failed
    ClientNotice.PAGE_LIMIT -> R.string.ft_notice_page_limit
    ClientNotice.PLAYBACK_FAILED -> R.string.ft_playback_error
    ClientNotice.SOME_SOURCES_UNAVAILABLE -> R.string.ft_notice_partial_sources
    ClientNotice.FORBIDDEN -> R.string.ft_notice_forbidden
    ClientNotice.PLAYLIST_LIMIT -> R.string.ft_listening_playlist_limit
    ClientNotice.PLAYLIST_SONG_LIMIT -> R.string.ft_listening_playlist_song_limit
    ClientNotice.EXTERNAL_TRACK_BATCH_LIMIT -> R.string.ft_listening_external_track_batch_limit
    ClientNotice.IMAGE_UPLOAD_LIMIT -> R.string.ft_listening_image_upload_limit
    ClientNotice.IMAGE_TOO_LARGE -> R.string.ft_listening_image_too_large
    ClientNotice.GOOGLE_UNAVAILABLE -> R.string.ft_notice_google_unavailable
    ClientNotice.GOOGLE_UNBOUND -> R.string.ft_notice_google_unbound
    ClientNotice.GOOGLE_CANCELLED -> R.string.ft_notice_google_cancelled
    ClientNotice.GOOGLE_FAILED -> R.string.ft_notice_google_failed
    ClientNotice.GOOGLE_NO_BROWSER -> R.string.ft_notice_google_no_browser
}

@Composable
internal fun Notice(notice: ClientNotice, modifier: Modifier = Modifier) {
    val resource = clientNoticeMessageRes(notice)
    val informational = notice in setOf(
        ClientNotice.PASSWORD_CHANGED,
        ClientNotice.PAGE_LIMIT,
        ClientNotice.SOME_SOURCES_UNAVAILABLE,
        ClientNotice.GOOGLE_CANCELLED,
    )
    Text(
        stringResource(resource),
        style = MaterialTheme.typography.bodyMedium,
        color = if (informational) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("notice_" + notice.name),
    )
}

internal fun resolveDesiredPhoneOrientation(
    isPhoneDevice: Boolean,
    inMultiWindow: Boolean,
    manualLandscapeLocked: Boolean,
    playerOverlayVisible: Boolean,
    lyricWorkbenchActive: Boolean,
    lyricTimelineActive: Boolean,
): Int = when {
    !isPhoneDevice || inMultiWindow -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
    manualLandscapeLocked -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    playerOverlayVisible && !lyricWorkbenchActive && !lyricTimelineActive -> ActivityInfo.SCREEN_ORIENTATION_USER
    else -> ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
}

internal fun formatTime(milliseconds: Long): String {
    val seconds = milliseconds.coerceAtLeast(0) / 1000
    return if (seconds >= 3600) String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3600, (seconds / 60) % 60, seconds % 60)
    else String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}
