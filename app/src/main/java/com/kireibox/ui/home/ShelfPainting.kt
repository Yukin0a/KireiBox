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

internal class ShelfSurfaceInk(
    val boardBack: Int,
    val boardFront: Int,
    val edgeTop: Int,
    val edgeBottom: Int,
    val edgeHighlight: Int,
    val pages: Int,
    val back: Int,
    val placeholder: Int,
    val shadowAlpha: Float,
    val dropAlpha: Float,
) {
    companion object {
        val LIGHT =
            ShelfSurfaceInk(
                boardBack = 0xFFE2DED6.toInt(),
                boardFront = 0xFFF8F6F2.toInt(),
                edgeTop = 0xFFE4E0D8.toInt(),
                edgeBottom = 0xFFC9C4BA.toInt(),
                edgeHighlight = 0xE6FFFFFF.toInt(),
                pages = 0xFFF3EEE3.toInt(),
                back = 0xFFD9D6CF.toInt(),
                placeholder = 0xFFD2CFC8.toInt(),
                shadowAlpha = .5f,
                dropAlpha = .22f,
            )
        val DARK =
            ShelfSurfaceInk(
                boardBack = 0xFF17181C.toInt(),
                boardFront = 0xFF2C2D33.toInt(),
                edgeTop = 0xFF1D1E23.toInt(),
                edgeBottom = 0xFF0E0F12.toInt(),
                edgeHighlight = 0x26FFFFFF,
                pages = 0xFFCFC9BC.toInt(),
                back = 0xFF2A2B30.toInt(),
                placeholder = 0xFF2E2F35.toInt(),
                shadowAlpha = .8f,
                dropAlpha = .5f,
            )
    }
}

private val quadPath = Path()
private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val gradPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val quadMatrix = Matrix()
private val glossPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN) }

private fun quadToPath(q: ShelfQuad): Path {
    quadPath.reset()
    quadPath.moveTo(q.pts[0], q.pts[1])
    quadPath.lineTo(q.pts[2], q.pts[3])
    quadPath.lineTo(q.pts[4], q.pts[5])
    quadPath.lineTo(q.pts[6], q.pts[7])
    quadPath.close()
    return quadPath
}

internal fun ShelfQuad.scaled(f: Float): ShelfQuad {
    val cx = (pts[0] + pts[2] + pts[4] + pts[6]) / 4f
    val cy = (pts[1] + pts[3] + pts[5] + pts[7]) / 4f
    val out = FloatArray(8)
    for (i in 0 until 4) {
        out[i * 2] = cx + (pts[i * 2] - cx) * f
        out[i * 2 + 1] = cy + (pts[i * 2 + 1] - cy) * f
    }
    return ShelfQuad(out, depth, light)
}

internal fun fillQuad(
    c: NativeCanvas,
    q: ShelfQuad,
    color: Int,
) {
    fillPaint.color = color
    c.drawPath(quadToPath(q), fillPaint)
}

/** Board top shaded from a dim back edge to a lit front edge, then a front lip with a bright top line. */
internal fun drawBoard(
    c: NativeCanvas,
    top: ShelfQuad,
    front: ShelfQuad,
    ink: ShelfSurfaceInk,
) {
    val p = top.pts
    gradPaint.shader = LinearGradient((p[0] + p[2]) / 2f, (p[1] + p[3]) / 2f, (p[4] + p[6]) / 2f, (p[5] + p[7]) / 2f, ink.boardBack, ink.boardFront, Shader.TileMode.CLAMP)
    c.drawPath(quadToPath(top), gradPaint)
    val f = front.pts
    gradPaint.shader = LinearGradient((f[0] + f[2]) / 2f, (f[1] + f[3]) / 2f, (f[4] + f[6]) / 2f, (f[5] + f[7]) / 2f, ink.edgeTop, ink.edgeBottom, Shader.TileMode.CLAMP)
    c.drawPath(quadToPath(front), gradPaint)
    gradPaint.shader = null
    fillPaint.color = ink.edgeHighlight
    fillPaint.strokeWidth = 1.2f
    fillPaint.style = Paint.Style.STROKE
    c.drawLine(f[0], f[1], f[2], f[3], fillPaint)
    fillPaint.style = Paint.Style.FILL
}

