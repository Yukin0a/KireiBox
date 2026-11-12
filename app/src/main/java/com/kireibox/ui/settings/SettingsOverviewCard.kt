package com.kireibox.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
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
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.kireiAurora
import com.kireibox.ui.common.kireiGreeting
import com.kireibox.ui.common.kireiGreetingLine
import com.kireibox.ui.common.kireiReducedMotion
import com.kireibox.ui.common.rememberKireiCountUp
import com.kireibox.ui.common.rememberKireiHaptics
import com.kireibox.ui.library.LibraryOverviewPolicy
import com.kireibox.ui.library.pendingCoverReviewCount
import com.yuki.yukihub.BuildConfig
import kotlinx.coroutines.delay
import java.util.Calendar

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

    val reducedMotion = kireiReducedMotion()
    val auroraColors =
        remember(colors.accent, colors.isDark) {
            // Tile-hue tokens: the accent's own container plus the pink and teal glyph hues.
            // Light: the pastel tile containers at full strength (glyph hues mixed to grey);
            // dark: the glyph hues, dimmed, glowing out of the dark surface.
            if (colors.isDark) {
                listOf(
                    colors.accentContainer,
                    KireiTileColor.PINK.glyph(true).copy(alpha = .5f),
                    KireiTileColor.TEAL.glyph(true).copy(alpha = .45f),
                )
            } else {
                listOf(colors.accentContainer, KireiTileColor.PINK.container(false), KireiTileColor.TEAL.container(false))
            }
        }
    Column(
        Modifier.fillMaxWidth()
            .clip(KireiShapes.lg)
            .background(colors.surface)
            .kireiAurora(auroraColors, reducedMotion)
            .border(KireiElevation.strokeWidth, colors.stroke, KireiShapes.lg)
            .padding(KireiSpacing.sm),
        verticalArrangement = Arrangement.spacedBy(KireiSpacing.xs),
    ) {
        OverviewHeader(colors, reducedMotion)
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

/** Mascot (tap her: she hops and says something), the hour's greeting and the version pill. */
@Composable
private fun OverviewHeader(
    colors: KireiColors,
    reducedMotion: Boolean,
) {
    val haptics = rememberKireiHaptics()
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    // Tapping the mascot makes her hop and say something else; the greeting line comes back after a while.
    var mascotTaps by remember { mutableIntStateOf(0) }
    val mascotHop = remember { Animatable(0f) }
    LaunchedEffect(mascotTaps) {
        if (mascotTaps == 0 || reducedMotion) return@LaunchedEffect
        mascotHop.snapTo(0f)
        mascotHop.animateTo(1f, tween(MASCOT_HOP_MS, easing = LinearEasing))
    }
    LaunchedEffect(mascotTaps) {
        if (mascotTaps == 0) return@LaunchedEffect
        delay(MASCOT_LINE_MS)
        mascotTaps = 0
    }
    val tagline = if (mascotTaps == 0) kireiGreetingLine(hour) else MascotLines[(mascotTaps - 1) % MascotLines.size]
    Row(verticalAlignment = Alignment.CenterVertically) {
        // The brand mark (the launcher tile artwork) instead of a generic settings glyph.
        KireiMascot(
            Modifier.size(OverviewMarkSize)
                .graphicsLayer {
                    val p = mascotHop.value
                    if (p > 0f && p < 1f) {
                        val wave = kotlin.math.sin(p * Math.PI.toFloat() * 3f) * (1f - p)
                        translationY = -kotlin.math.abs(wave) * 10.dp.toPx()
                        rotationZ = wave * 10f
                        val s = 1f + kotlin.math.abs(wave) * .08f
                        scaleX = s
                        scaleY = s
                    }
                }
                .clip(KireiShapes.sm)
                .clickable(role = Role.Button, onClickLabel = "和看板娘打招呼") {
                    haptics.tick()
                    mascotTaps += 1
                },
            contentDescription = null,
        )
        Column(Modifier.padding(start = KireiSpacing.sm).weight(1f)) {
            Text(kireiGreeting(hour), color = colors.text, style = AppleTypography.headlineSmall)
            AnimatedContent(
                targetState = tagline,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                        (fadeIn(tween(220)) + slideInVertically(tween(260)) { it / 2 }) togetherWith
                            (fadeOut(tween(140)) + slideOutVertically(tween(180)) { -it / 2 })
                    }
                },
                label = "overviewTagline",
            ) { line ->
                Text(line, color = colors.secondary, style = AppleTypography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // Version as a small pill: the brand lives in the mascot, the header greets.
        Text(
            "v" + BuildConfig.VERSION_NAME,
            color = colors.accent,
            style = AppleTypography.numericSmall,
            maxLines = 1,
            modifier =
                Modifier.padding(start = KireiSpacing.xs)
                    .background(colors.accentContainer.copy(alpha = .7f), KireiShapes.full)
                    .padding(horizontal = 10.dp, vertical = 4.dp),
        )
    }
}

private val OverviewMarkSize = 44.dp
private const val MASCOT_HOP_MS = 620
private const val MASCOT_LINE_MS = 3_600L

/** What the mascot says when tapped, in turn. */
private val MascotLines =
    listOf(
        "嗨～今天也要元气满满！",
        "新来了 Siglus 和 FVP 两位朋友哦",
        "封面都整理好了吗？",
        "嘿嘿，被你发现了",
        "再点下去要晕啦～",
        "好啦好啦，去玩游戏吧！",
    )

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
    val rawNumber = value.substringBefore(' ')
    val unit = value.substringAfter(' ', missingDelimiterValue = "")
    // Whole numbers count up from zero the first time the card shows.
    val whole = rawNumber.toLongOrNull()
    val counted = rememberKireiCountUp(whole ?: 0L, kireiReducedMotion() || whole == null)
    val number = if (whole != null) counted.toString() else rawNumber
    Column(
        modifier
            .then(if (onClick != null) Modifier.clip(KireiShapes.md).clickable(role = Role.Button, onClick = onClick) else Modifier)
            // One TalkBack stop per tile, label first: "游戏数 3", not "3" then "游戏数".
            .clearAndSetSemantics { contentDescription = "$label $value" }
            // A little translucent, so the aurora behind the card glows through the tiles.
            .background(colors.surfaceRaised.copy(alpha = .78f), KireiShapes.md)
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
