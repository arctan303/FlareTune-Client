package com.arcinks.flaretune.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.LocalPinnableContainer
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.PinnableContainer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.GlobalPositionAwareModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.ObserverModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidatePlacement
import androidx.compose.ui.node.observeReads
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs

/** One owner for the entire handle gesture, independent of the moving LazyColumn item. */
@Stable
internal class ListReorderState(
    val listState: LazyListState,
    private val scope: CoroutineScope,
    private val keys: () -> List<String>,
    private val move: (Int, Int) -> Unit,
    private val started: (String) -> Unit,
    private val finished: (String, List<String>, Boolean) -> Unit,
    private val ownershipChanged: (Boolean) -> Unit,
) {
    var activeKey by mutableStateOf<String?>(null)
        private set
    var settlingKey by mutableStateOf<String?>(null)
        private set
    private val settleOffset = Animatable(0f)
    private var settleJob: Job? = null
    private var settleSequence = 0
    val owned: Boolean get() = activeKey != null
    private var pointerWindowY by mutableFloatStateOf(0f)
    private var fingerOffsetFromCenter = 0f
    private var itemHeight = 0f
    private var originPointerWindowY = 0f
    private var originalKeys = emptyList<String>()
    private val handles = mutableMapOf<String, Rect>()
    private val itemTops = mutableStateMapOf<String, Float>()
    var coordinates: LayoutCoordinates? = null
    var viewportHeight by mutableFloatStateOf(0f)
        private set
    private var listTop by mutableFloatStateOf(0f)

    fun positionList(value: LayoutCoordinates) {
        coordinates = value
        listTop = value.positionInWindow().y
        viewportHeight = value.size.height.toFloat()
    }

    fun positionHandle(key: String, bounds: Rect) { handles[key] = bounds }
    fun removeHandle(key: String) { handles.remove(key); itemTops.remove(key) }
    fun hitHandle(point: Offset): String? = handles.entries.firstOrNull {
        point in it.value && it.key in keys()
    }?.key

    fun positionItem(key: String, value: LayoutCoordinates) {
        if (!owned) return
        itemTops[key] = value.positionInWindow().y - listTop
    }

    fun begin(key: String, windowY: Float): Boolean {
        val item = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key } ?: return false
        settleSequence++
        settleJob?.cancel()
        settlingKey = null
        originalKeys = keys().toList()
        pointerWindowY = windowY
        originPointerWindowY = windowY
        itemHeight = item.size.toFloat()
        fingerOffsetFromCenter = windowY - listTop - (item.offset + item.size / 2f)
        started(key)
        activeKey = key
        ownershipChanged(true)
        return true
    }

    private val pointerCenter: Float get() = pointerWindowY - listTop - fingerOffsetFromCenter
    private val drawnCenter: Float get() = clampReorderCenter(pointerCenter, itemHeight, viewportHeight)

    fun translation(key: String): Float {
        if (key == activeKey) {
            val top = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }?.offset?.toFloat()
                ?: itemTops[key] ?: return 0f
            return drawnCenter - top - itemHeight / 2f
        }
        if (key == settlingKey) {
            return settleOffset.value
        }
        return 0f
    }

    fun isElevated(key: String): Boolean = key == activeKey || key == settlingKey

    fun update(windowY: Float) {
        if (!owned) return
        pointerWindowY = windowY
        reorder()
    }

    fun reorder() {
        val key = activeKey ?: return
        val currentKeys = keys()
        val indexByKey = HashMap<Any, Int>(currentKeys.size)
        for (i in currentKeys.indices) {
            indexByKey[currentKeys[i]] = i
        }
        val from = indexByKey[key] ?: return
        val visible = listState.layoutInfo.visibleItemsInfo
        // A taller dragged row must still be able to cross a shorter neighbor at either edge.
        val center = pointerCenter.coerceIn(0f, viewportHeight)
        val slot = visible.firstOrNull { it.key == key }
        val slotCenter = slot?.let { it.offset + it.size / 2f } ?: center
        var target: Int? = null
        if (center >= slotCenter) {
            for (info in visible) {
                val index = indexByKey[info.key] ?: continue
                if (index > from && center >= info.offset + info.size / 2f) {
                    if (target == null || index > target) target = index
                }
            }
        } else {
            for (info in visible) {
                val index = indexByKey[info.key] ?: continue
                if (index in 0 until from && center <= info.offset + info.size / 2f) {
                    if (target == null || index < target) target = index
                }
            }
        }
        if (target != null && target != from) {
            // Reordering the first visible key must not scroll the viewport with that row.
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
            move(from, target)
        }
    }

    fun scrollDelta(edgePx: Float, maxStepPx: Float, minTravelPx: Float): Float = reorderScrollDelta(
        pointerY = pointerWindowY - listTop,
        originY = originPointerWindowY - listTop,
        height = viewportHeight,
        edge = edgePx,
        maxStep = maxStepPx,
        minTravel = minTravelPx,
        canScrollBack = listState.canScrollBackward,
        canScrollForward = listState.canScrollForward,
    )

    fun finish(commit: Boolean) {
        val key = activeKey ?: return
        val releaseTranslation = if (commit) translation(key) else 0f
        activeKey = null
        if (!commit) {
            // Restoring the draft must keep the viewport at the same list position.
            listState.requestScrollToItem(listState.firstVisibleItemIndex, listState.firstVisibleItemScrollOffset)
        }
        try {
            finished(key, originalKeys, commit)
        } finally {
            ownershipChanged(false)
        }
        if (commit && abs(releaseTranslation) > 0.5f) {
            val token = ++settleSequence
            settleJob?.cancel()
            settlingKey = key
            settleJob = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                try {
                    settleOffset.snapTo(releaseTranslation)
                    settleOffset.animateTo(0f, FlareMotion.SnappyFloatSpring)
                } finally {
                    if (settleSequence == token && settlingKey == key) {
                        settlingKey = null
                    }
                }
            }
        }
    }
}

