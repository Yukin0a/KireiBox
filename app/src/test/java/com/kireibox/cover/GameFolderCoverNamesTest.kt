package com.kireibox.cover

import com.kireibox.data.GameFolderCoverNames
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GameFolderCoverNamesTest {
    @Test
    fun titleAndSubtitleImagesWinOverGenericNames() {
        val keys = GameFolderCoverNames.titleKeys("9nine-3-春色春恋春熙风")
        val generic = GameFolderCoverNames.score("cover.png", keys)
        listOf(
            "９－ｎｉｎｅ－３ 春色春恋春熙风.PNG",
            "春色春恋春熙风.jpg",
            "9-nine_3.webp",
            "封面9nine-3 春色春恋春熙风.jpg",
        ).forEach { assertTrue(it, GameFolderCoverNames.score(it, keys) > generic) }
        listOf("cover-back.png", "9nine-4-春色春恋春熙风-cover.jpg", "9nine-3-screenshot.png").forEach {
            assertEquals(it, 0, GameFolderCoverNames.score(it, keys))
        }
    }

    @Test
    fun matchesOtherTitleStylesWithoutTakingUnrelatedImages() {
        val cases = mapOf(
            "【KR】千恋＊万花 汉化版" to "千恋万花封面.jpg",
            "ATRI -My Dear Moments-" to "ATRI_My_Dear_Moments [Cover].webp",
            "白昼" to "白昼.png",
            "(v45247)(CN)(TYRANO) 天使嚣嚣" to "天使嚣嚣.ＰＮＧ",
            "寄宿之恋｜寄宿恋愛" to "寄宿恋愛.png",
        )
        cases.forEach { (title, filename) ->
            val keys = GameFolderCoverNames.titleKeys(title)
            assertTrue(filename, GameFolderCoverNames.score(filename, keys) > GameFolderCoverNames.score("folder.png", keys))
            assertTrue(GameFolderCoverNames.score("main_cover.png", keys) > 0)
            assertEquals(0, GameFolderCoverNames.score("background.png", keys))
        }
    }
}
