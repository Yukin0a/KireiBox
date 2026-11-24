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

    @Test fun gameexeWithG00FolderIsSiglus() {
        val root = temporaryFolder.newFolder("Rewrite")
        root.resolve("Gameexe.dat").writeBytes(byteArrayOf(0))
        root.resolve("g00").mkdirs()
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.SIGLUS, result.engine)
    }

    @Test fun sceneChsOverStartDataIsSiglus() {
        val root = temporaryFolder.newFolder("anemoi_chs")
        root.resolve("scene.chs").writeBytes(byteArrayOf(0))
        root.resolve("StartData/GameData/data/g00").mkdirs()
        root.resolve("StartData/GameData/data/Gameexe.dat").writeBytes(byteArrayOf(0))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.SIGLUS, result.engine)
    }

    @Test fun siglusDataFolderAloneIsNotSiglus() {
        val root = temporaryFolder.newFolder("JustImages")
        root.resolve("g00").mkdirs()
        root.resolve("readme.txt").writeText("")
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.UNKNOWN, result.engine)
    }

    @Test fun hcbAloneIsFvp() {
        val root = temporaryFolder.newFolder("Hoshimemo")
        root.resolve("HoshiMemo_EH.hcb").writeBytes(byteArrayOf(0))
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.FVP, result.engine)
        assertEquals(88, result.confidence)
    }

    @Test fun gameexeIniWithSeenAndG00IsRealLive() {
        val root = temporaryFolder.newFolder("LittleBusters")
        root.resolve("Gameexe.ini").writeText("#CAPTION = \"test\"")
        root.resolve("Seen.txt").writeBytes(byteArrayOf(0))
        root.resolve("g00").mkdirs()
        val result = EngineDetector.detect(StorageNodes.fromFile(root), 2)
        assertEquals(EngineType.REALLIVE, result.engine)
        assertEquals("[游戏目录]", result.launchTarget)
    }

    @Test fun seenUnderDatIsStillRealLive() {
        val root = temporaryFolder.newFolder("Clannad")
        root.resolve("GAMEEXE.INI").writeText("#FOLDNAME.TXT = \"DAT\" = 0 : \"SEEN.TXT\"")
        root.resolve("dat").mkdirs()
        root.resolve("dat/SEEN.TXT").writeBytes(byteArrayOf(0))
        assertEquals(EngineType.REALLIVE, EngineDetector.detect(StorageNodes.fromFile(root), 2).engine)
    }

    @Test fun gameexeIniWithSeenAndPdtImagesIsAvg32() {
        val root = temporaryFolder.newFolder("Kanon")
        root.resolve("GAMEEXE.INI").writeText("")
        root.resolve("SEEN.TXT").writeBytes(byteArrayOf(0))
        root.resolve("PDT").mkdirs()
        assertEquals(EngineType.AVG32, EngineDetector.detect(StorageNodes.fromFile(root), 2).engine)
    }

    @Test fun uk2ConfigOrMesScriptsAreUk2() {
        val config = temporaryFolder.newFolder("SorcerKingdom")
        config.resolve("UK2.CFG").writeBytes(byteArrayOf(0))
        assertEquals(EngineType.UK2, EngineDetector.detect(StorageNodes.fromFile(config), 2).engine)
        val scripts = temporaryFolder.newFolder("Uk2Scripts")
        scripts.resolve("START.MES").writeBytes(byteArrayOf(0))
        assertEquals(EngineType.UK2, EngineDetector.detect(StorageNodes.fromFile(scripts), 2).engine)
    }

    @Test fun siglusGameexeDatIsNotTakenForRealLive() {
        val root = temporaryFolder.newFolder("SiglusWithIni")
        root.resolve("Scene.pck").writeBytes(byteArrayOf(0))
        root.resolve("Gameexe.dat").writeBytes(byteArrayOf(0))
        root.resolve("Gameexe.ini").writeText("")
        root.resolve("g00").mkdirs()
        assertEquals(EngineType.SIGLUS, EngineDetector.detect(StorageNodes.fromFile(root), 2).engine)
    }
}
