package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader

/** One hand-painted spine for the decorative books that fill the rest of the bookcase. */
internal class ShelfDecorSpine(
    val spine: Bitmap,
    /** White where the spine is foil stamped. */
    val foil: Bitmap,
    /** Linear-ish sRGB colour of the boards (cover and back). */
    val boardColor: Int,
    /** Foil colour (gold, silver or copper), sRGB. */
    val foilColor: Int,
)

/**
 * Paints the decorative spines and the wood of the bookcase. Nothing here names a real book: the
 * spines carry bands, rules, a publisher-like mark and abstract "type" blocks, which read as
 * lettering once the depth of field softens them.
 */
internal object ShelfDecorArt {
    private const val W = 64
    private const val H = 500

    private class Style(
        val cloth: Int,
        val foil: Int,
        /** 0 cloth with bands, 1 paperback with a label, 2 two-tone, 3 plain with a top block. */
        val kind: Int,
        val accent: Int = cloth,
    )

    private const val GOLD = 0xFFC9A55A.toInt()
    private const val SILVER = 0xFFBFC3C8.toInt()
    private const val COPPER = 0xFFC07B53.toInt()

    private val styles =
        listOf(
            Style(0xFF1F2A44.toInt(), GOLD, 0),
            Style(0xFF5A1F24.toInt(), GOLD, 0),
            Style(0xFF22392E.toInt(), GOLD, 2, 0xFF6E7B5A.toInt()),
            Style(0xFFE9E1CF.toInt(), 0xFF2A2724.toInt(), 1, 0xFFB43A2E.toInt()),
            Style(0xFFB88A3E.toInt(), 0xFF3A2A18.toInt(), 3),
            Style(0xFF4B5058.toInt(), SILVER, 0),
            Style(0xFF2A2A2D.toInt(), COPPER, 2, 0xFF8C3B2E.toInt()),
            Style(0xFFC9A3A0.toInt(), 0xFF5A2E2E.toInt(), 1, 0xFF5A2E2E.toInt()),
            Style(0xFF20494C.toInt(), GOLD, 3),
            Style(0xFFF2EEE4.toInt(), 0xFF1D2B4A.toInt(), 1, 0xFF1D2B4A.toInt()),
            Style(0xFF6B4A2E.toInt(), GOLD, 0),
            Style(0xFF8C9AA6.toInt(), 0xFF1E2329.toInt(), 3),
        )

    val count: Int get() = styles.size

