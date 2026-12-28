package com.arcinks.flaretune.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.arcinks.flaretune.R
import com.arcinks.flaretune.ui.theme.flareGlassSurface
import com.arcinks.flaretune.ui.theme.isFlareDarkTheme
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal val GlassMenuOuterShape = RoundedCornerShape(20.dp)
internal val GlassMenuItemShape = RoundedCornerShape(13.dp)

internal data class GlassMenuPlacement(
    val offset: IntOffset,
    val openUpward: Boolean,
    val alignEnd: Boolean,
)

internal fun computeGlassMenuPlacement(
    anchorInHost: Rect,
    menuSize: IntSize,
    hostSize: IntSize,
    gapPx: Int,
    edgePadPx: Int,
    topPadPx: Int,
    bottomPadPx: Int,
): GlassMenuPlacement {
    val spaceBelow = (hostSize.height - bottomPadPx) - (anchorInHost.bottom + gapPx)
    val spaceAbove = (anchorInHost.top - gapPx) - topPadPx
    val openUpward = spaceBelow < menuSize.height && spaceAbove > spaceBelow
    val rawY = if (openUpward) {
        anchorInHost.top - gapPx - menuSize.height
    } else {
        anchorInHost.bottom + gapPx
    }
    val maxY = (hostSize.height - bottomPadPx - menuSize.height).coerceAtLeast(topPadPx)
    val clampedY = rawY.roundToInt().coerceIn(topPadPx, maxY)

    val alignEnd = anchorInHost.center.x > hostSize.width * 0.5f
    val rawX = if (alignEnd) {
        anchorInHost.right - menuSize.width
    } else {
        anchorInHost.left
    }
    val maxX = (hostSize.width - edgePadPx - menuSize.width).coerceAtLeast(edgePadPx)
    val clampedX = rawX.roundToInt().coerceIn(edgePadPx, maxX)

    return GlassMenuPlacement(
        offset = IntOffset(clampedX, clampedY),
        openUpward = openUpward,
        alignEnd = alignEnd,
    )
}

internal class GlassMenuEntry(
    val id: Any,
    val anchorBoundsInWindow: Rect,
    val onDismiss: () -> Unit,
    val content: @Composable ColumnScope.() -> Unit,
)

@Stable
internal class FlareGlassMenuHostState {
    var active by mutableStateOf<GlassMenuEntry?>(null)
        private set

    fun showOrUpdate(
        id: Any,
        anchorBoundsInWindow: Rect,
        onDismiss: () -> Unit,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        active = GlassMenuEntry(id, anchorBoundsInWindow, onDismiss, content)
    }

    fun dismiss(id: Any) {
        if (active?.id == id) {
            active = null
        }
    }

    fun dismissAll() {
        active = null
    }
}

internal val LocalFlareGlassMenuHost = compositionLocalOf<FlareGlassMenuHostState?> { null }

