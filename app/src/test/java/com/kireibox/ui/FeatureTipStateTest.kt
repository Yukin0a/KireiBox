package com.kireibox.ui

import com.kireibox.ui.guide.FeatureTip
import com.kireibox.ui.guide.FeatureTipPolicy
import com.kireibox.ui.guide.FeatureTipState
import com.kireibox.ui.guide.FeatureTipStorage
import com.kireibox.ui.guide.TipDemo
import com.kireibox.ui.guide.TourStep
import com.kireibox.ui.guide.smooth
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeatureTipStateTest {
    private class MemoryStorage : FeatureTipStorage {
        override var enabled = true
        val seen = mutableSetOf<FeatureTip>()
        var switches = 0

        override fun isSeen(tip: FeatureTip) = tip in seen

        override fun markSeen(tip: FeatureTip) {
            seen += tip
        }

        override fun clearSeen() {
            seen.clear()
            switches = 0
        }

        override fun bumpTabSwitches() = ++switches
    }

    private var now = 0L
    private val storage = MemoryStorage()
    private val state = FeatureTipState(storage) { now }

    @Test
    fun aTipShowsOnceAndThenNeverAgain() {
        assertTrue(state.request(FeatureTip.LIBRARY_PINCH))
        assertEquals(FeatureTip.LIBRARY_PINCH, state.current)
        state.dismiss()
        assertNull(state.current)
        now += FeatureTipPolicy.MIN_GAP_MS
        assertFalse("shown once is enough", state.request(FeatureTip.LIBRARY_PINCH))
    }

    @Test
    fun doingTheGestureSettlesTheTipEvenWithoutTheCard() {
        state.complete(FeatureTip.LIBRARY_PINCH)
        assertTrue(storage.isSeen(FeatureTip.LIBRARY_PINCH))
        assertFalse(state.request(FeatureTip.LIBRARY_PINCH))
    }

    @Test
    fun onlyOneCardAtATimeAndNotRightAfterAnother() {
        assertTrue(state.request(FeatureTip.LIBRARY_PINCH))
        assertFalse("a card is up", state.request(FeatureTip.SHELF_OVERVIEW))
        state.dismiss()
        now += FeatureTipPolicy.MIN_GAP_MS - 1
        assertFalse("too soon after the last one", state.request(FeatureTip.SHELF_OVERVIEW))
        now += 1
        assertTrue(state.request(FeatureTip.SHELF_OVERVIEW))
    }

    @Test
    fun leavingThePageTakesTheCardBackWithoutCountingItSeen() {
        state.request(FeatureTip.SHELF_OVERVIEW)
        state.withdraw(FeatureTip.SHELF_OVERVIEW)
        assertNull(state.current)
        assertFalse(storage.isSeen(FeatureTip.SHELF_OVERVIEW))
        now += FeatureTipPolicy.MIN_GAP_MS
        assertTrue("it may come back on the next visit", state.request(FeatureTip.SHELF_OVERVIEW))
    }

    @Test
    fun withdrawingAnotherTipLeavesTheCurrentOneAlone() {
        state.request(FeatureTip.LIBRARY_PINCH)
        state.withdraw(FeatureTip.SHELF_OVERVIEW)
        assertEquals(FeatureTip.LIBRARY_PINCH, state.current)
    }

    @Test
    fun turningTipsOffClosesTheCardAndKeepsThemQuiet() {
        state.request(FeatureTip.LIBRARY_PINCH)
        state.updateEnabled(false)
        assertNull(state.current)
        assertFalse(storage.enabled)
        assertFalse(state.request(FeatureTip.DOCK_SCRUB))
    }

    @Test
    fun resetShowsEveryTipAgain() {
        FeatureTip.entries.forEach(state::complete)
        state.resetAll()
        assertTrue(storage.seen.isEmpty())
        assertTrue(state.request(FeatureTip.LIBRARY_PINCH))
    }

    @Test
    fun theDockTipWaitsForSomeTabSwitching() =
        runBlocking {
            // The first tab shown is the start page, not a switch.
            state.onTabShown()
            repeat(FeatureTipPolicy.TAB_SWITCHES_BEFORE_DOCK_TIP - 1) { state.onTabShown() }
            assertNull("not yet", state.current)
            state.onTabShown()
            assertEquals(FeatureTip.DOCK_SCRUB, state.current)
        }

    @Test
    fun aDockTipThatWasSeenIsNotCountedForAgain() =
        runBlocking {
            storage.markSeen(FeatureTip.DOCK_SCRUB)
            repeat(10) { state.onTabShown() }
            assertEquals(0, storage.switches)
            assertNull(state.current)
        }

    @Test
    fun everyTipHasItsOwnKeyAndADemoToPlay() {
        assertEquals(FeatureTip.entries.size, FeatureTip.entries.map { it.key }.toSet().size)
        val used = FeatureTip.entries.map { it.demo } + TourStep.entries.map { it.demo }
        assertEquals("every demo is used", TipDemo.entries.toSet(), used.toSet())
        FeatureTip.entries.forEach { assertTrue(it.title.isNotBlank() && it.body.isNotBlank()) }
    }

    @Test
    fun smoothstepStaysInsideItsRangeAndIsEasedAtTheEnds() {
        assertEquals(0f, smooth(-1f, 0f, 1f), 0f)
        assertEquals(1f, smooth(2f, 0f, 1f), 0f)
        assertEquals(.5f, smooth(.5f, 0f, 1f), 1e-6f)
        assertTrue("slow start", smooth(.1f, 0f, 1f) < .1f)
    }
}
