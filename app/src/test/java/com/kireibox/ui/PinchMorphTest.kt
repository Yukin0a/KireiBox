package com.kireibox.ui

import com.kireibox.ui.interaction.LibraryDensityStore
import com.kireibox.ui.interaction.PinchLive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinchMorphTest {
    @Test fun aSmallPinchKeepsTheCount() {
        assertEquals(4, PinchLive.step(4, 4, 1.05f, 2, 8))
        assertEquals(4, PinchLive.step(4, 4, .95f, 2, 8))
    }

    @Test fun spreadingPastHalfAColumnSwitchesLive() {
        // 4 / 1.2 = 3.33 < 3.38: one column fewer while the fingers are still down.
        assertEquals(3, PinchLive.step(4, 4, 1.2f, 2, 8))
        // Pinching in: 4 / .85 = 4.7 > 4.62.
        assertEquals(5, PinchLive.step(4, 4, .85f, 2, 8))
    }

    @Test fun hysteresisStopsFlickerAtTheBoundary() {
        // Just switched to 3 at 4 / 1.2; easing back a little does not bounce to 4.
        assertEquals(3, PinchLive.step(3, 4, 1.12f, 2, 8))
    }

    @Test fun theCountWalksOneLevelAtATimeAndStaysInRange() {
        assertEquals(2, PinchLive.step(3, 4, 4f, 2, 8))
        assertEquals(8, PinchLive.step(7, 4, .2f, 2, 8))
    }

    @Test fun zoomKeepsCardSizeContinuousAcrossASwitch() {
        // At scale 1.2 from 4: a card is 1.2/4 wide. At 3 columns the zoom must be 1.2 * 3 / 4 = .9.
        assertEquals(.9f, PinchLive.zoom(3, 4, 1.2f, 2, 8), .001f)
        assertEquals(1.2f / 4f, PinchLive.zoom(3, 4, 1.2f, 2, 8) / 3f, .001f)
    }

    @Test fun theEndsOfTheRangeOnlyRubberBand() {
        assertTrue(PinchLive.zoom(2, 2, 1.6f, 2, 8) < 1.15f)
        assertTrue(PinchLive.zoom(8, 8, .5f, 2, 8) > .9f)
    }

    @Test fun eachLayoutKeepsItsOwnCountWithinRange() {
        assertEquals(2, LibraryDensityStore.columns(base = 2, stored = 1))
        assertEquals(5, LibraryDensityStore.columns(base = 2, stored = 9))
        assertEquals(6, LibraryDensityStore.columns(base = 5, stored = 6))
    }
}
