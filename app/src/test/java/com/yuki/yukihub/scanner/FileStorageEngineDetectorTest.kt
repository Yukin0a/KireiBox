package com.yuki.yukihub.scanner

import com.kireibox.data.EngineDetector
import com.kireibox.data.EngineType
import com.kireibox.data.StorageNodes
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class FileStorageEngineDetectorTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    @Test fun physicalFolderUsesTheSharedKrkrDetector() {
        val root = temporaryFolder.newFolder("ATRI")
        root.resolve("data.xp3").writeBytes(byteArrayOf(0))
        root.resolve("startup.tjs").writeText("/* test */")
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.KIRIKIRI, result.engine)
        assertEquals("data.xp3", result.launchTarget)
    }

    @Test fun physicalFolderUsesTheSharedTyranoDetector() {
        val root = temporaryFolder.newFolder("Tyrano")
        root.resolve("index.html").writeText("<html></html>")
        root.resolve("tyrano").mkdirs()
        root.resolve("tyrano/tyrano.css").writeText("")
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.TYRANO, result.engine)
    }

    @Test fun appAsarWithoutResourcesIsDetectedAsTyrano() {
        val root = temporaryFolder.newFolder("AsarGame")
        root.resolve("app.asar").writeBytes(byteArrayOf(0x01, 0x02, 0x03))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.TYRANO, result.engine)
        assertEquals("[游戏目录]", result.launchTarget)
    }

    @Test fun resourcesAppAsarIsDetectedAsTyrano() {
        val root = temporaryFolder.newFolder("AsarWrapped")
        root.resolve("resources").mkdirs()
        root.resolve("resources/app.asar").writeBytes(byteArrayOf(0x01, 0x02, 0x03))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.TYRANO, result.engine)
        assertEquals("[游戏目录]", result.launchTarget)
    }

    @Test fun scenePckWithGameexeIsSiglus() {
        val root = temporaryFolder.newFolder("SummerPockets")
        root.resolve("Scene.pck").writeBytes(byteArrayOf(0))
        root.resolve("Gameexe.dat").writeBytes(byteArrayOf(0))
        root.resolve("SiglusEngine.exe").writeBytes(byteArrayOf(0))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.SIGLUS, result.engine)
        assertEquals("[游戏目录]", result.launchTarget)
    }

    @Test fun translatedSceneChsIsSiglus() {
        val root = temporaryFolder.newFolder("anemoi")
        root.resolve("scene.chs").writeBytes(byteArrayOf(0))
        root.resolve("Gameexe.chs").writeBytes(byteArrayOf(0))
        root.resolve("SiglusEngine_chs.exe").writeBytes(byteArrayOf(0))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.SIGLUS, result.engine)
    }

    @Test fun hcbWithArchivesIsFvp() {
        val root = temporaryFolder.newFolder("World")
        root.resolve("World.hcb").writeBytes(byteArrayOf(0))
        root.resolve("graph.bin").writeBytes(byteArrayOf(0))
        root.resolve("voice.bin").writeBytes(byteArrayOf(0))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.FVP, result.engine)
        assertEquals(96, result.confidence)
    }
}
