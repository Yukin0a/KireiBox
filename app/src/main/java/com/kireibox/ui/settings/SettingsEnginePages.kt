package com.kireibox.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.kireibox.data.EngineType
import com.kireibox.data.OnsGlobalSettings
import com.kireibox.data.VnGlobalSettings
import com.kireibox.launch.LauncherEngineOptions
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiListGroup
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiSegment
import com.kireibox.ui.common.KireiSliderSpec
import com.kireibox.ui.library.addGameEngineTile
import com.kireibox.ui.library.libraryEngineIcon
import kotlin.math.roundToInt

// 全局引擎设置: the list of the engines, and the global defaults of ONS, Artemis, Tyrano, Siglus and FVP
// (KRKR's page is SettingsKrkrPages.kt). A single game's own options stay in its sheet.

/** The engine pages in the order the list shows them. */
private val EnginePages =
    listOf(
        KireiSettingsPage.KRKR to EngineType.KIRIKIRI,
        KireiSettingsPage.ONS to EngineType.ONS,
        KireiSettingsPage.ARTEMIS to EngineType.ARTEMIS,
        KireiSettingsPage.TYRANO to EngineType.TYRANO,
        KireiSettingsPage.SIGLUS to EngineType.SIGLUS,
        KireiSettingsPage.FVP to EngineType.FVP,
        KireiSettingsPage.WINLATOR to EngineType.WINDOWS,
    )

private const val ENGINE_PAGE_SUFFIX = " 引擎设置"

@Composable
internal fun EngineHubSettings(
    colors: KireiColors,
    viewModel: KireiViewModel,
) {
    KireiListGroup(colors, SettingsGroupSpacing) {
        EnginePages.forEach { (page, engine) ->
            item {
                KireiListRow(
                    KireiListRowSpec(
                        // The page is already 全局引擎设置: each row is just the engine (KRKR, ONS, …).
                        title = settingsPageTitle(page).removeSuffix(ENGINE_PAGE_SUFFIX),
                        icon = libraryEngineIcon(engine),
                        tile = addGameEngineTile(engine),
                        trailing = KireiRowTrailing.Chevron,
                    ),
                    colors,
                    onClick = { viewModel.navigation.openSettingsPage(page) },
                )
            }
        }
    }
}

/** 游戏界面屏幕方向 (Tyranor's three options), read by every built-in engine at launch. */
@Composable
internal fun EngineOrientationRow(colors: KireiColors) {
    val context = LocalContext.current
    var orientation by remember { mutableStateOf(LauncherEngineOptions.orientation(context)) }
    SettingsSegmentedRow(
        SettingsSegmentedRowSpec(
            "游戏屏幕方向",
            LauncherEngineOptions.ORIENTATIONS.map { KireiSegment(it.toString(), engineOrientationLabel(it)) },
            orientation.toString(),
        ),
        colors,
    ) {
        orientation = it.toInt()
        LauncherEngineOptions.setOrientation(context, orientation)
    }
}

private fun engineOrientationLabel(value: Int): String =
    when (value) {
        LauncherEngineOptions.ORIENTATION_LEFT_LANDSCAPE -> "左横屏"
        LauncherEngineOptions.ORIENTATION_RIGHT_LANDSCAPE -> "右横屏"
        else -> "传感器"
    }

private const val SAVE_DIR_FOOTER = "关闭后存档写入游戏目录。"

@Composable
internal fun OnsSettingsPage(colors: KireiColors) {
    val context = LocalContext.current
    var settings by remember { mutableStateOf(OnsGlobalSettings.load(context)) }
    val update: (OnsGlobalSettings) -> Unit = {
        settings = it
        OnsGlobalSettings.save(context, it)
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "显示") {
        item { EngineOrientationRow(colors) }
        item { SwitchRow("保持屏幕常亮", settings.keepScreenOn, colors) { update(settings.copy(keepScreenOn = it)) } }
        item { SwitchRow("拉伸全屏", settings.stretchFull, colors) { update(settings.copy(stretchFull = it)) } }
        item { SwitchRow("忽略刘海", settings.ignoreCutout, colors) { update(settings.copy(ignoreCutout = it)) } }
        item { SwitchRow("画面锐化", settings.sharpness, colors) { update(settings.copy(sharpness = it)) } }
        item {
            SettingsSliderRow(
                settings.sharpnessValue,
                KireiSliderSpec(
                    label = "锐化强度",
                    valueText = OnsGlobalSettings.formatSharpness(settings.sharpnessValue),
                    valueRange = OnsGlobalSettings.MIN_SHARPNESS..OnsGlobalSettings.MAX_SHARPNESS,
                    // 0.5 stops: TalkBack and arrow keys land on round values.
                    steps = ((OnsGlobalSettings.MAX_SHARPNESS - OnsGlobalSettings.MIN_SHARPNESS) / .5f).roundToInt() - 1,
                    enabled = settings.sharpness,
                ),
                colors,
            ) { update(settings.copy(sharpnessValue = (it * 2).roundToInt() / 2f)) }
        }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "兼容") {
        item {
            SettingsSegmentedRow(
                SettingsSegmentedRowSpec("文本编码", OnsGlobalSettings.ENCODINGS.map { KireiSegment(it, onsEncodingLabel(it)) }, settings.encoding),
                colors,
            ) { update(settings.copy(encoding = it)) }
        }
        item { SwitchRow("禁用视频", settings.disableVideo, colors) { update(settings.copy(disableVideo = it)) } }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "存档", footer = SAVE_DIR_FOOTER) {
        item { SwitchRow("独立存档目录", settings.scopedSaveDir, colors) { update(settings.copy(scopedSaveDir = it)) } }
    }
}

