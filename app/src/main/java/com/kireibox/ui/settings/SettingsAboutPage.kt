package com.kireibox.ui.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Gavel
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material.icons.rounded.TouchApp
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.kireibox.ui.KireiActions
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiListGroup
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiMascot
import com.kireibox.ui.common.KireiRowTone
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.kireiE2Shadow
import com.kireibox.ui.guide.FeatureTipGuideSheet
import com.kireibox.ui.guide.LocalFeatureTips
import com.kireibox.ui.guide.LocalTour
import com.yuki.yukihub.BuildConfig

// 关于: version, diagnostic logs, project links — the same list-group anatomy as every other settings page.

// Public project links: the repository and its THIRD_PARTY_NOTICES.
internal const val KIREI_GITHUB_URL = "https://github.com/Yukin0a/KireiBox"
internal const val KIREI_THIRD_PARTY_NOTICES_URL = "$KIREI_GITHUB_URL/blob/main/THIRD_PARTY_NOTICES.md"

/** Opens [url] in the browser (or the app that handles it); [onFailure] when nothing can. */
internal fun openKireiLink(
    context: Context,
    url: String,
    onFailure: () -> Unit,
) {
    runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { onFailure() }
}

/** 诊断日志: the logging switch, then export / copy for an engine problem report. */
@Composable
private fun DiagnosticLogGroup(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
    actions: KireiActions,
) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    KireiListGroup(colors, SettingsGroupSpacing) {
        item {
            KireiListRow(
                KireiListRowSpec(
                    "诊断日志",
                    "日志开关、导出与复制",
                    icon = Icons.Rounded.Description,
                    tile = KireiTileColor.BLUE,
                    trailing = KireiRowTrailing.Value(if (expanded) "收起" else "展开", chevron = false),
                ),
                colors,
                onClick = { expanded = !expanded },
            )
        }
        if (expanded) {
            item { SwitchRow("记录诊断日志", state.diagnosticLoggingEnabled, colors, viewModel.settings::setDiagnosticLogging) }
            item {
                KireiListRow(
                    KireiListRowSpec("导出日志", icon = Icons.Rounded.Description, tile = KireiTileColor.BLUE, trailing = KireiRowTrailing.Chevron),
                    colors,
                    onClick = actions.exportLogs,
                )
            }
            item {
                KireiListRow(
                    KireiListRowSpec("复制日志", icon = Icons.Rounded.ContentCopy, tile = KireiTileColor.SLATE, tone = KireiRowTone.ACTION),
                    colors,
                    onClick = actions.copyLogs,
                )
            }
        }
    }
}

/** 使用指南: the gesture tips of this version, to look up again, switch off or show afresh. */
@Composable
private fun UsageGuideGroup(
    colors: KireiColors,
    viewModel: KireiViewModel,
) {
    val tips = LocalFeatureTips.current ?: return
    val tour = LocalTour.current
    var showGuide by rememberSaveable { mutableStateOf(false) }
    KireiListGroup(colors, SettingsGroupSpacing, title = "使用指南") {
        if (tour != null) {
            item {
                KireiListRow(
                    KireiListRowSpec("新手引导", "导入游戏、手势、云端同步，几步看完", icon = Icons.Rounded.Explore, tile = KireiTileColor.BLUE, trailing = KireiRowTrailing.Chevron),
                    colors,
                    onClick = tour::replay,
                )
            }
        }
        item {
            KireiListRow(
                KireiListRowSpec(
                    "操作指南",
                    "各种手势的用法",
                    icon = Icons.Rounded.TouchApp,
                    tile = KireiTileColor.GREEN,
                    trailing = KireiRowTrailing.Chevron,
                ),
                colors,
                onClick = { showGuide = true },
            )
        }
        item { SwitchRow("首次使用提示", tips.enabled, colors, tips::updateEnabled) }
        item {
            KireiListRow(
                KireiListRowSpec("重新显示提示", icon = Icons.Rounded.Replay, tile = KireiTileColor.SLATE, tone = KireiRowTone.ACTION),
                colors,
                onClick = {
                    tips.resetAll()
                    tips.updateEnabled(true)
                    viewModel.navigation.showNotice("提示会在对应页面再次出现")
                },
            )
        }
    }
    if (showGuide) FeatureTipGuideSheet(colors) { showGuide = false }
}

@Composable
internal fun AboutSettings(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
    actions: KireiActions,
) {
    val context = LocalContext.current
    val open: (String) -> Unit = { url -> openKireiLink(context, url) { viewModel.navigation.showNotice("无法打开浏览器") } }
    AboutBrandHeader(colors)
    KireiListGroup(colors, SettingsGroupSpacing, title = "版本") {
        item {
            KireiListRow(
                updateRowSpec(state.updateState, KireiTileColor.INDIGO, lastUpdateCheckLabel(state.settings?.lastUpdateCheckAt)),
                colors,
                onClick = { viewModel.updates.checkForUpdates(manual = true) },
            )
        }
    }
    UsageGuideGroup(colors, viewModel)
    DiagnosticLogGroup(state, colors, viewModel, actions)
    KireiListGroup(colors, SettingsGroupSpacing, title = "社区与许可") {
        item {
            KireiListRow(
                KireiListRowSpec("GitHub", "github.com/Yukin0a/KireiBox", icon = Icons.Rounded.Code, tile = KireiTileColor.SLATE, trailing = KireiRowTrailing.Chevron),
                colors,
                onClick = { open(KIREI_GITHUB_URL) },
            )
        }
        item {
            KireiListRow(
                KireiListRowSpec("第三方声明", icon = Icons.Rounded.Gavel, tile = KireiTileColor.GRAY, trailing = KireiRowTrailing.Chevron),
                colors,
                onClick = { open(KIREI_THIRD_PARTY_NOTICES_URL) },
            )
        }
    }
}

private val AboutMascotSize = 96.dp

/** Brand header: the mascot tile, the text wordmark and the version in numeric style. */
@Composable
private fun AboutBrandHeader(colors: KireiColors) {
    Column(
        Modifier.fillMaxWidth().padding(top = KireiSpacing.xs, bottom = KireiSpacing.xl),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        KireiMascot(
            Modifier.size(AboutMascotSize).kireiE2Shadow(KireiShapes.lg, colors.isDark).clip(KireiShapes.lg),
            contentDescription = null,
        )
        Text(
            "KireiBox",
            color = colors.text,
            style = AppleTypography.displayMedium,
            modifier = Modifier.padding(top = KireiSpacing.md).semantics { heading() },
        )
        Text(BuildConfig.VERSION_NAME, color = colors.secondary, style = AppleTypography.numericSmall, modifier = Modifier.padding(top = KireiSpacing.xxs))
    }
}
