package com.kireibox.ui.interaction

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.kireiE3Shadow

// 捏合缩放: pinch the shelf and the columns follow live, like a photo grid. Each time the fingers
// cross halfway to the next level the grid reflows right there (cards spring to their new places),
// and the zoom is rebased so the cards keep the size they had under the fingers.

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
 * Live columns for a pinch that started at [start] columns. The continuous count under the fingers is
 * `start / scale`; the grid switches a level once it is more than half a column (plus [HYSTERESIS], so
 * it never flickers at the boundary) away from [columns]. [zoom] is the grid's live scale at the
 * current level, chosen so a card is exactly as wide as the fingers have stretched it.
 */
internal object PinchLive {
    const val HYSTERESIS = .12f
    private const val RUBBER = .18f
    private const val MIN_ZOOM = .05f

    fun step(
        columns: Int,
        start: Int,
        scale: Float,
        minColumns: Int,
        maxColumns: Int,
    ): Int {
        val wanted = start / scale.coerceAtLeast(.05f)
        var n = columns.coerceIn(minColumns, maxColumns)
        while (n > minColumns && wanted < n - .5f - HYSTERESIS) n--
        while (n < maxColumns && wanted > n + .5f + HYSTERESIS) n++
        return n
    }

    /**
     * Where the top of the anchor card's row goes in the new layout so the card keeps its apparent
     * place under the fingers. The grid is drawn zoomed about the fingers' centroid ([centroidY]), so
     * a layout position `y` shows at `centroid + zoom * (y - centroid)`. A reflow swaps [zoomBefore]
     * for [zoomAfter] (the card keeps its apparent size, see [zoom]); placing the row at
     * `centroid + (top - centroid) * zoomBefore / zoomAfter` keeps its apparent top where it was too.
     */
    fun anchoredTop(
        top: Float,
        centroidY: Float,
        zoomBefore: Float,
        zoomAfter: Float,
    ): Float = centroidY + (top - centroidY) * zoomBefore / zoomAfter.coerceAtLeast(MIN_ZOOM)

    fun zoom(
        columns: Int,
        start: Int,
        scale: Float,
        minColumns: Int,
        maxColumns: Int,
    ): Float {
        val raw = scale * columns / start
        return when {
            // At the ends of the range there is nothing to switch to: only a short rubber band.
            columns <= minColumns && raw > 1f -> 1f + (raw - 1f) * RUBBER
            columns >= maxColumns && raw < 1f -> 1f - (1f - raw) * RUBBER
            else -> raw
        }
    }
}

/** The user's column count for each layout (keyed by the layout's own count), kept across launches. */
internal object LibraryDensityStore {
    private const val PREFS = "kirei_ui"
    private const val KEY_PREFIX = "library_columns_for_"
    const val MIN_COLUMNS = 2
    const val MAX_EXTRA = 3

    fun load(
        context: Context,
        base: Int,
    ): Int = columns(base, context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_PREFIX + base, base))

    fun save(
        context: Context,
        base: Int,
        columns: Int,
    ) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_PREFIX + base, columns).apply()
    }

    fun maxColumns(base: Int): Int = base + MAX_EXTRA

    /** A stored count kept within 2..base+3. */
    fun columns(
        base: Int,
        stored: Int,
    ): Int = stored.coerceIn(MIN_COLUMNS, maxColumns(base))
}

/** Small pill at the top while pinching: the live count, accented once it differs from where the pinch began. */
@Composable
internal fun PinchLevelPill(
    columns: Int?,
    changed: Boolean,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val shown by animateFloatAsState(if (columns != null) 1f else 0f, tween(160), label = "pinchPill")
    var last by remember { mutableStateOf(columns) }
    if (columns != null) last = columns
    val n = last ?: return
    if (shown == 0f) return
    val accent by animateFloatAsState(if (changed) 1f else 0f, tween(140), label = "pinchPillAccent")
    // A small pop each time the count changes.
    val pop = remember { Animatable(1f) }
    LaunchedEffect(n) {
        pop.snapTo(1.12f)
        pop.animateTo(1f, spring(dampingRatio = .5f, stiffness = 600f))
    }
    Text(
        "$n 列",
        color = lerp(colors.text, colors.onAccent, accent),
        style = AppleTypography.labelLarge,
        modifier =
            modifier.graphicsLayer {
                alpha = shown
                scaleX = pop.value
                scaleY = pop.value
            }
                .kireiE3Shadow(KireiShapes.full, colors.isDark)
                .background(lerp(colors.surfaceOverlay, colors.accent, accent), KireiShapes.full)
                .border(KireiElevation.strokeWidth, colors.strokeStrong, KireiShapes.full)
                .padding(horizontal = KireiSpacing.md, vertical = KireiSpacing.xs),
    )
}
