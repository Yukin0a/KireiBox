package com.kireibox.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ViewCarousel
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.ImmersiveGallerySettings
import com.kireibox.data.ImmersiveGallerySettingsPolicy
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiListGroup
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.home.ImmersiveGalleryConfigSheet
import com.kireibox.ui.library.LibraryOverviewPolicy
import com.kireibox.ui.library.LibraryOverviewSort

// 首页 → 展示内容 (r4 S1): which games the immersive gallery shows, summarized as one plain sentence
// and edited in the same 「编辑沉浸式展示图」 sheet the immersive home opens (HomeContentSettingsPanel),
// plus 显示游玩时长. The rest of the 首页 page is InterfaceSettings and ImmersiveVisualSettingsPanel.

/** Footer under 首页样式 in components mode: that layout is edited on the home itself (编辑首页). */
internal fun homeStyleFooter(mode: HomePresentationMode): String? = if (mode == HomePresentationMode.COMPONENTS) "在首页菜单的「编辑首页」调整布局。" else null

/** The immersive gallery selection as the settings page reads it from the UI state. */
internal fun KireiUiState.immersiveGallerySelection(): ImmersiveGallerySettings =
    ImmersiveGallerySettings(
        selectionMode = immersiveGalleryMode,
        manualIds = immersiveGalleryIds,
        source = immersiveGallerySource,
        strategy = immersiveGalleryStrategy,
        count = immersiveGalleryCount,
    )

/**
 * One sentence for the 展示内容 row: 「最近打开的 5 个游戏」, 「从收藏中随机 3 个，每天更换」,
 * 「手动挑选的 2 个游戏」… — the same choices the editor sheet offers, in plain words.
 */
internal fun homeContentSummary(settings: ImmersiveGallerySettings): String {
    if (settings.selectionMode == SpotlightSelectionMode.MANUAL) {
        val picked = settings.manualIds.distinct().size
        return if (picked == 0) "手动挑选，还没有选择游戏" else "手动挑选的 $picked 个游戏"
    }
    val count = ImmersiveGallerySettingsPolicy.normalizeCount(settings.count)
    if (count == ImmersiveGallerySettings.ALL_COUNT) {
        return when (settings.strategy) {
            SpotlightStrategy.FIRST ->
                when (settings.source) {
                    SpotlightSource.FAVORITES -> "全部收藏，最近玩过的在前"
                    SpotlightSource.ALL -> "游戏库中的全部游戏，最近玩过的在前"
                    SpotlightSource.RECENT, SpotlightSource.FIXED -> "全部玩过的游戏，按最后游玩时间排列"
                }
            SpotlightStrategy.RANDOM_EACH_LAUNCH -> "${poolName(settings.source)}全部随机排列，每次启动更换"
            SpotlightStrategy.DAILY_RANDOM -> "${poolName(settings.source)}全部随机排列，每天更换"
        }
    }
    val pool =
        when (settings.source) {
            SpotlightSource.FAVORITES -> "收藏"
            SpotlightSource.ALL -> "全部游戏"
            SpotlightSource.RECENT, SpotlightSource.FIXED -> "最近打开"
        }
    return when (settings.strategy) {
        SpotlightStrategy.FIRST ->
            when (settings.source) {
                SpotlightSource.FAVORITES -> "收藏中的前 $count 个游戏"
                SpotlightSource.ALL -> "游戏库中的前 $count 个游戏"
                SpotlightSource.RECENT, SpotlightSource.FIXED -> "最近打开的 $count 个游戏"
            }
        SpotlightStrategy.RANDOM_EACH_LAUNCH -> "从${pool}中随机 $count 个，每次启动更换"
        SpotlightStrategy.DAILY_RANDOM -> "从${pool}中随机 $count 个，每天更换"
    }
}

private fun poolName(source: SpotlightSource): String =
    when (source) {
        SpotlightSource.FAVORITES -> "收藏"
        SpotlightSource.ALL -> "游戏库"
        SpotlightSource.RECENT, SpotlightSource.FIXED -> "最近打开的游戏"
    }

/** 展示内容: the selection summary (opens the shared editor sheet) and 显示游玩时长. */
@Composable
internal fun HomeContentSettingsGroup(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    val selection = state.immersiveGallerySelection()
    KireiListGroup(colors, SettingsGroupSpacing, title = "展示内容") {
        item {
            KireiListRow(
                KireiListRowSpec(
                    title = "展示的游戏",
                    subtitle = homeContentSummary(selection),
                    icon = Icons.Rounded.ViewCarousel,
                    tile = KireiTileColor.PURPLE,
                    trailing = KireiRowTrailing.Chevron,
                ),
                colors,
                onClick = { editing = true },
            )
        }
        item {
            KireiListRow(
                KireiListRowSpec(
                    title = "显示游玩时长",
                    reserveIconSpace = true,
                    trailing = KireiRowTrailing.Toggle(state.settings?.immersivePlayTimeVisible != false, viewModel.settings::setImmersivePlayTimeVisible),
                ),
                colors,
            )
        }
    }
    if (editing) {
        // The immersive home's own editor (same games order, same writes), so both entries agree.
        ImmersiveGalleryConfigSheet(
            games = LibraryOverviewPolicy.sorted(state.games, LibraryOverviewSort.RECENT),
            mode = selection.selectionMode,
            manualIds = selection.manualIds,
            source = selection.source,
            strategy = selection.strategy,
            count = selection.count,
            colors = colors,
            onDismiss = { editing = false },
            onMode = viewModel.settings::setImmersiveGalleryMode,
            onManualIds = viewModel.settings::setImmersiveGalleryIds,
            onSource = viewModel.settings::setImmersiveGallerySource,
            onStrategy = viewModel.settings::setImmersiveGalleryStrategy,
            onCount = viewModel.settings::setImmersiveGalleryCount,
        )
    }
}
