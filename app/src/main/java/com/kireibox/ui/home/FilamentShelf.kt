package com.kireibox.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.google.android.filament.Box
import com.google.android.filament.Camera
import com.google.android.filament.ColorGrading
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndexBuffer
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.MathUtils
import com.google.android.filament.RenderableManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.ToneMapper
import com.google.android.filament.VertexBuffer
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.DisplayHelper
import com.google.android.filament.android.TextureHelper
import com.google.android.filament.android.UiHelper
import com.google.android.filament.filamat.MaterialBuilder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** One book to draw this frame. */
internal class FilamentShelfBook(
    val id: Long,
    val pose: ShelfPose,
    val textures: ShelfTextures?,
)

/** What the renderer needs each frame, read from the Compose state on the main thread. */
internal class FilamentShelfFrame(
    val pos: Float,
    val books: List<FilamentShelfBook>,
)

/**
 * 书架3 (experimental): the same shelf scene as [ShelfHome], rendered with Filament's physically
 * based pipeline — matte paper jackets with a faint laminate clear coat, an inset page block,
 * a sun with soft (PCSS) shadows, spherical-harmonics ambient light and SSAO. The camera matches
 * [ShelfCamera] exactly, so hit testing and the Compose overlays stay in the shared design space.
 *
 * Materials are compiled on the device with filamat the first time and cached in the app cache.
 * Everything runs on the main thread (Choreographer), as Filament requires one engine thread.
 */
