package com.kireibox.ui.settings

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.MotionMode
import com.kireibox.data.StorageRootIdentity
import com.kireibox.ui.KireiActions
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.GameLocationLabel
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
import com.kireibox.ui.common.KireiRowTone
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiStatusChip
import com.kireibox.ui.common.KireiStatusTone
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.LocalResolvedMotionMode
import com.kireibox.ui.home.HomePresentationModeRow
import com.kireibox.ui.library.KireiActionSheet
import com.kireibox.ui.library.RemovedGamesSheet
import com.kireibox.ui.library.SheetActionRow
import com.kireibox.ui.library.SheetCancelButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 首页 (inside 外观): the home style, then — immersive only — 展示内容 (which
 * games, 显示游玩时长) and 视觉效果 (preset cards, 高级选项). 动画效果 / 减少透明度 / 增强对比度 /
 * 屏幕方向 live on 外观 only; effects they override say so with a link back to 外观.
 */
@Composable
internal fun InterfaceSettings(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel
) {
    val homeMode = state.settings?.homePresentationMode ?: HomePresentationMode.IMMERSIVE
    // The page is titled 首页, so its first group carries no caption of its own.
    KireiListGroup(colors, SettingsGroupSpacing, title = "首页", footer = homeStyleFooter(homeMode)) {
        item {
            HomePresentationModeRow(
                value = homeMode,
                colors = colors,
                onChange = viewModel.settings::setHomePresentationMode,
            )
        }
    }
    // The content and effects only exist on the immersive home; components mode never shows them.
    // Reduced motion (spec §7) swaps the groups in place instead of expanding them under the rows.
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    AnimatedVisibility(
        visible = homeMode == HomePresentationMode.IMMERSIVE,
        enter = if (reducedMotion) EnterTransition.None else fadeIn() + expandVertically(),
        exit = if (reducedMotion) ExitTransition.None else fadeOut() + shrinkVertically(),
    ) {
        Column {
            HomeContentSettingsGroup(state, colors, viewModel)
            ImmersiveVisualSettingsPanel(state, colors, viewModel)
        }
    }
}

/**
 * 游戏目录与权限: the scan roots (each with its grant status; 点按 = 重新授权 / 移除), KRKR's native
 * file access with its one primary action while it is missing, then 自动更新, 文件选择 and the
 * 检查访问权限 report.
 */
@Composable
internal fun LibrarySettings(
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
    actions: KireiActions
) {
    var actionRoot by remember { mutableStateOf<String?>(null) }
    var removalRoot by remember { mutableStateOf<String?>(null) }
    var showRemovedGames by remember { mutableStateOf(false) }
    val access = rememberStorageAccess(state.settings?.scanRoots.orEmpty())
    ScanRootGroup(state, colors, access, onAdd = actions.chooseDirectory) { actionRoot = it }
    NativeAccessGroup(access, colors, actions)
    KireiListGroup(colors, SettingsGroupSpacing, title = "自动更新") {
        item { SwitchRow("目录自动更新", state.settings?.autoScanOnStartup ?: true, colors, viewModel.settings::setAutoScanOnStartup) }
        item {
            SwitchRow("已移除游戏更新目录不会再添加", state.settings?.keepRemovedGamesHiddenOnRefresh ?: true, colors, viewModel.settings::setKeepRemovedGamesHiddenOnRefresh)
        }
        item {
            KireiListRow(
                KireiListRowSpec(title = "已移除的游戏", trailing = KireiRowTrailing.Value("${state.removedGames.size} 部")),
                colors,
                onClick = { showRemovedGames = true },
            )
        }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "显示") {
        item {
            SettingsToggleRow(
                "隐藏名称前的标签",
                state.settings?.hideTitleTags == true,
                colors,
                subtitle = "如 [KRKR]、(v1.2)、【汉化】",
                onCheckedChange = viewModel.settings::setHideTitleTags,
            )
        }
    }
    KireiListGroup(colors, SettingsGroupSpacing, title = "文件选择") {
        item { SwitchRow("使用内置文件浏览器", state.settings?.useBuiltinFileChooser != false, colors, viewModel.settings::setUseBuiltinFileChooser) }
    }
    KireiListGroup(colors, SettingsGroupSpacing) {
        item { KireiListRow(KireiListRowSpec(title = "检查访问权限", tone = KireiRowTone.ACTION), colors, onClick = actions.checkPermissions) }
    }
    if (showRemovedGames) {
        RemovedGamesSheet(
            games = state.removedGames,
            colors = colors,
            onDismiss = { showRemovedGames = false },
            onRestore = actions.restoreRemovedGame,
        )
    }
    actionRoot?.let { root ->
        ScanRootActionSheet(
            root,
            scanRootGameCount(state, root),
            colors,
            ScanRootSheetActions(onRepair = { actions.repairPermission(root) }, onRemove = { removalRoot = root }, onDismiss = { actionRoot = null }),
        )
    }
    removalRoot?.let { root -> ScanRootRemovalDialog(root, state, colors, viewModel) { removalRoot = null } }
}

