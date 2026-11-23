package com.kireibox.ui.home

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShelfFilmstripTest {
    // Books 0–2 in one section, 3–5 in the next.
    private val layout =
        ShelfStripLayout(
            count = 6,
            sections = listOf(ShelfSection("A", 0, 3), ShelfSection("B", 3, 3)),
            step = 40f,
            gap = 10f,
            extra = 6f,
        )

    @Test fun centredThumbnailSitsAtTheCentreAndPushesNeighboursOut() {
        assertEquals(0f, layout.offset(1, 1f), 0f)
        assertEquals(46f, layout.offset(2, 1f), 0f)
        assertEquals(-46f, layout.offset(0, 1f), 0f)
    }

    @Test fun sectionBoundaryAddsAGapThatTravelsWithTheStrip() {
        assertEquals(listOf(3), layout.boundaries())
        // From book 2, book 3 is one step, the push-out and the section gap away.
        assertEquals(56f, layout.offset(3, 2f), 0f)
        // Halfway between them the spacing is the same: the gap slides along, nothing jumps.
        assertEquals(56f, layout.offset(3, 2.5f) - layout.offset(2, 2.5f), .001f)
    }

    @Test fun tapsFindTheNearestThumbnail() {
        assertEquals(2, layout.indexAt(44f, 1f, 0..5))
        assertEquals(1, layout.indexAt(-3f, 1f, 0..5))
        assertNull(layout.indexAt(400f, 1f, 0..5))
        assertTrue(layout.near(1, 1f) == 1f && layout.near(3, 1f) == 0f)
    }
}
