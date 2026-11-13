package com.kireibox.ui.home

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.tan

/** The two shelf homes: 书架1 (信息层次) and 书架2 (精修细节). Same scene, different labels. */
internal enum class ShelfVariant { LAYERED, REFINED }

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
) {
    val landscape: Boolean get() = centerX != .5f

    companion object {
        // Portrait sits a little above the middle so the empty space above and below the book balances.
        val PORTRAIT = ShelfFrame(centerX = .5f, rigTop = .595f, designHeight = ShelfModel.DESIGN_HEIGHT, originY = .375f)
        val LANDSCAPE = ShelfFrame(centerX = .62f, rigTop = .64f, designHeight = 480f)

        fun forView(
            widthPx: Float,
            heightPx: Float,
        ): ShelfFrame = if (widthPx > heightPx) LANDSCAPE else PORTRAIT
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
)

internal object ShelfMotion {
    fun clamp01(v: Float) = v.coerceIn(0f, 1f)

    fun smooth(v: Float): Float {
        val a = clamp01(v)
        return a * a * (3f - 2f * a)
    }

    /**
     * Pose of book [index] when the shelf scrolls to [pos]. The book first slides fully out of
     * the row (phase 1), and only then turns (phase 2), so it never sweeps through its neighbours;
     * neighbours also part sideways while it leaves.
     */
    fun pose(
        index: Int,
        pos: Float,
        timeSec: Float,
        reducedMotion: Boolean,
    ): ShelfPose {
        val d = index - pos
        val a = smooth(1f - abs(d) * 1.5f)
        val p1 = smooth(a * 1.8f)
        val p2 = smooth(a * 1.8f - .8f)
        val z = p1 * (ShelfModel.BOOK_D + ShelfModel.PULL)
        val tanY = tan(Math.toRadians(ShelfModel.RIG_ROT_Y.toDouble())).toFloat()
        val x = index * ShelfModel.GAP + d.coerceIn(-1f, 1f) * ShelfModel.PART - tanY * z
        val bob = if (reducedMotion) 0f else p2 * sin(timeSec * 1.5f) * 2.4f
        val sway = if (reducedMotion) 0f else p2 * sin(timeSec * 1.05f) * 2.4f
        return ShelfPose(
            x = x,
            y = -ShelfModel.BOOK_H / 2f - p2 * ShelfModel.LIFT + bob,
            z = z,
            rotY = p2 * ShelfModel.TURN_DEG + sway,
            near = a,
            turn = p2,
        )
    }
}

/** A projected quad: four screen points (TL, TR, BR, BL as seen from outside) plus mean depth. */
internal class ShelfQuad(
    val pts: FloatArray,
    val depth: Float,
    /** Cosine between the face normal and the key light, for shading. */
    val light: Float,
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
            val s = if (cross > 0f) 1 else if (cross < 0f) -1 else 0
            if (s == 0) continue
            if (sign == 0) sign = s else if (s != sign) return false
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
)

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
    val unit: Float = min(viewWidthPx / ShelfModel.DESIGN_WIDTH, viewHeightPx / frame.designHeight).coerceAtLeast(.01f)
    private val designW = viewWidthPx / unit
    private val designH = viewHeightPx / unit
    private val originX = designW * frame.centerX
    private val originY = designH * frame.originY
    private val rigX = designW * frame.centerX
    private val rigY = designH * frame.rigTop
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
        var depth = 0f
        for (i in 0 until 4) {
            rig(corners[i * 3], corners[i * 3 + 1], corners[i * 3 + 2], tmp)
            depth += project(tmp, pts, i * 2)
        }
        rigDir(normal[0], normal[1], normal[2], tmp)
        // Key light from the upper left, slightly in front.
        val light = (tmp[0] * -.35f + tmp[1] * -.55f + tmp[2] * .76f)
        return ShelfQuad(pts, depth / 4f, light)
    }

    fun book(pose: ShelfPose): ShelfBookQuads {
        val hw = ShelfModel.BOOK_W / 2f
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        val r = Math.toRadians(pose.rotY.toDouble())
        val c = cos(r).toFloat()
        val s = sin(r).toFloat()
        fun place(lx: Float, ly: Float, lz: Float, out: FloatArray, at: Int) {
            out[at] = lx * c + lz * s + pose.x
            out[at + 1] = ly + pose.y
            out[at + 2] = -lx * s + lz * c + pose.z
        }
        fun face(vararg local: Float): FloatArray {
            val out = FloatArray(12)
            for (i in 0 until 4) place(local[i * 3], local[i * 3 + 1], local[i * 3 + 2], out, i * 3)
            return out
        }
        fun dir(lx: Float, ly: Float, lz: Float) = floatArrayOf(lx * c + lz * s, ly, -lx * s + lz * c)
        val spine = quad(face(-hw, -hh, hd, hw, -hh, hd, hw, hh, hd, -hw, hh, hd), dir(0f, 0f, 1f))
        val cover = quad(face(-hw, -hh, -hd, -hw, -hh, hd, -hw, hh, hd, -hw, hh, -hd), dir(-1f, 0f, 0f))
        val back = quad(face(hw, -hh, hd, hw, -hh, -hd, hw, hh, -hd, hw, hh, hd), dir(1f, 0f, 0f))
        val top = quad(face(-hw + 1.2f, -hh + 1.6f, -hd + 1.2f, hw - 1.2f, -hh + 1.6f, -hd + 1.2f, hw - 1.2f, -hh + 1.6f, hd - 1.4f, -hw + 1.2f, -hh + 1.6f, hd - 1.4f), dir(0f, -1f, 0f))
        // Shadows lie on the shelf top. The key light comes from the upper left and front, so the
        // penumbra falls to the right and back, further the higher the book floats.
        val footY = -.2f
        fun footprint(halfW: Float, halfD: Float, offX: Float, offZ: Float): ShelfQuad {
            val sh = FloatArray(12)
            fun foot(lx: Float, lz: Float, at: Int) {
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
        val contact = footprint(hw + 4f, hd + 4f, 1.5f, -1f)
        val soft = footprint(hw + 22f + lift * 18f, hd + 16f + lift * 14f, 9f + lift * 10f, -7f - lift * 6f)
        return ShelfBookQuads(
            cover = cover.takeIf { it.signedArea() > 0f },
            spine = spine.takeIf { it.signedArea() > 0f },
            top = top.takeIf { it.signedArea() > 0f },
            back = back.takeIf { it.signedArea() > 0f },
            contact = contact,
            soft = soft,
            depth = (spine.depth + cover.depth + back.depth) / 3f,
        )
    }

    /** The shelf board: its top surface and its front edge, spanning [fromX]..[toX] in track space. */
    fun shelfBoard(
        fromX: Float,
        toX: Float,
    ): Pair<ShelfQuad, ShelfQuad> {
        val hd = ShelfModel.SHELF_DEPTH / 2f
        val y = .5f
        val top = quad(floatArrayOf(fromX, y, -hd, toX, y, -hd, toX, y, hd, fromX, y, hd), floatArrayOf(0f, -1f, 0f))
        val front = quad(floatArrayOf(fromX, y, hd, toX, y, hd, toX, y + 10f, hd, fromX, y + 10f, hd), floatArrayOf(0f, 0f, 1f))
        return top to front
    }
}
