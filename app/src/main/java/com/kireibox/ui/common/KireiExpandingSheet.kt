package com.kireibox.ui.common

import android.os.Build
import android.os.SystemClock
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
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
import com.kireibox.ui.guide.SheetEdge
import com.kireibox.ui.guide.SheetPullHint
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * Where an expanding sheet comes to rest, as the sheet's top edge in px from the window top: the
 * whole window (a page), the peek height, or off the bottom (dismissed). Released mid-way it heads
 * for the stop its fling would carry it closest to.
 */
internal object ExpandingSheetStops {
    /**
     * Every sheet first stops at mid-screen (iOS's medium detent), or lower when its content is
     * shorter; pulled up it becomes the full page.
     */
    const val HALF = .5f

    /** The peek in landscape, where half the height is too little to show a list. */
    const val LANDSCAPE_PEEK = .66f

    /** How far (in seconds of the release velocity) a fling is projected ahead. */
    private const val PROJECTION_S = .18f

    /** Pulled this share of the peek height below the peek stop, the sheet closes… */
    const val DISMISS_SHARE = .3f

    /** …or this share of the window, whichever is less: a tall sheet need not be dragged half off. */
    const val DISMISS_WINDOW_SHARE = .2f

    fun target(
        top: Float,
        velocityY: Float,
        peekTop: Float,
        windowHeight: Float,
    ): Float {
        val projected = top + velocityY * PROJECTION_S
        val peekHeight = windowHeight - peekTop
        return when {
            projected > peekTop + minOf(peekHeight * DISMISS_SHARE, windowHeight * DISMISS_WINDOW_SHARE) -> windowHeight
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
 * The one bottom sheet (spec §5/§8), after the iOS sheet with its medium and large detents: it rises
 * to its content's height, at most [peekFraction] of the window (and [maxPeekHeight]), and can be
 * pulled on up into a full page with a back button. The list scrolls only once the page is full; a
 * pull down at the top of the list brings it back to the peek and further closes it. On the way the
 * corners square off, the handle gives way to the back button, the width opens from [maxPeekWidth]
 * to the window and the status bar inset is taken up, all following the finger; release springs to
 * the nearest stop with the fling's velocity.
 *
 * The content is a column that wraps what it holds; give a list `weight(1f)` and the sheet treats it
 * as filling (it peeks at the cap). The sheet draws behind the navigation bar, which stays clear:
 * the content pads itself for it (a list through its content padding, so rows scroll under the bar).
 */
@Composable
@Suppress("LongParameterList")
internal fun KireiExpandingSheet(
    title: String?,
    colors: KireiColors,
    onDismiss: () -> Unit,
    containerColor: Color = colors.surfaceOverlay,
    peekFraction: Float = ExpandingSheetStops.HALF,
    maxPeekHeight: Dp = Dp.Infinity,
    maxPeekWidth: Dp = 640.dp,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties =
            DialogProperties(
                dismissOnBackPress = false,
                dismissOnClickOutside = false,
                // Compose 1.7 sizes a dialog that opts out of the platform width to the screen minus the
                // system bars (and keeps resetting the window to it). Left on, it leaves the window
                // alone, so the MATCH_PARENT set below holds and the sheet reaches behind both bars.
                usePlatformDefaultWidth = true,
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
                // The window draws its own (transparent) bar backgrounds, so the system paints no black
                // band under the status bar or the gesture handle, and no contrast scrim either: the
                // sheet shows through behind both bars the way the page under it does.
                window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
                // The keyboard comes in as an inset the content pads for.
                @Suppress("DEPRECATION")
                window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced = false
                    window.isStatusBarContrastEnforced = false
                }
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
            // The tallest the peek may be; a sheet whose content is shorter peeks at the content.
            val cap =
                with(density) {
                    // Landscape's half is only ~200dp: there the peek may reach a little higher.
                    val fraction = if (windowWidth > windowHeight) maxOf(peekFraction, ExpandingSheetStops.LANDSCAPE_PEEK) else peekFraction
                    val byFraction = windowHeight * fraction.coerceIn(.3f, .95f)
                    if (maxPeekHeight == Dp.Infinity) byFraction else minOf(byFraction, maxPeekHeight.toPx())
                }
            // The sheet's own height at the peek, measured from the content (0 until it is).
            val natural = remember { mutableIntStateOf(0) }
            val peekTop by remember(cap, windowHeight) {
                derivedStateOf { windowHeight - if (natural.intValue <= 0) cap else minOf(natural.intValue.toFloat(), cap) }
            }
            val peekWidth = minOf(windowWidth, with(density) { maxPeekWidth.toPx() })
            val statusBar = WindowInsets.statusBars.getTop(density).toFloat()
            val top = remember { Animatable(windowHeight) }
            val closing = remember { booleanArrayOf(false) }
            val dragging = remember { booleanArrayOf(false) }
            // Where the finger has taken the top edge. Each drag step snaps the sheet to this absolute
            // value: a snap launched per step can be cancelled by the next before it applies, and
            // adding deltas to top.value then lost those steps (the sheet trailed the finger and a
            // pull to mid-screen fell short of closing). The fling velocity is tracked on it too.
            val finger = remember { floatArrayOf(0f) }
            val tracker = remember { VelocityTracker() }
            val expansion by remember { derivedStateOf { ExpandingSheetStops.expansion(top.value, peekTop) } }
            val full by remember { derivedStateOf { expansion >= .999f } }
            val showBack by remember { derivedStateOf { expansion > .02f } }
            LaunchedEffect(full) { if (full) haptics.tick() }

            fun settle(reported: Float) {
                val velocityY = if (dragging[0]) tracker.calculateVelocity().y else reported
                dragging[0] = false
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
                if (!dragging[0]) {
                    dragging[0] = true
                    finger[0] = top.value
                    tracker.resetTracking()
                }
                finger[0] = (finger[0] + dy).coerceIn(0f, windowHeight)
                tracker.addPosition(SystemClock.uptimeMillis(), Offset(0f, finger[0]))
                val to = finger[0]
                scope.launch { top.snapTo(to) }
            }
            // Rise to the peek once the content is measured; follow the peek when the content changes
            // or the window is resized (rotation), and stay a page if it is one.
            LaunchedEffect(windowHeight, peekTop) {
                if (natural.intValue <= 0 || closing[0] || dragging[0]) return@LaunchedEffect
                top.animateTo(if (top.value < 1f) 0f else peekTop, spring(dampingRatio = .86f, stiffness = 380f))
            }
            BackHandler { close() }
            // First-use hint: the first sheet with more to show than its peek lifts twice, once.
            SheetPullHint(
                edge = SheetEdge(top, { peekTop }) { closing[0] || dragging[0] },
                overflowing = natural.intValue.toFloat() >= cap - 1f,
                colors = colors,
            )
            // The list scrolls only on a full page; before that a pull up lifts the sheet, and a pull
            // down from the list's top lowers it.
            val nested =
                remember(windowHeight) {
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
                            if (dragging[0]) dragging[0] = false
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
            Box(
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
                    .background(containerColor)
                    // Anywhere on the sheet that is not the list (handle, title, controls) drags it.
                    .draggable(
                        rememberDraggableState { dragBy(it) },
                        Orientation.Vertical,
                        onDragStopped = { settle(it) },
                    )
                    .nestedScroll(nested),
            ) {
                Column(
                    Modifier.layout { measurable, c ->
                        // The content is laid out for at least the peek's room, so a sheet sliding in or
                        // out keeps its layout instead of squeezing; what is below the window is clipped.
                        val room = maxOf(c.maxHeight.toFloat(), cap).roundToInt()
                        val placeable = measurable.measure(c.copy(minHeight = 0, maxHeight = room))
                        // At the peek (and below) the measured height is the sheet's natural one.
                        if (ExpandingSheetStops.expansion(top.value, peekTop) <= 0f && placeable.height != natural.intValue) {
                            natural.intValue = placeable.height
                        }
                        layout(c.maxWidth, c.maxHeight) { placeable.place(0, 0) }
                    },
                ) {
                    SheetHeader(
                        title = title,
                        colors = colors,
                        statusBar = statusBar,
                        expansion = { expansion },
                        showBack = showBack,
                        onBack = ::close,
                    )
                    CompositionLocalProvider(LocalKireiListDivider provides false) {
                        // The content keeps the peek's column as the sheet opens into a page: on a wide
                        // (landscape) window only the surface grows, the rows do not stretch across it.
                        Column(
                            Modifier.align(Alignment.CenterHorizontally).widthIn(max = maxPeekWidth).fillMaxWidth().weight(1f, fill = false),
                            content = content,
                        )
                    }
                }
            }
        }
    }
}

/** The handle on the sheet; the status bar inset, a back button and the title in a bar on the page. */
@Composable
private fun SheetHeader(
    title: String?,
    colors: KireiColors,
    statusBar: Float,
    expansion: () -> Float,
    showBack: Boolean,
    onBack: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        // The status bar inset, taken up as the sheet reaches the top.
        Box(
            Modifier.fillMaxWidth().layout { measurable, c ->
                val h = (statusBar * expansion()).roundToInt()
                val placeable = measurable.measure(c.copy(minHeight = h, maxHeight = h))
                layout(placeable.width, h) { placeable.place(0, 0) }
            },
        )
        Box(
            Modifier.fillMaxWidth().layout { measurable, c ->
                // An untitled sheet has only the handle row until it opens into a page with a bar.
                val bar = HeaderBarHeight.toPx()
                val peek = if (title == null) HandleRowHeight.toPx() else bar
                val h = (peek + (bar - peek) * expansion()).roundToInt()
                val placeable = measurable.measure(c.copy(minHeight = h, maxHeight = h))
                layout(placeable.width, h) { placeable.place(0, 0) }
            },
        ) {
            Box(
                Modifier.align(Alignment.TopCenter)
                    .padding(top = KireiSpacing.xs)
                    .graphicsLayer { alpha = 1f - expansion() }
                    .size(KireiSheetDefaults.HandleWidth, KireiSheetDefaults.HandleHeight)
                    .background(colors.tertiary, KireiShapes.full),
            )
            if (showBack) {
                Box(
                    Modifier.align(Alignment.CenterStart)
                        .padding(start = KireiSpacing.sm)
                        .graphicsLayer {
                            alpha = expansion()
                            translationX = -KireiSpacing.lg.toPx() * (1f - expansion())
                        },
                ) { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", colors, null, onBack) }
            }
            title?.let {
                Text(
                    it,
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
                                translationY = -(HeaderBarHeight.toPx() - TitleLineHeight.toPx()) / 2f * expansion()
                            }
                            .semantics { heading() },
                )
            }
        }
    }
}

private val HeaderBarHeight = 56.dp
private val HandleRowHeight = 22.dp
private val TitleLineHeight = 30.dp
private val HeaderSideSpace = 64.dp
