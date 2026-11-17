package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas as NativeCanvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.os.Build
import androidx.annotation.RequiresApi
import java.util.WeakHashMap

/**
 * 书架1/2's book material on Android 13+: every visible book face is lit per pixel, the way 书架3's
 * PBR material is, but in one small AGSL shader on the ordinary Canvas.
 *
 * - The painted jacket/spine bitmap is the albedo.
 * - Tangent-space normal maps drawn on the CPU once ([ShelfSurfaces.laminate] for the glossy
 *   film-laminated jacket, [ShelfSurfaces.paper] for the matte obi and spine label) give the
 *   surface its relief.
 * - A large softbox key light up and to the left, a fill from the right and an ambient term, with
 *   per-pixel view and light vectors (each face knows where it is in the world), so a highlight
 *   travels across a jacket as the book turns, with Fresnel brightening at grazing angles.
 * - Light and dark mode have their own lighting rigs: a bright high-key studio, and a darker set
 *   with a stronger key and a cool rim.
 *
 * Per frame this is a handful of uniform updates per face; the per-pixel cost is a few texture
 * reads and some arithmetic, over the books' area only.
 */
/** The material where the device can run it (Android 13+), otherwise null: the baked textures are used. */
internal fun shelfBookMaterialOrNull(dark: Boolean): ShelfBookMaterial? =
    if (Build.VERSION.SDK_INT >= 33) runCatching { ShelfBookMaterial.create(dark) }.getOrNull() else null

@RequiresApi(33)
internal class ShelfBookMaterial private constructor(private val dark: Boolean) {
    private val shader = RuntimeShader(AGSL)
    private val laminate = tile(ShelfSurfaces.laminate())
    private val paper = tile(ShelfSurfaces.paper())
    private val images = WeakHashMap<Bitmap, BitmapShader>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val matrix = Matrix()
    private val path = Path()
    private val src = FloatArray(8)

    init {
        shader.setInputShader("laminate", laminate)
        shader.setInputShader("paper", paper)
        if (dark) {
            shader.setFloatUniform("amb", .34f, .35f, .38f)
            shader.setFloatUniform("keyCol", .78f, .77f, .75f)
            shader.setFloatUniform("fillCol", .1f, .13f, .19f)
            shader.setFloatUniform("specK", .55f)
        } else {
            shader.setFloatUniform("amb", .69f, .695f, .71f)
            shader.setFloatUniform("keyCol", .4f, .395f, .385f)
            shader.setFloatUniform("fillCol", .1f, .105f, .115f)
            shader.setFloatUniform("specK", .6f)
        }
        // Fill from the right and a little behind (a rim in the dark), in world space (y down).
        shader.setFloatUniform("fillDir", .78f, -.25f, -.12f)
    }

    /** Places the eye and the key light for this frame's camera. */
    fun begin(cam: ShelfCamera) {
        shader.setFloatUniform("eye", cam.originX, cam.originY, ShelfModel.PERSPECTIVE)
        shader.setFloatUniform("keyPos", cam.rigX - 430f, cam.rigY - 620f, 640f)
    }

    /**
     * Draws [bmp] on [q] with the material. [paperA] / [paperB] are uv rects (u0, v0, u1, v1)
     * that are matte paper; the rest is laminate. [unitsPerPx] converts texture px to design
     * units (for the relief tile size); [dim] darkens books away from the selection, [ao]
     * darkens the foot where the book meets the shelf. Returns false when it could not draw.
     */
    fun face(
        c: NativeCanvas,
        bmp: Bitmap,
        q: ShelfQuad,
        paperA: FloatArray,
        paperB: FloatArray,
        unitsPerPx: Float,
        dim: Float,
        ao: Float,
        alpha: Int,
    ): Boolean {
        val w = q.world ?: return false
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        src[0] = 0f; src[1] = 0f; src[2] = bw; src[3] = 0f; src[4] = bw; src[5] = bh; src[6] = 0f; src[7] = bh
        if (!matrix.setPolyToPoly(src, 0, q.pts, 0, 4)) return false
        val image = images.getOrPut(bmp) { BitmapShader(bmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR } }
        shader.setInputShader("image", image)
        shader.setFloatUniform("size", bw, bh)
        shader.setFloatUniform("c0", w[0], w[1], w[2])
        shader.setFloatUniform("du", w[3], w[4], w[5])
        shader.setFloatUniform("dv", w[6], w[7], w[8])
        shader.setFloatUniform("nrm", w[9], w[10], w[11])
        shader.setFloatUniform("paperA", paperA[0], paperA[1], paperA[2], paperA[3])
        shader.setFloatUniform("paperB", paperB[0], paperB[1], paperB[2], paperB[3])
        // Relief tiles: the laminate's long waves repeat every 150 design units, the paper every 56.
        shader.setFloatUniform("tileLam", ShelfSurfaces.SIZE / (150f / unitsPerPx))
        shader.setFloatUniform("tilePaper", ShelfSurfaces.SIZE / (56f / unitsPerPx))
        shader.setFloatUniform("dim", dim)
        shader.setFloatUniform("ao", ao)
        shader.setLocalMatrix(matrix)
        paint.shader = shader
        paint.alpha = alpha
        path.reset()
        val p = q.pts
        path.moveTo(p[0], p[1])
        path.lineTo(p[2], p[3])
        path.lineTo(p[4], p[5])
        path.lineTo(p[6], p[7])
        path.close()
        c.drawPath(path, paint)
        paint.shader = null
        return true
    }

