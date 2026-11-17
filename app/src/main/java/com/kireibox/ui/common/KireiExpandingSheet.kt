package com.kireibox.ui.common

import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Where an expanding sheet comes to rest, as the sheet's top edge in px from the window top: the
 * whole window (a page), the peek height, or off the bottom (dismissed). Released mid-way it heads
 * for the stop its fling would carry it closest to.
 */
internal object ExpandingSheetStops {
    /** How far (in seconds of the release velocity) a fling is projected ahead. */
    private const val PROJECTION_S = .18f

    /** Pulled this share of the peek height below the peek stop, the sheet closes. */
    const val DISMISS_SHARE = .3f

    fun target(
        top: Float,
        velocityY: Float,
        peekTop: Float,
        windowHeight: Float,
    ): Float {
        val projected = top + velocityY * PROJECTION_S
        val peekHeight = windowHeight - peekTop
        return when {
            projected > peekTop + peekHeight * DISMISS_SHARE -> windowHeight
            projected < peekTop / 2f -> 0f
            else -> peekTop
        }
    }

    /** 0 at the peek stop (and below), 1 as a full page. */
    fun expansion(
        top: Float,
        peekTop: Float,
    ): Float = if (peekTop <= 0f) 1f else (1f - top / peekTop).coerceIn(0f, 1f)
}

/**
 * A sheet that rises to [peekFraction] of the window and can be pulled on up into a full page: the
 * list scrolls only once the page is full, a pull down at the top of the list brings it back to the
 * peek and further closes it. On the way the corners square off, the handle gives way to a close
 * button, the width opens from [maxPeekWidth] to the window and the status bar inset is taken up,
 * all following the finger; release springs to the nearest stop with the fling's velocity.
 * The content is a column that owns the remaining height (give its list `weight(1f)`).
 */