private fun onsEncodingLabel(value: String): String =
    when (value) {
        "utf8" -> "UTF-8"
        "sjis" -> "Shift-JIS"
        else -> "GBK"
    }

@Composable
internal fun ArtemisSettingsPage(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
) {
    KireiListGroup(colors, SettingsGroupSpacing, title = "显示") {
        item { EngineOrientationRow(colors) }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "存档", footer = SAVE_DIR_FOOTER) {
        item { SwitchRow("独立存档目录", state.settings?.artemisScopedSaveDir != false, colors, viewModel.settings::setArtemisScopedSaveDir) }
    }
}

@Composable
internal fun TyranoSettingsPage(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
) {
    val context = LocalContext.current
    var keepScreenOn by remember { mutableStateOf(LauncherEngineOptions.tyranoKeepScreenOn(context)) }
    var ignoreCutout by remember { mutableStateOf(LauncherEngineOptions.tyranoIgnoreCutout(context)) }
    KireiListGroup(colors, SettingsGroupSpacing, title = "显示") {
        item { EngineOrientationRow(colors) }
        item {
            SwitchRow("保持屏幕常亮", keepScreenOn, colors) {
                keepScreenOn = it
                LauncherEngineOptions.setTyranoKeepScreenOn(context, it)
            }
        }
        item {
            SwitchRow("忽略刘海", ignoreCutout, colors) {
                ignoreCutout = it
                LauncherEngineOptions.setTyranoIgnoreCutout(context, it)
            }
        }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "存档", footer = SAVE_DIR_FOOTER) {
        item { SwitchRow("独立存档目录", state.settings?.tyranoScopedSaveDir != false, colors, viewModel.settings::setTyranoScopedSaveDir) }
    }
}

/**
 * Siglus / FVP global defaults. Both are Rust engines drawn through wgpu, so they share the
 * renderer and window rows; FVP adds its text options, Siglus the translation-patch choice.
 */
@Composable
internal fun VnEngineSettingsPage(
    engine: EngineType,
    colors: KireiColors,
) {
    val context = LocalContext.current
    var settings by remember(engine) { mutableStateOf(VnGlobalSettings.load(context, engine)) }
    val update: (VnGlobalSettings) -> Unit = {
        settings = it
        VnGlobalSettings.save(context, engine, it)
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "显示") {
        item { EngineOrientationRow(colors) }
        item { SwitchRow("保持屏幕常亮", settings.keepScreenOn, colors) { update(settings.copy(keepScreenOn = it)) } }
        item { SwitchRow("铺满刘海区域", settings.fillCutout, colors) { update(settings.copy(fillCutout = it)) } }
    }
    KireiListGroup(
        colors,
        SettingsGroupSpacing,
        title = "渲染",
        footer = "自动：有 Vulkan 1.1 硬件时用 Vulkan，否则用 OpenGL ES；Vulkan 打不开时会自动退回 OpenGL ES。",
    ) {
        item {
            SettingsSegmentedRow(
                SettingsSegmentedRowSpec("渲染后端", VnGlobalSettings.BACKENDS.map { KireiSegment(it, vnBackendLabel(it)) }, settings.backend),
                colors,
            ) { update(settings.copy(backend = it)) }
        }
    }
    if (engine == EngineType.FVP) {
        KireiListGroup(
            colors,
            SettingsGroupSpacing,
            title = "文本",
            footer = "自动：按 .hcb 脚本的字节区分日文原版（Shift-JIS）与中文汉化（GBK）。",
        ) {
            item {
                SettingsSegmentedRow(
                    SettingsSegmentedRowSpec("文本编码", VnGlobalSettings.ENCODINGS.map { KireiSegment(it, vnEncodingLabel(it)) }, settings.encoding),
                    colors,
                ) { update(settings.copy(encoding = it)) }
            }
            item { SwitchRow("高清文本", settings.hidpiText, colors) { update(settings.copy(hidpiText = it)) } }
            item { SwitchRow("系统字体补字", settings.systemFont, colors) { update(settings.copy(systemFont = it)) } }
        }
    } else {
        KireiListGroup(
            colors,
            SettingsGroupSpacing,
            title = "剧本",
            footer = "汉化补丁与原版 Scene.pck 放在同一目录时，自动会运行汉化的 scene.chs / cht。",
        ) {
            item {
                SettingsSegmentedRow(
                    SettingsSegmentedRowSpec("优先运行", VnGlobalSettings.SCENE_MODES.map { KireiSegment(it, vnSceneLabel(it)) }, settings.sceneMode),
                    colors,
                ) { update(settings.copy(sceneMode = it)) }
            }
        }
    }
}

private fun vnBackendLabel(value: String): String =
    when (value) {
        VnGlobalSettings.BACKEND_VULKAN -> "Vulkan"
        VnGlobalSettings.BACKEND_GL -> "OpenGL ES"
        else -> "自动"
    }

private fun vnEncodingLabel(value: String): String =
    when (value) {
        "sjis" -> "Shift-JIS"
        "gbk" -> "GBK"
        else -> "自动"
    }

private fun vnSceneLabel(value: String): String = if (value == VnGlobalSettings.SCENE_ORIGINAL) "原版" else "汉化"
