package com.kireibox.ui.interaction

import android.content.Context
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlin.math.ln
import kotlin.math.roundToInt

// 捏合缩放: pinch the shelf to choose how many covers fit a row. The grid follows the fingers as a
// live zoom; on release it snaps to the nearest column count and the cards glide to their new places.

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

/** Column steps for a pinch: spreading the fingers by 30% removes a column, pinching 30% adds one. */
internal fun pinchColumnDelta(scale: Float): Int = -(ln(scale.coerceIn(.2f, 5f)) / ln(PINCH_STEP)).roundToInt()

private const val PINCH_STEP = 1.3f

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
