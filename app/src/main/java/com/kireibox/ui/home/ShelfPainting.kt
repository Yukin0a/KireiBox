package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.Game
import com.kireibox.ui.KireiActions
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.library.LibraryLastPlayedLabel
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

// 书架首页每帧的 Canvas 绘制：书架板、光晕、阴影、高光与贴图映射。

internal const val TEXTURE_RADIUS = ShelfModel.DRAW_RADIUS

/** Books loaded beyond the drawn range, so a fling lands on finished books. */
internal const val PREFETCH_EXTRA = 5

/** How far the glass shelf reaches in front of the row: enough to hold the pulled-out book's shadow. */
internal const val BOARD_EXTRA_FRONT = 135f

internal class ShelfSurfaceInk(
    val boardBack: Int,
    val boardFront: Int,
    val edgeTop: Int,
    val edgeBottom: Int,
    val edgeHighlight: Int,
    val pages: Int,
    val back: Int,
    val placeholder: Int,
    /** Shadow ink: warm brown on the light page (a grey-black shadow reads as dirt there), black in the dark. */
    val shadowColor: Int,
    val contactAlpha: Float,
    val softAlpha: Float,
) {
    companion object {
        val LIGHT =
            ShelfSurfaceInk(
                boardBack = 0xFFDCE3E6.toInt(),
                boardFront = 0xFFEDF1F3.toInt(),
                edgeTop = 0xFFE6ECEE.toInt(),
                edgeBottom = 0xFFCCD4D9.toInt(),
                edgeHighlight = 0xF2FFFFFF.toInt(),
                pages = 0xFFF3EEE3.toInt(),
                back = 0xFFD8DDE1.toInt(),
                placeholder = 0xFFE9EDF0.toInt(),
                shadowColor = 0xFF243140.toInt(),
                contactAlpha = .3f,
                softAlpha = .14f,
            )
        val DARK =
            ShelfSurfaceInk(
                boardBack = 0xFF2C3038.toInt(),
                boardFront = 0xFF454A55.toInt(),
                edgeTop = 0xFF3A3F49.toInt(),
                edgeBottom = 0xFF22252B.toInt(),
                edgeHighlight = 0x33FFFFFF,
                pages = 0xFFCFC9BC.toInt(),
                back = 0xFF353943.toInt(),
                placeholder = 0xFF3A3F49.toInt(),
                shadowColor = 0xFF0B0E14.toInt(),
                contactAlpha = .55f,
                softAlpha = .3f,
            )
    }
}

private val quadPath = Path()
private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val quadMatrix = Matrix()

private fun quadToPath(q: ShelfQuad): Path {
    quadPath.reset()
    quadPath.moveTo(q.pts[0], q.pts[1])
    quadPath.lineTo(q.pts[2], q.pts[3])
    quadPath.lineTo(q.pts[4], q.pts[5])
    quadPath.lineTo(q.pts[6], q.pts[7])
    quadPath.close()
    return quadPath
}


internal fun fillQuad(
    c: NativeCanvas,
    q: ShelfQuad,
    color: Int,
) {
    fillPaint.color = color
    c.drawPath(quadToPath(q), fillPaint)
}

/**
 * Matte lighting for one face: a flat Lambert term (plus the "not selected" dim), a gentle falloff
 * away from the upper-left key light, ambient occlusion where the face meets the shelf, and a
 * hairline that keeps the book's edges crisp. No specular: printed paper is matte.
 */