internal fun clampReorderCenter(center: Float, itemHeight: Float, viewportHeight: Float): Float {
    val half = (itemHeight / 2f).coerceAtMost(viewportHeight / 2f).coerceAtLeast(0f)
    return center.coerceIn(half, (viewportHeight - half).coerceAtLeast(half))
}

internal fun reorderScrollDelta(
    pointerY: Float, originY: Float, height: Float, edge: Float, maxStep: Float,
    minTravel: Float, canScrollBack: Boolean, canScrollForward: Boolean,
): Float {
    if (edge <= 0f || height <= edge * 2f) return 0f
    return when {
        pointerY < edge && pointerY < originY - minTravel && canScrollBack -> {
            val ratio = ((edge - pointerY) / edge).coerceIn(0f, 1f)
            -maxStep * ratio * ratio
        }
        pointerY > height - edge && pointerY > originY + minTravel && canScrollForward -> {
            val ratio = ((pointerY - (height - edge)) / edge).coerceIn(0f, 1f)
            maxStep * ratio * ratio
        }
        else -> 0f
    }
}

@Composable
internal fun rememberListReorderState(
    listState: LazyListState,
    keys: () -> List<String>,
    onMove: (Int, Int) -> Unit,
    onStart: (String) -> Unit = {},
    onFinish: (String, List<String>, Boolean) -> Unit,
    onOwnershipChanged: (Boolean) -> Unit = {},
): ListReorderState {
    val latestKeys by rememberUpdatedState(keys)
    val latestMove by rememberUpdatedState(onMove)
    val latestStart by rememberUpdatedState(onStart)
    val latestFinish by rememberUpdatedState(onFinish)
    val latestOwnership by rememberUpdatedState(onOwnershipChanged)
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val state = remember(listState, scope) {
        ListReorderState(listState, scope, { latestKeys() }, { from, to ->
            latestMove(from, to)
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }, { key ->
            latestStart(key)
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
        }, { key, original, commit -> latestFinish(key, original, commit) }, { latestOwnership(it) })
    }
    val edge = with(density) { 48.dp.toPx() }
    val speedPerSecond = with(density) { 300.dp.toPx() }
    val minTravel = with(density) { 12.dp.toPx() }
    val edgeScrolling by remember(state, edge, minTravel) {
        derivedStateOf { state.owned && state.scrollDelta(edge, 1f, minTravel) != 0f }
    }
    LaunchedEffect(state.activeKey, edgeScrolling, speedPerSecond) {
        if (!edgeScrolling) return@LaunchedEffect
        var previousFrame = withFrameNanos { it }
        while (isActive && state.owned) {
            val frame = withFrameNanos { it }
            val elapsed = (frame - previousFrame).coerceIn(0L, 48_000_000L) / 1_000_000_000f
            previousFrame = frame
            val delta = state.scrollDelta(edge, speedPerSecond * elapsed, minTravel)
            if (delta == 0f) break
            listState.scrollBy(delta)
            state.reorder()
        }
    }
    return state
}

