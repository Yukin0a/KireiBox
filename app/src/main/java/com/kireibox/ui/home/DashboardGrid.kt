package com.kireibox.ui.home
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.DashboardLayout
import com.kireibox.data.DashboardLayouts
import com.kireibox.data.DashboardProfile
import com.kireibox.data.DashboardWidgetSpec
import com.kireibox.data.DashboardWidgetType
import com.kireibox.data.Game
import com.kireibox.data.MotionMode
import com.kireibox.data.SpotlightSelector
import com.kireibox.ui.common.DashboardDensity
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalResolvedMotionMode
import com.kireibox.ui.spotlightProcessSeed
import dev.chrisbanes.haze.HazeState
import java.time.LocalDate

// Dashboard grid and its home widget host.

@Composable
internal fun DashboardGrid(
    layout: DashboardLayout,
    profile: DashboardProfile,
    density: DashboardDensity,
    modifier: Modifier = Modifier,
    content: @Composable (DashboardWidgetSpec) -> Unit
) {
    val placements = remember(layout, profile) { DashboardLayouts.pack(layout, profile) }
    val compactHeight = density == DashboardDensity.COMPACT_HEIGHT
    val horizontalGap = if (compactHeight) 8.dp else 10.dp
    val verticalStep = if (compactHeight) 6.dp else DashboardLayouts.HEIGHT_STEP_DP.dp
    val polished = LocalResolvedMotionMode.current == MotionMode.POLISHED
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val cellWidth = (maxWidth - horizontalGap * (profile.columns - 1)) / profile.columns
        val rows = placements.maxOfOrNull { it.row + it.spec.heightSteps } ?: 0
        val gridHeight by animateDpAsState(verticalStep * rows, if (polished) spring(.82f, Spring.StiffnessMediumLow) else tween(90), label = "dashboardGridHeight")
        Box(Modifier.fillMaxWidth().height(gridHeight)) {
            placements.forEach { placement ->
                key(placement.spec.instanceId) {
                    val spec = placement.spec
                    val animation = if (polished) spring<Dp>(.82f, Spring.StiffnessMediumLow) else tween(90)
                    val x by animateDpAsState((cellWidth + horizontalGap) * placement.column, animation, label = "dashboardX")
                    val y by animateDpAsState(verticalStep * placement.row, animation, label = "dashboardY")
                    val width by animateDpAsState(
                        cellWidth * spec.size.columns + horizontalGap * (spec.size.columns - 1),
                        animation,
                        label = "dashboardWidth"
                    )
                    val height by animateDpAsState(verticalStep * spec.heightSteps, animation, label = "dashboardHeight")
                    Box(Modifier.offset(x, y).size(width, height)) { content(spec) }
                }
            }
        }
    }
}

@Composable
internal fun HomeDashboardWidget(
    spec: DashboardWidgetSpec,
    profile: DashboardProfile,
    games: List<Game>,
    recent: List<Game>,
    colors: KireiColors,
    haze: HazeState?,
    onOpenOverview: () -> Unit,
    onOpenLibrary: () -> Unit,
    onOpenGame: (Game) -> Unit,
    onLaunchGame: (Game) -> Unit,
    onChooseDirectory: () -> Unit,
    onOpenSpotlightEditor: () -> Unit = {},
    spotlightInitialPage: Int = 0,
    onSpotlightPageChanged: (Int) -> Unit = {},
) {
    when (spec.type) {
        DashboardWidgetType.GAME_SPOTLIGHT -> {
            val pages =
                SpotlightSelector.selectPages(
                    spec = spec,
                    games = games,
                    sessionSeed = spotlightProcessSeed,
                    epochDay = LocalDate.now().toEpochDay(),
                )
            if (pages.isNotEmpty()) {
                HomeSpotlight(
                    pages = pages,
                    colors = colors,
                    modifier = Modifier.fillMaxSize(),
                    onOpen = onOpenGame,
                    onLaunch = onLaunchGame,
                    initialPage = spotlightInitialPage,
                    onPageChanged = onSpotlightPageChanged,
                )
            } else {
                HomeEmptySpotlight(
                    colors = colors,
                    emptyState =
                        ImmersiveGalleryEditorPolicy.emptyState(
                            games = games,
                            mode = spec.spotlightSelectionMode,
                            manualIds = spec.spotlightGameIds,
                            source = spec.spotlightSource,
                        ),
                    onChooseDirectory = onChooseDirectory,
                    onOpenSpotlightEditor = onOpenSpotlightEditor,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        DashboardWidgetType.LIBRARY_OVERVIEW ->
            HomeInsightRail(
                gameCount = games.size,
                favoriteCount = games.count { it.favorite },
                playTime = games.sumOf { it.totalPlayTime },
                colors = colors,
                modifier = Modifier.fillMaxSize(),
                onOpenLibrary = onOpenOverview
            )
        DashboardWidgetType.RECENT_GAMES ->
            DashboardRecentWidget(
                games = recent.take(3),
                showThreeAcross = profile == DashboardProfile.WIDE && spec.size.columns == 4,
                constrainToInnerBounds = false,
                compact = spec.size.columns == 1,
                colors = colors,
                haze = haze,
                onOpenLibrary = onOpenLibrary,
                onOpenGame = onOpenGame,
                onLaunchGame = onLaunchGame
            )
    }
}
