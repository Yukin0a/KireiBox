package com.kireibox.ui.library

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.HeartBroken
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.RemoveCircleOutline
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiEmptyState
import com.kireibox.ui.common.KireiEmptyStateSpec
import com.kireibox.ui.common.KireiMascot
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.LocalKireiEntranceClock
import com.kireibox.ui.common.kireiEntrance
import com.kireibox.ui.common.rememberKireiEntranceClock
import com.kireibox.ui.home.HomeOrientation
import com.kireibox.ui.interaction.KireiPeekAction
import com.kireibox.ui.interaction.LocalKireiLaunch

@Composable
internal fun LibraryGameGrid(
    layout: LibraryGridLayoutSpec,
    model: LibraryGridModel,
    actions: LibraryGridActions,
) {
    val grouped =
        model.appearance.editMode &&
            model.reorder.customReorderEnabled &&
            (model.reorder.manualSort || model.reorder.customDraft != null)
    val bottomContentPadding = layout.bottomContentPadding
    // Cards cascade in when the library opens; ones scrolled into view later just settle.
    val entranceClock = rememberKireiEntranceClock()
    CompositionLocalProvider(LocalKireiEntranceClock provides entranceClock) {
        LazyVerticalGrid(
            columns = layout.gridColumns,
            state = layout.gridState,
            modifier = layout.modifier,
            contentPadding =
                PaddingValues.Absolute(
                    left = layout.contentLeft,
                    top = layout.contentTopDp.dp,
                    right = layout.contentRight,
                    bottom =
                        maxOf(
                            bottomContentPadding.value,
                            LibraryCardLayoutPolicy.MIN_DOCK_CLEARANCE_DP,
                        ).dp,
                ),
            horizontalArrangement = Arrangement.spacedBy(layout.adaptiveMetrics.gridSpacingDp.dp),
            verticalArrangement = Arrangement.spacedBy(layout.adaptiveMetrics.gridSpacingDp.dp),
        ) {
            layout.header?.let { header ->
                item(key = LIBRARY_HEADER_KEY, span = { GridItemSpan(maxLineSpan) }) { header() }
            }
            libraryEmptyStateItem(model.visible, model.emptyState, model.appearance.colors, compact = layout.adaptiveMetrics.orientation == HomeOrientation.LANDSCAPE)
            libraryReorderHintItem(model.reorder.customDraft, model.appearance.colors)
            libraryGridSections(model, actions, grouped)
        }
    }
}

private const val LIBRARY_HEADER_KEY = "library-header"

private fun LazyGridScope.libraryEmptyStateItem(
    visible: List<Game>,
    emptyState: LibraryEmptyStateModel?,
    colors: KireiColors,
    compact: Boolean,
) {
    // Landscape is short: a smaller mascot and no extra top space keep the button above the Dock.
    val mascotSize = if (compact) LibraryEmptyMascotCompactSize else LibraryEmptyMascotSize
    if (visible.isEmpty() && emptyState != null) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            KireiEmptyState(
                spec =
                    KireiEmptyStateSpec(
                        title = emptyState.title,
                        message = emptyState.message,
                        actionLabel = emptyState.actionLabel,
                    ),
                colors = colors,
                modifier = Modifier.fillMaxWidth().padding(top = if (compact) 0.dp else KireiSpacing.lg),
                onAction = emptyState.onAction,
                illustration =
                    if (emptyState.showMascot) {
                        { KireiMascot(Modifier.size(mascotSize).clip(KireiShapes.lg), contentDescription = null) }
                    } else {
                        null
                    },
            )
        }
    }
}

private val LibraryEmptyMascotSize = 112.dp
private val LibraryEmptyMascotCompactSize = 64.dp