internal class FilamentShelfRenderer(
    private val context: Context,
    private val dark: Boolean,
    private val frameSource: () -> FilamentShelfFrame,
) : UiHelper.RendererCallback, Choreographer.FrameCallback {
    private val engine: Engine
    private val renderer: Renderer
    private val scene: Scene
    private val view: View
    private val camera: Camera
    private val cameraEntity: Int
    private val sun: Int
    private val indirect: IndirectLight
    private val colorGrading: ColorGrading
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val displayHelper = DisplayHelper(context)
    private var swapChain: SwapChain? = null
    private var widthPx = 1
    private var heightPx = 1
    private var running = false
    private var destroyed = false

    private val textured: Material
    private val plain: Material
    private val bookVb: VertexBuffer
    private val bookIb: IndexBuffer
    private val bookRanges: IntArray
    private val boardVb: VertexBuffer
    private val boardIb: IndexBuffer
    private val boardRanges: IntArray
    private val lipMi: MaterialInstance
    private val board: Int
    private val boardMi: MaterialInstance
    private val pagesMi: MaterialInstance
    private val edgeMi: MaterialInstance
    private val backMi: MaterialInstance
    private val pagesTexture: Texture
    private val sampler =
        TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { setAnisotropy(8f) }
    private val repeatSampler =
        TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT).apply { setAnisotropy(8f) }

    private class BookEntity(
        val entity: Int,
        val cover: MaterialInstance,
        val spine: MaterialInstance,
        var source: ShelfTextures? = null,
        var coverTex: Texture? = null,
        var spineTex: Texture? = null,
        var inScene: Boolean = false,
    )

    private val books = HashMap<Long, BookEntity>()
    private val m = FloatArray(16)
    private val f = FloatArray(16)

    init {
        Filament.init()
        engine = Engine.Builder().backend(Engine.Backend.OPENGL).build()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)
        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT
        view.setShadowType(View.ShadowType.PCSS)
        // Dark mode keeps the shadows short and tight: on a dark board a wide penumbra reads as a
        // big black pool rather than a shadow.
        view.setSoftShadowOptions(
            View.SoftShadowOptions().apply {
                penumbraScale = if (dark) 1.15f else 2.0f
                penumbraRatioScale = if (dark) 1f else 1.15f
            },
        )
        view.ambientOcclusionOptions =
            View.AmbientOcclusionOptions().apply {
                enabled = true
                radius = if (dark) 7f else 12f
                bias = .6f
                intensity = if (dark) .55f else 1f
                power = if (dark) 1f else 1.15f
                quality = View.QualityLevel.MEDIUM
            }
        view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply { enabled = true; sampleCount = 4 }
        view.antiAliasing = View.AntiAliasing.NONE
        colorGrading = ColorGrading.Builder().toneMapper(ToneMapper.PBRNeutralToneMapper()).build(engine)
        view.colorGrading = colorGrading
        renderer.clearOptions = Renderer.ClearOptions().apply { clear = true; clearColor = floatArrayOf(0f, 0f, 0f, 0f) }
        camera.setExposure(16f, 1f / 125f, 100f)

        // Lights: a warm key sun from the upper left and front, soft ambient brighter from above.
        sun = EntityManager.get().create()
        // Studio lighting: the key light comes from above, the left and slightly behind the shelf, so
        // every book drops a soft shadow forward and to the right onto the board, where the camera
        // sees it; the jackets are lit from the front by the ambient light, which is biased towards
        // the viewer (a large soft fill), as in product photography.
        // In the dark the key light stands higher (shorter shadows) and the fill is relatively stronger.
        val dir = if (dark) normalize(.26f, -.9f, .34f) else normalize(.33f, -.79f, .5f)
        LightManager.Builder(LightManager.Type.SUN)
            .color(1f, .955f, .9f)
            .intensity(if (dark) 34_000f else 68_000f)
            .direction(dir[0], dir[1], dir[2])
            .sunAngularRadius(if (dark) 1.4f else 2.0f)
            .castShadows(true)
            .shadowOptions(
                LightManager.ShadowOptions().apply {
                    mapSize = 2048
                    shadowCascades = 1
                    constantBias = .6f
                    normalBias = 1f
                    stable = true
                    screenSpaceContactShadows = true
                    stepCount = 12
                },
            ).build(engine, sun)
        scene.addEntity(sun)
        val ambient = if (dark) floatArrayOf(.58f, .6f, .66f) else floatArrayOf(1f, .97f, .93f)
        val sh = FloatArray(27)
        for (c in 0 until 3) {
            sh[c] = ambient[c]
            sh[3 + c] = ambient[c] * .25f // L1-1: brighter from above
            sh[6 + c] = ambient[c] * .45f // L10: brighter from the viewer's side (front fill)
        }
        indirect = IndirectLight.Builder().irradiance(3, sh).intensity(if (dark) 15_500f else 28_000f).build(engine)
        scene.indirectLight = indirect

        textured = loadMaterial("shelf_textured", ::buildTextured)
        plain = loadMaterial("shelf_plain", ::buildPlain)

        val bookMesh = bookMesh()
        bookVb = bookMesh.vb
        bookIb = bookMesh.ib
        bookRanges = bookMesh.ranges
        val boardMesh = boardMesh()
        boardVb = boardMesh.vb
        boardIb = boardMesh.ib
        boardRanges = boardMesh.ranges

        boardMi = plain.createInstance().apply { color(this, if (dark) 0xFF2A2B31.toInt() else 0xFFEDE9E2.toInt(), .62f) }
        edgeMi = plain.createInstance().apply { color(this, 0xFFF1EDE5.toInt(), .85f) }
        lipMi = plain.createInstance().apply { color(this, if (dark) 0xFF3B3C43.toInt() else 0xFFF8F6F1.toInt(), .5f) }
        backMi = plain.createInstance().apply { color(this, if (dark) 0xFF3A3B42.toInt() else 0xFFD8D3C9.toInt(), .8f) }
        pagesTexture = upload(pagesBitmap())
        pagesMi = textured.createInstance().apply {
            setParameter("baseColorMap", pagesTexture, repeatSampler)
            setParameter("roughness", .92f)
            setParameter("clearCoat", 0f)
            setParameter("clearCoatRoughness", .6f)
        }
        board = EntityManager.get().create()
        RenderableManager.Builder(2)
            .boundingBox(Box(0f, 0f, 0f, 2000f, 6f, ShelfModel.SHELF_DEPTH / 2f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, boardVb, boardIb, boardRanges[0], boardRanges[1])
            .material(0, boardMi)
            .geometry(1, RenderableManager.PrimitiveType.TRIANGLES, boardVb, boardIb, boardRanges[2], boardRanges[3])
            .material(1, lipMi)
            .castShadows(false)
            .receiveShadows(true)
            .build(engine, board)
        scene.addEntity(board)
        uiHelper.renderCallback = this
        uiHelper.isOpaque = false
    }

    fun attach(textureView: TextureView) {
        uiHelper.attachTo(textureView)
    }

    // ---------------------------------------------------------------- UiHelper.RendererCallback

    override fun onNativeWindowChanged(surface: Surface) {
        swapChain?.let { engine.destroySwapChain(it) }
        swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
        displayHelper.attach(renderer, (context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(android.view.Display.DEFAULT_DISPLAY))
        if (!running) {
            running = true
            Choreographer.getInstance().postFrameCallback(this)
        }
    }

    override fun onDetachedFromSurface() {
        displayHelper.detach()
        swapChain?.let {
            engine.destroySwapChain(it)
            engine.flushAndWait()
        }
        swapChain = null
    }

    override fun onResized(width: Int, height: Int) {
        widthPx = max(1, width)
        heightPx = max(1, height)
        view.viewport = Viewport(0, 0, widthPx, heightPx)
    }

    // ---------------------------------------------------------------- frame

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        Choreographer.getInstance().postFrameCallback(this)
        val chain = swapChain ?: return
        if (!uiHelper.isReadyToRender) return
        val frame = frameSource()
        lastPos = frame.pos
        val cam = ShelfCamera(widthPx.toFloat(), heightPx.toFloat(), frame.pos, ShelfFrame.forView(widthPx.toFloat(), heightPx.toFloat()))
        placeCamera(cam)
        // Board follows the scroll so it never ends; it sits under y = 0.5 (design, y down).
        designTransform(cam, 0f, 5.5f, 0f, 0f, withTrack = false)
        setTransform(board)
        val keep = HashSet<Long>()
        for (b in frame.books) {
            keep += b.id
            val e = books.getOrPut(b.id) { createBook() }
            if (b.textures !== e.source && b.textures != null) applyTextures(e, b.textures)
            designTransform(cam, b.pose.x, b.pose.y, b.pose.z, b.pose.rotY, withTrack = true, lean = b.pose.lean)
            setTransform(e.entity)
            if (!e.inScene) {
                scene.addEntity(e.entity)
                e.inScene = true
            }
        }
        val gone = books.keys.filter { it !in keep }
        for (id in gone) destroyBook(books.remove(id)!!)
        if (renderer.beginFrame(chain, frameTimeNanos)) {
            renderer.render(view)
            renderer.endFrame()
        }
    }

    private fun placeCamera(cam: ShelfCamera) {
        val p = ShelfModel.PERSPECTIVE.toDouble()
        val n = 40.0
        val far = 4000.0
        val ox = cam.originX.toDouble()
        val oy = cam.originY.toDouble()
        camera.setProjection(
            Camera.Projection.PERSPECTIVE,
            (0.0 - ox) * n / p,
            (cam.designW - ox) * n / p,
            (oy - cam.designH) * n / p,
            oy * n / p,
            n,
            far,
        )
        camera.lookAt(ox, -oy, p, ox, -oy, 0.0, 0.0, 1.0, 0.0)
    }

    /** Builds the design-space (y down) matrix rig · track · pose, then conjugates it to Filament's y-up space. */
    private fun designTransform(
        cam: ShelfCamera,
        x: Float,
        y: Float,
        z: Float,
        rotY: Float,
        withTrack: Boolean,
        lean: Float = 0f,
    ) {
        android.opengl.Matrix.setIdentityM(m, 0)
        android.opengl.Matrix.translateM(m, 0, cam.rigX, cam.rigY, ShelfModel.RIG_Z)
        android.opengl.Matrix.rotateM(m, 0, ShelfModel.RIG_ROT_X, 1f, 0f, 0f)
        android.opengl.Matrix.rotateM(m, 0, ShelfModel.RIG_ROT_Y, 0f, 1f, 0f)
        val tx = if (withTrack) x - lastPos * ShelfModel.GAP else x
        android.opengl.Matrix.translateM(m, 0, tx, y, z)
        if (rotY != 0f) android.opengl.Matrix.rotateM(m, 0, rotY, 0f, 1f, 0f)
        if (lean != 0f) {
            // Same pivot as ShelfCamera.book: the bottom corner on the side the book tips to.
            val px = if (lean > 0f) ShelfModel.BOOK_W / 2f else -ShelfModel.BOOK_W / 2f
            val py = ShelfModel.BOOK_H / 2f
            android.opengl.Matrix.translateM(m, 0, px, py, 0f)
            android.opengl.Matrix.rotateM(m, 0, lean, 0f, 0f, 1f)
            android.opengl.Matrix.translateM(m, 0, -px, -py, 0f)
        }
        // F · M · F with F = diag(1, -1, 1, 1).
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                val s = (if (row == 1) -1f else 1f) * (if (col == 1) -1f else 1f)
                f[col * 4 + row] = m[col * 4 + row] * s
            }
        }
    }

    private var lastPos = 0f

    private fun setTransform(entity: Int) {
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(entity), f)
    }

    // ---------------------------------------------------------------- books

    private fun createBook(): BookEntity {
        val entity = EntityManager.get().create()
        val cover = textured.createInstance().apply { paper(this, .74f, .14f) }
        val spine = textured.createInstance().apply { paper(this, .78f, .1f) }
        // Until the textures arrive the jacket shows plain paper.
        cover.setParameter("baseColorMap", pagesTexture, sampler)
        spine.setParameter("baseColorMap", pagesTexture, sampler)
        val hw = ShelfModel.BOOK_W / 2f
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        RenderableManager.Builder(GROUPS)
            .boundingBox(Box(0f, 0f, 0f, hw + 1f, hh + 1f, hd + 1f))
            .also { b ->
                val mis = arrayOf(cover, spine, pagesMi, edgeMi, backMi)
                for (g in 0 until GROUPS) {
                    b.geometry(g, RenderableManager.PrimitiveType.TRIANGLES, bookVb, bookIb, bookRanges[g * 2], bookRanges[g * 2 + 1])
                    b.material(g, mis[g])
                }
            }.castShadows(true)
            .receiveShadows(true)
            .screenSpaceContactShadows(true)
            .build(engine, entity)
        return BookEntity(entity, cover, spine)
    }

    private fun applyTextures(
        e: BookEntity,
        t: ShelfTextures,
    ) {
        val oldCover = e.coverTex
        val oldSpine = e.spineTex
        e.coverTex = upload(t.cover)
        e.spineTex = upload(t.spine)
        e.cover.setParameter("baseColorMap", e.coverTex!!, sampler)
        e.spine.setParameter("baseColorMap", e.spineTex!!, sampler)
        e.source = t
        oldCover?.let { engine.destroyTexture(it) }
        oldSpine?.let { engine.destroyTexture(it) }
    }

    private fun destroyBook(e: BookEntity) {
        if (e.inScene) scene.removeEntity(e.entity)
        engine.destroyEntity(e.entity)
        EntityManager.get().destroy(e.entity)
        engine.destroyMaterialInstance(e.cover)
        engine.destroyMaterialInstance(e.spine)
        e.coverTex?.let { engine.destroyTexture(it) }
        e.spineTex?.let { engine.destroyTexture(it) }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        Choreographer.getInstance().removeFrameCallback(this)
        uiHelper.detach()
        for (e in books.values) destroyBook(e)
        books.clear()
        scene.removeEntity(board)
        engine.destroyEntity(board)
        EntityManager.get().destroy(board)
        engine.destroyEntity(sun)
        EntityManager.get().destroy(sun)
        for (mi in listOf(boardMi, lipMi, pagesMi, edgeMi, backMi)) engine.destroyMaterialInstance(mi)
        engine.destroyTexture(pagesTexture)
        engine.destroyVertexBuffer(bookVb)
        engine.destroyIndexBuffer(bookIb)
        engine.destroyVertexBuffer(boardVb)
        engine.destroyIndexBuffer(boardIb)
        engine.destroyMaterial(textured)
        engine.destroyMaterial(plain)
        engine.destroyIndirectLight(indirect)
        engine.destroyColorGrading(colorGrading)
        engine.destroyRenderer(renderer)
        engine.destroyView(view)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        swapChain?.let { engine.destroySwapChain(it) }
        engine.destroy()
    }

    // ---------------------------------------------------------------- materials

    private fun paper(
        mi: MaterialInstance,
        roughness: Float,
        clearCoat: Float,
    ) {
        mi.setParameter("roughness", roughness)
        mi.setParameter("clearCoat", clearCoat)
        mi.setParameter("clearCoatRoughness", .55f)
    }

    private fun color(
        mi: MaterialInstance,
        argb: Int,
        roughness: Float,
    ) {
        fun lin(c: Int): Float {
            val v = c / 255f
            return if (v <= .04045f) v / 12.92f else Math.pow(((v + .055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        mi.setParameter("baseColor", lin((argb shr 16) and 0xFF), lin((argb shr 8) and 0xFF), lin(argb and 0xFF))
        mi.setParameter("roughness", roughness)
    }

    private fun loadMaterial(
        name: String,
        build: () -> ByteBuffer,
    ): Material {
        val cache = File(context.cacheDir, "filament/$name-$MATERIAL_VERSION.filamat")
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

    private fun buildTextured(): ByteBuffer =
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

    private fun buildPlain(): ByteBuffer =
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

    private fun upload(bmp: Bitmap): Texture {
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

    // ---------------------------------------------------------------- meshes

    private class Mesh(val vb: VertexBuffer, val ib: IndexBuffer, val ranges: IntArray)

    /** Interleaved position (3) + tangent frame quaternion (4) + uv (2), grouped by primitive. */
    private class MeshBuilder(groups: Int) {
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

        fun build(engine: Engine): Mesh {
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
            return Mesh(vb, ib, ranges)
        }
    }

    /**
     * A bunko in Filament's y-up space, centred on the origin: front and back boards and the spine
     * are 1-unit-thick slabs of the jacket; the page block is inset from them, so its top, bottom and
     * fore edge read as a separate stack of leaves.
     */
    private fun bookMesh(): Mesh {
        val w = ShelfModel.BOOK_W / 2f
        val h = ShelfModel.BOOK_H / 2f
        val d = ShelfModel.BOOK_D / 2f
        val t = 1f
        val mb = MeshBuilder(GROUPS)
        // Front board: jacket art outside, paper-white edges.
        mb.box(-w, -h, -d, -w + t, h, d, px = -1, nx = COVER, py = EDGE, ny = EDGE, pz = -1, nz = EDGE)
        // Back board.
        mb.box(w - t, -h, -d, w, h, d, px = BACK, nx = -1, py = EDGE, ny = EDGE, pz = -1, nz = EDGE)
        // Spine.
        mb.box(-w, -h, d - t, w, h, d, px = -1, nx = -1, py = EDGE, ny = EDGE, pz = SPINE, nz = -1)
        // Page block, inset.
        mb.box(-w + t, -h + 1.6f, -d + 1.2f, w - t, h - 1.6f, d - t, px = -1, nx = -1, py = PAGES, ny = PAGES, pz = -1, nz = PAGES, tileU = 4f)
        return mb.build(engine)
    }

    /** The board, with its front top edge eased off by a small chamfer that catches the key light. */
    private fun boardMesh(): Mesh {
        val mb = MeshBuilder(2)
        val hd = ShelfModel.SHELF_DEPTH / 2f
        val c = 1.6f
        val x0 = -2000f
        val x1 = 2000f
        mb.box(x0, -5f, -hd, x1, 5f, hd - c, px = 0, nx = 0, py = 0, ny = 0, pz = -1, nz = 0)
        mb.box(x0, -5f, hd - c, x1, 5f - c, hd, px = 0, nx = 0, py = -1, ny = 0, pz = 0, nz = -1)
        val k = 1f / sqrt(2f)
        mb.quad(1, floatArrayOf(x0, 5f, hd - c, x1, 5f, hd - c, x1, 5f - c, hd, x0, 5f - c, hd), floatArrayOf(0f, k, k), floatArrayOf(1f, 0f, 0f))
        return mb.build(engine)
    }

    private fun normalize(
        x: Float,
        y: Float,
        z: Float,
    ): FloatArray {
        val l = sqrt(x * x + y * y + z * z)
        return floatArrayOf(x / l, y / l, z / l)
    }

    companion object {
        private const val COVER = 0
        private const val SPINE = 1
        private const val PAGES = 2
        private const val EDGE = 3
        private const val BACK = 4
        private const val GROUPS = 5
        private const val MATERIAL_VERSION = 1

        /** Creates the renderer, or null when this device cannot run Filament (no GLES 3, missing native code…). */
        fun createOrNull(
            context: Context,
            dark: Boolean,
            frameSource: () -> FilamentShelfFrame,
        ): FilamentShelfRenderer? =
            runCatching {
                // Load the native library before any field (e.g. TextureSampler) touches JNI.
                Filament.init()
                FilamentShelfRenderer(context, dark, frameSource)
            }.onFailure { android.util.Log.w("KireiShelf", "Filament shelf unavailable, using the Canvas shelf", it) }.getOrNull()
    }
}
