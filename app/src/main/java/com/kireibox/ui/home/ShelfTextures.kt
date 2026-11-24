package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import com.kireibox.data.GamePlayState
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** What a book's jacket, spine and obi print; everything comes from the library record. */
internal data class ShelfBookInfo(
    val id: Long,
    val title: String,
    /** Big obi number and its unit, e.g. 12 + 小时, or 45 + 分钟. */
    val playNumber: String,
    val playUnit: String,
    val lastPlayed: String,
    /** 1-based position on the shelf. */
    val index: Int,
    /** 1-based rank by play time among the shelf's books. */
    val rank: Int,
    val total: Int,
    /** Share of the longest play time on the shelf, 0..1. */
    val share: Float,
    val longestLabel: String,
    /** 未玩 / 在玩 / 已通关, printed on the obi as a stamp. */
    val state: GamePlayState = GamePlayState.UNPLAYED,
)

internal class ShelfTextures(
    val cover: Bitmap,
    val spine: Bitmap,
    val swatches: ShelfSwatches,
    /** The paper label on the spine as a uv rect (u0, v0, u1, v1, v down), for the 3D material. */
    val spineLabel: FloatArray = floatArrayOf(0f, 0f, 0f, 0f),
)

/** Light mode: off-white labels on a greyed warm page. Dark mode: grey labels on near-black. */
internal class ShelfInk(dark: Boolean, swatches: ShelfSwatches) {
    val label: Int = if (dark) 0xFF2E2F35.toInt() else 0xFFF8F6F1.toInt()
    val ink: Int = if (dark) 0xFFECEAE5.toInt() else 0xFF1A1A1D.toInt()
    val sub: Int = if (dark) 0xFF9D9CA3.toInt() else 0xFF86837C.toInt()
    val accent: Int = if (dark) swatches.lightVibrant else swatches.darkVibrant
}

/** Where the paper label sits on the spine; shared by the painter and the baked material. */
internal object ShelfSpineLayout {
    /**
     * Title label rect (left, top, right, bottom) on a spine [wf] wide and [h] tall, in its
     * pixels: in the middle of the spine, the cover art showing round it.
     */
    fun panel(
        wf: Float,
        h: Float,
        em: Float,
        obh: Float,
    ): FloatArray = floatArrayOf(.32f * em, .85f * em, wf - .32f * em, h - obh - .55f * em)

    /** The same rect as uv (u0, v0, u1, v1, v down). */
    fun labelUv(): FloatArray {
        val w = ShelfModel.BOOK_W
        val h = ShelfModel.BOOK_H
        val r = panel(w, h, h / 20f, ShelfModel.obiHeight)
        return floatArrayOf(r[0] / w, r[1] / h, r[2] / w, r[3] / h)
    }
}

internal object ShelfPlayLabels {
    private const val HOUR_MS = 3_600_000L
    private const val MINUTE_MS = 60_000L

    fun number(totalMs: Long): Pair<String, String> =
        when {
            totalMs >= HOUR_MS -> (totalMs / HOUR_MS).toString() to "小时"
            totalMs >= MINUTE_MS -> (totalMs / MINUTE_MS).toString() to "分钟"
            else -> "0" to "小时"
        }

    fun longest(totalMs: Long): String = number(totalMs).let { "${it.first} ${it.second}" }
}

/** Spine title fitting, kept free of Android types so it is unit-testable. */
internal object ShelfText {
    /** Vertical ellipsis used when a title does not fit the spine label. */
    const val VERTICAL_ELLIPSIS = "︙"

    /**
     * Characters of [title] that fit [slots] vertical slots; a longer title keeps `slots - 1`
     * characters and ends with [VERTICAL_ELLIPSIS].
     */
    fun fitVertical(
        title: String,
        slots: Int,
    ): List<String> {
        val chars = title.trim().codePoints().toArray().map { String(Character.toChars(it)) }.filter { it.isNotBlank() }
        if (slots <= 0) return emptyList()
        if (chars.size <= slots) return chars
        return chars.take(max(0, slots - 1)) + VERTICAL_ELLIPSIS
    }
}

/**
 * Paints a book's two visible textures — the front jacket (cover + obi) and the spine (art strip,
 * paper label, obi band) — into bitmaps once, so each frame only maps them onto projected quads.
 */
internal object ShelfTexturePainter {
    private val serifBold = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    private val serif = Typeface.create(Typeface.SERIF, Typeface.NORMAL)
    private val mono = Typeface.MONOSPACE
    private val sansLight = Typeface.create("sans-serif-light", Typeface.NORMAL)
    private val sansMedium = Typeface.create("sans-serif-medium", Typeface.NORMAL)

