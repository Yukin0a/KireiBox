package com.kireibox.ui.home

import android.content.Context
import android.graphics.Bitmap
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MathUtils
import com.google.android.filament.Texture
import com.google.android.filament.android.TextureHelper
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import com.google.android.filament.VertexBuffer
import com.google.android.filament.filamat.MaterialBuilder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Static assets of the 书架3 renderer: the material shaders (compiled on the device with filamat
 * and cached) and the small mesh builder used for the book and the board. Kept apart from
 * [FilamentShelfRenderer], which owns the scene and the per-frame work.
 */
internal object FilamentShelfAssets {
    fun loadMaterial(
        context: Context,
        engine: Engine,
        name: String,
        version: Int,
        build: () -> ByteBuffer,
    ): Material {
        val cache = File(context.cacheDir, "filament/$name-$version.filamat")
        val payload =
            if (cache.isFile && cache.length() > 0) {
                val bytes = cache.readBytes()
                ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.flip() }
            } else {
                val built = build()
                val bytes = ByteArray(built.remaining())
                built.duplicate().get(bytes)
                runCatching {
                    cache.parentFile?.mkdirs()
                    cache.writeBytes(bytes)
                }
                ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes).also { it.flip() }
            }
        return Material.Builder().payload(payload, payload.remaining()).build(engine)
    }

    private fun compile(configure: MaterialBuilder.() -> MaterialBuilder): ByteBuffer {
        MaterialBuilder.init()
        try {
            val pkg =
                MaterialBuilder()
                    .platform(MaterialBuilder.Platform.MOBILE)
                    .targetApi(MaterialBuilder.TargetApi.OPENGL)
                    .optimization(MaterialBuilder.Optimization.NONE)
                    .shading(MaterialBuilder.Shading.LIT)
                    .specularAntiAliasing(true)
                    .configure()
                    .build()
            check(pkg.isValid) { "Filament material failed to compile" }
            return pkg.buffer
        } finally {
            MaterialBuilder.shutdown()
        }
    }

    /**
     * Venetian-blind light, shared by every material: stripes fixed in world space, projected
     * along the sun, so books moving along the shelf slide through bands of light. Off (blinds = 0)
     * except in the daytime study.
     */
    private const val BLINDS_GLSL =
        """
        float blindsLight() {
            if (materialParams.blinds <= 0.0) return 1.0;
            vec3 L = materialParams.blindsDir;
            vec3 axis = normalize(cross(L, materialParams.blindsAxis));
            float s = dot(getUserWorldPosition(), axis) / materialParams.blindsPeriod + materialParams.blindsPhase;
            float f = fract(s);
            float w = clamp(fwidth(s) + 0.09, 0.0, 0.3);
            float open = smoothstep(0.0, w, f) * (1.0 - smoothstep(0.7 - w, 0.7, f));
            float facing = clamp(dot(getWorldNormalVector(), -L) * 3.0, 0.0, 1.0);
            return mix(1.0, mix(materialParams.blindsShade, 1.08, open), materialParams.blinds * facing);
        }
        """

    private fun MaterialBuilder.blinds(): MaterialBuilder =
        uniformParameter(MaterialBuilder.UniformType.FLOAT, "blinds")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "blindsDir")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "blindsAxis")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "blindsPeriod")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "blindsPhase")
            .uniformParameter(MaterialBuilder.UniformType.FLOAT, "blindsShade")

    private fun sampler(
        b: MaterialBuilder,
        name: String,
    ): MaterialBuilder = b.samplerParameter(MaterialBuilder.SamplerType.SAMPLER_2D, MaterialBuilder.SamplerFormat.FLOAT, MaterialBuilder.ParameterPrecision.DEFAULT, name)

    /** Paper or wood with one colour map: page edges, boards, the back panel. */
    fun textured(): ByteBuffer =
        compile {
            sampler(name("shelf_textured").flipUV(false).require(MaterialBuilder.VertexAttribute.UV0), "baseColorMap")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT2, "uvScale")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "tint")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughness")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoat")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoatRoughness")
                .blinds()
                .material(
                    BLINDS_GLSL +
                        """
                        void material(inout MaterialInputs material) {
                            prepareMaterial(material);
                            vec4 c = texture(materialParams_baseColorMap, getUV0() * materialParams.uvScale);
                            material.baseColor = vec4(c.rgb * materialParams.tint * blindsLight(), 1.0);
                            material.metallic = 0.0;
                            material.reflectance = 0.32;
                            material.roughness = materialParams.roughness;
                            material.clearCoat = materialParams.clearCoat;
                            material.clearCoatRoughness = materialParams.clearCoatRoughness;
                        }
                        """.trimIndent(),
                )
        }

    /**
     * Book jackets and spines. The jacket is matte-laminated stock with a linen emboss; the spine
     * label and the obi are uncoated paper; titles are hot-foil stamped (metallic, smooth). Books
     * age with use: scuffed corners and edges, and a sun-faded spine.
     */
    fun book(): ByteBuffer =
        compile {
            var b = name("shelf_book").flipUV(false).require(MaterialBuilder.VertexAttribute.UV0)
            for (n in listOf("baseColorMap", "jacketMap", "paperMap", "foilMap")) b = sampler(b, n)
            b.uniformParameter(MaterialBuilder.UniformType.FLOAT2, "faceSize")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT4, "labelRect")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "obiTop")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketScale")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "paperScale")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketBump")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "paperBump")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketRoughness")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoat")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoatRoughness")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "foilColor")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "foilStrength")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "wear")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "fade")
                .blinds()
                .material(
                    BLINDS_GLSL +
                        """
                        float inside(float lo, float hi, float v, float fw) {
                            return smoothstep(lo - fw, lo + fw, v) * (1.0 - smoothstep(hi - fw, hi + fw, v));
                        }
                        void material(inout MaterialInputs material) {
                            vec2 uv = getUV0();
                            vec2 size = materialParams.faceSize;
                            vec2 d = uv * size;
                            vec4 lr = materialParams.labelRect;
                            vec2 fw = fwidth(uv) + vec2(0.0015);
                            float label = inside(lr.x, lr.z, uv.x, fw.x) * inside(lr.y, lr.w, uv.y, fw.y);
                            float obi = smoothstep(materialParams.obiTop - fw.y, materialParams.obiTop + fw.y, uv.y);
                            float paper = max(label, obi);
                            float foil = texture(materialParams_foilMap, uv).r * materialParams.foilStrength;
                            vec4 j = texture(materialParams_jacketMap, d / materialParams.jacketScale);
                            vec4 p = texture(materialParams_paperMap, d / materialParams.paperScale);
                            vec3 nj = j.xyz * 2.0 - 1.0;
                            nj.xy *= materialParams.jacketBump;
                            vec3 np = p.xyz * 2.0 - 1.0;
                            np.xy *= materialParams.paperBump;
                            vec3 n = normalize(mix(nj, np, paper));
                            // Foil is pressed flat into the stock, with the faintest stamping grain.
                            n = normalize(mix(n, vec3(np.xy * 0.12, 1.0), foil));
                            material.normal = n;
                            prepareMaterial(material);
                            vec4 c = texture(materialParams_baseColorMap, uv);
                            float tone = mix(1.0 + (j.a - 0.5) * 0.035, 1.0 + (p.a - 0.5) * 0.1, paper);
                            vec3 base = c.rgb * tone;
                            // Wear: a sun-faded spine, and scuffed, whitened edges and corners.
                            float edge = min(min(d.x, size.x - d.x), min(d.y, size.y - d.y));
                            float corner = 1.0 - smoothstep(0.0, 9.0, length(vec2(min(d.x, size.x - d.x), min(d.y, size.y - d.y))));
                            float rub = (1.0 - smoothstep(0.4, 3.2, edge)) * 0.7 + corner * 0.9;
                            float blot = textureLod(materialParams_paperMap, d / 180.0, 3.0).a;
                            float scuff = clamp(rub * smoothstep(0.35, 0.7, blot) * materialParams.wear * 0.75, 0.0, 1.0);
                            float lum = dot(base, vec3(0.299, 0.587, 0.114));
                            base = mix(base, mix(vec3(lum), base, 0.55) * 0.85 + 0.12, materialParams.wear * materialParams.fade * 0.45);
                            base = mix(base, vec3(0.8, 0.77, 0.72), scuff * 0.6);
                            base = mix(base, materialParams.foilColor, foil);
                            material.baseColor = vec4(base * blindsLight(), 1.0);
                            material.metallic = foil;
                            material.reflectance = mix(0.42, 0.3, paper);
                            float rough = mix(materialParams.jacketRoughness, 0.96, paper);
                            rough = mix(rough, 0.9, scuff);
                            material.roughness = mix(rough, 0.24 + 0.1 * p.a, foil);
                            material.clearCoat = materialParams.clearCoat * (1.0 - paper) * (1.0 - foil) * (1.0 - scuff);
                            material.clearCoatRoughness = materialParams.clearCoatRoughness;
                        }
                        """.trimIndent(),
                )
        }

    /** A flat colour: edges of the boards, the back cover, ribbons. */
    fun plain(): ByteBuffer =
        compile {
            name("shelf_plain")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "baseColor")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughness")
                .blinds()
                .material(
                    BLINDS_GLSL +
                        """
                        void material(inout MaterialInputs material) {
                            prepareMaterial(material);
                            material.baseColor = vec4(materialParams.baseColor * blindsLight(), 1.0);
                            material.metallic = 0.0;
                            material.reflectance = 0.3;
                            material.roughness = materialParams.roughness;
                        }
                        """.trimIndent(),
                )
        }

    const val BOOK_COVER = 0
    const val BOOK_SPINE = 1
    const val BOOK_PAGES = 2
    const val BOOK_EDGE = 3
    const val BOOK_BACK = 4
    const val BOOK_GROUPS = 5

    fun upload(
        engine: Engine,
        bmp: Bitmap,
    ): Texture {
        val levels = floor(ln(max(bmp.width, bmp.height).toDouble()) / ln(2.0)).toInt() + 1
        val tex =
            Texture.Builder()
                .width(bmp.width)
                .height(bmp.height)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.SRGB8_A8)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.BLIT_SRC or Texture.Usage.BLIT_DST)
                .build(engine)
        TextureHelper.setBitmap(engine, tex, 0, bmp)
        tex.generateMipmaps(engine)
        return tex
    }

    /** A grey mask bitmap (white = on) as a linear texture. */
    fun uploadMask(
        engine: Engine,
        bmp: Bitmap,
    ): Texture {
        val px = IntArray(bmp.width * bmp.height)
        bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        return uploadData(engine, px, bmp.width, bmp.height)
    }

    /** Uploads a linear (non-colour) data map, such as a normal map, with mipmaps. */
    fun uploadData(
        engine: Engine,
        px: IntArray,
        w: Int,
        h: Int = w,
    ): Texture {
        val levels = floor(ln(max(w, h).toDouble()) / ln(2.0)).toInt() + 1
        val tex =
            Texture.Builder()
                .width(w)
                .height(h)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.BLIT_SRC or Texture.Usage.BLIT_DST)
                .build(engine)
        // Raw RGBA bytes: a Bitmap would premultiply rgb by the alpha channel and spoil the normals.
        val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
        for (c in px) {
            buf.put(((c shr 16) and 0xFF).toByte())
            buf.put(((c shr 8) and 0xFF).toByte())
            buf.put((c and 0xFF).toByte())
            buf.put(((c ushr 24) and 0xFF).toByte())
        }
        buf.flip()
        tex.setImage(engine, 0, Texture.PixelBufferDescriptor(buf, Texture.Format.RGBA, Texture.Type.UBYTE))
        tex.generateMipmaps(engine)
        return tex
    }


    /**
     * A bunko in Filament's y-up space, centred on the origin: front and back boards and the spine
     * are 1-unit-thick slabs of the jacket; the page block is inset from them, so its top, bottom and
     * fore edge read as a separate stack of leaves.
     */
    fun bookMesh(engine: Engine): FilamentMesh {
        val w = ShelfModel.BOOK_W / 2f
        val h = ShelfModel.BOOK_H / 2f
        val d = ShelfModel.BOOK_D / 2f
        val t = 1f
        val mb = FilamentMeshBuilder(BOOK_GROUPS)
        mb.box(-w, -h, -d, -w + t, h, d, px = -1, nx = BOOK_COVER, py = BOOK_EDGE, ny = BOOK_EDGE, pz = -1, nz = BOOK_EDGE)
        mb.box(w - t, -h, -d, w, h, d, px = BOOK_BACK, nx = -1, py = BOOK_EDGE, ny = BOOK_EDGE, pz = -1, nz = BOOK_EDGE)
        mb.box(-w, -h, d - t, w, h, d, px = -1, nx = -1, py = BOOK_EDGE, ny = BOOK_EDGE, pz = BOOK_SPINE, nz = -1)
        mb.box(-w + t, -h + 1.6f, -d + 1.2f, w - t, h - 1.6f, d - t, px = -1, nx = -1, py = BOOK_PAGES, ny = BOOK_PAGES, pz = -1, nz = BOOK_PAGES, tileU = 4f)
        return mb.build(engine)
    }

    /** Ribbon pieces: 0 lies on the page block and rises over the spine edge; 1 is a unit-long tail hanging down. */
    fun ribbonMesh(engine: Engine): FilamentMesh {
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        val w = 1.15f
        val mb = FilamentMeshBuilder(2)
        val n = FilamentStudyLights.normalize(0f, 16.4f, -1.7f)
        mb.quad(0, floatArrayOf(-w, hh - 1.3f, hd - 16f, w, hh - 1.3f, hd - 16f, w, hh + .35f, hd + .45f, -w, hh + .35f, hd + .45f), n, floatArrayOf(1f, 0f, 0f))
        mb.quad(1, floatArrayOf(-w, 0f, 0f, w, 0f, 0f, w, -1f, 0f, -w, -1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f))
        return mb.build(engine)
    }
}

