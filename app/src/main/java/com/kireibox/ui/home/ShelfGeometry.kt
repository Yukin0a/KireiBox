package com.kireibox.ui.home

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.tan

/**
 * Design-space constants of the bunko shelf. Units are "design px" on a 284-wide portrait canvas
 * (the prototype's phone); [ShelfCamera] scales them to the real view.
 */
internal object ShelfModel {
    const val BOOK_H = 220f
    const val BOOK_D = 156f
    const val BOOK_W = 28f
    const val OBI_FRACTION = .3f
    const val RIG_ROT_X = -8f
    const val RIG_ROT_Y = 24f
    const val TURN_DEG = 56f
    const val RIG_TOP = .66f
    const val RIG_Z = -90f
    const val GAP = BOOK_W + 4f
    const val PART = 18f
    const val PULL = 20f
    const val LIFT = 10f
    const val PERSPECTIVE = 900f
    const val ORIGIN_Y = .44f
    const val DESIGN_WIDTH = 284f
    const val DESIGN_HEIGHT = 600f
    const val SHELF_DEPTH = BOOK_D + 30f

    val obiHeight: Float get() = round(BOOK_H * OBI_FRACTION)

    /** Books further than this from the scroll position are neither drawn nor textured. */
    const val DRAW_RADIUS = 6
}

/**
 * Where the scene sits in the view. Portrait centres it under the title; landscape moves it right
 * of a left column that holds the title and the start button, and lets it use more of the height.
 */
internal data class ShelfFrame(
    val centerX: Float,
    val rigTop: Float,
    val designHeight: Float,
    /** Height of the perspective vanishing point, as a fraction of the view. */
    val originY: Float = ShelfModel.ORIGIN_Y,
    val sceneScale: Float = 1f,
) {
    val landscape: Boolean get() = centerX != .5f

    companion object {
        // Portrait sits a little above the middle and slightly smaller: the title above, the cover
        // filmstrip and start button below, neither touching the pulled-out book or the glass.
        val PORTRAIT = ShelfFrame(centerX = .5f, rigTop = .56f, designHeight = ShelfModel.DESIGN_HEIGHT, originY = .35f, sceneScale = .9f)
        val LANDSCAPE = ShelfFrame(centerX = .62f, rigTop = .64f, designHeight = 480f)

        fun forView(
            widthPx: Float,
            heightPx: Float,
        ): ShelfFrame = if (widthPx > heightPx) LANDSCAPE else PORTRAIT

        /**
         * Portrait framing fitted to the room the screen leaves between the header ([topPx]) and the
         * controls ([bottomPx]): the pulled-out book clears the title, the glass edge clears the
         * filmstrip. Tall phones get the full-size shelf, 16:9 phones, phones with system bars and
         * near-square unfolded screens a smaller one, always centred in that room.
         */
        fun fitPortrait(
            widthPx: Float,
            heightPx: Float,
            topPx: Float,
            bottomPx: Float,
        ): ShelfFrame = fit(PORTRAIT, widthPx, heightPx, topPx, bottomPx, MAX_SCALE)

        /**
         * Landscape: the shelf on the right of the info panel, centred on [centerX] (a fraction of
         * the width) and fitted between [topPx] and [bottomPx] like [fitPortrait].
         */
        fun fitLandscape(
            widthPx: Float,
            heightPx: Float,
            centerX: Float,
            topPx: Float,
            bottomPx: Float,
        ): ShelfFrame = fit(LANDSCAPE.copy(centerX = centerX), widthPx, heightPx, topPx, bottomPx, ShelfLandscapeLayout.MAX_SCALE)

        private fun fit(
            base: ShelfFrame,
            widthPx: Float,
            heightPx: Float,
            topPx: Float,
            bottomPx: Float,
            maxScale: Float,
        ): ShelfFrame {
            val band = bottomPx - topPx
            if (widthPx <= 0f || heightPx <= 0f || band <= heightPx * .2f) return base
            var f = base.copy(sceneScale = 1f)
            repeat(4) {
                val (top, bottom) = verticalExtent(widthPx, heightPx, f) ?: return f
                val scale = (f.sceneScale * band / (bottom - top)).coerceIn(MIN_SCALE, maxScale)
                // Scaling keeps the vanishing point still, so predict where the extent lands, then centre it.
                val k = scale / f.sceneScale
                val o = f.originY * heightPx
                val nt = o + (top - o) * k
                val nb = o + (bottom - o) * k
                val shift = ((topPx + bottomPx) / 2f - (nt + nb) / 2f) / heightPx
                f = f.copy(sceneScale = scale, rigTop = f.rigTop + shift, originY = f.originY + shift)
            }
            return f
        }

        /** Smallest and largest portrait scene, relative to the design size. */
        const val MIN_SCALE = .6f
        const val MAX_SCALE = .95f

        /** Top of the pulled-out book and bottom of the glass board's front edge on screen, in px. */
        fun verticalExtent(
            widthPx: Float,
            heightPx: Float,
            frame: ShelfFrame,
        ): Pair<Float, Float>? {
            val cam = ShelfCamera(widthPx, heightPx, 0f, frame)
            val cover = cam.book(ShelfMotion.pose(0, 0f, 0f, true)).cover ?: return null
            val top = minOf(minOf(cover.pts[1], cover.pts[3]), minOf(cover.pts[5], cover.pts[7]))
            val bottom = cam.point(0f, 9.5f, ShelfModel.SHELF_DEPTH / 2f + BOARD_EXTRA_FRONT)[1]
            return if (bottom > top) top to bottom else null
        }
    }
}

