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
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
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
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** One book to draw this frame. */
internal class FilamentShelfBook(
    val id: Long,
    val pose: ShelfPose,
    val textures: ShelfTextures?,
    /** 0..1: how worn the book is (from its share of play time). */
    val wear: Float = 0f,
    /** Bookmark ribbon length 0..1, or negative for none. */
    val ribbon: Float = -1f,
)

/** What the renderer needs each frame, read from the Compose state on the main thread. */
internal class FilamentShelfFrame(
    val pos: Float,
    val books: List<FilamentShelfBook>,
    val lastIndex: Int = books.size - 1,
    val timeSec: Float = 0f,
    /** Opening sequence progress, 0→1 once at cold start; 1 afterwards. */
    val intro: Float = 1f,
    /** Phone tilt, -1..1 (high-passed, so any resting posture is neutral). */
    val tiltX: Float = 0f,
    val tiltY: Float = 0f,
    val reduced: Boolean = false,
    val focus: Float = 1f,
)

/**
 * 书架3 「书斋」: the library as a wall of books in a private study, rendered with Filament.
 *
 * The scene is lit like a photograph — a desk lamp at night, sun through venetian blinds by day,
 * a low orange sun at dusk ([FilamentStudyLights]); the bookcase around the library is filled with
 * hand-painted decorative books ([FilamentStudyDecor]); jackets carry linen emboss and hot-foil
 * titles and age with use; a bookmark ribbon hangs from each book. The camera behaves like a lens
 * — shallow depth of field racks focus to the chosen book, bloom, vignette — and orbits a little
 * with the phone's tilt so highlights slide across the foil. The design-space camera still matches
 * [ShelfCamera], so hit testing and the Compose overlays line up.
 *
 * Materials are compiled on the device with filamat the first time and cached in the app cache.
 * Everything runs on the main thread (Choreographer), as Filament requires one engine thread.
 */
