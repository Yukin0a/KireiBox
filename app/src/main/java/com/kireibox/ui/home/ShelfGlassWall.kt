package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as NativeCanvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 书架1/2's backdrop. The shelf is a thick glass plate mounted on a wall of reeded glass (长虹玻璃)
 * held by thin brass mullions; beyond the wall is a room — a tall window with a plant in front of
 * it, a lamp, warm sun — that the reeds break into soft vertical bands. The reeds and mullions live
 * in the scene (track space), so they slide with the books; the room is further away and slides
 * slower, so scrolling makes the refraction shimmer the way real reeded glass does. The selected
 * book's colour glows in the room behind the glass, and light through the shelf throws caustics on
 * the wall below it.
 *
 * API 33+: one AGSL shader computes the wall per pixel, refraction included.
 * Older devices: the room as gradients, the reeds as a shading tile mapped in perspective.
 */
internal class ShelfGlassWall(private val dark: Boolean) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val toScreen = Matrix()
    private val toWall = Matrix()
    private val values = FloatArray(9)
    private val shader: Any? = if (Build.VERSION.SDK_INT >= 33) runCatching { RuntimeShader(AGSL) }.getOrNull() else null
    private val reedTile: Bitmap by lazy { reedTileBitmap(dark) }

    /**
     * Draws the wall over the whole canvas. [tint] is the selected book's colour (alpha = how
     * strongly it glows), centred on [tintX], [tintY] in screen px; [time] drives the plant's sway
     * and the caustics (pass a constant to freeze them).
     */
    fun draw(
        c: NativeCanvas,
        cam: ShelfCamera,
        pos: Float,
        time: Float,
        tint: Int,
        tintX: Float,
        tintY: Float,
    ) {
        val w = c.width.toFloat()
        val h = c.height.toFloat()
        // Wall-plane coordinates relative to a whole number of mullion bays near the scroll
        // position, so the shader never sees large (imprecise) track coordinates.
        val track = pos * ShelfModel.GAP
        val base = floor(track / MULLION) * MULLION
        val u0 = base - 700f
        val u1 = base + 700f
        val p0 = cam.point(u0, V_TOP, WALL_Z)
        val p1 = cam.point(u1, V_TOP, WALL_Z)
        val p2 = cam.point(u1, V_BOTTOM, WALL_Z)
        val p3 = cam.point(u0, V_BOTTOM, WALL_Z)
        val ok =
            toScreen.setPolyToPoly(
                floatArrayOf(-700f, V_TOP, 700f, V_TOP, 700f, V_BOTTOM, -700f, V_BOTTOM),
                0,
                floatArrayOf(p0[0], p0[1], p1[0], p1[1], p2[0], p2[1], p3[0], p3[1]),
                0,
                4,
            )
        val shift = track * cam.unit * ROOM_PARALLAX
        val rs = shader
        if (ok && rs != null && Build.VERSION.SDK_INT >= 33 && toScreen.invert(toWall)) {
            drawShader(c, rs as RuntimeShader, w, h, cam.unit, shift, time, tint, tintX, tintY)
        } else {
            drawFallback(c, w, h, if (ok) toScreen else null, base, cam, shift, tint, tintX, tintY)
        }
    }

    @RequiresApi(33)
    private fun drawShader(
        c: NativeCanvas,
        rs: RuntimeShader,
        w: Float,
        h: Float,
        unit: Float,
        shift: Float,
        time: Float,
        tint: Int,
        tintX: Float,
        tintY: Float,
    ) {
        toWall.getValues(values)
        rs.setFloatUniform("res", w, h)
        rs.setFloatUniform("r0", values[0], values[1], values[2])
        rs.setFloatUniform("r1", values[3], values[4], values[5])
        rs.setFloatUniform("r2", values[6], values[7], values[8])
        rs.setFloatUniform("reed", REED)
        rs.setFloatUniform("mullion", MULLION)
        rs.setFloatUniform("unit", unit)
        rs.setFloatUniform("shift", shift)
        rs.setFloatUniform("time", time)
        rs.setFloatUniform("dark", if (dark) 1f else 0f)
        rs.setFloatUniform("tintAt", tintX, tintY)
        rs.setFloatUniform(
            "tint",
            android.graphics.Color.red(tint) / 255f,
            android.graphics.Color.green(tint) / 255f,
            android.graphics.Color.blue(tint) / 255f,
            android.graphics.Color.alpha(tint) / 255f,
        )
        // The plant's leaves sway a little; their turns are computed here, not per pixel.
        val sway = sin(time * .55f) * .035f
        fun leaf(i: Int) = LEAF_ANGLES[i] + sway * LEAF_SWAY[i]
        rs.setFloatUniform("leafA", cos(leaf(0)), sin(leaf(0)), cos(leaf(1)), sin(leaf(1)))
        rs.setFloatUniform("leafB", cos(leaf(2)), sin(leaf(2)), cos(leaf(3)), sin(leaf(3)))
        rs.setFloatUniform("leafC", cos(leaf(4)), sin(leaf(4)), 1f, 0f)
        paint.shader = rs
        c.drawRect(0f, 0f, w, h, paint)
        paint.shader = null
    }

    /** Pre-33: the room as soft gradients, the reeds as a repeating shade tile laid on the wall plane. */
    private fun drawFallback(
        c: NativeCanvas,
        w: Float,
        h: Float,
        wallToScreen: Matrix?,
        base: Float,
        cam: ShelfCamera,
        shift: Float,
        tint: Int,
        tintX: Float,
        tintY: Float,
    ) {
        paint.shader =
            LinearGradient(
                0f, 0f, 0f, h,
                if (dark) 0xFF1B1E24.toInt() else 0xFFEEEAE3.toInt(),
                if (dark) 0xFF0D0F12.toInt() else 0xFFDCD5CC.toInt(),
                Shader.TileMode.CLAMP,
            )
        c.drawRect(0f, 0f, w, h, paint)
        val period = h * ROOM_PERIOD
        fun glow(cx: Float, cy: Float, r: Float, color: Int, a: Float) {
            for (k in -1..1) {
                var x = cx * h - shift
                x -= floor(x / period) * period
                x += k * period
                if (x + r * h < 0f || x - r * h > w) continue
                val inner = ((a * 255).roundToInt().coerceIn(0, 255) shl 24) or (color and 0xFFFFFF)
                paint.shader = RadialGradient(x, cy * h, r * h, inner, inner and 0xFFFFFF, Shader.TileMode.CLAMP)
                c.drawCircle(x, cy * h, r * h, paint)
            }
        }
        if (dark) {
            glow(.22f, .25f, .4f, 0x2B4A78, .55f)
            glow(.66f, .2f, .3f, 0xC07A3C, .45f)
            glow(.66f, .18f, .06f, 0xFFD39A, .9f)
        } else {
            glow(.05f, .05f, .5f, 0xFFE0B0, .55f)
            glow(.22f, .25f, .35f, 0xFFFFFF, .7f)
            glow(.68f, .26f, .3f, 0xC9DDF0, .6f)
        }
        val ta = android.graphics.Color.alpha(tint) / 255f
        if (ta > .01f) {
            val inner = ((ta * 255).roundToInt() shl 24) or (tint and 0xFFFFFF)
            paint.shader = RadialGradient(tintX, tintY, h * .3f, inner, inner and 0xFFFFFF, Shader.TileMode.CLAMP)
            c.drawCircle(tintX, tintY, h * .3f, paint)
        }
        if (wallToScreen != null) {
            // Tile x spans one reed; the tile is mapped through the wall plane's perspective.
            val local = Matrix(wallToScreen)
            local.preScale(REED / reedTile.width, 1f)
            paint.shader = BitmapShader(reedTile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { setLocalMatrix(local) }
            c.drawRect(0f, 0f, w, h, paint)
        }
        paint.shader = null
        // Brass mullions.
        var u = base - 3 * MULLION
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 5f * cam.unit * .9f
        paint.color = if (dark) 0xFF4A3F2E.toInt() else 0xFFB8A27C.toInt()
        while (u <= base + 3 * MULLION) {
            val a = cam.point(u, V_TOP, WALL_Z)
            val b = cam.point(u, V_BOTTOM, WALL_Z)
            c.drawLine(a[0], a[1], b[0], b[1], paint)
            u += MULLION
        }
        paint.style = Paint.Style.FILL
    }

    companion object {
        /** The wall stands just behind the shelf. */
        const val WALL_Z = -ShelfModel.SHELF_DEPTH / 2f - 8f

        /** Reed width and mullion spacing, design units (a book is 28 wide). */
        const val REED = 17f
        const val MULLION = REED * 22f

        /** The room slides at this fraction of the shelf's speed: it is further away. */
        const val ROOM_PARALLAX = .45f

        /** The room repeats every this many view heights along the shelf. */
        const val ROOM_PERIOD = 1.2f
        private val LEAF_ANGLES = floatArrayOf(-1.2f, -1.7f, -2.2f, -.7f, -2.65f)
        private val LEAF_SWAY = floatArrayOf(1f, 1.3f, 1f, .7f, .8f)
        private const val V_TOP = -900f
        private const val V_BOTTOM = 500f

        private fun reedTileBitmap(dark: Boolean): Bitmap {
            val n = 64
            val px = IntArray(n) { i ->
                val s = (i + .5f) / n * 2f - 1f
                val spec = exp(-((s + .45f) / .14f).let { it * it })
                val rim = exp(-((s - .82f) / .07f).let { it * it })
                val seam = ShelfMotion.smooth((kotlin.math.abs(s) - .88f) / .12f)
                val edge = s * s * s * s
                val light = (spec + rim * .45f) * (if (dark) .16f else .5f)
                val shade = seam * .16f + edge * .08f
                if (light > shade) {
                    ((light * 255).roundToInt().coerceIn(0, 255) shl 24) or 0xFFFFFF
                } else {
                    ((shade * 255).roundToInt().coerceIn(0, 255) shl 24) or (if (dark) 0x000000 else 0x24303A)
                }
            }
            return Bitmap.createBitmap(px, n, 1, Bitmap.Config.ARGB_8888)
        }

        private const val AGSL = """
uniform float2 res;
uniform float3 r0;
uniform float3 r1;
uniform float3 r2;
uniform float reed;
uniform float mullion;
uniform float unit;
uniform float shift;
uniform float time;
uniform float dark;
uniform float2 tintAt;
uniform float4 tint;
uniform float4 leafA;
uniform float4 leafB;
uniform float4 leafC;

const float PERIOD = 1.2;

// Offset from a room feature, wrapped along the shelf so the room never runs out.
float2 wd(float2 p, float2 c) {
    float dx = p.x - c.x;
    dx -= PERIOD * floor(dx / PERIOD + 0.5);
    return float2(dx, p.y - c.y);
}

float blob(float2 p, float2 c, float r) {
    float2 d = wd(p, c);
    return exp(-dot(d, d) / (r * r));
}

// An upright soft oval: a window pane.
float oval(float2 p, float2 c, float len, float wid) {
    float2 d = wd(p, c);
    float2 q = float2(d.x / len, d.y / wid);
    return exp(-dot(q, q));
}

// A leaf: a soft oval turned by (cos, sin), which the CPU computes once per frame.
float leaf(float2 p, float2 c, float2 r, float len, float wid) {
    float2 d = wd(p, c);
    float2 q = float2((r.x * d.x + r.y * d.y) / len, (-r.y * d.x + r.x * d.y) / wid);
    return exp(-dot(q, q));
}

// A plant rising from the lower left corner: long leaves fanning out of one pot.
float plant(float2 p) {
    // Only near the pot; everywhere else the leaves contribute nothing.
    if (p.y < 0.45 || abs(wd(p, float2(0.12, 0.8)).x) > 0.36) return 0.0;
    float s = leaf(p, float2(0.04, 0.70), leafA.xy, 0.12, 0.045);
    s = max(s, leaf(p, float2(0.12, 0.66), leafA.zw, 0.13, 0.05));
    s = max(s, leaf(p, float2(0.19, 0.74), leafB.xy, 0.11, 0.045));
    s = max(s, leaf(p, float2(0.0, 0.8), leafB.zw, 0.1, 0.04));
    s = max(s, leaf(p, float2(0.24, 0.84), leafC.xy, 0.09, 0.038));
    s = max(s, oval(p, float2(0.1, 0.92), 0.07, 0.06));
    return s;
}

float3 room(float2 px) {
    float y = px.y / res.y;
    float2 p = float2((px.x + shift) / res.y, y);
    float3 c;
    if (dark > 0.5) {
        c = mix(float3(0.105, 0.115, 0.14), float3(0.045, 0.05, 0.06), clamp(y, 0.0, 1.0));
        // Night through a tall window, cool blue.
        c = mix(c, float3(0.16, 0.25, 0.42), 0.75 * oval(p, float2(0.24, 0.26), 0.14, 0.4));
        c = mix(c, float3(0.26, 0.38, 0.6), 0.4 * blob(p, float2(0.26, 0.08), 0.1));
        // Warm lamps along the room, and their pools of light.
        c = mix(c, float3(0.62, 0.38, 0.19), 0.42 * blob(p, float2(0.66, 0.2), 0.3));
        c = mix(c, float3(1.0, 0.82, 0.56), 0.95 * blob(p, float2(0.66, 0.18), 0.05));
        c = mix(c, float3(0.2, 0.3, 0.46), 0.55 * oval(p, float2(0.98, 0.3), 0.1, 0.36));
        c = mix(c, float3(0.5, 0.3, 0.16), 0.32 * blob(p, float2(0.95, 0.85), 0.2));
        c = mix(c, float3(1.0, 0.86, 0.62), 0.8 * blob(p, float2(0.95, 0.83), 0.032));
        c = mix(c, float3(0.025, 0.03, 0.035), 0.85 * plant(p));
    } else {
        c = mix(float3(0.935, 0.92, 0.895), float3(0.86, 0.835, 0.8), clamp(y, 0.0, 1.0));
        // Warm sun from the left, a bright tall window, a pale sky and a lamp further along.
        c = mix(c, float3(1.0, 0.85, 0.64), 0.55 * blob(p, float2(0.0, 0.05), 0.42));
        c = mix(c, float3(1.0, 1.0, 1.0), 0.85 * oval(p, float2(0.24, 0.26), 0.14, 0.4));
        c = mix(c, float3(0.72, 0.82, 0.93), 0.7 * blob(p, float2(0.68, 0.26), 0.3));
        c = mix(c, float3(1.0, 0.8, 0.55), 0.6 * blob(p, float2(0.98, 0.7), 0.16));
        c = mix(c, float3(1.0, 1.0, 1.0), 0.7 * oval(p, float2(1.0, 0.24), 0.1, 0.34));
        c = mix(c, float3(0.36, 0.47, 0.37), 0.7 * plant(p));
    }
    // The selected book's colour, glowing behind the glass where the book is.
    float2 d = (px - tintAt) / res.y;
    c = mix(c, tint.rgb, tint.a * exp(-dot(d, d) / 0.07));
    return c;
}

// A soft spectrum, 0 = red .. 1 = violet.
float3 spectrum(float h) {
    return clamp(float3(abs(h * 4.0 - 1.5) - 0.25, 1.4 - abs(h * 4.0 - 2.0), 1.6 - abs(h * 4.0 - 3.2)) , 0.0, 1.0);
}

half4 main(float2 fc) {
    float3 P = float3(fc, 1.0);
    float wz = dot(r2, P);
    float u = dot(r0, P) / wz;
    float v = dot(r1, P) / wz;
    float s = fract(u / reed) * 2.0 - 1.0;
    // Each reed is a small cylinder lens: it shows a flipped, magnified slice of the room.
    float3 c = room(fc + float2(-s * reed * unit * 1.15, 0.0));
    float edge = s * s;
    // Dispersion: a warm fringe on one flank of each reed, a cool one on the other.
    c += float3(0.035, 0.008, -0.045) * s * edge * (dark > 0.5 ? 0.6 : 1.0);
    // Fresnel: the flanks reflect more and pass less; then the light streak and the rim.
    float lum = dot(c, float3(0.3, 0.59, 0.11));
    c *= 1.0 - 0.06 * edge * edge;
    float spec = exp(-pow((s + 0.45) / 0.14, 2.0));
    float rim = exp(-pow((s - 0.82) / 0.07, 2.0));
    float k = dark > 0.5 ? (0.02 + 0.4 * lum) : 0.11;
    c += (spec + rim * 0.45) * k;
    c *= 1.0 - (dark > 0.5 ? 0.16 : 0.07) * smoothstep(0.86, 1.0, abs(s));
    // A faint vertical falloff of the light passing through: brighter high up.
    c *= 1.0 - 0.06 * clamp(fc.y / res.y, 0.0, 1.0);
    // Brass mullions between the glass bays: a thin rod, lit from the upper left.
    float mu = u - mullion * floor(u / mullion + 0.5);
    float bar = 1.0 - smoothstep(2.0, 2.8, abs(mu));
    if (bar > 0.0) {
        float n = clamp(mu / 2.6, -1.0, 1.0);
        float3 brass = dark > 0.5 ? float3(0.3, 0.24, 0.16) : float3(0.66, 0.56, 0.4);
        float3 bc = brass * (0.75 + 0.35 * (1.0 - n * n)) + exp(-pow((n + 0.35) / 0.18, 2.0)) * (dark > 0.5 ? 0.25 : 0.4);
        c = mix(c, bc, bar);
    }
    // Below the shelf: its soft shadow on the wall, the bright line the plate focuses there,
    // and a faint rainbow where the light is split passing through its edge.
    if (v > 0.0) {
        c *= 1.0 - exp(-v / 55.0) * (dark > 0.5 ? 0.4 : 0.2);
        float l1 = 34.0 + 5.0 * sin(u * 0.021 + time * 0.3) + 3.0 * sin(u * 0.053 - time * 0.21);
        float l2 = 58.0 + 7.0 * sin(u * 0.017 - time * 0.25 + 1.3) + 3.0 * sin(u * 0.047 + time * 0.17);
        float line1 = exp(-pow((v - l1) / 2.6, 2.0));
        float line2 = exp(-pow((v - l2) / 4.0, 2.0)) * 0.55;
        float flick = 0.75 + 0.25 * sin(u * 0.09 + time * 0.6);
        float3 cc = dark > 0.5 ? float3(0.5, 0.78, 0.72) : float3(1.0, 1.0, 0.97);
        c += cc * (line1 + line2) * flick * (dark > 0.5 ? 0.16 : 0.3);
        float h = (v - 74.0) / 42.0;
        float bow = exp(-pow((h - 0.5) / 0.38, 2.0)) * (0.6 + 0.4 * sin(u * 0.012 + time * 0.15));
        c += (spectrum(clamp(h, 0.0, 1.0)) - 0.35) * bow * (dark > 0.5 ? 0.07 : 0.11);
    }
    return half4(half3(clamp(c, 0.0, 1.0)), 1.0);
}
"""
    }
}