internal data class ShelfPose(
    val x: Float,
    val y: Float,
    val z: Float,
    val rotY: Float,
    /** 0..1, how close the book is to being the selected one. */
    val near: Float,
    /** 0..1, how far the selected book has turned to face the viewer. */
    val turn: Float,
    /**
     * Sideways lean in degrees (positive = the top tips towards +x). A book leans into the gap a
     * pulled-out neighbour leaves, pivoting on the bottom corner on that side, as real books do.
     */
    val lean: Float = 0f,
)

internal object ShelfMotion {
    /** How far a book tips into the gap its pulled-out neighbour leaves. */
    const val LEAN_DEG = 2.2f

    fun clamp01(v: Float) = v.coerceIn(0f, 1f)

    fun smooth(v: Float): Float {
        val a = clamp01(v)
        return a * a * (3f - 2f * a)
    }

    /** Smoother (C2) ease, so the pull-out starts and lands without a visible kink. */
    fun smoother(v: Float): Float {
        val a = clamp01(v)
        return a * a * a * (a * (a * 6f - 15f) + 10f)
    }

    /** Small, stable per-book irregularity in -1..1 (real rows are never perfectly flush). */
    private fun jitter(
        index: Int,
        salt: Int,
    ): Float {
        var h = index * 0x27D4EB2D + salt * 0x165667B1
        h = (h xor (h ushr 15)) * 0x2C1B3C6D
        h = h xor (h ushr 13)
        return ((h and 0xFFFF) / 32767.5f) - 1f
    }

    private fun nearness(
        index: Int,
        pos: Float,
        focus: Float,
    ): Float = smooth(1f - abs(index - pos) * 1.5f) * focus

    /** Pull-out progress (0 = in the row, 1 = fully out) for a given nearness. */
    private fun pullOf(a: Float) = smoother(a * 1.8f)

