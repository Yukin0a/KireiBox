package com.kireibox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.displayTitle
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.GlassSurface
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTokens
import com.kireibox.ui.common.PlayTriangleButton
import com.kireibox.ui.common.PressScaleBox

@Composable
internal fun SpotlightPage(
    game: Game,
    colors: KireiColors,
    onOpen: () -> Unit,
    onLaunch: () -> Unit,
) {
    PressScaleBox(Modifier.fillMaxSize(), KireiShapes.lg, onOpen, pressedScale = .985f) {
        BoxWithConstraints(Modifier.fillMaxSize().background(colors.surface)) {
            val narrow = maxWidth < 240.dp
            val compactHeight = maxHeight < 216.dp
            val inset =
                if (narrow) {
                    16.dp
                } else if (compactHeight) {
                    20.dp
                } else {
                    28.dp
                }
            val playSize = SharedControlSizePolicy.playSizeDp(maxWidth.value, maxHeight.value).dp
            val ink = KireiTokens.OnImage.ink
            val scrim = KireiTokens.Immersive.DarkBase
            GameCoverArtwork(
                game,
                Modifier.fillMaxSize(),
                ContentScale.Crop,
                role = CoverImageRole.HERO,
            )
            Box(
                Modifier.fillMaxSize().background(
                    Brush.verticalGradient(
                        listOf(scrim.copy(alpha = .04f), scrim.copy(alpha = .18f), scrim.copy(alpha = .91f))
                    )
                )
            )
            Column(
                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                    .padding(start = inset, top = inset, end = inset + playSize + 12.dp, bottom = inset)
            ) {
                Text(game.engine?.displayName ?: "游戏", color = ink.copy(alpha = .78f), style = AppleTypography.bodySmall)
                Text(
                    game.displayTitle,
                    color = ink,
                    style = if (narrow || compactHeight) AppleTypography.headlineSmall else AppleTypography.headlineMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = KireiSpacing.xxs)
                )
            }
            Box(Modifier.align(Alignment.BottomEnd).padding(inset)) {
                PlayTriangleButton(
                    colors = colors,
                    description = "启动 ${game.displayTitle}",
                    size = playSize,
                    onClick = onLaunch
                )
            }
        }
    }
}

@Composable
internal fun HomeEmptySpotlight(
    colors: KireiColors,
    emptyState: ImmersiveGalleryEmptyState,
    onChooseDirectory: () -> Unit,
    onOpenSpotlightEditor: () -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth().height(310.dp)
) {
    GlassSurface(colors, null, modifier, KireiShapes.lg) {
        Column(Modifier.fillMaxSize().padding(KireiSpacing.xl), verticalArrangement = Arrangement.Center) {
            when (emptyState) {
                ImmersiveGalleryEmptyState.BUILD_LIBRARY -> {
                    Icon(Icons.Rounded.CollectionsBookmark, null, tint = colors.accent, modifier = Modifier.size(48.dp))
                    Text("开始建立游戏库", color = colors.text, style = AppleTypography.headlineSmall, modifier = Modifier.padding(top = KireiSpacing.md))
                    Text(
                        "选择目录后，YukiHub 会识别 KRKR、ONS、Tyrano、Artemis、Siglus 与 FVP。",
                        color = colors.secondary,
                        style = AppleTypography.bodyMedium,
                        modifier = Modifier.padding(top = KireiSpacing.xs),
                    )
                    KireiButton(
                        label = "选择游戏目录",
                        colors = colors,
                        modifier = Modifier.padding(top = KireiSpacing.lg),
                        onClick = onChooseDirectory,
                    )
                }
                ImmersiveGalleryEmptyState.SELECT_GAMES -> {
                    Icon(Icons.Rounded.Edit, null, tint = colors.accent, modifier = Modifier.size(48.dp))
                    Text("请选择游戏", color = colors.text, style = AppleTypography.headlineSmall, modifier = Modifier.padding(top = KireiSpacing.md))
                    Text("在设置中选择要展示的游戏。", color = colors.secondary, style = AppleTypography.bodyMedium, modifier = Modifier.padding(top = KireiSpacing.xs))
                    KireiButton(
                        label = "打开设置",
                        colors = colors,
                        modifier = Modifier.padding(top = KireiSpacing.lg),
                        onClick = onOpenSpotlightEditor,
                    )
                }
                ImmersiveGalleryEmptyState.NO_PLAY_HISTORY -> {
                    Text("暂无游玩记录", color = colors.text, style = AppleTypography.headlineSmall)
                    Text("游玩任意游戏后，这里会显示最近游玩。", color = colors.secondary, style = AppleTypography.bodyMedium, modifier = Modifier.padding(top = KireiSpacing.xs))
                }
                ImmersiveGalleryEmptyState.NO_FAVORITES -> {
                    Text("暂无收藏", color = colors.text, style = AppleTypography.headlineSmall)
                }
            }
        }
    }
}