@Composable
internal fun KireiExpandingSheet(
    title: String,
    colors: KireiColors,
    onDismiss: () -> Unit,
    peekFraction: Float = .62f,
    maxPeekWidth: Dp = 640.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                usePlatformDefaultWidth = false,
                decorFitsSystemWindows = false,
            ),
    ) {
        // The sheet draws its own scrim and motion; the dialog window adds neither.
        val view = LocalView.current
        SideEffect {
            (view.parent as? DialogWindowProvider)?.window?.let { window ->
                window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                window.setWindowAnimations(0)
                // The whole screen, behind the system bars, so the sheet can become a full page.
                window.addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS)
                window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
                window.attributes =
                    window.attributes.apply {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                        }
                        // Dialog windows fit the system bars by default; this one draws behind them.
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) setFitInsetsTypes(0)
                    }
            }
        }
        val density = LocalDensity.current
        val haptics = rememberKireiHaptics()
        val scope = rememberCoroutineScope()
        BoxWithConstraints(Modifier.fillMaxSize()) {
            // The dialog window can be measured unbounded before it is attached: wait for its size.
            if (!constraints.hasBoundedHeight || !constraints.hasBoundedWidth || constraints.maxHeight == 0) return@BoxWithConstraints
            val windowHeight = constraints.maxHeight.toFloat()
            val windowWidth = constraints.maxWidth.toFloat()
            val peekTop = windowHeight * (1f - peekFraction.coerceIn(.3f, .95f))
            val peekWidth = minOf(windowWidth, with(density) { maxPeekWidth.toPx() })
            val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
            val top = remember { Animatable(windowHeight) }
            val closing = remember { booleanArrayOf(false) }
            val expansion by remember(peekTop) { derivedStateOf { ExpandingSheetStops.expansion(top.value, peekTop) } }
            val full by remember { derivedStateOf { expansion >= .999f } }
            val pageLike by remember { derivedStateOf { expansion > .5f } }
            LaunchedEffect(full) { if (full) haptics.tick() }

            fun settle(velocityY: Float) {
                scope.launch {
                    val target = ExpandingSheetStops.target(top.value, velocityY, peekTop, windowHeight)
                    if (target >= windowHeight) {
                        closing[0] = true
                        top.animateTo(windowHeight, spring(stiffness = Spring.StiffnessMediumLow), initialVelocity = velocityY.coerceAtLeast(0f))
                        onDismiss()
                    } else {
                        top.animateTo(target, spring(dampingRatio = .82f, stiffness = 420f), initialVelocity = velocityY)
                    }
                }
            }

            fun close() {
                if (closing[0]) return
                closing[0] = true
                scope.launch {
                    top.animateTo(windowHeight, spring(stiffness = Spring.StiffnessMediumLow))
                    onDismiss()
                }
            }

            fun dragBy(dy: Float) {
                scope.launch { top.snapTo((top.value + dy).coerceIn(0f, windowHeight)) }
            }
            // Rise to the peek; after a resize (rotation) stay a page, or settle at the new peek.
            LaunchedEffect(windowHeight, peekTop) {
                if (!closing[0]) top.animateTo(if (top.value < 1f) 0f else peekTop, spring(dampingRatio = .86f, stiffness = 380f))
            }
            BackHandler { close() }
            // The list scrolls only on a full page; before that a pull up lifts the sheet, and a pull
            // down from the list's top lowers it.
            val nested =
                remember(peekTop, windowHeight) {
                    object : NestedScrollConnection {
                        override fun onPreScroll(
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            if (available.y < 0f && top.value > 0f) {
                                val consumed = maxOf(available.y, -top.value)
                                dragBy(consumed)
                                return Offset(0f, consumed)
                            }
                            return Offset.Zero
                        }

                        override fun onPostScroll(
                            consumed: Offset,
                            available: Offset,
                            source: NestedScrollSource,
                        ): Offset {
                            if (available.y > 0f && source == NestedScrollSource.UserInput) {
                                dragBy(available.y)
                                return Offset(0f, available.y)
                            }
                            return Offset.Zero
                        }

                        override suspend fun onPreFling(available: Velocity): Velocity {
                            // Between stops: the fling moves the sheet, not the list.
                            if (top.value > .5f) {
                                settle(available.y)
                                return available
                            }
                            return Velocity.Zero
                        }
                    }
                }
            // Scrim: darkest as a page, fading as the sheet goes down.
            Box(
                Modifier.fillMaxSize()
                    .graphicsLayer { alpha = (1f - top.value / windowHeight).coerceIn(0f, 1f) * (.6f + .4f * expansion) }
                    .background(colors.scrim)
                    .pointerInput(Unit) { detectTapGestures { close() } },
            )
            val sheetColor = colors.surfaceOverlay
            Column(
                Modifier
                    .layout { measurable, _ ->
                        // Height and width follow the top edge in the layout pass: no recomposition per frame.
                        val t = top.value
                        val e = ExpandingSheetStops.expansion(t, peekTop)
                        val w = (peekWidth + (windowWidth - peekWidth) * e).roundToInt()
                        val h = (windowHeight - t).roundToInt().coerceAtLeast(0)
                        val placeable = measurable.measure(androidx.compose.ui.unit.Constraints.fixed(w, h))
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            placeable.place(((windowWidth - w) / 2f).roundToInt(), t.roundToInt())
                        }
                    }
                    .graphicsLayer {
                        // Corners square off and the shadow fades as the sheet becomes a page.
                        val r = KireiShapes.Radius.xl.toPx() * (1f - expansion)
                        shape = RoundedCornerShape(topStart = r, topEnd = r)
                        clip = true
                        shadowElevation = 12.dp.toPx() * (1f - expansion)
                    }
                    .background(sheetColor)
                    // Anywhere on the sheet that is not the list (handle, title, sort control) drags it.
                    .draggable(
                        rememberDraggableState { dragBy(it) },
                        Orientation.Vertical,
                        onDragStopped = { settle(it) },
                    )
                    .nestedScroll(nested)
                    .navigationBarsPadding(),
            ) {
                // Header: the handle on the sheet; a close button and the status bar inset on the page.
                Column(Modifier.fillMaxWidth()) {
                    // The status bar inset, taken up as the sheet reaches the top.
                    Box(
                        Modifier.fillMaxWidth().layout { measurable, c ->
                            val h = (statusBar * expansion).roundToInt()
                            val placeable = measurable.measure(c.copy(minHeight = h, maxHeight = h))
                            layout(placeable.width, h) { placeable.place(0, 0) }
                        },
                    )
                    Box(Modifier.fillMaxWidth().height(HeaderBarHeight)) {
                        Box(
                            Modifier.align(Alignment.TopCenter)
                                .padding(top = KireiSpacing.xs)
                                .graphicsLayer { alpha = 1f - expansion }
                                .size(KireiSheetDefaults.HandleWidth, KireiSheetDefaults.HandleHeight)
                                .background(colors.tertiary, KireiShapes.full),
                        )
                        IconButton(
                            onClick = { close() },
                            enabled = pageLike,
                            modifier =
                                Modifier.align(Alignment.CenterStart)
                                    .padding(start = KireiSpacing.xs)
                                    .graphicsLayer {
                                        alpha = expansion
                                        rotationZ = -90f * (1f - expansion)
                                    },
                        ) { Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = "收起", tint = colors.text) }
                        Text(
                            title,
                            color = colors.text,
                            style = AppleTypography.headlineMedium,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier =
                                Modifier.align(Alignment.BottomCenter)
                                    .padding(horizontal = HeaderSideSpace)
                                    .graphicsLayer {
                                        // The title rises into the page bar as the sheet fills the window.
                                        translationY = -(HeaderBarHeight.toPx() - TitleLineHeight.toPx()) / 2f * expansion
                                    }
                                    .semantics { heading() },
                        )
                    }
                }
                CompositionLocalProvider(LocalKireiListDivider provides false) {
                    Column(Modifier.fillMaxWidth().weight(1f), content = content)
                }
            }
        }
    }
}

private val HeaderBarHeight = 56.dp
private val TitleLineHeight = 30.dp
private val HeaderSideSpace = 56.dp
