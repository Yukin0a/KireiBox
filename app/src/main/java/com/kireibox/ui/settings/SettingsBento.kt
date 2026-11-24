@file:Suppress("MatchingDeclarationName")

package com.kireibox.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.EngineType
import com.kireibox.data.UpdateUiState
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiBadge
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiPressPoint
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.kireiApplyTilt
import com.kireibox.ui.common.kireiDrawPressGlint
import com.kireibox.ui.common.kireiReducedMotion
import com.kireibox.ui.common.kireiTrackPress
import com.kireibox.ui.common.rememberPressProgress
import com.kireibox.ui.home.HomeOrientation
import com.kireibox.ui.library.libraryEngineIcon
import com.yuki.yukihub.BuildConfig

// Settings root as a bento board: every category is a tile you can press (it leans toward the
// finger and catches a glint), with its glyph as a large watermark cropped by the corner and the
// live state of that area on its face. Landscape: two rows of three. Portrait: pairs, the engines
// tile across the width, and 检查更新 as a slim bar at the bottom.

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
            if (attention > 0) "$attention 个封面待处理" else "封面与来源账号",
            KireiTileColor.TEAL,
            badgeCount = attention,
        )
    val engines = BentoTileSpec(KireiSettingsPage.ENGINES, Icons.Rounded.Gamepad, "全局引擎设置", "${engineSettingsCount()} 种引擎", KireiTileColor.ORANGE)
    val library = BentoTileSpec(KireiSettingsPage.LIBRARY, Icons.Rounded.Folder, "游戏目录与权限", "扫描目录 · 访问授权", KireiTileColor.GREEN)
    val about = BentoTileSpec(KireiSettingsPage.ABOUT, Icons.Rounded.Info, "关于 KireiBox", "v${BuildConfig.VERSION_NAME}", KireiTileColor.GRAY)
    val checkUpdate =
        BentoTileSpec(
            null,
            Icons.Rounded.Update,
            "检查更新",
            "正在检查…".takeIf { update is UpdateUiState.Checking },
            KireiTileColor.INDIGO,
        )
    val landscape = rows.orientation == HomeOrientation.LANDSCAPE
    val height = if (landscape) LandscapeTileHeight else PortraitTileHeight
    val onUpdate = { viewModel.updates.checkForUpdates(manual = true) }
    val tile: @Composable RowScope.(BentoTileSpec, Float, Dp, (@Composable BoxScope.() -> Unit)?) -> Unit = { spec, weight, h, extra ->
        BentoTile(
            spec,
            rows,
            Modifier.weight(weight).height(h),
            onClick = if (spec.page == null) onUpdate else ({ rows.open(spec.page) }),
            slim = h < height,
            extra = extra,
        )
    }
    val engineStrip: @Composable BoxScope.() -> Unit = { EngineStrip(rows.colors) }
    Column(verticalArrangement = Arrangement.spacedBy(BentoGap)) {
        if (landscape) {
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                tile(appearance, 1f, height, null)
                tile(covers, 1f, height, null)
                tile(engines, 1.5f, height, engineStrip)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                tile(library, 1.5f, height, null)
                tile(about, 1f, height, null)
                tile(checkUpdate, 1f, height, null)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                tile(appearance, 1f, height, null)
                tile(covers, 1f, height, null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) { tile(engines, 1f, height, engineStrip) }
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) {
                tile(library, 1f, height, null)
                tile(about, 1f, height, null)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(BentoGap)) { tile(checkUpdate, 1f, SlimTileHeight, null) }
        }
    }
}

