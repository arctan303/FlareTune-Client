package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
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
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.selection.selectable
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.floatingDockSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.launch

private enum class HomeSubpage { NONE, ALL_SONGS, ALL_ALBUMS, FAVORITES }

private enum class PendingDrawerTarget { SETTINGS, STATS, HISTORY, SLEEP_TIMER }

internal val LocalSecondaryPageActive = compositionLocalOf { true }

private fun secondaryPageDepth(route: String?): Int = when {
    route == null -> 0
    route == "downloads:settings" -> 2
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
    var downloadsOpen by rememberSaveable { mutableStateOf(false) }
    var returnToStorage by rememberSaveable { mutableStateOf(false) }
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
    val compactBottomClearance = max(bottomSystemInset, 14.dp)

    val openStats: () -> Unit = remember(actions) {
        {
            pendingDrawerTarget = null
            drawerOpen = false
            downloadsOpen = false
            returnToStorage = false
            settingsOpen = false
            historyOpen = false
            statsOpen = true
            actions.refreshPlayStats()
        }
    }
    val updatedInteractions = remember(listeningInteractions, openStats, actions) {
        listeningInteractions?.copy(statistics = openStats)
            ?: ListeningInteractions(
                song = {},
                createPlaylist = {},
                addToPlaylists = {},
                playlist = actions::openPlaylist,
                artists = {},
                albums = {},
                statistics = openStats,
                clearHistory = {},
                clearQueue = {},
            )
    }

    val dockMultiSelectHost = remember { DockMultiSelectHost() }
    val openAccountDrawer: () -> Unit = remember {
        {
            pendingDrawerTarget = null
            drawerOpen = true
        }
    }

    CompositionLocalProvider(
        LocalOpenAccountDrawer provides openAccountDrawer,
        LocalAccountImageLoader provides imageLoader,
        LocalListeningInteractions provides updatedInteractions,
        LocalDockMultiSelectHost provides dockMultiSelectHost,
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
        val drawerRightGap = if (tabletDrawer) 12.dp else 0.dp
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
                        downloadsOpen = false
                        historyOpen = false
                        statsOpen = false
                        returnToStorage = false
                        settingsOpen = true
                    }
                    PendingDrawerTarget.STATS -> {
                        openStats()
                    }
                    PendingDrawerTarget.HISTORY -> {
                        downloadsOpen = false
                        returnToStorage = false
                        settingsOpen = false
                        statsOpen = false
                        historyTabIndex = 0
                        historyOpen = true
                    }
                    PendingDrawerTarget.SLEEP_TIMER -> {
                        sleepSheetOpen = true
                    }
                }
            }
        }
        val drawerShellShape = remember(drawerProgressAnim) {
            object : androidx.compose.ui.graphics.Shape {
                override fun createOutline(
                    size: androidx.compose.ui.geometry.Size,
                    layoutDirection: LayoutDirection,
                    density: androidx.compose.ui.unit.Density,
                ): androidx.compose.ui.graphics.Outline {
                    val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                    val cornerPx = with(density) { (18.dp * p).toPx() }
                    return androidx.compose.ui.graphics.Outline.Rounded(
                        androidx.compose.ui.geometry.RoundRect(
                            left = 0f,
                            top = 0f,
                            right = size.width,
                            bottom = size.height,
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
        val contentBottomInset = when {
            wideLayout -> 114.dp + wideDockExtraHeight + bottomSystemInset
            state.playback.current != null -> 136.dp + compactNavExtraHeight + compactMiniExtraHeight + compactBottomClearance
            else -> 66.dp + compactNavExtraHeight + compactBottomClearance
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
            val hasSelection = state.selectedArtist != null ||
                state.selectedAlbum != null ||
                state.selectedPlaylist != null
            val atRootSameTab = dest == state.destination &&
                homeSubpage == HomeSubpage.NONE &&
                !historyOpen &&
                !settingsOpen &&
                !downloadsOpen &&
                !statsOpen &&
                !hasSelection &&
                !(dest == MainDestination.LIBRARY && state.tab != LibraryTab.CATALOG)
            homeSubpage = HomeSubpage.NONE
            historyOpen = false
            settingsOpen = false
            pendingDrawerTarget = null
            downloadsOpen = false
            returnToStorage = false
            statsOpen = false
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
            homeSubpage = HomeSubpage.NONE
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
        BackHandler(enabled = settingsOpen && !downloadsOpen && !detailOpen && !historyOpen && !drawerOpen) {
            settingsOpen = false
            returnToStorage = false
        }
        BackHandler(enabled = statsOpen && !detailOpen && !settingsOpen && !historyOpen && !drawerOpen) {
            statsOpen = false
        }
        BackHandler(enabled = drawerOpen || pendingDrawerTarget != null) {
            pendingDrawerTarget = null
            closeDrawer()
        }
        BackHandler(enabled = downloadsOpen && !drawerOpen && !detailOpen) { downloadsOpen = false }

        val overlayRouteKey = when {
            state.selectedArtist != null -> "artist:" + (state.selectedArtist.id ?: state.selectedArtist.name)
            state.selectedAlbum != null -> "album:" + state.selectedAlbum.id
            state.selectedPlaylist != null -> "playlist:" + state.selectedPlaylist.id
            downloadsOpen -> if (settingsOpen) "downloads:settings" else "downloads"
            historyOpen -> "history"
            settingsOpen -> "settings"
            statsOpen -> "stats"
            state.destination == MainDestination.HOME && homeSubpage != HomeSubpage.NONE -> "home:" + homeSubpage.name
            state.destination == MainDestination.DISCOVER && homeSubpage != HomeSubpage.NONE -> "discover:" + homeSubpage.name
            state.destination == MainDestination.LIBRARY && state.tab != LibraryTab.CATALOG -> "library:" + state.tab.name
            else -> null
        }
        val hasOverlay = overlayRouteKey != null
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
                        if (tabletDrawer) {
                            shape = drawerShellShape
                            clip = true
                        }
                    }
                }
                .background(pageBackground),
        ) {
        // Main content spans full height and scrolls underneath both the status bar and the floating dock.
        Box(
            Modifier.fillMaxSize()
                .then(if (drawerOpen) Modifier.clearAndSetSemantics {} else Modifier),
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
                                MainDestination.SEARCH -> ListeningSearchPage(
                                    state = state,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    scrollToTopNonce = searchScrollNonce,
                                    isActiveTab = isActiveTab,
                                )
                                MainDestination.LIBRARY -> ListeningLibraryOverview(
                                    state = state,
                                    actions = actions,
                                    loader = imageLoader,
                                    topInset = topInset,
                                    bottomInset = contentBottomInset,
                                    scrollToTopNonce = libraryScrollNonce,
                                    onOpenDownloads = { downloadsOpen = true },
                                )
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
                        CompositionLocalProvider(LocalSecondaryPageActive provides pageActive) {
                            when {
                                activeOverlay.startsWith("artist:") ->
                                    ListeningArtistPage(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay.startsWith("album:") ->
                                    AlbumScreen(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay.startsWith("playlist:") ->
                                    ListeningPlaylistDetailPage(pageState, actions, imageLoader, topInset, contentBottomInset)
                                activeOverlay.startsWith("downloads") -> {
                                    val hasActiveQueue = pageState.offline.downloads.any {
                                        it.status != com.arcinks.flaretune.offline.OfflineDownloadStatus.COMPLETE ||
                                            it.lyricsStatus == com.arcinks.flaretune.offline.OfflineLyricsStatus.PAUSED ||
                                            it.lyricsStatus == com.arcinks.flaretune.offline.OfflineLyricsStatus.PENDING
                                    }
                                    DownloadsPage(
                                        state = pageState,
                                        actions = actions,
                                        loader = imageLoader,
                                        topInset = topInset,
                                        bottomInset = if (activeOverlay == "downloads:settings") compactBottomClearance else contentBottomInset,
                                        onBack = { downloadsOpen = false },
                                        initialTab = if (activeOverlay == "downloads:settings" && hasActiveQueue) DownloadsTab.QUEUE else DownloadsTab.SONGS,
                                    )
                                }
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
                                    onBack = {
                                        settingsOpen = false
                                        returnToStorage = false
                                    },
                                    onOpenSleepTimer = { sleepSheetOpen = true },
                                    onOpenDownloads = {
                                        downloadsOpen = true
                                        returnToStorage = true
                                    },
                                    startInStorage = returnToStorage,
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
            visible = { route -> route != "settings" && route != "downloads:settings" },
            modifier = Modifier.align(Alignment.BottomCenter)
                .blockInactivePage(overlayRouteKey != "settings" && overlayRouteKey != "downloads:settings" && !drawerOpen),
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
                    val wideDockTotalWidth = ((shellMaxWidth - 40.dp) * 0.86f).coerceIn(760.dp, 1020.dp)
                    val wideDockGap = 12.dp
                    val wideNavWithMiniWidth = ((wideDockTotalWidth - wideDockGap) * 0.58f).coerceIn(440.dp, 580.dp)
                    val wideNavTargetWidth = if (state.playback.current != null) {
                        wideNavWithMiniWidth
                    } else {
                        ((shellMaxWidth - 40.dp) * 0.52f).coerceIn(440.dp, 580.dp)
                    }
                    val wideNavWidth by animateDpAsState(
                        targetValue = wideNavTargetWidth,
                        animationSpec = if (coldRevealFinished) FlareMotion.gentleSpring() else snap(),
                        label = "wide_nav_width",
                    )
                    val wideMiniWidth = (wideDockTotalWidth - wideDockGap - wideNavWithMiniWidth).coerceIn(308.dp, 428.dp)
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
                // Compact / floating-window dock: edge-to-edge full-width mini player strip stacked cleanly
                // over the opaque bottom navigation bar with strict 1:1 vertical slide synchronization.
                val darkDock = isFlareDarkTheme()
                val compactDockBg = if (darkDock) Color(0xFF181818) else Color(0xFFF6F6F8)
                val dividerColor = FlareTokens.dividerColor(darkDock)
                Column(
                    Modifier.fillMaxWidth()
                        .testTag("dock_compact"),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    AnimatedVisibility(
                        visible = state.playback.current != null,
                        enter = fadeIn(FlareMotion.standardTween()) + expandVertically(FlareMotion.standardTween(), expandFrom = Alignment.Bottom),
                        exit = fadeOut(FlareMotion.fastTween()) + shrinkVertically(FlareMotion.standardTween(), shrinkTowards = Alignment.Bottom),
                    ) {
                        Column(Modifier.fillMaxWidth()) {
                            Box(
                                Modifier.fillMaxWidth()
                                    .height(0.6.dp)
                                    .graphicsLayer {
                                        alpha = 1f - (playerExpandProgress() / 0.24f).coerceIn(0f, 1f)
                                    }
                                    .background(dividerColor),
                            )
                            ShellMiniPlayer(
                                playback = state.playback,
                                translationEnabled = state.translationEnabled,
                                syncedQueueSourceLabel = state.syncedQueueSourceLabel,
                                actions = actions,
                                loader = imageLoader,
                                openPlayer = openPlayer,
                                dockHeight = FlareTokens.CompactMiniPlayerHeight + compactMiniExtraHeight,
                                wideStyle = false,
                                miniPlayerActive = miniPlayerActive,
                                playerTransitionRegistry = playerTransitionRegistry,
                                playerExpandProgress = playerExpandProgress,
                                playerSheetMounted = playerSheetMounted,
                                onExpandDragStart = onExpandDragStart,
                                onExpandDragDelta = onExpandDragDelta,
                                onExpandDragEnd = onExpandDragEnd,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    }
                    val navDividerAlpha by animateFloatAsState(
                        targetValue = if (state.playback.current != null) 0.06f else 0.08f,
                        animationSpec = FlareMotion.fastTween(),
                        label = "compact_nav_divider_alpha",
                    )
                    Column(
                        Modifier.fillMaxWidth()
                            .graphicsLayer {
                                val p = playerExpandProgress().coerceIn(0f, 1f)
                                translationY = size.height * p
                            }
                            .background(compactDockBg),
                    ) {
                        Box(
                            Modifier.fillMaxWidth()
                                .height(0.6.dp)
                                .drawBehind {
                                    drawRect(
                                        (if (darkDock) Color.White else Color.Black).copy(alpha = navDividerAlpha),
                                    )
                                },
                        )
                        ShellNavigationOrMultiSelectDock(
                            dockMultiSelectHost = dockMultiSelectHost,
                            destination = state.destination,
                            mixedLibrary = state.personalLibrary != null,
                            navigate = navigateMain,
                            dockHeight = dockHeight,
                            wideStyle = false,
                        )
                        Spacer(Modifier.height(compactBottomClearance))
                    }
                }
            }
        }
        if (drawerVisible) {
            Box(
                Modifier
                    .fillMaxSize()
                    .zIndex(50f)
                    .drawBehind {
                        val p = drawerProgressAnim.value.coerceIn(0f, 1f)
                        if (p > 0.001f) drawRect(Color.Black, alpha = 0.56f * p)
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
) {
    val activeConfig = dockMultiSelectHost.activeConfig
    var lastConfig by remember { mutableStateOf<DockMultiSelectConfig?>(null) }
    if (activeConfig != null) lastConfig = activeConfig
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
) {
    val containerModifier = if (wideStyle) {
        modifier
            .fillMaxWidth()
            .height(dockHeight)
            .floatingDockSurface(shape = RoundedCornerShape(22.dp), elevation = 14.dp)
    } else {
        modifier
            .fillMaxWidth()
            .height(dockHeight)
    }
    Box(
        containerModifier,
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = if (wideStyle) 8.dp else 4.dp, vertical = if (wideStyle) 4.dp else 2.dp),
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
                navigate = navigate,
            )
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
    navigate: (MainDestination) -> Unit,
) {
    val active = selected == item
    val color by animateColorAsState(
        targetValue = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = tween(180),
        label = "nav_tint",
    )
    val activeFill by animateColorAsState(
        targetValue = if (wideStyle && active) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f) else Color.Transparent,
        animationSpec = tween(180),
        label = "nav_fill",
    )
    Column(
        Modifier.weight(1f)
            .fillMaxHeight()
            .then(if (wideStyle) Modifier.clip(RoundedCornerShape(16.dp)).background(activeFill) else Modifier)
            .selectable(active, role = Role.Tab, onClick = { navigate(item) })
            .padding(horizontal = 4.dp, vertical = if (wideStyle) 4.dp else 2.dp)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(if (active) selectedIcon else unselectedIcon, null, Modifier.size(if (wideStyle) 24.dp else 22.dp), tint = color)
        Spacer(Modifier.height(if (wideStyle) 3.dp else 3.dp))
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
    headerContent: @Composable RowScope.() -> Unit,
    bodyContent: @Composable (topClearance: Dp) -> Unit,
) {
    val density = LocalDensity.current
    val bgColor = MaterialTheme.colorScheme.background
    val fallbackHeaderHeight = topInset + 60.dp
    var measuredHeaderHeightPx by remember { mutableIntStateOf(0) }
    val topClearance = if (measuredHeaderHeightPx > 0) {
        with(density) { measuredHeaderHeightPx.toDp() }
    } else {
        fallbackHeaderHeight
    }
    Box(modifier.fillMaxSize()) {
        bodyContent(topClearance)

        Box(Modifier.align(Alignment.TopCenter).fillMaxWidth()) {
            val scrimBrush = remember(bgColor) {
                Brush.verticalGradient(
                    0f to bgColor.copy(alpha = 0.99f),
                    0.72f to bgColor.copy(alpha = 0.94f),
                    0.88f to bgColor.copy(alpha = 0.55f),
                    1f to Color.Transparent,
                )
            }
            Spacer(Modifier.fillMaxWidth().height(topClearance + 18.dp).background(scrimBrush))
            ShellTopHeaderRow(
                topInset = topInset,
                modifier = Modifier.onSizeChanged { measuredHeaderHeightPx = it.height },
                content = headerContent,
            )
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
    val label = stringResource(R.string.ft_account)
    val account = state.accountName.ifBlank { state.username.ifBlank { stringResource(R.string.app_name) } }
    Box {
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
            DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                Column(Modifier.widthIn(min = 200.dp, max = 300.dp).padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Text(account, style = MaterialTheme.typography.titleMedium)
                    if (state.instanceUrl.isNotBlank()) Text(
                        state.instanceUrl,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text(stringResource(if (state.libraryRefreshing) R.string.ft_library_refresh_running else R.string.ft_refresh)) },
                    leadingIcon = { Icon(ClientIcons.Refresh, null) },
                    enabled = !state.libraryRefreshing,
                    onClick = { expanded = false; actions.refresh() },
                    modifier = Modifier.testTag("account_refresh"),
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.ft_sign_out)) },
                    leadingIcon = { Icon(ClientIcons.Logout, null) },
                    enabled = !state.busy,
                    onClick = { expanded = false; actions.logout() },
                    modifier = Modifier.testTag("sign_out"),
                )
            }
        }
    }
}
