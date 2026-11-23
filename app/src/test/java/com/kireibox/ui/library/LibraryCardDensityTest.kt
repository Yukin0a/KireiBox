package com.kireibox.ui.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryCardDensityTest {
    // A 411dp-wide phone with 16dp gutters and 12dp spacing.
    private fun width(columns: Int) = LibraryCardLayoutPolicy.cardWidthDp(411f, 16f, 16f, 12f, columns)

    @Test fun cardsStepDownInTextAsColumnsIncrease() {
        assertEquals(LibraryCardDensity.REGULAR, LibraryCardLayoutPolicy.density(width(2), shortLandscape = false))
        assertEquals(LibraryCardDensity.COMPACT, LibraryCardLayoutPolicy.density(width(3), shortLandscape = false))
        assertEquals(LibraryCardDensity.MINI, LibraryCardLayoutPolicy.density(width(4), shortLandscape = false))
        // Short landscape keeps its compact cards; an unknown width keeps the old look.
        assertEquals(LibraryCardDensity.COMPACT, LibraryCardLayoutPolicy.density(200f, shortLandscape = true))
        assertEquals(LibraryCardDensity.REGULAR, LibraryCardLayoutPolicy.density(0f, shortLandscape = false))
    }

    @Test fun cornerRadiusKeepsItsProportionToTheCard() {
        assertEquals(20f, LibraryCardLayoutPolicy.coverRadiusDp(width(2)), .5f)
        val r3 = LibraryCardLayoutPolicy.coverRadiusDp(width(3))
        val r4 = LibraryCardLayoutPolicy.coverRadiusDp(width(4))
        assertTrue("3 columns $r3", r3 in 11f..15f)
        assertTrue("4 columns $r4", r4 in 8f..r3)
        assertEquals(r3 / width(3), r4 / width(4), .002f)
        assertEquals(20f, LibraryCardLayoutPolicy.coverRadiusDp(400f), 0f)
    }
}