@Composable
internal fun FlareGlassMenuHostOverlay(
    hostState: FlareGlassMenuHostState,
    topInset: Dp,
    bottomInset: Dp,
    modifier: Modifier = Modifier,
) {
    val active = hostState.active
    var retained by remember { mutableStateOf<GlassMenuEntry?>(null) }
    var hostOriginInWindow by remember { mutableStateOf(Offset.Zero) }
    var hostSize by remember { mutableStateOf(IntSize.Zero) }
    var menuSize by remember { mutableStateOf(IntSize.Zero) }
    var unscaledRootOffset by remember { mutableStateOf(Offset.Zero) }

    val scaleAnim = remember { Animatable(0.88f) }
    val alphaAnim = remember { Animatable(0f) }

    if (active != null) {
        retained = active
    }

    LaunchedEffect(active != null) {
        if (active != null) {
            launch {
                alphaAnim.animateTo(1f, tween(durationMillis = 130))
            }
            scaleAnim.animateTo(
                targetValue = 1f,
                animationSpec = spring(dampingRatio = 0.78f, stiffness = 520f),
            )
        } else if (retained != null) {
            val fade = launch {
                alphaAnim.animateTo(0f, tween(durationMillis = 100))
            }
            scaleAnim.animateTo(0.93f, tween(durationMillis = 100))
            fade.join()
            retained = null
            menuSize = IntSize.Zero
        }
    }

    val entry = active ?: retained
    BackHandler(enabled = active != null) {
        active?.onDismiss?.invoke()
    }

    val density = LocalDensity.current
    val gapPx = with(density) { 8.dp.roundToPx() }
    val edgePadPx = with(density) { 12.dp.roundToPx() }
    val topPadPx = with(density) { (topInset + 8.dp).roundToPx() }
    val bottomPadPx = with(density) { (bottomInset + 12.dp).roundToPx() }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                if (coords.isAttached) {
                    hostOriginInWindow = coords.positionInWindow()
                    hostSize = coords.size
                }
            },
    ) {
        if (entry != null) {
            if (active != null) {
                val dismissLabel = stringResource(R.string.ft_close)
                Box(
                    Modifier
                        .fillMaxSize()
                        .semantics { contentDescription = dismissLabel }
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClickLabel = dismissLabel,
                            onClick = { active.onDismiss() },
                        ),
                )
            }
            val anchorInHost = Rect(
                left = entry.anchorBoundsInWindow.left - hostOriginInWindow.x,
                top = entry.anchorBoundsInWindow.top - hostOriginInWindow.y,
                right = entry.anchorBoundsInWindow.right - hostOriginInWindow.x,
                bottom = entry.anchorBoundsInWindow.bottom - hostOriginInWindow.y,
            )
            val placement = if (hostSize.width > 0 && hostSize.height > 0 && menuSize.width > 0 && menuSize.height > 0) {
                computeGlassMenuPlacement(
                    anchorInHost = anchorInHost,
                    menuSize = menuSize,
                    hostSize = hostSize,
                    gapPx = gapPx,
                    edgePadPx = edgePadPx,
                    topPadPx = topPadPx,
                    bottomPadPx = bottomPadPx,
                )
            } else {
                GlassMenuPlacement(
                    offset = IntOffset(
                        x = anchorInHost.left.roundToInt().coerceAtLeast(edgePadPx),
                        y = (anchorInHost.bottom + gapPx).roundToInt().coerceAtLeast(topPadPx),
                    ),
                    openUpward = false,
                    alignEnd = hostSize.width > 0 && anchorInHost.center.x > hostSize.width * 0.5f,
                )
            }
            val maxMenuHeightDp = with(density) {
                ((hostSize.height - topPadPx - bottomPadPx).coerceAtLeast(160)).toDp()
            }
            val readyToShow = menuSize.width > 0 && menuSize.height > 0
            Box(
                Modifier
                    .offset { placement.offset }
                    .onSizeChanged { menuSize = it }
                    .onGloballyPositioned { coords ->
                        if (coords.isAttached) {
                            unscaledRootOffset = coords.positionInRoot()
                        }
                    }
                    .graphicsLayer {
                        val s = scaleAnim.value
                        scaleX = s
                        scaleY = s
                        alpha = if (readyToShow) alphaAnim.value else 0f
                        transformOrigin = TransformOrigin(
                            pivotFractionX = if (placement.alignEnd) 1f else 0f,
                            pivotFractionY = if (placement.openUpward) 1f else 0f,
                        )
                    }
                    .flareGlassSurface(
                        shape = GlassMenuOuterShape,
                        elevation = 16.dp,
                        rootOffsetProvider = { unscaledRootOffset },
                        sampleFullBackdrop = true,
                    ),
            ) {
                Box(
                    Modifier
                        .heightIn(max = maxMenuHeightDp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Column(
                        Modifier
                            .widthIn(min = 148.dp, max = 260.dp)
                            .width(IntrinsicSize.Max)
                            .padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        entry.content(this)
                    }
                }
            }
        }
    }
}

@Composable
internal fun FlareGlassDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    anchorBoundsInWindow: Rect,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val hostState = LocalFlareGlassMenuHost.current
    if (hostState != null && anchorBoundsInWindow != Rect.Zero) {
        val entryId = remember { Any() }
        SideEffect {
            if (expanded) {
                hostState.showOrUpdate(entryId, anchorBoundsInWindow, onDismissRequest, content)
            } else {
                hostState.dismiss(entryId)
            }
        }
        DisposableEffect(hostState, entryId) {
            onDispose {
                hostState.dismiss(entryId)
            }
        }
    } else {
        val dark = isFlareDarkTheme()
        val containerColor = if (dark) Color(0xEB222226) else Color(0xF2F7F7FA)
        val borderColor = if (dark) Color.White.copy(alpha = 0.18f) else Color.Black.copy(alpha = 0.08f)
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = onDismissRequest,
            modifier = modifier,
            shape = GlassMenuOuterShape,
            containerColor = containerColor,
            tonalElevation = 0.dp,
            shadowElevation = 14.dp,
            border = BorderStroke(0.8.dp, borderColor),
        ) {
            Column(
                Modifier
                    .widthIn(min = 148.dp, max = 260.dp)
                    .width(IntrinsicSize.Max)
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                content = content,
            )
        }
    }
}

@Composable
internal fun FlareGlassMenuItem(
    text: @Composable () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
) {
    val dark = isFlareDarkTheme()
    val selectedBg = MaterialTheme.colorScheme.onSurface.copy(alpha = if (dark) 0.09f else 0.06f)
    val contentAlpha = if (enabled) 1f else 0.38f
    val contentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)

    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 44.dp)
            .clip(GlassMenuItemShape)
            .then(if (selected) Modifier.background(selectedBg) else Modifier)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (leadingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Box(Modifier.alpha(contentAlpha), contentAlignment = Alignment.Center) {
                    leadingIcon()
                }
            }
        }
        Box(
            Modifier
                .weight(1f, fill = true)
                .then(if (trailingIcon == null) Modifier.padding(end = 4.dp) else Modifier),
            contentAlignment = Alignment.CenterStart,
        ) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                ProvideTextStyle(MaterialTheme.typography.bodyMedium) {
                    text()
                }
            }
        }
        if (trailingIcon != null) {
            CompositionLocalProvider(LocalContentColor provides contentColor) {
                Box(Modifier.alpha(contentAlpha), contentAlignment = Alignment.Center) {
                    trailingIcon()
                }
            }
        }
    }
}