private fun LazyGridScope.libraryReorderHintItem(
    customDraft: ManualOrderSelectionDraft?,
    colors: KireiColors,
) {
    if (customDraft != null) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text(
                "依次点按卡片，设置 1、2、3… 顺序",
                color = colors.accent,
                style = AppleTypography.bodySmall,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

private fun LazyGridScope.libraryGridSections(
    model: LibraryGridModel,
    actions: LibraryGridActions,
    grouped: Boolean,
) {
    val appearance = model.appearance
    val reorder = model.reorder
    val favorites = if (grouped) model.visible.filter(Game::favorite) else model.visible
    if (grouped && favorites.isNotEmpty()) {
        librarySectionHeader(
            title =
                if (reorder.customDraft == null) {
                    "收藏"
                } else {
                    "收藏 · 已选 ${selectedCount(reorder, true, model.visible)}/${favorites.size}"
                },
            colors = appearance.colors,
        )
    }
    libraryGameCards(favorites, appearance, reorder, actions)
    if (grouped) {
        val others = model.visible.filterNot(Game::favorite)
        if (others.isNotEmpty()) {
            librarySectionHeader(
                title =
                    if (reorder.customDraft == null) {
                        "其他游戏"
                    } else {
                        "其他游戏 · 已选 ${selectedCount(reorder, false, model.visible)}/${others.size}"
                    },
                colors = appearance.colors,
            )
            libraryGameCards(others, appearance, reorder, actions)
        }
    }
}

private fun selectedCount(
    reorder: LibraryGridReorderSpec,
    favorite: Boolean,
    visible: List<Game>,
): Int = ManualOrderSelectionPolicy.selectedCount(reorder.customDraft, favorite, visible)

private fun LazyGridScope.librarySectionHeader(
    title: String,
    colors: KireiColors,
) {
    item(span = { GridItemSpan(maxLineSpan) }) {
        Text(title, color = colors.secondary, style = AppleTypography.bodySmall)
    }
}

private fun LazyGridScope.libraryGameCards(
    games: List<Game>,
    appearance: LibraryGridAppearanceSpec,
    reorder: LibraryGridReorderSpec,
    actions: LibraryGridActions,
) {
    itemsIndexed(games, key = { _, game -> game.id }) { index, game ->
        LibraryGridCard(game, index, appearance, reorder, actions)
    }
}

@Composable
private fun LazyGridItemScope.LibraryGridCard(
    game: Game,
    index: Int,
    appearance: LibraryGridAppearanceSpec,
    reorder: LibraryGridReorderSpec,
    actions: LibraryGridActions,
) {
    val launch = LocalKireiLaunch.current
    GameCard(
        game = game,
        colors = appearance.colors,
        modifier =
            libraryCardAnimation(appearance.polishedMotion)
                .kireiEntrance(index, LocalKireiEntranceClock.current, appearance.reducedMotion),
        editMode = appearance.editMode,
        removing = appearance.removingGameId == game.id,
        reducedMotion = appearance.reducedMotion,
        compact = appearance.compactCards,
        onOpen = { actions.viewModel.navigation.selectedGame(game) },
        customOrderPosition = reorder.customPositions[game.id],
        customSelectionActive = reorder.customDraft != null,
        onLongClick = { actions.onEditModeChange(true) },
        onEditClick = { actions.onCustomToggle(game) },
        onRemove = { actions.onRequestRemove(game) },
        peekActions = { libraryPeekActions(game, actions, launch) },
    )
}

/** The fan around a lifted library card; 开始游戏 sits in the middle, nearest the thumb. */
private fun libraryPeekActions(
    game: Game,
    actions: LibraryGridActions,
    launch: (Game) -> Unit,
): List<KireiPeekAction> =
    listOf(
        KireiPeekAction(
            if (game.favorite) "取消收藏" else "收藏",
            if (game.favorite) Icons.Rounded.HeartBroken else Icons.Rounded.Favorite,
            KireiTileColor.PINK,
        ) { actions.viewModel.mutations.toggleFavorite(game) },
        KireiPeekAction("详情", Icons.Rounded.Info, KireiTileColor.BLUE) { actions.viewModel.navigation.selectedGame(game) },
        KireiPeekAction("开始游戏", Icons.Rounded.PlayArrow, KireiTileColor.INDIGO) { launch(game) },
        KireiPeekAction("整理", Icons.Rounded.Edit, KireiTileColor.ORANGE) { actions.onEditModeChange(true) },
        KireiPeekAction("移出", Icons.Rounded.RemoveCircleOutline, KireiTileColor.RED) { actions.onRequestRemove(game) },
    )

private fun LazyGridItemScope.libraryCardAnimation(polishedMotion: Boolean): Modifier =
    if (polishedMotion) {
        Modifier.animateItem(
            fadeInSpec = tween(180),
            placementSpec =
                spring(
                    dampingRatio = .82f,
                    stiffness = Spring.StiffnessMediumLow,
                ),
            fadeOutSpec = tween(160),
        )
    } else {
        Modifier.animateItem(
            fadeInSpec = tween(100),
            placementSpec = tween(1),
            fadeOutSpec = tween(100),
        )
    }
