package com.kireibox.ui

import com.kireibox.ui.interaction.PinchMorph
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PinchMorphTest {
    @Test fun spreadingHeadsForOneColumnFewer() {
        // 4 → 3 columns: cards grow by 4/3; a 1.2x spread is 60% of the way and switches.
        val m = PinchMorph.of(columns = 4, scale = 1.2f, minColumns = 2, maxColumns = 8)
        assertEquals(3, m.target)
        assertEquals(.6f, m.progress, .001f)
        assertTrue(m.commit)
        assertEquals(1.2f, m.visualScale, .001f)
    }

    @Test fun pinchingHeadsForOneColumnMoreAndNeverSkipsALevel() {
        // 4 → 5: cards shrink to 4/5. Even a deep pinch only ever targets 5.
        val half = PinchMorph.of(4, .9f, 2, 8)
        assertEquals(5, half.target)
        assertEquals(.5f, half.progress, .001f)
        assertTrue(half.commit)
        val deep = PinchMorph.of(4, .3f, 2, 8)
        assertEquals(5, deep.target)
        assertEquals(1f, deep.progress, .001f)
        assertTrue("rubber band past the level", deep.visualScale > .3f && deep.visualScale < .8f)
    }

    @Test fun aSmallPinchSpringsBack() {
        val m = PinchMorph.of(4, .96f, 2, 8)
        assertEquals(5, m.target)
        assertFalse(m.commit)
    }

    @Test fun theEndsOfTheRangeOnlyRubberBand() {
        val atMin = PinchMorph.of(2, 1.5f, 2, 8)
        assertEquals(2, atMin.target)
        assertFalse(atMin.commit)
        assertTrue(atMin.visualScale < 1.1f)
        val atMax = PinchMorph.of(8, .5f, 2, 8)
        assertEquals(8, atMax.target)
        assertFalse(atMax.commit)
    }

    @Test fun theNewLayoutTakesOverAtTheSizeTheOldOneReached() {
        // Released fully at 4 → 3: the old cards were 4/3 wider, exactly the new cards' size, so the new grid starts at 1.
        val m = PinchMorph.of(4, 4f / 3f, 2, 8)
        assertEquals(1f, m.visualScale / m.ratio, .001f)
    }
}
