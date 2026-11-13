package com.kireibox.ui.home

import android.graphics.Bitmap
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.Material
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.TextureSampler
import com.google.android.filament.VertexBuffer
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Places an entity in design space (y down); see [FilamentShelfRenderer.designTransform]. */
internal fun interface StudyPlacer {
    fun place(
        entity: Int,
        x: Float,
        y: Float,
        z: Float,
        rotY: Float,
        withTrack: Boolean,
        lean: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    )
}

/** What the bookcase borrows from the renderer. */
internal class StudyKit(
    val engine: Engine,
    val scene: Scene,
    val textured: Material,
    val plain: Material,
    val bookMat: Material,
    val bookVb: VertexBuffer,
    val bookIb: IndexBuffer,
    val bookRanges: IntArray,
    val pagesMi: MaterialInstance,
    val edgeMi: MaterialInstance,
    val jacketMap: Texture,
    val paperMap: Texture,
    val clampSampler: TextureSampler,
    val repeatSampler: TextureSampler,
    val upload: (Bitmap) -> Texture,
    val uploadMask: (Bitmap) -> Texture,
    val color: (MaterialInstance, Int, Float) -> Unit,
    val placer: StudyPlacer,
)

/**
 * The bookcase around the library: wooden boards and back panel, and decorative books — on the
 * main board past both ends of the library, and on the shelves above and below — so the scene
 * reads as a whole wall of books rather than one row floating in space. Decorative books come
 * from a small set of hand-painted spines ([ShelfDecorArt]) varied per slot in height, width,
 * depth and angle; a few slots stay empty.
 */
