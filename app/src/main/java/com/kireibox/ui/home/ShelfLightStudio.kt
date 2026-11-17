package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import android.graphics.Canvas as NativeCanvas

/**
 * 书架's backdrop, in the manner of a product shot: an infinite seamless studio sweep (no floor
 * line, no props), lit by one large soft light just out of frame at the upper left. Its bloom, a
 * few very faint broad rays fanning from it, and a breath of the selected book's colour behind the
 * book are the only things on it.
 */
internal class ShelfLightStudio(private val dark: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var w = 0f
    private var h = 0f
    private var sweep: Shader? = null
    private var bloom: Shader? = null
    private var shade: Shader? = null

    private fun build(
        width: Float,
        height: Float
    ) {
        if (width == w && height == h && sweep != null) return
        w = width
        h = height
        // The sweep: lightest a little below the middle where the light lands on the cove, falling
        // off softly above (towards the dark ceiling) and towards the viewer.
        sweep =
            LinearGradient(
                0f, 0f, 0f, h,
                if (dark) {
                    intArrayOf(0xFF060708.toInt(), 0xFF0D0E10.toInt(), 0xFF141518.toInt(), 0xFF070809.toInt())
                } else {
                    intArrayOf(0xFFE4E9EC.toInt(), 0xFFF0F3F4.toInt(), 0xFFF7F8F8.toInt(), 0xFFE8ECEE.toInt())
                },
                floatArrayOf(0f, .34f, .62f, 1f),
                Shader.TileMode.CLAMP,
            )
        val lx = -w * .12f
        val ly = -h * .06f
        val r = h * .95f
        bloom =
            RadialGradient(
                lx, ly, r,
                if (dark) {
                    intArrayOf(0x3DDCE8FF, 0x14B8CCF0, 0x00B8CCF0)
                } else {
                    intArrayOf(0xFFFFFFFF.toInt(), 0x8CFFFFFF.toInt(), 0x00FFFFFF)
                },
                floatArrayOf(0f, .38f, 1f),
                Shader.TileMode.CLAMP,
            )
        // Cool shade in the far corner, away from the light: keeps the white from going flat.
        shade =
            RadialGradient(
                w * 1.1f, h * .9f, h * .7f,
                if (dark) intArrayOf(0x40000000, 0x00000000) else intArrayOf(0x1F5B7486, 0x005B7486),
                null,
                Shader.TileMode.CLAMP,
            )
    }

    private var cache: Bitmap? = null
    private val cachePaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val dst = android.graphics.RectF()

    /**
     * The studio never changes while the shelf moves, so it is painted once, at half resolution
     * (it is all soft gradients), into one bitmap: per frame it is a single pass instead of the
     * seven full-screen gradient fills it is made of. Only [tint] — the selected book's colour
     * (alpha = strength), glowing behind it at [tintX], [tintY] — is drawn live, over it.
     */
    fun draw(
        c: NativeCanvas,
        tint: Int,
        tintX: Float,
        tintY: Float,
    ) {
        val cw = c.width.toFloat()
        val ch = c.height.toFloat()
        val bmp = cache?.takeIf { cw == w && ch == h } ?: render(cw, ch)
        dst.set(0f, 0f, w, h)
        c.drawBitmap(bmp, null, dst, cachePaint)
        val ta = android.graphics.Color.alpha(tint)
        if (ta > 2) {
            val r = h * .42f
            paint.shader = RadialGradient(tintX, tintY, r, intArrayOf(tint, (ta / 3 shl 24) or (tint and 0xFFFFFF), tint and 0xFFFFFF), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
            c.drawCircle(tintX, tintY, r, paint)
            paint.shader = null
        }
    }

    private fun render(
        width: Float,
        height: Float,
    ): Bitmap {
        cache?.recycle()
        w = 0f
        sweep = null
        build(width, height)
        val bmp = Bitmap.createBitmap((width / 2f).roundToInt().coerceAtLeast(1), (height / 2f).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        val c = NativeCanvas(bmp)
        c.scale(.5f, .5f)
        paint.shader = sweep
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = shade
        c.drawRect(0f, 0f, w, h, paint)
        rays(c)
        paint.shader = bloom
        c.drawRect(0f, 0f, w, h, paint)
        // A soft vignette that keeps the eye on the middle.
        paint.shader =
            RadialGradient(
                w / 2f, h * .45f, maxOf(w, h) * .7f,
                intArrayOf(0, 0, if (dark) 0x1F000000 else 0x06000000),
                floatArrayOf(0f, .62f, 1f),
                Shader.TileMode.CLAMP,
            )
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
        cache = bmp
        return bmp
    }

    /** Three broad, very soft shafts of light fanning down from the source. */
    private fun rays(c: NativeCanvas) {
        val sx = -w * .12f
        val sy = -h * .06f
        val len = h * 1.15f
        val base = if (dark) .035f else .16f
        for (i in 0 until 3) {
            val ang = Math.toRadians(52.0 + i * 11.0).toFloat()
            val half = Math.toRadians(2.6 + i * .9).toFloat()
            val a = base * (1f - i * .22f)
            val dx0 = cos(ang - half)
            val dy0 = sin(ang - half)
            val dx1 = cos(ang + half)
            val dy1 = sin(ang + half)
            path.reset()
            path.moveTo(sx, sy)
            path.lineTo(sx + dx0 * len, sy + dy0 * len)
            path.lineTo(sx + dx1 * len, sy + dy1 * len)
            path.close()
            val tone = if (dark) 0xDCE8FF else 0xFFFFFF
            val on = ((a * 255).roundToInt().coerceIn(0, 255) shl 24) or tone
            val mid = ((a * 115).roundToInt().coerceIn(0, 255) shl 24) or tone
            paint.shader = LinearGradient(sx, sy, sx + cos(ang) * len, sy + sin(ang) * len, intArrayOf(on, mid, tone), floatArrayOf(0f, .45f, 1f), Shader.TileMode.CLAMP)
            c.drawPath(path, paint)
        }
    }

    companion object {
        /** The studio floor, below the floating glass shelf (design units, y down). */
        const val FLOOR_Y = 28f

        /**
         * The light the shelf's front edge bends onto the floor, as one strip, across it: a soft
         * bright line, then a short spectrum where the glass splits it. Drawn once.
         */
        fun causticStrip(dark: Boolean): Bitmap {
            val n = 96
            val m = 64
            val px = IntArray(m * n)
            val col = IntArray(n)
            for (y in 0 until n) {
                val t = (y + .5f) / n
                val line = exp(-((t - .16f) / .045f).let { it * it })
                val glow = exp(-((t - .2f) / .14f).let { it * it }) * .3f
                val bowT = (t - .34f) / .44f
                val bow = if (bowT in 0f..1f) sin(bowT * Math.PI.toFloat()) else 0f
                var r = 1f
                var g = 1f
                var b = 1f
                var a = (line + glow) * (if (dark) .38f else .6f)
                if (bow > 0f) {
                    // Red .. violet down the strip, pastel: the spectrum mixed with the light.
                    val hue = bowT
                    val sr = (1.5f - kotlin.math.abs(hue * 4f - .5f)).coerceIn(0f, 1f) + (hue * 4f - 3.2f).coerceIn(0f, 1f) * .6f
                    val sg = (1.5f - kotlin.math.abs(hue * 4f - 1.9f)).coerceIn(0f, 1f)
                    val sb = (1.5f - kotlin.math.abs(hue * 4f - 3.1f)).coerceIn(0f, 1f)
                    val ba = bow * (if (dark) .16f else .22f)
                    val total = a + ba
                    if (total > 0f) {
                        r = (r * a + (sr * .7f + .3f) * ba) / total
                        g = (g * a + (sg * .7f + .3f) * ba) / total
                        b = (b * a + (sb * .7f + .3f) * ba) / total
                    }
                    a = total
                }
                col[y] =
                    ((a.coerceIn(0f, 1f) * 255).roundToInt() shl 24) or
                    ((r * 255).roundToInt().coerceIn(0, 255) shl 16) or
                    ((g * 255).roundToInt().coerceIn(0, 255) shl 8) or
                    (b * 255).roundToInt().coerceIn(0, 255)
            }
            // Along the shelf the glint fades out both ways: a pool of light, not a stripe.
            for (x in 0 until m) {
                val u = (x + .5f) / m * 2f - 1f
                val k = exp(-u * u * 3.2f)
                for (y in 0 until n) {
                    val c = col[y]
                    val a = ((c ushr 24) * k).roundToInt()
                    px[y * m + x] = (a shl 24) or (c and 0xFFFFFF)
                }
            }
            return Bitmap.createBitmap(px, m, n, Bitmap.Config.ARGB_8888)
        }
    }
}
