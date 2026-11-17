package com.kireibox.ui.home

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import com.kireibox.data.Game
import com.kireibox.ui.common.CoverDecodeSemaphore
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.CoverLoads
import com.kireibox.ui.common.decodeSampledCover
import com.kireibox.ui.common.deviceCoverRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

// 书架的成品贴图缓存：内存 LRU + 磁盘，封面只需解码、绘制、烘焙一次。

/**
 * Finished shelf textures (painted jacket and spine, with the baked material) keyed by everything
 * that goes into them. Building one costs a cover decode, a paint and a bake (~0.3 s); reading it
 * back costs two small JPEG decodes (~10 ms), and a memory hit costs nothing. So a book is built
 * once ever, and fast scrolling or coming back to the home shows finished books instead of blanks.
 */
internal object ShelfTextureCache {
    /** Bump when the painter or the bake changes what a texture looks like. */
    private const val VERSION = 10
    private const val DISK_BUDGET_BYTES = 96L * 1024 * 1024

    private val memory =
        object : LruCache<String, ShelfTextures>(memoryBudgetKib()) {
            override fun sizeOf(
                key: String,
                value: ShelfTextures,
            ) = (value.cover.byteCount + value.spine.byteCount) / 1024
        }

    /** About 1/8 of the heap, at most 64 MiB: ~40 books at the usual texture size. */
    private fun memoryBudgetKib(): Int = (Runtime.getRuntime().maxMemory() / 1024 / 8).coerceAtMost(64L * 1024).toInt()

    @Volatile private var trimmed = false

    fun key(
        game: Game,
        info: ShelfBookInfo,
        variant: ShelfVariant,
        dark: Boolean,
        bake: Boolean,
        pxPerUnit: Float,
        blurred: Boolean,
    ): String = "v$VERSION|${game.coverUri}|$blurred|$info|$variant|$dark|$bake|${(pxPerUnit.coerceIn(1f, 3.5f) * 100).roundToInt()}"

    /** The finished textures if they are in memory; never blocks. */
    fun peek(key: String?): ShelfTextures? = key?.let { memory.get(it) }

    /**
     * Memory, then disk, then build. [remember] = false keeps a background warm-up from pushing the
     * books on screen out of the memory cache: it only fills the disk.
     */
    suspend fun obtain(
        context: Context,
        key: String,
        game: Game,
        info: ShelfBookInfo,
        variant: ShelfVariant,
        dark: Boolean,
        bake: Boolean,
        pxPerUnit: Float,
        blurred: Boolean,
        remember: Boolean = true,
    ): ShelfTextures? {
        memory.get(key)?.let { return it }
        val files = files(context, key)
        val fromDisk = withContext(Dispatchers.IO) { read(files) }
        if (fromDisk != null) {
            if (remember) memory.put(key, fromDisk)
            return fromDisk
        }
        val cover = loadCover(context, game, pxPerUnit, blurred)
        // A cover that exists but failed to load this time is not cached as a coverless book.
        if (cover == null && !game.coverUri.isNullOrBlank()) return null
        val built =
            withContext(Dispatchers.Default) {
                val soft = cover?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                val swatches =
                    soft?.let {
                        val small = Bitmap.createScaledBitmap(it, 48, 68, true)
                        val px = IntArray(small.width * small.height)
                        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
                        if (small !== it) small.recycle()
                        ShelfPalette.extract(px)
                    } ?: ShelfPalette.DEFAULT
                ShelfTexturePainter.paint(info, soft, swatches, variant, dark, pxPerUnit, bake)
            }
        if (remember) memory.put(key, built)
        withContext(Dispatchers.IO) { write(context, files, built) }
        return built
    }

    fun onDisk(
        context: Context,
        key: String,
    ): Boolean = files(context, key).meta.exists()

    fun evictMemory() = memory.evictAll()

    private suspend fun loadCover(
        context: Context,
        game: Game,
        pxPerUnit: Float,
        blurred: Boolean,
    ): Bitmap? {
        val uri = game.coverUri?.takeIf { it.isNotBlank() } ?: return null
        return withContext(Dispatchers.IO) {
            val request =
                deviceCoverRequest(
                    context = context,
                    uri = uri,
                    role = CoverImageRole.HERO,
                    widthPx = (ShelfModel.BOOK_D * pxPerUnit).roundToInt(),
                    heightPx = (ShelfModel.BOOK_H * pxPerUnit).roundToInt(),
                    blurred = blurred,
                )
            runCatching { CoverLoads.load(request) { CoverDecodeSemaphore.withPermit { decodeSampledCover(context, request) } } }.getOrNull()
        }
    }

    private class Files(val cover: File, val spine: File, val meta: File)

    private fun files(
        context: Context,
        key: String,
    ): Files {
        val dir = File(context.cacheDir, "shelf-textures")
        val name = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }
        return Files(File(dir, "$name.c.jpg"), File(dir, "$name.s.jpg"), File(dir, "$name.m"))
    }

    private fun read(f: Files): ShelfTextures? {
        if (!f.meta.exists()) return null
        return runCatching {
            val parts = f.meta.readText().split('|')
            val sw = parts[0].split(',').map { it.toInt() }
            val label = parts[1].split(',').map { it.toFloat() }.toFloatArray()
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val cover = BitmapFactory.decodeFile(f.cover.path, opts) ?: return null
            val spine = BitmapFactory.decodeFile(f.spine.path, opts) ?: return null
            f.meta.setLastModified(System.currentTimeMillis())
            ShelfTextures(cover, spine, ShelfSwatches(sw[0], sw[1], sw[2], sw[3], sw[4], sw[5]), label)
        }.getOrNull()
    }

    private fun write(
        context: Context,
        f: Files,
        t: ShelfTextures,
    ) {
        runCatching {
            f.meta.parentFile?.mkdirs()
            f.cover.outputStream().use { t.cover.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            f.spine.outputStream().use { t.spine.compress(Bitmap.CompressFormat.JPEG, 92, it) }
            val s = t.swatches
            // Meta last: its presence marks a complete entry.
            f.meta.writeText("${s.vibrant},${s.darkVibrant},${s.lightVibrant},${s.muted},${s.darkMuted},${s.lightMuted}|${t.spineLabel.joinToString(",")}")
            if (!trimmed) {
                trimmed = true
                trim(File(context.cacheDir, "shelf-textures"))
            }
        }
    }

    /** Oldest entries out first once the folder passes its budget. */
    private fun trim(dir: File) {
        val all = dir.listFiles()?.toList() ?: return
        var total = all.sumOf { it.length() }
        if (total <= DISK_BUDGET_BYTES) return
        val groups = all.groupBy { it.name.substringBefore('.') }.values.sortedBy { g -> g.maxOf { it.lastModified() } }
        for (g in groups) {
            if (total <= DISK_BUDGET_BYTES * 3 / 4) break
            for (file in g) {
                total -= file.length()
                file.delete()
            }
        }
    }
}
