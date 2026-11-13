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
import kotlin.math.abs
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
    /** Backdrop colour the floor takes on (it follows the chosen cover). */
    val floorColor: Int,
    /** The chosen cover's accent, tinting the soft fill light. */
    val accent: Int,
)

/**
 * 书架3 (experimental): the same shelf scene as [ShelfHome], rendered with Filament's physically
 * based pipeline — matte paper jackets with a faint laminate clear coat, an inset page block,
 * a sun with soft shadows and spherical-harmonics ambient light. The books stand like exhibits on
 * a lacquered floor in the colour of the chosen cover: the floor has no edge (it melts into the
 * backdrop) and mirrors the books, and the books that are not chosen step back into the dim. The camera matches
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
    private val bookMat: Material
    private val jacketMap: Texture
    private val paperMap: Texture
    private val fill: Int
    private val plain: Material
    private val floorMat: Material
    private val mirrorMat: Material
    private val bookVb: VertexBuffer
    private val bookIb: IndexBuffer
    private val bookRanges: IntArray
    private val floorVb: VertexBuffer
    private val floorIb: IndexBuffer
    private val floor: Int
    private val floorMi: MaterialInstance
    private val pagesTexture: Texture
    private val edgeColor = 0xFFF1EDE5.toInt()
    private val backColor = if (dark) 0xFF44454C.toInt() else 0xFFD8D3C9.toInt()

    /** Floor plane (world normal, offset) and track depth axis, refreshed when the camera moves (on resize). */
    private val plane = FloatArray(4)
    private val zAxis = FloatArray(4)
    private val xAxis = FloatArray(4)
    private val eye = FloatArray(3)
    private var floorArgb = 0
    private var accentArgb = 0
    private val sampler =
        TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.CLAMP_TO_EDGE).apply { setAnisotropy(8f) }
    private val repeatSampler =
        TextureSampler(TextureSampler.MinFilter.LINEAR_MIPMAP_LINEAR, TextureSampler.MagFilter.LINEAR, TextureSampler.WrapMode.REPEAT).apply { setAnisotropy(8f) }

    /** One book and its reflection; [mis] / [mirrorMis] are per face group (cover, spine, pages, edge, back). */
    private class BookEntity(
        val entity: Int,
        val mirror: Int,
        val mis: Array<MaterialInstance>,
        val mirrorMis: Array<MaterialInstance>,
        var source: ShelfTextures? = null,
        var coverTex: Texture? = null,
        var spineTex: Texture? = null,
        var inScene: Boolean = false,
        var shade: Float = -1f,
    ) {
        val cover get() = mis[COVER]
        val spine get() = mis[SPINE]
    }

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
        // DPCF: soft, contact-hardening shadows at a fraction of PCSS's cost.
        view.setShadowType(View.ShadowType.DPCF)
        view.setSoftShadowOptions(
            View.SoftShadowOptions().apply {
                penumbraScale = if (dark) 1.15f else 1.6f
                penumbraRatioScale = 1f
            },
        )
        view.ambientOcclusionOptions =
            View.AmbientOcclusionOptions().apply {
                enabled = true
                radius = if (dark) 7f else 10f
                bias = .6f
                intensity = if (dark) .5f else .85f
                power = 1f
                quality = View.QualityLevel.LOW
                lowPassFilter = View.QualityLevel.LOW
                upsampling = View.QualityLevel.LOW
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
        val dir = if (dark) normalize(.16f, -.95f, .22f) else normalize(.2f, -.93f, .26f)
        LightManager.Builder(LightManager.Type.SUN)
            .color(1f, .955f, .9f)
            .intensity(if (dark) 40_000f else 68_000f)
            .direction(dir[0], dir[1], dir[2])
            .sunAngularRadius(if (dark) 1.4f else 2.0f)
            .castShadows(true)
            .shadowOptions(
                LightManager.ShadowOptions().apply {
                    mapSize = 2048
                    shadowCascades = 1
                    constantBias = .6f
                    normalBias = 1f
                    stable = false
                    screenSpaceContactShadows = true
                    stepCount = 8
                    // Only the books and the floor near them: keeps the map's texels small.
                    shadowFar = 1500f
                },
            ).build(engine, sun)
        scene.addEntity(sun)
        // A broad, shadowless fill from the viewer's upper right, as a soft box would give: it keeps
        // the jackets readable in the dark and lets the surface texture catch a second highlight.
        fill = EntityManager.get().create()
        val fillDir = normalize(-.45f, -.35f, -.82f)
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(if (dark) .93f else 1f, if (dark) .95f else .98f, 1f)
            .intensity(if (dark) 22_000f else 9_000f)
            .direction(fillDir[0], fillDir[1], fillDir[2])
            .castShadows(false)
            .build(engine, fill)
        scene.addEntity(fill)
        val ambient = if (dark) floatArrayOf(.74f, .76f, .82f) else floatArrayOf(1f, .97f, .93f)
        val sh = FloatArray(27)
        for (c in 0 until 3) {
            sh[c] = ambient[c]
            sh[3 + c] = ambient[c] * .25f // L1-1: brighter from above
            sh[6 + c] = ambient[c] * .45f // L10: brighter from the viewer's side (front fill)
        }
        indirect = IndirectLight.Builder().irradiance(3, sh).intensity(if (dark) 26_000f else 28_000f).build(engine)
        scene.indirectLight = indirect

        textured = FilamentShelfAssets.loadMaterial(context, engine, "shelf_textured", MATERIAL_VERSION, FilamentShelfAssets::textured)
        bookMat = FilamentShelfAssets.loadMaterial(context, engine, "shelf_book", MATERIAL_VERSION, FilamentShelfAssets::book)
        jacketMap = uploadData(ShelfSurfaces.jacket())
        paperMap = uploadData(ShelfSurfaces.paper())
        plain = FilamentShelfAssets.loadMaterial(context, engine, "shelf_plain", MATERIAL_VERSION, FilamentShelfAssets::plain)
        floorMat = FilamentShelfAssets.loadMaterial(context, engine, "shelf_floor", MATERIAL_VERSION, FilamentShelfAssets::floor)
        mirrorMat = FilamentShelfAssets.loadMaterial(context, engine, "shelf_mirror", MATERIAL_VERSION, FilamentShelfAssets::mirror)

        val bookMesh = bookMesh()
        bookVb = bookMesh.vb
        bookIb = bookMesh.ib
        bookRanges = bookMesh.ranges
        pagesTexture = upload(pagesBitmap())
        val floorMesh = floorMesh()
        floorVb = floorMesh.vb
        floorIb = floorMesh.ib
        floorMi = floorMat.createInstance().apply {
            setParameter("alpha", if (dark) FLOOR_ALPHA_DARK else FLOOR_ALPHA_LIGHT)
            setParameter("roughness", if (dark) .42f else .5f)
            setParameter("baseColor", 0f, 0f, 0f)
            setParameter("shadow", if (dark) .4f else .22f, if (dark) .72f else .62f)
            setParameter("exhibit", 0f, 0f, 0f, 0f)
        }
        floor = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, -.5f, (FLOOR_BACK + FLOOR_FRONT) / 2f, FLOOR_HALF_WIDTH, 1f, (FLOOR_FRONT - FLOOR_BACK) / 2f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, floorVb, floorIb, floorMesh.ranges[0], floorMesh.ranges[1])
            .material(0, floorMi)
            .castShadows(false)
            .receiveShadows(false)
            .build(engine, floor)
        scene.addEntity(floor)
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
        // The floor follows the scroll so it never ends; its top is y = 0.5 (design, y down).
        designTransform(cam, 0f, 0f, 0f, 0f, withTrack = false)
        setTransform(floor)
        updateFloor(frame)
        // The exhibit's painted shadow follows the book nearest to being chosen.
        frame.books.maxByOrNull { it.pose.near }?.pose?.let { p ->
            val lift = -(p.y + ShelfModel.BOOK_H / 2f)
            val x = p.x - frame.pos * ShelfModel.GAP
            floorMi.setParameter("exhibit", x, p.z, Math.toRadians(p.rotY.toDouble()).toFloat(), if (p.near > .05f) lift else 0f)
        }
        val keep = HashSet<Long>()
        for (b in frame.books) {
            keep += b.id
            val e = books.getOrPut(b.id) { createBook() }
            if (b.textures !== e.source && b.textures != null) applyTextures(e, b.textures)
            setShade(e, 1f - (if (dark) DIM_DARK else DIM_LIGHT) * (1f - b.pose.near))
            designTransform(cam, b.pose.x, b.pose.y, b.pose.z, b.pose.rotY, withTrack = true, lean = b.pose.lean)
            setTransform(e.entity)
            designTransform(cam, b.pose.x, b.pose.y, b.pose.z, b.pose.rotY, withTrack = true, lean = b.pose.lean, mirrored = true)
            setTransform(e.mirror)
            if (!e.inScene) {
                scene.addEntity(e.entity)
                scene.addEntity(e.mirror)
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
        if (eye[0] != ox.toFloat() || eye[1] != -oy.toFloat() || plane[3] == 0f) {
            eye[0] = ox.toFloat()
            eye[1] = -oy.toFloat()
            eye[2] = p.toFloat()
            measureFloor(cam)
            for (e in books.values) for (mi in e.mirrorMis) floorParams(mi, mirror = true)
            floorParams(floorMi, mirror = false)
        }
    }

    /** World-space floor plane and track depth axis, from the rig (a rigid transform). */
    private fun measureFloor(cam: ShelfCamera) {
        designTransform(cam, 0f, 0f, 0f, 0f, withTrack = false)
        // Local (y-up) +y is the floor normal, local +z the track depth axis; design y = 0.5 is local -0.5.
        val ox = f[12]
        val oy = f[13]
        val oz = f[14]
        plane[0] = f[4]
        plane[1] = f[5]
        plane[2] = f[6]
        plane[3] = plane[0] * (ox - .5f * f[4]) + plane[1] * (oy - .5f * f[5]) + plane[2] * (oz - .5f * f[6])
        zAxis[0] = f[8]
        zAxis[1] = f[9]
        zAxis[2] = f[10]
        zAxis[3] = zAxis[0] * ox + zAxis[1] * oy + zAxis[2] * oz
        xAxis[0] = f[0]
        xAxis[1] = f[1]
        xAxis[2] = f[2]
        xAxis[3] = xAxis[0] * ox + xAxis[1] * oy + xAxis[2] * oz
    }

    private fun floorParams(
        mi: MaterialInstance,
        mirror: Boolean,
    ) {
        mi.setParameter("zAxis", zAxis[0], zAxis[1], zAxis[2], zAxis[3])
        mi.setParameter("fade", FLOOR_BACK + 20f, FLOOR_BACK + 70f, FLOOR_FADE_FROM, FLOOR_FRONT)
        if (!mirror) {
            mi.setParameter("xAxis", xAxis[0], xAxis[1], xAxis[2], xAxis[3])
        }
        if (mirror) {
            mi.setParameter("plane", plane[0], plane[1], plane[2], plane[3])
            mi.setParameter("depth", MIRROR_DEPTH)
        }
    }

    /** The floor takes the backdrop colour, and the fill light a breath of the cover's accent. */
    private fun updateFloor(frame: FilamentShelfFrame) {
        if (frame.floorColor != floorArgb) {
            floorArgb = frame.floorColor
            val c = linear(floorArgb)
            floorMi.setParameter("baseColor", c[0], c[1], c[2])
        }
        if (frame.accent != accentArgb) {
            accentArgb = frame.accent
            val c = linear(accentArgb)
            val k = if (dark) .3f else .18f
            engine.lightManager.setColor(engine.lightManager.getInstance(fill), 1f - k + k * c[0] * 2f, 1f - k + k * c[1] * 2f, 1f - k + k * c[2] * 2f)
        }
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
        mirrored: Boolean = false,
    ) {
        android.opengl.Matrix.setIdentityM(m, 0)
        android.opengl.Matrix.translateM(m, 0, cam.rigX, cam.rigY, ShelfModel.RIG_Z)
        android.opengl.Matrix.rotateM(m, 0, ShelfModel.RIG_ROT_X, 1f, 0f, 0f)
        android.opengl.Matrix.rotateM(m, 0, ShelfModel.RIG_ROT_Y, 0f, 1f, 0f)
        if (mirrored) {
            // Reflect the track about the floor top (design y = 0.5): y -> 1 - y.
            android.opengl.Matrix.translateM(m, 0, 0f, 1f, 0f)
            android.opengl.Matrix.scaleM(m, 0, 1f, -1f, 1f)
        }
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
        val pages = textured.createInstance().apply {
            setParameter("baseColorMap", pagesTexture, repeatSampler)
            setParameter("roughness", .92f)
            setParameter("clearCoat", 0f)
            setParameter("clearCoatRoughness", .6f)
        }
        val edge = plain.createInstance().apply { color(this, edgeColor, .85f) }
        val back = plain.createInstance().apply { color(this, backColor, .8f) }
        val mis = arrayOf(cover, spine, pages, edge, back)
        for (mi in mis) mi.setParameter("shade", 1f)
        val mirrorMis =
            Array(GROUPS) { g ->
                mirrorMat.createInstance().apply {
                    setParameter("baseColorMap", pagesTexture, if (g == PAGES) repeatSampler else sampler)
                    setParameter("mapMix", if (g == EDGE || g == BACK) 0f else 1f)
                    setParameter("strength", if (dark) MIRROR_STRENGTH_DARK else MIRROR_STRENGTH_LIGHT)
                    floorParams(this, mirror = true)
                }
            }
        val hw = ShelfModel.BOOK_W / 2f
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        fun renderable(
            e: Int,
            m: Array<MaterialInstance>,
            reflection: Boolean,
        ) {
            val b = RenderableManager.Builder(GROUPS).boundingBox(Box(0f, 0f, 0f, hw + 1f, hh + 1f, hd + 1f))
            for (g in 0 until GROUPS) {
                b.geometry(g, RenderableManager.PrimitiveType.TRIANGLES, bookVb, bookIb, bookRanges[g * 2], bookRanges[g * 2 + 1])
                b.material(g, m[g])
            }
            if (reflection) {
                // A later channel is drawn strictly after the books and the floor, so the reflection
                // always lies on the floor (depth-tested against the books).
                b.channel(MIRROR_CHANNEL).castShadows(false).receiveShadows(false)
            } else {
                b.castShadows(true).receiveShadows(true).screenSpaceContactShadows(true)
            }
            b.build(engine, e)
        }
        renderable(entity, mis, reflection = false)
        val mirror = EntityManager.get().create()
        renderable(mirror, mirrorMis, reflection = true)
        return BookEntity(entity, mirror, mis, mirrorMis)
    }

    /** Dims a book that is not the chosen one; its reflection follows. */
    private fun setShade(
        e: BookEntity,
        shade: Float,
    ) {
        if (abs(shade - e.shade) < .004f) return
        e.shade = shade
        for (mi in e.mis) mi.setParameter("shade", shade)
        for (k in 0 until GROUPS) {
            // The page block and edges show their undersides in the mirror: keep them in shadow.
            val g = shade * MIRROR_GAIN * (if (k == PAGES || k == EDGE) .4f else 1f)
            val c = when (k) {
                EDGE -> linear(edgeColor)
                BACK -> linear(backColor)
                else -> floatArrayOf(1f, 1f, 1f)
            }
            e.mirrorMis[k].setParameter("color", c[0] * g, c[1] * g, c[2] * g)
        }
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
        e.mirrorMis[COVER].setParameter("baseColorMap", e.coverTex!!, sampler)
        e.mirrorMis[SPINE].setParameter("baseColorMap", e.spineTex!!, sampler)
        val r = t.spineLabel
        e.spine.setParameter("labelRect", r[0], r[1], r[2], r[3])
        e.source = t
        oldCover?.let { engine.destroyTexture(it) }
        oldSpine?.let { engine.destroyTexture(it) }
    }

    private fun destroyBook(e: BookEntity) {
        if (e.inScene) {
            scene.removeEntity(e.entity)
            scene.removeEntity(e.mirror)
        }
        for (id in intArrayOf(e.entity, e.mirror)) {
            engine.destroyEntity(id)
            EntityManager.get().destroy(id)
        }
        for (mi in e.mis) engine.destroyMaterialInstance(mi)
        for (mi in e.mirrorMis) engine.destroyMaterialInstance(mi)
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
        scene.removeEntity(floor)
        engine.destroyEntity(floor)
        EntityManager.get().destroy(floor)
        engine.destroyEntity(sun)
        EntityManager.get().destroy(sun)
        engine.destroyEntity(fill)
        EntityManager.get().destroy(fill)
        engine.destroyTexture(jacketMap)
        engine.destroyTexture(paperMap)
        engine.destroyMaterialInstance(floorMi)
        engine.destroyTexture(pagesTexture)
        engine.destroyVertexBuffer(bookVb)
        engine.destroyIndexBuffer(bookIb)
        engine.destroyVertexBuffer(floorVb)
        engine.destroyIndexBuffer(floorIb)
        engine.destroyMaterial(textured)
        engine.destroyMaterial(bookMat)
        engine.destroyMaterial(plain)
        engine.destroyMaterial(floorMat)
        engine.destroyMaterial(mirrorMat)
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
        mi.setParameter("jacketBump", if (dark) .55f else .45f)
        mi.setParameter("paperBump", if (dark) .8f else .7f)
        mi.setParameter("jacketRoughness", .5f)
        mi.setParameter("clearCoat", .3f)
        mi.setParameter("clearCoatRoughness", .42f)
    }

    private fun color(
        mi: MaterialInstance,
        argb: Int,
        roughness: Float,
    ) {
        val c = linear(argb)
        mi.setParameter("baseColor", c[0], c[1], c[2])
        mi.setParameter("roughness", roughness)
    }

    private fun linear(argb: Int): FloatArray {
        fun lin(c: Int): Float {
            val v = c / 255f
            return if (v <= .04045f) v / 12.92f else Math.pow(((v + .055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
        return floatArrayOf(lin((argb shr 16) and 0xFF), lin((argb shr 8) and 0xFF), lin(argb and 0xFF))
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

    /** The floor: one wide quad at the shelf top (design y = 0.5), deep enough to reach under the chosen book. */
    private fun floorMesh(): FilamentMesh {
        val mb = FilamentMeshBuilder(1)
        val y = -.5f
        val x0 = -FLOOR_HALF_WIDTH
        val x1 = FLOOR_HALF_WIDTH
        mb.quad(0, floatArrayOf(x0, y, FLOOR_BACK, x1, y, FLOOR_BACK, x1, y, FLOOR_FRONT, x0, y, FLOOR_FRONT), floatArrayOf(0f, 1f, 0f), floatArrayOf(1f, 0f, 0f))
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
        private const val MATERIAL_VERSION = 15

        /** Floor extent in track depth: it fades in behind the row and out well in front of the chosen book. */
        private const val FLOOR_BACK = -170f
        private const val FLOOR_FADE_FROM = 230f
        private const val FLOOR_FRONT = 520f
        private const val FLOOR_HALF_WIDTH = 700f

        /** Floor opacity (the backdrop shows through the rest), and how strongly the lacquer mirrors the books. */
        private const val FLOOR_ALPHA_LIGHT = .9f
        private const val FLOOR_ALPHA_DARK = .9f

        /** How quickly the reflection fades below the floor, and its brightness. */
        private const val MIRROR_DEPTH = 34f
        private const val MIRROR_CHANNEL = 3
        private const val MIRROR_STRENGTH_LIGHT = .26f
        private const val MIRROR_STRENGTH_DARK = .26f
        private const val MIRROR_GAIN = .85f

        /** How far the books that are not chosen step back into the dim. */
        private const val DIM_LIGHT = .18f
        private const val DIM_DARK = .42f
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