internal fun lightFace(
    c: NativeCanvas,
    q: ShelfQuad,
    dim: Float,
    ao: Float,
) {
    val path = quadToPath(q)
    val p = q.pts
    val lightShade = (1f - q.light.coerceIn(0f, 1f)) * .22f
    val a = 1f - (1f - lightShade) * (1f - dim)
    if (a > .004f) {
        fillPaint.color = android.graphics.Color.argb((a * 255).roundToInt().coerceIn(0, 255), 0, 0, 0)
        c.drawPath(path, fillPaint)
    }
    gradPaint.shader = LinearGradient(p[0], p[1], p[4], p[5], 0x00000000, 0x1A000000, Shader.TileMode.CLAMP)
    c.drawPath(path, gradPaint)

    if (ao > .01f) {
        val bx = (p[4] + p[6]) / 2f
        val by = (p[5] + p[7]) / 2f
        val tx = bx + ((p[0] + p[2]) / 2f - bx) * .16f
        val ty = by + ((p[1] + p[3]) / 2f - by) * .16f
        gradPaint.shader = LinearGradient(bx, by, tx, ty, android.graphics.Color.argb((ao * .3f * 255).roundToInt(), 0, 0, 0), 0, Shader.TileMode.CLAMP)
        c.drawPath(path, gradPaint)
    }
    gradPaint.shader = null
    fillPaint.style = Paint.Style.STROKE
    fillPaint.strokeWidth = 1f
    fillPaint.color = 0x24000000
    c.drawPath(path, fillPaint)
    fillPaint.style = Paint.Style.FILL
}

/**
 * The jacket laminate catching the softbox, as 书架3's clear coat does: a broad soft band that
 * sweeps across the face as the book turns, bright only near the mirror angle. [extent] is the
 * glossy part of the face from its top (the obi below it is matte paper).
 */
internal fun sheen(
    c: NativeCanvas,
    q: ShelfQuad,
    extent: Float,
    dark: Boolean,
) {
    // Half vector between the key light (upper left, in front) and the viewer.
    val align = (q.nx * -.19f + q.ny * -.29f + q.facing * .94f).coerceIn(0f, 1f)
    val amount = kotlin.math.exp(-(1f - align) * 7f)
    if (amount < .03f) return
    val p = q.pts
    val bx = p[0] + (p[6] - p[0]) * extent
    val by = p[1] + (p[7] - p[1]) * extent
    val cx = p[2] + (p[4] - p[2]) * extent
    val cy = p[3] + (p[5] - p[3]) * extent
    // The band slides along the diagonal with the face's sideways tilt.
    val t = (.5f + (q.nx + .19f) * 2.6f).coerceIn(-.2f, 1.2f)
    val a = ((if (dark) .14f else .2f) * amount * 255).roundToInt().coerceIn(0, 255)
    val on = (a shl 24) or 0xFFFFFF
    gradPaint.shader =
        LinearGradient(
            p[0], p[1], cx, cy,
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, on, 0x00FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, (t - .32f).coerceIn(0f, 1f), t.coerceIn(0f, 1f), (t + .32f).coerceIn(0f, 1f), 1f),
            Shader.TileMode.CLAMP,
        )
    quadPath.reset()
    quadPath.moveTo(p[0], p[1])
    quadPath.lineTo(p[2], p[3])
    quadPath.lineTo(cx, cy)
    quadPath.lineTo(bx, by)
    quadPath.close()
    c.drawPath(quadPath, gradPaint)
    gradPaint.shader = null
}

/** A soft rectangular shadow in [color]; [soft] spreads the falloff for the penumbra. */
internal fun shadowBitmap(
    color: Int,
    soft: Boolean,
): Bitmap {
    // A blurred rectangle (separable smooth falloff), mapped onto the book's footprint: the shadow
    // keeps the book's square shape with soft edges, as a real one does, rather than an ellipse.
    val s = 128
    val edge = if (soft) .46f else .3f
    val ramp = FloatArray(s) { i ->
        val t = ((minOf(i + .5f, s - i - .5f) / s) / edge).coerceIn(0f, 1f)
        val k = t * t * (3f - 2f * t)
        if (soft) k * k else k
    }
    val rgb = color and 0x00FFFFFF
    val px = IntArray(s * s) { i -> rgb or ((ramp[i % s] * ramp[i / s] * 255f).roundToInt() shl 24) }
    return Bitmap.createBitmap(px, s, s, Bitmap.Config.ARGB_8888)
}

/** The page block seen from above: fine cream leaves, a little darker towards the spine. */
internal fun pagesBitmap(): Bitmap {
    val w = 64
    val h = 16
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = NativeCanvas(bmp)
    val light = Paint().apply { color = 0xFFF6F1E6.toInt() }
    val dark = Paint().apply { color = 0xFFE2D9C8.toInt() }
    for (x in 0 until w) c.drawRect(x.toFloat(), 0f, x + 1f, h.toFloat(), if (x % 2 == 0) light else dark)
    c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, 0f, h.toFloat(), 0x14000000, 0x00000000, Shader.TileMode.CLAMP) })
    return bmp
}

