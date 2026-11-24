package com.kireibox.ui.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.library.LibraryCoverArt
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

// 书架底部的封面胶片条：书架上的书按顺序排成一排小封面，跟书架同步滑动。当前这本放大居中，
// 左右各露出几本，分组之间留一道细缝；拖动胶片条就是拖书架，点一张封面就转到那本书。

/** Strip geometry, pure so it can be tested. Offsets are from the strip's centre, in px. */
internal class ShelfStripLayout(
    count: Int,
    sections: List<ShelfSection>,
    /** Distance between neighbouring thumbnails. */
    val step: Float,
    /** Extra room at a section boundary. */
    val gap: Float,
    /** How much wider the centred thumbnail is than the others, so it pushes its neighbours out. */
    val extra: Float,
) {
    private val ordinal =
        IntArray(count).also { ord ->
            val starts = sections.map { it.first }.filter { it > 0 }.toSet()
            var n = 0
            for (i in 0 until count) {
                if (i in starts) n++
                ord[i] = n
            }
        }

    private fun ordinalAt(pos: Float): Float {
        if (ordinal.isEmpty()) return 0f
        val p = pos.coerceIn(0f, (ordinal.size - 1).toFloat())
        val a = ordinal[floor(p).toInt()]
        val b = ordinal[ceil(p).toInt()]
        return a + (b - a) * (p - floor(p))
    }

    fun offset(
        i: Int,
        pos: Float,
    ): Float {
        val d = i - pos
        return d * step + gap * (ordinal[i] - ordinalAt(pos)) + sign(d) * extra * abs(d).coerceAtMost(1f)
    }

    /** The section boundaries (index of the first book after one) and where to draw them. */
    fun boundaries(): List<Int> = (1 until ordinal.size).filter { ordinal[it] != ordinal[it - 1] }

    /** The thumbnail nearest to [x] (from the centre); null when nothing is close. */
    fun indexAt(
        x: Float,
        pos: Float,
        range: IntRange,
    ): Int? = range.minByOrNull { abs(offset(it, pos) - x) }?.takeIf { abs(offset(it, pos) - x) < step }

    /** How close [i] is to being the centred thumbnail, 0..1. */
    fun near(
        i: Int,
        pos: Float,
    ): Float = (1f - abs(i - pos)).coerceIn(0f, 1f)
}