    /**
     * Pose of book [index] when the shelf scrolls to [pos]. The book first slides straight out of
     * the row along its own depth (phase 1) — it never drifts sideways while any part of it is
     * still between its neighbours, so it cannot cut through them — and only once it is clear does
     * it turn and glide to the middle of the screen (phase 2). Neighbours part a little and tip
     * into the gap it leaves.
     *
     * [focus] (0..1) scales the whole pull-out: while the shelf is flicked quickly it drops, so the
     * row glides by with only a hint of the passing books, and the chosen one slides out as the
     * shelf comes to rest.
     */
    fun pose(
        index: Int,
        pos: Float,
        timeSec: Float,
        reducedMotion: Boolean,
        focus: Float = 1f,
        /**
         * Extra room (design px) the books left of the chosen one move aside. The pulled-out book
         * turns its cover towards them; on a wide landscape screen they step out from behind it,
         * so both neighbours stay in view.
         */
        spread: Float = 0f,
    ): ShelfPose {
        val d = index - pos
        val a = nearness(index, pos, focus)
        val p1 = pullOf(a)
        val p2 = smoother(a * 1.8f - .8f)
        val out = ShelfModel.BOOK_D + ShelfModel.PULL
        val z = p1 * out
        val tanY = tan(Math.toRadians(ShelfModel.RIG_ROT_Y.toDouble())).toFloat()
        // The sideways glide that brings the book back to the centre of the view happens only in
        // phase 2, when the book is in front of the row.
        val x = index * ShelfModel.GAP + d.coerceIn(-1f, 1f) * ShelfModel.PART - tanY * out * p2 + (-d).coerceIn(0f, 1f) * -spread
        val bob = if (reducedMotion) 0f else p2 * sin(timeSec * 1.3f) * 1.8f
        val sway = if (reducedMotion) 0f else p2 * sin(timeSec * .9f + .7f) * 1.5f
        // Standing books: a hair out of line in depth and angle. Fades as the book is picked.
        val rest = 1f - clamp01(a * 2f)
        val zJitter = rest * jitter(index, 1) * 1.6f
        val rotJitter = rest * jitter(index, 2) * .7f

        // Lean into an emptied neighbour slot, once that neighbour has mostly left the row.
        fun gone(j: Int) = smooth((pullOf(nearness(j, pos, focus)) - .35f) / .55f)
        val lean = if (p1 > .05f) 0f else LEAN_DEG * (gone(index + 1) - gone(index - 1)) * (1f - p1 * 20f).coerceIn(0f, 1f)
        return ShelfPose(
            x = x,
            y = -ShelfModel.BOOK_H / 2f - p2 * ShelfModel.LIFT + bob,
            z = z + zJitter,
            rotY = p2 * ShelfModel.TURN_DEG + sway + rotJitter,
            near = a,
            turn = p2,
            lean = lean,
        )
    }
}

/**
 * Back-to-front order of the books, exact for boxes that do not intersect. Each book's footprint
 * on the shelf is a rectangle; two disjoint rectangles always have a separating line along one of
 * their edge normals, and of two books standing either side of a vertical plane, the one on the
 * eye's side is in front. Sorting by mean depth is not enough: while a book slides out of the row,
 * its centre comes nearer than its neighbour's long before the part of it still between them does,
 * and it would be painted over that neighbour. Allocation-free; one instance is reused per frame.
 */
internal class ShelfDrawOrder(capacity: Int = 2 * ShelfModel.DRAW_RADIUS + 1) {
    private var cap = capacity
    private var corners = FloatArray(cap * 8)
    private var axes = FloatArray(cap * 4)
    private var depth = FloatArray(cap)
    private var front = Array(cap) { BooleanArray(cap) }
    private var used = BooleanArray(cap)
    private var out = IntArray(cap)
    private val scratch = ArrayList<Pair<Int, ShelfBookQuads>>(cap)

    private fun ensure(n: Int) {
        if (n <= cap) return
        cap = n
        corners = FloatArray(cap * 8)
        axes = FloatArray(cap * 4)
        depth = FloatArray(cap)
        front = Array(cap) { BooleanArray(cap) }
        used = BooleanArray(cap)
        out = IntArray(cap)
    }