@Composable
private fun BentoTile(
    spec: BentoTileSpec,
    rows: SettingsCategoryRowContext,
    modifier: Modifier,
    onClick: () -> Unit,
    slim: Boolean,
    extra: (@Composable BoxScope.() -> Unit)?,
) {
    val colors = rows.colors
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressProgress(interaction)
    val point = remember { KireiPressPoint() }
    val reduced = kireiReducedMotion()
    val glyph = spec.tile.glyph(colors.isDark)
    Box(
        modifier
            .then(spec.page?.let { Modifier.focusRequester(rows.focusRequesters.getValue(it)) } ?: Modifier)
            .graphicsLayer {
                if (!reduced) kireiApplyTilt(point, press, degrees = 5f)
                val s = 1f - .02f * press
                scaleX = s
                scaleY = s
            }
            .clip(KireiShapes.lg)
            .background(colors.surface)
            .border(KireiElevation.strokeWidth, colors.stroke, KireiShapes.lg)
            .then(if (reduced) Modifier else Modifier.kireiTrackPress(point))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClick = onClick)
            .drawWithContent {
                drawContent()
                if (!reduced) kireiDrawPressGlint(point, press)
            },
    ) {
        // The category glyph, large and cropped by the corner: the tile's texture.
        val mark = if (slim) SlimWatermarkSize else WatermarkSize
        Icon(
            spec.icon,
            contentDescription = null,
            tint = glyph.copy(alpha = if (colors.isDark) .14f else .12f),
            modifier =
                Modifier.align(Alignment.BottomEnd).size(mark).graphicsLayer {
                    translationX = mark.toPx() * .22f
                    translationY = mark.toPx() * .2f
                    rotationZ = -14f
                },
        )
        if (slim) {
            // A slim bar: icon, title and caption on one line.
            Row(Modifier.fillMaxSize().padding(horizontal = KireiSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
                TileIcon(spec, colors)
                Column(Modifier.padding(start = KireiSpacing.sm).weight(1f)) {
                    Text(spec.title, color = colors.text, style = AppleTypography.bodyLargeEmphasis, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    spec.caption?.let {
                        Text(it, color = colors.secondary, style = AppleTypography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (spec.badgeCount > 0) KireiBadge(spec.badgeCount.toString(), colors)
            }
        } else {
            Column(Modifier.fillMaxSize().padding(KireiSpacing.sm)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TileIcon(spec, colors)
                    Spacer(Modifier.weight(1f))
                    if (spec.badgeCount > 0) KireiBadge(spec.badgeCount.toString(), colors)
                }
                Spacer(Modifier.weight(1f))
                Text(spec.title, color = colors.text, style = AppleTypography.headlineSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                spec.caption?.let {
                    Text(it, color = colors.secondary, style = AppleTypography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        extra?.invoke(this)
    }
}

@Composable
private fun TileIcon(
    spec: BentoTileSpec,
    colors: KireiColors,
) {
    Box(
        Modifier.size(TileIconSize).background(spec.tile.container(colors.isDark), KireiShapes.sm),
        contentAlignment = Alignment.Center,
    ) { Icon(spec.icon, null, tint = spec.tile.glyph(colors.isDark), modifier = Modifier.size(22.dp)) }
}

/** The engines tile shows the whole line-up as a strip of glyphs. */
@Composable
private fun BoxScope.EngineStrip(colors: KireiColors) {
    Row(
        Modifier.align(Alignment.TopEnd).padding(top = KireiSpacing.sm, end = KireiSpacing.sm),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        StripEngines.forEach { engine ->
            Box(
                Modifier.size(26.dp).clip(KireiShapes.full).background(colors.surfaceRaised),
                contentAlignment = Alignment.Center,
            ) { Icon(libraryEngineIcon(engine), null, tint = colors.secondary, modifier = Modifier.size(16.dp)) }
        }
    }
}

private val StripEngines =
    listOf(EngineType.KIRIKIRI, EngineType.ONS, EngineType.ARTEMIS, EngineType.TYRANO, EngineType.SIGLUS, EngineType.FVP)

private val BentoGap: Dp = 12.dp
private val LandscapeTileHeight: Dp = 108.dp
private val PortraitTileHeight: Dp = 124.dp
private val SlimTileHeight: Dp = 68.dp
private val TileIconSize: Dp = 40.dp
private val WatermarkSize: Dp = 104.dp
private val SlimWatermarkSize: Dp = 76.dp
