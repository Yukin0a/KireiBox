package com.kireibox.ui.guide

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.kireibox.data.MotionMode
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.LocalResolvedMotionMode
import kotlinx.coroutines.delay
import kotlin.math.abs

// The looping demos of the first-use tips: one small drawn scene per gesture, a fingertip showing
// what to do and the interface answering it. Drawn with the app's own tokens, no pictures, so they
// match every theme; under reduced motion they step between two still frames, start and end.

/** Which scene a tip plays. */
internal enum class TipDemo { GRID_PINCH, SHELF_PINCH, DOCK_SCRUB, SHEET_PULL, GAME_MENU, ADD_GAME, HOME_SWIPE, CLOUD_SYNC }

internal val TipDemoSize = DpSize(112.dp, 88.dp)

private const val LOOP_MS = 3_600

/** The loop positions the stepped (精简) demo holds: the fingers just down, and the gesture done. */
private const val START_FRAME = .13f
private const val END_FRAME = .5f
private const val STEP_MS = 1_500L

@Composable
internal fun TipDemoView(
    demo: TipDemo,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val reduced = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val loop = rememberInfiniteTransition(label = "tipDemo")
    // A State read only while drawing: the loop never recomposes the card.
    val progress = loop.animateFloat(0f, 1f, infiniteRepeatable(tween(LOOP_MS, easing = LinearEasing), RepeatMode.Restart), label = "tipDemoT")
    // 精简 keeps nothing travelling: the demo steps between where the gesture starts and where it ends.
    var atEnd by remember { mutableStateOf(true) }
    LaunchedEffect(reduced) {
        while (reduced) {
            delay(STEP_MS)
            atEnd = !atEnd
        }
    }
    val palette = remember(colors) { DemoPalette(colors) }
    val measurer = rememberTextMeasurer()
    Canvas(modifier.size(TipDemoSize).clip(KireiShapes.md).background(colors.surface3).clearAndSetSemantics { }) {
        val t = if (reduced) (if (atEnd) END_FRAME else START_FRAME) else progress.value
        val scene = Scene(this, palette, measurer, t)
        when (demo) {
            TipDemo.GRID_PINCH -> scene.gridPinch()
            TipDemo.SHELF_PINCH -> scene.shelfPinch()
            TipDemo.DOCK_SCRUB -> scene.dockScrub()
            TipDemo.SHEET_PULL -> scene.sheetPull()
            TipDemo.GAME_MENU -> scene.gameMenu()
            TipDemo.ADD_GAME -> scene.addGame()
            TipDemo.HOME_SWIPE -> scene.homeSwipe()
            TipDemo.CLOUD_SYNC -> scene.cloudSync()
        }
    }
}

internal class DemoPalette(colors: KireiColors) {
    val card = colors.tertiary.copy(alpha = .30f)
    val cardStrong = colors.tertiary.copy(alpha = .55f)
    val accent = colors.accent
    val accentSoft = colors.accentContainer
    val finger = if (colors.isDark) Color.White else colors.text
    val surface = colors.surfaceOverlay
    val edge = colors.strokeStrong
    val text = colors.secondary
}