internal class FilamentStudyDecor(
    private val kit: StudyKit,
    look: ShelfMoodLook,
    dark: Boolean,
) {
    private val engine = kit.engine
    private val woodTex: Texture = kit.upload(ShelfDecorArt.wood(look.woodLight, look.woodDark))
    private val boardMesh: FilamentMesh
    private val panelMesh: FilamentMesh
    val boardMi: MaterialInstance
    private val lipMi: MaterialInstance
    private val panelMi: MaterialInstance
    private val mainBoard: Int
    private val upperBoard: Int
    private val lowerBoard: Int
    private val panel: Int

    private class Style(val spine: MaterialInstance, val board: MaterialInstance, val spineTex: Texture, val foilTex: Texture)

    private val styles: List<Style>

    private class Row(val id: Int) {
        val live = HashMap<Int, Int>()
        val free = ArrayDeque<Int>()
    }

    private val rows = Array(3) { Row(it) }
    private val allEntities = ArrayList<Int>()

    /** Every material instance that takes the blinds parameters. */
    val blindsMaterials: List<MaterialInstance>

    init {
        val mb = FilamentMeshBuilder(2)
        mb.planar = WOOD_PERIOD
        val hd = ShelfModel.SHELF_DEPTH / 2f
        val c = 1.6f
        val x0 = -2000f
        val x1 = 2000f
        mb.box(x0, -5f, -hd, x1, 5f, hd - c, px = 0, nx = 0, py = 0, ny = 0, pz = -1, nz = 0)
        mb.box(x0, -5f, hd - c, x1, 5f - c, hd, px = 0, nx = 0, py = -1, ny = 0, pz = 0, nz = -1)
        val k = 1f / sqrt(2f)
        mb.quad(1, floatArrayOf(x0, 5f, hd - c, x1, 5f, hd - c, x1, 5f - c, hd, x0, 5f - c, hd), floatArrayOf(0f, k, k), floatArrayOf(1f, 0f, 0f))
        boardMesh = mb.build(engine)
        val pb = FilamentMeshBuilder(1)
        pb.planar = WOOD_PERIOD
        pb.quad(0, floatArrayOf(x0, 1200f, 0f, x1, 1200f, 0f, x1, -1200f, 0f, x0, -1200f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f))
        panelMesh = pb.build(engine)

        fun wood(
            tint: Float,
            rough: Float,
            coat: Float,
        ) = kit.textured.createInstance().apply {
            setParameter("baseColorMap", woodTex, kit.repeatSampler)
            setParameter("uvScale", 1f, 4f)
            setParameter("tint", tint, tint, tint)
            setParameter("roughness", rough)
            setParameter("clearCoat", coat)
            setParameter("clearCoatRoughness", .35f)
        }
        boardMi = wood(1f, .55f, .25f)
        lipMi = wood(1.12f, .4f, .35f)
        panelMi = wood(if (dark) .72f else .9f, .7f, 0f)

        fun boardEntity(): Int {
            val e = EntityManager.get().create()
            RenderableManager.Builder(2)
                .boundingBox(Box(0f, 0f, 0f, 2000f, 8f, ShelfModel.SHELF_DEPTH / 2f))
                .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, boardMesh.vb, boardMesh.ib, boardMesh.ranges[0], boardMesh.ranges[1])
                .material(0, boardMi)
                .geometry(1, RenderableManager.PrimitiveType.TRIANGLES, boardMesh.vb, boardMesh.ib, boardMesh.ranges[2], boardMesh.ranges[3])
                .material(1, lipMi)
                .castShadows(false)
                .receiveShadows(true)
                .build(engine, e)
            kit.scene.addEntity(e)
            return e
        }
        mainBoard = boardEntity()
        upperBoard = boardEntity()
        lowerBoard = boardEntity()
        panel = EntityManager.get().create()
        RenderableManager.Builder(1)
            .boundingBox(Box(0f, 0f, 0f, 2000f, 1200f, 1f))
            .geometry(0, RenderableManager.PrimitiveType.TRIANGLES, panelMesh.vb, panelMesh.ib, 0, panelMesh.ranges[1])
            .material(0, panelMi)
            .castShadows(false)
            .receiveShadows(true)
            .build(engine, panel)
        kit.scene.addEntity(panel)

        styles =
            (0 until ShelfDecorArt.count).map { i ->
                val art = ShelfDecorArt.paint(i)
                val spineTex = kit.upload(art.spine)
                val foilTex = kit.uploadMask(art.foil)
                val spine =
                    kit.bookMat.createInstance().apply {
                        setParameter("baseColorMap", spineTex, kit.clampSampler)
                        setParameter("foilMap", foilTex, kit.clampSampler)
                        setParameter("jacketMap", kit.jacketMap, kit.repeatSampler)
                        setParameter("paperMap", kit.paperMap, kit.repeatSampler)
                        setParameter("faceSize", ShelfModel.BOOK_W, ShelfModel.BOOK_H)
                        setParameter("labelRect", -1f, -1f, -1f, -1f)
                        setParameter("obiTop", 2f)
                        setParameter("jacketScale", 30f)
                        setParameter("paperScale", 64f)
                        setParameter("jacketBump", .7f)
                        setParameter("paperBump", .7f)
                        setParameter("jacketRoughness", .78f)
                        setParameter("clearCoat", 0f)
                        setParameter("clearCoatRoughness", .5f)
                        val fc = art.foilColor
                        setParameter("foilColor", lin(fc shr 16), lin(fc shr 8), lin(fc))
                        setParameter("foilStrength", 1f)
                        setParameter("wear", .25f + .5f * ((i * 37) % 10) / 10f)
                        setParameter("fade", 1f)
                    }
                art.spine.recycle()
                art.foil.recycle()
                val board = kit.plain.createInstance().apply { kit.color(this, art.boardColor, .8f) }
                Style(spine, board, spineTex, foilTex)
            }
        blindsMaterials = listOf(boardMi, lipMi, panelMi) + styles.flatMap { listOf(it.spine, it.board) }
    }

    /** Positions the case and its decorative books for scroll position [pos]. */
    fun update(
        pos: Float,
        lastIndex: Int,
        timeSec: Float,
        reduced: Boolean,
        focus: Float,
    ) {
        // Boards and panel move with the books, snapping back by whole wood repeats so they never end.
        val snap = (pos * ShelfModel.GAP / WOOD_PERIOD).roundToInt() * WOOD_PERIOD
        val p = kit.placer
        p.place(mainBoard, snap, 5.5f, 0f, 0f, true, 0f, 1f, 1f, 1f)
        p.place(upperBoard, snap, UPPER_BOARD, 0f, 0f, true, 0f, 1f, 1.4f, 1f)
        // The shelf below stays out of the picture: seen from above it is only a jumble of page tops.
        p.place(lowerBoard, snap, LOWER_BOARD + 400f, 0f, 0f, true, 0f, 1f, 1.4f, 1f)
        p.place(panel, snap, 0f, -ShelfModel.SHELF_DEPTH / 2f - 1f, 0f, true, 0f, 1f, 1f, 1f)

        // Main board, past either end of the library: these behave like neighbours of the real books.
        val center = pos.roundToInt()
        val main = rows[0]
        val wantMain = HashSet<Int>()
        for (k in center - ShelfModel.DRAW_RADIUS - 2..center + ShelfModel.DRAW_RADIUS + 2) {
            if (k in 0..lastIndex) continue
            if (hash(0, k, 0) < .08f) continue
            wantMain += k
        }
        sync(main, wantMain)
        for ((k, e) in main.live) {
            val pose = ShelfMotion.pose(k, pos, timeSec, reduced, focus)
            val sy = .9f + .16f * hash(0, k, 2)
            val sx = .8f + .26f * hash(0, k, 3)
            p.place(e, pose.x, -ShelfModel.BOOK_H * sy / 2f, pose.z, pose.rotY, true, pose.lean, sx, sy, 1f)
        }
        // Shelves above and below: their own rhythm, a little denser.
        for ((ri, boardTop) in listOf(1 to UPPER_BOARD - 7f)) {
            val row = rows[ri]
            val want = HashSet<Int>()
            val c0 = ((pos * ShelfModel.GAP) / DECOR_GAP).roundToInt()
            for (k in c0 - 18..c0 + 18) if (hash(ri, k, 0) >= .07f) want += k
            sync(row, want)
            for ((k, e) in row.live) {
                val sy = if (ri == 2) .82f + .2f * hash(ri, k, 2) else .86f + .26f * hash(ri, k, 2)
                val sx = .74f + .3f * hash(ri, k, 3)
                val sz = .9f + .1f * hash(ri, k, 4)
                val depth = ShelfModel.BOOK_D * sz
                val z = ShelfModel.BOOK_D / 2f - depth / 2f - 2f * hash(ri, k, 5)
                val rot = (hash(ri, k, 6) - .5f) * 1.4f
                // Now and then a book leans on its neighbour.
                val lean = if (hash(ri, k, 7) > .94f) 4f else 0f
                val x = k * DECOR_GAP + if (ri == 1) 9f else 0f
                p.place(e, x, boardTop - ShelfModel.BOOK_H * sy / 2f, z, rot, true, lean, sx, sy, sz)
            }
        }
    }

    private fun sync(
        row: Row,
        want: Set<Int>,
    ) {
        val rm = engine.renderableManager
        val gone = row.live.keys.filter { it !in want }
        for (k in gone) {
            val e = row.live.remove(k)!!
            kit.scene.removeEntity(e)
            row.free.addLast(e)
        }
        for (k in want) {
            if (k in row.live) continue
            val e = row.free.removeFirstOrNull() ?: create()
            val st = styles[(hash(row.id, k, 1) * styles.size).toInt().coerceIn(0, styles.lastIndex)]
            val inst = rm.getInstance(e)
            rm.setMaterialInstanceAt(inst, COVER, st.board)
            rm.setMaterialInstanceAt(inst, SPINE, st.spine)
            rm.setMaterialInstanceAt(inst, BACK, st.board)
            rm.setCastShadows(inst, row.id == 0)
            kit.scene.addEntity(e)
            row.live[k] = e
        }
    }

    private fun create(): Int {
        val e = EntityManager.get().create()
        val st = styles[0]
        val mis = arrayOf(st.board, st.spine, kit.pagesMi, kit.edgeMi, st.board)
        val hw = ShelfModel.BOOK_W / 2f
        val hh = ShelfModel.BOOK_H / 2f
        val hd = ShelfModel.BOOK_D / 2f
        RenderableManager.Builder(5)
            .boundingBox(Box(0f, 0f, 0f, hw + 2f, hh + 2f, hd + 2f))
            .also { b ->
                for (g in 0 until 5) {
                    b.geometry(g, RenderableManager.PrimitiveType.TRIANGLES, kit.bookVb, kit.bookIb, kit.bookRanges[g * 2], kit.bookRanges[g * 2 + 1])
                    b.material(g, mis[g])
                }
            }.castShadows(true)
            .receiveShadows(true)
            .build(engine, e)
        allEntities += e
        return e
    }

    fun destroy() {
        for (e in allEntities + listOf(mainBoard, upperBoard, lowerBoard, panel)) {
            kit.scene.removeEntity(e)
            engine.destroyEntity(e)
            EntityManager.get().destroy(e)
        }
        for (st in styles) {
            engine.destroyMaterialInstance(st.spine)
            engine.destroyMaterialInstance(st.board)
            engine.destroyTexture(st.spineTex)
            engine.destroyTexture(st.foilTex)
        }
        for (mi in listOf(boardMi, lipMi, panelMi)) engine.destroyMaterialInstance(mi)
        engine.destroyTexture(woodTex)
        for (m in listOf(boardMesh, panelMesh)) {
            engine.destroyVertexBuffer(m.vb)
            engine.destroyIndexBuffer(m.ib)
        }
    }

    companion object {
        private const val COVER = 0
        private const val SPINE = 1
        private const val BACK = 4

        /** Design units per repeat of the wood texture along the boards. */
        const val WOOD_PERIOD = 192f
        const val DECOR_GAP = 30f

        /** Centres of the shelves above and below the library (design, y down). */
        const val UPPER_BOARD = -376f
        const val LOWER_BOARD = 338f

        /** Stable pseudo-random 0..1 for a (row, slot, channel). */
        fun hash(
            row: Int,
            k: Int,
            ch: Int,
        ): Float {
            var h = k * 0x27D4EB2D xor (row * 0x165667B1) xor (ch * 0x61C88647)
            h = (h xor (h ushr 15)) * 0x2C1B3C6D
            h = (h xor (h ushr 12)) * 0x297A2D39
            h = h xor (h ushr 15)
            return (h and 0xFFFFFF) / 16777215f
        }

        private fun lin(c: Int): Float {
            val v = (c and 0xFF) / 255f
            return if (v <= .04045f) v / 12.92f else Math.pow(((v + .055f) / 1.055f).toDouble(), 2.4).toFloat()
        }
    }
}
