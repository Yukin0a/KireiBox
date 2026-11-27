package com.kireibox.ui.common

import android.os.Build
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Gamepad
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.MotionMode
import com.kireibox.ui.KireiTab
import com.kireibox.ui.guide.FeatureTip
import com.kireibox.ui.guide.LocalFeatureTips
import com.kireibox.ui.home.HomeOrientation
import com.kireibox.ui.home.HomeRect
import com.kireibox.ui.library.Alpha11KireiBoxAppIntegration
import com.kireibox.ui.library.CoverTaskBadgePolicy
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch

// The shell's floating dock: three tabs, the liquid selection capsule, drag-to-scrub and swipe-up.

/**
 * What the shared Dock shows: the selected tab, the 设置 tab's cover-review count, its measured
 * frame and whether glass is allowed.
 */
internal data class MainDockSpec(
    val tab: KireiTab,
    val settingsBadgeCount: Int,
    val metrics: AdaptiveUiMetrics,
    val reducedTransparency: Boolean,
    /** Playtime sync state on the 设置 tab; only syncing and problems are shown here. */
    val settingsDot: KireiStatusDot? = null,
)

@Suppress("LongMethod") // the dock owns its scrub state and wires every tab in one place
@Composable
internal fun KireiMainDock(
    spec: MainDockSpec,
    colors: KireiColors,
    haze: HazeState?,
    onSelectTab: (KireiTab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tab = spec.tab
    val metrics = spec.metrics
    val reducedTransparency = spec.reducedTransparency
    val rect = resolveDockRenderRect(metrics.dockRect)
    val haptics = rememberKireiHaptics()
    val tips = LocalFeatureTips.current
    val selectTab: (KireiTab) -> Unit = { next ->
        if (next != tab) haptics.tick()
        onSelectTab(next)
    }
    val presentation =
        resolveDockPresentation(
            rect.w,
            rect.h,
            forceVertical = metrics.orientation == HomeOrientation.PORTRAIT,
        )
    val shape = RoundedCornerShape((rect.h / 2f).dp)
    val dockHaze =
        Alpha11KireiBoxAppIntegration.dockHaze(
            isDark = colors.isDark,
            // Increased contrast swaps glass for the solid surfaceOverlay (spec §2.1), same as reduced transparency.
            reducedTransparency = reducedTransparency || colors.highContrast,
            hazeAvailable = haze != null,
            apiSupportsHaze = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S,
        )
    // Drag along the dock to scrub between tabs (the capsule rides the finger).
    var scrub by remember { mutableStateOf<Float?>(null) }
    Box(modifier.fillMaxSize()) {
        GlassSurface(
            colors = colors,
            haze = if (dockHaze.useOpaqueFallback) null else haze,
            modifier =
                Modifier.offset(rect.x.dp, rect.y.dp).size(rect.w.dp, rect.h.dp)
                    .testTag("kirei-main-dock"),
            shape = shape,
            role = KireiGlassRole.DOCK,
            containerColor = dockHaze.backgroundColor,
            tint = dockHaze.tint,
            hazeInputScale = dockHaze.inputScale,
        ) {
            Box(
                Modifier.fillMaxSize().dockGestures(
                    presentation = presentation,
                    onScrub = { slot ->
                        val before = scrub?.let { kotlin.math.round(it) }
                        if (before != null && before != kotlin.math.round(slot)) haptics.tick()
                        scrub = slot
                    },
                    onScrubEnd = {
                        val target = scrub?.let { kotlin.math.round(it).toInt() }
                        scrub = null
                        // Dragged across, not tapped: the first-use tip counts that as learnt.
                        tips?.complete(FeatureTip.DOCK_SCRUB)
                        target?.let { selectTab(DockTabs[it]) }
                    },
                ),
            ) {
                // Sliding selection capsule behind the selected tab (spec §7 Spring.Emphasized), drawn
                // under the unchanged button row so the dock geometry stays exactly as measured.
                DockSelectionCapsule(DockTabs.indexOf(tab), presentation, rect.h, colors, scrub)
                Row(
                    Modifier.fillMaxSize().padding(horizontal = presentation.horizontalPaddingDp.dp),
                    horizontalArrangement = Arrangement.spacedBy(presentation.slotGapDp.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    DockButton(DockTabSpec.HOME, tab == KireiTab.HOME, colors, presentation) { selectTab(KireiTab.HOME) }
                    DockButton(DockTabSpec.GAMES, tab == KireiTab.GAMES, colors, presentation) { selectTab(KireiTab.GAMES) }
                    DockButton(
                        DockTabSpec.SETTINGS.copy(
                            badgeCount = spec.settingsBadgeCount,
                            // A finished sync stays quiet on the dock; the overview card shows it.
                            dot = spec.settingsDot?.takeUnless { it == KireiStatusDot.OK },
                        ),
                        tab == KireiTab.SETTINGS,
                        colors,
                        presentation,
                    ) { selectTab(KireiTab.SETTINGS) }
                }
            }
        }
    }
}

/**
 * Dock scrub, watched without stealing taps: a horizontal drag past the touch slop becomes a scrub
 * (slot under the finger, 0..2, fractional). Once it starts, its events are consumed so the tab
 * buttons never see a click.
 */
private fun Modifier.dockGestures(
    presentation: DockPresentation,
    onScrub: (Float) -> Unit,
    onScrubEnd: () -> Unit,
): Modifier =
    pointerInput(presentation) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val slop = viewConfiguration.touchSlop
            val slotWidthPx = (presentation.buttonWidthDp + presentation.slotGapDp).dp.toPx()
            val startPx = (presentation.horizontalPaddingDp + presentation.buttonWidthDp / 2f).dp.toPx()
            var scrubbing = false
            var tracking = true
            while (tracking) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                if (change == null || !change.pressed) {
                    if (scrubbing) {
                        change?.consume()
                        onScrubEnd()
                    }
                    tracking = false
                } else {
                    val d = change.position - down.position
                    if (!scrubbing && kotlin.math.abs(d.x) > slop && kotlin.math.abs(d.x) > kotlin.math.abs(d.y)) scrubbing = true
                    if (scrubbing) {
                        change.consume()
                        onScrub(((change.position.x - startPx) / slotWidthPx).coerceIn(0f, (DockTabs.size - 1).toFloat()))
                    }
                }
            }
        }
    }

