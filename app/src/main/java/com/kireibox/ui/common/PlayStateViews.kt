package com.kireibox.ui.common

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.GamePlayState

// 未玩 / 在玩 / 已通关 as one mark that reads at 10dp: a ring that fills. 未玩 is the empty ring,
// 在玩 the ring half filled (a game under way), 已通关 the filled disc with a tick cut into it.
// Grey, the accent and the page's ink (white on dark, near-black on light): the palette's own
// black / white / grey / purple, and the three differ by shape alone for a colour-blind eye.
// 已通关 is the solid, finished mark, the strongest of the three.

internal fun playStateColor(
    state: GamePlayState,
    colors: KireiColors,
): Color =
    when (state) {
        GamePlayState.UNPLAYED -> colors.tertiary
        GamePlayState.PLAYING -> colors.accent
        GamePlayState.CLEARED -> colors.text
    }

/** The mark alone; [tint] overrides the state's colour (e.g. white on a cover). */
@Composable
internal fun PlayStateGlyph(
    state: GamePlayState,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    size: Dp = 12.dp,
    tint: Color = playStateColor(state, colors),
    /** Ink of the tick on the filled disc. */
    cutout: Color = if (colors.isDark) Color(0xFF0E0F12) else Color.White,
) {
    Canvas(modifier.size(size)) { drawPlayState(state, tint, cutout) }
}

internal fun DrawScope.drawPlayState(
    state: GamePlayState,
    tint: Color,
    cutout: Color,
) {
    val d = size.minDimension
    val stroke = (d * .13f).coerceAtLeast(1f)
    val r = d / 2f - stroke / 2f
    val c = Offset(size.width / 2f, size.height / 2f)
    when (state) {
        GamePlayState.UNPLAYED -> drawCircle(tint, r, c, style = Stroke(stroke))
        GamePlayState.PLAYING -> {
            drawCircle(tint, r, c, style = Stroke(stroke))
            // The right half filled, inset from the ring by a hair so the two read as ring + fill.
            val inner = r - stroke * .9f
            drawArc(tint, -90f, 180f, true, Offset(c.x - inner, c.y - inner), Size(inner * 2, inner * 2))
        }
        GamePlayState.CLEARED -> {
            drawCircle(tint, d / 2f, c)
            val tick =
                Path().apply {
                    moveTo(c.x - d * .21f, c.y + d * .01f)
                    lineTo(c.x - d * .05f, c.y + d * .17f)
                    lineTo(c.x + d * .23f, c.y - d * .15f)
                }
            drawPath(tick, cutout, style = Stroke(d * .13f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

/** Mark and word in the state's colour: "◐ 在玩". */
@Composable
internal fun PlayStateLabel(
    state: GamePlayState,
    colors: KireiColors,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = playStateColor(state, colors),
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        PlayStateGlyph(state, colors, size = 11.dp, tint = color)
        Spacer(Modifier.width(5.dp))
        Text(state.label, color = color, style = style, maxLines = 1)
    }
}

/**
 * The 未玩 / 在玩 / 已通关 marker of a game's sheet: three equal tiles, the chosen one lit in its
 * colour with its mark grown a little. 在玩 is what a played game already is; marking is mostly 已通关.
 */
@Composable
internal fun PlayStatePicker(
    selected: GamePlayState,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    onSelect: (GamePlayState) -> Unit,
) {
    Row(modifier.fillMaxWidth().selectableGroup(), horizontalArrangement = Arrangement.spacedBy(KireiSpacing.xs)) {
        GamePlayState.entries.forEach { state ->
            val on = state == selected
            val tint = playStateColor(state, colors)
            val fill by animateColorAsState(if (on) tint.copy(alpha = if (colors.isDark) .16f else .12f) else colors.surface3, tween(220), label = "play-state-fill")
            val edge by animateColorAsState(if (on) tint.copy(alpha = .55f) else Color.Transparent, tween(220), label = "play-state-edge")
            val ink by animateColorAsState(if (on) tint else colors.secondary, tween(220), label = "play-state-ink")
            val grow by animateFloatAsState(if (on) 1f else 0f, tween(260), label = "play-state-grow")
            Column(
                Modifier
                    .weight(1f)
                    .background(fill, KireiShapes.md)
                    .border(1.dp, edge, KireiShapes.md)
                    .selectable(on, role = Role.RadioButton) { onSelect(state) }
                    .padding(vertical = KireiSpacing.sm),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PlayStateGlyph(state, colors, size = (18 + 4 * grow).dp, tint = if (on) tint else colors.secondary)
                Spacer(Modifier.height(6.dp))
                Text(state.label, color = ink, style = AppleTypography.labelLarge.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium), maxLines = 1)
            }
        }
    }
}

/** Padding the picker sits in inside a sheet group. */
internal val PlayStatePickerPadding = Modifier.padding(horizontal = KireiSpacing.groupInner, vertical = KireiSpacing.sm)