/** One frame of a demo: the canvas, the colors and the loop position [t] (0..1). */
internal class Scene(
    val draw: DrawScope,
    val p: DemoPalette,
    val measurer: TextMeasurer,
    val t: Float,
) {
    val w get() = draw.size.width
    val h get() = draw.size.height

    /** dp → px. */
    fun d(v: Float) = v * draw.density

    /** A moving fingertip: a soft disc with an accent ring that shrinks a little while pressed. */
    fun finger(
        at: Offset,
        alpha: Float,
        press: Float = 0f,
    ) {
        if (alpha <= 0f) return
        val r = d(FINGER_R) * (1f - .12f * press)
        draw.drawCircle(p.finger.copy(alpha = .30f * alpha), r, at)
        draw.drawCircle(p.accent.copy(alpha = .9f * alpha), r, at, style = Stroke(d(1.6f)))
    }

    fun roundRect(
        topLeft: Offset,
        size: Size,
        color: Color,
        radius: Float,
        alpha: Float = 1f,
    ) {
        if (alpha <= 0f || size.width <= 0f || size.height <= 0f) return
        draw.drawRoundRect(color.copy(alpha = color.alpha * alpha), topLeft, size, CornerRadius(radius))
    }

    /** Two fingers on a diagonal around the middle, [spread] dp apart, pressed for as long as [alpha] shows. */
    fun pinchFingers(
        spread: Float,
        alpha: Float,
    ) {
        val half = d(spread) / 2f * DIAGONAL
        val c = Offset(w / 2f, h / 2f)
        finger(c + Offset(-half, half), alpha, press = 1f)
        finger(c + Offset(half, -half), alpha, press = 1f)
    }

    /**
     * The shared pinch timeline: [fade] is how visible the fingers are, [m] runs 0 → 1 as they come
     * together and back to 0 as they open again.
     */
    fun pinch(block: (fade: Float, m: Float) -> Unit) {
        val fade = smooth(t, 0f, .1f) * (1f - smooth(t, .9f, 1f))
        val m = smooth(t, .14f, .44f) - smooth(t, .58f, .88f)
        block(fade, m)
    }

    /** A grid of [cols] × [rows] cards filling the width, zoomed about the middle by [zoom]. */
    fun cardGrid(
        cols: Int,
        rows: Int,
        zoom: Float,
        alpha: Float,
        aspect: Float = CARD_ASPECT,
    ) {
        if (alpha <= 0f) return
        val gap = d(5f)
        val cw = (w - gap * (cols + 1)) / cols
        val ch = cw * aspect
        val totalH = rows * ch + (rows - 1) * gap
        draw.scale(zoom, Offset(w / 2f, h / 2f)) {
            for (r in 0 until rows) {
                for (c in 0 until cols) {
                    val tl = Offset(gap + c * (cw + gap), (h - totalH) / 2f + r * (ch + gap))
                    val strong = r == 0 && c == 0
                    roundRect(tl, Size(cw, ch), if (strong) p.accentSoft else p.card, cw * .14f, alpha)
                }
            }
        }
    }

    /** The grid width a layout of [cols] columns gives its cards, to keep the zoom continuous. */
    fun cardWidth(cols: Int) = (w - d(5f) * (cols + 1)) / cols

    /** A small count chip at the top: [text] fading in and out with [alpha]. */
    fun chip(
        text: String,
        alpha: Float,
    ) {
        if (alpha <= 0f) return
        val layout = measurer.measure(text, TextStyle(fontSize = 10.sp, fontWeight = FontWeight.SemiBold, color = p.text.copy(alpha = alpha)))
        val padX = d(7f)
        val padY = d(2.5f)
        val size = Size(layout.size.width + padX * 2, layout.size.height + padY * 2)
        val tl = Offset((w - size.width) / 2f, d(6f))
        roundRect(tl, size, p.surface, size.height / 2f, alpha)
        draw.drawRoundRect(p.edge.copy(alpha = p.edge.alpha * alpha), tl, size, CornerRadius(size.height / 2f), style = Stroke(d(.8f)))
        draw.drawText(layout, topLeft = tl + Offset(padX, padY))
    }

    // —— 游戏库：双指捏合改列数 ——

    fun gridPinch() =
        pinch { fade, m ->
            val to = smooth(m, .4f, .6f)
            val zoomA = lerp(1f, cardWidth(3) / cardWidth(2), m)
            val zoomB = lerp(cardWidth(2) / cardWidth(3), 1f, m)
            cardGrid(2, 3, zoomA, 1f - to)
            cardGrid(3, 3, zoomB, to)
            chip("2 列", 1f - to)
            chip("3 列", to)
            pinchFingers(spread = lerp(36f, 16f, m), alpha = fade)
        }

    // —— 书架：双指捏合看全部书目 ——

    fun shelfPinch() =
        pinch { fade, m ->
            val to = smooth(m, .4f, .6f)
            val zoomA = lerp(1f, .62f, m)
            val zoomB = lerp(1.6f, 1f, m)
            shelf(zoomA, 1f - to)
            cardGrid(4, 2, zoomB, to, aspect = 1.35f)
            pinchFingers(spread = lerp(36f, 16f, m), alpha = fade)
        }

    private fun shelf(
        zoom: Float,
        alpha: Float,
    ) {
        if (alpha <= 0f) return
        val heights = floatArrayOf(40f, 52f, 68f, 52f, 40f)
        val bookW = d(15f)
        val gap = d(4f)
        val base = h * .76f
        val left = (w - (bookW * heights.size + gap * (heights.size - 1))) / 2f
        draw.scale(zoom, Offset(w / 2f, h / 2f)) {
            heights.forEachIndexed { i, bookH ->
                val x = left + i * (bookW + gap)
                val centre = i == heights.size / 2
                roundRect(Offset(x, base - d(bookH)), Size(bookW, d(bookH)), if (centre) p.accentSoft else p.cardStrong, d(2.5f), alpha)
            }
            roundRect(Offset(d(10f), base + d(2f)), Size(w - d(20f), d(3f)), p.cardStrong, d(1.5f), alpha)
        }
    }

    // —— Dock：左右拖动切换页面 ——

    fun dockScrub() {
        val fade = smooth(t, 0f, .1f) * (1f - smooth(t, .88f, 1f))
        val slot = 2f * smooth(t, .16f, .5f) - smooth(t, .62f, .84f)
        val dockW = d(88f)
        val dockH = d(26f)
        val dockTl = Offset((w - dockW) / 2f, h - dockH - d(8f))
        val slotX = { s: Float -> dockTl.x + dockW * (1f / 6f + s / 3f) }
        // The page above follows the slot under the finger: a hero, a grid, a list.
        for (i in 0..2) page(i, (1f - abs(slot - i)).coerceAtLeast(0f), dockW)
        roundRect(dockTl, Size(dockW, dockH), p.surface, dockH / 2f)
        draw.drawRoundRect(p.edge, dockTl, Size(dockW, dockH), CornerRadius(dockH / 2f), style = Stroke(d(.8f)))
        val cy = dockTl.y + dockH / 2f
        val capW = d(26f)
        roundRect(Offset(slotX(slot) - capW / 2f, cy - d(9.5f)), Size(capW, d(19f)), p.accentSoft, d(9.5f))
        for (i in 0..2) {
            val near = (1f - abs(slot - i)).coerceAtLeast(0f)
            draw.drawCircle(if (near > .5f) p.accent else p.cardStrong, d(4f), Offset(slotX(i.toFloat()), cy))
        }
        finger(Offset(slotX(slot), cy), fade, press = 1f)
    }

    private fun page(
        index: Int,
        alpha: Float,
        dockW: Float,
    ) {
        if (alpha <= 0f) return
        val left = (w - dockW) / 2f
        val top = d(10f)
        when (index) {
            0 -> roundRect(Offset(left, top), Size(dockW, d(34f)), p.accentSoft, d(6f), alpha)
            1 ->
                for (i in 0..3) {
                    val x = left + (i % 2) * (dockW / 2f + d(2f))
                    val y = top + (i / 2) * d(18f)
                    roundRect(Offset(x, y), Size(dockW / 2f - d(2f), d(16f)), p.card, d(4f), alpha)
                }
            else ->
                for (i in 0..2) {
                    roundRect(Offset(left, top + i * d(12f)), Size(dockW * (if (i == 1) .7f else .9f), d(8f)), p.card, d(4f), alpha)
                }
        }
    }

    // —— 弹窗：上拉成整页 ——

    fun sheetPull() {
        val fade = smooth(t, 0f, .1f) * (1f - smooth(t, .9f, 1f))
        val e = smooth(t, .16f, .5f) - smooth(t, .64f, .9f)
        val halfTop = h * .5f
        val top = lerp(halfTop, 0f, e)
        val inset = d(8f) * (1f - e)
        val radius = d(10f) * (1f - e)
        for (i in 0..2) roundRect(Offset(d(12f), d(8f) + i * d(12f)), Size(w - d(24f), d(6f)), p.card, d(3f))
        val tl = Offset(inset, top)
        val size = Size(w - inset * 2f, h - top + radius)
        roundRect(tl, size, p.surface, radius)
        draw.drawRoundRect(p.edge, tl, size, CornerRadius(radius), style = Stroke(d(.8f)))
        roundRect(Offset((w - d(20f)) / 2f, top + d(5f)), Size(d(20f), d(3f)), p.cardStrong, d(1.5f))
        for (i in 0..2) roundRect(Offset(inset + d(10f), top + d(16f) + i * d(13f)), Size((w - inset * 2f) * (if (i == 1) .55f else .8f), d(7f)), p.card, d(3.5f))
        finger(Offset(w / 2f, top + d(7f)), fade, press = 1f)
    }

    // —— 游戏里：悬浮按钮打开菜单 ——

    fun gameMenu() {
        draw.drawRect(Brush.verticalGradient(listOf(Color.Black.copy(alpha = .86f), Color.Black.copy(alpha = .7f))))
        draw.drawCircle(p.accent.copy(alpha = .22f), d(26f), Offset(w * .36f, h * .46f))
        roundRect(Offset(d(10f), h - d(24f)), Size(w * .62f, d(16f)), Color.White, d(5f), .12f)
        val open = smooth(t, .3f, .46f) - smooth(t, .72f, .86f)
        val press = smooth(t, .22f, .26f) - smooth(t, .26f, .32f)
        // The idle button sits half tucked into the edge and slides out as the finger comes.
        val tuck = 1f - smooth(t, .1f, .2f) + smooth(t, .92f, 1f)
        val fab = Offset(w - d(11f) + d(5f) * tuck, h * .34f)
        val panelW = w * .46f
        val panelTl = Offset(lerp(w + d(4f), w - panelW - d(6f), open), h * .12f)
        roundRect(panelTl, Size(panelW, h * .76f), p.surface, d(8f), open.coerceIn(0f, 1f))
        for (i in 0..2) {
            roundRect(
                panelTl + Offset(d(7f), d(9f) + i * d(19f)),
                Size(panelW - d(14f), d(13f)),
                if (i == 1) p.accentSoft else p.card,
                d(6f),
                open.coerceIn(0f, 1f),
            )
        }
        val r = d(8.5f) * (1f - .1f * press)
        draw.drawCircle(Color.White.copy(alpha = lerp(.5f, .92f, smooth(t, .1f, .2f))), r, fab)
        draw.drawCircle(p.accent.copy(alpha = .9f), r, fab, style = Stroke(d(1.5f)))
        finger(fab + Offset(d(3f), d(4f)), smooth(t, .08f, .16f) * (1f - smooth(t, .34f, .42f)), press)
    }

    companion object {
        const val FINGER_R = 7f
        const val CARD_ASPECT = 1.3f
        const val DIAGONAL = .7071f
    }
}

/** Smoothstep of [x] between [from] and [to]: 0 before, 1 after, eased in between. */
internal fun smooth(
    x: Float,
    from: Float,
    to: Float,
): Float {
    val f = ((x - from) / (to - from)).coerceIn(0f, 1f)
    return f * f * (3f - 2f * f)
}