internal fun mapBitmap(
    c: NativeCanvas,
    bmp: Bitmap,
    q: ShelfQuad,
    paint: Paint,
) {
    val w = bmp.width.toFloat()
    val h = bmp.height.toFloat()
    val ok = quadMatrix.setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, q.pts, 0, 4)
    if (!ok) return
    c.drawBitmap(bmp, quadMatrix, paint)
}


private val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val glassFill = Paint(Paint.ANTI_ALIAS_FLAG)

/** Solid-coloured fills (bookends, dust) use their own paint: a shader is multiplied by its paint's alpha. */
private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
private val glassStops = floatArrayOf(.1f, .21f, .32f, .37f, .44f, .5f, .54f, .58f, .63f)
private val boardBounds = android.graphics.RectF()
private val fadePaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
private val glassPath = Path()

/**
 * [q] clipped to the screen (plus a margin) as a path. The glass floor projects to a polygon
 * thousands of pixels across, and the GPU renderer silently drops anti-aliased paths that large,
 * so big surfaces are clipped first (Sutherland–Hodgman against the four screen edges).
 */
private fun screenPathOf(
    q: ShelfQuad,
    w: Float,
    h: Float,
): Path {
    var poly = ArrayList<Float>(16).apply { for (v in q.pts) add(v) }
    val m = 32f
    fun clip(inside: (Float, Float) -> Boolean, cross: (Float, Float, Float, Float) -> Pair<Float, Float>) {
        val out = ArrayList<Float>(16)
        val n = poly.size / 2
        for (i in 0 until n) {
            val ax = poly[i * 2]
            val ay = poly[i * 2 + 1]
            val bx = poly[((i + 1) % n) * 2]
            val by = poly[((i + 1) % n) * 2 + 1]
            val ai = inside(ax, ay)
            val bi = inside(bx, by)
            if (ai) { out += ax; out += ay }
            if (ai != bi) cross(ax, ay, bx, by).let { out += it.first; out += it.second }
        }
        poly = out
    }
    fun atX(x: Float) = { ax: Float, ay: Float, bx: Float, by: Float -> x to ay + (by - ay) * (x - ax) / (bx - ax) }
    fun atY(y: Float) = { ax: Float, ay: Float, bx: Float, by: Float -> ax + (bx - ax) * (y - ay) / (by - ay) to y }
    clip({ x, _ -> x >= -m }, atX(-m))
    if (poly.size >= 6) clip({ x, _ -> x <= w + m }, atX(w + m))
    if (poly.size >= 6) clip({ _, y -> y >= -m }, atY(-m))
    if (poly.size >= 6) clip({ _, y -> y <= h + m }, atY(h + m))
    glassPath.reset()
    if (poly.size < 6) return glassPath
    glassPath.moveTo(poly[0], poly[1])
    for (i in 1 until poly.size / 2) glassPath.lineTo(poly[i * 2], poly[i * 2 + 1])
    glassPath.close()
    return glassPath
}

private fun pathOf(q: ShelfQuad): Path {
    glassPath.reset()
    val p = q.pts
    glassPath.moveTo(p[0], p[1])
    glassPath.lineTo(p[2], p[3])
    glassPath.lineTo(p[4], p[5])
    glassPath.lineTo(p[6], p[7])
    glassPath.close()
    return glassPath
}

/**
 * The studio window mirrored in a glass surface: three soft panes along the quad's diagonal,
 * placed by where the surface sits on screen, so they slide as the scene scrolls. The sliding is
 * the cue that reads as glass. One gradient fill.
 */