internal class FilamentMesh(val vb: VertexBuffer, val ib: IndexBuffer, val ranges: IntArray)

/** Interleaved position (3) + tangent frame quaternion (4) + uv (2), grouped by primitive. */
internal class FilamentMeshBuilder(groups: Int) {
    val verts = Array(groups) { ArrayList<Float>() }
    val idx = Array(groups) { ArrayList<Int>() }
    private val q = FloatArray(4)

    /** When > 0, uvs come from the position (units per texture repeat), e.g. for wood grain. */
    var planar = 0f

    /** Adds a quad given as TL, TR, BR, BL seen from outside; [t] is the +u direction. */
    fun quad(
        g: Int,
        c: FloatArray,
        n: FloatArray,
        t: FloatArray,
        u0: Float = 0f,
        v0: Float = 0f,
        u1: Float = 1f,
        v1: Float = 1f,
    ) {
        val b = floatArrayOf(n[1] * t[2] - n[2] * t[1], n[2] * t[0] - n[0] * t[2], n[0] * t[1] - n[1] * t[0])
        MathUtils.packTangentFrame(t[0], t[1], t[2], b[0], b[1], b[2], n[0], n[1], n[2], q)
        val base = verts[g].size / 9
        val uv = floatArrayOf(u0, v0, u1, v0, u1, v1, u0, v1)
        if (planar > 0f) {
            for (i in 0 until 4) {
                val x = c[i * 3]
                val y = c[i * 3 + 1]
                val z = c[i * 3 + 2]
                uv[i * 2] = (x * t[0] + y * t[1] + z * t[2]) / planar
                uv[i * 2 + 1] = -(x * b[0] + y * b[1] + z * b[2]) / planar
            }
        }
        for (i in 0 until 4) {
            verts[g] += c[i * 3]
            verts[g] += c[i * 3 + 1]
            verts[g] += c[i * 3 + 2]
            for (k in 0 until 4) verts[g] += q[k]
            verts[g] += uv[i * 2]
            verts[g] += uv[i * 2 + 1]
        }
        for (k in intArrayOf(0, 3, 2, 0, 2, 1)) idx[g] += base + k
    }

