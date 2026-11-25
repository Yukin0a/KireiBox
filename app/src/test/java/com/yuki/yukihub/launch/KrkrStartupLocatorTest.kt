package com.yuki.yukihub.launch

import com.kireibox.data.EngineDetector
import com.kireibox.data.KrkrBoundExe
import com.kireibox.data.KrkrStartupLocator
import com.kireibox.data.StorageNodes
import com.kireibox.data.Xp3StartupProbe
import com.kireibox.data.Xp3StartupProbe.Status
import com.kireibox.launch.KrkrLauncher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater

class KrkrStartupLocatorTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun rawZlibAndCushionIndexesAreRead() {
        val dir = temporaryFolder.newFolder("probe")
        assertEquals(Status.STARTUP, probe(dir, "raw.xp3", xp3(listOf("startup.tjs", "system/Initialize.tjs"), zlib = false)))
        assertEquals(Status.STARTUP, probe(dir, "zlib.xp3", xp3(listOf("system/Config.tjs", "startup.tjs"))))
        assertEquals(Status.STARTUP, probe(dir, "cushion.xp3", xp3(listOf("startup.tjs"), cushion = true)))
        assertEquals(Status.NO_STARTUP, probe(dir, "voice.xp3", xp3(listOf("voice/a001.ogg", "scenario/startup.tjs"))))
        assertEquals(Status.UNKNOWN, probe(dir, "junk.xp3", byteArrayOf(1, 2, 3)))
        assertEquals(Status.UNKNOWN, probe(dir, "hashed.xp3", xp3(emptyList(), extraChunk = "hnfn")))
    }

    @Test fun anExeArchiveIsReadAtItsBoundOffset() {
        val dir = temporaryFolder.newFolder("exe")
        assertEquals(Status.STARTUP, probe(dir, "game_chs.exe", exe(xp3(listOf("startup.tjs")))))
        assertEquals(Status.NO_STARTUP, probe(dir, "game.exe", exe(xp3(listOf("plugin/krkrsteam.dll")))))
    }

    @Test fun theArchiveHoldingStartupWinsOverNames() {
        val root = temporaryFolder.newFolder("9-nine-1")
        root.resolve("data.xp3").writeBytes(xp3(listOf("bgimage/a.png")))
        root.resolve("game.xp3").writeBytes(xp3(listOf("startup.tjs", "system/Initialize.tjs")))
        root.resolve("patch.xp3").writeBytes(xp3(listOf("startup.tjs")))
        assertEquals(KrkrStartupLocator.Pick("game.xp3", Status.STARTUP), KrkrStartupLocator.locate(root))
    }

    @Test fun anExeWithoutStartupFallsBehindDataXp3() {
        val root = temporaryFolder.newFolder("Game")
        root.resolve("data.xp3").writeBytes(xp3(listOf("startup.tjs")))
        root.resolve("game.exe").writeBytes(exe(xp3(listOf("plugin/x.dll"))))
        assertEquals("data.xp3", KrkrStartupLocator.locate(root)?.target)
        root.resolve("game_chs.exe").writeBytes(exe(xp3(listOf("startup.tjs"))))
        assertEquals("game_chs.exe", KrkrStartupLocator.locate(root)?.target)
    }

    @Test fun unreadableIndexesFallBackToTheNameOrder() {
        val root = temporaryFolder.newFolder("Enc")
        root.resolve("bgimage.xp3").writeBytes(byteArrayOf(1))
        root.resolve("data.xp3").writeBytes(byteArrayOf(1))
        root.resolve("game.exe").writeBytes(exe(byteArrayOf(9)))
        assertEquals(KrkrStartupLocator.Pick("data.xp3", Status.UNKNOWN), KrkrStartupLocator.locate(root))
    }

    @Test fun looseStartupMeansTheFolder() {
        val root = temporaryFolder.newFolder("Loose")
        root.resolve("startup.tjs").writeText("Scripts.execStorage(\"system/Initialize.tjs\");")
        root.resolve("bgm.xp3").writeBytes(xp3(listOf("bgm/a.ogg")))
        assertEquals(KrkrStartupLocator.DIRECTORY_TARGET, KrkrStartupLocator.locate(root)?.target)
    }

    @Test fun theScannerStoresTheVerifiedArchive() {
        val root = temporaryFolder.newFolder("Scan")
        root.resolve("data.xp3").writeBytes(xp3(listOf("startup.tjs")))
        root.resolve("game.exe").writeBytes(exe(xp3(listOf("plugin/x.dll"))))
        val node = StorageNodes.fromFile(root)
        val bound = { n: com.kireibox.data.StorageNode -> root.resolve(n.name).inputStream().use(KrkrBoundExe::isBound) }
        val probe = { n: com.kireibox.data.StorageNode -> Xp3StartupProbe.probe(root.resolve(n.name)) }
        assertEquals("data.xp3", EngineDetector.detect(node, 2, null, probe, bound).launchTarget)
        assertEquals("game.exe", EngineDetector.detect(node, 2, null, null, bound).launchTarget)
    }

    @Test fun launchReplacesAStoredTargetWithoutStartup() {
        val root = temporaryFolder.newFolder("Launch")
        root.resolve("data.xp3").writeBytes(xp3(listOf("startup.tjs")))
        root.resolve("game.exe").writeBytes(exe(xp3(listOf("plugin/x.dll"))))
        root.resolve("voice.xp3").writeBytes(xp3(listOf("voice/a.ogg")))
        val data = root.resolve("data.xp3").absolutePath
        assertEquals(data, KrkrLauncher.resolvePath(null, root.absolutePath, "game.exe"))
        assertEquals(data, KrkrLauncher.resolvePath(null, root.absolutePath, "voice.xp3"))
        assertEquals(data, KrkrLauncher.resolvePath(null, root.absolutePath, "[游戏目录]"))
        assertEquals(data, KrkrLauncher.resolvePath(null, root.absolutePath, "XP3_FIRST"))
        root.resolve("startup.tjs").writeText("")
        assertEquals(root.absolutePath, KrkrLauncher.resolvePath(null, root.absolutePath, "startup.tjs"))
    }

    @Test fun aFolderWhoseArchivesAllLackStartupIsReportedBeforeLaunch() {
        val root = temporaryFolder.newFolder("Broken")
        root.resolve("data.xp3").writeBytes(xp3(listOf("steam.tjs", "steam_r18hack.tjs")))
        assertEquals(true, KrkrLauncher.missingStartupMessage(root.absolutePath)?.contains("startup.tjs"))
        root.resolve("patch2.xp3").writeBytes(xp3(listOf("startup.tjs")))
        assertEquals(null, KrkrLauncher.missingStartupMessage(root.absolutePath))
        assertEquals(root.resolve("patch2.xp3").absolutePath, KrkrLauncher.resolvePath(null, root.absolutePath, "data.xp3"))
        val hashed = temporaryFolder.newFolder("Hashed")
        hashed.resolve("data.xp3").writeBytes(xp3(listOf("3f2a9c0d1e", "77ab01cd99", "a.tjs")))
        assertEquals(null, KrkrLauncher.missingStartupMessage(hashed.absolutePath))
    }

    private fun probe(
        dir: File,
        name: String,
        bytes: ByteArray,
    ): Status = Xp3StartupProbe.probe(dir.resolve(name).apply { writeBytes(bytes) })

    companion object {
        private val MARK = byteArrayOf(0x58, 0x50, 0x33, 0x0d, 0x0a, 0x20, 0x0a, 0x1a, 0x8b.toByte(), 0x67, 0x01)

        fun xp3(
            names: List<String>,
            zlib: Boolean = true,
            cushion: Boolean = false,
            extraChunk: String? = null,
        ): ByteArray {
            val index = ByteArrayOutputStream()
            extraChunk?.let { index.write(chunk(it, ByteArray(8))) }
            names.forEach { name ->
                val encoded = name.toByteArray(Charsets.UTF_16LE)
                val info = le(4 + 8 + 8 + 2) { putInt(0); putLong(1); putLong(1); putShort(name.length.toShort()) } + encoded
                index.write(chunk("File", chunk("info", info)))
            }
            val indexBytes = index.toByteArray()
            val out = ByteArrayOutputStream()
            out.write(MARK)
            val headerEnd = MARK.size + 8L
            val cushionSize = if (cushion) 1 + 8 + 8 else 0
            val body = byteArrayOf(0x41, 0x42, 0x43, 0x44)
            val indexOffset = headerEnd + cushionSize + body.size
            out.write(le(8) { putLong(if (cushion) headerEnd else indexOffset) })
            if (cushion) {
                out.write(0x80)
                out.write(le(8) { putLong(0) })
                out.write(le(8) { putLong(indexOffset) })
            }
            out.write(body)
            if (zlib) {
                val deflater = Deflater().apply { setInput(indexBytes); finish() }
                val buffer = ByteArray(indexBytes.size + 64)
                val packed = buffer.copyOf(deflater.deflate(buffer))
                deflater.end()
                out.write(1)
                out.write(le(16) { putLong(packed.size.toLong()); putLong(indexBytes.size.toLong()) })
                out.write(packed)
            } else {
                out.write(0)
                out.write(le(8) { putLong(indexBytes.size.toLong()) })
                out.write(indexBytes)
            }
            return out.toByteArray()
        }

        /** A stub exe (unreadable PE headers, searched like krkr) with [archive] on a 16-byte boundary. */
        fun exe(archive: ByteArray): ByteArray {
            val stub = ByteArray(0x200)
            stub[0] = 'M'.code.toByte()
            stub[1] = 'Z'.code.toByte()
            return stub + archive
        }

        private fun chunk(
            tag: String,
            body: ByteArray,
        ): ByteArray = tag.toByteArray(Charsets.ISO_8859_1) + le(8) { putLong(body.size.toLong()) } + body

        private fun le(
            size: Int,
            fill: ByteBuffer.() -> Unit,
        ): ByteArray = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).apply(fill).array()
    }
}
