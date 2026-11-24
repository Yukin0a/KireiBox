package com.kireibox.ui.library

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.GamePlayState
import com.kireibox.data.playState
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.PlayStateGlyph
import com.kireibox.ui.common.PlayStateLabel
import com.kireibox.ui.home.GameCoverArtwork
import com.kireibox.ui.settings.CloudWorkArtwork

// 游玩记录 page pieces: the total at the top, one row per game with its time spelled out in hours
// and minutes and a bar for its share of the longest one. Tapping a game edits its time.

/**
 * A play time as large numbers with small units ("2 小时 36 分"), or 未游玩. [large] is the page
 * total; rows use the smaller size.
 */
@Composable
internal fun PlayTimeText(
    milliseconds: Long,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    large: Boolean = false,
    numberColor: Color = colors.text,
) {
    val parts = LibraryOverviewPolicy.clockParts(milliseconds)
    if (parts.isEmpty()) {
        Text("未游玩", color = colors.tertiary, style = AppleTypography.bodyMedium, maxLines = 1, modifier = modifier)
        return
    }
    val numberStyle = if (large) AppleTypography.numericLarge else AppleTypography.numericMedium
    val unitSize = if (large) 15.sp else 12.sp
    val text =
        remember(parts, numberColor, colors.secondary, large) {
            buildAnnotatedString {
                parts.forEachIndexed { index, (number, unit) ->
                    if (index > 0) append(" ")
                    withStyle(SpanStyle(color = numberColor)) { append(number) }
                    withStyle(SpanStyle(color = colors.secondary, fontSize = unitSize, fontWeight = FontWeight.Medium)) {
                        append(" ")
                        append(unit)
                    }
                }
            }
        }
    Text(
        text,
        style = numberStyle,
        maxLines = 1,
        modifier = modifier.semantics { contentDescription = parts.joinToString(" ") { "${it.first}${it.second}" } },
    )
}

/** 总时长 and how many games are cleared, above the sort control. */
@Composable
internal fun PlayRecordSummary(
    entries: List<PlayRecordEntry>,
    colors: KireiColors,
    modifier: Modifier = Modifier,
) {
    val total = remember(entries) { entries.sumOf { it.milliseconds.coerceAtLeast(0L) } }
    val cleared = remember(entries) { entries.count { it.game?.playState == GamePlayState.CLEARED } }
    val local = remember(entries) { entries.count { it.game != null } }
    Column(modifier.fillMaxWidth().padding(horizontal = KireiSpacing.xl)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                Text("总时长", color = colors.secondary, style = AppleTypography.labelMedium)
                PlayTimeText(total, colors, large = true)
            }
            Column(horizontalAlignment = Alignment.End) {
                PlayStateLabel(GamePlayState.CLEARED, colors, AppleTypography.labelMedium)
                Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(color = colors.text)) { append("$cleared") }
                        withStyle(SpanStyle(color = colors.secondary, fontSize = 15.sp, fontWeight = FontWeight.Medium)) {
                            append(" / $local 部")
                        }
                    },
                    style = AppleTypography.numericLarge,
                    maxLines = 1,
                )
            }
        }
    }
}

/** One game: rank, cover, title, share bar and status, and its time on the right. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
@Suppress("LongParameterList")
internal fun PlayRecordRow(
    rank: Int,
    entry: PlayRecordEntry,
    share: Float,
    status: String,
    colors: KireiColors,
    blurCloudCovers: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)?,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onClick, onLongClick = onLongClick, onClickLabel = "修改游玩时长")
            .padding(horizontal = KireiSpacing.xl, vertical = KireiSpacing.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            rank.toString(),
            color = if (rank <= 3 && share > 0f) colors.text else colors.tertiary,
            style = AppleTypography.numericSmall,
            maxLines = 1,
            modifier = Modifier.width(RankWidth),
        )
        val game = entry.game
        if (game != null) {
            GameCoverArtwork(game, Modifier.size(CoverWidth, CoverHeight), ContentScale.Crop, KireiShapes.Radius.sm)
        } else {
            entry.cloud?.let { CloudWorkArtwork(it, Modifier.size(CoverWidth, CoverHeight), blurCloudCovers, colors) }
        }
        Column(
            Modifier.weight(1f).padding(horizontal = KireiSpacing.md),
            verticalArrangement = Arrangement.spacedBy(KireiSpacing.xxs),
        ) {
            Text(entry.title, color = colors.text, style = AppleTypography.bodyLargeEmphasis, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (share > 0f) {
                // Share of the longest record: the ranking reads at a glance.
                Box(Modifier.fillMaxWidth().height(BarHeight).clip(KireiShapes.full).background(colors.surface3)) {
                    Box(
                        Modifier.fillMaxWidth(share.coerceIn(MIN_BAR, 1f)).height(BarHeight).clip(KireiShapes.full)
                            .background(colors.accent.copy(alpha = if (rank <= 3) 1f else .55f)),
                    )
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                game?.let {
                    PlayStateGlyph(it.playState, colors, size = 10.dp)
                    Spacer(Modifier.width(5.dp))
                }
                if (status.isNotEmpty()) {
                    Text(status, color = colors.secondary, style = AppleTypography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        PlayTimeText(entry.milliseconds, colors)
    }
}

/** "在玩 · 3 天前 · 云端已绑定": the play state, when it was last played and where its time syncs. */
internal fun playRecordStatus(
    entry: PlayRecordEntry,
    nowMs: Long,
): String {
    val game = entry.game ?: return "仅云端 · 本机未绑定"
    val cloud =
        entry.cloud?.let { "云端 ${it.minutes} 分钟" }
            ?: entry.sync?.let {
                when {
                    it.workId == null -> null
                    it.lastResult == "WAITING_UPLOAD" -> "待上传"
                    else -> "云端已绑定"
                }
            }
    val last = if (game.lastPlayedAt > 0L) LibraryLastPlayedLabel.of(game.lastPlayedAt, nowMs) else null
    return listOfNotNull(game.playState.label, last, cloud).joinToString(" · ")
}

private val RankWidth = 28.dp
private val CoverWidth = 44.dp
private val CoverHeight = 60.dp
private val BarHeight = 4.dp
private const val MIN_BAR = .02f