    /** Footprint corners (x, z) of a book in [pose], with a hair of margin. */
    private fun footprint(
        k: Int,
        pose: ShelfPose,
    ) {
        val r = Math.toRadians(pose.rotY.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        val hw = ShelfModel.BOOK_W / 2f
        val hd = ShelfModel.BOOK_D / 2f
        var i = 0
        for ((lx, lz) in CORNERS) {
            corners[k * 8 + i] = lx * hw * c + lz * hd * s + pose.x
            corners[k * 8 + i + 1] = -lx * hw * s + lz * hd * c + pose.z
            i += 2
        }
        // Edge normals: the book's local x and z axes.
        axes[k * 4] = c
        axes[k * 4 + 1] = -s
        axes[k * 4 + 2] = s
        axes[k * 4 + 3] = c
    }

    /** True when book [b] is in front of book [a] as seen from ([ex], [ez]); null if undecided. */
    private fun bInFront(
        a: Int,
        b: Int,
        ex: Float,
        ez: Float,
    ): Boolean? {
        for (o in 0 until 2) {
            val owner = if (o == 0) a else b
            for (j in 0 until 2) {
                val nx = axes[owner * 4 + j * 2]
                val nz = axes[owner * 4 + j * 2 + 1]
                var minA = Float.MAX_VALUE
                var maxA = -Float.MAX_VALUE
                var minB = Float.MAX_VALUE
                var maxB = -Float.MAX_VALUE
                for (q in 0 until 4) {
                    val pa = corners[a * 8 + q * 2] * nx + corners[a * 8 + q * 2 + 1] * nz
                    val pb = corners[b * 8 + q * 2] * nx + corners[b * 8 + q * 2 + 1] * nz
                    minA = minOf(minA, pa)
                    maxA = maxOf(maxA, pa)
                    minB = minOf(minB, pb)
                    maxB = maxOf(maxB, pb)
                }
                val e = ex * nx + ez * nz
                if (maxA <= minB) return e > (maxA + minB) / 2f
                if (maxB <= minA) return e < (maxB + minA) / 2f
            }
        }
        return null
    }

    /** Reorders [items] (book index to its faces) back to front; [poses] holds each book's pose. */
    fun sort(
        items: MutableList<Pair<Int, ShelfBookQuads>>,
        poses: Map<Int, ShelfPose>,
        eye: FloatArray,
    ) {
        val n = items.size
        if (n < 2) return
        ensure(n)
        for (k in 0 until n) {
            footprint(k, poses.getValue(items[k].first))
            depth[k] = items[k].second.depth
            used[k] = false
        }
        for (a in 0 until n) {
            front[a][a] = false
            for (b in a + 1 until n) {
                val r = bInFront(a, b, eye[0], eye[1])
                // Undecided (touching or overlapping footprints): fall back to mean depth.
                val bf = r ?: (depth[b] > depth[a])
                front[a][b] = bf
                front[b][a] = !bf
            }
        }
        for (slot in 0 until n) {
            // Next to draw: the farthest book that no remaining book is behind.
            var pick = -1
            for (k in 0 until n) {
                if (used[k]) continue
                var blocked = false
                for (j in 0 until n) {
                    // front[j][k]: k is in front of j, so j has to be drawn first.
                    if (j != k && !used[j] && front[j][k]) {
                        blocked = true
                        break
                    }
                }
                if (!blocked && (pick < 0 || depth[k] < depth[pick])) pick = k
            }
            if (pick < 0) {
                // A cycle (cannot happen for disjoint boxes): take the farthest.
                for (k in 0 until n) if (!used[k] && (pick < 0 || depth[k] < depth[pick])) pick = k
            }
            used[pick] = true
            out[slot] = pick
        }
        scratch.clear()
        scratch.addAll(items)
        for (slot in 0 until n) items[slot] = scratch[out[slot]]
    }

    private companion object {
        val CORNERS = arrayOf(-1f to -1f, 1f to -1f, 1f to 1f, -1f to 1f)
    }
}

/** A projected quad: four screen points (TL, TR, BR, BL as seen from outside) plus mean depth. */
internal class ShelfQuad(
    val pts: FloatArray,
    val depth: Float,
    /** Cosine between the face normal and the key light, for shading. */
    val light: Float,
    /** Cosine between the face normal and the view axis: 1 facing the viewer, 0 edge-on. */
    val facing: Float = 1f,
    /** The face normal's screen-space x and y (right, down), for the clear-coat sheen. */
    val nx: Float = 0f,
    val ny: Float = 0f,
    /**
     * The face in world space (design units, y down, z towards the viewer), for per-pixel
     * lighting: corner 0, the edge to corner 1 (texture u), the edge to corner 3 (texture v) and
     * the unit normal, three floats each.
     */
    val world: FloatArray? = null,
) {
    /** Positive when the face points at the viewer (clockwise on a y-down screen). */
    fun signedArea(): Float {
        var s = 0f
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            s += pts[i * 2] * pts[j * 2 + 1] - pts[j * 2] * pts[i * 2 + 1]
        }
        return s / 2f
    }

    fun contains(
        x: Float,
        y: Float,
    ): Boolean {
        var sign = 0
        for (i in 0 until 4) {
            val j = (i + 1) % 4
            val cross = (pts[j * 2] - pts[i * 2]) * (y - pts[i * 2 + 1]) - (pts[j * 2 + 1] - pts[i * 2 + 1]) * (x - pts[i * 2])
            val s =
                if (cross > 0f) {
                    1
                } else if (cross < 0f) {
                    -1
                } else {
                    0
                }
            if (s == 0) continue
            if (sign == 0) {
                sign = s
            } else if (s != sign) {
                return false
            }
        }
        return true
    }
}

