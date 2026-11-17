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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.cos
import kotlin.math.sin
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
 * a studio key with filtered VSM shadows, spherical-harmonics ambient light and SSAO. The camera matches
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
    private val reflections: Texture
    private val colorGrading: ColorGrading
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val displayHelper = DisplayHelper(context)
    private var swapChain: SwapChain? = null
    private var widthPx = 1
    private var heightPx = 1
    private var running = false
    private var destroyed = false

    private val textured: Material
    private val bookMat: Material
    private val jacketMap: Texture
    private val paperMap: Texture
    private val fill: Int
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
        view.setShadowType(View.ShadowType.VSM)
        // A prefiltered shadow is stable while the book glides. AO supplies the close contact;
        // the broad shadow stays soft without stochastic blocker-search noise on mobile GPUs.
        view.setVsmShadowOptions(
            View.VsmShadowOptions().apply {
                msaaSamples = 1
                mipmapping = true
                lightBleedReduction = .3f
            },
        )
        view.ambientOcclusionOptions =
            View.AmbientOcclusionOptions().apply {
                enabled = true
                radius = 6f
                bias = .5f
                intensity = if (dark) .4f else .5f
                power = 1f
                quality = View.QualityLevel.LOW
            }
        // FXAA also filters the post-process output; stacking 4x MSAA on top costs a full-screen
        // multisample buffer without smoothing the already-filtered VSM shadow any further.
        view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply { enabled = false }
        view.antiAliasing = View.AntiAliasing.FXAA
        colorGrading = ColorGrading.Builder().toneMapper(ToneMapper.PBRNeutralToneMapper()).build(engine)
        view.colorGrading = colorGrading
        renderer.clearOptions = Renderer.ClearOptions().apply { clear = true; clearColor = floatArrayOf(0f, 0f, 0f, 0f) }
        camera.setExposure(16f, 1f / 125f, 100f)

        // Neutral product lighting preserves the jacket artwork; the environment supplies the
        // broad reflected softbox rather than an extra moving light or a painted-on white stripe.
        sun = EntityManager.get().create()
        val dir = normalize(.32f, -.88f, -.35f)
        LightManager.Builder(LightManager.Type.SUN)
            .color(1f, .97f, .92f)
            .intensity(if (dark) 40_000f else 52_000f)
            .direction(dir[0], dir[1], dir[2])
            .sunAngularRadius(if (dark) 2.8f else 3.5f)
            .castShadows(true)
            .shadowOptions(
                LightManager.ShadowOptions().apply {
                    mapSize = 1024
                    shadowCascades = 1
                    constantBias = .3f
                    normalBias = .6f
                    stable = true
                    shadowFar = 1600f
                    blurWidth = 6f
                    screenSpaceContactShadows = false
                },
            ).build(engine, sun)
        scene.addEntity(sun)
        // Low-contrast front fill keeps dark printed covers readable.
        fill = EntityManager.get().create()
        val fillDir = normalize(-.45f, -.35f, -.82f)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(.88f, .94f, 1f)
            .intensity(if (dark) 20_000f else 14_000f)
            .direction(fillDir[0], fillDir[1], fillDir[2])
            .castShadows(false)
            .build(engine, fill)
        scene.addEntity(fill)
        val ambient = floatArrayOf(.86f, .93f, 1f)
        val sh = FloatArray(27)
        for (c in 0 until 3) {
            sh[c] = ambient[c]
            sh[3 + c] = ambient[c] * .25f // L1-1: brighter from above
            sh[6 + c] = ambient[c] * .45f // L10: brighter from the viewer's side (front fill)
        }
        reflections = FilamentShelfStudio.reflections(engine)
        indirect = IndirectLight.Builder().reflections(reflections).irradiance(3, sh).intensity(if (dark) 27_000f else 26_000f).build(engine)
        scene.indirectLight = indirect

        textured = FilamentShelfAssets.loadMaterial(context, engine, "shelf_textured", MATERIAL_VERSION, FilamentShelfAssets::textured)
        bookMat = FilamentShelfAssets.loadMaterial(context, engine, "shelf_book", MATERIAL_VERSION, FilamentShelfAssets::book)
        jacketMap = uploadData(ShelfSurfaces.jacket())
        paperMap = uploadData(ShelfSurfaces.paper())
        plain = FilamentShelfAssets.loadMaterial(context, engine, "shelf_plain", MATERIAL_VERSION, FilamentShelfAssets::plain)

        val bookMesh = bookMesh()
        bookVb = bookMesh.vb
        bookIb = bookMesh.ib
        bookRanges = bookMesh.ranges
        val boardMesh = boardMesh()
        boardVb = boardMesh.vb
        boardIb = boardMesh.ib
        boardRanges = boardMesh.ranges

        boardMi = plain.createInstance().apply { color(this, if (dark) 0xFF474C57.toInt() else 0xFFE6ECEE.toInt(), .55f) }
        edgeMi = plain.createInstance().apply { color(this, 0xFFECEAE5.toInt(), .85f) }
        lipMi = plain.createInstance().apply { color(this, if (dark) 0xFF474C57.toInt() else 0xFFE6ECEE.toInt(), .55f) }
        backMi = plain.createInstance().apply { color(this, if (dark) 0xFF3D4047.toInt() else 0xFFDADCE0.toInt(), .7f) }
        pagesTexture = upload(pagesBitmap())
        pagesMi = textured.createInstance().apply {
            setParameter("baseColorMap", pagesTexture, repeatSampler)
            setParameter("roughness", .92f)
            setParameter("clearCoat", 0f)
            setParameter("clearCoatRoughness", .6f)
        }
        board = EntityManager.get().create()
        RenderableManager.Builder(2)
            .boundingBox(Box(0f, 0f, (BOARD_FRONT + BOARD_BACK) / 2f, 2000f, 6f, (BOARD_FRONT - BOARD_BACK) / 2f))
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
        val cam = ShelfCamera(widthPx.toFloat(), heightPx.toFloat(), frame.pos, ShelfFrame.forView(widthPx.toFloat(), heightPx.toFloat(), studio = true))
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
        val cover = bookMat.createInstance().apply { jacket(this, ShelfModel.BOOK_D, NO_LABEL) }
        val spine = bookMat.createInstance().apply { jacket(this, ShelfModel.BOOK_W, NO_LABEL) }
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
        val r = t.spineLabel
        e.spine.setParameter("labelRect", r[0], r[1], r[2], r[3])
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
        engine.destroyEntity(fill)
        EntityManager.get().destroy(fill)
        engine.destroyTexture(jacketMap)
        engine.destroyTexture(paperMap)
        for (mi in listOf(boardMi, lipMi, pagesMi, edgeMi, backMi)) engine.destroyMaterialInstance(mi)
        engine.destroyTexture(pagesTexture)
        engine.destroyVertexBuffer(bookVb)
        engine.destroyIndexBuffer(bookIb)
        engine.destroyVertexBuffer(boardVb)
        engine.destroyIndexBuffer(boardIb)
        engine.destroyMaterial(textured)
        engine.destroyMaterial(bookMat)
        engine.destroyMaterial(plain)
        engine.destroyIndirectLight(indirect)
        engine.destroyTexture(reflections)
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

    /**
     * The jacket is matte-laminated stock with a linen emboss: a soft satin sheen over the print
     * that picks out the weave as the book turns. The spine label and the obi are plain uncoated
     * paper: dull, fibrous, slightly mottled.
     */
    private fun jacket(
        mi: MaterialInstance,
        faceWidth: Float,
        label: FloatArray,
    ) {
        mi.setParameter("faceSize", faceWidth, ShelfModel.BOOK_H)
        mi.setParameter("labelRect", label[0], label[1], label[2], label[3])
        mi.setParameter("obiTop", 1f - ShelfModel.obiHeight / ShelfModel.BOOK_H)
        mi.setParameter("jacketMap", jacketMap, repeatSampler)
        mi.setParameter("paperMap", paperMap, repeatSampler)
        // Texture tile sizes in design units: a thread every ~1.3 units, paper fibres a bit larger.
        mi.setParameter("jacketScale", 42f)
        mi.setParameter("paperScale", 64f)
        mi.setParameter("jacketBump", .12f)
        mi.setParameter("paperBump", .28f)
        mi.setParameter("jacketRoughness", .46f)
        mi.setParameter("clearCoat", .22f)
        mi.setParameter("clearCoatRoughness", .32f)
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

    /** Uploads a linear (non-colour) data map, such as a normal map, with mipmaps. */
    private fun uploadData(px: IntArray): Texture {
        val n = ShelfSurfaces.SIZE
        val levels = floor(ln(n.toDouble()) / ln(2.0)).toInt() + 1
        val tex =
            Texture.Builder()
                .width(n)
                .height(n)
                .levels(levels)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.BLIT_SRC or Texture.Usage.BLIT_DST)
                .build(engine)
        // Raw RGBA bytes: a Bitmap would premultiply rgb by the alpha channel and spoil the normals.
        val buf = ByteBuffer.allocateDirect(n * n * 4).order(ByteOrder.nativeOrder())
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

    // ---------------------------------------------------------------- meshes

    /**
     * A bunko in Filament's y-up space, centred on the origin: front and back boards and the spine
     * are 1-unit-thick slabs of the jacket; the page block is inset from them, so its top, bottom and
     * fore edge read as a separate stack of leaves.
     */
    private fun bookMesh(): FilamentMesh {
        val w = ShelfModel.BOOK_W / 2f
        val h = ShelfModel.BOOK_H / 2f
        val d = ShelfModel.BOOK_D / 2f
        val t = 1f
        val mb = FilamentMeshBuilder(GROUPS)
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

    /** A continuous radiused lip: the highlight rolls across it rather than stopping at a bevel. */
    private fun boardMesh(): FilamentMesh {
        val mb = FilamentMeshBuilder(2)
        // Leave a real landing surface beneath the pulled-out book. The original shallow board
        // ended behind it, so there was nowhere for its moving shadow to be received.
        val hd = BOARD_FRONT
        val c = 2.8f
        val x0 = -2000f
        val x1 = 2000f
        mb.box(x0, -5f, BOARD_BACK, x1, 5f, hd - c, px = 0, nx = 0, py = 0, ny = 0, pz = -1, nz = 0)
        mb.box(x0, -5f, hd - c, x1, 5f - c, hd, px = 0, nx = 0, py = -1, ny = 0, pz = 0, nz = -1)
        repeat(12) { i ->
            val a = i * Math.PI.toFloat() / 24f
            val b = (i + 1) * Math.PI.toFloat() / 24f
            val y0 = 5f - c + c * cos(a)
            val z0 = hd - c + c * sin(a)
            val y1 = 5f - c + c * cos(b)
            val z1 = hd - c + c * sin(b)
            val mid = (a + b) / 2f
            mb.quad(1, floatArrayOf(x0, y0, z0, x1, y0, z0, x1, y1, z1, x0, y1, z1), floatArrayOf(0f, cos(mid), sin(mid)), floatArrayOf(1f, 0f, 0f))
        }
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
        private const val MATERIAL_VERSION = 3
        private const val BOARD_BACK = -ShelfModel.SHELF_DEPTH / 2f
        private const val BOARD_FRONT = ShelfModel.SHELF_DEPTH / 2f + ShelfModel.BOOK_D + ShelfModel.PULL + 420f
        private val NO_LABEL = floatArrayOf(-1f, -1f, -1f, -1f)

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
