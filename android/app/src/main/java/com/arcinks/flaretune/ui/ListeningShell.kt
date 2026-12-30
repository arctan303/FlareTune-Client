package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp as lerpDp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.compose.ui.zIndex
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.AppSurfaceStyle
import com.arcinks.flaretune.ui.theme.FlareBackdropBand
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.LocalBackdropFreezeProvider
import com.arcinks.flaretune.ui.theme.LocalFlareBackdropState
import com.arcinks.flaretune.ui.theme.currentSurfaceStyle
import com.arcinks.flaretune.ui.theme.flareBackdropSource
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import com.arcinks.flaretune.ui.theme.rememberFlareBackdropState
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

private enum class HomeSubpage { NONE, ALL_SONGS, ALL_ALBUMS, ALL_ARTISTS, FAVORITES }

private enum class PendingDrawerTarget { SETTINGS, STATS, HISTORY, SLEEP_TIMER, FAVORITES, QUEUE }

@Stable
private class SearchDiscSpinHolder {
    var readAngle: () -> Float = { 0f }
}

internal val LocalSecondaryPageActive = compositionLocalOf { true }

private fun secondaryPageDepth(route: String?): Int = when {
    route == null -> 0
    route.startsWith("artist:") || route.startsWith("album:") || route.startsWith("playlist:") -> 2
    else -> 1
}

internal fun secondaryPageTransition(forward: Boolean, offsetPx: Int): ContentTransform {
    val enterOffset = if (forward) offsetPx else -offsetPx / 3
    val exitOffset = if (forward) -offsetPx / 3 else offsetPx
    val enter = slideInHorizontally(FlareMotion.pageEnterOffsetTween()) { enterOffset } +
        fadeIn(tween(durationMillis = FlareMotion.Standard, easing = FlareMotion.StandardDecelerate))
    val exit = slideOutHorizontally(FlareMotion.pageExitOffsetTween()) { exitOffset } +
        fadeOut(tween(durationMillis = FlareMotion.Fast, easing = FlareMotion.StandardDecelerate))
    return (enter togetherWith exit).apply { targetContentZIndex = if (forward) 1f else -1f }
}

internal fun Modifier.blockInactivePage(active: Boolean): Modifier {
    if (active) return this
    return this
        .focusProperties { canFocus = false }
        .clearAndSetSemantics {}
        .pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                }
            }
        }
}


