package com.kireibox.ui

import com.kireibox.ui.home.GalleryTrackBounds
import com.kireibox.ui.home.GalleryTrackController
import com.kireibox.ui.home.HomeOrientation
import com.kireibox.ui.home.ImmersiveSafeBounds
import com.kireibox.ui.home.ImmersiveSlot
import com.kireibox.ui.home.resolveImmersiveBackdropPrefetch
import com.kireibox.ui.home.resolveImmersiveFrames
import com.kireibox.ui.home.resolveImmersiveLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * 「默认竖屏沉浸式能改成无限循环翻吧（至少3个封面才行）」: in portrait the gallery loops from three covers on.
 * Portrait shows one neighbour per side, so three games already fill left, centre and right with distinct
 * games; landscape (two neighbours per side) keeps the bounded track up to four.
 */
class ImmersivePortraitLoopTest {
    private val portrait = resolveImmersiveLayout(HomeOrientation.PORTRAIT, 1080f, 2400f, ImmersiveSafeBounds(0f, 0f, 1080f, 2400f))
    private val portraitLimit = GalleryTrackBounds.boundedLimit(HomeOrientation.PORTRAIT)

    private fun ids(count: Int) = (1L..count.toLong()).toList()

    private fun frames(
        position: Float,
        count: Int,
    ) = resolveImmersiveFrames(position, portrait, ids(count), HomeOrientation.PORTRAIT)

    @Test
    fun onlyTwoCoversAreBoundedInPortraitAndLandscapeKeepsFour() {
        assertEquals(2, portraitLimit)
        assertEquals(4, GalleryTrackBounds.boundedLimit(HomeOrientation.LANDSCAPE))
        assertTrue(GalleryTrackBounds.isBounded(2, portraitLimit))
        assertFalse(GalleryTrackBounds.isBounded(3, portraitLimit))
        assertFalse(GalleryTrackBounds.isBounded(4, portraitLimit))
        assertTrue(GalleryTrackBounds.isBounded(3, GalleryTrackBounds.boundedLimit(HomeOrientation.LANDSCAPE)))
    }

    @Test
    fun theTrackOfThreeOrMoreNeverStopsAtAnEnd() {
        for (count in 3..5) {
            val controller = GalleryTrackController(count, boundedLimit = portraitLimit)
            controller.syncGameIds(ids(count), portraitLimit)
            // Step forward past the last cover: it carries on round to the first instead of stopping.
            repeat(count - 1) { controller.onVisualFrame(controller.stepBy(1).targetPosition, 0f) }
            assertEquals("n=$count at the last cover", count - 1, controller.snapshot().activeGameIndex)
            val next = controller.stepBy(1)
            assertEquals("n=$count: one more step goes on", count.toFloat(), next.targetPosition, 0f)
            assertEquals(0, controller.onVisualFrame(next.targetPosition, 0f).activeGameIndex)
            // And backwards past the first.
            val back = controller.stepBy(-1)
            assertEquals(count - 1f, back.targetPosition, 0f)
        }
    }

    @Test
    fun twoCoversStayBoundedAndDoNotWrap() {
        val controller = GalleryTrackController(2, boundedLimit = portraitLimit)
        controller.syncGameIds(ids(2), portraitLimit)
        assertEquals(1f, controller.stepBy(1).targetPosition, 0f)
        controller.onVisualFrame(1f, 0f)
        assertEquals("no second step past the last cover", 1f, controller.stepBy(1).targetPosition, 0f)
    }

    @Test
    fun aRotationToLandscapeBoundsThreeCoversAgainKeepingTheCoverInTheMiddle() {
        val controller = GalleryTrackController(3, boundedLimit = portraitLimit)
        controller.syncGameIds(ids(3), portraitLimit)
        // Around the loop to the cover after the last one: virtual position 3 is the first game again.
        repeat(3) { controller.onVisualFrame(controller.stepBy(1).targetPosition, 0f) }
        assertEquals(0, controller.snapshot().activeGameIndex)
        val landscape = controller.syncGameIds(ids(3), GalleryTrackBounds.boundedLimit(HomeOrientation.LANDSCAPE))
        assertEquals("the same cover, now at its own index on the bounded track", 0f, landscape.visualPosition, 0f)
        assertEquals(0, landscape.activeGameIndex)
        val back = controller.syncGameIds(ids(3), portraitLimit)
        assertEquals(0, back.activeGameIndex)
    }