/** Dock tab order; the capsule slot of a tab is its index here. */
private val DockTabs = listOf(KireiTab.HOME, KireiTab.GAMES, KireiTab.SETTINGS)

/** One dock tab: label, filled icon when selected, outlined icon otherwise, optional badge. */
internal data class DockTabSpec(
    val label: String,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val icon: androidx.compose.ui.graphics.vector.ImageVector,
    val badgeCount: Int = 0,
    val dot: KireiStatusDot? = null,
) {
    companion object {
        val HOME = DockTabSpec("首页", Icons.Rounded.Home, Icons.Outlined.Home)
        val GAMES = DockTabSpec("游戏", Icons.Rounded.Gamepad, Icons.Outlined.Gamepad)
        val SETTINGS = DockTabSpec("设置", Icons.Rounded.Settings, Icons.Outlined.Settings)
    }
}

/**
 * Accent-container capsule that flows between dock slots like a drop of liquid: the edge facing the
 * new tab races ahead on a stiff spring while the far edge follows on a softer one, so the capsule
 * stretches, thins a little, then gathers itself under the new tab. Instant under reduced motion.
 */
@Composable
private fun BoxScope.DockSelectionCapsule(
    selectedIndex: Int,
    presentation: DockPresentation,
    dockHeightDp: Float,
    colors: KireiColors,
    scrub: Float? = null,
) {
    if (selectedIndex < 0) return
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val lead = remember { Animatable(selectedIndex.toFloat()) }
    val trail = remember { Animatable(selectedIndex.toFloat()) }
    // While scrubbing the leading edge sits under the finger and the trailing edge chases it.
    LaunchedEffect(scrub) {
        val slot = scrub
        if (slot != null) {
            lead.snapTo(slot)
            launch { trail.animateTo(slot, spring(dampingRatio = .8f, stiffness = 700f)) }
        } else {
            val target = selectedIndex.toFloat()
            launch { lead.animateTo(target, spring(dampingRatio = .72f, stiffness = 620f)) }
            launch { trail.animateTo(target, spring(dampingRatio = .86f, stiffness = 190f)) }
        }
    }
    LaunchedEffect(selectedIndex, reducedMotion) {
        val target = selectedIndex.toFloat()
        if (reducedMotion) {
            lead.snapTo(target)
            trail.snapTo(target)
            return@LaunchedEffect
        }
        launch { lead.animateTo(target, spring(dampingRatio = .72f, stiffness = 620f)) }
        launch { trail.animateTo(target, spring(dampingRatio = .86f, stiffness = 190f)) }
    }
    val frame = DockSelectionCapsulePolicy.geometry(presentation, dockHeightDp, selectedIndex.toFloat())
    val slotWidth = presentation.buttonWidthDp + presentation.slotGapDp
    val glow = colors.accent
    Box(
        Modifier.align(Alignment.CenterStart)
            .fillMaxHeight()
            .width(1.dp)
            .drawBehind {
                val a = DockSelectionCapsulePolicy.geometry(presentation, dockHeightDp, minOf(lead.value, trail.value))
                val b = DockSelectionCapsulePolicy.geometry(presentation, dockHeightDp, maxOf(lead.value, trail.value))
                val left = a.xDp.dp.toPx()
                val right = (b.xDp + b.widthDp).dp.toPx()
                // Stretch 0..1 over one slot of distance: the drop thins as it reaches.
                val stretch = ((right - left) / frame.widthDp.dp.toPx() - 1f).coerceIn(0f, slotWidth / frame.widthDp)
                val thin = 1f - .16f * (stretch / (slotWidth / frame.widthDp)).coerceIn(0f, 1f)
                val height = frame.heightDp.dp.toPx() * thin
                val top = (size.height - height) / 2f
                val radius = androidx.compose.ui.geometry.CornerRadius(height / 2f)
                drawRoundRect(
                    colors.accentContainer,
                    topLeft = Offset(left, top),
                    size = Size(right - left, height),
                    cornerRadius = radius,
                )
                // A faint accent rim on the leading edge while it moves.
                if (stretch > .01f) {
                    drawRoundRect(
                        Brush.horizontalGradient(
                            listOf(glow.copy(alpha = 0f), glow.copy(alpha = .22f * thin)),
                            startX = if (lead.value >= trail.value) left else right,
                            endX = if (lead.value >= trail.value) right else left,
                        ),
                        topLeft = Offset(left, top),
                        size = Size(right - left, height),
                        cornerRadius = radius,
                    )
                }
            },
    )
}

