package com.kireibox.ui.home

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Six swatches picked from a cover, in the spirit of AndroidX Palette (vibrant / muted × dark /
 * mid / light). The shelf home uses them by role: label rules and marks take a vibrant swatch, the
 * page tint takes a muted one. Colors are ARGB ints.
 */
internal data class ShelfSwatches(
    val vibrant: Int,
    val darkVibrant: Int,
    val lightVibrant: Int,
    val muted: Int,
    val darkMuted: Int,
    val lightMuted: Int,
)

internal object ShelfPalette {
    val DEFAULT =
        ShelfSwatches(
            vibrant = 0xFF6F7FA6.toInt(),
            darkVibrant = 0xFF3D4A6B.toInt(),
            lightVibrant = 0xFFB9C4DE.toInt(),
            muted = 0xFF7D828E.toInt(),
            darkMuted = 0xFF3A3D45.toInt(),
            lightMuted = 0xFFC9CCD3.toInt(),
        )

    private class Target(
        val lMin: Float,
        val lTarget: Float,
        val lMax: Float,
        val sMin: Float,
        val sTarget: Float,
        val sMax: Float,
    )

    private val VIBRANT = Target(.3f, .5f, .7f, .35f, 1f, 1f)
    private val DARK_VIBRANT = Target(0f, .26f, .45f, .35f, 1f, 1f)
    private val LIGHT_VIBRANT = Target(.55f, .74f, 1f, .35f, 1f, 1f)
    private val MUTED = Target(.3f, .5f, .7f, 0f, .3f, .4f)
    private val DARK_MUTED = Target(0f, .26f, .45f, 0f, .3f, .4f)
    private val LIGHT_MUTED = Target(.55f, .74f, 1f, 0f, .3f, .4f)

    private class Bucket(val hsl: FloatArray, val count: Int)

    /** [pixels] are ARGB ints of a downsampled cover (a few thousand pixels is plenty). */
    fun extract(pixels: IntArray): ShelfSwatches {
        if (pixels.isEmpty()) return DEFAULT
        val sums = HashMap<Int, LongArray>()
        for (p in pixels) {
            if ((p ushr 24) < 0x80) continue
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val key = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            val acc = sums.getOrPut(key) { LongArray(4) }
            acc[0] += r.toLong()
            acc[1] += g.toLong()
            acc[2] += b.toLong()
            acc[3] += 1
        }
        val buckets = ArrayList<Bucket>(sums.size)
        var maxCount = 1
        for (acc in sums.values) {
            val n = acc[3].toInt()
            val hsl = rgbToHsl((acc[0] / n).toInt(), (acc[1] / n).toInt(), (acc[2] / n).toInt())
            if (hsl[2] < .06f || hsl[2] > .95f) continue
            buckets += Bucket(hsl, n)
            maxCount = max(maxCount, n)
        }
        val used = HashSet<Bucket>()

        fun pick(t: Target): FloatArray? {
            var best: Bucket? = null
            var bestScore = -1f
            for (b in buckets) {
                val s = b.hsl[1]
                val l = b.hsl[2]
                if (s < t.sMin || s > t.sMax || l < t.lMin || l > t.lMax || b in used) continue
                val score = (1f - abs(s - t.sTarget)) * 3f + (1f - abs(l - t.lTarget)) * 6.5f + b.count.toFloat() / maxCount * 1.2f
                if (score > bestScore) {
                    bestScore = score
                    best = b
                }
            }
            return best?.let {
                used += it
                it.hsl.copyOf()
            }
        }
        val v = pick(VIBRANT)
        val dv = pick(DARK_VIBRANT)
        val lv = pick(LIGHT_VIBRANT)
        val m = pick(MUTED)
        val dm = pick(DARK_MUTED)
        val lm = pick(LIGHT_MUTED)
        val base = v ?: m ?: dv ?: dm ?: lv ?: lm ?: return DEFAULT

        fun fallback(t: Target): FloatArray = floatArrayOf(base[0], if (t.sTarget >= 1f) max(base[1], .45f) else min(base[1], .3f), t.lTarget)
        val vibrant = v ?: fallback(VIBRANT)
        // Role refinement: soften the muted swatches and keep the accents legible on labels.
        val darkVibrant = (dv ?: fallback(DARK_VIBRANT)).let { floatArrayOf(it[0], min(it[1], .75f), it[2].coerceIn(.28f, .4f)) }
        val lightVibrant = (lv ?: fallback(LIGHT_VIBRANT)).let { floatArrayOf(it[0], min(it[1], .8f), it[2].coerceIn(.68f, .8f)) }
        val muted = m ?: fallback(MUTED)
        val darkMuted = (dm ?: fallback(DARK_MUTED)).let { floatArrayOf(it[0], min(it[1], .42f), it[2].coerceIn(.2f, .32f)) }
        val lightMuted = (lm ?: fallback(LIGHT_MUTED)).let { floatArrayOf(it[0], min(it[1], .3f), it[2].coerceIn(.7f, .86f)) }
        return ShelfSwatches(
            vibrant = hslToArgb(vibrant),
            darkVibrant = hslToArgb(darkVibrant),
            lightVibrant = hslToArgb(lightVibrant),
            muted = hslToArgb(muted),
            darkMuted = hslToArgb(darkMuted),
            lightMuted = hslToArgb(lightMuted),
        )
    }

    fun rgbToHsl(
        r: Int,
        g: Int,
        b: Int,
    ): FloatArray {
        val rf = r / 255f
        val gf = g / 255f
        val bf = b / 255f
        val mx = max(rf, max(gf, bf))
        val mn = min(rf, min(gf, bf))
        val l = (mx + mn) / 2f
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > .5f) d / (2f - mx - mn) else d / (mx + mn)
        var h =
            when (mx) {
                rf -> (gf - bf) / d + (if (gf < bf) 6f else 0f)
                gf -> (bf - rf) / d + 2f
                else -> (rf - gf) / d + 4f
            }
        h /= 6f
        return floatArrayOf(h, s, l)
    }

    fun hslToArgb(hsl: FloatArray): Int {
        val h = hsl[0]
        val s = hsl[1]
        val l = hsl[2]

        fun hue(
            p: Float,
            q: Float,
            tIn: Float,
        ): Float {
            var t = tIn
            if (t < 0f) t += 1f
            if (t > 1f) t -= 1f
            return when {
                t < 1f / 6f -> p + (q - p) * 6f * t
                t < .5f -> q
                t < 2f / 3f -> p + (q - p) * (2f / 3f - t) * 6f
                else -> p
            }
        }
        val (r, g, b) =
            if (s == 0f) {
                Triple(l, l, l)
            } else {
                val q = if (l < .5f) l * (1f + s) else l + s - l * s
                val p = 2f * l - q
                Triple(hue(p, q, h + 1f / 3f), hue(p, q, h), hue(p, q, h - 1f / 3f))
            }

        fun ch(x: Float) = (x * 255f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(r) shl 16) or (ch(g) shl 8) or ch(b)
    }
}
