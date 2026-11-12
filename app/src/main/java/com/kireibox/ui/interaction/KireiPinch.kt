package com.kireibox.ui.interaction

import android.content.Context
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.kireiE3Shadow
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

/**
 * While pinching: a glass card showing the shelf to come — one mini column per column, filling in
 * or dropping out as the fingers move — and the count beneath. Spread = bigger covers, pinch = more.
 */
@Composable
internal fun PinchColumnsIndicator(
    visible: Boolean,
    columns: Int,
    maxColumns: Int,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val shown by animateFloatAsState(if (visible) 1f else 0f, tween(if (visible) 140 else 220), label = "pinchIndicator")
    if (shown == 0f) return
    Column(
        modifier
            .graphicsLayer {
                alpha = shown
                val s = .9f + .1f * shown
                scaleX = s
                scaleY = s
            }
            .kireiE3Shadow(KireiShapes.xl, colors.isDark)
            .background(colors.surfaceOverlay, KireiShapes.xl)
            .border(KireiElevation.strokeWidth, colors.strokeStrong, KireiShapes.xl)
            .padding(horizontal = KireiSpacing.lg, vertical = KireiSpacing.md),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        // Fixed-width stage: the mini columns share it, so fewer columns look wider (bigger covers).
        Row(
            Modifier.width(StageWidth).height(StageHeight),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (i in 0 until maxColumns) {
                val on by animateFloatAsState(if (i < columns) 1f else 0f, spring(dampingRatio = .75f, stiffness = 420f), label = "pinchColumn")
                if (on > .001f) {
                    Box(
                        Modifier.weight(on.coerceAtLeast(.001f)).fillMaxHeight().graphicsLayer { alpha = on }
                            .background(colors.accent, KireiShapes.xs),
                    )
                }
            }
        }
        Text(
            "$columns 列",
            color = colors.text,
            style = AppleTypography.headlineMedium,
            modifier = Modifier.padding(top = KireiSpacing.xs),
        )
        Text("张开放大封面 · 捏合显示更多", color = colors.secondary, style = AppleTypography.labelMedium)
    }
}

private val StageWidth = 168.dp
private val StageHeight = 56.dp