/** Selection capsule frame inside the dock, in dp relative to the dock's left edge. */
internal data class DockCapsuleGeometry(
    val xDp: Float,
    val widthDp: Float,
    val heightDp: Float,
)

/**
 * Pure geometry of the dock selection capsule. It never changes the dock: the capsule sits behind
 * the button at [slot] (fractional while sliding), centered on it and widened so the outer slots
 * keep the same inset from the dock edge as the top and bottom (at most one slot gap per side).
 */
internal object DockSelectionCapsulePolicy {
    const val VERTICAL_INSET_DP = 6f
    const val HORIZONTAL_INSET_DP = 5f

    fun geometry(
        presentation: DockPresentation,
        dockHeightDp: Float,
        slot: Float,
    ): DockCapsuleGeometry {
        val inset = if (presentation.layout == DockPresentationLayout.VERTICAL) VERTICAL_INSET_DP else HORIZONTAL_INSET_DP
        val grow = (presentation.horizontalPaddingDp - inset).coerceIn(0f, presentation.slotGapDp)
        val slotX = presentation.horizontalPaddingDp + slot * (presentation.buttonWidthDp + presentation.slotGapDp)
        return DockCapsuleGeometry(
            xDp = slotX - grow,
            widthDp = presentation.buttonWidthDp + grow * 2f,
            heightDp = (dockHeightDp - inset * 2f).coerceAtLeast(0f),
        )
    }
}

internal enum class DockPresentationLayout { VERTICAL, HORIZONTAL }

internal data class DockPresentation(
    val layout: DockPresentationLayout,
    val touchHeightDp: Float,
    val contentHeightDp: Float,
    val buttonWidthDp: Float,
    val slotGapDp: Float,
    val iconSizeDp: Float,
    val labelHeightDp: Float,
    val labelFontSizeSp: Float,
    val gapDp: Float,
    val verticalPaddingDp: Float,
    val horizontalPaddingDp: Float,
)

/**
 * Resolves the shared dock presentation from the measured dock rect. Alpha 8 dock
 * contract: the three buttons keep fixed widths (82dp vertical / 96dp horizontal) and the
 * row centers the group; only when the rect cannot fit the fixed group are the buttons
 * shrunk evenly so the dock never overflows.
 */