    @Test
    fun restingFramesAreTheSameOnThreeAsOnALongerTrack() {
        for (count in 3..5) {
            for (index in 0 until count) {
                val rest = frames(index.toFloat(), count).associate { it.slot to it.gameId }
                val previous = Math.floorMod(index - 1, count) + 1L
                val next = Math.floorMod(index + 1, count) + 1L
                assertEquals(
                    mapOf(ImmersiveSlot.NEAR_LEFT to previous, ImmersiveSlot.CENTER to index + 1L, ImmersiveSlot.NEAR_RIGHT to next),
                    rest,
                )
            }
        }
    }

    @Test
    fun noCoverIsEverShownTwiceAndNoneVanishes() {
        for (count in 3..4) {
            val positions = (-60..(count + 2) * 20).map { it / 20f }
            positions.forEach { position ->
                val shown = frames(position, count)
                assertEquals("n=$count @ $position: distinct games", shown.size, shown.map { it.gameId }.distinct().size)
                assertTrue("n=$count @ $position: the centre is never empty", shown.any { abs(it.virtualIndex - position) <= .5f })
                if (count == 3) assertEquals("n=3 @ $position: all three are always on screen", 3, shown.size)
            }
        }
    }

    @Test
    fun theCardGoingRoundTheBackTravelsSmoothlyAndStaysBehindBoth() {
        // Swiping on from game 2 (position 1) to game 3 (position 2): game 1 is the card on the left that
        // goes round behind the other two and arrives on the right.
        val steps = (0..100).map { it / 100f }
        val traveller = steps.map { fraction -> frames(1f + fraction, 3).single { it.gameId == 1L } }
        val width = portrait.cardSlots.getValue(ImmersiveSlot.CENTER).rect.w
        val left = portrait.cardSlots.getValue(ImmersiveSlot.NEAR_LEFT).rect
        val right = portrait.cardSlots.getValue(ImmersiveSlot.NEAR_RIGHT).rect
        // It moves from the left slot to the right slot in small steps, never jumping.
        traveller.zipWithNext().forEach { (a, b) ->
            assertTrue("moves smoothly", abs(b.frame.rect.x - a.frame.rect.x) < width * .08f)
        }
        assertEquals(left.x, traveller.first().frame.rect.x, 1f)
        assertEquals(right.x, traveller.last().frame.rect.x, 1f)
        assertEquals(ImmersiveSlot.NEAR_LEFT, traveller.first().slot)
        assertEquals(ImmersiveSlot.NEAR_RIGHT, traveller.last().slot)
        // Behind both covers passing in front of it at every point of the swipe, and a little further back
        // (smaller) in the middle.
        steps.filter { it > 0f && it < 1f }.forEach { fraction ->
            val shown = frames(1f + fraction, 3)
            val back = shown.single { it.gameId == 1L }
            assertTrue("@ $fraction", shown.filter { it.gameId != 1L }.all { it.frame.zIndex > back.frame.zIndex })
        }
        assertTrue(frames(1.5f, 3).single { it.gameId == 1L }.frame.rect.w < left.w)
    }

    @Test
    fun everyCardKeepsItsKeyAcrossTheSwipeAndTheRestingPositionsOnEitherSide() {
        for (count in 3..4) {
            for (index in 0 until count) {
                val before = frames(index.toFloat(), count).map { it.virtualIndex }.toSet()
                val during = frames(index + .0001f, count).map { it.virtualIndex }.toSet()
                assertTrue("n=$count rest $index → moving: no key is replaced", before.all { it in during })
                val nearEnd = frames(index + .9999f, count).map { it.virtualIndex }.toSet()
                val after = frames(index + 1f, count).map { it.virtualIndex }.toSet()
                assertTrue("n=$count moving → rest ${index + 1}: no key is replaced", after.all { it in nearEnd })
            }
        }
    }

    @Test
    fun theBackdropIsPreparedForBothNeighboursAroundTheLoop() {
        assertEquals(listOf(1, 2), resolveImmersiveBackdropPrefetch(0, 3, portraitLimit))
        assertEquals(listOf(0, 1), resolveImmersiveBackdropPrefetch(2, 3, portraitLimit))
        assertEquals(listOf(1), resolveImmersiveBackdropPrefetch(0, 2, portraitLimit))
        assertEquals("landscape keeps its bounded ends", listOf(1), resolveImmersiveBackdropPrefetch(0, 3))
    }
}
