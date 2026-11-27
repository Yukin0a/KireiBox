package com.kireibox.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The first-use tips are wired from several places that no compiler ties together: the page that
 * raises a tip, the gesture that settles it, the shell that hosts the card and the settings entry.
 * These guard the call sites, so a refactor cannot silently drop a tip.
 */
class FeatureTipWiringTest {
    private fun has(
        source: String,
        needle: String,
    ) = assertTrue("missing: $needle", source.contains(needle))

    @Test
    fun theLibraryRaisesThePinchTipAndSettlesItOnThePinch() {
        val library = UiSourceFiles.file("LibraryPages.kt")
        has(library, "FeatureTipTrigger(FeatureTip.LIBRARY_PINCH")
        has(library, "tips?.complete(FeatureTip.LIBRARY_PINCH)")
    }

    @Test
    fun theShelfRaisesTheOverviewTipAndSettlesItOnThePinch() {
        val shelf = UiSourceFiles.file("ShelfHome.kt")
        has(shelf, "FeatureTipTrigger(FeatureTip.SHELF_OVERVIEW")
        has(shelf, "tips?.complete(FeatureTip.SHELF_OVERVIEW)")
    }

    @Test
    fun theDockSettlesItsTipWhenItIsDraggedAndTheShellCountsTabSwitches() {
        has(UiSourceFiles.file("KireiDock.kt"), "tips?.complete(FeatureTip.DOCK_SCRUB)")
        has(UiSourceFiles.file("KireiBoxApp.kt"), "tips.onTabShown()")
    }

    @Test
    fun theShellProvidesTheStateAndHostsTheCardAboveTheDock() {
        val shell = UiSourceFiles.file("KireiBoxApp.kt")
        has(shell, "LocalFeatureTips provides tips")
        has(shell, "FeatureTipHost(tips, colors, haze, tipBottomInset)")
    }

    @Test
    fun everySheetCanHintThatItPullsUp() {
        has(UiSourceFiles.file("KireiExpandingSheet.kt"), "SheetPullHint(")
    }

    @Test
    fun theAboutPageListsTheGuideAndCanShowTheTipsAgain() {
        val about = UiSourceFiles.file("SettingsAboutPage.kt")
        has(about, "FeatureTipGuideSheet(")
        has(about, "tips.resetAll()")
        has(about, "tips::updateEnabled")
    }

    @Test
    fun theInGameButtonPlaysItsHintOnceAndTheAppCanResetIt() {
        val engine = listOf(File("../engine/src/main/java"), File("engine/src/main/java")).first { it.isDirectory }
        val overlay = File(engine, "com/yuki/yukihub/overlay/KireiOverlay.java").readText()
        has(overlay, "playFabHint")
        has(overlay, "prefs.setFabHintShown(true)")
        has(UiSourceFiles.file("FeatureTip.kt"), "KireiOverlay.resetFirstUseHints(")
    }

    @Test
    fun theTourIsMountedInTheShellAndPointsAtTheRealControls() {
        val shell = UiSourceFiles.file("KireiBoxApp.kt")
        has(shell, "LocalTour provides tour")
        has(shell, "LocalTourTargets provides tourTargets")
        has(shell, "AppTour(")
        has(UiSourceFiles.file("LibraryHeaders.kt"), "Modifier.tourTarget(TourTarget.ADD_GAME)")
        has(UiSourceFiles.file("SettingsCoverAccounts.kt"), "Modifier.tourTarget(TourTarget.NEXTMOE_ACCOUNT)")
    }

    @Test
    fun theTourYieldsToTheAppsOwnDialogsAndHoldsBackTheUpdatePrompt() {
        val shell = UiSourceFiles.file("KireiBoxApp.kt")
        has(shell, "clear = tourClear")
        has(shell, "TourPolicy.holdsUpdatePrompt(tour.wanted, tour.running, state.updateState)")
        has(UiSourceFiles.file("AppTourHost.kt"), "val visible = tour.running && session.clear")
    }

    @Test
    fun theTourCardOffersGoingBackAndTheBackKeyGoesBackOneStep() {
        val overlay = UiSourceFiles.file("AppTourOverlay.kt")
        has(overlay, "\"上一步\"")
        has(overlay, "if (tour.canGoBack) actions.onBack() else actions.onSkip()")
    }

    @Test
    fun theAboutPageCanPlayTheTourAgain() {
        has(UiSourceFiles.file("SettingsAboutPage.kt"), "onClick = tour::replay")
    }
}
