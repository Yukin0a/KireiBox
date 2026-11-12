@file:Suppress("MatchingDeclarationName")

package com.kireibox.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Update
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.UpdateUiState
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiBadge
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.rememberPressProgress
import com.kireibox.ui.home.HomeOrientation
import com.yuki.yukihub.BuildConfig

// Settings root as a compact bento board: each category is a small tile with its icon, name and
// the live state of that area. Landscape lays three tiles a row, portrait two.

/** One bento tile: the category page it opens, or a command ([page] null). */
internal data class BentoTileSpec(
    val page: KireiSettingsPage?,
    val icon: ImageVector,
    val title: String,
    val caption: String?,
    val tile: KireiTileColor,
    val badgeCount: Int = 0,
)

@Composable
internal fun SettingsBentoBoard(
    state: KireiUiState,
    viewModel: KireiViewModel,
    rows: SettingsCategoryRowContext,
) {
    val attention = state.coverAttentionCount
    val update = state.updateState
    val appearance = BentoTileSpec(KireiSettingsPage.APPEARANCE, Icons.Rounded.Palette, "外观", state.settings?.themeMode?.displayName, KireiTileColor.PINK)
    val covers =
        BentoTileSpec(
            KireiSettingsPage.COVERS,
            Icons.Rounded.CollectionsBookmark,
            "封面",
            if (attention > 0) "$attention 个封面待处理" else "来源账号与匹配",
            KireiTileColor.TEAL,
            badgeCount = attention,
        )
    val engines = BentoTileSpec(KireiSettingsPage.ENGINES, Icons.Rounded.Gamepad, "引擎", "8 种引擎", KireiTileColor.ORANGE)
    val library = BentoTileSpec(KireiSettingsPage.LIBRARY, Icons.Rounded.Folder, "目录与权限", "扫描与授权", KireiTileColor.GREEN)
    val about = BentoTileSpec(KireiSettingsPage.ABOUT, Icons.Rounded.Info, "关于", "许可与日志", KireiTileColor.GRAY)
    val checkUpdate =
        BentoTileSpec(
            null,
            Icons.Rounded.Update,
            "检查更新",
            if (update is UpdateUiState.Checking) "正在检查…" else BuildConfig.VERSION_NAME,
            KireiTileColor.INDIGO,
        )
    val landscape = rows.orientation == HomeOrientation.LANDSCAPE
    val onUpdate = { viewModel.updates.checkForUpdates(manual = true) }
    val tiles = listOf(appearance, covers, engines, library, about, checkUpdate)
    // Compact tiles in a calm grid: three a row in landscape, two in portrait.
    Column(verticalArrangement = Arrangement.spacedBy(BentoGap)) {
        tiles.chunked(if (landscape) 3 else 2).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                row.forEach { spec ->
                    BentoTile(
                        spec,
                        rows,
                        Modifier.weight(1f).height(TileHeight),
                        onClick = if (spec.page == null) onUpdate else ({ rows.open(spec.page) }),
                    )
                }
            }
        }
    }
}

@Composable
private fun BentoTile(
    spec: BentoTileSpec,
    rows: SettingsCategoryRowContext,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val colors = rows.colors
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressProgress(interaction)
    Row(
        modifier
            .then(spec.page?.let { Modifier.focusRequester(rows.focusRequesters.getValue(it)) } ?: Modifier)
            .graphicsLayer {
                val s = 1f - .03f * press
                scaleX = s
                scaleY = s
            }
            .clip(KireiShapes.lg)
            .background(colors.surface)
            .border(KireiElevation.strokeWidth, colors.stroke, KireiShapes.lg)
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .padding(horizontal = KireiSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(TileIconSize).background(spec.tile.container(colors.isDark), KireiShapes.sm),
            contentAlignment = Alignment.Center,
        ) { Icon(spec.icon, null, tint = spec.tile.glyph(colors.isDark), modifier = Modifier.size(20.dp)) }
        Column(Modifier.weight(1f).padding(start = KireiSpacing.sm)) {
            Text(spec.title, color = colors.text, style = AppleTypography.bodyLargeEmphasis, maxLines = 1, overflow = TextOverflow.Ellipsis)
            spec.caption?.let {
                Text(it, color = colors.secondary, style = AppleTypography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (spec.badgeCount > 0) {
            KireiBadge(spec.badgeCount.toString(), colors, modifier = Modifier.padding(start = KireiSpacing.xs))
        } else if (spec.page != null) {
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = colors.tertiary, modifier = Modifier.size(20.dp))
        }
    }
}

private val BentoGap: Dp = 10.dp
private val TileHeight: Dp = 64.dp
private val TileIconSize: Dp = 36.dp
