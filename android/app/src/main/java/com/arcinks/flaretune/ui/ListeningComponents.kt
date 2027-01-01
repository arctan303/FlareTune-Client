package com.arcinks.flaretune.ui

import android.graphics.drawable.ColorDrawable
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import coil.ImageLoader
import com.arcinks.flaretune.R
import com.arcinks.flaretune.data.PlayedCollectionType
import com.arcinks.flaretune.model.AvailabilityStatus
import com.arcinks.flaretune.model.ClientNotice
import com.arcinks.flaretune.model.PlaylistSummary
import com.arcinks.flaretune.model.Song
import com.arcinks.flaretune.ui.theme.FlareBackdropBand
import com.arcinks.flaretune.ui.theme.FlareTokens
import com.arcinks.flaretune.ui.theme.LocalBackdropFreezeProvider
import com.arcinks.flaretune.ui.theme.LocalFlareBackdropState
import com.arcinks.flaretune.ui.theme.flareBackdropSource
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import com.arcinks.flaretune.ui.theme.rememberFlareBackdropState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Restrained press-scale micro-interaction applied exclusively on [graphicsLayer] so touch feedback
 * never triggers layout or recomposition.
 *
 * When [interactionSource] is supplied (paired with `clickable` / `combinedClickable`), press states
 * automatically respect scrollable-container tap delay and child button consumption, eliminating
 * scroll-start flicker and accidental parent shrinking.
 */
/**
 * Soft horizontal fading edge applied only on sides that can scroll further,
 * keeping start/end pills crisp at rest while preventing hard clipping mid-scroll.
 */
internal fun Modifier.horizontalFadingEdge(
    fadeWidth: Dp = 18.dp,
    fadeLeft: Boolean,
    fadeRight: Boolean,
): Modifier = if (!fadeLeft && !fadeRight) {
    this
} else {
    this
        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        .drawWithContent {
            drawContent()
            val w = size.width
            if (w <= 1f) return@drawWithContent
            val frac = (fadeWidth.toPx() / w).coerceIn(0.01f, 0.25f)
            val isRtl = layoutDirection == androidx.compose.ui.unit.LayoutDirection.Rtl
            val fadePhysicalLeft = if (isRtl) fadeRight else fadeLeft
            val fadePhysicalRight = if (isRtl) fadeLeft else fadeRight
            val leftColor = if (fadePhysicalLeft) Color.Transparent else Color.Black
            val rightColor = if (fadePhysicalRight) Color.Transparent else Color.Black
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to leftColor,
                    frac to Color.Black,
                    (1f - frac) to Color.Black,
                    1f to rightColor,
                ),
                blendMode = BlendMode.DstIn,
            )
        }
}

@Composable
internal fun Modifier.flarePressScale(
    enabled: Boolean = true,
    pressedScale: Float = 0.98f,
    hapticOnTap: Boolean = false,
    interactionSource: InteractionSource? = null,
): Modifier {
    val scale = remember { Animatable(1f) }
    val haptic = LocalHapticFeedback.current
    val latestEnabled by rememberUpdatedState(enabled)
    val latestPressedScale by rememberUpdatedState(pressedScale)
    val latestHapticOnTap by rememberUpdatedState(hapticOnTap)
    if (interactionSource != null) {
        LaunchedEffect(enabled) {
            if (!enabled && scale.value != 1f) {
                scale.animateTo(1f, FlareMotion.PressReleaseSpring)
            }
        }
        LaunchedEffect(interactionSource) {
            try {
                interactionSource.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> {
                            if (latestEnabled) {
                                launch {
                                    scale.animateTo(
                                        targetValue = latestPressedScale,
                                        animationSpec = tween(durationMillis = 90, easing = FlareMotion.StandardDecelerate),
                                    )
                                }
                            }
                        }
                        is PressInteraction.Release -> {
                            if (latestEnabled && latestHapticOnTap) {
                                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            launch {
                                scale.animateTo(1f, FlareMotion.PressReleaseSpring)
                            }
                        }
                        is PressInteraction.Cancel -> {
                            launch {
                                scale.animateTo(1f, FlareMotion.PressReleaseSpring)
                            }
                        }
                    }
                }
            } finally {
                if (scale.value != 1f) {
                    scale.snapTo(1f)
                }
            }
        }
        return this.graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        }
    }
    if (!enabled) return this
    val scope = rememberCoroutineScope()
    return this
        .graphicsLayer {
            val s = scale.value
            scaleX = s
            scaleY = s
        }
        .pointerInput(Unit) {
            val slop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = true, pass = PointerEventPass.Main)
                if (!latestEnabled) return@awaitEachGesture
                val startPos = down.position
                val pressJob = scope.launch {
                    delay(60L)
                    scale.animateTo(
                        targetValue = latestPressedScale,
                        animationSpec = tween(durationMillis = 90, easing = FlareMotion.StandardDecelerate),
                    )
                }
                var completedTap = false
                try {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Main)
                        val change = event.changes.firstOrNull { it.id == down.id } ?: break
                        if (!change.pressed) {
                            completedTap = !change.isConsumed
                            break
                        }
                        if (change.isConsumed || (change.position - startPos).getDistance() > slop) {
                            break
                        }
                    }
                } finally {
                    pressJob.cancel()
                    if (completedTap && latestEnabled && latestHapticOnTap) {
                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    }
                    if (scale.value != 1f || scale.isRunning) {
                        scope.launch {
                            scale.animateTo(1f, FlareMotion.PressReleaseSpring)
                        }
                    }
                }
            }
        }
}

/**
 * Shared nested scroll connection that absorbs downward overscroll at the bottom of sheet lists
 * so ModalBottomSheet does not jitter or bounce when reaching the bottom.
 */
@Composable
internal fun rememberAbsorbBottomOverscroll(): NestedScrollConnection = remember {
    object : NestedScrollConnection {
        override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
            if (available.y < 0f) available.copy(x = 0f) else Offset.Zero

        override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity =
            if (available.y < 0f) available.copy(x = 0f) else Velocity.Zero
    }
}

/**
 * Unified ModalBottomSheet shell across Queue, Action Menus, Song Pickers, and Ordering lists.
 */
internal val LocalFlareSheetDismiss = compositionLocalOf<((() -> Unit) -> Unit)?> { null }

@Stable
internal class ModalOverlayHost {
    var activeCount by mutableIntStateOf(0)
        private set

    fun register(): () -> Unit {
        activeCount++
        var released = false
        return {
            if (!released) {
                released = true
                activeCount = (activeCount - 1).coerceAtLeast(0)
            }
        }
    }
}

internal val LocalModalOverlayHost = staticCompositionLocalOf<ModalOverlayHost?> { null }

/**
 * True while the phone-landscape full-screen player is the immersive surface (host window hides system bars).
 * Overlay windows (queue drawer, song menu, dialogs) only hide their own system bars in that state, so landscape
 * drawers/dialogs shown outside the player keep the normal system bars.
 */
internal val LocalImmersivePlayerActive = staticCompositionLocalOf { false }

@Composable
internal fun RegisterModalOverlay() {
    val modalHost = LocalModalOverlayHost.current
    DisposableEffect(modalHost) {
        val release = modalHost?.register()
        onDispose { release?.invoke() }
    }
}

class FlareSheetDismissHandle {
    internal var dismissWithAction: ((() -> Unit) -> Unit)? = null

    fun dismiss(afterHide: () -> Unit) {
        val handler = dismissWithAction
        if (handler != null) {
            handler(afterHide)
        } else {
            afterHide()
        }
    }
}

internal val LocalFlareDialogDismiss = compositionLocalOf<((() -> Unit) -> Unit)?> { null }

/**
 * Unified animated modal dialog shell with hardware-composited scrim fade and subtle scale/lift
 * enter and exit transitions. Always registers with [LocalModalOverlayHost] so top feedback toasts
 * render above the dialog scrim.
 */
@Composable
internal fun FlareDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    dismissHandle: FlareSheetDismissHandle? = null,
    maxWidth: Dp = 560.dp,
    scrimAlpha: Float = 0.52f,
    content: @Composable (dismiss: (() -> Unit) -> Unit) -> Unit,
) {
    val context = LocalContext.current
    val overlayImmersive = LocalImmersivePlayerActive.current
    val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    val progress = remember { Animatable(if (animatorsEnabled) 0f else 1f) }
    var dismissing by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (animatorsEnabled) {
            progress.animateTo(1f, FlareMotion.standardTween())
        } else {
            progress.snapTo(1f)
        }
    }

    val animatedDismiss: (() -> Unit) -> Unit = { afterClose ->
        if (!dismissing) {
            dismissing = true
            scope.launch {
                try {
                    if (animatorsEnabled && progress.value > 0.01f) {
                        progress.animateTo(0f, FlareMotion.fastTween())
                    }
                } finally {
                    dismissing = false
                    afterClose()
                }
            }
        }
    }

    SideEffect {
        dismissHandle?.dismissWithAction = animatedDismiss
    }
    RegisterModalOverlay()
    DisposableEffect(dismissHandle) {
        onDispose {
            dismissHandle?.dismissWithAction = null
        }
    }

    Dialog(
        onDismissRequest = { if (dismissOnBackPress) animatedDismiss(latestOnDismiss) },
        properties = DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        val dialogView = LocalView.current
        SideEffect {
            (dialogView.parent as? DialogWindowProvider)?.window?.apply {
                configureEdgeToEdgeOverlayWindow(this)
                if (overlayImmersive) hideSystemBarsForImmersiveOverlay(dialogView)
                clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0f)
                setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
                if (attributes.width != WindowManager.LayoutParams.MATCH_PARENT ||
                    attributes.height != WindowManager.LayoutParams.MATCH_PARENT
                ) {
                    setLayout(
                        WindowManager.LayoutParams.MATCH_PARENT,
                        WindowManager.LayoutParams.MATCH_PARENT,
                    )
                }
                setWindowAnimations(0)
            }
        }
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = progress.value }
                    .background(Color.Black.copy(alpha = scrimAlpha))
                    .then(
                        if (dismissOnClickOutside) {
                            Modifier.pointerInput(Unit) {
                                awaitEachGesture {
                                    awaitFirstDown(requireUnconsumed = true)
                                    var allUp = false
                                    while (!allUp) {
                                        val event = awaitPointerEvent()
                                        if (event.changes.all { !it.pressed }) {
                                            allUp = true
                                            if (event.changes.none { it.isConsumed }) {
                                                animatedDismiss(latestOnDismiss)
                                            }
                                        }
                                    }
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
            )
            Box(
                Modifier
                    .fillMaxSize()
                    .systemBarsPadding()
                    .imePadding()
                    .padding(horizontal = 24.dp, vertical = 24.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier
                        .widthIn(max = maxWidth)
                        .graphicsLayer {
                            val p = progress.value.coerceIn(0f, 1f)
                            alpha = p
                            val s = 0.94f + 0.06f * p
                            scaleX = s
                            scaleY = s
                            translationY = (1f - p) * 10.dp.toPx()
                        }
                        .pointerInput(Unit) {
                            awaitEachGesture {
                                awaitFirstDown(requireUnconsumed = true)
                                while (true) {
                                    val event = awaitPointerEvent()
                                    event.changes.forEach { if (!it.isConsumed) it.consume() }
                                    if (event.changes.none { it.pressed }) break
                                }
                            }
                        },
                ) {
                    CompositionLocalProvider(
                        LocalFlareDialogDismiss provides animatedDismiss,
                        LocalFlareGlassMenuHost provides null,
                        LocalFlareBackdropState provides null,
                    ) {
                        content(animatedDismiss)
                    }
                }
            }
        }
    }
}