@Composable
internal fun ShelfFilmstrip(
    games: List<Game>,
    sections: List<ShelfSection>,
    scroll: ShelfScroll,
    colors: KireiColors,
    textColor: Color,
    modifier: Modifier = Modifier,
    /** Landscape: a quiet strip beside the dock — smaller covers, dimmer neighbours, a finer ring. */
    compact: Boolean = false,
) {
    val density = LocalDensity.current
    val thumbW = if (compact) 22.dp else 34.dp
    val thumbH = if (compact) 31.dp else 47.dp
    val grow = if (compact) 1.28f else 1.34f
    val restAlpha = if (compact) .32f else .5f
    val layout =
        remember(games.size, sections, density) {
            with(density) {
                ShelfStripLayout(
                    count = games.size,
                    sections = sections,
                    step = (thumbW + if (compact) 5.dp else 7.dp).toPx(),
                    gap = (if (compact) 6.dp else 9.dp).toPx(),
                    extra = thumbW.toPx() * (grow - 1f) / 2f,
                )
            }
        }
    val currentGames by rememberUpdatedState(games)
    BoxWithConstraints(
        modifier
            .fillMaxWidth()
            .height(thumbH * grow + 6.dp)
            .testTag("shelf-filmstrip")
            // Thumbnails fade out towards both ends instead of being cut off.
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
            .drawWithContent {
                drawContent()
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color.Transparent,
                        .16f to Color.Black,
                        .84f to Color.Black,
                        1f to Color.Transparent,
                    ),
                    blendMode = BlendMode.DstIn,
                )
            }.pointerInput(layout) {
                detectTapGestures { offset ->
                    val center = size.width / 2f
                    val pos = scroll.pos
                    val reach = (center / layout.step).toInt() + 2
                    val range = (pos.roundToInt() - reach).coerceAtLeast(0)..(pos.roundToInt() + reach).coerceAtMost(currentGames.lastIndex)
                    layout.indexAt(offset.x - center, pos, range)?.let { scroll.target = it }
                }
            }.pointerInput(layout) {
                // Dragging the strip is dragging the shelf: one thumbnail per book.
                val tracker = VelocityTracker()
                var startPos = 0f
                var dragged = 0f
                detectHorizontalDragGestures(
                    onDragStart = {
                        tracker.resetTracking()
                        scroll.dragging = true
                        scroll.scrubbing = true
                        scroll.vel = 0f
                        startPos = scroll.pos
                        dragged = 0f
                    },
                    onDragEnd = {
                        val v = tracker.calculateVelocity().x
                        val last = currentGames.lastIndex
                        val fling = (-v / layout.step * .22f).coerceIn(-24f, 24f)
                        scroll.target = (scroll.pos + fling).roundToInt().coerceIn(0, last)
                        val inside = scroll.pos >= 0f && scroll.pos <= last
                        scroll.vel = if (inside) ShelfFeel.releaseVelocity(v, layout.step) else 0f
                        scroll.dragging = false
                        scroll.scrubbing = false
                    },
                    onDragCancel = {
                        scroll.target = scroll.pos.roundToInt().coerceIn(0, currentGames.lastIndex)
                        scroll.dragging = false
                        scroll.scrubbing = false
                    },
                ) { change, amount ->
                    change.consume()
                    tracker.addPosition(change.uptimeMillis, change.position)
                    dragged += amount
                    val last = currentGames.lastIndex.toFloat()
                    var p = startPos - dragged / layout.step
                    if (p < 0f) p *= .3f
                    if (p > last) p = last + (p - last) * .3f
                    scroll.pos = p
                }
            },
    ) {
        val widthPx = with(density) { maxWidth.toPx() }
        val center = widthPx / 2f
        val reach = (center / layout.step).toInt() + 2
        // Only the thumbnails that can be on screen are composed; the set changes once per book.
        val range by remember(games.size, reach) {
            derivedStateOf {
                val c = scroll.pos.roundToInt()
                (c - reach).coerceAtLeast(0)..(c + reach).coerceAtMost(games.lastIndex)
            }
        }
        val boundaries = remember(layout) { layout.boundaries() }
        val line = textColor.copy(alpha = .22f)
        // Thin rules between sections (这一周 | 更早, A | B …), riding with the thumbnails.
        Canvas(Modifier.fillMaxSize()) {
            val pos = scroll.pos
            val h = thumbH.toPx() * .62f
            for (b in boundaries) {
                if (b !in range) continue
                val x = center + (layout.offset(b - 1, pos) + layout.offset(b, pos)) / 2f
                drawRoundRect(line, Offset(x - .5.dp.toPx(), size.height - 3.dp.toPx() - h), Size(1.dp.toPx(), h), CornerRadius(1f))
            }
        }
        val wPx = with(density) { thumbW.toPx() }
        val ring = textColor
        for (i in range) {
            val game = games[i]
            key(game.id) {
                Box(
                    Modifier
                        .align(Alignment.BottomStart)
                        .offset { IntOffset((center + layout.offset(i, scroll.pos) - wPx / 2f).roundToInt(), -3.dp.roundToPx()) }
                        .size(thumbW, thumbH)
                        .graphicsLayer {
                            val near = layout.near(i, scroll.pos)
                            val s = 1f + (grow - 1f) * ShelfMotion.smooth(near)
                            scaleX = s
                            scaleY = s
                            transformOrigin = TransformOrigin(.5f, 1f)
                            alpha = restAlpha + (1f - restAlpha) * near
                        }.drawWithContent {
                            drawContent()
                            val near = layout.near(i, scroll.pos)
                            if (near > .01f) {
                                drawRoundRect(
                                    ring.copy(alpha = (if (compact) .6f else .85f) * near),
                                    cornerRadius = CornerRadius((if (compact) 3.dp else 4.dp).toPx()),
                                    style = Stroke((if (compact) 1.dp else 1.2.dp).toPx()),
                                )
                            }
                        }.clip(RoundedCornerShape(if (compact) 3.dp else 4.dp)),
                ) {
                    LibraryCoverArt(game, colors, Modifier.fillMaxSize(), role = CoverImageRole.THUMBNAIL)
                }
            }
        }
    }
}
