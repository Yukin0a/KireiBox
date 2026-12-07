package com.kireibox.ui.library

import android.net.Uri
import com.kireibox.data.GameRepository
import com.kireibox.data.ScanImportSummary
import com.kireibox.data.YukiCoreFacade
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.UndoScanRootRemoval
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.withNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class KireiScanRootController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val core: YukiCoreFacade,
    private val repository: GameRepository,
    private val library: LibraryRefresh,
) {
    private val foregroundRefreshGate = ForegroundRefreshGate()

    /** 目录自动更新: rescans the enabled roots when the launcher comes back (at most one pass at a time). */
    fun refreshOnForeground() {
        scope.launch(Dispatchers.IO) {
            val snapshot = core.settings.snapshot()
            if (!snapshot.autoScanOnStartup) return@launch
            if (!foregroundRefreshGate.tryStart()) return@launch
            try {
                val roots = DirectoryAutoRefreshPolicy.enabledRoots(snapshot.scanRoots, snapshot.scanRootEnabled)
                if (roots.isEmpty()) return@launch
                var failed = 0
                var pruned = 0
                var total = ScanImportSummary()
                roots.forEach { root ->
                    val parsed = runCatching { Uri.parse(root) }.getOrNull()
                    if (parsed == null) {
                        failed += 1
                        return@forEach
                    }
                    val report =
                        runCatching { core.scanUntilMatch(parsed) }.getOrElse {
                            failed += 1
                            return@forEach
                        }
                    total += core.importScan(report, snapshot.keepRemovedGamesHiddenOnRefresh)
                    pruned += core.pruneMissingGames(parsed, report)
                }
                val message = DirectoryAutoRefreshPolicy.notice(total, failed, pruned)
                val tone = DirectoryAutoRefreshPolicy.noticeTone(total, failed, pruned)
                withContext(Dispatchers.Main) {
                    if (message != null) mutableState.value = mutableState.value.withNotice(message, tone)
                }
                library.reloadInternal()
            } finally {
                foregroundRefreshGate.finish()
            }
        }
    }

    fun addScanRoot(uri: Uri) = addOrReplaceScanRoot(uri, null)

    fun replaceScanRoot(
        previousRoot: String?,
        uri: Uri
    ) = addOrReplaceScanRoot(uri, previousRoot)

    private fun addOrReplaceScanRoot(
        uri: Uri,
        previousRoot: String?
    ) {
        scope.launch(Dispatchers.IO) {
            mutableState.value = mutableState.value.copy(busy = true)
            val change = core.settings.addOrReplaceScanRoot(uri.toString(), previousRoot)
            var foundGames = 0
            val result =
                runCatching {
                    check(change != null) { "目录路径无效" }
                    val report = core.scanUntilMatch(uri)
                    foundGames = report.results.size
                    // Adding or re-authorizing a directory is an explicit user action, so the games
                    // the scan finds are imported visible again even if they were hidden when the
                    // same directory was removed earlier. `keepRemovedGamesHiddenOnRefresh` only
                    // governs the background directory auto-refresh (KireiSettingsController).
                    core.importScan(report, keepRemovedHidden = false)
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            busy = false,
                            notice =
                                if (change?.replaced == true) {
                                    "目录已更新：发现 $foundGames 个游戏"
                                } else {
                                    "扫描完成：发现 $foundGames 个游戏"
                                },
                        )
                    } else {
                        mutableState.value.copy(busy = false).withNotice(result.exceptionOrNull()?.message ?: "扫描目录失败", NoticeTone.ERROR)
                    }
            }
            library.reloadInternal()
        }
    }

    fun removeScanRoot(root: String) {
        scope.launch(Dispatchers.IO) {
            val snapshot = core.settings.snapshot()
            val affected = repository.gamesUnderRoot(root).map { it.id }
            val result =
                runCatching {
                    if (affected.isNotEmpty()) repository.setGamesHidden(affected, true)
                    check(core.settings.removeScanRoot(root) != null) { "扫描目录不存在" }
                    UndoScanRootRemoval(
                        root = root,
                        previousRoots = snapshot.scanRoots,
                        previousEnabled = snapshot.scanRootEnabled,
                        gameIds = affected,
                    )
                }.onFailure {
                    if (affected.isNotEmpty()) runCatching { repository.setGamesHidden(affected, false) }
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            undoScanRootRemoval = result.getOrNull(),
                            notice = null,
                        )
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "移除扫描目录失败", NoticeTone.ERROR)
                    }
            }
            if (result.isSuccess) library.reloadInternal()
        }
    }

    fun undoScanRootRemoval() {
        val undo = mutableState.value.undoScanRootRemoval ?: return
        scope.launch(Dispatchers.IO) {
            val result =
                runCatching {
                    core.settings.replaceScanRoots(undo.previousRoots, undo.previousEnabled)
                    if (undo.gameIds.isNotEmpty()) repository.setGamesHidden(undo.gameIds, false)
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(undoScanRootRemoval = null, notice = "已恢复扫描目录")
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "恢复扫描目录失败", NoticeTone.ERROR)
                    }
            }
            if (result.isSuccess) library.reloadInternal()
        }
    }

    fun dismissUndoScanRootRemoval() {
        mutableState.value = mutableState.value.copy(undoScanRootRemoval = null)
    }
}
