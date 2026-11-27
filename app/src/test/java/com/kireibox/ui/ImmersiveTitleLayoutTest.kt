package com.kireibox.ui

import com.kireibox.ui.home.IMMERSIVE_PLAY_EDGE_FACTOR
import com.kireibox.ui.home.IMMERSIVE_TITLE_PLAY_GAP_PX
import com.kireibox.ui.home.immersiveTitleBreak
import com.kireibox.ui.home.immersiveTitleEndInsetPx
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The portrait card's title next to the play button: where it breaks, and how far from the button it ends. */
class ImmersiveTitleLayoutTest {
    /** A monospaced measure: every character is 10 px wide (spaces included). */
    private val measure: (String) -> Float = { it.length * 10f }

    @Test
    fun aSeriesNumberAndItsSubtitleBreakAtTheSpaceNotInsideTheSubtitle() {
        // 16 characters in a 100 px line: the engine would leave 「重色」 on its own on a second line.
        assertEquals("9-nine-1\n九次九日九重色", immersiveTitleBreak("9-nine-1 九次九日九重色", 100f, measure))
        assertEquals("9-nine-3\n春色春恋春熙风", immersiveTitleBreak("9-nine-3 春色春恋春熙风", 100f, measure))
    }

    @Test
    fun severalWordsBreakWhereTheTwoLinesAreMostEven() {
        assertEquals("Summer Pockets\nReflection Blue", immersiveTitleBreak("Summer Pockets Reflection Blue", 160f, measure))
        // Equal widest lines: the first split that gives the narrowest pair wins.
        val broken = immersiveTitleBreak("one two three four", 120f, measure)
        assertEquals("one two\nthree four", broken)
    }

    @Test
    fun aTitleThatFitsOrCannotBeSplitEvenlyIsLeftToTheEngine() {
        assertEquals("Fate stay night", immersiveTitleBreak("Fate stay night", 400f, measure))
        // No space at all.
        assertEquals("千恋万花千恋万花千恋万花", immersiveTitleBreak("千恋万花千恋万花千恋万花", 100f, measure))
        // A space, but the longer part alone is wider than the line: breaking there would not help.
        assertEquals("a 九次九日九重色九次九日九重色", immersiveTitleBreak("a 九次九日九重色九次九日九重色", 100f, measure))
        // No room measured yet.
        assertEquals("a b c d e f", immersiveTitleBreak("a b c d e f", 0f, measure))
    }

    @Test
    fun leadingAndTrailingSpacesNeverMakeAnEmptyLine() {
        assertEquals(" 9-nine-1 ", immersiveTitleBreak(" 9-nine-1 ", 30f, measure))
    }

    @Test
    fun theTitleEndsClearOfThePlayButton() {
        val scale = 1f
        val play = 84f
        val card = 600f
        val padding = 20f
        // The room's right edge: the card's edge minus the text padding minus the extra inset.
        val textRightEdge = card - padding - immersiveTitleEndInsetPx(play, scale)
        val buttonLeftEdge = card - play * IMMERSIVE_PLAY_EDGE_FACTOR
        assertEquals(IMMERSIVE_TITLE_PLAY_GAP_PX, buttonLeftEdge - textRightEdge, .001f)
        // It scales with the card.
        assertEquals(2f * immersiveTitleEndInsetPx(play, 1f), immersiveTitleEndInsetPx(2f * play, 2f), .001f)
        assertTrue(immersiveTitleEndInsetPx(0f, 1f) >= 0f)
    }
}
