package com.kireibox.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.kireibox.data.CloudPlaytimeWork
import com.kireibox.data.Game
import com.kireibox.data.PlaytimeGame
import com.kireibox.data.displayTitle
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiDialog
import com.kireibox.ui.common.KireiDialogAction
import com.kireibox.ui.common.KireiDialogSpec
import com.kireibox.ui.common.KireiListGroup
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiSegment
import com.kireibox.ui.common.KireiSegmented
import com.kireibox.ui.common.KireiSegmentedSpec
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiTextField
import com.kireibox.ui.common.KireiTextFieldOptions
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.library.PlayTimeText

private fun syncResultLabel(result: String?): String =
    when (result) {
        "PULLED" -> "已导入"
        "UPLOADED" -> "已上传"
        "IN_SYNC" -> "已同步"
        "WAITING_UPLOAD" -> "待上传"
        "SKIPPED_REMOTE_HIGHER" -> "保留手动调整值"
        "MERGED" -> "作品已合并，等待重试"
        else -> if (result?.startsWith("FAILED:") == true) "写入失败（${result.substringAfter(':')}）" else "等待同步"
    }

private fun minutesLabel(minutes: Long) = "${minutes / 60}小时${minutes % 60}分钟"

internal fun cloudPlaytimeSubtitle(
    work: CloudPlaytimeWork,
    game: PlaytimeGame?
): String {
    val cloud = "云端 ${minutesLabel(work.minutes.toLong())}"
    return when {
        game == null -> "$cloud · 选择本地游戏"
        work.match == "BOUND" && work.minutes == game.localMinutes && game.row?.rejected == null -> "$cloud · 已同步"
        else -> "$cloud · 本机 ${minutesLabel(game.localMinutes.toLong())} · ${syncResultLabel(game.row?.lastResult)}"
    }
}

@Composable
internal fun CloudPlaytimeSections(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel
) {
    val cloud = state.cloudPlaytimes
    var selecting by remember { mutableStateOf<String?>(null) }
    val candidates =
        state.playtimeAttention.filter {
                game ->
            game.row?.candidateId != null && game.row?.lastResult == "TITLE_SUGGESTED" && cloud.count {
                it.match == "SUGGESTED" && it.gameId == game.gameId
            } == 1 && state.playtimeLibrary.count { com.kireibox.data.NextmoePlaytimeSync.normalizedTitle(it.title) == com.kireibox.data.NextmoePlaytimeSync.normalizedTitle(game.title) } == 1
        }
    KireiListGroup(colors, SettingsGroupSpacing, title = "云端时长") {
        item {
            KireiListRow(
                KireiListRowSpec(
                    title = "云端 ${minutesLabel(cloud.sumOf { it.minutes.toLong() })}",
                    subtitle = "本机 ${minutesLabel(
                        state.playtimeLibrary.sumOf { it.localMinutes.toLong() }
                    )} · 已同步 ${state.playtimeSync.summary.synced} · 需要处理 ${playtimeAttentionCount(state.playtimeSync)}"
                ),
                colors
            )
        }
        if (candidates.isNotEmpty()) {
            item {
                KireiListRow(KireiListRowSpec(title = "确认全部同名建议（${candidates.size}）"), colors, onClick = { candidates.forEach { viewModel.playtime.confirm(it.gameId, it.row!!.candidateId!!) } })
            }
        }
    }
    if (cloud.isEmpty()) {
        KireiListGroup(colors, SettingsGroupSpacing) {
            item { KireiListRow(KireiListRowSpec(title = "暂无云端快照", subtitle = "登录 NextMoe 后点立即同步；无需先添加游戏。"), colors) }
        }
    }
    listOf(
        "需要处理" to
            cloud.filter {
                it.match == "SUGGESTED"
            },
        "云端有、本机没有" to cloud.filter { it.match == "NONE" },
        "已绑定" to cloud.filter { it.match == "BOUND" },
        "已忽略" to cloud.filter { it.match == "IGNORED" }
    ).forEach {
            (title, works) ->
        if (works.isNotEmpty()) {
            KireiListGroup(colors, SettingsGroupSpacing, title = "$title（${works.size}）") {
                works.forEach { work ->
                    item(key = work.workId) {
                        val game = state.playtimeLibrary.firstOrNull { it.gameId == work.gameId }
                        KireiListRow(
                            KireiListRowSpec(
                                title = work.metadata?.chineseTitle?.ifBlank { work.metadata?.originalTitle.orEmpty() }?.ifBlank { "作品 ${work.workId}" } ?: game?.title ?: "作品 ${work.workId}",
                                subtitle = cloudPlaytimeSubtitle(work, game),
                                leading = { CloudWorkArtwork(work, Modifier.size(40.dp, 56.dp), state.settings?.nsfwBlurEnabled != false, colors) }
                            ),
                            colors,
                            onClick = { selecting = work.workId }
                        )
                    }
                }
            }
        }
    }
    if (state.nextmoeConnected()) {
        KireiListGroup(colors, SettingsGroupSpacing, title = "隐私") {
            item {
                if (state.playRecordsPrivate != null) {
                    SettingsToggleRow("游戏记录设为私密", state.playRecordsPrivate, colors, subtitle = "NextMoe 默认公开；此设置影响其他站点读取你的游戏记录。") { viewModel.playtime.setPrivacy(it) }
                } else {
                    KireiListRow(KireiListRowSpec(title = "读取隐私设置", subtitle = "点击重试"), colors, onClick = { viewModel.playtime.loadPrivacy() })
                }
            }
        }
    }
    selecting?.let { id ->
        KireiDialog(
            KireiDialogSpec(
                "选择本地游戏",
                dismissible = false,
                confirm =
                    KireiDialogAction("本机没有，忽略", {
                        viewModel.playtime.ignoreCloud(id)
                        selecting = null
                    }),
                dismiss = KireiDialogAction("取消", { selecting = null }, KireiButtonStyle.PLAIN)
            ),
            colors,
            { selecting = null },
        ) {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 320.dp)) {
                items(state.games.size) { index ->
                    val game = state.games[index]
                    KireiButton(game.title.orEmpty(), colors, options = KireiButtonOptions(style = KireiButtonStyle.PLAIN)) {
                        viewModel.playtime.confirm(game.id, id)
                        selecting = null
                    }
                }
            }
        }
    }
}

