package com.kireibox.ui.guide

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateRectAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.MotionMode
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.GlassSurface
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonSize
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiGlassRole
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.LocalResolvedMotionMode
import dev.chrisbanes.haze.HazeState
import kotlin.math.min

// What the first-run tour looks like: a scrim over the app with a lit hole around the control the
// step is about, and a card at the bottom with the step's demo, text, progress dots, 不看了 and 下一步.

/** Room the card keeps from the screen: [bottom] is the clearance above the dock or the gesture area. */
internal class TourInsets(val bottom: Dp)

/**
 * The tour over the shell. It takes every touch, so nothing underneath is hit by accident. While
 * [visible] is false — a dialog or page of the app's own is up — it steps aside, keeping its place,
 * and the touches and the back key are the app's again.
 */
@Composable
internal fun AppTourOverlay(
    tour: TourState,
    targets: TourTargets,
    appearance: TourAppearance,
    visible: Boolean,
    actions: TourActions,
) {
    val step = tour.step.takeIf { visible }
    // The layer keeps its content while it fades out.
    var shown by remember { mutableStateOf(step) }
    if (step != null) shown = step
    val reduced = LocalResolvedMotionMode.current == MotionMode.REDUCED
    // Back is one step back; on the first step there is nowhere to go, so it leaves the tour.
    BackHandler(enabled = step != null) { if (tour.canGoBack) actions.onBack() else actions.onSkip() }
    AnimatedVisibility(
        visible = step != null,
        enter = fadeIn(tween(if (reduced) 0 else 220)),
        exit = fadeOut(tween(if (reduced) 0 else 180)),
    ) {
        shown?.let { current ->
            TourLayer(TourFrame(current, tour.position, tour.steps.size), targets, appearance, actions)
        }
    }
}

/** Colors, glass and the room around the card: what the tour borrows from the shell. */
internal class TourAppearance(
    val colors: KireiColors,
    val haze: HazeState?,
    val insets: TourInsets,
)

private class TourFrame(
    val step: TourStep,
    val position: Int,
    val count: Int,
) {
    val first get() = position == 0
    val last get() = position == count - 1
}

internal class TourActions(
    val onNext: () -> Unit,
    val onBack: () -> Unit,
    val onSkip: () -> Unit,
)

@Composable
private fun TourLayer(
    frame: TourFrame,
    targets: TourTargets,
    appearance: TourAppearance,
    actions: TourActions,
) {
    val reduced = LocalResolvedMotionMode.current == MotionMode.REDUCED
    // The layer's own corner in window coordinates: targets are reported in the window's.
    var origin by remember { mutableStateOf(Offset.Zero) }
    val hole = frame.step.target?.let(targets::bounds)?.translate(-origin.x, -origin.y)
    BoxWithConstraints(
        Modifier.fillMaxSize()
            .onGloballyPositioned { origin = it.positionInRoot() }
            .pointerInput(Unit) { detectTapGestures { } },
    ) {
        // Wide windows (landscape, tablets) keep the card in the bottom corner: what a step lights is
        // mostly left-aligned and wide, and a card in the middle would sit right on top of it.
        val corner = if (maxWidth >= WIDE_WINDOW) Alignment.BottomEnd else Alignment.BottomCenter
        TourScrim(hole, appearance.colors.accent, reduced)
        Crossfade(frame, animationSpec = tween(if (reduced) 0 else 180), label = "tourCard") { current ->
            Box(
                Modifier.fillMaxSize().padding(start = CardGutter, end = CardGutter, bottom = appearance.insets.bottom),
                contentAlignment = corner,
            ) {
                TourCard(current, appearance, actions)
            }
        }
    }
}

/** The dimmed screen with a soft hole around [hole] (window-local), ringed in the accent. */
@Composable
private fun TourScrim(
    hole: Rect?,
    accent: Color,
    reduced: Boolean,
) {
    // The hole fades out where it was when a step has nothing to point at.
    var last by remember { mutableStateOf(hole) }
    if (hole != null) last = hole
    val glide = if (reduced) tween<Float>(0) else tween(240)
    val alpha by animateFloatAsState(if (hole != null) 1f else 0f, glide, label = "tourHoleAlpha")
    val frame by animateRectAsState(last ?: Rect.Zero, if (reduced) tween(0) else spring(stiffness = 220f), label = "tourHole")
    val pulse by rememberInfiniteTransition(label = "tourRing")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(RING_MS, easing = LinearEasing), RepeatMode.Restart), label = "tourRingT")
    Canvas(Modifier.fillMaxSize().graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }) {
        drawRect(Color.Black.copy(alpha = SCRIM_ALPHA))
        if (alpha <= 0f) return@Canvas
        val lit = frame.inflate(HOLE_PAD.toPx())
        val radius = CornerRadius(min(min(lit.width, lit.height) / 2f, HOLE_RADIUS.toPx()))
        drawRoundRect(Color.Black.copy(alpha = alpha), lit.topLeft, lit.size, radius, blendMode = BlendMode.DstOut)
        drawRoundRect(accent.copy(alpha = .9f * alpha), lit.topLeft, lit.size, radius, style = Stroke(1.5.dp.toPx()))
        // A ring that opens out of the hole and fades: look here.
        val grow = if (reduced) 0f else pulse * RING_GROW.toPx()
        if (grow > 0f) {
            val outer = lit.inflate(grow)
            drawRoundRect(accent.copy(alpha = .6f * alpha * (1f - pulse)), outer.topLeft, outer.size, CornerRadius(radius.x + grow), style = Stroke(1.5.dp.toPx()))
        }
    }
}

