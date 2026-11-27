package com.kireibox.ui

import androidx.compose.ui.geometry.Rect
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.UpdateRelease
import com.kireibox.data.UpdateUiState
import com.kireibox.ui.guide.FeatureTip
import com.kireibox.ui.guide.FeatureTipState
import com.kireibox.ui.guide.FeatureTipStorage
import com.kireibox.ui.guide.TourPolicy
import com.kireibox.ui.guide.TourState
import com.kireibox.ui.guide.TourStep
import com.kireibox.ui.guide.TourStorage
import com.kireibox.ui.guide.TourTarget
import com.kireibox.ui.guide.TourTargets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTourTest {
    private class MemoryTourStorage(override var done: Boolean = false) : TourStorage

    private val storage = MemoryTourStorage()
    private val tour = TourState(storage)
    private val all = TourPolicy.steps(HomePresentationMode.IMMERSIVE)

    @Test
    fun theTourTeachesImportThenSwipeThenPinchThenTheCloud() {
        assertEquals(
            listOf(TourStep.IMPORT_GAMES, TourStep.HOME_SWIPE, TourStep.LIBRARY_PINCH, TourStep.CLOUD_PLAYTIME),
            all,
        )
        assertEquals(TourTarget.ADD_GAME, TourStep.IMPORT_GAMES.target)
        assertEquals(TourTarget.NEXTMOE_ACCOUNT, TourStep.CLOUD_PLAYTIME.target)
        assertNull("the gestures have no control to light", TourStep.LIBRARY_PINCH.target)
        TourStep.entries.forEach { assertTrue(it.title.isNotBlank() && it.body.isNotBlank()) }
    }

    @Test
    fun swipingThroughGamesIsTaughtOnlyWhereTheHomeDoesIt() {
        assertEquals(all, TourPolicy.steps(null))
        listOf(HomePresentationMode.SHELF, HomePresentationMode.COMPONENTS).forEach { mode ->
            assertFalse(TourStep.HOME_SWIPE in TourPolicy.steps(mode))
            assertEquals(3, TourPolicy.steps(mode).size)
        }
    }

    @Test
    fun aFirstRunWantsTheTourAndADoneOneDoesNot() {
        assertTrue(tour.wanted)
        assertFalse(TourState(MemoryTourStorage(done = true)).wanted)
    }

    @Test
    fun theTourStartsOnlyWhenWantedIdleAndTheAppHasSettled() {
        assertTrue(TourPolicy.mayStart(wanted = true, running = false, ready = true))
        assertFalse(TourPolicy.mayStart(wanted = false, running = false, ready = true))
        assertFalse("one at a time", TourPolicy.mayStart(wanted = true, running = true, ready = true))
        assertFalse("a dialog is up", TourPolicy.mayStart(wanted = true, running = false, ready = false))
    }

    @Test
    fun nextWalksTheStepsAndTheLastOneEndsItForGood() {
        tour.start(all)
        assertFalse(tour.wanted)
        assertEquals(TourStep.IMPORT_GAMES, tour.step)
        repeat(all.size - 1) { assertNull(tour.next()) }
        assertEquals(TourStep.CLOUD_PLAYTIME, tour.step)
        val end = tour.next()
        assertNotNull(end)
        assertTrue(end!!.completed)
        assertEquals(all, end.reached)
        assertNull(tour.step)
        assertTrue("done is remembered", storage.done)
    }

    @Test
    fun skippingEndsItAtOnceAndSaysHowFarTheUserGot() {
        tour.start(all)
        tour.next()
        val end = tour.skip()
        assertFalse(end.completed)
        assertEquals(listOf(TourStep.IMPORT_GAMES, TourStep.HOME_SWIPE), end.reached)
        assertFalse(tour.running)
        assertTrue(storage.done)
        assertFalse("a skipped tour does not come back by itself", tour.wanted)
    }

    @Test
    fun previousGoesBackOneStepAndTheFirstStepStaysPut() {
        tour.start(all)
        assertFalse("nothing before the first step", tour.canGoBack)
        tour.previous()
        assertEquals(TourStep.IMPORT_GAMES, tour.step)
        tour.next()
        tour.next()
        assertTrue(tour.canGoBack)
        tour.previous()
        assertEquals(TourStep.HOME_SWIPE, tour.step)
        assertEquals(1, tour.position)
        tour.previous()
        assertEquals(TourStep.IMPORT_GAMES, tour.step)
        assertFalse(tour.canGoBack)
        assertTrue("going back is not leaving", tour.running)
        assertFalse("and does not finish it", storage.done)
    }

    @Test
    fun goingBackDoesNotForgetWhatTheUserWasShown() {
        tour.start(all)
        repeat(2) { tour.next() }
        assertEquals(TourStep.LIBRARY_PINCH, tour.step)
        repeat(2) { tour.previous() }
        val end = tour.skip()
        assertFalse(end.completed)
        assertEquals(listOf(TourStep.IMPORT_GAMES, TourStep.HOME_SWIPE, TourStep.LIBRARY_PINCH), end.reached)
    }

    @Test
    fun aTourWalkedBackAndThenForwardStillEndsOnTheLastStep() {
        tour.start(all)
        repeat(all.size - 1) { tour.next() }
        tour.previous()
        tour.next()
        val end = tour.next()
        assertNotNull(end)
        assertTrue(end!!.completed)
        assertEquals(all, end.reached)
    }

    private val release = UpdateRelease(1L, "v9.9.9", "9.9.9", "", "", "", 0L)

    @Test
    fun aNewVersionWaitsForTheTourInsteadOfLandingOnIt() {
        val available = UpdateUiState.Available(release)
        assertTrue("a first run still waiting to start", TourPolicy.holdsUpdatePrompt(wanted = true, running = false, update = available))
        assertTrue("on screen", TourPolicy.holdsUpdatePrompt(wanted = false, running = true, update = available))
        assertTrue("whatever the update is doing", TourPolicy.holdsUpdatePrompt(wanted = false, running = true, update = UpdateUiState.Checking(manual = true)))
        assertFalse("no tour, no hold", TourPolicy.holdsUpdatePrompt(wanted = false, running = false, update = available))
    }

    @Test
    fun aReplayAskedWhileTheUpdateDialogIsInUseDoesNotHideIt() {
        val downloading = UpdateUiState.Downloading(release, bytesRead = 1L, totalBytes = 2L, bytesPerSecond = 1L)
        assertFalse(TourPolicy.holdsUpdatePrompt(wanted = true, running = false, update = downloading))
        assertFalse(TourPolicy.holdsUpdatePrompt(wanted = true, running = false, update = UpdateUiState.ReadyToInstall(release, "x.apk")))
    }

    @Test
    fun theTourEndedThroughItsLastStepLeavesTheUserOnThatPage() {
        tour.start(all)
        repeat(all.size - 1) { tour.next() }
        val done = tour.next()!!
        assertTrue("seen through: stay on the cover accounts", TourPolicy.staysWhereItEnded(done))
        tour.replay()
        tour.start(all)
        tour.next()
        val early = tour.skip()
        assertFalse("left early: back where they were", TourPolicy.staysWhereItEnded(early))
    }

    @Test
    fun theLeaveButtonIsNotWordedAsAnAdSkipper() {
        // 李跳跳 and its kind tap any "跳过" on screen right after launch, which closed the tour for them.
        val overlay = UiSourceFiles.file("AppTourOverlay.kt")
        val code = overlay.lines().map(String::trim).filterNot { it.startsWith("*") || it.startsWith("//") || it.startsWith("/*") }
        assertTrue("no on-screen text says 跳过", code.none { it.contains("跳过") })
        assertTrue(overlay.contains("\"不看了\""))
    }

    @Test
    fun replayWantsTheTourAgainEvenWhenDone() {
        tour.start(all)
        tour.skip()
        tour.replay()
        assertTrue(tour.wanted)
        tour.start(all)
        assertEquals(TourStep.IMPORT_GAMES, tour.step)
        assertEquals(0, tour.position)
    }

    @Test
    fun targetsAreRememberedUntilTheirControlLeavesTheScreen() {
        val targets = TourTargets()
        assertNull(targets.bounds(TourTarget.ADD_GAME))
        targets.report(TourTarget.ADD_GAME, Rect(1f, 2f, 3f, 4f))
        assertEquals(Rect(1f, 2f, 3f, 4f), targets.bounds(TourTarget.ADD_GAME))
        targets.clear(TourTarget.ADD_GAME)
        assertNull(targets.bounds(TourTarget.ADD_GAME))
    }

    private class MemoryTipStorage : FeatureTipStorage {
        override var enabled = true
        private val seen = mutableSetOf<FeatureTip>()

        override fun isSeen(tip: FeatureTip) = tip in seen

        override fun markSeen(tip: FeatureTip) {
            seen += tip
        }

        override fun clearSeen() = seen.clear()

        override fun bumpTabSwitches() = 0
    }

    @Test
    fun noTipSpeaksOverTheTourAndNoneRightAfterIt() {
        var now = 0L
        val tips = FeatureTipState(MemoryTipStorage()) { now }
        assertTrue(tips.request(FeatureTip.SHELF_OVERVIEW))
        tips.pause()
        assertNull("the card on screen goes", tips.current)
        assertFalse("none comes while the tour runs", tips.request(FeatureTip.LIBRARY_PINCH))
        tips.resume()
        assertFalse("not the moment the tour ends", tips.request(FeatureTip.LIBRARY_PINCH))
        now += com.kireibox.ui.guide.FeatureTipPolicy.MIN_GAP_MS
        assertTrue(tips.request(FeatureTip.LIBRARY_PINCH))
    }
}
