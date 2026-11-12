package com.kireibox.ui.interaction

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.kireiE3Shadow

// 捏合缩放: pinch the shelf to change how many covers fit a row, one level per pinch. The grid zooms
// with the fingers toward the next level's card size; release past 40% to switch, and the new layout
// takes over at exactly the size the old one reached.

/**
 * Two-finger pinch on a scrolling container. One finger is left alone (the list scrolls); as soon as
 * a second finger lands, the gesture owns every change until both are up.
 */
internal fun Modifier.kireiPinch(
    enabled: Boolean,
    onPinch: (scale: Float, centroid: Offset) -> Unit,
    onPinchEnd: (scale: Float) -> Unit,
): Modifier =
    if (!enabled) {
        this
    } else {
        pointerInput(Unit) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                var scale = 1f
                var pinching = false
                var active = true
                while (active) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    val pressed = event.changes.count { it.pressed }
                    if (pressed >= 2) {
                        pinching = true
                        scale *= event.calculateZoom()
                        onPinch(scale, event.calculateCentroid(useCurrent = true))
                    }
                    if (pinching) event.changes.forEach { it.consume() }
                    active = pressed > 0
                }
                if (pinching) onPinchEnd(scale)
            }
        }
    }

/**
 * One pinch, one level (the photo-grid model of Google Photos / iOS Photos). Spreading the fingers
 * heads for one column fewer, pinching for one more; [progress] is how far the cards have grown or
 * shrunk toward their size at that level, where the grid's live [visualScale] stops (with a little
 * rubber band past it). Release past [COMMIT] switches, otherwise it springs back. The label and the
 * switch both read this one value, so what the pill says is what the shelf becomes.
 */
internal data class PinchMorph(
    val columns: Int,
    val target: Int,
    val progress: Float,
    val visualScale: Float,
) {
    val commit: Boolean get() = target != columns && progress >= COMMIT

    /** Card width at [target] over card width now: the zoom at which both layouts match. */
    val ratio: Float get() = columns.toFloat() / target

    companion object {
        const val COMMIT = .4f
        private const val RUBBER = .15f

        fun of(
            columns: Int,
            scale: Float,
            minColumns: Int,
            maxColumns: Int,
        ): PinchMorph {
            val spreading = scale >= 1f
            val target = if (spreading) (columns - 1).coerceAtLeast(minColumns) else (columns + 1).coerceAtMost(maxColumns)
            if (target == columns) {
                // Already at the end of the range: a short rubber band, nothing to switch to.
                return PinchMorph(columns, columns, 0f, 1f + (scale - 1f) * RUBBER)
            }
            val ratio = columns.toFloat() / target
            val progress = ((scale - 1f) / (ratio - 1f)).coerceIn(0f, 1f)
            val visual =
                when {
                    spreading && scale > ratio -> ratio + (scale - ratio) * RUBBER
                    !spreading && scale < ratio -> ratio - (ratio - scale) * RUBBER
                    else -> scale
                }
            return PinchMorph(columns, target, progress, visual)
        }
    }
}

/** The user's column offset over the layout's own count, kept across launches. */
internal object LibraryDensityStore {
    private const val PREFS = "kirei_ui"
    private const val KEY = "library_column_offset"
    const val MIN_COLUMNS = 2
    const val MAX_EXTRA = 4

    fun load(context: Context): Int = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY, 0)

    fun save(
        context: Context,
        offset: Int,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY, offset).apply()
    }

    /** Columns for a [base] layout count and the stored [offset], kept within 2..base+4. */
    fun columns(
        base: Int,
        offset: Int,
    ): Int = (base + offset).coerceIn(MIN_COLUMNS, base + MAX_EXTRA)
}

/**
 * Small pill at the top while pinching: the current count, and once the release would switch,
 * the count it switches to (accent) — the same [PinchMorph] the release reads.
 */
@Composable
internal fun PinchLevelPill(
    morph: PinchMorph?,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val shown by animateFloatAsState(if (morph != null) 1f else 0f, tween(160), label = "pinchPill")
    var last by remember { mutableStateOf(morph) }
    if (morph != null) last = morph
    val m = last ?: return
    if (shown == 0f) return
    val commit = morph?.commit == true
    Text(
        if (commit) "松手切换为 ${m.target} 列" else "${m.columns} 列",
        color = if (commit) colors.onAccent else colors.text,
        style = AppleTypography.labelLarge,
        modifier =
            modifier.graphicsLayer { alpha = shown }
                .kireiE3Shadow(KireiShapes.full, colors.isDark)
                .background(if (commit) colors.accent else colors.surfaceOverlay, KireiShapes.full)
                .border(KireiElevation.strokeWidth, colors.strokeStrong, KireiShapes.full)
                .padding(horizontal = KireiSpacing.md, vertical = KireiSpacing.xs),
    )
}