    fun paint(index: Int): ShelfDecorSpine {
        val st = styles[index % styles.size]
        val spine = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val foil = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        val c = Canvas(spine)
        val f = Canvas(foil)
        f.drawColor(Color.BLACK)
        c.drawColor(st.cloth)
        val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = st.foil }
        val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        val metallic = st.foil == GOLD || st.foil == SILVER || st.foil == COPPER
        fun mark(r: RectF) {
            c.drawRect(r, ink)
            if (metallic) f.drawRect(r, white)
        }
        val rnd = java.util.Random(index * 7919L + 13)
        when (st.kind) {
            0 -> {
                // Cloth binding: raised bands top and bottom, title block between double rules.
                for (y in listOf(26f, 44f, H - 52f, H - 34f)) mark(RectF(0f, y, W.toFloat(), y + 4f))
                mark(RectF(8f, 92f, W - 8f, 94f))
                typeBlock(c, f, ink, white, metallic, 110f, 4 + rnd.nextInt(5), rnd)
                mark(RectF(8f, 300f, W - 8f, 302f))
                ring(c, f, ink, white, metallic, H - 100f)
            }
            1 -> {
                // Paperback: a printed label and a colour band near the foot.
                val label = Paint().apply { color = 0xFFF7F3EA.toInt() }
                if (st.cloth != 0xFFF2EEE4.toInt() && st.cloth != 0xFFE9E1CF.toInt()) c.drawRect(6f, 40f, W - 6f, 300f, label)
                c.drawRect(0f, H - 120f, W.toFloat(), H - 84f, Paint().apply { color = st.accent })
                typeBlock(c, f, ink, white, metallic, 60f, 5 + rnd.nextInt(4), rnd)
                c.drawRect(W / 2f - 9f, H - 60f, W / 2f + 9f, H - 42f, Paint().apply { color = st.accent })
            }
            2 -> {
                // Two-tone: a darker lower panel, foil title on the upper.
                c.drawRect(0f, H * .62f, W.toFloat(), H.toFloat(), Paint().apply { color = st.accent })
                mark(RectF(0f, H * .62f - 2f, W.toFloat(), H * .62f + 1f))
                typeBlock(c, f, ink, white, metallic, 50f, 3 + rnd.nextInt(5), rnd)
                ring(c, f, ink, white, metallic, H - 80f)
            }
            else -> {
                // Plain with a top colour block holding the title.
                c.drawRect(0f, 0f, W.toFloat(), 150f, Paint().apply { color = darken(st.cloth, .72f) })
                typeBlock(c, f, ink, white, metallic, 30f, 3 + rnd.nextInt(3), rnd)
                mark(RectF(14f, H - 70f, W - 14f, H - 66f))
            }
        }
        // Rounded-spine shading and a little wear on the head and foot.
        c.drawRect(0f, 0f, W.toFloat(), H.toFloat(), Paint().apply { shader = LinearGradient(0f, 0f, W.toFloat(), 0f, intArrayOf(0x40000000, 0x10FFFFFF, 0x00FFFFFF, 0x48000000), floatArrayOf(0f, .38f, .6f, 1f), Shader.TileMode.CLAMP) })
        c.drawRect(0f, 0f, W.toFloat(), 8f, Paint().apply { color = 0x22FFFFFF })
        c.drawRect(0f, H - 8f, W.toFloat(), H.toFloat(), Paint().apply { color = 0x26000000 })
        return ShelfDecorSpine(spine, foil, st.cloth, if (metallic) st.foil else 0xFF000000.toInt())
    }

    /** Abstract lettering: a column of short glyph-like blocks. */
    private fun typeBlock(
        c: Canvas,
        f: Canvas,
        ink: Paint,
        white: Paint,
        metallic: Boolean,
        top: Float,
        glyphs: Int,
        rnd: java.util.Random,
    ) {
        var y = top
        val cx = W / 2f
        repeat(glyphs) {
            val gw = 14f + rnd.nextInt(10)
            val gh = 14f + rnd.nextInt(6)
            // Each glyph: two or three strokes, like a simplified character.
            val strokes = 2 + rnd.nextInt(2)
            for (s in 0 until strokes) {
                val horizontal = rnd.nextBoolean()
                val r =
                    if (horizontal) {
                        val yy = y + gh * (s + 1) / (strokes + 1)
                        RectF(cx - gw / 2, yy - 1.6f, cx + gw / 2, yy + 1.6f)
                    } else {
                        val xx = cx - gw / 2 + gw * (s + 1) / (strokes + 1)
                        RectF(xx - 1.6f, y, xx + 1.6f, y + gh)
                    }
                c.drawRect(r, ink)
                if (metallic) f.drawRect(r, white)
            }
            y += gh + 7f
        }
    }

    private fun ring(
        c: Canvas,
        f: Canvas,
        ink: Paint,
        white: Paint,
        metallic: Boolean,
        cy: Float,
    ) {
        val p = Paint(ink).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f }
        c.drawCircle(W / 2f, cy, 10f, p)
        if (metallic) f.drawCircle(W / 2f, cy, 10f, Paint(white).apply { style = Paint.Style.STROKE; strokeWidth = 2.4f })
    }

    private fun darken(
        c: Int,
        k: Float,
    ) = Color.rgb((Color.red(c) * k).toInt(), (Color.green(c) * k).toInt(), (Color.blue(c) * k).toInt())

    /** Wood albedo from [ShelfSurfaces.woodGrain], coloured between [light] and [dark]. */
    fun wood(
        light: Int,
        dark: Int,
        w: Int = 512,
        h: Int = 128,
    ): Bitmap {
        val g = ShelfSurfaces.woodGrain(w, h)
        val px = IntArray(w * h)
        for (i in px.indices) {
            val t = g[i]
            px[i] =
                Color.rgb(
                    (Color.red(light) + (Color.red(dark) - Color.red(light)) * t).toInt(),
                    (Color.green(light) + (Color.green(dark) - Color.green(light)) * t).toInt(),
                    (Color.blue(light) + (Color.blue(dark) - Color.blue(light)) * t).toInt(),
                )
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }
}