/** Claims a down on the handle in Initial pass, before swipe deletion or sheet dragging. */
internal fun Modifier.reorderListInput(state: ListReorderState, enabled: Boolean = true): Modifier =
    onGloballyPositioned(state::positionList).pointerInput(state, enabled) {
        if (!enabled) return@pointerInput
        val verticalSlopPx = minOf(5.dp.toPx(), viewConfiguration.touchSlop * 0.5f)
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val coords = state.coordinates?.takeIf { it.isAttached } ?: return@awaitEachGesture
            val startPoint = coords.localToWindow(down.position)
            val key = state.hitHandle(startPoint) ?: return@awaitEachGesture
            down.consume()
            var startedDrag = false
            var released = false
            try {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                    if (!change.pressed) {
                        released = !change.isConsumed
                        change.consume()
                        break
                    }
                    event.changes.forEach { it.consume() }
                    val currentCoords = state.coordinates?.takeIf { it.isAttached } ?: break
                    val windowY = currentCoords.localToWindow(change.position).y
                    if (!startedDrag) {
                        if (abs(windowY - startPoint.y) < verticalSlopPx) continue
                        if (!state.begin(key, startPoint.y)) break
                        startedDrag = true
                    }
                    state.update(windowY)
                }
            } finally {
                if (startedDrag) {
                    state.finish(commit = released)
                }
            }
        }
    }

internal fun Modifier.reorderHandle(state: ListReorderState, key: String, enabled: Boolean = true): Modifier =
    this then ReorderHandleElement(state, key, enabled)

private data class ReorderHandleElement(
    val state: ListReorderState,
    val key: String,
    val enabled: Boolean,
) : ModifierNodeElement<ReorderHandleNode>() {
    override fun create() = ReorderHandleNode(state, key, enabled)
    override fun update(node: ReorderHandleNode) {
        if (node.state !== state || node.key != key) {
            node.state.removeHandle(node.key)
        }
        node.state = state
        node.key = key
        node.enabled = enabled
        node.refreshRegistration()
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "reorderHandle"
        properties["key"] = key
        properties["enabled"] = enabled
    }
}

private class ReorderHandleNode(
    var state: ListReorderState,
    var key: String,
    var enabled: Boolean,
) : Modifier.Node(), GlobalPositionAwareModifierNode {
    private var lastCoordinates: LayoutCoordinates? = null

    fun refreshRegistration() {
        val coords = lastCoordinates
        if (enabled && coords != null && coords.isAttached) {
            state.positionHandle(key, coords.boundsInWindow())
        } else {
            state.removeHandle(key)
        }
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        lastCoordinates = coordinates
        refreshRegistration()
    }

    override fun onDetach() {
        lastCoordinates = null
        state.removeHandle(key)
    }
}

/** Pin the dragged item while edge scrolling; its gesture stays on the list container. */
internal fun Modifier.reorderItem(state: ListReorderState, key: String): Modifier =
    this then ReorderItemElement(state, key)

private data class ReorderItemElement(
    val state: ListReorderState,
    val key: String,
) : ModifierNodeElement<ReorderItemNode>() {
    override fun create() = ReorderItemNode(state, key)
    override fun update(node: ReorderItemNode) {
        val changed = node.state !== state || node.key != key
        node.state = state
        node.key = key
        if (changed) {
            node.refreshPin()
            node.invalidatePlacement()
        }
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "reorderItem"
        properties["key"] = key
    }
}

private class ReorderItemNode(
    var state: ListReorderState,
    var key: String,
) : Modifier.Node(),
    CompositionLocalConsumerModifierNode,
    GlobalPositionAwareModifierNode,
    LayoutModifierNode,
    ObserverModifierNode {

    private var pinnedContainer: PinnableContainer? = null
    private var pinnedHandle: PinnableContainer.PinnedHandle? = null

    override fun onAttach() {
        refreshPin()
    }

    override fun onObservedReadsChanged() {
        refreshPin()
    }

    fun refreshPin() {
        if (!isAttached) return
        var shouldPin = false
        var container: PinnableContainer? = null
        observeReads {
            shouldPin = state.activeKey == key
            container = currentValueOf(LocalPinnableContainer)
        }
        if (!shouldPin || container !== pinnedContainer) {
            pinnedHandle?.release()
            pinnedHandle = null
            pinnedContainer = null
        }
        if (shouldPin && pinnedHandle == null && container != null) {
            pinnedHandle = container?.pin()
            pinnedContainer = container
        }
    }

    override fun onDetach() {
        pinnedHandle?.release()
        pinnedHandle = null
        pinnedContainer = null
    }

    override fun onGloballyPositioned(coordinates: LayoutCoordinates) {
        state.positionItem(key, coordinates)
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints,
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            val z = if (state.isElevated(key)) 10f else 0f
            placeable.placeRelativeWithLayer(0, 0, zIndex = z) {
                translationY = state.translation(key)
            }
        }
    }
}
