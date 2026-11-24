package com.kireibox.ui.home

import com.kireibox.data.EngineType
import com.kireibox.data.Game
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfBrowsePolicyTest {
    private val games =
        listOf(
            Game(id = 1, title = "Beta", engine = EngineType.KIRIKIRI, totalPlayTime = 7_200_000L, lastPlayedAt = 100L, createdAt = 10L),
            Game(id = 2, title = "Alpha", engine = EngineType.ONS, favorite = true, createdAt = 30L),
            Game(id = 3, title = "Gamma", engine = EngineType.KIRIKIRI, totalPlayTime = 60_000L, lastPlayedAt = 300L, createdAt = 20L),
        )

    private fun ids(
        sort: ShelfSort = ShelfSort.RECENT,
        filter: ShelfFilter = ShelfFilter.ALL,
        engine: EngineType? = null,
        query: String = "",
    ) = ShelfBrowsePolicy.arrange(games, sort, filter, engine, query, emptyMap()).map { it.id }

    @Test fun sortsByEachOrder() {
        assertEquals(listOf(3L, 1L, 2L), ids(ShelfSort.RECENT))
        assertEquals(listOf(1L, 3L, 2L), ids(ShelfSort.PLAY_TIME))
        assertEquals(listOf(2L, 1L, 3L), ids(ShelfSort.TITLE))
        assertEquals(listOf(2L, 3L, 1L), ids(ShelfSort.ADDED))
    }

    @Test fun filtersCombineWithEngineAndSearch() {
        assertEquals(listOf(2L), ids(filter = ShelfFilter.FAVORITE))
        assertEquals(listOf(3L, 1L), ids(filter = ShelfFilter.PLAYING))
        assertEquals(listOf(2L), ids(filter = ShelfFilter.UNPLAYED))
        assertEquals(listOf(3L, 1L), ids(engine = EngineType.KIRIKIRI))
        assertEquals(listOf(3L), ids(engine = EngineType.KIRIKIRI, query = "gam"))
        assertTrue(ids(filter = ShelfFilter.FAVORITE, engine = EngineType.KIRIKIRI).isEmpty())
    }

    @Test fun enginesMostCommonFirstAndLabels() {
        assertEquals(listOf(EngineType.KIRIKIRI, EngineType.ONS), ShelfBrowsePolicy.engines(games))
        assertEquals("2 / 3", ShelfBrowsePolicy.position(1, 3, 3))
        assertEquals("1 / 2  ·  共 3", ShelfBrowsePolicy.position(0, 2, 3))
        // The obi carries play time and last played: the header line is the engine alone.
        assertEquals("Kirikiri", ShelfBrowsePolicy.meta(games[0]))
        assertEquals("ONScripter", ShelfBrowsePolicy.meta(games[1]))
    }

    @Test fun titlesKeepTheirTagsUnlessTheSettingIsOn() {
        // 隐藏名称前的标签 is off by default: the folder name shows as it is.
        assertEquals("【KR】寄宿之恋", com.kireibox.data.GameTitles.display("【KR】寄宿之恋", strip = false))
        assertEquals("寄宿之恋", com.kireibox.data.GameTitles.display("【KR】寄宿之恋", strip = true))
    }

    @Test fun displayTitleDropsLeadingReleaseTags() {
        com.kireibox.data.GameTitles.stripTags = true
        assertEquals("密语-Silver Snow Sister", ShelfBrowsePolicy.displayTitle("(v45247)(CN)(TY)密语-Silver Snow Sister-"))
        assertEquals("寄宿之恋", ShelfBrowsePolicy.displayTitle("【KR】寄宿之恋"))
        assertEquals("9 nine 天色天歌天之音 2部", ShelfBrowsePolicy.displayTitle("9 nine 天色天歌天之音 2部"))
        assertEquals("[only tags]", ShelfBrowsePolicy.displayTitle("[only tags]"))
        assertEquals("未命名游戏", ShelfBrowsePolicy.displayTitle("  "))
        com.kireibox.data.GameTitles.stripTags = false
    }

    @Test fun initialsUseLatinPinyinAndKana() {
        assertEquals("S", ShelfBrowsePolicy.initial("silver"))
        assertEquals("M", ShelfBrowsePolicy.initial("密语"))
        assertEquals("J", ShelfBrowsePolicy.initial("寄宿之恋"))
        assertEquals("#", ShelfBrowsePolicy.initial("9 nine"))
        assertEquals("あ", ShelfBrowsePolicy.initial("さくら"))
    }

    @Test fun titleSortKeepsEachInitialTogetherAndSectionsFollowIt() {
        val list =
            listOf(
                Game(id = 1, title = "Mio"),
                Game(id = 2, title = "密语"),
                Game(id = 3, title = "Alpha"),
                Game(id = 4, title = "安"),
            )
        val sorted = ShelfBrowsePolicy.arrange(list, ShelfSort.TITLE, ShelfFilter.ALL, null, "", emptyMap())
        val sections = ShelfBrowsePolicy.sections(sorted, ShelfSort.TITLE, 0L)
        assertEquals(listOf("A", "M"), sections.map { it.label })
        assertEquals(listOf(2, 2), sections.map { it.count })
        assertEquals(3, overviewHeaderIndex(sections, 1))
    }
}
