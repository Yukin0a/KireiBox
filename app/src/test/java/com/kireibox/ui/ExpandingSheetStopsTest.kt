package com.kireibox.ui

import com.kireibox.ui.common.ExpandingSheetStops
import org.junit.Assert.assertEquals
import org.junit.Test

class ExpandingSheetStopsTest {
    private val window = 2000f
    private val peek = 800f

    @Test fun aSlowReleaseGoesToTheNearestStop() {
        assertEquals(peek, ExpandingSheetStops.target(700f, 0f, peek, window), 0f)
        assertEquals(0f, ExpandingSheetStops.target(300f, 0f, peek, window), 0f)
    }

    @Test fun aFlingCarriesThePageOpenOrTheSheetAway() {
        assertEquals(0f, ExpandingSheetStops.target(700f, -3000f, peek, window), 0f)
        assertEquals(window, ExpandingSheetStops.target(820f, 3000f, peek, window), 0f)
    }

    @Test fun pulledWellBelowThePeekItCloses() {
        assertEquals(window, ExpandingSheetStops.target(peek + 400f, 0f, peek, window), 0f)
        assertEquals(peek, ExpandingSheetStops.target(peek + 200f, 0f, peek, window), 0f)
    }

    @Test fun aTallSheetClosesAfterAFifthOfTheWindow() {
        // Peeking at 88%: 30% of the sheet would be over a quarter of the screen.
        val tall = 240f
        assertEquals(window, ExpandingSheetStops.target(tall + 420f, 0f, tall, window), 0f)
        assertEquals(tall, ExpandingSheetStops.target(tall + 300f, 0f, tall, window), 0f)
    }

    @Test fun expansionRunsFromThePeekToTheTop() {
        assertEquals(0f, ExpandingSheetStops.expansion(peek, peek), 0f)
        assertEquals(.5f, ExpandingSheetStops.expansion(peek / 2, peek), .001f)
        assertEquals(1f, ExpandingSheetStops.expansion(0f, peek), 0f)
        assertEquals(0f, ExpandingSheetStops.expansion(window, peek), 0f)
    }
}
