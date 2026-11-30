package com.kireibox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kireibox.data.YukiCoreFacade
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class ScanCoverImportTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun directoryScanFillsMissingCoverAndRescanPreservesUserChoice() {
        val root = File(context.cacheDir, "scan-cover-${System.nanoTime()}").apply { mkdirs() }
        val rootUri = Uri.fromFile(root)
        val core = YukiCoreFacade(context)
        try {
            root.resolve("index.html").writeText("<title>Fixture</title>")
            writePng(root.resolve("screenshot.png"))
            root.resolve("cover.png").writeText("not an image")
            val first = core.scanUntilMatch(rootUri)
            assertEquals("", first.results.single().coverUri)
            val added = core.importScan(first).addedGames.single()
            assertNull(core.games.findById(added.id)?.coverUri)

            val cover = root.resolve("folder.png")
            writePng(cover)
            val scan = core.scanUntilMatch(rootUri)
            val detectedCover = Uri.fromFile(cover).toString()
            assertEquals(detectedCover, scan.results.single().coverUri)
            assertEquals(1, core.importScan(scan).updatedCount)
            val saved = requireNotNull(core.games.findById(added.id))
            assertEquals(detectedCover, saved.coverUri)
            assertEquals(detectedCover, saved.coverPersistUri)
            context.contentResolver.openInputStream(Uri.parse(saved.coverUri)).use {
                val bitmap = BitmapFactory.decodeStream(it)
                assertNotNull(bitmap)
                bitmap?.recycle()
            }

            saved.coverUri = Uri.fromFile(root.resolve("screenshot.png")).toString()
            saved.coverPersistUri = saved.coverUri
            saved.vndbBindingMode = "MANUAL"
            core.games.update(saved)
            core.importScan(scan)
            assertEquals(saved.coverUri, core.games.findById(added.id)?.coverUri)

            saved.coverUri = null
            saved.coverPersistUri = null
            saved.vndbBindingMode = "DISABLED"
            core.games.update(saved)
            core.importScan(scan)
            assertNull(core.games.findById(added.id)?.coverUri)

            core.games.delete(added.id)
            assertEquals(detectedCover, core.importScan(scan).addedGames.single().coverUri)
            assertEquals(detectedCover, core.games.findByIdentity(rootUri.toString(), "")?.coverUri)
        } finally {
            core.games.findByIdentity(rootUri.toString(), "")?.let { core.games.delete(it.id) }
            root.deleteRecursively()
        }
    }

    @Test
    fun prefersTheNamedEpisodeCoverAndSkipsTheOtherEpisode() {
        val parent = File(context.cacheDir, "episode-cover-${System.nanoTime()}").apply { mkdirs() }
        val root = parent.resolve("9nine-3-春色春恋春熙风").apply { mkdirs() }
        val rootUri = Uri.fromFile(root)
        val core = YukiCoreFacade(context)
        try {
            root.resolve("index.html").writeText("<title>Fixture</title>")
            writePng(root.resolve("9-nine-4-雪色雪花雪之痕-cover.png"))
            writePng(root.resolve("9-nine-3-春色春恋春熙风-screenshot.png"))
            assertEquals("", core.detectDirectory(rootUri)?.coverUri)
            val generic = root.resolve("cover.png")
            writePng(generic)
            val named = root.resolve("【KR】９－ｎｉｎｅ－３ 春色春恋春熙风（封面）.PNG")
            writePng(named)
            val expected = Uri.fromFile(named).toString()
            assertEquals(expected, core.detectDirectory(rootUri)?.coverUri)
            val scan = core.scanUntilMatch(rootUri)
            assertEquals(expected, scan.results.single().coverUri)
            assertEquals(expected, core.importScan(scan).addedGames.single().coverUri)
        } finally {
            core.games.findByIdentity(rootUri.toString(), "")?.let { core.games.delete(it.id) }
            parent.deleteRecursively()
        }
    }

    @Test
    fun portraitCoverWinsAndLandscapeRemainsAFallback() {
        val root = File(context.cacheDir, "portrait-cover-${System.nanoTime()}").apply { mkdirs() }
        val rootUri = Uri.fromFile(root)
        val core = YukiCoreFacade(context)
        try {
            root.resolve("index.html").writeText("<title>Fixture</title>")
            val landscape = root.resolve("cover.png")
            val portrait = root.resolve("folder.png")
            writePng(landscape, width = 20, height = 10)
            assertEquals(Uri.fromFile(landscape).toString(), core.detectDirectory(rootUri)?.coverUri)
            writePng(portrait)
            assertEquals(Uri.fromFile(portrait).toString(), core.detectDirectory(rootUri)?.coverUri)
        } finally {
            root.deleteRecursively()
        }
    }

    private fun writePng(file: File, width: Int = 10, height: Int = 15) {
        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).let { bitmap ->
            try {
                file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
            } finally {
                bitmap.recycle()
            }
        }
    }
}