    fun paint(
        info: ShelfBookInfo,
        cover: Bitmap?,
        swatches: ShelfSwatches,
        dark: Boolean,
        pxPerUnit: Float,
        bakeMaterial: Boolean = false,
    ): ShelfTextures {
        val k = pxPerUnit.coerceIn(1f, 3.5f)
        val ink = ShelfInk(dark, swatches)
        val coverBmp = paintCover(info, cover, swatches, ink, k)
        val spineBmp = paintSpine(info, cover, swatches, ink, k)
        if (bakeMaterial) {
            // Below Android 13: the shelf material, lit once here instead of by the GPU every frame.
            val h = coverBmp.height.toFloat()
            val obh = ShelfModel.obiHeight * k
            val em = ShelfModel.BOOK_H / 20f * k
            bake(coverBmp, k, listOf(RectF(0f, h - obh, coverBmp.width.toFloat(), h)))
            val sw = spineBmp.width.toFloat()
            val panel = ShelfSpineLayout.panel(sw, h, em, obh)
            bake(spineBmp, k, listOf(RectF(panel[0], panel[1], panel[2], panel[3]), RectF(0f, h - obh, sw, h)))
        }
        return ShelfTextures(
            cover = coverBmp,
            spine = spineBmp,
            swatches = swatches,
            spineLabel = ShelfSpineLayout.labelUv(),
        )
    }

    private val jacketMap: IntArray by lazy { ShelfSurfaces.jacket() }
    private val paperMap: IntArray by lazy { ShelfSurfaces.paper() }