/**
 * Sets a game's play time: what it is now, 补录 (add a session) or 改为 (replace the total), hours
 * and minutes side by side with quick amounts, and what the total will be after saving.
 */
@Composable
internal fun GamePlaytimeDialog(
    game: Game,
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
    dismiss: () -> Unit
) {
    var hours by remember(game.id) { mutableStateOf("") }
    var minutes by remember(game.id) { mutableStateOf("") }
    var add by remember { mutableStateOf(true) }
    val detail = state.playtimeLibrary.firstOrNull { it.gameId == game.id }
    val currentMinutes = detail?.localMinutes?.toLong() ?: (game.totalPlayTime / 60_000L)
    val remoteMinutes = detail?.row?.remoteMinutes?.toLong() ?: 0L
    val importedMinutes = (detail?.cloudImportMs ?: 0L) / 60_000L
    val entered = GamePlaytimeInput.minutes(hours, minutes)
    val result = entered?.let { if (add) currentMinutes + it else it }
    val valid = entered != null && (!add || entered > 0) && result != null && result <= GamePlaytimeInput.MAX_MINUTES
    KireiDialog(
        KireiDialogSpec(
            game.displayTitle,
            dismissible = false,
            confirm =
                KireiDialogAction("保存", {
                    if (valid && entered != null) {
                        viewModel.playtime.adjustPlaytime(game.id, entered.toInt(), add)
                        dismiss()
                    }
                }, enabled = valid && !state.playtimeSync.running),
            dismiss = KireiDialogAction("取消", dismiss, KireiButtonStyle.PLAIN)
        ),
        colors,
        dismiss,
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text("现在", color = colors.secondary, style = AppleTypography.labelMedium, modifier = Modifier.weight(1f))
                PlayTimeText(currentMinutes * 60_000L, colors, large = true)
            }
            if (remoteMinutes > 0 || importedMinutes > 0) {
                Text(
                    listOfNotNull(
                        "云端 ${minutesLabel(remoteMinutes)}".takeIf { remoteMinutes > 0 },
                        "其中云端导入 ${minutesLabel(importedMinutes)}".takeIf { importedMinutes > 0 },
                    ).joinToString(" · "),
                    color = colors.secondary,
                    style = AppleTypography.bodySmall,
                )
            }
            KireiSegmented(
                KireiSegmentedSpec("修改方式", PlaytimeModes, add),
                { add = it },
                colors,
            )
            val numberKeyboard = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                KireiTextField(hours, { hours = it.filter(Char::isDigit).take(4) }, colors, Modifier.weight(1f), KireiTextFieldOptions(label = "小时", keyboardOptions = numberKeyboard))
                KireiTextField(minutes, { minutes = it.filter(Char::isDigit).take(2) }, colors, Modifier.weight(1f), KireiTextFieldOptions(label = "分钟", keyboardOptions = numberKeyboard))
            }
            if (add) {
                // Quick amounts for a session that was not recorded.
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GamePlaytimeInput.QUICK_ADD.forEach { (label, amount) ->
                        Box(
                            Modifier.weight(1f).height(36.dp).clip(CircleShape).background(colors.accentContainer)
                                .clickable(role = Role.Button) {
                                    hours = (amount / 60).takeIf { it > 0 }?.toString().orEmpty()
                                    minutes = (amount % 60).takeIf { it > 0 }?.toString().orEmpty()
                                },
                            contentAlignment = Alignment.Center,
                        ) { Text(label, color = colors.accent, style = AppleTypography.labelMedium, maxLines = 1) }
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("保存后", color = colors.secondary, style = AppleTypography.labelMedium, modifier = Modifier.weight(1f))
                if (result != null && valid) {
                    PlayTimeText(result * 60_000L, colors, numberColor = colors.accent)
                } else {
                    Text(if (add) "输入要补录的时长" else "输入新的总时长", color = colors.tertiary, style = AppleTypography.bodySmall)
                }
            }
            if (!add) Text("改为总时长会替换这部游戏的历史会话记录。", color = colors.secondary, style = AppleTypography.bodySmall)
            if (detail?.row?.lastResult == "SKIPPED_REMOTE_HIGHER") Text("NextMoe 上其他应用记录的值更大，这里只能修改 KireiBox 自己的记录。", color = colors.secondary, style = AppleTypography.bodySmall)
            if ((detail?.cloudImportMs ?: 0) > 0) {
                KireiButton("撤销云端导入并解绑", colors, options = KireiButtonOptions(style = KireiButtonStyle.SECONDARY)) {
                    viewModel.playtime.undoCloud(game.id)
                    dismiss()
                }
            }
        }
    }
}