    companion object {
        /** Whole face is paper / no paper. */
        val ALL = floatArrayOf(0f, 0f, 1f, 1f)
        val NONE = floatArrayOf(2f, 2f, 2f, 2f)

        fun create(dark: Boolean): ShelfBookMaterial = ShelfBookMaterial(dark)

        /**
         * A normal map as an opaque bitmap (premultiplied alpha would bend the normals): red and
         * green hold the normal's x and y (its z follows from them), blue the albedo variation
         * the map carried in its alpha — the paper's fibres show as tone as well as relief.
         */
        private fun tile(map: IntArray): BitmapShader {
            val n = ShelfSurfaces.SIZE
            val px = IntArray(map.size) { (map[it] and 0x00FFFF00) or (map[it] ushr 24) or 0xFF000000.toInt() }
            val bmp = Bitmap.createBitmap(px, n, n, Bitmap.Config.ARGB_8888)
            return BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT).apply { filterMode = BitmapShader.FILTER_MODE_LINEAR }
        }

        private const val AGSL = """
uniform shader image;
uniform shader laminate;
uniform shader paper;
uniform float2 size;
uniform float3 c0;
uniform float3 du;
uniform float3 dv;
uniform float3 nrm;
uniform float3 eye;
uniform float3 keyPos;
uniform float3 keyCol;
uniform float3 fillDir;
uniform float3 fillCol;
uniform float3 amb;
uniform float specK;
uniform float4 paperA;
uniform float4 paperB;
uniform float tileLam;
uniform float tilePaper;
uniform float dim;
uniform float ao;

bool inside(float2 uv, float4 r) {
    return uv.x >= r.x && uv.x <= r.z && uv.y >= r.y && uv.y <= r.w;
}

half4 main(float2 p) {
    float2 uv = p / size;
    half4 base = image.eval(p);
    bool onPaper = inside(uv, paperA) || inside(uv, paperB);
    float3 m;
    float tone = 1.0;
    if (onPaper) {
        m = float3(paper.eval(p * tilePaper).rgb);
        // Fibres: a little relief, and a little tone.
        tone = 1.0 + (m.b - 0.5) * 0.07;
    } else {
        m = float3(laminate.eval(p * tileLam).rgb);
    }
    float2 txy = (m.rg * 2.0 - 1.0) * (onPaper ? 0.15 : 0.075);
    float3 tn = float3(txy, sqrt(max(1.0 - dot(txy, txy), 0.0)));
    float3 T = normalize(du);
    float3 B = normalize(dv);
    float3 n = normalize(T * tn.x + B * tn.y + nrm * tn.z);
    float3 P = c0 + du * uv.x + dv * uv.y;
    float3 V = normalize(eye - P);
    float3 L = normalize(keyPos - P);
    float ndl = max(dot(n, L), 0.0);
    // Wrapped diffuse: a large softbox lights well past the terminator.
    float wrap = clamp((dot(n, L) + 0.35) / 1.35, 0.0, 1.0);
    float3 light = amb + keyCol * (0.55 * ndl + 0.45 * wrap) + fillCol * max(dot(n, normalize(fillDir)), 0.0);
    // Contact shadow where the book stands on the shelf.
    light *= 1.0 - ao * 0.3 * smoothstep(0.82, 1.0, uv.y);
    float3 col = float3(base.rgb) * tone * light * (1.0 - dim);
    float nv = max(dot(n, V), 0.0);
    float fres = 0.04 + 0.96 * pow(1.0 - nv, 5.0);
    // What the surface mirrors: the studio's softboxes, seen along the reflected view ray.
    float3 R = reflect(-V, n);
    float az = atan(R.x, max(R.z, 0.001));
    float el = asin(clamp(-R.y, -1.0, 1.0));
    // A large softbox at the left (the key) and a smaller kicker at the right, with Gaussian
    // falloff: no hard edge, so the sheen drifts across a turning jacket instead of switching.
    float ka = (az + 0.55) / 0.3;
    float ke = (el + 0.1) / 0.62;
    float key = exp(-(ka * ka + ke * ke));
    float ca = (az - 0.75) / 0.22;
    float ce = (el + 0.05) / 0.6;
    float kick = exp(-(ca * ca + ce * ce)) * 0.35;
    // The bright ceiling of the studio, a broad gradient.
    float sky = smoothstep(-0.2, 0.9, el) * 0.06;
    float env = key + kick + sky;
    float spec;
    if (onPaper) {
        // Uncoated paper scatters it: only a faint broad sheen.
        spec = env * 0.05;
    } else {
        // Laminate clear coat: a mirror of the softboxes, stronger at grazing angles.
        spec = env * (0.16 + 0.8 * fres);
    }
    // The highlight is blended in screen-like: it brightens what is under it towards white
    // smoothly and never clips, so the print stays visible through it and nothing burns out.
    col = clamp(col, 0.0, 1.0);
    float3 add = keyCol * spec * specK * (1.0 - dim);
    float3 room = max(1.0 - col, 0.04);
    col += room * (1.0 - exp(-add / room));
    return half4(half3(col), 1.0) * base.a;
}
"""
    }
}