/** 扫描目录: one tiled row per root with its grant chip (opens its action sheet), then the accent 添加扫描目录 row. */
@Composable
private fun ScanRootGroup(
    state: KireiUiState,
    colors: KireiColors,
    access: StorageAccess,
    onAdd: () -> Unit,
    onRoot: (String) -> Unit,
) {
    val context = LocalContext.current
    val roots = state.settings?.scanRoots.orEmpty()
    KireiListGroup(colors, SettingsGroupSpacing, title = "扫描目录") {
        roots.forEach { root ->
            item(key = root) {
                KireiListRow(
                    KireiListRowSpec(
                        title = GameLocationLabel.format(context, root),
                        subtitle = "已导入 ${scanRootGameCount(state, root)} 部游戏",
                        icon = Icons.Rounded.Folder,
                        tile = KireiTileColor.BLUE,
                        trailing = KireiRowTrailing.Custom { AccessChip(root in access.grantedRoots, colors) },
                    ),
                    colors,
                    onClick = { onRoot(root) },
                )
            }
        }
        item(key = "add-scan-root") {
            KireiListRow(
                KireiListRowSpec(title = "添加扫描目录", icon = Icons.Rounded.Add, tile = KireiTileColor.GREEN, tone = KireiRowTone.ACTION),
                colors,
                onClick = onAdd,
            )
        }
    }
}

private fun scanRootGameCount(
    state: KireiUiState,
    root: String,
): Int = state.games.count { game -> StorageRootIdentity.contains(root, game.rootUri) }