    /**
     * Bakes the shelf's surface material into a flat texture, the way a normal map is baked into a
     * light map: the linen emboss on the printed jacket and the fibre relief of the paper parts
     * ([paper]: obi, spine label), lit by a key light up left, in front, plus the faint clear-coat
     * glint of the jacket laminate. Tiles are 42 and 64 design units.
     * Runs once per book off the UI thread, so the 2D shelves pay nothing per frame.
     */
    private fun bake(
        bmp: Bitmap,
        k: Float,
        paper: List<RectF>,
    ) {
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        val size = ShelfSurfaces.SIZE
        // Texture space: x right, y down, z towards the viewer.
        val ll = sqrt(.42f * .42f + .5f * .5f + .76f * .76f)
        val lx = -.42f / ll
        val ly = -.5f / ll
        val lz = .76f / ll
        val hl = sqrt(lx * lx + ly * ly + (lz + 1f) * (lz + 1f))
        val hx = lx / hl
        val hy = ly / hl
        val hz = (lz + 1f) / hl

        fun glint(d: Float): Float {
            val d3 = d * d * d
            val d6 = d3 * d3
            val d12 = d6 * d6
            val d24 = d12 * d12
            return d24 * d24
        }
        val flatGlint = glint(hz)
        val jStep = size / (42f * k)
        val pStep = size / (64f * k)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val fx = x + .5f
                val fy = y + .5f
                val onPaper = paper.any { it.contains(fx, fy) }
                val step = if (onPaper) pStep else jStep
                val m = (if (onPaper) paperMap else jacketMap)[Math.floorMod((y * step).toInt(), size) * size + Math.floorMod((x * step).toInt(), size)]
                val bump = if (onPaper) .028f else .03f
                var nx = (((m shr 16) and 0xFF) / 127.5f - 1f) * bump
                var ny = (((m shr 8) and 0xFF) / 127.5f - 1f) * bump
                var nz = (m and 0xFF) / 127.5f - 1f
                val nl = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-4f)
                nx /= nl
                ny /= nl
                nz /= nl
                val shade = 1f + (((nx * lx + ny * ly + nz * lz) / lz) - 1f).coerceIn(-.3f, .3f) * .7f
                val albedo = 1f + ((m ushr 24) / 255f - .5f) * (if (onPaper) .012f else .005f)
                val spec = if (onPaper) 0f else (glint((nx * hx + ny * hy + nz * hz).coerceAtLeast(0f)) - flatGlint) * 14f
                val c = px[y * w + x]
                val f = shade * albedo
                val r = (((c shr 16) and 0xFF) * f + spec).toInt().coerceIn(0, 255)
                val g = (((c shr 8) and 0xFF) * f + spec).toInt().coerceIn(0, 255)
                val b = ((c and 0xFF) * f + spec).toInt().coerceIn(0, 255)
                px[y * w + x] = (c and 0xFF000000.toInt()) or (r shl 16) or (g shl 8) or b
            }
        }
        bmp.setPixels(px, 0, w, 0, 0, w, h)
    }

    private fun paint(color: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }

    /** Fine paper grain: a fixed noise tile of faint light and dark specks. */
    private val grain: Bitmap by lazy {
        val n = 96
        val rnd = java.util.Random(7)
        val px =
            IntArray(n * n) {
                val v = rnd.nextInt(256)
                when {
                    v > 214 -> ((v - 214) * 9 / 41 shl 24) or 0xFFFFFF
                    v < 42 -> ((42 - v) * 10 / 42) shl 24
                    else -> 0
                }
            }
        Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
    }

    /**
     * Finishes a printed surface: lifts the blacks a little (printed ink never reaches pure black)
     * and adds a faint catch-light on the top edge. No edge darkening and no grain here: the
     * lighting shades the book, and paper grain belongs only on the paper parts ([paperGrain]).
     */
    private fun matteFinish(
        c: Canvas,
        w: Float,
        em: Float,
        lift: Boolean,
        h: Float,
    ) {
        if (lift) c.drawRect(0f, 0f, w, h, paint(0x0DF4EFE6))
        val e = .28f * em
        c.drawRect(0f, 0f, w, e, Paint().apply { shader = LinearGradient(0f, 0f, 0f, e, 0x2EFFFFFF, 0, Shader.TileMode.CLAMP) })
    }

    /** Paper grain on the paper parts only (labels and obi), never on the printed art. */
    private fun paperGrain(
        c: Canvas,
        r: RectF,
    ) {
        c.drawRect(
            r,
            Paint().apply {
                alpha = 24
                shader = android.graphics.BitmapShader(grain, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        )
    }

    private fun text(
        color: Int,
        sizePx: Float,
        typeface: Typeface,
        spacingEm: Float = 0f,
    ) = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.color = color
        textSize = sizePx
        this.typeface = typeface
        letterSpacing = spacingEm
    }

    private fun withAlpha(
        color: Int,
        alpha: Float,
    ) = Color.argb((alpha * 255).roundToInt().coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun drawCoverCrop(
        c: Canvas,
        cover: Bitmap?,
        dst: RectF,
        fallback: Int,
        focusY: Float = .3f,
        alignLeft: Boolean = false,
        /** Horizontal position of the crop in the cover, 0 = left edge .. 1 = right edge. */
        alignX: Float = if (alignLeft) 0f else .5f,
    ) {
        if (cover == null || cover.width <= 0 || cover.height <= 0) {
            c.drawRect(dst, paint(fallback))
            return
        }
        val scale = max(dst.width() / cover.width, dst.height() / cover.height)
        val sw = dst.width() / scale
        val sh = dst.height() / scale
        val sx = ((cover.width - sw) * alignX).coerceAtLeast(0f)
        val sy = ((cover.height - sh) * focusY).coerceAtLeast(0f)
        val src = Rect(sx.roundToInt(), sy.roundToInt(), (sx + sw).roundToInt().coerceAtMost(cover.width), (sy + sh).roundToInt().coerceAtMost(cover.height))
        c.drawBitmap(cover, src, dst, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
    }

    // ---------------------------------------------------------------- front jacket + obi

    private fun paintCover(
        info: ShelfBookInfo,
        cover: Bitmap?,
        swatches: ShelfSwatches,
        ink: ShelfInk,
        k: Float,
    ): Bitmap {
        val w = (ShelfModel.BOOK_D * k).roundToInt()
        val h = (ShelfModel.BOOK_H * k).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val em = ShelfModel.BOOK_H / 20f * k
        drawCoverCrop(c, cover, RectF(0f, 0f, w.toFloat(), h.toFloat()), swatches.darkMuted)
        // Light from the left, hinge crease on the right (the spine side of a right-bound bunko).
        // The jacket's fold over the board edge on the spine side: a narrow, soft crease.
        c.drawRect(w - .3f * em, 0f, w.toFloat(), h.toFloat(), Paint().apply { shader = LinearGradient(w - .3f * em, 0f, w.toFloat(), 0f, 0, 0x1F000000, Shader.TileMode.CLAMP) })
        matteFinish(c, w.toFloat(), em, lift = true, h = h.toFloat())
        val obh = ShelfModel.obiHeight * k
        val top = h - obh
        c.save()
        c.translate(0f, top)
        c.drawRect(0f, 0f, w.toFloat(), obh, paint(ink.label))
        c.drawRect(0f, 0f, w.toFloat(), max(1f, .5f * k), paint(0x14000000))
        obi(c, info, ink, w.toFloat(), em, k)
        // A soft top sheen, as on a printed paper band.
        c.drawRect(0f, 0f, w.toFloat(), obh, Paint().apply { shader = LinearGradient(0f, 0f, 0f, obh, intArrayOf(0x14FFFFFF, 0, 0x0F000000), floatArrayOf(0f, .3f, 1f), Shader.TileMode.CLAMP) })
        paperGrain(c, RectF(0f, 0f, w.toFloat(), obh))
        // The obi is a separate band: a thin, faint shadow line where it wraps over the jacket.
        c.drawRect(0f, 0f, w.toFloat(), max(1f, .6f * k), paint(0x14000000))
        c.restore()
        return bmp
    }

    /** The obi: big number + the play-state stamp, a share-of-longest bar, last played + longest on the shelf. */
    private fun obi(
        c: Canvas,
        info: ShelfBookInfo,
        ink: ShelfInk,
        w: Float,
        em: Float,
        k: Float,
    ) {
        val padX = .8f * em
        val big = text(ink.ink, 2.2f * em, serif, -.02f)
        var y = .65f * em + big.textSize * .82f
        c.drawText(info.playNumber, padX, y, big)
        val unit = text(ink.ink, .58f * em, serifBold)
        c.drawText(info.playUnit, padX + big.measureText(info.playNumber) + .3f * em, y, unit)
        obiStamp(c, info.state, ink, w - padX, y - big.textSize * .3f, em)
        y += .55f * em
        val trackH = .18f * em
        val track = RectF(padX, y, w - padX, y + trackH)
        c.drawRoundRect(track, trackH / 2, trackH / 2, paint(withAlpha(ink.ink, .12f)))
        val fill = RectF(padX, y, padX + (w - 2 * padX) * info.share.coerceIn(0f, 1f), y + trackH)
        if (fill.width() > 0f) c.drawRoundRect(fill, trackH / 2, trackH / 2, paint(ink.accent))
        y += trackH + .4f * em + .46f * em
        val small = text(ink.sub, .46f * em, sansLight, .06f)
        c.drawText("上次游玩 ${info.lastPlayed}", padX, y, small)
        small.textAlign = Paint.Align.RIGHT
        c.drawText("书架最长 ${info.longestLabel}", w - padX, y, small)
    }

    /**
     * The play state, right-aligned on the obi's first line like a printed stamp: the app's ring
     * mark (empty / half / filled with a tick) in the band's ink, 在玩 in the cover's accent, and
     * its word beside it. [right] is the stamp's right edge, [cy] its vertical centre.
     */
    private fun obiStamp(
        c: Canvas,
        state: GamePlayState,
        ink: ShelfInk,
        right: Float,
        cy: Float,
        em: Float,
    ) {
        val word = text(if (state == GamePlayState.UNPLAYED) ink.sub else ink.ink, .4f * em, sansMedium, .12f).apply { textAlign = Paint.Align.RIGHT }
        c.drawText(state.label, right, cy + word.textSize * .36f, word)
        val d = .46f * em
        val stroke = d * .13f
        val cx = right - word.measureText(state.label) - .22f * em - d / 2f
        val r = d / 2f - stroke / 2f
        val tint =
            when (state) {
                GamePlayState.UNPLAYED -> ink.sub
                GamePlayState.PLAYING -> ink.accent
                GamePlayState.CLEARED -> ink.ink
            }
        val ring =
            Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = tint
                style = Paint.Style.STROKE
                strokeWidth = stroke
            }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = tint }
        when (state) {
            GamePlayState.UNPLAYED -> c.drawCircle(cx, cy, r, ring)
            GamePlayState.PLAYING -> {
                c.drawCircle(cx, cy, r, ring)
                val inner = r - stroke * .9f
                c.drawArc(RectF(cx - inner, cy - inner, cx + inner, cy + inner), -90f, 180f, true, fill)
            }
            GamePlayState.CLEARED -> {
                c.drawCircle(cx, cy, d / 2f, fill)
                val tick =
                    Path().apply {
                        moveTo(cx - d * .21f, cy + d * .01f)
                        lineTo(cx - d * .05f, cy + d * .17f)
                        lineTo(cx + d * .23f, cy - d * .15f)
                    }
                c.drawPath(
                    tick,
                    Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = ink.label
                        style = Paint.Style.STROKE
                        strokeWidth = d * .13f
                        strokeCap = Paint.Cap.ROUND
                        strokeJoin = Paint.Join.ROUND
                    },
                )
            }
        }
    }

    // ---------------------------------------------------------------- spine

    private fun mix(
        a: Int,
        b: Int,
        t: Float,
    ): Int {
        fun ch(sh: Int) = (((a shr sh) and 0xFF) * (1f - t) + ((b shr sh) and 0xFF) * t).roundToInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun luma(c: Int) = (.2126f * Color.red(c) + .7152f * Color.green(c) + .0722f * Color.blue(c)) / 255f

    /**
     * The spine panel's printed colour: the obi's paper white (light) or graphite (dark), tinted a
     * breath towards the cover's own colour so each spine is quietly its own.
     */
    internal fun spineColor(
        swatches: ShelfSwatches,
        dark: Boolean,
    ): Int =
        if (dark) {
            mix(0xFF2A2B31.toInt(), swatches.darkMuted, .3f)
        } else {
            mix(0xFFFAF9F6.toInt(), swatches.lightVibrant, .14f)
        }

    /**
     * The spine: the cover art carries on round it from the jacket's spine edge, and a clean label
     * sits in the middle (a breath of the cover's colour, softly rounded, no frame, no shadow, no
     * ornament), holding an accent square, the title, a rule and a serif shelf number. The 3D
     * lighting shades it.
     */
    private fun paintSpine(
        info: ShelfBookInfo,
        cover: Bitmap?,
        swatches: ShelfSwatches,
        ink: ShelfInk,
        k: Float,
    ): Bitmap {
        val w = (ShelfModel.BOOK_W * k).roundToInt()
        val h = (ShelfModel.BOOK_H * k).roundToInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val em = ShelfModel.BOOK_H / 20f * k
        val wf = w.toFloat()
        val hf = h.toFloat()
        val dark = luma(ink.label) < .5f
        val obh = ShelfModel.obiHeight * k
        // The art: the strip of the cover next to the spine fold, scaled to the spine above the obi.
        drawCoverCrop(c, cover, RectF(0f, 0f, wf, hf - obh), swatches.darkMuted, focusY = .3f, alignX = 1f)
        val pr = ShelfSpineLayout.panel(wf, hf, em, obh)
        val panel = RectF(pr[0], pr[1], pr[2], pr[3])
        val panelColor = spineColor(swatches, dark)
        c.drawRoundRect(panel, .12f * em, .12f * em, paint(panelColor))
        val onPanel = if (luma(panelColor) > .55f) 0xFF1E1F23.toInt() else 0xFFEDEBE6.toInt()
        val quiet = withAlpha(onPanel, .5f)
        val accent = if (dark) swatches.lightVibrant else swatches.darkVibrant
        val cx = panel.centerX()
        val titlePaint = text(onPanel, .8f * em, serifBold).apply { textAlign = Paint.Align.CENTER }
        val sq = .42f * em
        c.drawRect(cx - sq / 2, panel.top + .6f * em, cx + sq / 2, panel.top + .6f * em + sq, paint(accent))
        val y = panel.top + .6f * em + sq + .5f * em
        val ix = text(onPanel, 1.05f * em, serif, -.02f).apply { textAlign = Paint.Align.CENTER }
        val ixBase = panel.bottom - .55f * em
        c.drawText("%02d".format(info.index), cx, ixBase, ix)
        val ruleY = ixBase - ix.textSize * .8f - .4f * em
        c.drawRect(cx - .4f * em, ruleY, cx + .4f * em, ruleY + max(1f, .05f * em), paint(quiet))
        val bottomBlock = ruleY - .45f * em
        val step = titlePaint.textSize * 1.14f
        val slots = floor((bottomBlock - y) / step).toInt()
        drawStack(c, ShelfText.fitVertical(info.title, slots), cx, y, step, titlePaint)
        // The obi band, wrapping round from the jacket.
        c.drawRect(0f, hf - obh, wf, hf, paint(ink.label))
        paperGrain(c, RectF(0f, hf - obh, wf, hf))
        c.drawRect(0f, hf - obh, wf, hf - obh + max(1f, .4f * k), paint(0x12000000))
        val brand = text(ink.sub, .32f * em, mono).apply { textAlign = Paint.Align.CENTER }
        drawStack(c, "KIREI".map { it.toString() }, wf / 2f, hf - obh + (obh - 5 * brand.textSize * 1.3f) / 2f, brand.textSize * 1.3f, brand)
        return bmp
    }

    /** Draws [chars] top-down, one per slot, centred on [cx], starting at [top]. */
    private fun drawStack(
        c: Canvas,
        chars: List<String>,
        cx: Float,
        top: Float,
        step: Float,
        p: Paint,
    ) {
        var baseline = top + p.textSize * .88f
        for (ch in chars) {
            c.drawText(ch, cx, baseline, p)
            baseline += step
        }
    }
}