/**
 * Unified Material 3 alert dialog with smooth open/close animations and consistent spacing.
 */
@Composable
internal fun FlareAlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: (@Composable () -> Unit)? = null,
    title: (@Composable () -> Unit)? = null,
    text: (@Composable () -> Unit)? = null,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    dismissHandle: FlareSheetDismissHandle? = null,
) {
    FlareDialog(
        onDismissRequest = onDismissRequest,
        dismissOnBackPress = dismissOnBackPress,
        dismissOnClickOutside = dismissOnClickOutside,
        dismissHandle = dismissHandle,
        maxWidth = 420.dp,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            tonalElevation = 6.dp,
            modifier = modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (title != null) {
                    CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
                        ProvideTextStyle(MaterialTheme.typography.headlineSmall) {
                            title()
                        }
                    }
                }
                if (text != null) {
                    Box(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurfaceVariant) {
                            ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                                text()
                            }
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    dismissButton?.invoke()
                    confirmButton()
                }
            }
        }
    }
}

internal fun isPhoneConfig(config: android.content.res.Configuration): Boolean =
    if (config.smallestScreenWidthDp != android.content.res.Configuration.SMALLEST_SCREEN_WIDTH_DP_UNDEFINED) {
        config.smallestScreenWidthDp in 1 until 600
    } else {
        minOf(config.screenWidthDp, config.screenHeightDp) < 600
    }

internal fun isPhoneLandscapeConfig(config: android.content.res.Configuration): Boolean =
    isPhoneConfig(config) && config.screenWidthDp > config.screenHeightDp

internal fun isPhoneDisplay(context: android.content.Context, config: android.content.res.Configuration): Boolean {
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
        val wm = context.getSystemService(WindowManager::class.java)
        val bounds = wm?.maximumWindowMetrics?.bounds
        val density = context.resources.displayMetrics.density.takeIf { it > 0f }
            ?: (config.densityDpi.takeIf { it > 0 }?.div(160f) ?: 1f)
        if (bounds != null && bounds.width() > 0 && bounds.height() > 0) {
            val shortSideDp = minOf(bounds.width(), bounds.height()) / density
            return shortSideDp < 600f
        }
    }
    return isPhoneConfig(config)
}

internal fun isPhoneLandscapeDisplay(context: android.content.Context, config: android.content.res.Configuration): Boolean =
    isPhoneDisplay(context, config) &&
        config.screenWidthDp > config.screenHeightDp &&
        minOf(config.screenWidthDp, config.screenHeightDp) < 600

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FlareModalSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetGesturesEnabled: Boolean = true,
    dismissHandle: FlareSheetDismissHandle? = null,
    blockDismiss: Boolean = false,
    onNavigateBack: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val configuration = LocalConfiguration.current
    val sheetContext = LocalContext.current
    if (isPhoneLandscapeDisplay(sheetContext, configuration)) {
        val context = LocalContext.current
        val overlayImmersive = LocalImmersivePlayerActive.current
        val animatorsEnabled = remember(context) { systemAnimatorsEnabled(context) }
        val isRtl = LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
        val scope = rememberCoroutineScope()
        val latestOnDismiss by rememberUpdatedState(onDismissRequest)
        val slideProgress = remember { Animatable(0f) }
        var dismissing by remember { mutableStateOf(false) }
        LaunchedEffect(animatorsEnabled) {
            if (animatorsEnabled) {
                slideProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 260, easing = FlareMotion.StandardDecelerate),
                )
            } else {
                slideProgress.snapTo(1f)
            }
        }
        val animatedDismiss: (() -> Unit) -> Unit = { afterHide ->
            if (!dismissing) {
                dismissing = true
                scope.launch {
                    var completed = false
                    try {
                        if (animatorsEnabled) {
                            slideProgress.animateTo(
                                targetValue = 0f,
                                animationSpec = tween(durationMillis = 200, easing = FlareMotion.StandardDecelerate),
                            )
                        } else {
                            slideProgress.snapTo(0f)
                        }
                        completed = true
                    } finally {
                        dismissing = false
                        if (completed || slideProgress.value <= 0.001f) {
                            afterHide()
                        }
                    }
                }
            }
        }
        SideEffect {
            dismissHandle?.dismissWithAction = animatedDismiss
        }
        val modalHost = LocalModalOverlayHost.current
        DisposableEffect(modalHost) {
            val release = modalHost?.register()
            onDispose { release?.invoke() }
        }
        DisposableEffect(dismissHandle) {
            onDispose {
                dismissHandle?.dismissWithAction = null
            }
        }
        val drawerWidth = (configuration.screenWidthDp.dp * 0.50f).coerceIn(320.dp, 420.dp)
        val density = LocalDensity.current
        val drawerWidthPx = with(density) { (drawerWidth + 24.dp).toPx() }
        val signedDrawerOffsetPx = if (isRtl) -drawerWidthPx else drawerWidthPx
        val safeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
        val requestClose: () -> Unit = {
            if (!blockDismiss && !dismissing) {
                animatedDismiss { latestOnDismiss() }
            }
        }
        Dialog(
            onDismissRequest = {
                if (!blockDismiss && !dismissing) {
                    if (onNavigateBack != null) onNavigateBack()
                    else animatedDismiss { latestOnDismiss() }
                }
            },
            properties = DialogProperties(
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
                dismissOnBackPress = !blockDismiss && onNavigateBack == null,
                dismissOnClickOutside = false,
            ),
        ) {
            val sheetView = LocalView.current
            SideEffect {
                (sheetView.parent as? DialogWindowProvider)?.window?.let { window ->
                    configureEdgeToEdgeOverlayWindow(window)
                    // This landscape drawer is a separate overlay window: when it belongs to the immersive player,
                    // keep system bars hidden so opening the queue / song menu over it does not make them reappear.
                    if (overlayImmersive) window.hideSystemBarsForImmersiveOverlay(sheetView)
                }
            }
            Box(Modifier.fillMaxSize()) {
                Box(
                    Modifier.fillMaxSize()
                        .graphicsLayer { alpha = slideProgress.value.coerceIn(0f, 1f) }
                        .background(Color.Black.copy(alpha = 0.48f))
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            enabled = !blockDismiss,
                            onClick = requestClose,
                        ),
                )
                Box(
                    Modifier.fillMaxSize()
                        .windowInsetsPadding(safeInsets)
                        .padding(10.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Surface(
                        shape = RoundedCornerShape(24.dp),
                        color = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp,
                        shadowElevation = 16.dp,
                        modifier = modifier
                            .width(drawerWidth)
                            .fillMaxHeight()
                            .graphicsLayer {
                                translationX = (1f - slideProgress.value.coerceIn(0f, 1f)) * signedDrawerOffsetPx
                            },
                    ) {
                        CompositionLocalProvider(
                            LocalFlareSheetDismiss provides animatedDismiss,
                            LocalFlareGlassMenuHost provides null,
                            LocalFlareBackdropState provides null,
                        ) {
                            BackHandler(enabled = onNavigateBack != null) {
                                if (!blockDismiss) onNavigateBack?.invoke()
                            }
                            Column(Modifier.fillMaxSize()) {
                                content()
                            }
                        }
                    }
                }
            }
        }
        return
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val latestOnDismiss by rememberUpdatedState(onDismissRequest)
    var dismissing by remember { mutableStateOf(false) }
    val animatedDismiss: (() -> Unit) -> Unit = { afterHide ->
        if (!dismissing) {
            dismissing = true
            scope.launch {
                var completed = false
                try {
                    if (sheetState.isVisible) {
                        sheetState.hide()
                    }
                    completed = true
                } finally {
                    dismissing = false
                    if (completed || !sheetState.isVisible) {
                        afterHide()
                    }
                }
            }
        }
    }
    SideEffect {
        dismissHandle?.dismissWithAction = animatedDismiss
    }
    val modalHost = LocalModalOverlayHost.current
    DisposableEffect(modalHost) {
        val release = modalHost?.register()
        onDispose { release?.invoke() }
    }
    DisposableEffect(dismissHandle) {
        onDispose {
            dismissHandle?.dismissWithAction = null
        }
    }
    ModalBottomSheet(
        onDismissRequest = { if (!dismissing) latestOnDismiss() },
        sheetState = sheetState,
        sheetGesturesEnabled = sheetGesturesEnabled,
        properties = ModalBottomSheetProperties(
            shouldDismissOnBackPress = !blockDismiss && onNavigateBack == null,
            shouldDismissOnClickOutside = !blockDismiss,
        ),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 2.dp,
        modifier = modifier,
    ) {
        val sheetView = LocalView.current
        SideEffect {
            (sheetView.parent as? DialogWindowProvider)?.window?.let(::configureEdgeToEdgeOverlayWindow)
        }
        CompositionLocalProvider(
            LocalFlareSheetDismiss provides animatedDismiss,
            LocalFlareGlassMenuHost provides null,
            LocalFlareBackdropState provides null,
        ) {
            BackHandler(enabled = onNavigateBack != null) { if (!blockDismiss) onNavigateBack?.invoke() }
            content()
        }
    }
}

internal fun configureEdgeToEdgeOverlayWindow(window: android.view.Window) {
    androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
    window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
    @Suppress("DEPRECATION")
    window.statusBarColor = android.graphics.Color.TRANSPARENT
    @Suppress("DEPRECATION")
    window.navigationBarColor = android.graphics.Color.TRANSPARENT
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
        window.isStatusBarContrastEnforced = false
        window.isNavigationBarContrastEnforced = false
    }
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
    }
}

/**
 * Overlay windows (queue drawer, song menu, dialogs) are separate Android windows: their system bars are visible
 * by default, so opening one over the immersive phone-landscape player makes the status/navigation bars pop back.
 * Hide them on the overlay window too, keeping swipe-to-reveal transient behavior.
 */
private fun android.view.Window.hideSystemBarsForImmersiveOverlay(view: android.view.View) {
    fun hideNow() {
        val controller = androidx.core.view.WindowCompat.getInsetsController(this, view)
        controller.systemBarsBehavior =
            androidx.core.view.WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(androidx.core.view.WindowInsetsCompat.Type.systemBars())
    }
    hideNow()
    decorView.post {
        if (decorView.isAttachedToWindow) hideNow()
    }
}

@Composable
internal fun FlareSheetHeader(
    title: String,
    subtitle: String? = null,
    onClose: (() -> Unit)? = null,
    closeEnabled: Boolean = true,
    trailingActions: @Composable RowScope.() -> Unit = {},
) {
    val dismissSheet = LocalFlareSheetDismiss.current
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, end = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        trailingActions()
        if (onClose != null) {
            ActionIcon(
                ClientIcons.Close,
                stringResource(R.string.ft_close),
                { dismissSheet?.invoke(onClose) ?: onClose() },
                enabled = closeEnabled,
            )
        }
    }
}

/**
 * Animated trash icon whose lid progressively hinges open as swipe progress approaches delete threshold,
 * reversing smoothly when the user drags back.
 */
