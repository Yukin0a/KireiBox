package com.kireibox.ui.guide

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.kireibox.ui.KireiNavigator
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiTab
import com.kireibox.ui.KireiUiState
import kotlinx.coroutines.delay

// Runs the tour inside the shell: starts it when it is wanted and the app has settled, takes the app
// to each step's page, steps aside while a dialog or page of the app's own is up, and on the way out
// puts the user back where they were (or, after the last step, leaves them on its page) and lets the
// gesture tips speak again.

/** The window's tour; null where no shell provides one (previews, tests, the in-game process). */
internal val LocalTour = staticCompositionLocalOf<TourState?> { null }

/**
 * What the tour sees of the app: its state, how to move around it, and two answers about the screen.
 * [loaded]: the settings and the library are in, so there is something to show. [clear]: no dialog,
 * picker or sheet of the app's own is on screen; the tour only ever sits on a clear screen.
 */
internal class TourSession(
    val state: KireiUiState,
    val navigation: KireiNavigator,
    val loaded: Boolean,
    val clear: Boolean,
) {
    val ready: Boolean get() = loaded && clear
}

/** The tab and settings page the user was on when the tour began. */
private data class TourOrigin(
    val tab: KireiTab,
    val settingsPage: KireiSettingsPage,
)

@Composable
internal fun AppTour(
    tour: TourState,
    targets: TourTargets,
    tips: FeatureTipState,
    session: TourSession,
    appearance: TourAppearance,
) {
    val latest by rememberUpdatedState(session)
    var origin by remember { mutableStateOf<TourOrigin?>(null) }
    LaunchedEffect(tour.wanted, tour.running, session.ready) {
        if (!TourPolicy.mayStart(tour.wanted, tour.running, session.ready)) return@LaunchedEffect
        // Let the page the user landed on finish drawing first.
        delay(START_DELAY_MS)
        val now = latest.state
        origin = TourOrigin(now.tab, now.settingsPage)
        tips.pause()
        tour.start(TourPolicy.steps(now.settings?.homePresentationMode))
    }
    // Something of the app's own came up over the tour (a dialog, a page): it yields and keeps its place.
    val visible = tour.running && session.clear
    val step = tour.step
    // Also when the tour comes back: the app may have been left on another page meanwhile.
    LaunchedEffect(step, visible) { if (visible) step?.let { goTo(latest.navigation, it.place) } }
    val finish: (TourEnd) -> Unit = { end ->
        tips.resume()
        // Having been shown how to pinch settles the pinch tip; a tour skipped before it leaves it be.
        if (TourStep.LIBRARY_PINCH in end.reached) tips.complete(FeatureTip.LIBRARY_PINCH)
        if (!TourPolicy.staysWhereItEnded(end)) origin?.let { goBack(latest.navigation, it) }
    }
    val actions =
        TourActions(
            onNext = { tour.next()?.let(finish) },
            onBack = tour::previous,
            onSkip = { finish(tour.skip()) },
        )
    AppTourOverlay(tour, targets, appearance, visible, actions)
}

private fun goTo(
    navigation: KireiNavigator,
    place: TourPlace,
) {
    when (place) {
        TourPlace.LIBRARY -> navigation.selectTab(KireiTab.GAMES)
        TourPlace.HOME -> navigation.selectTab(KireiTab.HOME)
        TourPlace.COVER_ACCOUNTS -> navigation.openSettingsPage(KireiSettingsPage.COVER_ACCOUNTS)
    }
}

private fun goBack(
    navigation: KireiNavigator,
    origin: TourOrigin,
) {
    if (origin.tab == KireiTab.SETTINGS) navigation.openSettingsPage(origin.settingsPage) else navigation.selectTab(origin.tab)
}

private const val START_DELAY_MS = 800L
