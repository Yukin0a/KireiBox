package com.kireibox.ui.library

import android.content.Context
import androidx.annotation.DrawableRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kireibox.launch.WinlatorAvailability
import com.kireibox.launch.WinlatorLauncher
import com.kireibox.launch.WinlatorStatus
import com.kireibox.ui.common.ActionNotice
import com.kireibox.ui.common.ActionNoticeSpec
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSheet
import com.kireibox.ui.common.KireiSheetSpec
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.settings.WINLATOR_CN_RELEASES_URL
import com.kireibox.ui.settings.openKireiLink
import com.yuki.yukihub.R
import dev.chrisbanes.haze.HazeState

// First-use Winlator guide: a notice after the first exe game is added, and the tutorial sheet it
// (and 设置 › Windows 引擎设置) opens. KireiBox cannot see Winlator's containers, so the sheet is
// the whole check: the user confirms with 「我已创建容器」.

internal const val WINLATOR_GUIDE_TITLE = "创建 Winlator 容器"

/** One annotated screenshot under a step: the red frame marks where to tap or what to look at. */
internal data class WinlatorGuideImage(
    @param:DrawableRes val resource: Int,
    val description: String,
    val caption: String,
)

internal data class WinlatorGuideStep(
    val text: String,
    val images: List<WinlatorGuideImage>,
)

/** The steps the sheet lists, in order. The first one also shows whether Winlator is installed. */
internal val WinlatorGuideSteps =
    listOf(
        WinlatorGuideStep(
            "安装 winlator-cn（v0.4.2.11.2 或更新版本）",
            listOf(
                WinlatorGuideImage(
                    R.drawable.winlator_guide_download,
                    "GitHub 发布页的文件列表，红框标出 .apk 安装包",
                    "在发布页下载红框里的 .apk，不要下载下面的 Source code",
                ),
            ),
        ),
        WinlatorGuideStep(
            "打开 Winlator，等它完成首次初始化",
            listOf(
                WinlatorGuideImage(
                    R.drawable.winlator_guide_installing,
                    "Winlator 显示「正在安装系统文件」的进度框",
                    "首次打开会解压系统文件，可能要几分钟，走完前不要退出；若提示存储权限，请选允许",
                ),
            ),
        ),
        WinlatorGuideStep(
            "新建一个容器，名称和选项保持默认即可",
            listOf(
                WinlatorGuideImage(
                    R.drawable.winlator_guide_add,
                    "Winlator 容器管理页，红框标出右上角的加号",
                    "在「容器管理」页点右上角的 +",
                ),
                WinlatorGuideImage(
                    R.drawable.winlator_guide_form,
                    "Winlator 新建容器页，红框标出容器名称",
                    "名称随意，其余选项不用改",
                ),
                WinlatorGuideImage(
                    R.drawable.winlator_guide_confirm,
                    "新建容器页右下角的确认按钮，红框标出",
                    "点右下角的蓝色对勾，等「正在创建容器」结束",
                ),
                WinlatorGuideImage(
                    R.drawable.winlator_guide_done,
                    "容器管理页的列表里出现了「容器-1」",
                    "列表里出现容器，就建好了",
                ),
            ),
        ),
        WinlatorGuideStep(
            "回到 KireiBox，点击游戏启动",
            listOf(
                WinlatorGuideImage(
                    R.drawable.winlator_guide_launch,
                    "KireiBox 首页的游戏卡片，红框标出右下角的播放按钮",
                    "点游戏上的播放按钮，KireiBox 会交给 Winlator 启动",
                ),
            ),
        ),
    )

internal fun winlatorInstallLabel(availability: WinlatorAvailability): String =
    when (availability) {
        WinlatorAvailability.READY -> "已安装"
        WinlatorAvailability.NOT_INSTALLED -> "未安装"
        WinlatorAvailability.UNSUPPORTED -> "版本过旧，需要更新"
    }

/** The installed Winlator's status, read again whenever the user comes back (after installing or updating it). */
@Composable
internal fun rememberWinlatorStatus(): WinlatorStatus {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    return remember(resumes) { WinlatorLauncher.status(context) }
}

