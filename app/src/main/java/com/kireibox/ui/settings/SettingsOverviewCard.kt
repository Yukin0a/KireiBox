package com.kireibox.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CollectionsBookmark
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonSize
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiMascot
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.library.LibraryOverviewPolicy
import com.kireibox.ui.library.pendingCoverReviewCount
import com.yuki.yukihub.BuildConfig

/**
 * Root-page summary: the app mark, version, the 游戏时长 / 游戏数 tiles and only what waits for the
 * user (待确认封面, 待确认的时长同步). Sync status and 立即同步 live in the 封面 page's sync section.
 * [compact] (landscape) drops the stat tiles so the first settings groups still clear the dock.
 */
@Composable
internal fun SettingsOverviewCard(
    state: KireiUiState,
    colors: KireiColors,
    compact: Boolean,
    actions: SettingsOverviewActions,
) {
    val visibleGames = state.games.count { !it.hidden }
    val totalPlayTime = state.games.filterNot { it.hidden }.sumOf { it.totalPlayTime }
    val pending = state.pendingCoverReviewCount
    val syncAttention = playtimeAttentionCount(state.playtimeSync)

    Column(
        Modifier.fillMaxWidth()
            .background(colors.surface, KireiShapes.lg)
            .border(KireiElevation.strokeWidth, colors.stroke, KireiShapes.lg)
            .padding(KireiSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(KireiSpacing.xs),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            // The brand mark (the launcher tile artwork) instead of a generic settings glyph.
            KireiMascot(Modifier.size(OverviewMarkSize).clip(KireiShapes.sm), contentDescription = null)
            Column(Modifier.padding(start = KireiSpacing.sm).weight(1f)) {
                Text("KireiBox", color = colors.text, style = AppleTypography.headlineSmall)
                Text(BuildConfig.VERSION_NAME, color = colors.secondary, style = AppleTypography.numericSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (!compact) {
            // Equal-height tiles: the tallest tile sets the row, the others stretch to it.
            Row(
                Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(KireiSpacing.xs),
            ) {
                // 游戏时长 opens the 游玩记录 ranking.
                OverviewStat("游戏时长", LibraryOverviewPolicy.summaryPlayTime(totalPlayTime), colors, Modifier.weight(1f).fillMaxHeight(), actions.onOpenPlayTime)
                OverviewStat("游戏数", visibleGames.toString(), colors, Modifier.weight(1f).fillMaxHeight())
            }
        }
        if (pending > 0) {
            KireiButton(
                label = "查看待确认封面（$pending）",
                colors = colors,
                modifier = Modifier.fillMaxWidth(),
                options =
                    KireiButtonOptions(
                        style = KireiButtonStyle.SECONDARY,
                        size = KireiButtonSize.MEDIUM,
                        icon = Icons.Rounded.CollectionsBookmark,
                    ),
                onClick = actions.onOpenPendingCovers,
            )
        }
        if (syncAttention > 0) {
            KireiButton(
                label = "确认游玩时长同步（$syncAttention）",
                colors = colors,
                modifier = Modifier.fillMaxWidth(),
                options = KireiButtonOptions(style = KireiButtonStyle.SECONDARY, size = KireiButtonSize.MEDIUM, icon = Icons.Rounded.Sync),
                onClick = actions.onOpenSync,
            )
        }
    }
}

private val OverviewMarkSize = 44.dp

/**
 * One stat tile. A unit ("0 分钟") is split off into smaller secondary text on the number's
 * baseline, so CJK glyphs never grow the numeric line box and every tile's number shares one
 * baseline. The label is 12sp (10sp was too small for CJK).
 */
@Composable
private fun OverviewStat(
    label: String,
    value: String,
    colors: KireiColors,
    modifier: Modifier,
    onClick: (() -> Unit)? = null,
) {
    val number = value.substringBefore(' ')
    val unit = value.substringAfter(' ', missingDelimiterValue = "")
    Column(
        modifier
            .then(if (onClick != null) Modifier.clip(KireiShapes.md).clickable(role = Role.Button, onClick = onClick) else Modifier)
            // One TalkBack stop per tile, label first: "游戏数 3", not "3" then "游戏数".
            .clearAndSetSemantics { contentDescription = "$label $value" }
            .background(colors.surfaceRaised, KireiShapes.md)
            .padding(horizontal = KireiSpacing.sm, vertical = KireiSpacing.xs),
    ) {
        // Every value line is exactly the numeric line height, so the labels of 「12 小时」「5」「未同步」
        // share one baseline: CJK font metrics and the baseline-aligned unit would otherwise grow it.
        val numericLine = with(LocalDensity.current) { AppleTypography.numericMedium.lineHeight.toDp() }
        val wordValue = number.none(Char::isDigit)
        Row(Modifier.height(numericLine), verticalAlignment = Alignment.CenterVertically) {
            Text(
                number,
                color = colors.text,
                style = AppleTypography.numericMedium,
                maxLines = 1,
                modifier = if (wordValue) Modifier.wrapContentHeight(unbounded = true) else Modifier.alignByBaseline(),
            )
            if (unit.isNotEmpty()) {
                Text(unit, color = colors.secondary, style = AppleTypography.labelLarge, maxLines = 1, modifier = Modifier.padding(start = KireiSpacing.xxs).alignByBaseline())
            }
        }
        Text(label, color = colors.secondary, style = AppleTypography.labelLarge, maxLines = 1)
    }
}
