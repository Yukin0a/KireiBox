package com.kireibox.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GamePlayStateTest {
    private val fresh = Game(id = 1, title = "A")
    private val played = Game(id = 2, title = "B", totalPlayTime = 60_000L, lastPlayedAt = 10L)

    @Test fun historyDecidesUntilThePlayerMarks() {
        assertEquals(GamePlayState.UNPLAYED, fresh.playState)
        assertEquals(GamePlayState.PLAYING, played.playState)
        assertEquals(GamePlayState.CLEARED, played.copy(playStatus = "completed").playState)
        assertEquals(GamePlayState.UNPLAYED, played.copy(playStatus = GamePlayState.UNSTARTED).playState)
        assertEquals(GamePlayState.PLAYING, fresh.copy(playStatus = "playing").playState)
    }

    @Test fun pickingWhatHistorySaysStoresAuto() {
        assertEquals(GamePlayState.AUTO, GamePlayState.storedFor(played, GamePlayState.PLAYING))
        assertEquals(GamePlayState.AUTO, GamePlayState.storedFor(fresh, GamePlayState.UNPLAYED))
        assertEquals(GamePlayState.COMPLETED, GamePlayState.storedFor(fresh, GamePlayState.CLEARED))
        assertEquals(GamePlayState.UNSTARTED, GamePlayState.storedFor(played, GamePlayState.UNPLAYED))
        assertEquals(GamePlayState.PLAYING_MARK, GamePlayState.storedFor(fresh, GamePlayState.PLAYING))
    }

    @Test fun theUnstartedMarkSurvivesTheDatabase() {
        assertEquals(GamePlayState.UNSTARTED, GameMapper.normalizePlayStatus("unstarted"))
        assertEquals("completed", GameMapper.normalizePlayStatus("done"))
        assertEquals("unplayed", GameMapper.normalizePlayStatus("whatever"))
    }
}
