package com.kireibox.ui.home

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Tileable surface maps for the 书架3 materials, generated once on the CPU. Each map is an ARGB
 * pixel array: rgb holds a tangent-space normal (0.5 + 0.5·n) and alpha a faint albedo variation.
 *
 * - [jacket]: the printed jacket — a fine linen emboss (warp and weft threads with a little
 *   irregularity) under a soft stipple, as on embossed matte bunko jackets.
 * - [paper]: the spine label and the obi — uncoated paper: cloudy fibre mottling plus short
 *   scattered fibres, rougher and less regular than the jacket.
 */
internal object ShelfSurfaces {
    const val SIZE = 256

    fun jacket(size: Int = SIZE): IntArray {
        val fine = Lattice(size, 64, 11)
        val wobble = Lattice(size, 16, 12)
        val slub = Lattice(size, 32, 13)
        val period = 8f
        val h = FloatArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val fx = x.toFloat()
                val fy = y.toFloat()
                // Threads are not quite straight and vary in thickness along their length.
                val warp = .5f + .5f * sin(2f * PI.toFloat() * (fx + 1.3f * wobble.at(fx, fy)) / period)
                val weft = .5f + .5f * sin(2f * PI.toFloat() * (fy + 1.3f * wobble.at(fy + 97f, fx)) / period)
                val thick = .7f + .3f * slub.at(fx, fy * 2f)
                val thick2 = .7f + .3f * slub.at(fx * 2f + 31f, fy)
                // Over-under: where the weft is on top the warp sinks, and vice versa.
                val cell = (floor(fx / period) + floor(fy / period)).toInt() and 1
                val top = if (cell == 0) warp * thick * 1.1f + weft * thick2 * .8f else warp * thick * .8f + weft * thick2 * 1.1f
                h[y * size + x] = top * .55f + fine.at(fx * 4f, fy * 4f) * .35f
            }
        }
        return encode(h, size, strength = 1.6f, albedo = .5f)
    }

    fun paper(size: Int = SIZE): IntArray {
        val cloud = Lattice(size, 8, 21)
        val mid = Lattice(size, 32, 22)
        val fine = Lattice(size, 128, 23)
        val h = FloatArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                val fx = x.toFloat()
                val fy = y.toFloat()
                h[y * size + x] = cloud.at(fx, fy) * .35f + mid.at(fx, fy) * .35f + fine.at(fx, fy) * .3f
            }
        }
        // Short fibres: thin raised strands at random angles, wrapped around the tile.
        val rnd = java.util.Random(24)
        repeat(size * 4) {
            val cx = rnd.nextFloat() * size
            val cy = rnd.nextFloat() * size
            val ang = rnd.nextFloat() * PI.toFloat()
            val len = 5f + rnd.nextFloat() * 18f
            val amp = .25f + rnd.nextFloat() * .45f
            val dx = cos(ang)
            val dy = sin(ang)
            val steps = (len * 2f).toInt()
            for (s in 0..steps) {
                val t = s / steps.toFloat() - .5f
                val px = cx + dx * len * t
                val py = cy + dy * len * t
                val fade = 1f - (2f * t) * (2f * t)
                for (oy in -1..1) {
                    for (ox in -1..1) {
                        val ix = Math.floorMod((px + ox).toInt(), size)
                        val iy = Math.floorMod((py + oy).toInt(), size)
                        val d2 = (ox * ox + oy * oy).toFloat()
                        val i = iy * size + ix
                        h[i] = maxOf(h[i], h[i] * .6f + amp * fade * exp(-d2 * 1.4f))
                    }
                }
            }
        }
        return encode(h, size, strength = 2.4f, albedo = .9f)
    }

    /**
     * Tileable wood grain, 0..1 per pixel, [w] along the grain by [h] across it: long gently
     * wandering growth rings with darker latewood lines, fine pores and an occasional figure.
     */
    fun woodGrain(
        w: Int = 512,
        h: Int = 128,
    ): FloatArray {
        val warp = Lattice(w, 4, 31)
        val warpY = Lattice(h, 4, 32)
        val pores = Lattice(w, 256, 33)
        val figure = Lattice(w, 8, 34)
        val out = FloatArray(w * h)
        val rings = 9f
        for (y in 0 until h) {
            for (x in 0 until w) {
                val fx = x.toFloat()
                val fy = y.toFloat()
                // Ring coordinate across the board, pushed around along the grain.
                val r = fy / h * rings + 1.6f * (warp.at(fx, fy * w / h.toFloat()) - .5f) + .6f * (warpY.at(fy, fx * h / w.toFloat()) - .5f)
                val ring = r - floor(r)
                val late = kotlin.math.exp(-((ring - .78f) * (ring - .78f)) / .006f)
                val pore = pores.at(fx, fy * 16f)
                val fig = figure.at(fx, fy * 4f)
                out[y * w + x] = (.18f + .5f * late + .22f * (pore * pore) + .1f * fig).coerceIn(0f, 1f)
            }
        }
        return out
    }

    /** Height field → packed normal + albedo-variation map. */
    private fun encode(
        h: FloatArray,
        size: Int,
        strength: Float,
        albedo: Float,
    ): IntArray {
        var lo = Float.MAX_VALUE
        var hi = -Float.MAX_VALUE
        for (v in h) {
            if (v < lo) lo = v
            if (v > hi) hi = v
        }
        val span = (hi - lo).coerceAtLeast(1e-4f)
        val out = IntArray(size * size)
        for (y in 0 until size) {
            for (x in 0 until size) {
                fun at(ix: Int, iy: Int) = (h[Math.floorMod(iy, size) * size + Math.floorMod(ix, size)] - lo) / span
                val dx = (at(x + 1, y) - at(x - 1, y)) * strength
                val dy = (at(x, y + 1) - at(x, y - 1)) * strength
                val l = sqrt(dx * dx + dy * dy + 1f)
                val nx = -dx / l
                val ny = -dy / l
                val nz = 1f / l
                val a = (.5f + (at(x, y) - .5f) * albedo).coerceIn(0f, 1f)
                out[y * size + x] =
                    ((a * 255f).toInt() shl 24) or
                    ((((nx * .5f + .5f) * 255f).toInt() and 0xFF) shl 16) or
                    ((((ny * .5f + .5f) * 255f).toInt() and 0xFF) shl 8) or
                    (((nz * .5f + .5f) * 255f).toInt() and 0xFF)
            }
        }
        return out
    }

    /** Tileable smooth value noise on a [cells]-per-tile lattice; coordinates are in tile pixels. */
    internal class Lattice(
        private val size: Int,
        private val cells: Int,
        seed: Long,
    ) {
        private val v = FloatArray(cells * cells).also { arr -> val r = java.util.Random(seed); for (i in arr.indices) arr[i] = r.nextFloat() }

        fun at(
            x: Float,
            y: Float,
        ): Float {
            val gx = x / size * cells
            val gy = y / size * cells
            val x0 = floor(gx)
            val y0 = floor(gy)
            val tx = fade(gx - x0)
            val ty = fade(gy - y0)
            val ix = Math.floorMod(x0.toInt(), cells)
            val iy = Math.floorMod(y0.toInt(), cells)
            val ix1 = (ix + 1) % cells
            val iy1 = (iy + 1) % cells
            val a = v[iy * cells + ix] + (v[iy * cells + ix1] - v[iy * cells + ix]) * tx
            val b = v[iy1 * cells + ix] + (v[iy1 * cells + ix1] - v[iy1 * cells + ix]) * tx
            return a + (b - a) * ty
        }

        private fun fade(t: Float) = t * t * (3f - 2f * t)
    }
}