/** Faces of one book, already projected. Null faces point away from the viewer. */
internal class ShelfBookQuads(
    val cover: ShelfQuad?,
    val spine: ShelfQuad?,
    val top: ShelfQuad?,
    val back: ShelfQuad?,
    /** Tight, dark occlusion right under the book. */
    val contact: ShelfQuad,
    /** Wide penumbra, pushed away from the key light (to the right and back). */
    val soft: ShelfQuad,
    val depth: Float,
) {
    /** False when every face and both shadows lie outside a [w]×[h] view (with a margin). */
    fun onScreen(
        w: Float,
        h: Float,
    ): Boolean {
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var minY = Float.MAX_VALUE
        var maxY = -Float.MAX_VALUE
        for (q in arrayOf(cover, spine, top, back, soft)) {
            val p = q?.pts ?: continue
            for (k in 0 until 4) {
                minX = minOf(minX, p[k * 2])
                maxX = maxOf(maxX, p[k * 2])
                minY = minOf(minY, p[k * 2 + 1])
                maxY = maxOf(maxY, p[k * 2 + 1])
            }
        }
        val m = 64f
        return maxX > -m && minX < w + m && maxY > -m && minY < h + m
    }
}

/**
 * Perspective camera of the prototype: a CSS-like `perspective` around an origin at 44% of the
 * view height, a rig at 66% rotated by [ShelfModel.RIG_ROT_X]/[ShelfModel.RIG_ROT_Y] and pushed back
 * by [ShelfModel.RIG_Z], and a track that slides by `pos * GAP`.
 */
