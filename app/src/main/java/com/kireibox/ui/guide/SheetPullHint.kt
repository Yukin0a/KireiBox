@file:Suppress("MatchingDeclarationName")

package com.kireibox.ui.guide

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

// First-use hint of the bottom sheets: the first sheet with more to show than its half-screen peek
// gives its top edge two small lifts with a 「上拉展开整页」 pill above it, then never again.

/**
 * The sheet's top edge as the hint sees it: [top] animates it (px from the window top), [peekTop]
 * is where it rests at the peek, and [busy] says the user already has a hand on it.
 */
internal class SheetEdge(
    val top: Animatable<Float, AnimationVector1D>,
    val peekTop: () -> Float,
    val busy: () -> Boolean,
)

/**
 * Hints, once, that the sheet can be pulled up: [overflowing] says its content is taller than the
 * peek (otherwise there is nothing more to pull up for). Does nothing where there are no tips.
 */
@Composable
internal fun SheetPullHint(
    edge: SheetEdge,
    overflowing: Boolean,
    colors: KireiColors,
) {
    val tips = LocalFeatureTips.current
    val hint = remember { Animatable(0f) }
    val nudgePx = with(LocalDensity.current) { NUDGE.toPx() }
    LaunchedEffect(overflowing) {
        if (overflowing && tips != null) playSheetPullHint(tips, edge, nudgePx, hint)
    }
    SheetPullHintPill(hint = { hint.value }, top = { edge.top.value }, colors = colors)
}

/**
 * Plays the hint on a sheet resting at its peek. Does nothing once seen, when tips are off, or when
 * the user has already taken hold of the sheet. Counts as shown the moment it starts.
 */
private suspend fun playSheetPullHint(
    tips: FeatureTipState,
    edge: SheetEdge,
    nudgePx: Float,
    hint: Animatable<Float, AnimationVector1D>,
) {
    if (!tips.enabled || tips.isSeen(FeatureTip.SHEET_PULL)) return
    // The sheet has risen to its peek by now; a hand on it means the user already knows.
    delay(SETTLE_MS)
    if (edge.busy() || abs(edge.top.value - edge.peekTop()) > REST_TOLERANCE_PX) return
    tips.complete(FeatureTip.SHEET_PULL)
    try {
        hint.animateTo(1f, tween(160))
        repeat(NUDGES) {
            val rest = edge.peekTop()
            edge.top.animateTo(rest - nudgePx, spring(dampingRatio = .6f, stiffness = 300f))
            edge.top.animateTo(rest, spring(dampingRatio = .8f, stiffness = 380f))
        }
        delay(HOLD_MS)
    } finally {
        // A drag cancels the lifts halfway; the pill still fades out properly.
        withContext(NonCancellable) { hint.animateTo(0f, tween(220)) }
    }
}

/** The pill above the sheet's top edge; [hint] is its opacity 0..1 and [top] the edge's y in px. */
@Composable
private fun SheetPullHintPill(
    hint: () -> Float,
    top: () -> Float,
    colors: KireiColors,
) {
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.align(Alignment.TopCenter)
                .graphicsLayer {
                    alpha = hint()
                    translationY = top() - size.height - PILL_GAP.toPx()
                }
                .background(colors.surfaceOverlay, KireiShapes.full)
                .border(KireiElevation.strokeWidth, colors.strokeStrong, KireiShapes.full)
                .padding(start = KireiSpacing.xs, end = KireiSpacing.sm, top = KireiSpacing.xxs, bottom = KireiSpacing.xxs)
                .clearAndSetSemantics { },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = null, tint = colors.accent, modifier = Modifier.size(18.dp))
            Text("上拉展开整页", color = colors.text, style = AppleTypography.labelMedium)
        }
    }
}

private const val SETTLE_MS = 900L
private const val HOLD_MS = 700L
private const val NUDGES = 2
private const val REST_TOLERANCE_PX = 3f

/** How far the hint lifts the sheet's top edge. */
private val NUDGE = 28.dp
private val PILL_GAP = 10.dp
