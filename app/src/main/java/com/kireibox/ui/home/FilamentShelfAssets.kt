package com.kireibox.ui.home

import android.content.Context
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MathUtils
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

    fun textured(): ByteBuffer =
        compile {
            name("shelf_textured")
                .flipUV(false)
                .require(MaterialBuilder.VertexAttribute.UV0)
                .samplerParameter(MaterialBuilder.SamplerType.SAMPLER_2D, MaterialBuilder.SamplerFormat.FLOAT, MaterialBuilder.ParameterPrecision.DEFAULT, "baseColorMap")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughness")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoat")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoatRoughness")
                .material(
                    """
                    void material(inout MaterialInputs material) {
                        prepareMaterial(material);
                        vec4 c = texture(materialParams_baseColorMap, getUV0());
                        material.baseColor = vec4(c.rgb, 1.0);
                        material.metallic = 0.0;
                        material.reflectance = 0.32;
                        material.roughness = materialParams.roughness;
                        material.clearCoat = materialParams.clearCoat;
                        material.clearCoatRoughness = materialParams.clearCoatRoughness;
                    }
                    """.trimIndent(),
                )
        }

    fun book(): ByteBuffer =
        compile {
            name("shelf_book")
                .flipUV(false)
                .require(MaterialBuilder.VertexAttribute.UV0)
                .samplerParameter(MaterialBuilder.SamplerType.SAMPLER_2D, MaterialBuilder.SamplerFormat.FLOAT, MaterialBuilder.ParameterPrecision.DEFAULT, "baseColorMap")
                .samplerParameter(MaterialBuilder.SamplerType.SAMPLER_2D, MaterialBuilder.SamplerFormat.FLOAT, MaterialBuilder.ParameterPrecision.DEFAULT, "jacketMap")
                .samplerParameter(MaterialBuilder.SamplerType.SAMPLER_2D, MaterialBuilder.SamplerFormat.FLOAT, MaterialBuilder.ParameterPrecision.DEFAULT, "paperMap")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT2, "faceSize")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT4, "labelRect")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "obiTop")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketScale")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "paperScale")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketBump")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "paperBump")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "jacketRoughness")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoat")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "clearCoatRoughness")
                .material(
                    """
                    float inside(float lo, float hi, float v, float fw) {
                        return smoothstep(lo - fw, lo + fw, v) * (1.0 - smoothstep(hi - fw, hi + fw, v));
                    }
                    void material(inout MaterialInputs material) {
                        vec2 uv = getUV0();
                        vec2 d = uv * materialParams.faceSize;
                        vec4 lr = materialParams.labelRect;
                        vec2 fw = fwidth(uv) + vec2(0.0015);
                        float label = inside(lr.x, lr.z, uv.x, fw.x) * inside(lr.y, lr.w, uv.y, fw.y);
                        float obi = smoothstep(materialParams.obiTop - fw.y, materialParams.obiTop + fw.y, uv.y);
                        float paper = max(label, obi);
                        vec4 j = texture(materialParams_jacketMap, d / materialParams.jacketScale);
                        vec4 p = texture(materialParams_paperMap, d / materialParams.paperScale);
                        vec3 nj = j.xyz * 2.0 - 1.0;
                        nj.xy *= materialParams.jacketBump;
                        vec3 np = p.xyz * 2.0 - 1.0;
                        np.xy *= materialParams.paperBump;
                        material.normal = normalize(mix(nj, np, paper));
                        prepareMaterial(material);
                        vec4 c = texture(materialParams_baseColorMap, uv);
                        // Print sits in the weave (a touch darker in the valleys); paper fibres mottle.
                        float tone = mix(1.0 + (j.a - 0.5) * 0.025, 1.0 + (p.a - 0.5) * 0.055, paper);
                        material.baseColor = vec4(c.rgb * tone, 1.0);
                        material.metallic = 0.0;
                        material.reflectance = mix(0.42, 0.3, paper);
                        material.roughness = mix(materialParams.jacketRoughness, 0.96, paper);
                        material.clearCoat = materialParams.clearCoat * (1.0 - paper);
                        material.clearCoatRoughness = materialParams.clearCoatRoughness;
                    }
                    """.trimIndent(),
                )
        }

    fun plain(): ByteBuffer =
        compile {
            name("shelf_plain")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT3, "baseColor")
                .uniformParameter(MaterialBuilder.UniformType.FLOAT, "roughness")
                .material(
                    """
                    void material(inout MaterialInputs material) {
                        prepareMaterial(material);
                        material.baseColor = vec4(materialParams.baseColor, 1.0);
                        material.metallic = 0.0;
                        material.reflectance = 0.3;
                        material.roughness = materialParams.roughness;
                    }
                    """.trimIndent(),
                )
        }
}

internal class FilamentMesh(val vb: VertexBuffer, val ib: IndexBuffer, val ranges: IntArray)

/** Interleaved position (3) + tangent frame quaternion (4) + uv (2), grouped by primitive. */
internal class FilamentMeshBuilder(groups: Int) {
    val verts = Array(groups) { ArrayList<Float>() }
    val idx = Array(groups) { ArrayList<Int>() }
    private val q = FloatArray(4)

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