/** Opens Winlator's own launcher screen; false when it is not installed or the system refuses. */
internal fun openWinlatorApp(
    context: Context,
    status: WinlatorStatus,
): Boolean {
    val intent = status.packageName?.let { WinlatorLauncher.openAppIntent(context, it) }
    return intent != null && runCatching { context.startActivity(intent) }.isSuccess
}

@Composable
internal fun WinlatorGuideNotice(
    colors: KireiColors,
    haze: HazeState?,
    stacked: Boolean,
    onOpen: () -> Unit,
    onDismiss: () -> Unit,
) {
    val availability = rememberWinlatorStatus().availability
    val spec =
        ActionNoticeSpec(
            message = WinlatorGuidePolicy.noticeMessage(availability),
            actionLabel = "查看教程",
            tone = if (availability == WinlatorAvailability.READY) NoticeTone.INFO else NoticeTone.WARNING,
            topOffset = if (stacked) NoticeStackOffset else 0.dp,
        )
    ActionNotice(spec, colors, haze, onOpen, onDismiss)
}

private val NoticeStackOffset = 64.dp

@Composable
internal fun WinlatorGuideSheet(
    colors: KireiColors,
    onDone: () -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val status = rememberWinlatorStatus()
    KireiSheet(colors, onDismiss, KireiSheetSpec(title = WINLATOR_GUIDE_TITLE, expanded = true, scrollable = false)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = KireiSpacing.lg, vertical = KireiSpacing.sm)) {
            WinlatorGuideSteps.forEachIndexed { index, step ->
                WinlatorGuideStepRow(index + 1, step, if (index == 0) winlatorInstallLabel(status.availability) else null, colors)
            }
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = KireiSpacing.lg, vertical = KireiSpacing.sm), verticalArrangement = Arrangement.spacedBy(KireiSpacing.xs)) {
            if (status.availability == WinlatorAvailability.READY) {
                KireiButton("打开 Winlator", colors, Modifier.fillMaxWidth()) { openWinlatorApp(context, status) }
            } else {
                KireiButton("下载 Winlator-CN", colors, Modifier.fillMaxWidth()) { openKireiLink(context, WINLATOR_CN_RELEASES_URL) {} }
            }
            KireiButton(
                "我已创建容器",
                colors,
                Modifier.fillMaxWidth(),
                KireiButtonOptions(style = KireiButtonStyle.SECONDARY),
                onDone,
            )
        }
    }
}

@Composable
private fun WinlatorGuideStepRow(
    number: Int,
    step: WinlatorGuideStep,
    note: String?,
    colors: KireiColors,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = KireiSpacing.sm), verticalAlignment = Alignment.Top) {
        Box(Modifier.size(StepBadgeSize).background(colors.accentContainer, KireiShapes.full), contentAlignment = Alignment.Center) {
            Text(number.toString(), color = colors.accent, style = AppleTypography.numericSmall)
        }
        Column(Modifier.weight(1f).padding(start = KireiSpacing.sm), verticalArrangement = Arrangement.spacedBy(KireiSpacing.sm)) {
            Column(Modifier.semantics(mergeDescendants = true) {}) {
                Text(step.text, color = colors.text, style = AppleTypography.bodyLarge)
                note?.let { Text(it, color = colors.secondary, style = AppleTypography.bodySmall) }
            }
            step.images.forEach { WinlatorGuideFigure(it, colors) }
        }
    }
}

/** A screenshot with its one-line caption. The picture is described for screen readers; the caption is the visible text. */
@Composable
private fun WinlatorGuideFigure(
    image: WinlatorGuideImage,
    colors: KireiColors,
) {
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(KireiSpacing.xs)) {
        Image(
            painter = painterResource(image.resource),
            contentDescription = image.description,
            modifier =
                Modifier.fillMaxWidth()
                    .clip(KireiShapes.lg)
                    .border(KireiElevation.strokeWidth, colors.strokeStrong, KireiShapes.lg),
            contentScale = ContentScale.FillWidth,
        )
        Text(image.caption, color = colors.secondary, style = AppleTypography.bodySmall)
    }
}

private val StepBadgeSize = 28.dp