    /** Faces of an axis-aligned box; [faces] maps a face (+x,-x,+y,-y,+z,-z) to a group, or -1 to skip. */
    fun box(
        x0: Float,
        y0: Float,
        z0: Float,
        x1: Float,
        y1: Float,
        z1: Float,
        px: Int,
        nx: Int,
        py: Int,
        ny: Int,
        pz: Int,
        nz: Int,
        tileU: Float = 1f,
    ) {
        if (pz >= 0) quad(pz, floatArrayOf(x0, y1, z1, x1, y1, z1, x1, y0, z1, x0, y0, z1), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f))
        if (nx >= 0) quad(nx, floatArrayOf(x0, y1, z0, x0, y1, z1, x0, y0, z1, x0, y0, z0), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 0f, 1f))
        if (px >= 0) quad(px, floatArrayOf(x1, y1, z1, x1, y1, z0, x1, y0, z0, x1, y0, z1), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, -1f))
        if (nz >= 0) quad(nz, floatArrayOf(x1, y1, z0, x0, y1, z0, x0, y0, z0, x1, y0, z0), floatArrayOf(0f, 0f, -1f), floatArrayOf(-1f, 0f, 0f), u1 = tileU)
        if (py >= 0) quad(py, floatArrayOf(x0, y1, z0, x1, y1, z0, x1, y1, z1, x0, y1, z1), floatArrayOf(0f, 1f, 0f), floatArrayOf(1f, 0f, 0f), u1 = tileU)
        if (ny >= 0) quad(ny, floatArrayOf(x0, y0, z1, x1, y0, z1, x1, y0, z0, x0, y0, z0), floatArrayOf(0f, -1f, 0f), floatArrayOf(1f, 0f, 0f), u1 = tileU)
    }

    fun build(engine: Engine): FilamentMesh {
        val all = ArrayList<Float>()
        val ind = ArrayList<Int>()
        val ranges = IntArray(verts.size * 2)
        for (g in verts.indices) {
            val baseVertex = all.size / 9
            ranges[g * 2] = ind.size
            for (i in idx[g]) ind += i + baseVertex
            ranges[g * 2 + 1] = idx[g].size
            all.addAll(verts[g])
        }
        val count = all.size / 9
        val vbuf = ByteBuffer.allocateDirect(all.size * 4).order(ByteOrder.nativeOrder())
        for (v in all) vbuf.putFloat(v)
        vbuf.flip()
        val ibuf = ByteBuffer.allocateDirect(ind.size * 2).order(ByteOrder.nativeOrder())
        for (i in ind) ibuf.putShort(i.toShort())
        ibuf.flip()
        val stride = 9 * 4
        val vb =
            VertexBuffer.Builder()
                .bufferCount(1)
                .vertexCount(count)
                .attribute(VertexBuffer.VertexAttribute.POSITION, 0, VertexBuffer.AttributeType.FLOAT3, 0, stride)
                .attribute(VertexBuffer.VertexAttribute.TANGENTS, 0, VertexBuffer.AttributeType.FLOAT4, 12, stride)
                .attribute(VertexBuffer.VertexAttribute.UV0, 0, VertexBuffer.AttributeType.FLOAT2, 28, stride)
                .build(engine)
        vb.setBufferAt(engine, 0, vbuf)
        val ib = IndexBuffer.Builder().indexCount(ind.size).bufferType(IndexBuffer.Builder.IndexType.USHORT).build(engine)
        ib.setBuffer(engine, ibuf)
        return FilamentMesh(vb, ib, ranges)
    }
}