private fun windowReflection(
    c: NativeCanvas,
    q: ShelfQuad,
    screenW: Float,
    dark: Boolean,
    alpha: Float,
) {
    if (alpha <= .01f) return
    val p = q.pts
    val cx = (p[0] + p[2] + p[4] + p[6]) / 4f
    val o = (cx / screenW - .5f) * 1.3f
    val dx = p[4] - p[0]
    val dy = p[5] - p[1]
    val sx = p[0] - dx * o
    val sy = p[1] - dy * o
    val tone = if (dark) 0xC9DAFF else 0xFFFFFF
    fun pane(k: Float) = (((alpha * k).coerceIn(0f, 1f) * 255f).roundToInt() shl 24) or tone
    glassPaint.shader =
        LinearGradient(
            sx, sy, sx + dx, sy + dy,
            intArrayOf(pane(0f), pane(1f), pane(0f), pane(.7f), pane(0f), pane(.45f), pane(0f), pane(.3f), pane(0f)),
            glassStops,
            Shader.TileMode.CLAMP,
        )
    c.drawPath(screenPathOf(q, c.width.toFloat(), c.height.toFloat()), glassPaint)
    glassPaint.shader = null
}

private fun line(
    c: NativeCanvas,
    x0: Float,
    y0: Float,
    x1: Float,
    y1: Float,
    color: Int,
    width: Float,
) {
    rimPaint.color = color
    rimPaint.strokeWidth = width
    c.drawLine(x0, y0, x1, y1, rimPaint)
}

/**
 * The shelf as a thick, clear glass plate on the reeded wall. Its top is mostly transparent (the
 * wall shows through, faintly green); the books are mirrored in it, strongest at their feet and
 * fading out within [fadeLength] — masked, so the glass stays clear where they have faded. The
 * front edge is the plate seen through its thickness: the deep green of real glass, a bright lip
 * on top and a fainter one below, where the light inside is totally reflected.
 */
internal fun drawGlassBoard(
    c: NativeCanvas,
    top: ShelfQuad,
    front: ShelfQuad,
    dark: Boolean,
    /** Screen y of the books' front feet, where their reflections start. */
    fadeFromY: Float,
    fadeLength: Float,
    reflections: (NativeCanvas) -> Unit,
) {
    val w = c.width.toFloat()
    val h = c.height.toFloat()
    val topPath = Path(screenPathOf(top, w, h))
    // A breath of the glass's own tint over the wall seen through it, denser towards the front.
    val t = top.pts
    glassFill.shader =
        LinearGradient(
            0f, (t[1] + t[3]) / 2f, 0f, (t[5] + t[7]) / 2f,
            if (dark) 0x0D9FD6CB else 0x1AE9F5F1, if (dark) 0x269FD6CB else 0x47E2F2EC,
            Shader.TileMode.CLAMP,
        )
    c.drawPath(topPath, glassFill)
    glassFill.shader = null
    // The books' mirror images, masked to fade out from their feet.
    topPath.computeBounds(boardBounds, true)
    if (boardBounds.intersect(0f, 0f, w, h)) {
        val layer = c.saveLayer(boardBounds, null)
        c.clipPath(topPath)
        reflections(c)
        fadePaint.shader = LinearGradient(0f, fadeFromY, 0f, fadeFromY + fadeLength, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP)
        c.drawRect(boardBounds, fadePaint)
        fadePaint.shader = null
        c.restoreToCount(layer)
    }
    // The lamp and window mirrored in the plate.
    windowReflection(c, top, w, dark, if (dark) .05f else .16f)
    // Where the plate meets the wall: a hairline of light along its back edge.
    line(c, t[0], t[1], t[2], t[3], if (dark) 0x33FFFFFF else 0x99FFFFFF.toInt(), 1.2f)
    // The front edge, seen through the plate's thickness: bright lips where the light inside is
    // totally reflected, the deep green of the glass between them, the wall faintly through it.
    val f = front.pts
    // Across the edge, perpendicular to it: the edge runs aslant on screen.
    val ex = f[2] - f[0]
    val ey = f[3] - f[1]
    val el = kotlin.math.sqrt(ex * ex + ey * ey).coerceAtLeast(1f)
    val nx = -ey / el
    val ny = ex / el
    val mx = (f[0] + f[2]) / 2f
    val my = (f[1] + f[3]) / 2f
    val thick = ((f[6] + f[4]) / 2f - mx) * nx + ((f[7] + f[5]) / 2f - my) * ny
    glassFill.shader =
        LinearGradient(
            mx, my, mx + nx * thick, my + ny * thick,
            intArrayOf(
                if (dark) 0xCCD8F2EC.toInt() else 0xF2FFFFFF.toInt(),
                if (dark) 0x8C4F8F83.toInt() else 0x99B4E0D3.toInt(),
                if (dark) 0xA6295C53.toInt() else 0xB37DBDAB.toInt(),
                if (dark) 0x99A8DCD2.toInt() else 0xD9E6F7F2.toInt(),
            ),
            floatArrayOf(0f, .22f, .72f, 1f),
            Shader.TileMode.CLAMP,
        )
    c.drawPath(screenPathOf(front, w, h), glassFill)
    glassFill.shader = null
    line(c, f[0], f[1], f[2], f[3], 0xFFFFFFFF.toInt(), if (dark) 1.2f else 2f)
    line(c, f[6], f[7], f[4], f[5], if (dark) 0x80000000.toInt() else 0x4D2C4A42, 1.2f)
}