/** A large soft light pool behind the selected book; in the dark a faint cone falls onto it from above. */
internal fun drawGlow(
    c: NativeCanvas,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    color: Int,
    dark: Boolean,
    turn: Float,
) {
    val r = max(w, h) * (if (dark) .42f else .5f)
    val a = if (dark) .2f + .1f * turn else .75f
    val inner = android.graphics.Color.argb((a * 255).roundToInt(), android.graphics.Color.red(color), android.graphics.Color.green(color), android.graphics.Color.blue(color))
    val clear = inner and 0x00FFFFFF
    gradPaint.shader = RadialGradient(x, y, r, intArrayOf(inner, clear), floatArrayOf(0f, 1f), Shader.TileMode.CLAMP)
    c.drawCircle(x, y, r, gradPaint)
    if (dark) {
        val cone = Path()
        cone.moveTo(x - w * .08f, 0f)
        cone.lineTo(x + w * .08f, 0f)
        cone.lineTo(x + w * .48f, y + h * .18f)
        cone.lineTo(x - w * .48f, y + h * .18f)
        cone.close()
        val top = android.graphics.Color.argb((.1f * 255).roundToInt(), 255, 244, 225)
        gradPaint.shader = LinearGradient(x, 0f, x, y + h * .18f, intArrayOf(top, top and 0x00FFFFFF), null, Shader.TileMode.CLAMP)
        c.drawPath(cone, gradPaint)
    }
    gradPaint.shader = null
}

/** Specular sweep across the jacket as it turns towards the viewer, then a slow idle drift. */
internal fun drawGloss(
    c: NativeCanvas,
    gloss: Bitmap,
    q: ShelfQuad,
    turn: Float,
    drift: Float,
) {
    val third = gloss.width / 3f
    val h = gloss.height.toFloat()
    // Window into the 3×-wide gloss strip: the band crosses the jacket while it turns.
    val ox = third * (2f - 1.75f * turn + drift * .06f)
    val ok = quadMatrix.setPolyToPoly(floatArrayOf(ox, 0f, ox + third, 0f, ox + third, h, ox, h), 0, q.pts, 0, 4)
    if (!ok) return
    c.save()
    c.clipPath(quadToPath(q))
    glossPaint.alpha = (110 * (.35f + .65f * turn)).roundToInt()
    c.drawBitmap(gloss, quadMatrix, glossPaint)
    c.restore()
}

internal fun glossBitmap(): Bitmap {
    val w = 192
    val h = 128
    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.shader =
        LinearGradient(
            w * .38f,
            0f,
            w * .62f,
            h.toFloat(),
            intArrayOf(0x00FFFFFF, 0x00FFFFFF, 0xB3FFFFFF.toInt(), 0x00FFFFFF, 0x00FFFFFF),
            floatArrayOf(0f, .42f, .5f, .58f, 1f),
            Shader.TileMode.CLAMP,
        )
    NativeCanvas(bmp).drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
    return bmp
}

/** Lambert-ish shading from the face's light term plus the "not selected" dim. */
internal fun shade(
    c: NativeCanvas,
    q: ShelfQuad,
    dim: Float,
) {
    val lightShade = (1f - q.light.coerceIn(0f, 1f)) * .32f
    val a = 1f - (1f - lightShade) * (1f - dim)
    if (a < .004f) return
    fillPaint.color = android.graphics.Color.argb((a * 255).roundToInt().coerceIn(0, 255), 0, 0, 0)
    c.drawPath(quadToPath(q), fillPaint)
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