@Composable
internal fun AnimatedTrashIcon(
    progressProvider: () -> Float,
    armed: Boolean,
    tintProvider: () -> Color,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier
            .size(24.dp)
            .drawWithCache {
                val w = size.width
                val h = size.height
                val sx = w / 24f
                val sy = h / 24f
                val stroke = Stroke(width = 2.0f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                val lidHandleStroke = Stroke(width = 1.9f * sx)
                val bin = Path().apply {
                    moveTo(6.2f * sx, 7.2f * sy)
                    lineTo(7.2f * sx, 19.3f * sy)
                    quadraticTo(7.35f * sx, 21.0f * sy, 9.0f * sx, 21.0f * sy)
                    lineTo(15.0f * sx, 21.0f * sy)
                    quadraticTo(16.65f * sx, 21.0f * sy, 16.8f * sx, 19.3f * sy)
                    lineTo(17.8f * sx, 7.2f * sy)
                }
                val ribLeftStart = Offset(10f * sx, 11f * sy)
                val ribLeftEnd = Offset(10.3f * sx, 17f * sy)
                val ribRightStart = Offset(14f * sx, 11f * sy)
                val ribRightEnd = Offset(13.7f * sx, 17f * sy)
                val lidPivot = Offset(4.5f * sx, 6.2f * sy)
                val lidStart = Offset(4.2f * sx, 6.2f * sy)
                val lidEnd = Offset(19.8f * sx, 6.2f * sy)
                val handleTopLeft = Offset(9.2f * sx, 3.2f * sy)
                val handleSize = Size(5.6f * sx, 3.0f * sy)
                val handleCorner = CornerRadius(1.2f * sx, 1.2f * sy)
                onDrawBehind {
                    val tint = tintProvider()
                    val lidAngle = -36f * progressProvider().coerceIn(0f, 1f)
                    drawPath(bin, color = tint, style = stroke)
                    drawLine(tint, ribLeftStart, ribLeftEnd, strokeWidth = 1.9f * sx, cap = StrokeCap.Round)
                    drawLine(tint, ribRightStart, ribRightEnd, strokeWidth = 1.9f * sx, cap = StrokeCap.Round)
                    rotate(degrees = lidAngle, pivot = lidPivot) {
                        drawLine(
                            color = tint,
                            start = lidStart,
                            end = lidEnd,
                            strokeWidth = 2.1f * sx,
                            cap = StrokeCap.Round,
                        )
                        drawRoundRect(
                            color = tint,
                            topLeft = handleTopLeft,
                            size = handleSize,
                            cornerRadius = handleCorner,
                            style = lidHandleStroke,
                        )
                    }
                }
            },
    )
}

@Composable
internal fun PlaylistSummary.displayName(): String =
    if (kind == "favorite") stringResource(R.string.ft_liked_songs) else name

/**
 * Programmatically drawn coral-red five-pointed star on a crisp white canvas for the special
 * "Favorites / 我的收藏" playlist, matching the web `collection-star.svg` artwork.
 */
@Composable
internal fun FavoriteHeartCover(
    modifier: Modifier = Modifier,
) {
    val dark = isFlareDarkTheme()
    val bgTop = if (dark) Color(0xFF261C20) else Color(0xFFFFFFFF)
    val bgBottom = if (dark) Color(0xFF181619) else Color(0xFFF6F6F8)
    val glowColor = if (dark) Color(0x36FF4D6D) else Color(0x18EF3150)
    val starColor = if (dark) Color(0xFFFF4D6D) else Color(0xFFEF3150)
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val minDim = minOf(w, h)
            val bgBrush = Brush.linearGradient(
                colors = listOf(bgTop, bgBottom),
                start = Offset.Zero,
                end = Offset(w, h),
            )
            val center = Offset(w * 0.5f, h * 0.5f)
            val glowRadius = (minDim * 0.46f).coerceAtLeast(1f)
            val glowBrush = Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = center,
                radius = glowRadius,
            )
            val s = minDim / 256f
            val ox = (w - minDim) * 0.5f
            val oy = (h - minDim) * 0.5f
            val path = Path().apply {
                moveTo(ox + 129.43f * s, oy + 63.74f * s)
                lineTo(ox + 144.15f * s, oy + 102.2f * s)
                quadraticTo(ox + 145.05f * s, oy + 104.54f * s, ox + 147.54f * s, oy + 104.67f * s)
                lineTo(ox + 188.68f * s, oy + 106.78f * s)
                quadraticTo(ox + 192.67f * s, oy + 106.99f * s, ox + 189.56f * s, oy + 109.5f * s)
                lineTo(ox + 157.53f * s, oy + 135.39f * s)
                quadraticTo(ox + 155.58f * s, oy + 136.96f * s, ox + 156.23f * s, oy + 139.38f * s)
                lineTo(ox + 166.93f * s, oy + 179.15f * s)
                quadraticTo(ox + 167.97f * s, oy + 183.01f * s, ox + 164.62f * s, oy + 180.83f * s)
                lineTo(ox + 130.1f * s, oy + 158.36f * s)
                quadraticTo(ox + 128f * s, oy + 157f * s, ox + 125.9f * s, oy + 158.36f * s)
                lineTo(ox + 91.38f * s, oy + 180.83f * s)
                quadraticTo(ox + 88.03f * s, oy + 183.01f * s, ox + 89.07f * s, oy + 179.15f * s)
                lineTo(ox + 99.77f * s, oy + 139.38f * s)
                quadraticTo(ox + 100.42f * s, oy + 136.96f * s, ox + 98.47f * s, oy + 135.39f * s)
                lineTo(ox + 66.44f * s, oy + 109.5f * s)
                quadraticTo(ox + 63.33f * s, oy + 106.99f * s, ox + 67.32f * s, oy + 106.78f * s)
                lineTo(ox + 108.46f * s, oy + 104.67f * s)
                quadraticTo(ox + 110.95f * s, oy + 104.54f * s, ox + 111.85f * s, oy + 102.2f * s)
                lineTo(ox + 126.57f * s, oy + 63.74f * s)
                quadraticTo(ox + 128f * s, oy + 60f * s, ox + 129.43f * s, oy + 63.74f * s)
                close()
            }
            onDrawBehind {
                drawRect(brush = bgBrush)
                drawCircle(brush = glowBrush, radius = glowRadius, center = center)
                drawPath(path = path, color = starColor)
            }
        },
    )
}

/**
 * Programmatically drawn emerald-green download emblem adapting to light and dark themes
 * for the special "Downloaded / 已下载" playlist entry, styled as a sibling to [FavoriteHeartCover].
 */
@Composable
internal fun DownloadedCover(
    modifier: Modifier = Modifier,
) {
    val dark = isFlareDarkTheme()
    val bgTop = if (dark) Color(0xFF18261F) else Color(0xFFFFFFFF)
    val bgBottom = if (dark) Color(0xFF141917) else Color(0xFFF6F6F8)
    val glowColor = if (dark) Color(0x3226D06C) else Color(0x16159D56)
    val accent = if (dark) Color(0xFF26D06C) else Color(0xFF159D56)
    Box(
        modifier = modifier.drawWithCache {
            val w = size.width
            val h = size.height
            val minDim = minOf(w, h)
            val bgBrush = Brush.linearGradient(
                colors = listOf(bgTop, bgBottom),
                start = Offset.Zero,
                end = Offset(w, h),
            )
            val center = Offset(w * 0.5f, h * 0.5f)
            val glowRadius = (minDim * 0.46f).coerceAtLeast(1f)
            val glowBrush = Brush.radialGradient(
                colors = listOf(glowColor, Color.Transparent),
                center = center,
                radius = glowRadius,
            )
            val s = minDim / 256f
            val ox = (w - minDim) * 0.5f
            val oy = (h - minDim) * 0.5f
            val stroke = Stroke(width = 16f * s, cap = StrokeCap.Round, join = StrokeJoin.Round)
            val arrowPath = Path().apply {
                moveTo(ox + 128f * s, oy + 66f * s)
                lineTo(ox + 128f * s, oy + 148f * s)
                moveTo(ox + 92f * s, oy + 116f * s)
                lineTo(ox + 128f * s, oy + 152f * s)
                lineTo(ox + 164f * s, oy + 116f * s)
            }
            val trayPath = Path().apply {
                moveTo(ox + 76f * s, oy + 162f * s)
                lineTo(ox + 76f * s, oy + 174f * s)
                quadraticTo(ox + 76f * s, oy + 186f * s, ox + 88f * s, oy + 186f * s)
                lineTo(ox + 168f * s, oy + 186f * s)
                quadraticTo(ox + 180f * s, oy + 186f * s, ox + 180f * s, oy + 174f * s)
                lineTo(ox + 180f * s, oy + 162f * s)
            }
            onDrawBehind {
                drawRect(brush = bgBrush)
                drawCircle(brush = glowBrush, radius = glowRadius, center = center)
                drawPath(path = arrowPath, color = accent, style = stroke)
                drawPath(path = trayPath, color = accent, style = stroke)
            }
        },
    )
}

/**
 * Playlist / favorite / downloads artwork renderer: supports special drawn covers for favorites
 * and downloads, custom cover, 2x2 multi-cover collage, single cover, and thematic gradient placeholder.
 */