internal class ShelfCamera(
    viewWidthPx: Float,
    viewHeightPx: Float,
    private val pos: Float,
    private val frame: ShelfFrame = ShelfFrame.forView(viewWidthPx, viewHeightPx),
) {
    val unit: Float = (min(viewWidthPx / ShelfModel.DESIGN_WIDTH, viewHeightPx / frame.designHeight) * frame.sceneScale).coerceAtLeast(.01f)
    val designW = viewWidthPx / unit
    val designH = viewHeightPx / unit
    val originX = designW * frame.centerX
    val originY = designH * frame.originY
    val rigX = designW * frame.centerX
    val rigY = designH * frame.rigTop
    private val cx = cos(Math.toRadians(ShelfModel.RIG_ROT_X.toDouble())).toFloat()
    private val sx = sin(Math.toRadians(ShelfModel.RIG_ROT_X.toDouble())).toFloat()
    private val cy = cos(Math.toRadians(ShelfModel.RIG_ROT_Y.toDouble())).toFloat()
    private val sy = sin(Math.toRadians(ShelfModel.RIG_ROT_Y.toDouble())).toFloat()
    private val tmp = FloatArray(3)

    /** Track space → world space (rig applied), written into [out]. */
    private fun rig(
        x: Float,
        y: Float,
        z: Float,
        out: FloatArray,
    ) {
        val tx = x - pos * ShelfModel.GAP
        // rotateY then rotateX then translateZ, as in `translateZ() rotateX() rotateY()`.
        val x1 = tx * cy + z * sy
        val z1 = -tx * sy + z * cy
        val y2 = y * cx - z1 * sx
        val z2 = y * sx + z1 * cx
        out[0] = x1 + rigX
        out[1] = y2 + rigY
        out[2] = z2 + ShelfModel.RIG_Z
    }

    /**
     * The eye in track space (x, z): the point every face is seen from. Used to order the books
     * exactly ([ShelfDrawOrder]) instead of by their mean depth.
     */
    val eyeTrack: FloatArray by lazy {
        val dx = originX - rigX
        val dy = originY - rigY
        val dz = ShelfModel.PERSPECTIVE - ShelfModel.RIG_Z
        val z1 = -dy * sx + dz * cx
        val tx = dx * cy - z1 * sy
        val z = dx * sy + z1 * cy
        floatArrayOf(tx + pos * ShelfModel.GAP, z)
    }

    /** Rotates a direction by the rig only (for normals). */
    private fun rigDir(
        x: Float,
        y: Float,
        z: Float,
        out: FloatArray,
    ) {
        val x1 = x * cy + z * sy
        val z1 = -x * sy + z * cy
        out[0] = x1
        out[1] = y * cx - z1 * sx
        out[2] = y * sx + z1 * cx
    }

    /** World → screen px; returns depth (world z). */
    private fun project(
        w: FloatArray,
        out: FloatArray,
        at: Int,
    ): Float {
        val s = ShelfModel.PERSPECTIVE / (ShelfModel.PERSPECTIVE - w[2]).coerceAtLeast(1f)
        out[at] = (originX + (w[0] - originX) * s) * unit
        out[at + 1] = (originY + (w[1] - originY) * s) * unit
        return w[2]
    }

    /** Projects one track-space point to screen px. */
    fun point(
        x: Float,
        y: Float,
        z: Float,
    ): FloatArray {
        val out = FloatArray(2)
        rig(x, y, z, tmp)
        project(tmp, out, 0)
        return out
    }

    /** Projects four track-space corners (x,y,z triples) into a quad. */
    fun quad(
        corners: FloatArray,
        normal: FloatArray,
    ): ShelfQuad {
        val pts = FloatArray(8)
        val world = FloatArray(12)
        var depth = 0f
        for (i in 0 until 4) {
            rig(corners[i * 3], corners[i * 3 + 1], corners[i * 3 + 2], tmp)
            when (i) {
                0 -> {
                    world[0] = tmp[0]
                    world[1] = tmp[1]
                    world[2] = tmp[2]
                }
                1 -> {
                    world[3] = tmp[0]
                    world[4] = tmp[1]
                    world[5] = tmp[2]
                }
                3 -> {
                    world[6] = tmp[0]
                    world[7] = tmp[1]
                    world[8] = tmp[2]
                }
            }
            depth += project(tmp, pts, i * 2)
        }
        for (k in 0 until 3) {
            world[3 + k] -= world[k]
            world[6 + k] -= world[k]
        }
        rigDir(normal[0], normal[1], normal[2], tmp)
        world[9] = tmp[0]
        world[10] = tmp[1]
        world[11] = tmp[2]
        // Key light from the upper left, slightly in front.
        val light = (tmp[0] * -.35f + tmp[1] * -.55f + tmp[2] * .76f)
        return ShelfQuad(pts, depth / 4f, light, tmp[2], tmp[0], tmp[1], world)
    }

    /**
     * The book's faces. [mirror] gives its reflection in the glass shelf (y = 0 plane): the same
     * faces upside down below the board, with the texture flipped as a mirror flips it.
     */
    fun book(
        pose: ShelfPose,
        mirror: Boolean = false,
    ): ShelfBookQuads {
        val hw = ShelfModel.BOOK_W / 2f
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        val r = Math.toRadians(pose.rotY.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        // Lean (about the depth axis) pivots on the bottom corner on the side the book tips to.
        val lr = Math.toRadians(pose.lean.toDouble())
        val lc = cos(lr).toFloat()
        val ls = sin(lr).toFloat()
        val pivotX = if (pose.lean >= 0f) hw else -hw

        fun place(
            x0: Float,
            ly0: Float,
            lz: Float,
            out: FloatArray,
            at: Int
        ) {
            val rx = x0 - pivotX
            val ry = ly0 - hh
            val lx = rx * lc - ry * ls + pivotX
            val ly = rx * ls + ry * lc + hh
            out[at] = lx * c + lz * s + pose.x
            out[at + 1] = if (mirror) -(ly + pose.y) else ly + pose.y
            out[at + 2] = -lx * s + lz * c + pose.z
        }

        fun face(vararg local: Float): FloatArray {
            val out = FloatArray(12)
            for (i in 0 until 4) place(local[i * 3], local[i * 3 + 1], local[i * 3 + 2], out, i * 3)
            return out
        }

        fun dir(
            lx: Float,
            ly: Float,
            lz: Float
        ) = floatArrayOf(lx * c + lz * s, ly, -lx * s + lz * c)
        val spine = quad(face(-hw, -hh, hd, hw, -hh, hd, hw, hh, hd, -hw, hh, hd), dir(0f, 0f, 1f))
        val cover = quad(face(-hw, -hh, -hd, -hw, -hh, hd, -hw, hh, hd, -hw, hh, -hd), dir(-1f, 0f, 0f))
        val back = quad(face(hw, -hh, hd, hw, -hh, -hd, hw, hh, -hd, hw, hh, hd), dir(1f, 0f, 0f))
        val top = quad(face(-hw + 1.2f, -hh + 1.6f, -hd + 1.2f, hw - 1.2f, -hh + 1.6f, -hd + 1.2f, hw - 1.2f, -hh + 1.6f, hd - 1.4f, -hw + 1.2f, -hh + 1.6f, hd - 1.4f), dir(0f, -1f, 0f))
        // Shadows lie on the shelf top. The key light comes from the upper left and front, so the
        // penumbra falls to the right and back, further the higher the book floats.
        val footY = -.2f

        fun footprint(
            halfW: Float,
            halfD: Float,
            offX: Float,
            offZ: Float
        ): ShelfQuad {
            val sh = FloatArray(12)

            fun foot(
                lx: Float,
                lz: Float,
                at: Int
            ) {
                sh[at] = lx * c + lz * s + pose.x + offX
                sh[at + 1] = footY
                sh[at + 2] = -lx * s + lz * c + pose.z + offZ
            }
            foot(-halfW, -halfD, 0)
            foot(halfW, -halfD, 3)
            foot(halfW, halfD, 6)
            foot(-halfW, halfD, 9)
            return quad(sh, floatArrayOf(0f, -1f, 0f))
        }
        val lift = pose.turn
        val contact = footprint(hw + 3f, hd + 3f, .8f, -.6f)
        val soft = footprint(hw + 13f + lift * 16f, hd + 10f + lift * 12f, 6f + lift * 12f, -5f - lift * 9f)

        // A mirror reverses the winding, so its visible faces are the clockwise ones.
        fun visible(q: ShelfQuad) = if (mirror) q.signedArea() < 0f else q.signedArea() > 0f
        return ShelfBookQuads(
            cover = cover.takeIf(::visible),
            spine = spine.takeIf(::visible),
            top = top.takeIf(::visible),
            back = back.takeIf(::visible),
            contact = contact,
            soft = soft,
            depth = (spine.depth + cover.depth + back.depth) / 3f,
        )
    }

    /** A book's footprint, turned with it, at height [y] (a shadow on the shelf or the floor). */
    fun footprint(
        pose: ShelfPose,
        y: Float,
        halfW: Float,
        halfD: Float,
        offX: Float,
        offZ: Float,
    ): ShelfQuad {
        val r = Math.toRadians(pose.rotY.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        val out = FloatArray(12)

        fun foot(
            lx: Float,
            lz: Float,
            at: Int
        ) {
            out[at] = lx * c + lz * s + pose.x + offX
            out[at + 1] = y
            out[at + 2] = -lx * s + lz * c + pose.z + offZ
        }
        foot(-halfW, -halfD, 0)
        foot(halfW, -halfD, 3)
        foot(halfW, halfD, 6)
        foot(-halfW, halfD, 9)
        return quad(out, floatArrayOf(0f, -1f, 0f))
    }

    /** A flat strip on the floor at [y], spanning [fromX]..[toX] and [z0]..[z1] (towards the viewer). */
    fun floorStrip(
        fromX: Float,
        toX: Float,
        y: Float,
        z0: Float,
        z1: Float,
    ): ShelfQuad = quad(floatArrayOf(fromX, y, z0, toX, y, z0, toX, y, z1, fromX, y, z1), floatArrayOf(0f, -1f, 0f))

    /** The shelf board: its top surface and its front edge, spanning [fromX]..[toX] in track space. */
    fun shelfBoard(
        fromX: Float,
        toX: Float,
        /** How far towards the viewer the board reaches (a glass floor reaches much further). */
        extraFront: Float = 0f,
    ): Pair<ShelfQuad, ShelfQuad> {
        val hd0 = ShelfModel.SHELF_DEPTH / 2f
        val hd = hd0 + extraFront
        val y = .5f
        val top = quad(floatArrayOf(fromX, y, -hd0, toX, y, -hd0, toX, y, hd, fromX, y, hd), floatArrayOf(0f, -1f, 0f))
        val front = quad(floatArrayOf(fromX, y, hd, toX, y, hd, toX, y + 9f, hd, fromX, y + 9f, hd), floatArrayOf(0f, 0f, 1f))
        return top to front
    }
}