private val PlaytimeModes = listOf(KireiSegment(true, "补录时长"), KireiSegment(false, "改为总时长"))

/** Hours/minutes fields of [GamePlaytimeDialog], pure so they can be tested. */
internal object GamePlaytimeInput {
    const val MAX_MINUTES = 60_000L
    val QUICK_ADD = listOf("+15 分" to 15, "+30 分" to 30, "+1 小时" to 60, "+2 小时" to 120)

    /** Minutes the two fields add up to; blank counts as 0, null when out of range or both blank. */
    fun minutes(
        hours: String,
        minutes: String,
    ): Long? {
        if (hours.isBlank() && minutes.isBlank()) return null
        val h = hours.ifBlank { "0" }.toLongOrNull()?.takeIf { it in 0..1000 } ?: return null
        val m = minutes.ifBlank { "0" }.toLongOrNull()?.takeIf { it in 0..59 } ?: return null
        return (h * 60 + m).takeIf { it <= MAX_MINUTES }
    }
}

/** A cloud cover is presentation only; image ratings never classify the game's content. */
@Composable
internal fun CloudWorkArtwork(
    work: com.kireibox.data.CloudPlaytimeWork,
    modifier: Modifier,
    blurEnabled: Boolean,
    colors: KireiColors
) {
    val url = work.metadata?.coverUrl.orEmpty()
    val image = rememberCover(url, sourceKey = "nextmoe")
    val blur =
        blurEnabled && work.metadata?.let { metadata ->
            com.kireibox.data.NsfwCoverPolicy.shouldAutoMark(
                com.kireibox.data.CoverSourceMode.NEXTMOE, metadata
            )
        } == true
    Box(modifier.clip(KireiShapes.sm).background(colors.surface), contentAlignment = Alignment.Center) {
        if (image != null) {
            androidx.compose.foundation.Image(
                image,
                contentDescription = null,
                contentScale = androidx.compose.ui.layout.ContentScale.Crop,
                modifier = Modifier.fillMaxSize().then(if (blur) Modifier.blur(14.dp) else Modifier)
            )
        } else {
            Icon(Icons.Rounded.Cloud, contentDescription = "云端封面", tint = colors.secondary, modifier = Modifier.size(24.dp))
        }
    }
}
