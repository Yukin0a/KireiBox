package com.kireibox.ui.home
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.displayTitle
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.GlassSurface
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonSize
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiGlassRole
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.PlayTriangleButton
import com.kireibox.ui.common.PressScaleBox
import dev.chrisbanes.haze.HazeState

// Home dashboard insight rail and widgets. Every widget is the e1 card: surface + stroke hairline, KireiShapes.lg.

@Composable
internal fun DashboardRecentWidget(
    games: List<Game>,
    showThreeAcross: Boolean,
    constrainToInnerBounds: Boolean,
    compact: Boolean,
    colors: KireiColors,
    haze: HazeState?,
    onOpenLibrary: () -> Unit,
    onOpenGame: (Game) -> Unit,
    onLaunchGame: (Game) -> Unit
) {
    GlassSurface(colors, haze, Modifier.fillMaxSize(), KireiShapes.lg, KireiGlassRole.CONTENT) {
        Column(
            Modifier.fillMaxSize().padding(
                start = KireiSpacing.md,
                top = KireiSpacing.xxs,
                end = KireiSpacing.md,
                bottom = KireiSpacing.xs,
            ),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("最近打开", color = colors.text, style = AppleTypography.headlineSmall, modifier = Modifier.weight(1f), maxLines = 1)
                KireiButton(
                    label = "查看全部",
                    colors = colors,
                    options = KireiButtonOptions(style = KireiButtonStyle.TEXT, size = KireiButtonSize.SMALL),
                    onClick = onOpenLibrary,
                )
            }
            if (games.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                    Text("还没有游玩记录", color = colors.secondary, style = AppleTypography.bodyMedium)
                }
            } else {
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                    val maxItems =
                        when {
                            showThreeAcross -> 3
                            constrainToInnerBounds -> 2
                            else -> 3
                        }
                    val itemCount = RecentGamesRowPolicy.itemCount(maxWidth.value, maxItems)
                    val visibleGames = games.take(itemCount)
                    val cardWidth = RecentGamesRowPolicy.cardWidthDp(maxWidth.value, itemCount)
                    if (constrainToInnerBounds) {
                        // Weighted row: items always divide the real viewport, so every
                        // recent item stays complete and no second card can be clipped.
                        Row(
                            Modifier.fillMaxWidth().fillMaxHeight(),
                            horizontalArrangement = Arrangement.spacedBy(RecentGamesRowPolicy.ITEM_GAP_DP.dp),
                        ) {
                            visibleGames.forEach { game ->
                                Box(Modifier.weight(1f).fillMaxHeight()) {
                                    RecentGamesItem(
                                        game = game,
                                        modifier = Modifier.fillMaxSize(),
                                        compact = compact,
                                        colors = colors,
                                        onOpenGame = onOpenGame,
                                        onLaunchGame = onLaunchGame,
                                    )
                                }
                            }
                        }
                    } else {
                        LazyRow(
                            Modifier.fillMaxSize().clipToBounds(),
                            horizontalArrangement = Arrangement.spacedBy(KireiSpacing.sm),
                            contentPadding =
                                PaddingValues(
                                    end = if (showThreeAcross) 0.dp else KireiSpacing.xl,
                                ),
                            userScrollEnabled = true,
                        ) {
                            items(visibleGames, key = { it.id }) { game ->
                                RecentGamesItem(
                                    game = game,
                                    modifier = Modifier.width(cardWidth.dp).fillMaxHeight(),
                                    compact = compact,
                                    colors = colors,
                                    onOpenGame = onOpenGame,
                                    onLaunchGame = onLaunchGame,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun RecentGamesItem(
    game: Game,
    modifier: Modifier = Modifier,
    compact: Boolean,
    colors: KireiColors,
    onOpenGame: (Game) -> Unit,
    onLaunchGame: (Game) -> Unit,
) {
    PressScaleBox(
        modifier,
        KireiShapes.md,
        { onOpenGame(game) },
        pressedScale = .98f,
    ) {
        Row(
            Modifier.fillMaxSize().background(colors.surfaceRaised).padding(KireiSpacing.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GameCoverArtwork(
                game,
                Modifier.size(if (compact) 42.dp else 52.dp, if (compact) 52.dp else 66.dp),
                ContentScale.Crop,
                KireiShapes.Radius.sm,
            )
            Column(Modifier.weight(1f).padding(horizontal = if (compact) KireiSpacing.xs else KireiSpacing.sm)) {
                Text(
                    game.displayTitle,
                    color = colors.text,
                    style = AppleTypography.bodyLargeEmphasis,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    game.engine?.displayName.orEmpty(),
                    color = colors.secondary,
                    style = AppleTypography.labelLarge,
                    maxLines = 1,
                )
            }
            PlayTriangleButton(colors, "启动 ${game.displayTitle}", 48.dp, onClick = { onLaunchGame(game) })
        }
    }
}