@Composable
private fun TourCard(
    frame: TourFrame,
    appearance: TourAppearance,
    actions: TourActions,
) {
    val colors = appearance.colors
    val step = frame.step
    GlassSurface(
        colors,
        appearance.haze,
        Modifier.widthIn(max = CardMaxWidth).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        KireiShapes.lg,
        KireiGlassRole.NOTICE,
    ) {
        Column(Modifier.padding(KireiSpacing.md)) {
            Text("第 ${frame.position + 1} 步 · 共 ${frame.count} 步", color = colors.accent, style = AppleTypography.labelMedium)
            Row(Modifier.padding(top = KireiSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
                TipDemoView(step.demo, colors)
                Column(Modifier.weight(1f).padding(start = KireiSpacing.md)) {
                    Text(step.title, color = colors.text, style = AppleTypography.bodyMediumEmphasis)
                    Text(step.body, color = colors.secondary, style = AppleTypography.bodySmall, modifier = Modifier.padding(top = KireiSpacing.xxs))
                }
            }
            TourButtons(frame, colors, actions)
        }
    }
}

/**
 * 不看了 at the left, the progress dots after it, 上一步 and 下一步 at the right. The first step has
 * nothing to go back to and the last has nothing to leave. (Not worded 跳过: ad-skipping helpers such as
 * 李跳跳 tap any 跳过 on screen in the first seconds after launch, which closed the tour for people
 * who had it on.)
 */
@Composable
private fun TourButtons(
    frame: TourFrame,
    colors: KireiColors,
    actions: TourActions,
) {
    Row(Modifier.fillMaxWidth().padding(top = KireiSpacing.xs), verticalAlignment = Alignment.CenterVertically) {
        if (!frame.last) {
            KireiButton(
                "不看了",
                colors,
                options = KireiButtonOptions(style = KireiButtonStyle.PLAIN, size = KireiButtonSize.MEDIUM),
                onClick = actions.onSkip,
            )
        }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { TourDots(frame.position, frame.count, colors) }
        if (!frame.first) {
            KireiButton(
                "上一步",
                colors,
                options = KireiButtonOptions(style = KireiButtonStyle.PLAIN, size = KireiButtonSize.MEDIUM),
                onClick = actions.onBack,
            )
        }
        KireiButton(
            if (frame.last) "完成" else "下一步",
            colors,
            options = KireiButtonOptions(style = KireiButtonStyle.PRIMARY, size = KireiButtonSize.MEDIUM),
            onClick = actions.onNext,
        )
    }
}

/** One dot per step; the one the tour is on stretches into a pill. */
@Composable
private fun TourDots(
    position: Int,
    count: Int,
    colors: KireiColors,
) {
    val reduced = LocalResolvedMotionMode.current == MotionMode.REDUCED
    Row(
        Modifier.clearAndSetSemantics { },
        horizontalArrangement = Arrangement.spacedBy(DOT_GAP),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        repeat(count) { i ->
            val current = i == position
            val width by animateDpAsState(if (current) PILL_WIDTH else DOT, if (reduced) tween(0) else tween(200), label = "tourDot")
            Box(
                Modifier.size(width, DOT).clip(CircleShape)
                    .background(if (current) colors.accent else colors.tertiary.copy(alpha = .4f)),
            )
        }
    }
}

private val CardGutter = 16.dp
private val CardMaxWidth = 420.dp
private val WIDE_WINDOW = 600.dp
private val HOLE_PAD = 6.dp
private val HOLE_RADIUS = 20.dp
private val RING_GROW = 10.dp
private val DOT = 6.dp
private val PILL_WIDTH = 18.dp
private val DOT_GAP = 5.dp
private const val SCRIM_ALPHA = .62f
private const val RING_MS = 1_500