@Composable
internal fun PlaylistCoverArt(
    name: String,
    customCoverUrl: String?,
    previewCovers: List<String>,
    isFavorite: Boolean,
    loader: ImageLoader?,
    modifier: Modifier = Modifier,
    radius: Dp = 8.dp,
    fallbackIcon: ImageVector = if (isFavorite) ClientIcons.Heart else ClientIcons.Music,
    isDownloaded: Boolean = false,
) {
    val validPreviews = remember(previewCovers) { previewCovers.filter { it.isNotBlank() }.distinct() }
    val shape = RoundedCornerShape(radius)
    Box(
        modifier
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh),
        contentAlignment = Alignment.Center,
    ) {
        when {
            isFavorite -> {
                FavoriteHeartCover(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("favorite_heart_cover")
                        .semantics { contentDescription = name },
                )
            }
            isDownloaded -> {
                DownloadedCover(
                    modifier = Modifier
                        .fillMaxSize()
                        .testTag("downloaded_playlist_cover")
                        .semantics { contentDescription = name },
                )
            }
            loader != null && !customCoverUrl.isNullOrBlank() -> {
                val customReq = rememberCoverImageRequestPx(customCoverUrl, loader, PlayerPrewarmArtworkPx)
                var customFailed by remember(customCoverUrl, loader) { mutableStateOf(false) }
                if (customFailed) {
                    if (fallbackIcon == ClientIcons.Music || fallbackIcon == ClientIcons.Disc) {
                        DefaultAlbumCover(Modifier.fillMaxSize())
                    } else {
                        Icon(
                            fallbackIcon,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    SessionArtwork(
                        model = customReq,
                        imageLoader = loader,
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onSuccess = { customFailed = false },
                        onError = { customFailed = true },
                    )
                }
            }
            loader != null && validPreviews.size >= 4 -> {
                val tile0 = rememberCoverImageRequestPx(validPreviews[0], loader, ThumbArtworkPx)
                val tile1 = rememberCoverImageRequestPx(validPreviews[1], loader, ThumbArtworkPx)
                val tile2 = rememberCoverImageRequestPx(validPreviews[2], loader, ThumbArtworkPx)
                val tile3 = rememberCoverImageRequestPx(validPreviews[3], loader, ThumbArtworkPx)
                Column(Modifier.fillMaxSize()) {
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        SessionArtwork(tile0, null, loader, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                        SessionArtwork(tile1, null, loader, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                    }
                    Row(Modifier.weight(1f).fillMaxWidth()) {
                        SessionArtwork(tile2, null, loader, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                        SessionArtwork(tile3, null, loader, Modifier.weight(1f).fillMaxHeight(), contentScale = ContentScale.Crop)
                    }
                }
            }
            loader != null && validPreviews.isNotEmpty() -> {
                val firstUrl = validPreviews.first()
                val firstReq = rememberCoverImageRequestPx(firstUrl, loader, PlayerPrewarmArtworkPx)
                var previewFailed by remember(firstUrl, loader) { mutableStateOf(false) }
                if (previewFailed) {
                    if (fallbackIcon == ClientIcons.Music || fallbackIcon == ClientIcons.Disc) {
                        DefaultAlbumCover(Modifier.fillMaxSize())
                    } else {
                        Icon(
                            fallbackIcon,
                            contentDescription = null,
                            modifier = Modifier.size(34.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    SessionArtwork(
                        model = firstReq,
                        imageLoader = loader,
                        contentDescription = name,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onSuccess = { previewFailed = false },
                        onError = { previewFailed = true },
                    )
                }
            }
            else -> {
                if (fallbackIcon == ClientIcons.Music || fallbackIcon == ClientIcons.Disc) {
                    DefaultAlbumCover(Modifier.fillMaxSize())
                } else {
                    Icon(
                        fallbackIcon,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp),
                        tint = if (isFavorite) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/**
 * Multi-row horizontally scrolling shelf of unified [SongRow] items (up to [limit] tracks,
 * [rowsPerColumn] tracks per vertical column, defaulting to 4 rows per column). Wide layouts
 * (>= 700dp) size each column to ~2/5 of the available width so two full columns show while the
 * third peeks ~1/5 on the right.
 */
@Composable
internal fun UnifiedSongSectionList(
    songs: List<Song>,
    currentSongId: String?,
    playing: Boolean,
    buffering: Boolean,
    loader: ImageLoader?,
    modifier: Modifier = Modifier,
    limit: Int = 16,
    rowsPerColumn: Int = 4,
    tagPrefix: String = "shelf_song_",
    availableWidth: Dp = Dp.Unspecified,
    selectionActive: Boolean = false,
    selectedIds: Set<String> = emptySet(),
    onLongSelect: ((Song) -> Unit)? = null,
    menuSourceFor: ((Song, Int) -> SongMenuSource)? = null,
    onSelect: (Song, Int) -> Unit,
) {
    val visible = remember(songs, limit) { songs.take(limit) }
    if (visible.isEmpty()) return
    val safeRows = rowsPerColumn.coerceAtLeast(1)
    val columns = remember(visible, safeRows) { visible.chunked(safeRows) }
    if (availableWidth.isSpecified) {
        val columnWidth = resolveUnifiedShelfColumnWidth(availableWidth)
        UnifiedSongSectionListContent(
            columns = columns,
            safeRows = safeRows,
            columnWidth = columnWidth,
            currentSongId = currentSongId,
            playing = playing,
            buffering = buffering,
            loader = loader,
            tagPrefix = tagPrefix,
            selectionActive = selectionActive,
            selectedIds = selectedIds,
            onLongSelect = onLongSelect,
            menuSourceFor = menuSourceFor,
            onSelect = onSelect,
            modifier = modifier.fillMaxWidth(),
        )
    } else {
        BoxWithConstraints(modifier.fillMaxWidth()) {
            val columnWidth = resolveUnifiedShelfColumnWidth(maxWidth)
            UnifiedSongSectionListContent(
                columns = columns,
                safeRows = safeRows,
                columnWidth = columnWidth,
                currentSongId = currentSongId,
                playing = playing,
                buffering = buffering,
                loader = loader,
                tagPrefix = tagPrefix,
                selectionActive = selectionActive,
                selectedIds = selectedIds,
                onLongSelect = onLongSelect,
                menuSourceFor = menuSourceFor,
                onSelect = onSelect,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

private fun resolveUnifiedShelfColumnWidth(availableWidth: Dp): Dp =
    if (availableWidth >= 700.dp) {
        ((availableWidth - 26.dp) * 0.40f).coerceIn(272.dp, 540.dp)
    } else {
        ((availableWidth - 20.dp) * 0.86f).coerceIn(264.dp, 360.dp)
    }

@Composable
private fun UnifiedSongSectionListContent(
    columns: List<List<Song>>,
    safeRows: Int,
    columnWidth: Dp,
    currentSongId: String?,
    playing: Boolean,
    buffering: Boolean,
    loader: ImageLoader?,
    tagPrefix: String,
    selectionActive: Boolean = false,
    selectedIds: Set<String> = emptySet(),
    onLongSelect: ((Song) -> Unit)? = null,
    menuSourceFor: ((Song, Int) -> SongMenuSource)? = null,
    onSelect: (Song, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val rowState = rememberLazyListState()
    val snapFlingBehavior = rememberSnapFlingBehavior(lazyListState = rowState)
    LazyRow(
        state = rowState,
        flingBehavior = snapFlingBehavior,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(columns, key = { colIdx, _ -> "col_$colIdx" }) { colIdx, columnSongs ->
            Column(
                Modifier.width(columnWidth),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                columnSongs.forEachIndexed { rowIdx, song ->
                    val flatIndex = colIdx * safeRows + rowIdx
                    val current = song.id == currentSongId
                    val unavailableReason = if (song.availability.isAvailable) null else song.unavailableReason()
                    SongRow(
                        song = song,
                        imageLoader = loader,
                        current = current,
                        playing = playing,
                        buffering = current && buffering,
                        clickEnabled = song.canPlay || song.availability.isAvailable,
                        horizontalPadding = 6.dp,
                        selectionActive = selectionActive,
                        selected = song.id in selectedIds,
                        onLongClick = onLongSelect?.let { { it(song) } },
                        unavailableReason = unavailableReason,
                        menuSource = menuSourceFor?.invoke(song, flatIndex) ?: SongMenuSource.Feed(),
                        modifier = Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .testTag(tagPrefix + song.id),
                        onClick = { onSelect(song, flatIndex) },
                    )
                }
            }
        }
    }
}

/**
 * Unified collection detail page skeleton shared by Playlists, Favorites, and Albums.
 * Wide viewports (>= 840dp) render a YT Music-inspired split pane (fixed artwork + controls on the left,
 * independently scrolling bounded track list on the right).
 */
@Composable
internal fun DetailAmbientBackdrop(
    coverUrl: String?,
    loader: ImageLoader?,
    topInset: Dp,
) {
    val bgColor = MaterialTheme.colorScheme.background
    if (!coverUrl.isNullOrBlank() && loader != null) {
        Box(
            Modifier.fillMaxWidth()
                .height(topInset + 320.dp),
        ) {
            PreblurredCoverBackdrop(
                coverUrl = coverUrl,
                imageLoader = loader,
                alpha = 0.24f,
                targetSize = 64,
                radius = 14,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        0f to bgColor.copy(alpha = 0.12f),
                        0.55f to bgColor.copy(alpha = 0.65f),
                        1f to bgColor,
                    ),
                ),
            )
        }
    }
}

@Composable
internal fun CollectionDetailScaffold(
    kindLabel: String,
    title: String,
    subtitle: String? = null,
    onSubtitleClick: (() -> Unit)? = null,
    metaLine: String? = null,
    coverUrl: String? = null,
    previewCovers: List<String> = emptyList(),
    isFavorite: Boolean = false,
    isDownloaded: Boolean = false,
    fallbackIcon: ImageVector = ClientIcons.Music,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    testTag: String,
    backTag: String = "detail_back",
    onBack: () -> Unit,
    headerExtraActions: @Composable RowScope.() -> Unit = {},
    primaryActions: @Composable () -> Unit,
    loading: Boolean = false,
    notice: ClientNotice? = null,
    noticeTag: String = "detail_retry",
    onRetry: (() -> Unit)? = null,
    secondaryNotice: ClientNotice? = null,
    emptyMessage: String,
    isEmpty: Boolean,
    listTestTag: String = "detail_track_list",
    topBarOverride: (@Composable () -> Unit)? = null,
    listHeader: (@Composable () -> Unit)? = null,
    tracksContent: LazyListScope.() -> Unit,
) {
    val listState = rememberLazyListState()
    val scrolledPastHero by remember {
        derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 220 }
    }
    val bgColor = MaterialTheme.colorScheme.background
    val topBackdrop = rememberFlareBackdropState()
    val freezeBackdrop = LocalBackdropFreezeProvider.current
    val pageActive = LocalSecondaryPageActive.current
    val topBarClearance = topInset + 60.dp

    BoxWithConstraints(
        Modifier.fillMaxSize().background(bgColor).testTag(testTag),
    ) {
        val splitPane = maxWidth >= 840.dp
        val mediumWide = maxWidth >= 600.dp
        val ambientUrl = coverUrl ?: previewCovers.firstOrNull { it.isNotBlank() }

        fun LazyListScope.detailFeedNoticesAndTracks() {
            if (notice != null) {
                item(key = "collection-notice") {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Notice(notice)
                        if (onRetry != null) {
                            TextButton(onClick = onRetry, modifier = Modifier.testTag(noticeTag)) {
                                Text(stringResource(R.string.ft_retry))
                            }
                        }
                    }
                }
            }
            if (secondaryNotice != null) {
                item(key = "collection-secondary-notice") {
                    Notice(secondaryNotice, Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                }
            }
            if (listHeader != null) item(key = "collection-filter") { listHeader() }
            if (isEmpty && !loading) {
                item(key = "collection-empty") {
                    Box(
                        Modifier.fillMaxWidth().heightIn(min = 180.dp).padding(32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            emptyMessage,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                tracksContent()
            }
        }

        val retainedTopBarOverride = remember { mutableStateOf<(@Composable () -> Unit)?>(null) }
        if (topBarOverride != null) {
            retainedTopBarOverride.value = topBarOverride
        }
        Box(Modifier.fillMaxSize()) {
            // Layer 1: ambient cover wash + scrollable content sampled by the floating glass top bar
            Box(
                Modifier.fillMaxSize().flareBackdropSource(
                    state = topBackdrop,
                    bandHeight = topInset + 104.dp,
                    band = FlareBackdropBand.TOP,
                    enabled = pageActive,
                    freeze = freezeBackdrop,
                ),
            ) {
                if (loader != null && !ambientUrl.isNullOrBlank()) {
                    Box(
                        Modifier.fillMaxWidth().height(340.dp).align(Alignment.TopCenter),
                    ) {
                        PreblurredCoverBackdrop(
                            coverUrl = ambientUrl,
                            imageLoader = loader,
                            alpha = 0.24f,
                            targetSize = 64,
                            radius = 14,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            Modifier.fillMaxSize().background(
                                Brush.verticalGradient(
                                    0f to bgColor.copy(alpha = 0.12f),
                                    0.55f to bgColor.copy(alpha = 0.65f),
                                    1f to bgColor,
                                ),
                            ),
                        )
                    }
                }

                if (splitPane) {
                    val leftPaneWidth = (this@BoxWithConstraints.maxWidth * 0.38f).coerceIn(320.dp, 420.dp)
                    Row(Modifier.fillMaxSize()) {
                        Column(
                            Modifier.width(leftPaneWidth)
                                .fillMaxHeight()
                                .verticalScroll(rememberScrollState())
                                .padding(start = 28.dp, end = 24.dp, top = topBarClearance + 8.dp, bottom = bottomInset + 16.dp)
                                .testTag("detail_split_left"),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            PlaylistCoverArt(
                                name = title,
                                customCoverUrl = coverUrl,
                                previewCovers = previewCovers,
                                isFavorite = isFavorite,
                                isDownloaded = isDownloaded,
                                loader = loader,
                                fallbackIcon = fallbackIcon,
                                modifier = Modifier.widthIn(max = 248.dp).fillMaxWidth().aspectRatio(1f),
                                radius = 16.dp,
                            )
                            Spacer(Modifier.height(18.dp))
                            Text(
                                kindLabel,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                title,
                                style = MaterialTheme.typography.headlineMedium,
                                fontWeight = FontWeight.Bold,
                                maxLines = 3,
                                overflow = TextOverflow.Ellipsis,
                                textAlign = TextAlign.Center,
                            )
                            if (!subtitle.isNullOrBlank()) {
                                Spacer(Modifier.height(2.dp))
                                Box(
                                    modifier = if (onSubtitleClick != null) {
                                        Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                                            .clip(RoundedCornerShape(8.dp))
                                            .clickable(role = Role.Button, onClick = onSubtitleClick)
                                            .padding(horizontal = 8.dp, vertical = 6.dp)
                                    } else {
                                        Modifier.padding(top = 4.dp)
                                    },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        subtitle,
                                        style = MaterialTheme.typography.bodyLarge,
                                        color = if (onSubtitleClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                            }
                            if (!metaLine.isNullOrBlank()) {
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    metaLine,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                            }
                            Spacer(Modifier.height(16.dp))
                            primaryActions()
                        }
                        Box(
                            Modifier.weight(1f).fillMaxHeight().padding(end = 20.dp),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.widthIn(max = 720.dp).fillMaxSize().testTag(listTestTag),
                                contentPadding = PaddingValues(top = topBarClearance + 4.dp, bottom = bottomInset + 16.dp),
                            ) {
                                detailFeedNoticesAndTracks()
                            }
                        }
                    }
                } else {
                    Box(
                        Modifier.fillMaxSize(),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize().testTag(listTestTag),
                            contentPadding = PaddingValues(top = topBarClearance, bottom = bottomInset),
                        ) {
                            item(key = "collection-masthead") {
                                if (mediumWide) {
                                    Row(
                                        Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 18.dp),
                                        horizontalArrangement = Arrangement.spacedBy(28.dp),
                                        verticalAlignment = Alignment.Bottom,
                                    ) {
                                        PlaylistCoverArt(
                                            name = title,
                                            customCoverUrl = coverUrl,
                                            previewCovers = previewCovers,
                                            isFavorite = isFavorite,
                                            isDownloaded = isDownloaded,
                                            loader = loader,
                                            fallbackIcon = fallbackIcon,
                                            modifier = Modifier.size(204.dp),
                                            radius = 16.dp,
                                        )
                                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                kindLabel,
                                                style = MaterialTheme.typography.labelLarge,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            Text(
                                                title,
                                                style = MaterialTheme.typography.headlineLarge,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            if (!subtitle.isNullOrBlank()) {
                                                Box(
                                                    modifier = if (onSubtitleClick != null) {
                                                        Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                                                            .clip(RoundedCornerShape(8.dp))
                                                            .clickable(role = Role.Button, onClick = onSubtitleClick)
                                                            .padding(end = 8.dp, top = 6.dp, bottom = 6.dp)
                                                    } else {
                                                        Modifier
                                                    },
                                                    contentAlignment = Alignment.CenterStart,
                                                ) {
                                                    Text(
                                                        subtitle,
                                                        style = MaterialTheme.typography.bodyLarge,
                                                        color = if (onSubtitleClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                        maxLines = 3,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                }
                                            }
                                            if (!metaLine.isNullOrBlank()) {
                                                Text(
                                                    metaLine,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            Spacer(Modifier.height(6.dp))
                                            primaryActions()
                                        }
                                    }
                                } else {
                                    Column(
                                        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                    ) {
                                        PlaylistCoverArt(
                                            name = title,
                                            customCoverUrl = coverUrl,
                                            previewCovers = previewCovers,
                                            isFavorite = isFavorite,
                                            isDownloaded = isDownloaded,
                                            loader = loader,
                                            fallbackIcon = fallbackIcon,
                                            modifier = Modifier.widthIn(max = 200.dp).fillMaxWidth().aspectRatio(1f),
                                            radius = 16.dp,
                                        )
                                        Spacer(Modifier.height(18.dp))
                                        Text(
                                            kindLabel,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                        )
                                        Spacer(Modifier.height(4.dp))
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.headlineLarge,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                            textAlign = TextAlign.Center,
                                        )
                                        if (!subtitle.isNullOrBlank()) {
                                            Spacer(Modifier.height(2.dp))
                                            Box(
                                                modifier = if (onSubtitleClick != null) {
                                                    Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                                                        .clip(RoundedCornerShape(8.dp))
                                                        .clickable(role = Role.Button, onClick = onSubtitleClick)
                                                        .padding(horizontal = 8.dp, vertical = 6.dp)
                                                } else {
                                                    Modifier.padding(top = 4.dp)
                                                },
                                                contentAlignment = Alignment.Center,
                                            ) {
                                                Text(
                                                    subtitle,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    color = if (onSubtitleClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis,
                                                    textAlign = TextAlign.Center,
                                                )
                                            }
                                        }
                                        if (!metaLine.isNullOrBlank()) {
                                            Spacer(Modifier.height(4.dp))
                                            Text(
                                                metaLine,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                textAlign = TextAlign.Center,
                                            )
                                        }
                                        Spacer(Modifier.height(16.dp))
                                        primaryActions()
                                    }
                                }
                            }

                            detailFeedNoticesAndTracks()
                        }
                    }
                }
                if (loading) {
                    LinearProgressIndicator(Modifier.align(Alignment.TopCenter).padding(top = topBarClearance).fillMaxWidth())
                }
            }

            // Layer 2: floating glass top controls
            CompositionLocalProvider(LocalFlareBackdropState provides topBackdrop) {
                AnimatedContent(
                    targetState = topBarOverride != null,
                    transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                    modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
                    label = "collection_detail_topbar",
                ) { hasOverride ->
                    val activeOverride = topBarOverride ?: retainedTopBarOverride.value
                    if (hasOverride && activeOverride != null) {
                        Box(
                            Modifier.fillMaxWidth()
                                .padding(top = topInset + 4.dp, start = 12.dp, end = 12.dp)
                                .flareGlassSurface(shape = RoundedCornerShape(24.dp), elevation = 10.dp),
                        ) {
                            activeOverride()
                        }
                    } else {
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(top = topInset + 4.dp, start = 12.dp, end = 12.dp, bottom = 6.dp)
                                .heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(FlareTokens.TouchTargetMin)
                                    .flareGlassSurface(shape = CircleShape, elevation = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                ActionIcon(
                                    ClientIcons.ChevronLeft,
                                    stringResource(R.string.ft_back),
                                    onBack,
                                    modifier = Modifier.testTag(backTag),
                                )
                            }
                            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                                androidx.compose.animation.AnimatedVisibility(
                                    visible = !splitPane && scrolledPastHero,
                                    enter = fadeIn(FlareMotion.fastTween()),
                                    exit = fadeOut(FlareMotion.fastTween()),
                                ) {
                                    Box(
                                        Modifier
                                            .padding(horizontal = 8.dp)
                                            .flareGlassSurface(shape = CircleShape, elevation = 8.dp)
                                            .padding(horizontal = 16.dp, vertical = 9.dp),
                                    ) {
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            Row(
                                Modifier
                                    .heightIn(min = FlareTokens.TouchTargetMin)
                                    .flareGlassSurface(shape = CircleShape, elevation = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                headerExtraActions()
                            }
                        }
                    }
                }
            }
        }
    }
}

private enum class PlayHistoryTab { SONGS, ARTISTS, COLLECTIONS, QUEUES }

/**
 * Play history secondary page with 4 top tabs: Songs, Artists, Albums & Playlists, and Past Queues.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun PlayHistoryPage(
    state: ClientUiState,
    actions: ClientActions,
    loader: ImageLoader?,
    topInset: Dp,
    bottomInset: Dp,
    onBack: () -> Unit,
    onOpenQueue: () -> Unit = {},
    selectedTabIndex: Int? = null,
    onSelectTabIndex: ((Int) -> Unit)? = null,
) {
    val listeningInteractions = LocalListeningInteractions.current
    var localTab by rememberSaveable { mutableStateOf(PlayHistoryTab.SONGS) }
    val selectedTab = selectedTabIndex
        ?.let { PlayHistoryTab.entries.getOrNull(it.coerceIn(0, PlayHistoryTab.entries.lastIndex)) }
        ?: localTab
    val setSelectedTab: (PlayHistoryTab) -> Unit = { tab ->
        if (onSelectTabIndex != null) onSelectTabIndex(tab.ordinal) else localTab = tab
    }
    val historyItems = state.playHistory
    val historyKeys = remember(historyItems) {
        val seen = HashMap<String, Int>(historyItems.size)
        historyItems.map { item ->
            val count = (seen[item.id] ?: 0) + 1
            seen[item.id] = count
            if (count == 1) item.id else "${item.id}#$count"
        }
    }
    val multiSelect = rememberSongMultiSelectState()
    LaunchedEffect(selectedTab) {
        if (selectedTab != PlayHistoryTab.SONGS && multiSelect.active) {
            multiSelect.exit()
        }
    }
    LaunchedEffect(historyItems) {
        multiSelect.prune(historyItems.map { it.id }.toSet())
    }
    BackHandler(enabled = selectedTab == PlayHistoryTab.SONGS && multiSelect.active && LocalSecondaryPageActive.current) {
        multiSelect.exit()
    }
    BindBatchSongActions(
        ownerKey = "history",
        visible = multiSelect.active && selectedTab == PlayHistoryTab.SONGS,
        selectedSongs = multiSelect.selectedSongs(historyItems),
        state = state,
        actions = actions,
        removeMode = BatchRemoveMode.HISTORY,
        allowMetadataOnlyPlayback = true,
        onExitMultiSelect = multiSelect::exit,
    )

    var pendingClearTab by remember { mutableStateOf<PlayHistoryTab?>(null) }
    fun removeEntry(message: String, remove: () -> Unit) {
        if (listeningInteractions == null) remove() else listeningInteractions.removeHistoryEntry(message, remove)
    }
    val fontScale = LocalDensity.current.fontScale
    val tabItems = listOf(
        Triple(PlayHistoryTab.SONGS, R.string.ft_history_tab_songs, "history_tab_songs"),
        Triple(PlayHistoryTab.ARTISTS, R.string.ft_history_tab_artists, "history_tab_artists"),
        Triple(PlayHistoryTab.COLLECTIONS, R.string.ft_history_tab_collections, "history_tab_collections"),
        Triple(PlayHistoryTab.QUEUES, R.string.ft_history_tab_queues, "history_tab_queues"),
    )

    val leadSong = historyItems.firstOrNull { !it.coverUrl.isNullOrBlank() } ?: historyItems.firstOrNull()

    BoxWithConstraints(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .testTag("history_panel"),
    ) {
        val splitPane = maxWidth >= 840.dp
        val outerMaxWidth = maxWidth
        DetailAmbientBackdrop(coverUrl = leadSong?.coverUrl, loader = loader, topInset = topInset)

        Column(Modifier.fillMaxSize()) {
        // Sticky Top Header
        AnimatedContent(
            targetState = multiSelect.active && selectedTab == PlayHistoryTab.SONGS,
            transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
            label = "history_topbar",
        ) { inMultiSelect ->
            if (inMultiSelect) {
                Box(
                    Modifier.fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(top = topInset),
                ) {
                    MultiSelectTopBar(
                        selectedCount = multiSelect.selectedIds.size,
                        allSelected = multiSelect.allSelected(historyItems.map { it.id }),
                        tagPrefix = "history",
                        onSelectAllToggle = { multiSelect.toggleSelectAll(historyItems.map { it.id }) },
                        onExit = multiSelect::exit,
                    )
                }
            } else {
                Row(
                    Modifier.fillMaxWidth()
                        .padding(top = topInset + 4.dp, start = 8.dp, end = 8.dp, bottom = 6.dp)
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ActionIcon(
                        ClientIcons.ChevronLeft,
                        stringResource(R.string.ft_back),
                        onBack,
                        modifier = Modifier.testTag("history_back"),
                    )
                    if (splitPane) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        Text(
                            stringResource(R.string.ft_play_history),
                            Modifier.weight(1f).padding(horizontal = 6.dp),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (selectedTab == PlayHistoryTab.SONGS && historyItems.isNotEmpty() && !multiSelect.active) {
                        ActionIcon(
                            ClientIcons.MultiSelect,
                            stringResource(R.string.ft_multiselect),
                            { multiSelect.enter() },
                            modifier = Modifier.testTag("history_multiselect"),
                        )
                    }
                    when (selectedTab) {
                        PlayHistoryTab.SONGS -> if (historyItems.isNotEmpty() && listeningInteractions != null) {
                            ActionIcon(
                                ClientIcons.Trash,
                                stringResource(R.string.ft_listening_clear_history),
                                listeningInteractions.clearHistory,
                                modifier = Modifier.testTag("history_clear"),
                            )
                        }
                        PlayHistoryTab.ARTISTS -> if (state.visitedArtists.isNotEmpty()) {
                            ActionIcon(
                                ClientIcons.Trash,
                                stringResource(R.string.ft_history_clear_tab),
                                { pendingClearTab = PlayHistoryTab.ARTISTS },
                                modifier = Modifier.testTag("history_clear_artists"),
                            )
                        }
                        PlayHistoryTab.COLLECTIONS -> if (state.playedCollections.isNotEmpty()) {
                            ActionIcon(
                                ClientIcons.Trash,
                                stringResource(R.string.ft_history_clear_tab),
                                { pendingClearTab = PlayHistoryTab.COLLECTIONS },
                                modifier = Modifier.testTag("history_clear_collections"),
                            )
                        }
                        PlayHistoryTab.QUEUES -> if (state.queueSnapshots.isNotEmpty()) {
                            ActionIcon(
                                ClientIcons.Trash,
                                stringResource(R.string.ft_history_clear_tab),
                                { pendingClearTab = PlayHistoryTab.QUEUES },
                                modifier = Modifier.testTag("history_clear_queues"),
                            )
                        }
                    }
                }
            }
        }

        val playAllHistoryButton: @Composable () -> Unit = {
            FilledIconButton(
                onClick = { actions.playSongs(historyItems, 0) },
                shape = CircleShape,
                colors = FlareTokens.primaryActionIconColors(),
                modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("history_play_all"),
            ) {
                Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(22.dp))
            }
        }

        @Composable
        fun HistoryTabBody(tab: PlayHistoryTab, contentModifier: Modifier, showInlineSongsHeader: Boolean) {
            when (tab) {
                PlayHistoryTab.SONGS -> {
                    LazyColumn(
                        modifier = contentModifier.testTag("history_list"),
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        if (historyItems.isNotEmpty()) {
                            if (showInlineSongsHeader) {
                                item(key = "history-songs-header") {
                                    val countLabel = pluralStringResource(R.plurals.ft_track_count, historyItems.size, historyItems.size)
                                    val actionsRow: @Composable () -> Unit = {
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            playAllHistoryButton()
                                        }
                                    }
                                    if (fontScale >= 1.35f) {
                                        Column(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text(
                                                countLabel,
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            actionsRow()
                                        }
                                    } else {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                                        ) {
                                            Text(
                                                countLabel,
                                                Modifier.weight(1f),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                            actionsRow()
                                        }
                                    }
                                }
                            }
                            itemsIndexed(historyItems, key = { index, _ -> historyKeys[index] }) { _, song ->
                                SongRow(
                                    song = song,
                                    imageLoader = loader,
                                    current = song.id == state.playback.current?.id,
                                    playing = state.playback.playing,
                                    buffering = state.playback.buffering,
                                    selectionActive = multiSelect.active,
                                    selected = song.id in multiSelect.selectedIds,
                                    onLongClick = { multiSelect.enter(song.id) },
                                    modifier = Modifier.fillMaxWidth().animateItem().testTag("history_song_" + song.id),
                                    menuSource = SongMenuSource.History,
                                ) {
                                    if (multiSelect.active) multiSelect.toggle(song.id)
                                    else actions.playHistorySong(song)
                                }
                            }
                        } else {
                            item(key = "history-songs-empty") {
                                HistoryTabEmptyMessage(stringResource(R.string.ft_history_empty_songs))
                            }
                        }
                    }
                }

                PlayHistoryTab.ARTISTS -> {
                    val artistCoverLookup = remember(state.artists, state.songs, historyItems) {
                        buildMap {
                            state.artists.forEach { artist ->
                                val url = artist.coverUrl ?: artist.photo?.url
                                if (!url.isNullOrBlank()) {
                                    artist.id?.let { put("id:$it", url) }
                                    put("name:${artist.name.lowercase()}", url)
                                }
                            }
                            (historyItems.asSequence() + state.songs.asSequence()).forEach { song ->
                                val url = song.coverUrl?.takeIf(String::isNotBlank) ?: return@forEach
                                song.artistId?.let { id -> getOrPut("id:$id") { url } }
                                if (song.artist.isNotBlank()) getOrPut("name:${song.artist.lowercase()}") { url }
                            }
                        }
                    }
                    val removedMessage = stringResource(R.string.ft_history_artist_removed)
                    LazyColumn(
                        modifier = contentModifier.testTag("history_artists_list"),
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        if (state.visitedArtists.isEmpty()) {
                            item(key = "history-artists-empty") {
                                HistoryTabEmptyMessage(stringResource(R.string.ft_history_empty_artists))
                            }
                        } else {
                            items(state.visitedArtists, key = { it.key }) { artist ->
                                val cover = artist.coverUrl
                                    ?: artist.id?.let { artistCoverLookup["id:$it"] }
                                    ?: artistCoverLookup["name:${artist.name.lowercase()}"]
                                val visitedAt = listeningTime(artist.visitedAtMs, appLocale())
                                Row(
                                    Modifier.fillMaxWidth()
                                        .animateItem()
                                        .clickable { actions.openArtist(artist.toArtist()) }
                                        .testTag("history_artist_" + artist.key)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        Modifier.size(48.dp)
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.surfaceVariant),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(ClientIcons.Artist, null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        val artistCoverReq = rememberCoverImageRequest(cover, loader, 48.dp)
                                        if (artistCoverReq != null && loader != null) {
                                            SessionArtwork(
                                                model = artistCoverReq,
                                                contentDescription = null,
                                                imageLoader = loader,
                                                contentScale = ContentScale.Crop,
                                                modifier = Modifier.fillMaxSize(),
                                            )
                                        }
                                    }
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            artist.name,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (visitedAt.isNotBlank()) {
                                            Text(
                                                visitedAt,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    ActionIcon(
                                        ClientIcons.Trash,
                                        stringResource(R.string.ft_history_remove_item),
                                        {
                                            removeEntry(removedMessage) { actions.removeVisitedArtist(artist.key) }
                                        },
                                        modifier = Modifier.testTag("history_remove_artist_" + artist.key),
                                    )
                                }
                            }
                        }
                    }
                }

                PlayHistoryTab.COLLECTIONS -> {
                    val albumLookup = remember(state.albums, state.searchAlbums, state.artistAlbums) {
                        (state.albums.asSequence() + state.searchAlbums.asSequence() + state.artistAlbums.asSequence())
                            .associateBy { it.id }
                    }
                    val playlistLookup = remember(state.playlists) { state.playlists.associateBy { it.id } }
                    val removedMessage = stringResource(R.string.ft_history_collection_removed)
                    LazyColumn(
                        modifier = contentModifier.testTag("history_collections_list"),
                        contentPadding = PaddingValues(bottom = bottomInset),
                    ) {
                        if (state.playedCollections.isEmpty()) {
                            item(key = "history-collections-empty") {
                                HistoryTabEmptyMessage(stringResource(R.string.ft_history_empty_collections))
                            }
                        } else {
                            items(state.playedCollections, key = { it.key }) { collection ->
                                val liveAlbum = if (collection.type == PlayedCollectionType.ALBUM) albumLookup[collection.id] else null
                                val livePlaylist = if (collection.type == PlayedCollectionType.PLAYLIST) playlistLookup[collection.id] else null
                                val cover = collection.coverUrl ?: liveAlbum?.coverUrl ?: livePlaylist?.customCoverUrl
                                val previews = collection.previewCovers.ifEmpty { livePlaylist?.previewCovers.orEmpty() }
                                val isFavorite = collection.type == PlayedCollectionType.PLAYLIST && collection.kind == "favorite"
                                val title = if (isFavorite) stringResource(R.string.ft_liked_songs) else collection.title
                                val typeLabel = stringResource(
                                    if (collection.type == PlayedCollectionType.ALBUM) R.string.ft_album_label else R.string.ft_playlist_label,
                                )
                                val playedAt = listeningTime(collection.playedAtMs, appLocale())
                                val metaParts = buildList {
                                    add(typeLabel)
                                    if (collection.subtitle.isNotBlank()) add(collection.subtitle)
                                    if (collection.trackCount > 0) add(pluralStringResource(R.plurals.ft_track_count, collection.trackCount, collection.trackCount))
                                    if (playedAt.isNotBlank()) add(playedAt)
                                }
                                Row(
                                    Modifier.fillMaxWidth()
                                        .animateItem()
                                        .clickable { actions.openPlayedCollection(collection) }
                                        .testTag("history_collection_" + collection.key)
                                        .padding(horizontal = 16.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    PlaylistCoverArt(
                                        name = title,
                                        customCoverUrl = cover,
                                        previewCovers = previews,
                                        isFavorite = isFavorite,
                                        loader = loader,
                                        fallbackIcon = if (collection.type == PlayedCollectionType.ALBUM) ClientIcons.Disc else ClientIcons.Music,
                                        modifier = Modifier.size(54.dp),
                                        radius = 10.dp,
                                    )
                                    Spacer(Modifier.width(14.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            title,
                                            style = MaterialTheme.typography.titleMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Text(
                                            metaParts.joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    ActionIcon(
                                        ClientIcons.Play,
                                        stringResource(R.string.ft_play),
                                        { actions.playPlayedCollection(collection) },
                                        modifier = Modifier.testTag("history_play_collection_" + collection.key),
                                    )
                                    ActionIcon(
                                        ClientIcons.Trash,
                                        stringResource(R.string.ft_history_remove_item),
                                        {
                                            removeEntry(removedMessage) { actions.removePlayedCollection(collection.key) }
                                        },
                                        modifier = Modifier.testTag("history_remove_collection_" + collection.key),
                                    )
                                }
                            }
                        }
                    }
                }

                PlayHistoryTab.QUEUES -> {
                    val removedMessage = stringResource(R.string.ft_history_queue_removed)
                    LazyColumn(
                        modifier = contentModifier.testTag("history_queues_list"),
                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomInset),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        if (state.playback.queue.isNotEmpty()) {
                            item(key = "history-current-queue") {
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant,
                                    modifier = Modifier.fillMaxWidth().testTag("history_current_queue_card"),
                                ) {
                                    val summaryContent: @Composable (Modifier) -> Unit = { summaryModifier ->
                                        Column(summaryModifier) {
                                            Text(
                                                stringResource(R.string.ft_history_current_queue),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                            )
                                            Spacer(Modifier.height(2.dp))
                                            Text(
                                                state.playback.current?.title
                                                    ?: pluralStringResource(R.plurals.ft_track_count, state.playback.queue.size, state.playback.queue.size),
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                            Text(
                                                pluralStringResource(R.plurals.ft_track_count, state.playback.queue.size, state.playback.queue.size),
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                    }
                                    val openQueueButton: @Composable () -> Unit = {
                                        TextButton(
                                            onClick = onOpenQueue,
                                            modifier = Modifier.heightIn(min = 48.dp).testTag("history_open_current_queue"),
                                        ) {
                                            Text(stringResource(R.string.ft_history_view_current_queue))
                                        }
                                    }
                                    if (fontScale >= 1.35f) {
                                        Column(
                                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            summaryContent(Modifier.fillMaxWidth())
                                            openQueueButton()
                                        }
                                    } else {
                                        Row(
                                            Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            summaryContent(Modifier.weight(1f))
                                            openQueueButton()
                                        }
                                    }
                                }
                            }
                        }
                        if (state.queueSnapshots.isEmpty()) {
                            item(key = "history-queues-empty") {
                                HistoryTabEmptyMessage(stringResource(R.string.ft_history_empty_queues))
                            }
                        } else {
                            items(state.queueSnapshots, key = { it.id }) { snapshot ->
                                val sourceText = queueSnapshotSourceTitle(snapshot)
                                val capturedAt = listeningTime(snapshot.capturedAtMs, appLocale())
                                val activeTrack = snapshot.currentSong
                                Surface(
                                    shape = RoundedCornerShape(16.dp),
                                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                                    modifier = Modifier.fillMaxWidth().animateItem().testTag("history_queue_" + snapshot.id),
                                ) {
                                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                        Row(
                                            Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                        ) {
                                            Column(Modifier.weight(1f)) {
                                                Text(
                                                    sourceText,
                                                    style = MaterialTheme.typography.titleMedium,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                val sub = listOfNotNull(
                                                    pluralStringResource(R.plurals.ft_track_count, snapshot.songs.size, snapshot.songs.size),
                                                    capturedAt.takeIf(String::isNotBlank),
                                                ).joinToString(" · ")
                                                Text(
                                                    sub,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                )
                                            }
                                            ActionIcon(
                                                ClientIcons.Trash,
                                                stringResource(R.string.ft_history_remove_item),
                                                {
                                                    removeEntry(removedMessage) { actions.removeQueueSnapshot(snapshot.id) }
                                                },
                                                modifier = Modifier.testTag("history_remove_queue_" + snapshot.id),
                                            )
                                        }
                                        if (activeTrack != null) {
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                stringResource(R.string.ft_history_snapshot_now_playing, activeTrack.title),
                                                style = MaterialTheme.typography.bodyMedium,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                        val previewLines = snapshot.songs.take(3)
                                        if (previewLines.isNotEmpty()) {
                                            Spacer(Modifier.height(6.dp))
                                            previewLines.forEachIndexed { idx, song ->
                                                val line = if (song.artist.isNotBlank()) "${idx + 1}. ${song.title} · ${song.artist}" else "${idx + 1}. ${song.title}"
                                                Text(
                                                    line,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                            }
                                        }
                                        Spacer(Modifier.height(10.dp))
                                        val queueSavePrefix = stringResource(R.string.ft_queue_save_default_prefix)
                                        val queueSaveLocale = appLocale()
                                        val saveableSnapshotIds = remember(snapshot.songs) {
                                            extractSaveablePlaylistTrackIds(snapshot.songs)
                                        }
                                        val canSaveSnapshot = saveableSnapshotIds.isNotEmpty() &&
                                            !state.libraryMutationBusy &&
                                            listeningInteractions != null
                                        val saveSnapshotButton: @Composable () -> Unit = {
                                            OutlinedButton(
                                                onClick = {
                                                    val defaultName = formatDefaultQueuePlaylistName(
                                                        queueSavePrefix,
                                                        snapshot.capturedAtMs,
                                                        queueSaveLocale,
                                                    )
                                                    listeningInteractions?.saveQueueAsPlaylist(snapshot.songs, defaultName)
                                                },
                                                enabled = canSaveSnapshot,
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("history_save_queue_" + snapshot.id),
                                            ) {
                                                Icon(ClientIcons.PlaylistAdd, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(stringResource(R.string.ft_queue_save_as_playlist))
                                            }
                                        }
                                        val restoreSnapshotButton: @Composable () -> Unit = {
                                            Button(
                                                onClick = { actions.restoreQueueSnapshot(snapshot.id) },
                                                shape = CircleShape,
                                                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                                                modifier = Modifier.heightIn(min = 48.dp).testTag("history_restore_queue_" + snapshot.id),
                                            ) {
                                                Icon(ClientIcons.Play, null, Modifier.size(16.dp))
                                                Spacer(Modifier.width(6.dp))
                                                Text(stringResource(R.string.ft_history_restore_queue))
                                            }
                                        }
                                        if (fontScale >= 1.35f) {
                                            Column(
                                                Modifier.fillMaxWidth(),
                                                horizontalAlignment = Alignment.End,
                                                verticalArrangement = Arrangement.spacedBy(8.dp),
                                            ) {
                                                saveSnapshotButton()
                                                restoreSnapshotButton()
                                            }
                                        } else {
                                            Row(
                                                Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                                                verticalAlignment = Alignment.CenterVertically,
                                            ) {
                                                saveSnapshotButton()
                                                restoreSnapshotButton()
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Box(
            Modifier.weight(1f).fillMaxWidth(),
        ) {
            val historyTabPill: @Composable (PlayHistoryTab, Int, String) -> Unit = { tab, labelRes, tag ->
                val active = selectedTab == tab
                val chipBg by animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f),
                    animationSpec = FlareMotion.fastTween(),
                    label = "history_chip_bg",
                )
                val chipFg by animateColorAsState(
                    targetValue = if (active) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onSurface,
                    animationSpec = FlareMotion.fastTween(),
                    label = "history_chip_fg",
                )
                Box(
                    Modifier.heightIn(min = FlareTokens.TouchTargetMin)
                        .clip(CircleShape)
                        .clickable(role = Role.Button, onClick = { setSelectedTab(tab) })
                        .semantics { selected = active }
                        .testTag(tag),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.heightIn(min = 34.dp)
                            .clip(CircleShape)
                            .background(chipBg)
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            stringResource(labelRes),
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = chipFg,
                            maxLines = 1,
                        )
                    }
                }
            }
            val historyTabsRow: @Composable () -> Unit = {
                if (fontScale >= 1.35f) {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        tabItems.forEach { (tab, labelRes, tag) ->
                            historyTabPill(tab, labelRes, tag)
                        }
                    }
                } else {
                    val tabsRowState = rememberLazyListState()
                    LazyRow(
                        state = tabsRowState,
                        modifier = Modifier.fillMaxWidth().horizontalFadingEdge(
                            fadeLeft = tabsRowState.canScrollBackward,
                            fadeRight = tabsRowState.canScrollForward,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        items(tabItems, key = { it.third }) { (tab, labelRes, tag) ->
                            historyTabPill(tab, labelRes, tag)
                        }
                    }
                }
            }
            if (splitPane) {
                val leftPaneWidth = (outerMaxWidth * 0.38f).coerceIn(320.dp, 420.dp)
                Row(Modifier.fillMaxSize()) {
                    Column(
                        Modifier.width(leftPaneWidth)
                            .fillMaxHeight()
                            .verticalScroll(rememberScrollState())
                            .padding(start = 28.dp, end = 24.dp, top = 12.dp, bottom = bottomInset + 16.dp)
                            .testTag("history_split_left"),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (leadSong != null) {
                            Artwork(
                                song = leadSong,
                                loader = loader,
                                modifier = Modifier.widthIn(max = 248.dp).fillMaxWidth().aspectRatio(1f),
                                radius = 16.dp,
                                placeholderSize = 48.dp,
                                decodeSize = 248.dp,
                            )
                            Spacer(Modifier.height(18.dp))
                        }
                        Text(
                            stringResource(R.string.ft_play_history),
                            style = MaterialTheme.typography.headlineMedium,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                        )
                        if (historyItems.isNotEmpty()) {
                            Text(
                                pluralStringResource(R.plurals.ft_track_count, historyItems.size, historyItems.size),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp),
                            )
                        }
                        if (selectedTab == PlayHistoryTab.SONGS && historyItems.isNotEmpty()) {
                            Spacer(Modifier.height(18.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                FilledIconButton(
                                    onClick = { actions.playSongs(historyItems, 0) },
                                    shape = CircleShape,
                                    colors = FlareTokens.primaryActionIconColors(),
                                    modifier = Modifier.size(64.dp).testTag("history_play_all"),
                                ) {
                                    Icon(ClientIcons.Play, stringResource(R.string.ft_play_all), Modifier.size(30.dp))
                                }
                                FilledTonalIconButton(
                                    onClick = { actions.playSongs(historyItems, 0, shuffle = true) },
                                    enabled = historyItems.size > 1,
                                    shape = CircleShape,
                                    modifier = Modifier.size(FlareTokens.TouchTargetMin).testTag("history_shuffle"),
                                ) {
                                    Icon(ClientIcons.Shuffle, stringResource(R.string.ft_quick_shuffle), Modifier.size(24.dp))
                                }
                            }
                        }
                        state.historyNotice?.let { notice ->
                            Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                                Notice(notice)
                            }
                        }
                    }
                    Column(
                        Modifier.weight(1f).fillMaxHeight(),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.widthIn(max = 720.dp).fillMaxWidth()) {
                            historyTabsRow()
                        }
                        Box(
                            Modifier.weight(1f).fillMaxWidth(),
                            contentAlignment = Alignment.TopCenter,
                        ) {
                            AnimatedContent(
                                targetState = selectedTab,
                                transitionSpec = { fadeIn(tween(150)) togetherWith fadeOut(tween(110)) },
                                label = "history_split_detail",
                            ) { activeTab ->
                                HistoryTabBody(
                                    tab = activeTab,
                                    contentModifier = Modifier.widthIn(max = 720.dp).fillMaxSize(),
                                    showInlineSongsHeader = false,
                                )
                            }
                        }
                    }
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    historyTabsRow()
                    state.historyNotice?.let { notice ->
                        Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                            Notice(notice)
                        }
                    }
                    val compactContentModifier = if (outerMaxWidth >= 600.dp) {
                        Modifier.widthIn(max = 680.dp).fillMaxSize()
                    } else {
                        Modifier.fillMaxSize()
                    }
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                        AnimatedContent(
                            targetState = selectedTab,
                            transitionSpec = { fadeIn(FlareMotion.fastTween()) togetherWith fadeOut(FlareMotion.fastTween()) },
                            label = "history_compact_tab",
                        ) { activeTab ->
                            HistoryTabBody(
                                tab = activeTab,
                                contentModifier = compactContentModifier,
                                showInlineSongsHeader = true,
                            )
                        }
                    }
                }
            }
        }
        }
    }

    pendingClearTab?.let { clearTab ->
        val (titleRes, messageRes) = when (clearTab) {
            PlayHistoryTab.ARTISTS -> R.string.ft_history_clear_artists_title to R.string.ft_history_clear_artists_message
            PlayHistoryTab.COLLECTIONS -> R.string.ft_history_clear_collections_title to R.string.ft_history_clear_collections_message
            PlayHistoryTab.QUEUES -> R.string.ft_history_clear_queues_title to R.string.ft_history_clear_queues_message
            PlayHistoryTab.SONGS -> R.string.ft_listening_clear_history to
                if (state.accountHistorySynced) R.string.ft_listening_clear_account_history_message
                else R.string.ft_listening_clear_history_message
        }
        val clearDismiss = remember { FlareSheetDismissHandle() }
        FlareAlertDialog(
            onDismissRequest = { pendingClearTab = null },
            dismissHandle = clearDismiss,
            modifier = Modifier.testTag("history_clear_dialog"),
            title = { Text(stringResource(titleRes)) },
            text = { Text(stringResource(messageRes)) },
            dismissButton = {
                TextButton(
                    onClick = { clearDismiss.dismiss { pendingClearTab = null } },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("history_clear_cancel"),
                ) {
                    Text(stringResource(R.string.ft_cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        when (clearTab) {
                            PlayHistoryTab.ARTISTS -> actions.clearVisitedArtists()
                            PlayHistoryTab.COLLECTIONS -> actions.clearPlayedCollections()
                            PlayHistoryTab.QUEUES -> actions.clearQueueSnapshots()
                            PlayHistoryTab.SONGS -> actions.clearHistory()
                        }
                        clearDismiss.dismiss { pendingClearTab = null }
                    },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    modifier = Modifier.heightIn(min = 48.dp).testTag("history_clear_confirm"),
                ) {
                    Text(stringResource(R.string.ft_history_clear_tab))
                }
            },
        )
    }
}

@Composable
private fun HistoryTabEmptyMessage(message: String) {
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 56.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun queueSnapshotSourceTitle(snapshot: QueueSnapshot): String {
    if (snapshot.sourceType == "favorites") return stringResource(R.string.ft_liked_songs)
    val kind = when (snapshot.sourceType) {
        "album" -> stringResource(R.string.ft_album_label)
        "playlist" -> stringResource(R.string.ft_playlist_label)
        "artist" -> stringResource(R.string.ft_artist_label)
        "continue" -> stringResource(R.string.ft_continue_listening)
        "discovery" -> stringResource(R.string.ft_listening_random)
        "history" -> stringResource(R.string.ft_play_history)
        "search" -> stringResource(R.string.ft_search_page)
        "stats" -> stringResource(R.string.ft_listening_statistics)
        "library" -> stringResource(R.string.ft_from_your_library)
        else -> ""
    }
    return when {
        snapshot.sourceLabel.isNotBlank() && kind.isNotBlank() ->
            stringResource(R.string.ft_history_snapshot_source_named, kind, snapshot.sourceLabel)
        snapshot.sourceLabel.isNotBlank() -> snapshot.sourceLabel
        kind.isNotBlank() -> kind
        else -> stringResource(R.string.ft_history_snapshot_source_fallback)
    }
}

/**
 * Returns normalized `[leftStrength, rightStrength]` in `0f..1f` for single-line marquee edge
 * fading. Left fade ramps in only while the primary pass is scrolling past the left boundary so
 * characters resting at `x = 0` stay crisp.
 */
internal fun computeMarqueeEdgeFadeStrengths(
    scrollOffsetPx: Float,
    textWidthPx: Float,
    leftFadePx: Float,
    rightFadePx: Float,
): Pair<Float, Float> {
    val leftStrength = if (leftFadePx > 0f && scrollOffsetPx > 0.5f && scrollOffsetPx < textWidthPx) {
        kotlin.math.min(scrollOffsetPx / leftFadePx, (textWidthPx - scrollOffsetPx) / leftFadePx).coerceIn(0f, 1f)
    } else {
        0f
    }
    val rightStrength = if (rightFadePx > 0f) 1f else 0f
    return leftStrength to rightStrength
}

/**
 * Single-line marquee text that activates an offscreen horizontal alpha feather strictly when
 * [text] exceeds the viewport width and scrolling is enabled, keeping fitting text at zero extra cost.
 */
@Composable
internal fun MarqueeFadedText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
    fontWeight: FontWeight? = null,
    iterations: Int = Int.MAX_VALUE,
    initialDelayMillis: Int = 1200,
    overflow: TextOverflow = TextOverflow.Clip,
    leftFade: Dp = 8.dp,
    rightFade: Dp = 16.dp,
) {
    if (iterations <= 0) {
        Box(modifier = modifier.fillMaxWidth()) {
            Text(
                text = text,
                style = style,
                color = color,
                fontWeight = fontWeight,
                maxLines = 1,
                softWrap = false,
                overflow = overflow,
            )
        }
        return
    }

    val density = LocalDensity.current
    var viewportWidthPx by remember { mutableIntStateOf(0) }
    var textWidthPx by remember { mutableIntStateOf(0) }
    val activeMarquee = viewportWidthPx > 0 && textWidthPx > viewportWidthPx
    val gapPx = kotlin.math.max(viewportWidthPx / 3f, with(density) { 24.dp.toPx() })
    val cycleDistancePx = if (activeMarquee) textWidthPx.toFloat() + gapPx else 0f
    val velocityPxPerSec = with(density) { 30.dp.toPx() }.coerceAtLeast(1f)
    val scrollDurationMs = if (activeMarquee) {
        ((cycleDistancePx / velocityPxPerSec) * 1000f).toInt().coerceAtLeast(1)
    } else {
        0
    }
    val scrollOffset = remember { Animatable(0f) }

    LaunchedEffect(activeMarquee, text, cycleDistancePx, scrollDurationMs, iterations, initialDelayMillis) {
        scrollOffset.snapTo(0f)
        if (!activeMarquee || cycleDistancePx <= 0f) return@LaunchedEffect
        var remaining = iterations
        while (remaining > 0) {
            delay(initialDelayMillis.toLong())
            scrollOffset.snapTo(0f)
            scrollOffset.animateTo(
                targetValue = cycleDistancePx,
                animationSpec = tween(durationMillis = scrollDurationMs, easing = LinearEasing),
            )
            scrollOffset.snapTo(0f)
            if (iterations != Int.MAX_VALUE) remaining--
        }
    }

    val fadeBrushCache = remember { MarqueeFadeBrushCache() }

    Layout(
        modifier = modifier
            .fillMaxWidth()
            .clipToBounds()
            .then(
                if (activeMarquee) {
                    Modifier
                        .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                        .drawWithContent {
                            drawContent()
                            if (size.width <= 1f || size.height <= 1f) return@drawWithContent
                            val maxLeftPx = leftFade.toPx().coerceAtMost(size.width * 0.14f)
                            val maxRightPx = rightFade.toPx().coerceAtMost(size.width * 0.20f)
                            val (leftStrength, rightStrength) = computeMarqueeEdgeFadeStrengths(
                                scrollOffsetPx = scrollOffset.value,
                                textWidthPx = textWidthPx.toFloat(),
                                leftFadePx = maxLeftPx,
                                rightFadePx = maxRightPx,
                            )
                            val leftFrac = (maxLeftPx / size.width).coerceIn(0.005f, 0.25f)
                            val rightFrac = (maxRightPx / size.width).coerceIn(0.005f, 0.30f)
                            val safeRightStart = (1f - rightFrac).coerceAtLeast(leftFrac + 0.01f)
                            val brush = fadeBrushCache.resolve(
                                width = size.width,
                                leftFrac = leftFrac,
                                rightStart = safeRightStart,
                                leftStrength = leftStrength,
                                rightStrength = rightStrength,
                            )
                            drawRect(
                                brush = brush,
                                blendMode = BlendMode.DstIn,
                            )
                        }
                } else {
                    Modifier
                },
            ),
        content = {
            Box(
                Modifier.drawWithContent {
                    val offset = scrollOffset.value
                    if (!activeMarquee || offset <= 0f) {
                        drawContent()
                    } else {
                        translate(left = -offset) { this@drawWithContent.drawContent() }
                        val secondLeft = cycleDistancePx - offset
                        if (secondLeft < viewportWidthPx.toFloat()) {
                            translate(left = secondLeft) { this@drawWithContent.drawContent() }
                        }
                    }
                },
            ) {
                Text(
                    text = text,
                    style = style,
                    color = color,
                    fontWeight = fontWeight,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip,
                )
            }
        },
    ) { measurables, constraints ->
        val placeable = measurables[0].measure(
            constraints.copy(minWidth = 0, maxWidth = Constraints.Infinity),
        )
        val containerW = if (constraints.hasBoundedWidth) {
            constraints.maxWidth.coerceAtLeast(1)
        } else {
            placeable.width.coerceAtLeast(1)
        }
        if (viewportWidthPx != containerW) viewportWidthPx = containerW
        if (textWidthPx != placeable.width) textWidthPx = placeable.width
        layout(containerW, placeable.height) {
            placeable.placeRelative(0, 0)
        }
    }
}

private class MarqueeFadeBrushCache {
    private var lastWidth = Float.NaN
    private var lastLeftFrac = Float.NaN
    private var lastRightStart = Float.NaN
    private var lastLeftStrength = Float.NaN
    private var lastRightStrength = Float.NaN
    private var cached: Brush? = null

    fun resolve(
        width: Float,
        leftFrac: Float,
        rightStart: Float,
        leftStrength: Float,
        rightStrength: Float,
    ): Brush {
        val current = cached
        if (
            current != null &&
            width == lastWidth &&
            leftFrac == lastLeftFrac &&
            rightStart == lastRightStart &&
            kotlin.math.abs(leftStrength - lastLeftStrength) < 0.004f &&
            kotlin.math.abs(rightStrength - lastRightStrength) < 0.004f
        ) {
            return current
        }
        lastWidth = width
        lastLeftFrac = leftFrac
        lastRightStart = rightStart
        lastLeftStrength = leftStrength
        lastRightStrength = rightStrength
        return Brush.horizontalGradient(
            0f to Color.Black.copy(alpha = 1f - leftStrength),
            leftFrac to Color.Black,
            rightStart to Color.Black,
            1f to Color.Black.copy(alpha = 1f - rightStrength),
        ).also { cached = it }
    }
}

internal fun Song.availabilityStatusRes(defaultRes: Int = R.string.ft_listening_unplayable): Int =
    when (availability.status) {
        AvailabilityStatus.SOURCE_DISABLED -> R.string.ft_availability_source_disabled
        AvailabilityStatus.AUTH_EXPIRED -> R.string.ft_availability_auth_expired
        AvailabilityStatus.TEMPORARILY_UNAVAILABLE -> R.string.ft_availability_temporarily_unavailable
        AvailabilityStatus.DELETED -> R.string.ft_availability_deleted
        AvailabilityStatus.AVAILABLE -> defaultRes
    }

/** 不可播原因只进无障碍语义（TalkBack 的 stateDescription），列表行仅置灰、不改副标题。 */
@Composable
internal fun Song.unavailableReason(defaultRes: Int = R.string.ft_listening_unplayable): String =
    stringResource(availabilityStatusRes(defaultRes))
