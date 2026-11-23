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
        assertEquals(listOf(3L, 1L), ids(filter = ShelfFilter.PLAYED))
        assertEquals(listOf(2L), ids(filter = ShelfFilter.UNPLAYED))
        assertEquals(listOf(3L, 1L), ids(engine = EngineType.KIRIKIRI))
        assertEquals(listOf(3L), ids(engine = EngineType.KIRIKIRI, query = "gam"))
        assertTrue(ids(filter = ShelfFilter.FAVORITE, engine = EngineType.KIRIKIRI).isEmpty())
    }

    @Test fun enginesMostCommonFirstAndLabels() {
        assertEquals(listOf(EngineType.KIRIKIRI, EngineType.ONS), ShelfBrowsePolicy.engines(games))
        assertEquals("2 / 3", ShelfBrowsePolicy.position(1, 3, 3))
        assertEquals("1 / 2  ·  共 3", ShelfBrowsePolicy.position(0, 2, 3))
        assertTrue(ShelfBrowsePolicy.meta(games[0], 200L).startsWith("Kirikiri  ·  已玩 2 小时"))
        assertTrue(ShelfBrowsePolicy.meta(games[1], 200L).endsWith("还没玩过"))
    }
}
