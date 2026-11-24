package com.kireibox.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import com.kireibox.data.EngineType
import com.kireibox.data.MotionMode
import com.kireibox.ui.KireiActions
import com.kireibox.ui.KireiBackPolicy
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.AdaptiveUiMetrics
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiLayoutMode
import com.kireibox.ui.common.LocalResolvedMotionMode
import dev.chrisbanes.haze.HazeState

// Settings navigation: the root page, every sub-page and the transition between them. Each page
// keeps its own saveable state (scroll position, expanded lists) while the user moves around.

// The shell hands every settings page the same window metrics plus the 游玩记录 opener.
@Suppress("LongParameterList")
@Composable
internal fun SettingsPage(
    state: KireiUiState,
    colors: KireiColors,
    haze: HazeState?,
    viewModel: KireiViewModel,
    actions: KireiActions,
    layoutMode: KireiLayoutMode,
    safeDrawingPadding: PaddingValues,
    bottomContentPadding: Dp,
    adaptiveMetrics: AdaptiveUiMetrics,
    onOpenPlayTimeOverview: () -> Unit = {},
) {
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val stateHolder = rememberSaveableStateHolder()
    val reveal = remember { SettingsRevealState() }
    val context = SettingsPageContext(state, colors, haze, viewModel, actions, adaptiveMetrics, reveal, onOpenPlayTimeOverview)
    AnimatedContent(
        targetState = state.settingsPage,
        transitionSpec = {
            if (reducedMotion) {
                fadeIn(tween(120)) togetherWith fadeOut(tween(100))
            } else {
                val direction =
                    if (
                        KireiBackPolicy.settingsDepth(targetState) >= KireiBackPolicy.settingsDepth(initialState)
                    ) {
                        1
                    } else {
                        -1
                    }
                // The new page glides in over the old one, which fades out under it: same background, no flash.
                ContentTransform(
                    targetContentEnter =
                        fadeIn(tween(180)) +
                            slideInHorizontally(spring(dampingRatio = .9f, stiffness = 380f, visibilityThreshold = IntOffset.VisibilityThreshold)) { width ->
                                direction * (width / 8)
                            },
                    initialContentExit = fadeOut(tween(90)),
                    targetContentZIndex = 1f,
                )
            }
        },
        label = "settingsNavigation",
    ) { page ->
        stateHolder.SaveableStateProvider(page.name) {
            if (page == KireiSettingsPage.ROOT) {
                SettingsRootPage(context)
            } else {
                SettingsSubPage(page, context)
            }
        }
    }
}

/** Every sub-page: the large-title scaffold with a back button, then the page's own groups. */
@Suppress("CyclomaticComplexMethod") // one branch per page: the exhaustive dispatch is the point
@Composable
internal fun SettingsSubPage(
    page: KireiSettingsPage,
    context: SettingsPageContext,
) {
    val state = context.state
    val colors = context.colors
    val viewModel = context.viewModel
    val actions = context.actions
    val scroll = rememberScrollState()
    SettingsPageScaffold(SettingsHeaderSpec(settingsPageTitle(page), onBack = viewModel.navigation::navigateUpSettings), context, scroll) {
        when (page) {
            KireiSettingsPage.APPEARANCE -> AppearanceSettings(state, colors, viewModel)
            KireiSettingsPage.ENGINES -> EngineHubSettings(colors, viewModel)
            KireiSettingsPage.KRKR -> KrkrSettings(state, colors, viewModel, actions)
            KireiSettingsPage.ONS -> OnsSettingsPage(colors)
            KireiSettingsPage.ARTEMIS -> ArtemisSettingsPage(state, colors, viewModel)
            KireiSettingsPage.TYRANO -> TyranoSettingsPage(state, colors, viewModel)
            KireiSettingsPage.SIGLUS -> VnEngineSettingsPage(EngineType.SIGLUS, colors)
            KireiSettingsPage.FVP -> VnEngineSettingsPage(EngineType.FVP, colors)
            KireiSettingsPage.REALLIVE -> FramebufferEngineSettingsPage(EngineType.REALLIVE, colors)
            KireiSettingsPage.AVG32 -> FramebufferEngineSettingsPage(EngineType.AVG32, colors)
            KireiSettingsPage.UK2 -> FramebufferEngineSettingsPage(EngineType.UK2, colors)
            KireiSettingsPage.WINLATOR -> WinlatorSettingsPage(colors, viewModel)
            KireiSettingsPage.COVERS -> CoverSettings(context, scroll)
            KireiSettingsPage.COVER_ACCOUNTS -> CoverAccountSettings(state, colors, viewModel)
            KireiSettingsPage.LIBRARY -> LibrarySettings(state, colors, viewModel, actions)
            KireiSettingsPage.ABOUT -> AboutSettings(state, colors, viewModel, actions)
            KireiSettingsPage.ROOT -> Unit
        }
    }
}

@Suppress("CyclomaticComplexMethod") // one title per page
internal fun settingsPageTitle(page: KireiSettingsPage): String =
    when (page) {
        KireiSettingsPage.ROOT -> "设置"
        KireiSettingsPage.APPEARANCE -> "外观"
        KireiSettingsPage.LIBRARY -> "游戏目录与权限"
        KireiSettingsPage.COVERS -> "封面"
        KireiSettingsPage.COVER_ACCOUNTS -> "封面来源账号"
        KireiSettingsPage.ENGINES -> "全局引擎设置"
        KireiSettingsPage.KRKR -> "KRKR 引擎设置"
        KireiSettingsPage.ONS -> "ONS 引擎设置"
        KireiSettingsPage.ARTEMIS -> "Artemis 引擎设置"
        KireiSettingsPage.TYRANO -> "Tyrano 引擎设置"
        KireiSettingsPage.SIGLUS -> "Siglus 引擎设置"
        KireiSettingsPage.FVP -> "FVP 引擎设置"
        KireiSettingsPage.REALLIVE -> "RealLive 引擎设置"
        KireiSettingsPage.AVG32 -> "AVG32 引擎设置"
        KireiSettingsPage.UK2 -> "UK2 引擎设置"
        KireiSettingsPage.WINLATOR -> "Winlator 引擎设置"
        KireiSettingsPage.ABOUT -> "关于"
    }