internal class FilamentShelfRenderer(
    private val context: Context,
    private val dark: Boolean,
    mood: ShelfMood,
    private val frameSource: () -> FilamentShelfFrame,
) : UiHelper.RendererCallback, Choreographer.FrameCallback {
    private val engine: Engine
    private val renderer: Renderer
    private val scene: Scene
    private val view: View
    private val camera: Camera
    private val cameraEntity: Int
    private val colorGrading: ColorGrading
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private val displayHelper = DisplayHelper(context)
    private var swapChain: SwapChain? = null
    private var widthPx = 1
    private var heightPx = 1
    private var running = false
    private var destroyed = false

    private val look = ShelfMoodLook(mood)
    private val lights: FilamentStudyLights
    private val decor: FilamentStudyDecor
    private val textured: Material
    private val bookMat: Material
    private val plain: Material
    private val jacketMap: Texture
    private val paperMap: Texture
    private val noFoil: Texture
    private val bookVb: VertexBuffer
    private val bookIb: IndexBuffer
    private val bookRanges: IntArray
    private val ribbonMesh: FilamentMesh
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
        val ribbonMi: MaterialInstance,
        val ribbonArc: Int,
        val ribbonTail: Int,
        var source: ShelfTextures? = null,
        var coverTex: Texture? = null,
        var spineTex: Texture? = null,
        var foilTex: Texture? = null,
        var inScene: Boolean = false,
        var wear: Float = -1f,
        var ribbon: Float = -2f,
    )

    private val books = HashMap<Long, BookEntity>()
    private val m = FloatArray(16)
    private val f = FloatArray(16)
    private val blindsTargets = ArrayList<MaterialInstance>()
    private var lastBlindsIntro = -1f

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
        view.blendMode = View.BlendMode.OPAQUE
        view.setShadowType(View.ShadowType.PCSS)
        view.setSoftShadowOptions(
            View.SoftShadowOptions().apply {
                penumbraScale = if (mood == ShelfMood.NIGHT) 1.4f else 1.9f
                penumbraRatioScale = 1.1f
            },
        )
        view.ambientOcclusionOptions =
            View.AmbientOcclusionOptions().apply {
                enabled = true
                radius = 10f
                bias = .6f
                intensity = if (mood == ShelfMood.NIGHT) .8f else 1f
                power = 1.15f
                quality = View.QualityLevel.MEDIUM
            }
        // Point and spot lights are only binned between these depths; the scene sits ~1000 units away.
        view.setDynamicLightingOptions(60f, 3200f)
        view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply { enabled = true; sampleCount = 4 }
        view.antiAliasing = View.AntiAliasing.NONE
        // The lens: shallow depth of field on the chosen book, a soft bloom on foil and lamp, a vignette.
        view.depthOfFieldOptions =
            View.DepthOfFieldOptions().apply {
                enabled = true
                cocScale = DOF_SCALE
                nativeResolution = false
            }
        view.bloomOptions =
            View.BloomOptions().apply {
                enabled = true
                strength = if (mood == ShelfMood.NIGHT) .14f else .08f
                threshold = true
                levels = 6
                lensFlare = false
            }
        view.vignetteOptions =
            View.VignetteOptions().apply {
                enabled = true
                midPoint = if (mood == ShelfMood.NIGHT) .38f else .52f
                roundness = .55f
                feather = .6f
                color = floatArrayOf(0f, 0f, 0f, 1f)
            }
        colorGrading =
            ColorGrading.Builder()
                .toneMapper(ToneMapper.PBRNeutralToneMapper())
                .contrast(if (mood == ShelfMood.NIGHT) 1.08f else 1.04f)
                .saturation(1.04f)
                .build(engine)
        view.colorGrading = colorGrading
        renderer.clearOptions =
            Renderer.ClearOptions().apply {
                clear = true
                val r = look.room
                clearColor = floatArrayOf(lin(r shr 16), lin(r shr 8), lin(r), 1f)
            }
        camera.setExposure(16f, 1f / 125f, 100f)

        lights = FilamentStudyLights(engine, scene, mood)

        textured = FilamentShelfAssets.loadMaterial(context, engine, "shelf_textured", MATERIAL_VERSION, FilamentShelfAssets::textured)
        bookMat = FilamentShelfAssets.loadMaterial(context, engine, "shelf_book", MATERIAL_VERSION, FilamentShelfAssets::book)
        plain = FilamentShelfAssets.loadMaterial(context, engine, "shelf_plain", MATERIAL_VERSION, FilamentShelfAssets::plain)
        jacketMap = uploadData(ShelfSurfaces.jacket(), ShelfSurfaces.SIZE)
        paperMap = uploadData(ShelfSurfaces.paper(), ShelfSurfaces.SIZE)
        noFoil = uploadData(IntArray(4 * 4) { 0xFF000000.toInt() }, 4)

        val bookMesh = FilamentShelfAssets.bookMesh(engine)
        bookVb = bookMesh.vb
        bookIb = bookMesh.ib
        bookRanges = bookMesh.ranges
        ribbonMesh = FilamentShelfAssets.ribbonMesh(engine)

        edgeMi = plain.createInstance().apply { color(this, 0xFFF1EDE5.toInt(), .85f) }
        backMi = plain.createInstance().apply { color(this, if (dark) 0xFF44454C.toInt() else 0xFFD8D3C9.toInt(), .8f) }
        pagesTexture = upload(pagesBitmap())
        pagesMi =
            textured.createInstance().apply {
                setParameter("baseColorMap", pagesTexture, repeatSampler)
                setParameter("uvScale", 1f, 1f)
                setParameter("tint", 1f, 1f, 1f)
                setParameter("roughness", .92f)
                setParameter("clearCoat", 0f)
                setParameter("clearCoatRoughness", .6f)
            }
        decor =
            FilamentStudyDecor(
                StudyKit(
                    engine = engine,
                    scene = scene,
                    textured = textured,
                    plain = plain,
                    bookMat = bookMat,
                    bookVb = bookVb,
                    bookIb = bookIb,
                    bookRanges = bookRanges,
                    pagesMi = pagesMi,
                    edgeMi = edgeMi,
                    jacketMap = jacketMap,
                    paperMap = paperMap,
                    clampSampler = sampler,
                    repeatSampler = repeatSampler,
                    upload = ::upload,
                    uploadMask = ::uploadMask,
                    color = ::color,
                    placer = StudyPlacer { e, x, y, z, rotY, track, lean, sx, sy, sz ->
                        designTransform(currentCam, x, y, z, rotY, track, lean, sx, sy, sz)
                        setTransform(e)
                    },
                ),
                look,
                dark,
            )
        blindsTargets += listOf(edgeMi, backMi, pagesMi)
        blindsTargets += decor.blindsMaterials
        for (mi in blindsTargets) lights.applyBlinds(mi, 0f)
        uiHelper.renderCallback = this
        uiHelper.isOpaque = true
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

    override fun onResized(
        width: Int,
        height: Int,
    ) {
        widthPx = max(1, width)
        heightPx = max(1, height)
        view.viewport = Viewport(0, 0, widthPx, heightPx)
    }

    // ---------------------------------------------------------------- frame

    private var currentCam = ShelfCamera(1f, 1f, 0f)
    private val stage = FloatArray(3)
    private val focusPoint = FloatArray(3)

    override fun doFrame(frameTimeNanos: Long) {
        if (destroyed) return
        Choreographer.getInstance().postFrameCallback(this)
        val chain = swapChain ?: return
        if (!uiHelper.isReadyToRender) return
        val frame = frameSource()
        lastPos = frame.pos
        val cam = ShelfCamera(widthPx.toFloat(), heightPx.toFloat(), frame.pos, ShelfFrame.forView(widthPx.toFloat(), heightPx.toFloat()))
        currentCam = cam
        // The stage: where a chosen book comes to rest (the same place for every book).
        val rest = ShelfMotion.pose(0, 0f, 0f, true)
        worldOf(cam, rest.x, rest.y, rest.z, stage)
        // Focus on whichever book is most pulled out; with none, the row itself.
        val lead = frame.books.maxByOrNull { it.pose.near }
        if (lead != null) worldOf(cam, lead.pose.x - frame.pos * ShelfModel.GAP, lead.pose.y, lead.pose.z, focusPoint) else stage.copyInto(focusPoint)
        placeCamera(cam, frame)
        lights.update(stage, frame.intro, frame.tiltX, frame.tiltY, frame.timeSec)
        if (frame.intro < 1f || lastBlindsIntro < 1f) {
            if (lights.blindsStrength > 0f) for (mi in blindsTargets) mi.setParameter("blindsPhase", lights.blindsPhase(frame.intro))
            lastBlindsIntro = frame.intro
        }
        decor.update(frame.pos, frame.lastIndex, frame.timeSec, frame.reduced, frame.focus)
        val keep = HashSet<Long>()
        for (b in frame.books) {
            keep += b.id
            val e = books.getOrPut(b.id) { createBook() }
            if (b.textures !== e.source && b.textures != null) applyTextures(e, b.textures)
            if (b.wear != e.wear) {
                e.wear = b.wear
                e.cover.setParameter("wear", b.wear * .6f)
                e.spine.setParameter("wear", b.wear)
            }
            if (b.ribbon != e.ribbon) setRibbon(e, b.ribbon)
            designTransform(cam, b.pose.x, b.pose.y, b.pose.z, b.pose.rotY, withTrack = true, lean = b.pose.lean)
            setTransform(e.entity)
            if (!e.inScene) {
                scene.addEntity(e.entity)
                if (e.ribbon >= 0f) {
                    scene.addEntity(e.ribbonArc)
                    scene.addEntity(e.ribbonTail)
                }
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

    /**
     * The design-space camera of [ShelfCamera], then moved like a hand-held lens: it orbits the
     * stage with the phone's tilt and a slow breath, dollies in from further back during the
     * opening, and racks focus to the lead book.
     */
    private fun placeCamera(
        cam: ShelfCamera,
        frame: FilamentShelfFrame,
    ) {
        val p = ShelfModel.PERSPECTIVE.toDouble()
        val n = 40.0
        val far = 6000.0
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
        val breathe = if (frame.reduced) 0f else 1f
        val yaw = Math.toRadians((frame.tiltX * 3.2f + breathe * .22f * sin(frame.timeSec * .37f)).toDouble())
        val pitch = Math.toRadians((frame.tiltY * 2.2f + breathe * .16f * sin(frame.timeSec * .29f + 1f)).toDouble())
        val sx = stage[0].toDouble()
        val sy = stage[1].toDouble()
        val sz = stage[2].toDouble()
        fun orbit(
            x: Double,
            y: Double,
            z: Double,
            out: DoubleArray,
        ) {
            var dx = x - sx
            var dy = y - sy
            var dz = z - sz
            // Pitch about x, then yaw about y.
            val y1 = dy * cos(pitch) - dz * sin(pitch)
            val z1 = dy * sin(pitch) + dz * cos(pitch)
            dy = y1
            dz = z1
            val x2 = dx * cos(yaw) + dz * sin(yaw)
            val z2 = -dx * sin(yaw) + dz * cos(yaw)
            dx = x2
            dz = z2
            out[0] = sx + dx
            out[1] = sy + dy
            out[2] = sz + dz
        }
        val eye = DoubleArray(3)
        val target = DoubleArray(3)
        orbit(ox, -oy, p, eye)
        orbit(ox, -oy, 0.0, target)
        // Opening: start further back and a little higher, and glide in.
        val d = (1.0 - ShelfMotion.smoother(frame.intro).toDouble())
        if (d > 0.0) {
            val vx = eye[0] - target[0]
            val vy = eye[1] - target[1]
            val vz = eye[2] - target[2]
            val l = sqrt(vx * vx + vy * vy + vz * vz)
            val push = d * 520.0
            eye[0] += vx / l * push
            eye[1] += vy / l * push + d * 140.0
            eye[2] += vz / l * push
            target[1] += d * 140.0
        }
        camera.lookAt(eye[0], eye[1], eye[2], target[0], target[1], target[2], 0.0, 1.0, 0.0)
        val fx = focusPoint[0] - eye[0]
        val fy = focusPoint[1] - eye[1]
        val fz = focusPoint[2] - eye[2]
        camera.setFocusDistance(sqrt(fx * fx + fy * fy + fz * fz).toFloat())
    }

    /** Builds rig · track · pose (· lean · scale) in design space (y down), then conjugates it to Filament's y-up space. */
    private fun designTransform(
        cam: ShelfCamera,
        x: Float,
        y: Float,
        z: Float,
        rotY: Float,
        withTrack: Boolean,
        lean: Float = 0f,
        sx: Float = 1f,
        sy: Float = 1f,
        sz: Float = 1f,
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
            val px = (if (lean > 0f) ShelfModel.BOOK_W / 2f else -ShelfModel.BOOK_W / 2f) * sx
            val py = ShelfModel.BOOK_H / 2f * sy
            android.opengl.Matrix.translateM(m, 0, px, py, 0f)
            android.opengl.Matrix.rotateM(m, 0, lean, 0f, 0f, 1f)
            android.opengl.Matrix.translateM(m, 0, -px, -py, 0f)
        }
        if (sx != 1f || sy != 1f || sz != 1f) android.opengl.Matrix.scaleM(m, 0, sx, sy, sz)
        // F · M · F with F = diag(1, -1, 1, 1).
        for (col in 0 until 4) {
            for (row in 0 until 4) {
                val s = (if (row == 1) -1f else 1f) * (if (col == 1) -1f else 1f)
                f[col * 4 + row] = m[col * 4 + row] * s
            }
        }
    }

    /** World (Filament, y-up) position of a design-space point given in track space already offset by the scroll. */
    private fun worldOf(
        cam: ShelfCamera,
        x: Float,
        y: Float,
        z: Float,
        out: FloatArray,
    ) {
        designTransform(cam, x, y, z, 0f, withTrack = false)
        out[0] = f[12]
        out[1] = f[13]
        out[2] = f[14]
    }

    private var lastPos = 0f

    private fun setTransform(entity: Int) {
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(entity), f)
    }

    // ---------------------------------------------------------------- books

    private fun createBook(): BookEntity {
        val entity = EntityManager.get().create()
        val cover = bookMat.createInstance().apply { jacket(this, ShelfModel.BOOK_D, NO_LABEL, fade = 0f) }
        val spine = bookMat.createInstance().apply { jacket(this, ShelfModel.BOOK_W, NO_LABEL, fade = 1f) }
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
        val tm = engine.transformManager
        if (!tm.hasComponent(entity)) tm.create(entity)
        val parent = tm.getInstance(entity)
        // Bookmark ribbon (スピン): out of the head of the page block, over the spine edge, hanging down.
        val ribbonMi = plain.createInstance().apply { color(this, 0xFF8E2A2A.toInt(), .42f) }
        fun ribbonPart(
            group: Int,
            local: FloatArray,
        ): Int {
            val e = EntityManager.get().create()
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 4f, 30f, 20f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, ribbonMesh.vb, ribbonMesh.ib, ribbonMesh.ranges[group * 2], ribbonMesh.ranges[group * 2 + 1])
                .material(0, ribbonMi)
                .castShadows(true)
                .receiveShadows(true)
                .culling(false)
                .build(engine, e)
            tm.create(e, parent, local)
            return e
        }
        val rx = hw * .52f
        val arc = ribbonPart(0, translation(rx, 0f, 0f))
        val tail = ribbonPart(1, translation(rx, hh + .35f, hd + .45f))
        blindsTargets += listOf(cover, spine, ribbonMi)
        for (mi in listOf(cover, spine, ribbonMi)) lights.applyBlinds(mi, lastBlindsIntro.coerceAtLeast(0f))
        return BookEntity(entity, cover, spine, ribbonMi, arc, tail)
    }

    private fun setRibbon(
        e: BookEntity,
        length: Float,
    ) {
        val had = e.ribbon >= 0f
        e.ribbon = length
        if (length < 0f) {
            if (had && e.inScene) {
                scene.removeEntity(e.ribbonArc)
                scene.removeEntity(e.ribbonTail)
            }
            return
        }
        if (!had && e.inScene) {
            scene.addEntity(e.ribbonArc)
            scene.addEntity(e.ribbonTail)
        }
        val l = 18f + 74f * length.coerceIn(0f, 1f)
        val local = translation(ShelfModel.BOOK_W / 2f * .52f, ShelfModel.BOOK_H / 2f + .35f, ShelfModel.BOOK_D / 2f + .45f)
        local[5] = l
        val tm = engine.transformManager
        tm.setTransform(tm.getInstance(e.ribbonTail), local)
    }

    private fun applyTextures(
        e: BookEntity,
        t: ShelfTextures,
    ) {
        val oldCover = e.coverTex
        val oldSpine = e.spineTex
        val oldFoil = e.foilTex
        e.coverTex = upload(t.cover)
        e.spineTex = upload(t.spine)
        e.foilTex = t.spineFoil?.let { uploadMask(it) }
        e.cover.setParameter("baseColorMap", e.coverTex!!, sampler)
        e.spine.setParameter("baseColorMap", e.spineTex!!, sampler)
        e.spine.setParameter("foilMap", e.foilTex ?: noFoil, sampler)
        e.spine.setParameter("foilStrength", if (e.foilTex != null) 1f else 0f)
        val r = t.spineLabel
        e.spine.setParameter("labelRect", r[0], r[1], r[2], r[3])
        val v = t.swatches.vibrant
        color(e.ribbonMi, v, .42f)
        e.source = t
        oldCover?.let { engine.destroyTexture(it) }
        oldSpine?.let { engine.destroyTexture(it) }
        oldFoil?.let { engine.destroyTexture(it) }
    }

    private fun destroyBook(e: BookEntity) {
        for (x in listOf(e.ribbonArc, e.ribbonTail, e.entity)) {
            scene.removeEntity(x)
            engine.destroyEntity(x)
            EntityManager.get().destroy(x)
        }
        blindsTargets.remove(e.cover)
        blindsTargets.remove(e.spine)
        blindsTargets.remove(e.ribbonMi)
        engine.destroyMaterialInstance(e.cover)
        engine.destroyMaterialInstance(e.spine)
        engine.destroyMaterialInstance(e.ribbonMi)
        e.coverTex?.let { engine.destroyTexture(it) }
        e.spineTex?.let { engine.destroyTexture(it) }
        e.foilTex?.let { engine.destroyTexture(it) }
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        Choreographer.getInstance().removeFrameCallback(this)
        uiHelper.detach()
        for (e in books.values) destroyBook(e)
        books.clear()
        decor.destroy()
        lights.destroy()
        engine.destroyTexture(jacketMap)
        engine.destroyTexture(paperMap)
        engine.destroyTexture(noFoil)
        for (mi in listOf(pagesMi, edgeMi, backMi)) engine.destroyMaterialInstance(mi)
        engine.destroyTexture(pagesTexture)
        for (mesh in listOf(ribbonMesh)) {
            engine.destroyVertexBuffer(mesh.vb)
            engine.destroyIndexBuffer(mesh.ib)
        }
        engine.destroyVertexBuffer(bookVb)
        engine.destroyIndexBuffer(bookIb)
        engine.destroyMaterial(textured)
        engine.destroyMaterial(bookMat)
        engine.destroyMaterial(plain)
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
     * paper: dull, fibrous, slightly mottled. Spine titles are gold foil.
     */
    private fun jacket(
        mi: MaterialInstance,
        faceWidth: Float,
        label: FloatArray,
        fade: Float,
    ) {
        mi.setParameter("faceSize", faceWidth, ShelfModel.BOOK_H)
        mi.setParameter("labelRect", label[0], label[1], label[2], label[3])
        mi.setParameter("obiTop", 1f - ShelfModel.obiHeight / ShelfModel.BOOK_H)
        mi.setParameter("jacketMap", jacketMap, repeatSampler)
        mi.setParameter("paperMap", paperMap, repeatSampler)
        mi.setParameter("foilMap", noFoil, sampler)
        // Texture tile sizes in design units: a thread every ~1.3 units, paper fibres a bit larger.
        mi.setParameter("jacketScale", 120f)
        mi.setParameter("paperScale", 64f)
        mi.setParameter("jacketBump", .13f)
        mi.setParameter("paperBump", if (dark) .8f else .7f)
        mi.setParameter("jacketRoughness", .5f)
        mi.setParameter("clearCoat", .3f)
        mi.setParameter("clearCoatRoughness", .42f)
        mi.setParameter("foilColor", lin(FOIL shr 16), lin(FOIL shr 8), lin(FOIL))
        mi.setParameter("foilStrength", 0f)
        mi.setParameter("wear", 0f)
        mi.setParameter("fade", fade)
    }

    private fun color(
        mi: MaterialInstance,
        argb: Int,
        roughness: Float,
    ) {
        mi.setParameter("baseColor", lin(argb shr 16), lin(argb shr 8), lin(argb))
        mi.setParameter("roughness", roughness)
    }

    private fun upload(bmp: Bitmap): Texture = FilamentShelfAssets.upload(engine, bmp)

    private fun uploadMask(bmp: Bitmap): Texture = FilamentShelfAssets.uploadMask(engine, bmp)

    private fun uploadData(
        px: IntArray,
        w: Int,
        h: Int = w,
    ): Texture = FilamentShelfAssets.uploadData(engine, px, w, h)

    companion object {
        private const val COVER = 0
        private const val SPINE = 1
        private const val PAGES = 2
        private const val EDGE = 3
        private const val BACK = 4
        private const val GROUPS = 5
        private const val MATERIAL_VERSION = 6
        private val NO_LABEL = floatArrayOf(-1f, -1f, -1f, -1f)

        /** Champagne gold foil. */
        private const val FOIL = 0xFFD9B36A.toInt()

        /** Depth-of-field strength: the design-space scene is ~1000 units deep, far beyond a real lens. */
        private const val DOF_SCALE = 2600f

        private fun lin(c: Int): Float {
            val v = (c and 0xFF) / 255f
            return if (v <= .04045f) v / 12.92f else Math.pow(((v + .055f) / 1.055f).toDouble(), 2.4).toFloat()
        }

        private fun translation(
            x: Float,
            y: Float,
            z: Float,
        ) = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, x, y, z, 1f)

        /** Creates the renderer, or null when this device cannot run Filament (no GLES 3, missing native code…). */
        fun createOrNull(
            context: Context,
            dark: Boolean,
            mood: ShelfMood,
            frameSource: () -> FilamentShelfFrame,
        ): FilamentShelfRenderer? =
            runCatching {
                // Load the native library before any field (e.g. TextureSampler) touches JNI.
                Filament.init()
                FilamentShelfRenderer(context, dark, mood, frameSource)
            }.onFailure { android.util.Log.w("KireiShelf", "Filament shelf unavailable, using the Canvas shelf", it) }.getOrNull()
    }
}
