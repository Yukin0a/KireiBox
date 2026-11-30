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

    @Test fun aReflowKeepsTheAnchorRowWhereTheFingersSeeIt() {
        // Pinching out from 4 columns, switching to 3 at scale 1.2: the zoom goes from 1.2 * 4 / 4 = 1.2 to .9.
        val before = PinchLive.zoom(4, 4, 1.2f, 2, 8)
        val after = PinchLive.zoom(3, 4, 1.2f, 2, 8)
        val centroid = 1000f
        val top = 700f
        val newTop = PinchLive.anchoredTop(top, centroid, before, after)
        // Seen through the zoom layer (origin at the centroid) the row sits exactly where it sat.
        val seenBefore = centroid + before * (top - centroid)
        val seenAfter = centroid + after * (newTop - centroid)
        assertEquals(seenBefore, seenAfter, .01f)
    }

    @Test fun theAnchorUnderTheFingersCentroidDoesNotMove() {
        // A row whose top is at the centroid is the zoom origin: it stays put whatever the zoom does.
        assertEquals(800f, PinchLive.anchoredTop(800f, 800f, 1.3f, .8f), .001f)
    }

    @Test fun noZoomChangeNoMove() {
        assertEquals(512f, PinchLive.anchoredTop(512f, 900f, 1f, 1f), .001f)
    }

    @Test fun aNearZeroZoomCannotBlowTheAnchorUp() {
        assertTrue(PinchLive.anchoredTop(100f, 900f, 1f, 0f).isFinite())
    }
}