/** What the scan-root sheet can do; every action closes the sheet first. */
private class ScanRootSheetActions(
    val onRepair: () -> Unit,
    val onRemove: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
private fun ScanRootActionSheet(
    root: String,
    gameCount: Int,
    colors: KireiColors,
    actions: ScanRootSheetActions,
) {
    val context = LocalContext.current
    KireiActionSheet(title = GameLocationLabel.format(context, root), colors = colors, onDismiss = actions.onDismiss) {
        SheetActionRow(Icons.Rounded.Refresh, "重新授权", "需重新选择同一文件夹", colors) {
            actions.onDismiss()
            actions.onRepair()
        }
        SheetActionRow(Icons.Rounded.DeleteOutline, "移除扫描目录", "同时移出该目录下的 $gameCount 部游戏", colors, destructive = true) {
            actions.onDismiss()
            actions.onRemove()
        }
        SheetCancelButton(colors, actions.onDismiss)
    }
}

@Composable
private fun ScanRootRemovalDialog(
    root: String,
    state: KireiUiState,
    colors: KireiColors,
    viewModel: KireiViewModel,
    onClose: () -> Unit,
) {
    KireiDialog(
        spec =
            KireiDialogSpec(
                title = "移除扫描目录？",
                message = "将从游戏库移出该目录下的 ${scanRootGameCount(state, root)} 部游戏，不会删除游戏文件。",
                confirm =
                    KireiDialogAction("移除目录与游戏", {
                        onClose()
                        viewModel.scanRoots.removeScanRoot(root)
                    }, style = KireiButtonStyle.DESTRUCTIVE),
                dismiss = KireiDialogAction("取消", onClose, style = KireiButtonStyle.PLAIN),
                // An explicit choice is required: back and outside taps do nothing (as before).
                dismissible = false,
            ),
        colors = colors,
        onDismissRequest = {},
    )
}

/** KRKR's native file access: its status and, while it is missing, the page's one primary action in the same card. */
@Composable
private fun NativeAccessGroup(
    access: StorageAccess,
    colors: KireiColors,
    actions: KireiActions,
) {
    KireiListGroup(colors, SettingsGroupSpacing, title = "KRKR 原生引擎") {
        item {
            Column {
                KireiListRow(StorageAccessPolicy.nativeAccessRow(access.nativeGranted, colors), colors)
                if (!access.nativeGranted) {
                    KireiButton(
                        StorageAccessPolicy.nativeAccessAction(),
                        colors,
                        Modifier.fillMaxWidth().padding(start = KireiSpacing.groupInner, end = KireiSpacing.groupInner, bottom = KireiSpacing.md),
                        KireiButtonOptions(style = KireiButtonStyle.PRIMARY),
                        actions.requestNativeAccess,
                    )
                }
            }
        }
    }
}

/** Status chip: 已授权, or [missing] (a scan root's grant is repaired by choosing the folder again). */
@Composable
private fun AccessChip(
    granted: Boolean,
    colors: KireiColors,
    missing: String = "需要重新授权",
) {
    KireiStatusChip(if (granted) "已授权" else missing, if (granted) KireiStatusTone.POSITIVE else KireiStatusTone.WARNING, colors)
}

/** Storage access as the permission page shows it; re-read every time the launcher resumes. */
internal data class StorageAccess(
    val nativeGranted: Boolean,
    val grantedRoots: Set<String>,
)

/**
 * The grants are read at once; whether each granted folder can still be read (a deleted or moved
 * folder, a removed SD card keep their grant) is checked off the main thread and replaces them.
 */
@Composable
private fun rememberStorageAccess(roots: List<String>): StorageAccess {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var resumes by remember { mutableIntStateOf(0) }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) resumes++ }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val granted = remember(roots, resumes) { StorageAccessPolicy.read(context, roots, verifyReadable = false) }
    val verified by produceState<StorageAccess?>(null, roots, resumes) {
        value = withContext(Dispatchers.IO) { StorageAccessPolicy.read(context, roots, verifyReadable = true) }
    }
    return verified ?: granted
}

/**
 * The same checks the launcher's 权限检查 report uses (LauncherStoragePermission.kt): a root counts
 * as granted only with a persisted read grant and, when [read] verifies, a tree that can be read.
 */
internal object StorageAccessPolicy {
    fun read(
        context: Context,
        roots: List<String>,
        verifyReadable: Boolean,
    ): StorageAccess {
        val persisted =
            runCatching { context.contentResolver.persistedUriPermissions }.getOrDefault(emptyList())
                .filter { it.isReadPermission }
                .mapTo(HashSet()) { it.uri.toString() }
        val granted = roots.filterTo(HashSet()) { root -> root in persisted && (!verifyReadable || readable(context, root)) }
        return StorageAccess(nativeGranted = nativeAccessGranted(context), grantedRoots = granted)
    }

    private fun readable(
        context: Context,
        root: String,
    ): Boolean = runCatching { DocumentFile.fromTreeUri(context, Uri.parse(root))?.canRead() == true }.getOrDefault(false)

    /**
     * The native-access status row. A folder glyph (not a shield, which reads as "protected") on
     * the category's green tile; the chip alone carries the status.
     */
    fun nativeAccessRow(
        granted: Boolean,
        colors: KireiColors,
    ): KireiListRowSpec =
        KireiListRowSpec(
            title = nativeAccessTitle(),
            subtitle = "供 KRKR 引擎读取游戏",
            icon = Icons.Rounded.FolderOpen,
            tile = KireiTileColor.GREEN,
            trailing = KireiRowTrailing.Custom { AccessChip(granted, colors, missing = "需要授权") },
        )

    /** The primary action's label, written out per API level (never 「授权存储权限」). */
    fun nativeAccessAction(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "开启所有文件访问" else "授予存储权限"

    private fun nativeAccessGranted(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Environment.isExternalStorageManager()
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    fun nativeAccessTitle(): String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) "所有文件访问" else "存储权限"
}