/**
 * Floating dock shell:
 * Content scrolls underneath the compact floating dock and aligned mini player.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ListeningShell(
    state: ClientUiState,
    actions: ClientActions,
    imageLoader: ImageLoader?,
    openPlayer: () -> Unit,
    openQueue: () -> Unit,
    miniPlayerActive: () -> Boolean = { true },
    playerTransitionRegistry: PlayerTransitionRegistry? = null,
    playerExpandProgress: () -> Float = { 0f },
    playerSheetMounted: () -> Boolean = { false },
    onExpandDragStart: () -> Unit = {},
    onExpandDragDelta: (Float) -> Float = { 0f },
    onExpandDragEnd: (Float) -> Unit = {},
) {
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var historyTabIndex by rememberSaveable { mutableIntStateOf(0) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    var pendingDrawerTarget by remember { mutableStateOf<PendingDrawerTarget?>(null) }
    var statsOpen by rememberSaveable { mutableStateOf(false) }
    var sleepSheetOpen by rememberSaveable { mutableStateOf(false) }
    var drawerOpen by rememberSaveable { mutableStateOf(false) }
    var homeSubpage by rememberSaveable { mutableStateOf(HomeSubpage.NONE) }
    val listeningInteractions = LocalListeningInteractions.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val safeTopInset = WindowInsets.safeDrawing.asPaddingValues().calculateTopPadding()
    val topInset = max(safeTopInset, 24.dp)
    val bottomSystemInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    // Keep a 6dp breathing gap above the system navigation bar (three-button bars included)
    // while preserving the original 14dp minimum on devices without a bottom inset.
    val compactBottomClearance = max(bottomSystemInset + 6.dp, 14.dp)

    val openStats: () -> Unit = remember(actions) {
        {
            pendingDrawerTarget = null
            drawerOpen = false
            settingsOpen = false
            historyOpen = false
            statsOpen = true
            actions.refreshPlayStats()
        }
    }
    val openDiscoverArtists: () -> Unit = remember(actions) {
        {
            pendingDrawerTarget = null
            drawerOpen = false
            settingsOpen = false
            historyOpen = false
            statsOpen = false
            homeSubpage = HomeSubpage.ALL_ARTISTS
            actions.refreshArtists()
        }
    }
    val updatedInteractions = remember(listeningInteractions, openStats, openDiscoverArtists, actions) {
        listeningInteractions?.copy(statistics = openStats, artists = openDiscoverArtists)
            ?: ListeningInteractions(
                song = {},
                createPlaylist = {},
                addToPlaylists = {},
                playlist = actions::openPlaylist,
                artists = openDiscoverArtists,
                albums = {},
                statistics = openStats,
                clearHistory = {},
                clearQueue = {},
            )
    }

    val dockMultiSelectHost = remember { DockMultiSelectHost() }
    val glassMenuHostState = remember { FlareGlassMenuHostState() }
    val backdropState = rememberFlareBackdropState()
    val openAccountDrawer: () -> Unit = remember {
        {
            pendingDrawerTarget = null
            drawerOpen = true
        }
    }

    LaunchedEffect(drawerOpen) {
        if (drawerOpen) glassMenuHostState.dismissAll()
    }

    CompositionLocalProvider(
        LocalOpenAccountDrawer provides openAccountDrawer,
        LocalAccountImageLoader provides imageLoader,
        LocalListeningInteractions provides updatedInteractions,
        LocalDockMultiSelectHost provides dockMultiSelectHost,
        LocalFlareBackdropState provides backdropState,
        LocalFlareGlassMenuHost provides glassMenuHostState,
    ) {
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        val shellMaxWidth = maxWidth
        val wideLayout = shellMaxWidth >= 840.dp
        val tabletDrawer = shellMaxWidth >= 700.dp
        val drawerWidth = if (tabletDrawer) 300.dp else minOf(300.dp, shellMaxWidth * 0.82f)
        val drawerOuterStart = if (tabletDrawer) 12.dp else 0.dp
        val drawerRightGap = if (tabletDrawer) 12.dp else 4.dp
        val density = LocalDensity.current
        val pushDistancePx = with(density) { (drawerOuterStart + drawerWidth + drawerRightGap).toPx() }
        val drawerStartHiddenPx = with(density) { (drawerOuterStart + drawerWidth).toPx() }
        val drawerScope = rememberCoroutineScope()
        val drawerProgressAnim = remember { Animatable(0f) }
        var drawerDragging by remember { mutableStateOf(false) }
        var skipNextDrawerEffect by remember { mutableStateOf(false) }
        LaunchedEffect(drawerOpen) {
            if (skipNextDrawerEffect) {
                skipNextDrawerEffect = false
                return@LaunchedEffect
            }
            if (!drawerDragging) {
                drawerProgressAnim.animateTo(
                    targetValue = if (drawerOpen) 1f else 0f,
                    animationSpec = tween(
                        durationMillis = if (drawerOpen) 250 else 210,
                        easing = FlareMotion.StandardDecelerate,
                    ),
                )
            }
        }
        val drawerVisible by remember {
            derivedStateOf { drawerOpen || drawerProgressAnim.value > 0.001f }
        }
        LaunchedEffect(drawerVisible, pendingDrawerTarget) {
            val target = pendingDrawerTarget
            if (!drawerVisible && target != null) {
                pendingDrawerTarget = null
                when (target) {
                    PendingDrawerTarget.SETTINGS -> {
                        historyOpen = false
                        statsOpen = false
                        settingsOpen = true
                    }
                    PendingDrawerTarget.STATS -> {
                        openStats()
                    }
                    PendingDrawerTarget.HISTORY -> {
                        settingsOpen = false
                        statsOpen = false
                        historyTabIndex = 0
                        historyOpen = true
                    }
                    PendingDrawerTarget.SLEEP_TIMER -> {
                        sleepSheetOpen = true
                    }
                    PendingDrawerTarget.FAVORITES -> {
                        settingsOpen = false
                        historyOpen = false
                        statsOpen = false
                        val fav = state.playlists.firstOrNull { it.kind == "favorite" }
                        if (fav != null) {
                            actions.openPlaylist(fav)
                        } else {
                            actions.navigate(MainDestination.HOME)
                            homeSubpage = HomeSubpage.FAVORITES
                            actions.refreshFavorites()
                        }
                    }
                    PendingDrawerTarget.QUEUE -> {
                        openQueue()
                    }
                }
            }
        }
        val drawerShellShape = remember(drawerProgressAnim, tabletDrawer) {
            object : androidx.compose.ui.graphics.Shape {
                override fun createOutline(
                    size: androidx.compose.ui.geometry.Size,
                    layoutDirection: LayoutDirection,
                    density: androidx.compose.ui.unit.Density,
                ): androidx.compose.ui.graphics.Outline {
                    val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                    val cornerPx = with(density) { ((if (tabletDrawer) 18.dp else 28.dp) * p).toPx() }
                    val vInsetPx = with(density) { ((if (tabletDrawer) 0.dp else 8.dp) * p).toPx() }
                    return androidx.compose.ui.graphics.Outline.Rounded(
                        androidx.compose.ui.geometry.RoundRect(
                            left = 0f,
                            top = vInsetPx,
                            right = size.width,
                            bottom = (size.height - vInsetPx).coerceAtLeast(vInsetPx),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(cornerPx, cornerPx),
                        ),
                    )
                }
            }
        }
        val closeDrawer: () -> Unit = {
            drawerDragging = false
            drawerOpen = false
        }
        val drawerDragState = rememberDraggableState { deltaPx ->
            if (pushDistancePx > 0f) {
                drawerDragging = true
                val next = (drawerProgressAnim.value + deltaPx / pushDistancePx).coerceIn(0f, 1f)
                drawerScope.launch { drawerProgressAnim.snapTo(next) }
            }
        }
        val onDrawerDragStopped: suspend kotlinx.coroutines.CoroutineScope.(Float) -> Unit = { velocity ->
            val current = drawerProgressAnim.value
            val shouldStayOpen = if (velocity < -600f) false else if (velocity > 600f) true else current >= 0.65f
            val progressVelocity = if (pushDistancePx > 1f) velocity / pushDistancePx else 0f
            if (shouldStayOpen) {
                pendingDrawerTarget = null
            }
            drawerDragging = false
            if (drawerOpen != shouldStayOpen) {
                skipNextDrawerEffect = true
                drawerOpen = shouldStayOpen
            }
            drawerScope.launch {
                drawerProgressAnim.animateTo(
                    targetValue = if (shouldStayOpen) 1f else 0f,
                    animationSpec = FlareMotion.SnappyFloatSpring,
                    initialVelocity = progressVelocity,
                )
            }
        }
        val wideDock = wideLayout && state.playback.current != null
        val fontScale = LocalDensity.current.fontScale
        val fontOverflowScale = if (fontScale > 1.3f) ((fontScale - 1f).coerceAtMost(1f)) else 0f
        val compactNavExtraHeight = if (!wideLayout) 12.dp * fontOverflowScale else 0.dp
        val compactMiniExtraHeight = if (!wideLayout) 28.dp * fontOverflowScale else 0.dp
        val wideDockExtraHeight = if (wideLayout) 26.dp * fontOverflowScale else 0.dp
        val dockHeight = if (wideLayout) FlareTokens.WideDockHeight + wideDockExtraHeight else FlareTokens.CompactNavHeight + compactNavExtraHeight
        val compactNavOnlyBottomInset = (FlareTokens.CompactNavHeight + 16.dp) + compactNavExtraHeight + compactBottomClearance
        val contentBottomInset = when {
            wideLayout -> 106.dp + wideDockExtraHeight + bottomSystemInset
            state.playback.current != null ->
                (FlareTokens.CompactMiniPlayerHeight + FlareTokens.CompactDockGap + FlareTokens.CompactNavHeight + 16.dp) +
                    compactNavExtraHeight + compactMiniExtraHeight + compactBottomClearance
            else -> compactNavOnlyBottomInset
        }
        val initialDestination = remember { state.destination }
        var homeScrollNonce by rememberSaveable { mutableIntStateOf(0) }
        var discoverScrollNonce by rememberSaveable { mutableIntStateOf(0) }
        var searchScrollNonce by rememberSaveable { mutableIntStateOf(0) }
        var libraryScrollNonce by rememberSaveable { mutableIntStateOf(0) }
        val visitedTabs = remember { mutableStateMapOf<MainDestination, Boolean>() }
        LaunchedEffect(state.destination) {
            visitedTabs[state.destination] = true
        }
        val navigateMain: (MainDestination) -> Unit = { dest ->
            val leavingAllArtists = homeSubpage == HomeSubpage.ALL_ARTISTS && state.artistQuery.isNotBlank()
            val hasSelection = state.selectedArtist != null ||
                state.selectedAlbum != null ||
                state.selectedPlaylist != null
            val atRootSameTab = dest == state.destination &&
                homeSubpage == HomeSubpage.NONE &&
                !historyOpen &&
                !settingsOpen &&
                !statsOpen &&
                !hasSelection &&
                !(dest == MainDestination.LIBRARY && state.tab != LibraryTab.CATALOG)
            homeSubpage = HomeSubpage.NONE
            historyOpen = false
            settingsOpen = false
            pendingDrawerTarget = null
            statsOpen = false
            if (leavingAllArtists) actions.refreshArtists("")
            if (atRootSameTab) {
                when (dest) {
                    MainDestination.HOME -> homeScrollNonce++
                    MainDestination.DISCOVER -> discoverScrollNonce++
                    MainDestination.SEARCH -> searchScrollNonce++
                    MainDestination.LIBRARY -> libraryScrollNonce++
                }
            } else {
                actions.navigate(dest)
            }
        }
        val detailOpen = state.selectedArtist != null ||
            state.selectedAlbum != null ||
            state.selectedPlaylist != null
        fun closeHomeSubpage() {
            val leavingAllArtists = homeSubpage == HomeSubpage.ALL_ARTISTS && state.artistQuery.isNotBlank()
            homeSubpage = HomeSubpage.NONE
            if (leavingAllArtists) actions.refreshArtists("")
            if (state.destination == MainDestination.DISCOVER &&
                (state.songLanguage != state.discoverLanguage || state.albumLanguage != state.discoverLanguage)
            ) {
                actions.selectDiscoverLanguage(state.discoverLanguage)
            }
        }
        BackHandler(enabled = homeSubpage != HomeSubpage.NONE && !historyOpen && !settingsOpen && !statsOpen && !detailOpen && !drawerOpen) {
            closeHomeSubpage()
        }
        BackHandler(enabled = historyOpen && !detailOpen && !drawerOpen) {
            historyOpen = false
        }
        BackHandler(enabled = settingsOpen && !detailOpen && !historyOpen && !drawerOpen) {
            settingsOpen = false
        }
        BackHandler(enabled = statsOpen && !detailOpen && !settingsOpen && !historyOpen && !drawerOpen) {
            statsOpen = false
        }
        BackHandler(enabled = drawerOpen || pendingDrawerTarget != null) {
            pendingDrawerTarget = null
            closeDrawer()
        }

        val overlayRouteKey = when {
            state.selectedArtist != null -> "artist:" + (state.selectedArtist.id ?: state.selectedArtist.name)
            state.selectedAlbum != null -> "album:" + state.selectedAlbum.id
            state.selectedPlaylist != null -> "playlist:" + state.selectedPlaylist.id
            historyOpen -> "history"
            settingsOpen -> "settings"
            statsOpen -> "stats"
            state.destination == MainDestination.HOME && homeSubpage != HomeSubpage.NONE -> "home:" + homeSubpage.name
            state.destination == MainDestination.DISCOVER && homeSubpage != HomeSubpage.NONE -> "discover:" + homeSubpage.name
            state.destination == MainDestination.LIBRARY && state.tab != LibraryTab.CATALOG -> "library:" + state.tab.name
            else -> null
        }
        val hasOverlay = overlayRouteKey != null
        val context = LocalContext.current
        val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
        val collapseMiniIntoSearchOrb = !wideLayout &&
            state.destination == MainDestination.SEARCH &&
            !hasOverlay &&
            state.playback.current != null
        val searchMorphAnim = remember { Animatable(if (collapseMiniIntoSearchOrb) 1f else 0f) }
        LaunchedEffect(collapseMiniIntoSearchOrb, animatorsEnabled) {
            val target = if (collapseMiniIntoSearchOrb) 1f else 0f
            if (!animatorsEnabled) {
                searchMorphAnim.snapTo(target)
            } else {
                searchMorphAnim.animateTo(
                    targetValue = target,
                    animationSpec = spring(dampingRatio = 0.82f, stiffness = 26f, visibilityThreshold = 0.002f),
                )
            }
        }
        val discSpinHolder = remember { SearchDiscSpinHolder() }
        val discAngleProvider: () -> Float = remember(discSpinHolder) {
            { discSpinHolder.readAngle() }
        }
        val freezeBackdropState = remember(playerExpandProgress) {
            derivedStateOf { playerExpandProgress() > 0.001f }
        }
        val overlayTransition = updateTransition(overlayRouteKey, label = "shell_overlay_route")
        val overlayBackdropProgress = overlayTransition.animateFloat(
            transitionSpec = {
                if (targetState != null) FlareMotion.pageEnterTween() else FlareMotion.pageExitTween()
            },
            label = "shell_overlay_backdrop",
        ) { route -> if (route != null) 1f else 0f }
        val layoutDirection = LocalLayoutDirection.current
        val forwardSign = if (layoutDirection == LayoutDirection.Ltr) 1 else -1
        val overlayOffsetPx = with(density) { (if (wideLayout) 72.dp else 52.dp).roundToPx() } * forwardSign
        val backdropParallaxPx = with(density) { FlareMotion.SecondaryParallaxOffset.toPx() } * forwardSign
        val dockOffsetPx = with(density) { 20.dp.roundToPx() }
        val expectedMultiSelectOwner = when {
            overlayRouteKey == "history" -> "history"
            overlayRouteKey == "home:" + HomeSubpage.ALL_SONGS.name ||
                overlayRouteKey == "discover:" + HomeSubpage.ALL_SONGS.name -> "all_songs"
            overlayRouteKey != null && (overlayRouteKey.startsWith("album:") || overlayRouteKey.startsWith("playlist:")) ->
                overlayRouteKey
            overlayRouteKey == null && state.destination == MainDestination.SEARCH -> "search"
            else -> null
        }
        LaunchedEffect(expectedMultiSelectOwner) {
            dockMultiSelectHost.retainOwner(expectedMultiSelectOwner)
        }
        LaunchedEffect(state.destination, overlayRouteKey) {
            glassMenuHostState.dismissAll()
        }
        LaunchedEffect(hasOverlay, drawerOpen) {
            actions.setSecondaryOverlayActive(hasOverlay || drawerOpen)
        }
        DisposableEffect(Unit) {
            onDispose { actions.setSecondaryOverlayActive(false) }
        }
        LaunchedEffect(state.destination, hasOverlay, drawerOpen, sleepSheetOpen, miniPlayerActive) {
            snapshotFlow {
                state.destination != MainDestination.SEARCH || hasOverlay || drawerOpen || sleepSheetOpen || !miniPlayerActive()
            }.collect { clearFocus ->
                if (clearFocus) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
            }
        }
        val pageBackground = MaterialTheme.colorScheme.background

        // Main shell (tabs + overlays + floating dock) pushes rightward as a whole when the Spotify drawer opens.
        Box(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                    if (p > 0.001f) {
                        translationX = pushDistancePx * p
                        shape = drawerShellShape
                        clip = true
                        shadowElevation = with(density) { (10.dp * p).toPx() }
                    }
                }
                .background(pageBackground),
        ) {
        // Main content spans full height and scrolls underneath both the status bar and the floating dock.
        val latestHasOverlay by rememberUpdatedState(hasOverlay)
        val tabBackdropFreeze: () -> Boolean = remember(freezeBackdropState) {
            { freezeBackdropState.value || latestHasOverlay }
        }
        val overlayBackdropFreeze: () -> Boolean = remember(freezeBackdropState) {
            { freezeBackdropState.value }
        }
        val menuOpen = glassMenuHostState.active != null
        Box(
            Modifier.fillMaxSize()
                .flareBackdropSource(
                    state = backdropState,
                    bandHeight = maxOf(contentBottomInset + 48.dp, 240.dp),
                    freeze = { freezeBackdropState.value },
                )
                .focusProperties { canFocus = !menuOpen }
                .then(if (drawerOpen || menuOpen) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer {
                        val p = overlayBackdropProgress.value.coerceIn(0f, 1f)
                        if (p > 0.001f) {
                            translationX = -backdropParallaxPx * p
                        }
                    }
                    .drawWithContent {
                        drawContent()
                        val p = overlayBackdropProgress.value.coerceIn(0f, 1f)
                        if (p > 0.001f) {
                            drawRect(Color.Black, alpha = FlareMotion.SecondaryBackdropDimAlpha * p)
                        }
                    },
            ) {
            CompositionLocalProvider(LocalBackdropFreezeProvider provides tabBackdropFreeze) {
            MainDestination.entries.forEach { tab ->
                if (tab == state.destination || visitedTabs[tab] == true) {
                    key(tab) {
                        val isCurrentTab = state.destination == tab
                        val isActiveTab = isCurrentTab && !hasOverlay
                        val initialAlpha = if (tab == initialDestination) 1f else 0f
                        val tabAlphaAnim = remember { Animatable(initialAlpha) }
                        val initialOffset = if (tab == initialDestination) {
                            0f
                        } else if (tab.ordinal >= state.destination.ordinal) {
                            0.024f
                        } else {
                            -0.024f
                        }
                        val tabOffsetAnim = remember { Animatable(initialOffset) }
                        LaunchedEffect(isCurrentTab, state.destination) {
                            val targetOffset = when {
                                isCurrentTab -> 0f
                                tab.ordinal < state.destination.ordinal -> -0.024f
                                else -> 0.024f
                            }
                            if (!isCurrentTab && tabAlphaAnim.value <= 0.001f) {
                                tabOffsetAnim.snapTo(targetOffset)
                                return@LaunchedEffect
                            }
                            launch {
                                tabAlphaAnim.animateTo(
                                    targetValue = if (isCurrentTab) 1f else 0f,
                                    animationSpec = tween(
                                        durationMillis = if (isCurrentTab) 190 else FlareMotion.Fast,
                                        easing = FlareMotion.StandardDecelerate,
                                    ),
                                )
                            }
                            launch {
                                tabOffsetAnim.animateTo(
                                    targetValue = targetOffset,
                                    animationSpec = tween(durationMillis = 200, easing = FlareMotion.StandardDecelerate),
                                )
                            }
                        }
                        Box(
                            Modifier
                                .fillMaxSize()
                                .zIndex(if (isCurrentTab) 1f else 0f)
                                .focusProperties {
                                    canFocus = isActiveTab && !drawerOpen && !sleepSheetOpen && miniPlayerActive()
                                }
                                .then(if (!isActiveTab) Modifier.clearAndSetSemantics {} else Modifier)
                                .pointerInput(isActiveTab) {
                                    if (!isActiveTab) {
                                        awaitPointerEventScope {
                                            while (true) {
                                                awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                                            }
                                        }
                                    }
                                }
                                .graphicsLayer {
                                    alpha = tabAlphaAnim.value
                                    translationX = size.width * tabOffsetAnim.value
                                }
                                .drawWithContent {
                                    if (tabAlphaAnim.value > 0.005f) {
                                        drawContent()
                                    }
                                }
                                .background(pageBackground),
                        ) {
                            when (tab) {
                                MainDestination.HOME -> {
                                    val openHomeFavoritesFallback: () -> Unit = remember(actions) {
                                        {
                                            homeSubpage = HomeSubpage.FAVORITES
                                            actions.refreshFavorites()
                                        }
                                    }
                                    val openHomeHistory: () -> Unit = remember {
                                        {
                                            historyTabIndex = 0
                                            historyOpen = true
                                        }
                                    }
                                    val openHomeSongs: () -> Unit = remember(actions) {
                                        { actions.prepareSongCatalog(); homeSubpage = HomeSubpage.ALL_SONGS }
                                    }
                                    val latestOpenQueue by rememberUpdatedState(openQueue)
                                    val openHomeQueue: () -> Unit = remember { { latestOpenQueue() } }
                                    HomeScreen(
                                        state = rememberHomeFeedUiState(state),
                                        actions = actions,
                                        loader = imageLoader,
                                        openFavoritesFallback = openHomeFavoritesFallback,
                                        openHistory = openHomeHistory,
                                        openQueue = openHomeQueue,
                                        openAllSongs = openHomeSongs,
                                        topInset = topInset,
                                        bottomInset = contentBottomInset,
                                        scrollToTopNonce = homeScrollNonce,
                                    )
                                }
                                MainDestination.DISCOVER -> DiscoverScreen(
                                    state = state,
                                    actions = actions,
                                    loader = imageLoader,
                                    openAllSongs = { homeSubpage = HomeSubpage.ALL_SONGS },
                                    openAllAlbums = { homeSubpage = HomeSubpage.ALL_ALBUMS },
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    scrollToTopNonce = discoverScrollNonce,
                                )
                                MainDestination.SEARCH -> {
                                    val isVisibleTab by remember(isCurrentTab) {
                                        derivedStateOf { isCurrentTab || tabAlphaAnim.value > 0.005f }
                                    }
                                    ListeningSearchPage(
                                        state = state,
                                        actions = actions,
                                        loader = imageLoader,
                                        topInset = topInset,
                                        bottomInset = if (collapseMiniIntoSearchOrb) compactNavOnlyBottomInset else contentBottomInset,
                                        scrollToTopNonce = searchScrollNonce,
                                        isActiveTab = isActiveTab,
                                        backdropActive = isVisibleTab,
                                    )
                                }
                                MainDestination.LIBRARY -> ListeningLibraryOverview(
                                    state = state,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    scrollToTopNonce = libraryScrollNonce,
                                )
                            }
                        }
                    }
                }
            }
            }
            }

            val overlayTopScrim = remember(pageBackground) {
                Brush.verticalGradient(
                    0f to pageBackground.copy(alpha = 0.88f),
                    1f to pageBackground.copy(alpha = 0f),
                )
            }
            overlayTransition.AnimatedContent(
                modifier = Modifier.fillMaxSize().clipToBounds().zIndex(2f),
                transitionSpec = {
                    secondaryPageTransition(
                        forward = secondaryPageDepth(targetState) >= secondaryPageDepth(initialState),
                        offsetPx = overlayOffsetPx,
                    ) using null
                },
            ) { activeOverlay ->
                val isCurrentPage = activeOverlay == overlayRouteKey
                if (activeOverlay != null) {
                    // Closing a detail clears its selected entity immediately. Keep its last frame for the exit.
                    val lastActiveState = remember { mutableStateOf(state, referentialEqualityPolicy()) }
                    val pageState = if (isCurrentPage) state else lastActiveState.value
                    if (isCurrentPage) SideEffect { lastActiveState.value = state }
                    val pageActive = isCurrentPage && !drawerOpen
                    Box(Modifier.fillMaxSize().background(pageBackground).blockInactivePage(pageActive)) {
                        CompositionLocalProvider(
                            LocalSecondaryPageActive provides pageActive,
                            LocalBackdropFreezeProvider provides overlayBackdropFreeze,
                        ) {
                            when {
                                activeOverlay.startsWith("artist:") ->
                                    ListeningArtistPage(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay.startsWith("album:") ->
                                    AlbumScreen(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay.startsWith("playlist:") ->
                                    ListeningPlaylistDetailPage(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay == "history" -> PlayHistoryPage(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onOpenQueue = openQueue,
                                    selectedTabIndex = historyTabIndex,
                                    onSelectTabIndex = { historyTabIndex = it },
                                    onBack = { historyOpen = false },
                                )
                                activeOverlay == "settings" -> SettingsScreen(
                                    state = pageState,
                                    actions = actions,
                                    topInset = topInset,
                                    bottomInset = if (wideLayout) bottomSystemInset else compactBottomClearance,
                                    onBack = { settingsOpen = false },
                                    onOpenSleepTimer = { sleepSheetOpen = true },
                                )
                                activeOverlay == "stats" -> ListeningStatsPage(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = { statsOpen = false },
                                )
                                activeOverlay == "discover:" + HomeSubpage.ALL_SONGS.name -> HomeAllSongsScreen(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = ::closeHomeSubpage,
                                )
                                activeOverlay == "discover:" + HomeSubpage.ALL_ALBUMS.name -> HomeAllAlbumsScreen(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = ::closeHomeSubpage,
                                )
                                activeOverlay == "discover:" + HomeSubpage.ALL_ARTISTS.name ||
                                    activeOverlay == "home:" + HomeSubpage.ALL_ARTISTS.name -> ArtistBrowsePage(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = ::closeHomeSubpage,
                                )
                                activeOverlay == "home:" + HomeSubpage.ALL_SONGS.name -> HomeAllSongsScreen(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = ::closeHomeSubpage,
                                )
                                activeOverlay == "home:" + HomeSubpage.ALL_ALBUMS.name -> HomeAllAlbumsScreen(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    onBack = ::closeHomeSubpage,
                                )
                                activeOverlay == "home:" + HomeSubpage.FAVORITES.name -> CatalogScreen(
                                    state = pageState,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    showFavorites = true,
                                    onCloseFavorites = ::closeHomeSubpage,
                                )
                                else -> CatalogScreen(pageState, actions, imageLoader, topInset, contentBottomInset)
                            }
                        }
                        if (topInset > 0.dp) {
                            Box(
                                Modifier.align(Alignment.TopCenter)
                                    .fillMaxWidth()
                                    .height(topInset)
                                    .background(overlayTopScrim),
                            )
                        }
                    }
                } else {
                    Spacer(Modifier.fillMaxSize())
                }
            }
        }

        overlayTransition.AnimatedVisibility(
            visible = { route -> route != "settings" },
            modifier = Modifier.align(Alignment.BottomCenter)
                .blockInactivePage(overlayRouteKey != "settings" && !drawerOpen),
            enter = slideInVertically(tween(200, delayMillis = 50, easing = FastOutSlowInEasing)) { dockOffsetPx } +
                fadeIn(tween(170, delayMillis = 50)),
            exit = slideOutVertically(tween(190, easing = FastOutSlowInEasing)) { dockOffsetPx } +
                fadeOut(tween(150)),
        ) {
            if (wideLayout) {
                // Wide dock overlay: floating side-by-side navigation & mini player.
                Box(
                    Modifier.fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = FlareTokens.FloatingDockHorizontalPadding, vertical = 10.dp),
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    val coldRevealFinished = LocalColdHomeRevealFinished.current
                    val wideDockTotalWidth = ((shellMaxWidth - 40.dp) * 0.80f).coerceIn(720.dp, 940.dp)
                    val wideDockGap = 12.dp
                    val wideMiniMinWidth = 352.dp
                    val wideNavMaxWithMini = (wideDockTotalWidth - wideDockGap - wideMiniMinWidth).coerceAtLeast(350.dp)
                    val wideNavWithMiniWidth = ((wideDockTotalWidth - wideDockGap) * 0.57f)
                        .coerceIn(350.dp, 530.dp)
                        .coerceAtMost(wideNavMaxWithMini)
                    val wideNavTargetWidth = if (state.playback.current != null) {
                        wideNavWithMiniWidth
                    } else {
                        ((shellMaxWidth - 40.dp) * 0.48f).coerceIn(400.dp, 530.dp)
                    }
                    val wideNavWidth by animateDpAsState(
                        targetValue = wideNavTargetWidth,
                        animationSpec = if (coldRevealFinished) FlareMotion.gentleSpring() else snap(),
                        label = "wide_nav_width",
                    )
                    val wideMiniWidth = (wideDockTotalWidth - wideDockGap - wideNavWithMiniWidth).coerceIn(wideMiniMinWidth, 410.dp)
                    Row(
                        Modifier
                            .graphicsLayer {
                                val p = playerExpandProgress().coerceIn(0f, 1f)
                                if (p > 0.001f) {
                                    alpha = 1f - 0.35f * p
                                }
                            }
                            .then(if (wideDock) Modifier.testTag("dock_wide") else Modifier.testTag("dock_compact")),
                        horizontalArrangement = Arrangement.spacedBy(wideDockGap, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ShellNavigationOrMultiSelectDock(
                            dockMultiSelectHost = dockMultiSelectHost,
                            destination = state.destination,
                            mixedLibrary = state.personalLibrary != null,
                            navigate = navigateMain,
                            dockHeight = dockHeight,
                            wideStyle = true,
                            modifier = Modifier.width(wideNavWidth),
                        )
                        AnimatedVisibility(
                            visible = state.playback.current != null,
                            enter = fadeIn(FlareMotion.standardTween()) +
                                if (coldRevealFinished) {
                                    expandHorizontally(FlareMotion.gentleSpring(), expandFrom = Alignment.Start)
                                } else {
                                    slideInHorizontally(FlareMotion.standardTween()) { it / 12 }
                                },
                            exit = fadeOut(FlareMotion.fastTween()) +
                                shrinkHorizontally(FlareMotion.standardTween(), shrinkTowards = Alignment.Start),
                        ) {
                            ShellMiniPlayer(
                                playback = state.playback,
                                translationEnabled = state.translationEnabled,
                                syncedQueueSourceLabel = state.syncedQueueSourceLabel,
                                actions = actions,
                                loader = imageLoader,
                                openPlayer = openPlayer,
                                dockHeight = dockHeight,
                                wideStyle = true,
                                miniPlayerActive = miniPlayerActive,
                                playerTransitionRegistry = playerTransitionRegistry,
                                playerExpandProgress = playerExpandProgress,
                                playerSheetMounted = playerSheetMounted,
                                onExpandDragStart = onExpandDragStart,
                                onExpandDragDelta = onExpandDragDelta,
                                onExpandDragEnd = onExpandDragEnd,
                                modifier = Modifier.width(wideMiniWidth),
                            )
                        }
                    }
                }
            } else {
                // Compact / floating-window dock: split [Home · Discover · Library] capsule + circular Search/vinyl glass orb.
                val compactHorizontalMargin = if (shellMaxWidth < 360.dp) 10.dp else FlareTokens.CompactDockHorizontalMargin
                val compactBottomClearancePx = with(density) { compactBottomClearance.toPx() }
                val miniRestingHeight = FlareTokens.CompactMiniPlayerHeight + compactMiniExtraHeight
                val navTopYOffset = compactBottomClearance + dockHeight + FlareTokens.CompactDockGap
                val searchMorphProvider = remember(searchMorphAnim) {
                    { searchMorphAnim.value.coerceIn(0f, 1f) }
                }
                val showCompactMiniPlayer by remember(searchMorphAnim) {
                    derivedStateOf { searchMorphAnim.value < 0.985f }
                }
                Box(
                    Modifier.fillMaxWidth()
                        .padding(horizontal = compactHorizontalMargin)
                        .testTag("dock_compact"),
                ) {
                    Column(
                        Modifier.fillMaxWidth()
                            .align(Alignment.BottomCenter)
                            .zIndex(1f)
                            .graphicsLayer {
                                val p = playerExpandProgress().coerceIn(0f, 1f)
                                translationY = (size.height + compactBottomClearancePx) * p
                                alpha = 1f - (p / 0.36f).coerceIn(0f, 1f)
                            }
                            // Consume taps on the capsule chrome, inter-tab padding, and bottom gesture clearance without merging child semantics.
                            .pointerInput(Unit) {
                                awaitPointerEventScope {
                                    while (true) {
                                        val event = awaitPointerEvent(PointerEventPass.Main)
                                        event.changes.forEach { it.consume() }
                                    }
                                }
                            },
                    ) {
                        ShellNavigationOrMultiSelectDock(
                            dockMultiSelectHost = dockMultiSelectHost,
                            destination = state.destination,
                            mixedLibrary = state.personalLibrary != null,
                            navigate = navigateMain,
                            dockHeight = dockHeight,
                            wideStyle = false,
                            playback = state.playback,
                            imageLoader = imageLoader,
                            openPlayer = openPlayer,
                            collapseMiniIntoSearchOrb = collapseMiniIntoSearchOrb,
                            animatorsEnabled = animatorsEnabled,
                            miniPlayerActive = miniPlayerActive,
                            discSpinHolder = discSpinHolder,
                            searchMorphProgress = searchMorphProvider,
                            playerTransitionRegistry = playerTransitionRegistry,
                            playerExpandProgress = playerExpandProgress,
                            playerSheetMounted = playerSheetMounted,
                        )
                        Spacer(Modifier.height(compactBottomClearance))
                    }
                    if (state.playback.current != null && showCompactMiniPlayer) {
                        ShellMiniPlayer(
                            playback = state.playback,
                            translationEnabled = state.translationEnabled,
                            syncedQueueSourceLabel = state.syncedQueueSourceLabel,
                            actions = actions,
                            loader = imageLoader,
                            openPlayer = openPlayer,
                            dockHeight = miniRestingHeight,
                            wideStyle = false,
                            miniPlayerActive = miniPlayerActive,
                            playerTransitionRegistry = playerTransitionRegistry,
                            playerExpandProgress = playerExpandProgress,
                            playerSheetMounted = playerSheetMounted,
                            onExpandDragStart = onExpandDragStart,
                            onExpandDragDelta = onExpandDragDelta,
                            onExpandDragEnd = onExpandDragEnd,
                            searchMorphProgress = searchMorphProvider,
                            searchMorphDropDistance = navTopYOffset - compactBottomClearance,
                            searchMorphDiscAngleProvider = discAngleProvider,
                            searchMorphOrbSize = dockHeight,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .zIndex(2f)
                                .padding(bottom = navTopYOffset)
                                .fillMaxWidth()
                                .height(miniRestingHeight),
                        )
                    }
                }
            }
        }
        FlareGlassMenuHostOverlay(
            hostState = glassMenuHostState,
            topInset = topInset,
            bottomInset = bottomSystemInset,
            modifier = Modifier.fillMaxSize().zIndex(45f),
        )
        if (drawerVisible) {
            val scrimMaxAlpha = if (isFlareDarkTheme()) 0.48f else 0.22f
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(50f)
                    .drawBehind {
                        val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                        if (p > 0.001f) drawRect(Color.Black, alpha = scrimMaxAlpha * p)
                    }
                    .draggable(
                        orientation = Orientation.Horizontal,
                        state = drawerDragState,
                        onDragStopped = onDrawerDragStopped,
                    )
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        enabled = drawerOpen,
                        onClick = closeDrawer,
                    )
                    .testTag("drawer_scrim"),
            )
        }
        }
        if (drawerVisible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(
                        start = drawerOuterStart,
                        top = if (tabletDrawer) max(safeTopInset, 10.dp) else 0.dp,
                        bottom = if (tabletDrawer) max(bottomSystemInset, 12.dp) else 0.dp,
                    ),
            ) {
                SpotifyAccountDrawer(
                    state = state,
                    actions = actions,
                    tabletMode = tabletDrawer,
                    topInset = safeTopInset,
                    bottomInset = bottomSystemInset,
                    onClose = closeDrawer,
                    onOpenFavorites = {
                        pendingDrawerTarget = PendingDrawerTarget.FAVORITES
                    },
                    onOpenQueue = {
                        pendingDrawerTarget = PendingDrawerTarget.QUEUE
                    },
                    onOpenStats = {
                        pendingDrawerTarget = PendingDrawerTarget.STATS
                    },
                    onOpenHistory = {
                        pendingDrawerTarget = PendingDrawerTarget.HISTORY
                    },
                    onOpenSleepTimer = {
                        pendingDrawerTarget = PendingDrawerTarget.SLEEP_TIMER
                    },
                    onOpenSettings = {
                        pendingDrawerTarget = PendingDrawerTarget.SETTINGS
                    },
                    modifier = Modifier
                        .width(drawerWidth)
                        .graphicsLayer {
                            val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                            translationX = -drawerStartHiddenPx * (1f - p)
                        }
                        .draggable(
                            orientation = Orientation.Horizontal,
                            state = drawerDragState,
                            onDragStopped = onDrawerDragStopped,
                        ),
                )
            }
        }
        if (sleepSheetOpen) {
            SleepTimerSheet(
                actions = actions,
                hasCurrentTrack = state.playback.current != null,
                onDismiss = { sleepSheetOpen = false },
            )
        }
    }
    }
}

@Composable
private fun ShellNavigationOrMultiSelectDock(
    dockMultiSelectHost: DockMultiSelectHost,
    destination: MainDestination,
    mixedLibrary: Boolean,
    navigate: (MainDestination) -> Unit,
    modifier: Modifier = Modifier,
    dockHeight: Dp = FlareTokens.CompactNavHeight,
    wideStyle: Boolean = false,
    playback: PlaybackSnapshot? = null,
    imageLoader: ImageLoader? = null,
    openPlayer: () -> Unit = {},
    collapseMiniIntoSearchOrb: Boolean = false,
    animatorsEnabled: Boolean = true,
    miniPlayerActive: () -> Boolean = { true },
    discSpinHolder: SearchDiscSpinHolder? = null,
    searchMorphProgress: () -> Float = { 0f },
    playerTransitionRegistry: PlayerTransitionRegistry? = null,
    playerExpandProgress: () -> Float = { 0f },
    playerSheetMounted: () -> Boolean = { false },
) {
    val activeConfig = dockMultiSelectHost.activeConfig
    var lastConfig by remember { mutableStateOf<DockMultiSelectConfig?>(null) }
    if (activeConfig != null) lastConfig = activeConfig
    if (!wideStyle) {
        // Compact keeps the 3+1 silhouette in both modes: capsule swaps tabs <-> batch actions,
        // orb swaps search/vinyl <-> primary batch action. Only slot contents cross-fade.
        CompactSplitNavigation(
            destination = destination,
            mixedLibrary = mixedLibrary,
            navigate = navigate,
            dockHeight = dockHeight,
            playback = playback,
            imageLoader = imageLoader,
            openPlayer = openPlayer,
            collapseMiniIntoSearchOrb = collapseMiniIntoSearchOrb,
            animatorsEnabled = animatorsEnabled,
            miniPlayerActive = miniPlayerActive,
            discSpinHolder = discSpinHolder,
            searchMorphProgress = searchMorphProgress,
            playerTransitionRegistry = playerTransitionRegistry,
            playerExpandProgress = playerExpandProgress,
            playerSheetMounted = playerSheetMounted,
            multiSelectActive = activeConfig != null,
            multiSelectConfig = activeConfig ?: lastConfig,
            onMultiSelectAction = dockMultiSelectHost::dispatch,
            modifier = modifier,
        )
        return
    }
    AnimatedContent(
        targetState = activeConfig != null,
        modifier = modifier,
        transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(130)) },
        label = "dock_nav_or_multiselect",
    ) { isMultiSelect ->
        val renderConfig = activeConfig ?: lastConfig
        if (isMultiSelect && renderConfig != null) {
            DockMultiSelectBar(
                config = renderConfig,
                onAction = dockMultiSelectHost::dispatch,
                dockHeight = dockHeight,
                wideStyle = wideStyle,
            )
        } else {
            MainNavigation(
                destination = destination,
                mixedLibrary = mixedLibrary,
                navigate = navigate,
                dockHeight = dockHeight,
                wideStyle = wideStyle,
                playback = playback,
                imageLoader = imageLoader,
                openPlayer = openPlayer,
                collapseMiniIntoSearchOrb = collapseMiniIntoSearchOrb,
                animatorsEnabled = animatorsEnabled,
                miniPlayerActive = miniPlayerActive,
                discSpinHolder = discSpinHolder,
                searchMorphProgress = searchMorphProgress,
                playerTransitionRegistry = playerTransitionRegistry,
                playerExpandProgress = playerExpandProgress,
                playerSheetMounted = playerSheetMounted,
            )
        }
    }
}

@Composable
private fun MainNavigation(
    destination: MainDestination,
    mixedLibrary: Boolean,
    navigate: (MainDestination) -> Unit,
    modifier: Modifier = Modifier,
    dockHeight: Dp = FlareTokens.CompactNavHeight,
    wideStyle: Boolean = false,
    playback: PlaybackSnapshot? = null,
    imageLoader: ImageLoader? = null,
    openPlayer: () -> Unit = {},
    collapseMiniIntoSearchOrb: Boolean = false,
    animatorsEnabled: Boolean = true,
    miniPlayerActive: () -> Boolean = { true },
    discSpinHolder: SearchDiscSpinHolder? = null,
    searchMorphProgress: () -> Float = { 0f },
    playerTransitionRegistry: PlayerTransitionRegistry? = null,
    playerExpandProgress: () -> Float = { 0f },
    playerSheetMounted: () -> Boolean = { false },
) {
    if (!wideStyle) {
        CompactSplitNavigation(
            destination = destination,
            mixedLibrary = mixedLibrary,
            navigate = navigate,
            dockHeight = dockHeight,
            playback = playback,
            imageLoader = imageLoader,
            openPlayer = openPlayer,
            collapseMiniIntoSearchOrb = collapseMiniIntoSearchOrb,
            animatorsEnabled = animatorsEnabled,
            miniPlayerActive = miniPlayerActive,
            discSpinHolder = discSpinHolder,
            searchMorphProgress = searchMorphProgress,
            playerTransitionRegistry = playerTransitionRegistry,
            playerExpandProgress = playerExpandProgress,
            playerSheetMounted = playerSheetMounted,
            modifier = modifier,
        )
        return
    }
    val dark = isFlareDarkTheme()
    val clearGlass = currentSurfaceStyle() == AppSurfaceStyle.CLEAR
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val destinations = MainDestination.entries
    val navShape = RoundedCornerShape(FlareTokens.WideDockRadius)
    val horizontalPad = 6.dp
    val verticalPad = 5.dp
    val tabIndex = destination.ordinal.coerceIn(0, destinations.lastIndex)
    val indicatorShape = RoundedCornerShape(23.dp)
    Box(
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .flareGlassSurface(
                shape = navShape,
                dark = dark,
                elevation = 14.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            Modifier.fillMaxSize().padding(horizontal = horizontalPad, vertical = verticalPad),
        ) {
            val slotWidth = maxWidth / destinations.size
            val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
            val maxIndicatorXPx = slotWidthPx * (destinations.size - 1)
            var scrubbing by remember { mutableStateOf(false) }
            var scrubHoverIndex by remember { mutableIntStateOf(tabIndex) }
            var scrubOffsetXPx by remember { mutableFloatStateOf(tabIndex * slotWidthPx) }
            var lastSlotWidthPx by remember { mutableFloatStateOf(0f) }
            var wasScrubbing by remember { mutableStateOf(false) }
            val indicatorXPx = remember { Animatable(tabIndex * slotWidthPx) }
            val latestTabIndex by rememberUpdatedState(tabIndex)
            val latestNavigate by rememberUpdatedState(navigate)
            val latestSlotWidthPx by rememberUpdatedState(slotWidthPx)
            val latestMaxIndicatorXPx by rememberUpdatedState(maxIndicatorXPx)
            LaunchedEffect(tabIndex, slotWidthPx, scrubbing) {
                val targetX = tabIndex * slotWidthPx
                if (scrubbing) {
                    wasScrubbing = true
                    return@LaunchedEffect
                }
                if (lastSlotWidthPx != slotWidthPx) {
                    lastSlotWidthPx = slotWidthPx
                    wasScrubbing = false
                    indicatorXPx.snapTo(targetX)
                } else {
                    if (wasScrubbing) {
                        wasScrubbing = false
                        indicatorXPx.snapTo(scrubOffsetXPx.coerceIn(0f, maxIndicatorXPx))
                    }
                    indicatorXPx.animateTo(
                        targetValue = targetX,
                        animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
                    )
                }
            }
            val bubbleScaleX by animateFloatAsState(
                targetValue = if (scrubbing) 1.08f else 1f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
                label = "nav_bubble_scale_x",
            )
            val bubbleScaleY by animateFloatAsState(
                targetValue = if (scrubbing) 1.07f else 1f,
                animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
                label = "nav_bubble_scale_y",
            )
            val indicatorFillTop by animateColorAsState(
                targetValue = when {
                    scrubbing && dark -> Color.White.copy(alpha = if (clearGlass) 0.16f else 0.22f)
                    scrubbing -> Color.Black.copy(alpha = if (clearGlass) 0.14f else 0.14f)
                    dark -> Color.White.copy(alpha = if (clearGlass) 0.10f else 0.14f)
                    else -> Color.Black.copy(alpha = if (clearGlass) 0.10f else 0.08f)
                },
                animationSpec = tween(140),
                label = "nav_bubble_fill_top",
            )
            val indicatorFillBottom by animateColorAsState(
                targetValue = when {
                    scrubbing && dark -> Color.White.copy(alpha = if (clearGlass) 0.14f else 0.16f)
                    scrubbing -> Color.Black.copy(alpha = if (clearGlass) 0.12f else 0.10f)
                    dark -> Color.White.copy(alpha = if (clearGlass) 0.10f else 0.08f)
                    else -> Color.Black.copy(alpha = if (clearGlass) 0.10f else 0.05f)
                },
                animationSpec = tween(140),
                label = "nav_bubble_fill_bottom",
            )
            val indicatorBorderTop by animateColorAsState(
                targetValue = Color.Transparent,
                animationSpec = tween(140),
                label = "nav_bubble_border_top",
            )
            val indicatorBorderBottom by animateColorAsState(
                targetValue = Color.Transparent,
                animationSpec = tween(140),
                label = "nav_bubble_border_bottom",
            )
            val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
            val latestIsRtl by rememberUpdatedState(isRtl)
            val dragModifier = Modifier.pointerInput(Unit) {
                val longPressTimeoutMs = 160L
                val touchSlop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val startX = down.position.x
                    var lastX = startX
                    var activeScrub = false
                    val downTime = down.uptimeMillis
                    var currentHover = latestTabIndex

                    fun toLogicalX(rawX: Float, slotW: Float): Float {
                        val totalW = slotW * destinations.size
                        return if (latestIsRtl) (totalW - rawX).coerceIn(0f, totalW) else rawX.coerceIn(0f, totalW)
                    }

                    fun enterScrub(x: Float) {
                        activeScrub = true
                        val slotW = latestSlotWidthPx
                        val maxX = latestMaxIndicatorXPx
                        val logicalX = toLogicalX(x, slotW)
                        val idx = (logicalX / slotW).toInt().coerceIn(0, destinations.lastIndex)
                        currentHover = idx
                        scrubHoverIndex = idx
                        scrubOffsetXPx = (logicalX - slotW * 0.5f).coerceIn(0f, maxX)
                        scrubbing = true
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    }

                    try {
                        while (true) {
                            if (!activeScrub) {
                                val elapsed = currentEvent.changes.firstOrNull { it.id == down.id }?.uptimeMillis?.let { it - downTime } ?: 0L
                                val remainingMs = (longPressTimeoutMs - elapsed).coerceAtLeast(1L)
                                val event = withTimeoutOrNull(remainingMs) {
                                    awaitPointerEvent(PointerEventPass.Initial)
                                }
                                if (event == null) {
                                    enterScrub(lastX)
                                    continue
                                }
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) break
                                lastX = change.position.x
                                if (abs(lastX - startX) > touchSlop) {
                                    change.consume()
                                    enterScrub(lastX)
                                }
                            } else {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    val target = destinations[currentHover]
                                    scrubbing = false
                                    if (currentHover != latestTabIndex) {
                                        latestNavigate(target)
                                    }
                                    break
                                }
                                lastX = change.position.x
                                val slotW = latestSlotWidthPx
                                val maxX = latestMaxIndicatorXPx
                                val logicalX = toLogicalX(lastX, slotW)
                                scrubOffsetXPx = (logicalX - slotW * 0.5f).coerceIn(0f, maxX)
                                val nextHover = (logicalX / slotW).toInt().coerceIn(0, destinations.lastIndex)
                                if (nextHover != currentHover) {
                                    currentHover = nextHover
                                    scrubHoverIndex = nextHover
                                    haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                }
                            }
                        }
                    } finally {
                        if (activeScrub) {
                            scrubbing = false
                        }
                    }
                }
            }
            Box(
                Modifier
                    .width(slotWidth)
                    .fillMaxHeight()
                    .graphicsLayer {
                        val logicalOffset = if (scrubbing) scrubOffsetXPx else indicatorXPx.value
                        translationX = if (isRtl) -logicalOffset else logicalOffset
                        scaleX = bubbleScaleX
                        scaleY = bubbleScaleY
                    }
                    .clip(indicatorShape)
                    .background(Brush.verticalGradient(listOf(indicatorFillTop, indicatorFillBottom)))
                    .border(0.6.dp, Brush.verticalGradient(listOf(indicatorBorderTop, indicatorBorderBottom)), indicatorShape),
            )
            Row(
                Modifier.fillMaxSize().then(dragModifier),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavItem(
                    item = MainDestination.HOME,
                    selected = destination,
                    selectedIcon = ClientIcons.Home,
                    unselectedIcon = ClientIcons.HomeOutlined,
                    label = stringResource(R.string.ft_home),
                    tag = "nav_home",
                    wideStyle = wideStyle,
                    scrubbing = scrubbing,
                    scrubHovered = scrubbing && scrubHoverIndex == MainDestination.HOME.ordinal,
                    navigate = navigate,
                )
                NavItem(
                    item = MainDestination.DISCOVER,
                    selected = destination,
                    selectedIcon = ClientIcons.Discover,
                    unselectedIcon = ClientIcons.Discover,
                    label = stringResource(R.string.ft_discover_page),
                    tag = "nav_discover",
                    wideStyle = wideStyle,
                    scrubbing = scrubbing,
                    scrubHovered = scrubbing && scrubHoverIndex == MainDestination.DISCOVER.ordinal,
                    navigate = navigate,
                )
                NavItem(
                    item = MainDestination.SEARCH,
                    selected = destination,
                    selectedIcon = ClientIcons.Search,
                    unselectedIcon = ClientIcons.Search,
                    label = stringResource(R.string.ft_search_page),
                    tag = "nav_search",
                    wideStyle = wideStyle,
                    scrubbing = scrubbing,
                    scrubHovered = scrubbing && scrubHoverIndex == MainDestination.SEARCH.ordinal,
                    navigate = navigate,
                )
                NavItem(
                    item = MainDestination.LIBRARY,
                    selected = destination,
                    selectedIcon = ClientIcons.Library,
                    unselectedIcon = ClientIcons.Library,
                    label = stringResource(if (mixedLibrary) R.string.ft_mixed_personal_library else R.string.ft_library_page),
                    tag = "nav_library",
                    wideStyle = wideStyle,
                    scrubbing = scrubbing,
                    scrubHovered = scrubbing && scrubHoverIndex == MainDestination.LIBRARY.ordinal,
                    navigate = navigate,
                )
            }
        }
    }
}

@Composable
private fun CompactSplitNavigation(
    destination: MainDestination,
    mixedLibrary: Boolean,
    navigate: (MainDestination) -> Unit,
    dockHeight: Dp,
    playback: PlaybackSnapshot?,
    imageLoader: ImageLoader?,
    openPlayer: () -> Unit,
    collapseMiniIntoSearchOrb: Boolean,
    animatorsEnabled: Boolean,
    miniPlayerActive: () -> Boolean,
    discSpinHolder: SearchDiscSpinHolder?,
    searchMorphProgress: () -> Float,
    playerTransitionRegistry: PlayerTransitionRegistry?,
    playerExpandProgress: () -> Float,
    playerSheetMounted: () -> Boolean,
    multiSelectActive: Boolean = false,
    multiSelectConfig: DockMultiSelectConfig? = null,
    onMultiSelectAction: (String) -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val dark = isFlareDarkTheme()
    val clearGlass = currentSurfaceStyle() == AppSurfaceStyle.CLEAR
    val density = LocalDensity.current
    val haptic = LocalHapticFeedback.current
    val primaryTabs = remember { listOf(MainDestination.HOME, MainDestination.DISCOVER, MainDestination.LIBRARY) }
    val primaryTabIndex = primaryTabs.indexOf(destination)
    var lastPrimaryIndex by remember { mutableIntStateOf(if (primaryTabIndex >= 0) primaryTabIndex else 0) }
    if (primaryTabIndex >= 0) lastPrimaryIndex = primaryTabIndex
    val navShape = RoundedCornerShape(FlareTokens.CompactNavRadius)
    val indicatorShape = RoundedCornerShape(27.dp)

    Row(
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .then(if (multiSelectActive) Modifier.testTag("batch_song_action_bar") else Modifier),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // Left 3-tab floating glass capsule: [Home · Discover · Library]
        Box(
            Modifier
                .weight(1f)
                .fillMaxHeight()
                .flareGlassSurface(shape = navShape, dark = dark, elevation = 12.dp),
            contentAlignment = Alignment.Center,
        ) {
            AnimatedContent(
                targetState = multiSelectActive,
                modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    (fadeIn(tween(170, delayMillis = 30, easing = FlareMotion.StandardDecelerate)) +
                        scaleIn(
                            tween(190, delayMillis = 30, easing = FlareMotion.StandardDecelerate),
                            initialScale = 0.94f,
                        )) togetherWith
                        fadeOut(tween(110, easing = FlareMotion.StandardDecelerate))
                },
                contentAlignment = Alignment.Center,
                label = "compact_capsule_mode",
            ) { multiSelect ->
                val config = multiSelectConfig
                if (multiSelect && config != null) {
                    val actions = config.actions.filter { it.tag != "batch_action_play" }
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        actions.forEach { action ->
                            DockMultiSelectActionItem(
                                action = action,
                                onAction = onMultiSelectAction,
                                modifier = Modifier.weight(1f),
                                wideStyle = false,
                            )
                        }
                    }
                } else {
            BoxWithConstraints(
                Modifier.fillMaxSize().padding(horizontal = 5.dp, vertical = 4.dp),
            ) {
                val slotWidth = maxWidth / primaryTabs.size
                val slotWidthPx = with(density) { slotWidth.toPx() }.coerceAtLeast(1f)
                val maxIndicatorXPx = slotWidthPx * (primaryTabs.size - 1)
                var scrubbing by remember { mutableStateOf(false) }
                var scrubHoverIndex by remember { mutableIntStateOf(lastPrimaryIndex) }
                var scrubOffsetXPx by remember { mutableFloatStateOf(lastPrimaryIndex * slotWidthPx) }
                var lastSlotWidthPx by remember { mutableFloatStateOf(0f) }
                var wasScrubbing by remember { mutableStateOf(false) }
                var wasHiddenOnSearch by remember { mutableStateOf(primaryTabIndex < 0) }
                val indicatorXPx = remember { Animatable(lastPrimaryIndex * slotWidthPx) }
                val bubbleAlphaAnim = remember { Animatable(if (primaryTabIndex >= 0) 1f else 0f) }
                val latestPrimaryIndex by rememberUpdatedState(primaryTabIndex)
                val latestLastPrimaryIndex by rememberUpdatedState(lastPrimaryIndex)
                val latestNavigate by rememberUpdatedState(navigate)
                val latestSlotWidthPx by rememberUpdatedState(slotWidthPx)
                val latestMaxIndicatorXPx by rememberUpdatedState(maxIndicatorXPx)

                LaunchedEffect(primaryTabIndex, slotWidthPx, scrubbing) {
                    if (primaryTabIndex < 0 && !scrubbing) {
                        wasHiddenOnSearch = true
                        bubbleAlphaAnim.animateTo(
                            targetValue = 0f,
                            animationSpec = tween(durationMillis = 150, easing = FlareMotion.StandardDecelerate),
                        )
                        return@LaunchedEffect
                    }
                    if (scrubbing) {
                        wasScrubbing = true
                        bubbleAlphaAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 120, easing = FlareMotion.StandardDecelerate),
                        )
                        return@LaunchedEffect
                    }
                    val targetX = primaryTabIndex * slotWidthPx
                    if (lastSlotWidthPx != slotWidthPx || wasHiddenOnSearch) {
                        lastSlotWidthPx = slotWidthPx
                        wasHiddenOnSearch = false
                        wasScrubbing = false
                        indicatorXPx.snapTo(targetX)
                        bubbleAlphaAnim.animateTo(
                            targetValue = 1f,
                            animationSpec = tween(durationMillis = 170, easing = FlareMotion.StandardDecelerate),
                        )
                    } else {
                        if (wasScrubbing) {
                            wasScrubbing = false
                            indicatorXPx.snapTo(scrubOffsetXPx.coerceIn(0f, maxIndicatorXPx))
                        }
                        if (bubbleAlphaAnim.value < 0.999f) {
                            launch {
                                bubbleAlphaAnim.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(durationMillis = 140, easing = FlareMotion.StandardDecelerate),
                                )
                            }
                        }
                        launch {
                            indicatorXPx.animateTo(
                                targetValue = targetX,
                                animationSpec = spring(dampingRatio = 0.74f, stiffness = 420f),
                            )
                        }
                    }
                }
                val bubbleScaleX by animateFloatAsState(
                    targetValue = if (scrubbing) 1.07f else 1f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
                    label = "compact_nav_bubble_scale_x",
                )
                val bubbleScaleY by animateFloatAsState(
                    targetValue = if (scrubbing) 1.06f else 1f,
                    animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
                    label = "compact_nav_bubble_scale_y",
                )
                val indicatorFillTop by animateColorAsState(
                    targetValue = when {
                        scrubbing && dark -> Color.White.copy(alpha = if (clearGlass) 0.16f else 0.22f)
                        scrubbing -> Color.Black.copy(alpha = if (clearGlass) 0.14f else 0.14f)
                        dark -> Color.White.copy(alpha = if (clearGlass) 0.10f else 0.14f)
                        else -> Color.Black.copy(alpha = if (clearGlass) 0.10f else 0.08f)
                    },
                    animationSpec = tween(140),
                    label = "compact_nav_bubble_fill_top",
                )
                val indicatorFillBottom by animateColorAsState(
                    targetValue = when {
                        scrubbing && dark -> Color.White.copy(alpha = if (clearGlass) 0.14f else 0.16f)
                        scrubbing -> Color.Black.copy(alpha = if (clearGlass) 0.12f else 0.10f)
                        dark -> Color.White.copy(alpha = if (clearGlass) 0.10f else 0.08f)
                        else -> Color.Black.copy(alpha = if (clearGlass) 0.10f else 0.05f)
                    },
                    animationSpec = tween(140),
                    label = "compact_nav_bubble_fill_bottom",
                )
                val indicatorBorderTop by animateColorAsState(
                    targetValue = Color.Transparent,
                    animationSpec = tween(140),
                    label = "compact_nav_bubble_border_top",
                )
                val indicatorBorderBottom by animateColorAsState(
                    targetValue = Color.Transparent,
                    animationSpec = tween(140),
                    label = "compact_nav_bubble_border_bottom",
                )
                val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                val latestIsRtl by rememberUpdatedState(isRtl)
                val dragModifier = Modifier.pointerInput(Unit) {
                    val longPressTimeoutMs = 160L
                    val touchSlop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val startX = down.position.x
                        var lastX = startX
                        var activeScrub = false
                        val downTime = down.uptimeMillis
                        var currentHover = if (latestPrimaryIndex >= 0) latestPrimaryIndex else latestLastPrimaryIndex

                        fun toLogicalX(rawX: Float, slotW: Float): Float {
                            val totalW = slotW * primaryTabs.size
                            return if (latestIsRtl) (totalW - rawX).coerceIn(0f, totalW) else rawX.coerceIn(0f, totalW)
                        }

                        fun enterScrub(x: Float) {
                            activeScrub = true
                            val slotW = latestSlotWidthPx
                            val maxX = latestMaxIndicatorXPx
                            val logicalX = toLogicalX(x, slotW)
                            val idx = (logicalX / slotW).toInt().coerceIn(0, primaryTabs.lastIndex)
                            currentHover = idx
                            scrubHoverIndex = idx
                            scrubOffsetXPx = (logicalX - slotW * 0.5f).coerceIn(0f, maxX)
                            scrubbing = true
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        }

                        try {
                            while (true) {
                                if (!activeScrub) {
                                    val elapsed = currentEvent.changes.firstOrNull { it.id == down.id }?.uptimeMillis?.let { it - downTime } ?: 0L
                                    val remainingMs = (longPressTimeoutMs - elapsed).coerceAtLeast(1L)
                                    val event = withTimeoutOrNull(remainingMs) {
                                        awaitPointerEvent(PointerEventPass.Initial)
                                    }
                                    if (event == null) {
                                        enterScrub(lastX)
                                        continue
                                    }
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    lastX = change.position.x
                                    if (abs(lastX - startX) > touchSlop) {
                                        change.consume()
                                        enterScrub(lastX)
                                    }
                                } else {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    change.consume()
                                    if (!change.pressed) {
                                        val target = primaryTabs[currentHover]
                                        scrubbing = false
                                        if (currentHover != latestPrimaryIndex) {
                                            latestNavigate(target)
                                        }
                                        break
                                    }
                                    lastX = change.position.x
                                    val slotW = latestSlotWidthPx
                                    val maxX = latestMaxIndicatorXPx
                                    val logicalX = toLogicalX(lastX, slotW)
                                    scrubOffsetXPx = (logicalX - slotW * 0.5f).coerceIn(0f, maxX)
                                    val nextHover = (logicalX / slotW).toInt().coerceIn(0, primaryTabs.lastIndex)
                                    if (nextHover != currentHover) {
                                        currentHover = nextHover
                                        scrubHoverIndex = nextHover
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        } finally {
                            if (activeScrub) {
                                scrubbing = false
                            }
                        }
                    }
                }
                Box(
                    Modifier
                        .width(slotWidth)
                        .fillMaxHeight()
                        .graphicsLayer {
                            val a = bubbleAlphaAnim.value.coerceIn(0f, 1f)
                            val revealScale = lerp(0.92f, 1f, a)
                            alpha = a
                            val logicalOffset = if (scrubbing) scrubOffsetXPx else indicatorXPx.value
                            translationX = if (isRtl) -logicalOffset else logicalOffset
                            scaleX = bubbleScaleX * revealScale
                            scaleY = bubbleScaleY * revealScale
                        }
                        .clip(indicatorShape)
                        .background(Brush.verticalGradient(listOf(indicatorFillTop, indicatorFillBottom)))
                        .border(0.6.dp, Brush.verticalGradient(listOf(indicatorBorderTop, indicatorBorderBottom)), indicatorShape),
                )
                Row(
                    Modifier.fillMaxSize().then(dragModifier),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NavItem(
                        item = MainDestination.HOME,
                        selected = destination,
                        selectedIcon = ClientIcons.Home,
                        unselectedIcon = ClientIcons.HomeOutlined,
                        label = stringResource(R.string.ft_home),
                        tag = "nav_home",
                        wideStyle = false,
                        scrubbing = scrubbing,
                        scrubHovered = scrubbing && scrubHoverIndex == 0,
                        navigate = navigate,
                    )
                    NavItem(
                        item = MainDestination.DISCOVER,
                        selected = destination,
                        selectedIcon = ClientIcons.Discover,
                        unselectedIcon = ClientIcons.Discover,
                        label = stringResource(R.string.ft_discover_page),
                        tag = "nav_discover",
                        wideStyle = false,
                        scrubbing = scrubbing,
                        scrubHovered = scrubbing && scrubHoverIndex == 1,
                        navigate = navigate,
                    )
                    NavItem(
                        item = MainDestination.LIBRARY,
                        selected = destination,
                        selectedIcon = ClientIcons.Library,
                        unselectedIcon = ClientIcons.Library,
                        label = stringResource(if (mixedLibrary) R.string.ft_mixed_personal_library else R.string.ft_library_page),
                        tag = "nav_library",
                        wideStyle = false,
                        scrubbing = scrubbing,
                        scrubHovered = scrubbing && scrubHoverIndex == 2,
                        navigate = navigate,
                    )
                }
            }
                }
            }
        }

        AnimatedContent(
            targetState = multiSelectActive,
            modifier = Modifier.size(dockHeight),
            transitionSpec = {
                (fadeIn(tween(180, delayMillis = 20, easing = FlareMotion.StandardDecelerate)) +
                    scaleIn(
                        tween(200, delayMillis = 20, easing = FlareMotion.StandardDecelerate),
                        initialScale = 0.88f,
                    )) togetherWith
                    (fadeOut(tween(110, easing = FlareMotion.StandardDecelerate)) +
                        scaleOut(tween(110, easing = FlareMotion.StandardDecelerate), targetScale = 0.92f))
            },
            contentAlignment = Alignment.Center,
            label = "compact_orb_mode",
        ) { multiSelect ->
            val config = multiSelectConfig
            val playAction = if (multiSelect && config != null) {
                config.actions.firstOrNull { it.tag == "batch_action_play" }
            } else {
                null
            }
            if (playAction != null) {
                DockMultiSelectPrimaryOrb(
                    action = playAction,
                    onAction = onMultiSelectAction,
                    dark = dark,
                    dockHeight = dockHeight,
                )
            } else {
                CompactSearchOrb(
                    destination = destination,
                    dark = dark,
                    dockHeight = dockHeight,
                    playback = playback,
                    imageLoader = imageLoader,
                    navigate = navigate,
                    openPlayer = openPlayer,
                    collapseMiniIntoSearchOrb = collapseMiniIntoSearchOrb,
                    animatorsEnabled = animatorsEnabled,
                    miniPlayerActive = miniPlayerActive,
                    discSpinHolder = discSpinHolder,
                    searchMorphProgress = searchMorphProgress,
                    playerTransitionRegistry = playerTransitionRegistry,
                    playerExpandProgress = playerExpandProgress,
                    playerSheetMounted = playerSheetMounted,
                )
            }
        }
    }
}

@Composable
private fun CompactSearchOrb(
    destination: MainDestination,
    dark: Boolean,
    dockHeight: Dp,
    playback: PlaybackSnapshot?,
    imageLoader: ImageLoader?,
    navigate: (MainDestination) -> Unit,
    openPlayer: () -> Unit,
    collapseMiniIntoSearchOrb: Boolean,
    animatorsEnabled: Boolean,
    miniPlayerActive: () -> Boolean,
    discSpinHolder: SearchDiscSpinHolder?,
    searchMorphProgress: () -> Float,
    playerTransitionRegistry: PlayerTransitionRegistry?,
    playerExpandProgress: () -> Float,
    playerSheetMounted: () -> Boolean,
) {
    val surfaceContainerColor = MaterialTheme.colorScheme.surfaceContainer
    val currentSong = playback?.current
    val currentSongId = currentSong?.id
    val hasSong = currentSong != null
    val discSize = (dockHeight - 10.dp).coerceAtLeast(36.dp)
    val discRadius = discSize / 2
    val morphedActive by remember(hasSong, searchMorphProgress) {
        derivedStateOf { hasSong && searchMorphProgress() >= 0.45f }
    }
    val discVisibleForSpin by remember(searchMorphProgress) {
        derivedStateOf { searchMorphProgress() >= 0.62f }
    }
    val ringActive by remember(hasSong, searchMorphProgress) {
        derivedStateOf { hasSong && searchMorphProgress() > 0.01f }
    }
    val settledOnOrb by remember(hasSong, searchMorphProgress) {
        derivedStateOf { hasSong && searchMorphProgress() >= 0.95f }
    }
    val baseAngleRef = remember(currentSongId) { FloatArray(1) }
    val lastAngleRef = remember(currentSongId) { FloatArray(1) }
    val discResetNonce = remember(currentSongId) { mutableIntStateOf(0) }
    val shouldSpinDisc = animatorsEnabled &&
        playback?.playing == true &&
        !playback.buffering &&
        collapseMiniIntoSearchOrb &&
        discVisibleForSpin &&
        miniPlayerActive()
    val spinDelta: androidx.compose.runtime.State<Float>? = if (shouldSpinDisc) {
        key(currentSongId) {
            val spinTransition = rememberInfiniteTransition(label = "search_disc_spin")
            spinTransition.animateFloat(
                initialValue = 0f,
                targetValue = 360f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 20_000, easing = LinearEasing),
                    repeatMode = RepeatMode.Restart,
                ),
                label = "search_disc_angle",
            )
        }
    } else {
        null
    }
    val spinRamp = remember { Animatable(1f) }
    LaunchedEffect(shouldSpinDisc, currentSongId) {
        if (shouldSpinDisc) {
            spinRamp.snapTo(0f)
            spinRamp.animateTo(1f, tween(durationMillis = 360, easing = FastOutSlowInEasing))
        }
    }
    LaunchedEffect(collapseMiniIntoSearchOrb, currentSongId) {
        snapshotFlow { playerExpandProgress() >= 0.18f }.collect { covered ->
            if (covered && collapseMiniIntoSearchOrb) {
                baseAngleRef[0] = 0f
                lastAngleRef[0] = 0f
                discResetNonce.intValue += 1
            }
        }
    }
    DisposableEffect(shouldSpinDisc, currentSongId) {
        onDispose {
            if (playerExpandProgress() < 0.18f) {
                baseAngleRef[0] = lastAngleRef[0]
            }
        }
    }
    val readDiscAngle: () -> Float = {
        if (shouldSpinDisc && spinDelta != null && miniPlayerActive()) {
            val next = (baseAngleRef[0] + spinDelta.value * spinRamp.value) % 360f
            lastAngleRef[0] = next
            next
        } else {
            lastAngleRef[0]
        }
    }
    val latestReadDiscAngle by rememberUpdatedState(readDiscAngle)
    SideEffect {
        discSpinHolder?.readAngle = { latestReadDiscAngle() }
    }
    DisposableEffect(discSpinHolder) {
        onDispose {
            discSpinHolder?.readAngle = { 0f }
        }
    }

    var orbCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var discCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    LaunchedEffect(settledOnOrb, orbCoords, discCoords, currentSongId, surfaceContainerColor, playerTransitionRegistry, discRadius) {
        if (settledOnOrb && playerExpandProgress() <= 0.001f) {
            orbCoords?.takeIf { it.isAttached }?.let { coords ->
                playerTransitionRegistry?.updateMiniBar(coords, dockHeight / 2, surfaceContainerColor)
            }
            discCoords?.takeIf { it.isAttached }?.let { coords ->
                playerTransitionRegistry?.updateMiniArtwork(coords, discRadius, isCircularDisc = true)
            }
        }
    }

    val orbInteraction = remember { MutableInteractionSource() }
    val orbPressed by orbInteraction.collectIsPressedAsState()
    val orbPressScale by animateFloatAsState(
        targetValue = if (orbPressed) 0.92f else 1f,
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "search_orb_press_scale",
    )
    val searchSelected = destination == MainDestination.SEARCH
    val orbSelectedAlpha by animateFloatAsState(
        targetValue = if (searchSelected) 1f else 0f,
        animationSpec = tween(durationMillis = 160, easing = FlareMotion.StandardDecelerate),
        label = "search_orb_selected_alpha",
    )
    val searchLabel = stringResource(R.string.ft_search_page)
    val nowPlayingLabel = stringResource(R.string.ft_now_playing)
    val playLabel = currentSong?.title?.takeIf { it.isNotBlank() }?.let { "$nowPlayingLabel · $it" } ?: nowPlayingLabel
    val orbSelectedFill = remember(dark) {
        if (dark) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.18f), Color.White.copy(alpha = 0.10f)))
        } else {
            Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.105f), Color.Black.copy(alpha = 0.06f)))
        }
    }
    val orbSelectedBorder = remember(dark) {
        if (dark) {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.34f), Color.White.copy(alpha = 0.10f)))
        } else {
            Brush.verticalGradient(listOf(Color.White.copy(alpha = 0.80f), Color.Black.copy(alpha = 0.08f)))
        }
    }
    val ringColor = MaterialTheme.colorScheme.onSurface
    val livePositionMs = if (ringActive && playback != null) {
        rememberPlaybackPositionMsState(playback.positionMs)
    } else {
        null
    }
    val durationMs = playback?.durationMs ?: 0L

    Box(
        Modifier
            .size(dockHeight)
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    orbCoords = coords
                    if (settledOnOrb && playerExpandProgress() <= 0.001f) {
                        playerTransitionRegistry?.updateMiniBar(coords, dockHeight / 2, surfaceContainerColor)
                    }
                }
            }
            .graphicsLayer {
                val p = searchMorphProgress().coerceIn(0f, 1f)
                val catchWave = if (collapseMiniIntoSearchOrb && p in 0.72f..0.98f) {
                    sin(((p - 0.72f) / 0.26f).coerceIn(0f, 1f) * PI.toFloat())
                } else {
                    0f
                }
                scaleX = orbPressScale * (1f + 0.025f * catchWave)
                scaleY = orbPressScale * (1f - 0.020f * catchWave)
            }
            .flareGlassSurface(shape = CircleShape, dark = dark, elevation = 12.dp)
            .drawWithContent {
                drawContent()
                val p = searchMorphProgress().coerceIn(0f, 1f)
                val ringSweepScale = if (currentSong != null) {
                    morphSmoothstep(0.60f, 0.99f, p)
                } else {
                    0f
                }
                val strokePx = 2.5.dp.toPx()
                val ringRadius = ((size.minDimension - strokePx) / 2f - 0.5.dp.toPx()).coerceAtLeast(0f)
                if (p in 0.50f..0.90f) {
                    val flash = sin(((p - 0.50f) / 0.40f).coerceIn(0f, 1f) * PI.toFloat())
                    drawCircle(
                        color = Color.White.copy(alpha = 0.48f * flash),
                        radius = ringRadius,
                        style = Stroke(width = 0.9.dp.toPx()),
                    )
                }
                if (currentSong != null && ringSweepScale >= 0.02f) {
                    val progress = if (durationMs > 0L && livePositionMs != null) {
                        (livePositionMs.value.toFloat() / durationMs).coerceIn(0f, 1f)
                    } else {
                        0f
                    }
                    drawCircle(
                        color = ringColor.copy(alpha = 0.22f * ringSweepScale),
                        radius = ringRadius,
                        style = Stroke(width = strokePx),
                    )
                    if (progress > 0f) {
                        drawArc(
                            color = ringColor,
                            startAngle = -90f,
                            sweepAngle = 360f * progress * ringSweepScale,
                            useCenter = false,
                            topLeft = Offset(center.x - ringRadius, center.y - ringRadius),
                            size = Size(ringRadius * 2f, ringRadius * 2f),
                            style = Stroke(width = strokePx, cap = StrokeCap.Round),
                        )
                    }
                }
            }
            .then(
                if (morphedActive) {
                    Modifier
                        .clickable(
                            interactionSource = orbInteraction,
                            indication = null,
                            role = Role.Button,
                            onClick = openPlayer,
                        )
                        .semantics { contentDescription = playLabel }
                } else {
                    Modifier
                        .selectable(
                            selected = searchSelected,
                            interactionSource = orbInteraction,
                            indication = null,
                            role = Role.Tab,
                            onClick = { navigate(MainDestination.SEARCH) },
                        )
                        .semantics { contentDescription = searchLabel }
                },
            )
            .testTag("nav_search"),
        contentAlignment = Alignment.Center,
    ) {
        if (orbSelectedAlpha > 0.005f) {
            Box(
                Modifier
                    .fillMaxSize()
                    .padding(4.dp)
                    .graphicsLayer {
                        val sOut = morphSmoothstep(0.04f, 0.40f, searchMorphProgress().coerceIn(0f, 1f))
                        alpha = orbSelectedAlpha * (1f - sOut)
                        val sc = lerp(0.90f, 1f, orbSelectedAlpha)
                        scaleX = sc
                        scaleY = sc
                    }
                    .clip(CircleShape)
                    .background(orbSelectedFill)
                    .border(0.6.dp, orbSelectedBorder, CircleShape),
            )
        }
        Icon(
            ClientIcons.Search,
            contentDescription = null,
            modifier = Modifier
                .size(23.dp)
                .graphicsLayer {
                    val sOut = morphSmoothstep(0.04f, 0.40f, searchMorphProgress().coerceIn(0f, 1f))
                    alpha = 1f - sOut
                    translationY = (-3).dp.toPx() * sOut
                    val sc = lerp(1f, 0.48f, sOut)
                    scaleX = sc
                    scaleY = sc
                    rotationZ = -36f * sOut
                },
            tint = if (searchSelected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (currentSong != null) {
            Box(
                Modifier
                    .size(discSize)
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            discCoords = coords
                            if (settledOnOrb && playerExpandProgress() <= 0.001f) {
                                playerTransitionRegistry?.updateMiniArtwork(coords, discRadius, isCircularDisc = true)
                            }
                        }
                    }
                    .graphicsLayer {
                        val p = searchMorphProgress().coerceIn(0f, 1f)
                        val pExp = playerExpandProgress().coerceIn(0f, 1f)
                        val heroVisible = playerTransitionRegistry?.hasBothArtworkBounds() == true &&
                            (pExp > 0.001f || playerSheetMounted())
                        val heroFade = if (heroVisible) {
                            1f - ((pExp - 0.10f) / 0.06f).coerceIn(0f, 1f)
                        } else {
                            1f
                        }
                        alpha = (if (p >= 0.89f) 1f else 0f) * heroFade
                    }
                    .clip(CircleShape)
                    .then(if (morphedActive) Modifier.testTag("search_mini_disc") else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                AnimatedContent(
                    targetState = currentSong,
                    contentKey = { it.id },
                    modifier = Modifier.fillMaxSize().clip(CircleShape),
                    transitionSpec = {
                        if (!animatorsEnabled) {
                            fadeIn(snap()) togetherWith fadeOut(snap())
                        } else {
                            (fadeIn(tween(260, delayMillis = 40, easing = FlareMotion.StandardDecelerate)) +
                                scaleIn(tween(280, delayMillis = 40, easing = FlareMotion.StandardDecelerate), initialScale = 0.88f)) togetherWith
                                (fadeOut(tween(200, easing = FlareMotion.StandardDecelerate)) +
                                    scaleOut(tween(200, easing = FlareMotion.StandardDecelerate), targetScale = 0.84f))
                        }
                    },
                    label = "search_disc_track_swap",
                ) { slotSong ->
                    val frozenExitAngle = remember(slotSong.id) { FloatArray(1) }
                    val isCurrentSlot = slotSong.id == currentSong.id
                    Artwork(
                        slotSong,
                        imageLoader,
                        Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                // Observe reset signal in the layer phase so rotationZ snaps to 0° while hidden (pExp >= 0.18f).
                                discResetNonce.intValue
                                rotationZ = if (isCurrentSlot) {
                                    val live = latestReadDiscAngle()
                                    frozenExitAngle[0] = live
                                    live
                                } else {
                                    frozenExitAngle[0]
                                }
                            }
                            .clip(CircleShape),
                        radius = discRadius,
                        placeholderSize = 20.dp,
                        decodeSize = discSize,
                    )
                }
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(surfaceContainerColor.copy(alpha = 0.92f))
                        .border(1.dp, Color.White.copy(alpha = 0.55f), CircleShape),
                )
            }
        }
    }
}

@Composable
private fun RowScope.NavItem(
    item: MainDestination,
    selected: MainDestination,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    label: String,
    tag: String,
    wideStyle: Boolean = false,
    scrubbing: Boolean = false,
    scrubHovered: Boolean = false,
    navigate: (MainDestination) -> Unit,
) {
    val active = selected == item
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val highlighted = if (scrubbing) scrubHovered else active
    val color by animateColorAsState(
        targetValue = if (highlighted) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(160),
        label = "nav_tint",
    )
    val itemScale by animateFloatAsState(
        targetValue = when {
            scrubHovered -> 1.08f
            pressed && !scrubbing -> 0.92f
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.65f, stiffness = 520f),
        label = "nav_item_scale",
    )
    val liftY by animateDpAsState(
        targetValue = if (scrubHovered) (-1.5).dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 480f),
        label = "nav_item_lift",
    )
    Column(
        Modifier.weight(1f)
            .fillMaxHeight()
            .selectable(
                selected = active,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = { navigate(item) },
            )
            .graphicsLayer {
                scaleX = itemScale
                scaleY = itemScale
                translationY = liftY.toPx()
            }
            .padding(horizontal = 4.dp, vertical = if (wideStyle) 4.dp else 2.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (active) selectedIcon else unselectedIcon, null, Modifier.size(24.dp), tint = color)
        Spacer(Modifier.height(2.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium.let {
                if (wideStyle) it.copy(fontSize = 13.sp, lineHeight = 16.sp) else it.copy(fontSize = 12.sp, lineHeight = 15.sp)
            },
            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun ShellTopHeaderRow(
    topInset: Dp,
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
            .padding(top = topInset)
            .padding(start = 10.dp, end = 12.dp, top = 4.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        content = content,
    )
}

@Composable
internal fun FrostedHeaderScaffold(
    topInset: Dp,
    modifier: Modifier = Modifier,
    glassHeader: Boolean = false,
    backdropActive: Boolean = true,
    headerContent: @Composable RowScope.() -> Unit,
    bodyContent: @Composable (topClearance: Dp) -> Unit,
) {
    val bgColor = MaterialTheme.colorScheme.background
    val scrimBrush = remember(bgColor, glassHeader) {
        if (glassHeader) {
            Brush.verticalGradient(
                0f to bgColor.copy(alpha = 0.48f),
                1f to Color.Transparent,
            )
        } else {
            Brush.verticalGradient(
                0f to bgColor.copy(alpha = 0.99f),
                0.72f to bgColor.copy(alpha = 0.94f),
                0.88f to bgColor.copy(alpha = 0.55f),
                1f to Color.Transparent,
            )
        }
    }
    val topBackdrop = if (glassHeader) rememberFlareBackdropState() else null
    val freezeBackdrop = LocalBackdropFreezeProvider.current
    SubcomposeLayout(modifier.fillMaxSize()) { constraints ->
        val looseConstraints = constraints.copy(minWidth = 0, minHeight = 0)
        val headerPlaceables = subcompose("header") {
            if (topBackdrop != null) {
                CompositionLocalProvider(LocalFlareBackdropState provides topBackdrop) {
                    ShellTopHeaderRow(
                        topInset = topInset,
                        content = headerContent,
                    )
                }
            } else {
                ShellTopHeaderRow(
                    topInset = topInset,
                    content = headerContent,
                )
            }
        }.map { it.measure(looseConstraints) }
        val headerHeightPx = headerPlaceables.maxOfOrNull { it.height } ?: 0
        val topClearance = headerHeightPx.toDp()
        val scrimHeightPx = if (glassHeader) {
            (topInset + 14.dp).roundToPx()
        } else {
            headerHeightPx + 18.dp.roundToPx()
        }

        val bodyPlaceables = subcompose("body") {
            if (topBackdrop != null) {
                Box(
                    Modifier.fillMaxSize().flareBackdropSource(
                        state = topBackdrop,
                        bandHeight = (topClearance + 24.dp).coerceAtLeast(120.dp),
                        band = FlareBackdropBand.TOP,
                        enabled = backdropActive,
                        freeze = freezeBackdrop,
                    ),
                ) {
                    bodyContent(topClearance)
                }
            } else {
                bodyContent(topClearance)
            }
        }.map { it.measure(constraints) }
        val scrimPlaceables = subcompose("scrim") {
            Spacer(Modifier.fillMaxWidth().background(scrimBrush))
        }.map {
            it.measure(Constraints.fixed(constraints.maxWidth, scrimHeightPx.coerceAtLeast(0)))
        }

        layout(constraints.maxWidth, constraints.maxHeight) {
            bodyPlaceables.forEach { it.placeRelative(0, 0) }
            scrimPlaceables.forEach { it.placeRelative(0, 0) }
            headerPlaceables.forEach { it.placeRelative(0, 0) }
        }
    }
}

@Immutable
internal data class AccountAvatarUiState(
    val accountName: String,
    val username: String,
    val instanceUrl: String,
    val avatarUrl: String?,
    val libraryRefreshing: Boolean,
    val busy: Boolean,
)

internal fun ClientUiState.accountAvatarUiState() = AccountAvatarUiState(
    accountName = accountName,
    username = username,
    instanceUrl = instanceUrl,
    avatarUrl = avatarUrl,
    libraryRefreshing = libraryRefreshing,
    busy = busy,
)

@Composable
internal fun AccountAvatar(state: ClientUiState, actions: ClientActions) =
    AccountAvatar(state.accountAvatarUiState(), actions)

@Composable
internal fun AccountAvatar(state: AccountAvatarUiState, actions: ClientActions) {
    val openDrawer = LocalOpenAccountDrawer.current
    var expanded by remember { mutableStateOf(false) }
    var anchorBounds by remember { mutableStateOf(Rect.Zero) }
    val label = stringResource(R.string.ft_account)
    val account = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } }
    Box(
        Modifier.onGloballyPositioned { coords ->
            if (coords.isAttached) {
                anchorBounds = coords.boundsInWindow()
            }
        },
    ) {
        Box(
            Modifier.size(44.dp).clickable {
                if (openDrawer != null) openDrawer() else expanded = true
            }.semantics { contentDescription = label }.testTag("account_menu"),
            contentAlignment = Alignment.Center,
        ) {
            AccountAvatarBadge(
                label = account,
                avatarUrl = state.avatarUrl,
                size = 34.dp,
                filled = true,
                textStyle = MaterialTheme.typography.titleMedium,
            )
        }
        if (openDrawer == null) {
            FlareGlassDropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                anchorBoundsInWindow = anchorBounds,
            ) {
                Column(Modifier.widthIn(min = 200.dp, max = 300.dp).padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text(account, style = MaterialTheme.typography.titleMedium)
                    if (state.instanceUrl.isNotBlank()) Text(
                        state.instanceUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider(modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp), color = FlareTokens.dividerColor())
                FlareGlassMenuItem(
                    text = { Text(stringResource(if (state.libraryRefreshing) R.string.ft_library_refresh_running else R.string.ft_refresh)) },
                    leadingIcon = { Icon(ClientIcons.Refresh, null, Modifier.size(18.dp)) },
                    enabled = !state.libraryRefreshing,
                    onClick = { expanded = false; actions.refresh() },
                    modifier = Modifier.testTag("account_refresh"),
                )
                FlareGlassMenuItem(
                    text = { Text(stringResource(R.string.ft_sign_out)) },
                    leadingIcon = { Icon(ClientIcons.Logout, null, Modifier.size(18.dp)) },
                    enabled = !state.busy,
                    onClick = { expanded = false; actions.logout() },
                    modifier = Modifier.testTag("sign_out"),
                )
            }
        }
    }
}
