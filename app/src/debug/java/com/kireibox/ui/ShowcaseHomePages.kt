package com.kireibox.ui

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.home.ComponentsHomePage

/** `components-home`: the components-mode home (ComponentsHomePage with its fixed layout). */
@Composable
internal fun ShowcaseHomePage(
    activity: ComponentActivity,
    colors: KireiColors,
) {
    val games = remember { ShowcaseFixtures.libraryGames(activity) }
    ShowcasePageHost(
        activity = activity,
        colors = colors,
        dockTab = KireiTab.HOME,
        games = games,
        transform = { s -> s.copy(tab = KireiTab.HOME) },
    ) { env ->
        ComponentsHomePage(
            state = env.state,
            colors = colors,
            haze = env.haze,
            viewModel = env.viewModel,
            actions = env.actions,
            layoutMode = env.layoutMode,
            safeDrawingPadding = env.safeDrawingPadding,
            bottomContentPadding = env.dockContentPadding,
            navigationBottom = env.navigationBottom,
            statusBarBottomDp = env.statusBarBottomDp,
            displayCutout = env.displayCutout,
            adaptiveMetrics = env.adaptiveMetrics,
            windowClass = env.windowClass,
            currentSpotlightPage = 0,
            onSpotlightPageChanged = {},
            onOpenOverview = {},
        )
    }
}