internal fun resolveDockPresentation(
    rectWidthDp: Float,
    rectHeightDp: Float,
    forceVertical: Boolean = false,
): DockPresentation {
    val width = rectWidthDp.coerceAtLeast(1f)
    val height = rectHeightDp.coerceAtLeast(1f)
    val slotGap = 12f
    val minimumButtonWidth = 48f
    // Alpha 10: portrait docks are always vertical icon+label so every phone ratio renders
    // the same layout; the short-height horizontal fallback stays available for landscape.
    val horizontal = !forceVertical && height < 64f
    val fixedButtonWidth = if (horizontal) 96f else 82f
    val minPadding = if (horizontal) (height * .16f).coerceIn(6f, 10f) else (height * .22f).coerceIn(10f, 18f)
    val reserved = fixedButtonWidth * 3f + slotGap * 2f
    val fitsFixed = width >= reserved + minPadding * 2f
    val compactButtonWidth = ((width - minPadding * 2f - slotGap * 2f) / 3f).coerceAtLeast(0f)
    val minimumGroupWidth = minimumButtonWidth * 3f + slotGap * 2f
    val buttonWidth =
        when {
            fitsFixed -> fixedButtonWidth
            compactButtonWidth >= minimumButtonWidth -> compactButtonWidth
            width >= minimumGroupWidth -> minimumButtonWidth
            else -> (width - minPadding * 2f - slotGap * 2f).coerceAtLeast(0f) / 3f
        }
    val horizontalPadding =
        if (fitsFixed) {
            (width - reserved) / 2f
        } else {
            ((width - buttonWidth * 3f - slotGap * 2f) / 2f).coerceAtLeast(0f)
        }
    if (horizontal) {
        val icon = (height * .36f).coerceIn(14f, 18f)
        val font = (height * .27f).coerceIn(10f, 13f)
        val labelHeight = font * 1.2f
        val gap = (height * .08f).coerceIn(2f, 5f)
        return DockPresentation(
            layout = DockPresentationLayout.HORIZONTAL,
            touchHeightDp = maxOf(48f, height),
            contentHeightDp = (maxOf(icon, labelHeight) + gap).coerceAtMost(height),
            buttonWidthDp = buttonWidth,
            slotGapDp = slotGap,
            iconSizeDp = icon,
            labelHeightDp = labelHeight,
            labelFontSizeSp = font,
            gapDp = gap,
            verticalPaddingDp = 0f,
            horizontalPaddingDp = horizontalPadding,
        )
    }
    val icon = (height * .23f).coerceIn(18f, 23f)
    val font = (height * .13f).coerceIn(11f, 14f)
    val labelHeight = font * 1.2f
    val gap = (height * .025f).coerceIn(1f, 3f)
    val padding = ((height - icon - labelHeight - gap) / 2f).coerceAtLeast(0f)
    return DockPresentation(
        layout = DockPresentationLayout.VERTICAL,
        touchHeightDp = maxOf(48f, height),
        contentHeightDp = icon + labelHeight + gap + padding * 2f,
        buttonWidthDp = buttonWidth,
        slotGapDp = slotGap,
        iconSizeDp = icon,
        labelHeightDp = labelHeight,
        labelFontSizeSp = font,
        gapDp = gap,
        verticalPaddingDp = padding,
        horizontalPaddingDp = horizontalPadding,
    )
}

/**
 * Keeps the shared dock's hit surface and its label row usable on short landscape windows.
 * The caller's measured dock remains the visual anchor; expansion is centered so switching
 * between the immersive and component pages cannot move the dock's optical center.
 */
internal fun resolveDockRenderRect(rect: HomeRect): HomeRect {
    val minimumHeight = 48f
    if (rect.h >= minimumHeight) return rect
    val extra = minimumHeight - rect.h
    return rect.copy(y = rect.y - extra / 2f, h = minimumHeight)
}