/** A solid glass block (the bookends): frosted faces, the window mirrored in them, polished edges. */
internal fun drawGlassBlock(
    c: NativeCanvas,
    faces: List<ShelfQuad>,
    screenW: Float,
    dark: Boolean,
) {
    for (q in faces) {
        val lit = q.light.coerceIn(0f, 1f)
        dotPaint.color =
            if (dark) android.graphics.Color.argb((30 + 30 * lit).roundToInt(), 190, 225, 218)
            else android.graphics.Color.argb((70 + 70 * lit).roundToInt(), 232, 245, 241)
        c.drawPath(pathOf(q), dotPaint)
        windowReflection(c, q, screenW, dark, if (dark) .18f else .5f)
        rimPaint.style = Paint.Style.STROKE
        rimPaint.color = if (dark) 0x66FFFFFF else 0xF2FFFFFF.toInt()
        rimPaint.strokeWidth = 1.3f
        c.drawPath(pathOf(q), rimPaint)
    }
}

/**
 * Dust drifting in the window light: a few motes per stretch of shelf, placed in the scene (track
 * space, at different depths), so they parallax with the books. Deterministic, so they do not
 * jump between frames; frozen when motion is reduced.
 */
internal fun drawDust(
    c: NativeCanvas,
    cam: ShelfCamera,
    pos: Float,
    t: Float,
    dark: Boolean,
) {
    val cell = 90f
    val mid = pos * ShelfModel.GAP
    val first = kotlin.math.floor((mid - 520f) / cell).toInt()
    val last = kotlin.math.floor((mid + 520f) / cell).toInt()
    val hd = ShelfModel.SHELF_DEPTH / 2f
    for (k in first..last) {
        for (m in 0 until 2) {
            var h = (k * 73856093) xor (m * 19349663) xor 0x5bd1e995
            fun rnd(): Float {
                h = h xor (h shl 13)
                h = h xor (h ushr 17)
                h = h xor (h shl 5)
                return (h ushr 8) / 16777216f
            }
            val ph = rnd() * 6.28f
            val x = k * cell + rnd() * cell + kotlin.math.sin(t * .17f + ph) * 10f
            val y = -40f - rnd() * 300f + kotlin.math.sin(t * .23f + ph * 1.7f) * 8f
            val z = -hd - 20f + rnd() * (2f * hd + 90f)
            val size = .35f + rnd() * .6f
            val tw = .55f + .45f * kotlin.math.sin(t * .8f + ph * 2.3f)
            val pt = cam.point(x, y, z)
            val r = size * cam.unit * (.8f + .4f * (z + hd) / (2f * hd))
            val a = (if (dark) .7f else 1f) * tw
            dotPaint.color = android.graphics.Color.argb((a * 60).roundToInt(), 255, 255, 255)
            c.drawCircle(pt[0], pt[1], r * 1.9f, dotPaint)
            dotPaint.color = android.graphics.Color.argb((a * 255).roundToInt(), 255, 255, 255)
            c.drawCircle(pt[0], pt[1], r, dotPaint)
        }
    }
}