@Composable
internal fun DockButton(
    tabSpec: DockTabSpec,
    selected: Boolean,
    colors: KireiColors,
    presentation: DockPresentation,
    onClick: () -> Unit,
) {
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val tint by animateColorAsState(
        if (selected) colors.accent else colors.secondary,
        tween(if (reducedMotion) 0 else AppleMotion.Duration.MEDIUM),
        label = "dockTint",
    )
    val icon = if (selected) tabSpec.selectedIcon else tabSpec.icon
    val labelStyle =
        AppleTypography.labelMedium.copy(
            fontSize = presentation.labelFontSizeSp.sp,
            lineHeight = presentation.labelHeightDp.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
        )
    // Selecting a tab makes its icon hop: up, a small squash on landing, settle.
    val iconModifier = Modifier.size(presentation.iconSizeDp.dp).dockHop(rememberDockHop(selected, reducedMotion))
    val glyph: @Composable () -> Unit = {
        Icon(icon, contentDescription = null, tint = tint, modifier = iconModifier)
    }
    Box(Modifier.width(presentation.buttonWidthDp.dp).heightIn(min = presentation.touchHeightDp.dp)) {
        // Selected state and tab role live on the clickable node itself, the one TalkBack focuses.
        // The visible label names the tab; the icon is decorative (no "首页 首页").
        PressScaleBox(
            Modifier.fillMaxSize().semantics {
                this.selected = selected
                role = Role.Tab
            },
            KireiShapes.full,
            onClick,
            pressedScale = .92f,
        ) {
            if (presentation.layout == DockPresentationLayout.HORIZONTAL) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 6.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    glyph()
                    Text(
                        tabSpec.label,
                        color = tint,
                        style = labelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = presentation.gapDp.dp),
                    )
                }
            } else {
                Column(
                    Modifier.fillMaxWidth().padding(vertical = presentation.verticalPaddingDp.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    glyph()
                    Text(
                        tabSpec.label,
                        color = tint,
                        style = labelStyle,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        CountBadge(
            count = tabSpec.badgeCount,
            colors = colors,
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 4.dp),
        )
        // The count badge already asks for attention; the dot only shows when there is none.
        if (tabSpec.badgeCount <= 0) {
            tabSpec.dot?.let { dot ->
                KireiStatusDotView(dot, colors, Modifier.align(Alignment.TopEnd).padding(top = 6.dp, end = 10.dp))
            }
        }
    }
}

/** Progress 0..1 of the icon hop, started each time the tab becomes selected. */
@Composable
private fun rememberDockHop(
    selected: Boolean,
    reducedMotion: Boolean,
): Animatable<Float, AnimationVector1D> {
    val hop = remember { Animatable(0f) }
    var wasSelected by remember { mutableStateOf(selected) }
    LaunchedEffect(selected) {
        if (selected && !wasSelected && !reducedMotion) {
            hop.snapTo(0f)
            hop.animateTo(1f, tween(520, easing = LinearEasing))
        }
        wasSelected = selected
    }
    return hop
}

/** Up, a squash on landing, settle: read in the layer only. */
private fun Modifier.dockHop(hop: Animatable<Float, AnimationVector1D>): Modifier =
    graphicsLayer {
        val v = dockHopCurve(hop.value)
        translationY = v * 5.dp.toPx()
        val squash = if (v > 0f) v * .14f else 0f
        scaleX = 1f + squash + (if (v < 0f) -v * .06f else 0f)
        scaleY = 1f - squash + (if (v < 0f) -v * .1f else 0f)
        rotationZ = if (v < 0f) v * -8f else 0f
    }

/** Hop shape over progress 0..1: up (negative) first, a squash on landing, settled at both ends. */
internal fun dockHopCurve(p: Float): Float {
    if (p <= 0f || p >= 1f) return 0f
    val k = 2.2f * Math.PI.toFloat()
    return (-kotlin.math.sin(k * p) * kotlin.math.exp(-3f * p) * 1.7f).coerceIn(-1f, 1f)
}

@Composable
internal fun CountBadge(
    count: Int,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val presentation = CoverTaskBadgePolicy.presentation(count)
    if (!presentation.visible) return
    KireiBadge(
        text = presentation.label,
        colors = colors,
        modifier =
            modifier.height(presentation.heightDp.dp)
                .sizeIn(minWidth = presentation.minWidthDp.dp)
                .clearAndSetSemantics { contentDescription = "${presentation.accessibilityCount} 个封面待处理" },
    )
}

/** A small status light: [ACTIVE] (accent, breathing), [OK] (green), [WARNING] (orange). */
internal enum class KireiStatusDot { ACTIVE, OK, WARNING }

@Composable
internal fun KireiStatusDotView(
    dot: KireiStatusDot,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    sizeDp: Float = 8f,
) {
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val color =
        when (dot) {
            KireiStatusDot.ACTIVE -> colors.accent
            KireiStatusDot.OK -> colors.success
            KireiStatusDot.WARNING -> colors.warning
        }
    val breathing = dot == KireiStatusDot.ACTIVE && !reducedMotion
    val alpha =
        if (breathing) {
            val transition = rememberInfiniteTransition(label = "statusDot")
            transition.animateFloat(
                initialValue = 1f,
                targetValue = .35f,
                animationSpec = infiniteRepeatable(tween(700, easing = LinearEasing), RepeatMode.Reverse),
                label = "statusDotAlpha",
            ).value
        } else {
            1f
        }
    Box(
        modifier.size(sizeDp.dp)
            .graphicsLayer { this.alpha = alpha }
            .drawBehind { drawCircle(color) },
    )
}
