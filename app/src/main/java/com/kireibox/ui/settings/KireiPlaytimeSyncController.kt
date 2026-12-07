package com.kireibox.ui.settings

import com.kireibox.data.CoverAccounts
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.GameRepository
import com.kireibox.data.NextmoePlaytimeSync
import com.kireibox.data.PlaySessionRepository
import com.kireibox.ui.KireiNavigator
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.library.CoverPickerOrigin
import com.kireibox.ui.library.KireiCoverPickerController
import com.kireibox.ui.library.LibraryRefresh
import com.kireibox.ui.showNotice
import com.kireibox.ui.withNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * NextMoe playtime sync (doc §5): mirrors the engine's status into the UI state, schedules a sync
 * whenever the launcher comes back (sessions settle there), and runs the user's confirmations.
 */
@Suppress("LongParameterList") // explicit dependencies instead of a back-reference to the ViewModel
internal class KireiPlaytimeSyncController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val sync: NextmoePlaytimeSync,
    private val accounts: CoverAccounts,
    private val repository: GameRepository,
    private val sessions: PlaySessionRepository,
    private val library: LibraryRefresh,
    private val navigation: KireiNavigator,
    private val picker: KireiCoverPickerController,
) {
    fun loadPrivacy() {
        scope.launch {
            val value = withContext(Dispatchers.IO) { runCatching { sync.privacy() }.getOrNull() }
            mutableState.value = mutableState.value.copy(playRecordsPrivate = value)
        }
    }

    fun setPrivacy(value: Boolean) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { sync.setPrivacy(value) } }
            mutableState.value =
                if (result.isSuccess) {
                    mutableState.value.copy(playRecordsPrivate = value)
                } else {
                    mutableState.value.withNotice("隐私设置未保存，请稍后重试", NoticeTone.ERROR)
                }
        }
    }

    fun ignoreCloud(workId: String) {
        scope.launch {
            withContext(Dispatchers.IO) { sync.ignoreCloud(workId) }
            library.reload()
            loadAttention()
        }
    }

    fun undoCloud(gameId: Long) {
        scope.launch {
            withContext(Dispatchers.IO) { sync.undo(gameId) }
            library.reload()
            loadAttention()
        }
    }

    /** 调整时长: add [minutes] or set the total to them; lowering the total is reported to NextMoe as an edit. */
    fun adjustPlaytime(
        gameId: Long,
        minutes: Int,
        add: Boolean,
    ) {
        scope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    sync.editLocal(gameId) {
                        val old = repository.findById(gameId)?.totalPlayTime ?: 0L
                        if (add) {
                            sessions.addManualPlayTime(gameId, minutes * 60_000L)
                        } else {
                            sessions.setManualPlayTimeForGame(gameId, minutes * 60_000L)
                        }
                        !add && minutes * 60_000L < old
                    }
                }
            }.onFailure { mutableState.value = mutableState.value.withNotice("调整时长失败，请重试", NoticeTone.ERROR) }
            library.reload()
            loadAttention()
        }
    }

    fun start() {
        scope.launch {
            var wasRunning = false
            sync.status.collect { status ->
                mutableState.value = mutableState.value.copy(playtimeSync = status)
                // A finished sync may have changed which games wait for the user.
                if (!status.running && mutableState.value.settingsPage == KireiSettingsPage.COVERS) loadAttention()
                // Time played on another device was brought in: show the new totals.
                if (wasRunning && !status.running && status.problem == null) {
                    library.reload()
                    mutableState.showNotice("已同步：上传 ${status.uploaded} 款，拉取 ${status.pulled} 款，${status.summary.needsConfirm + status.summary.rejected} 款需要处理")
                }
                wasRunning = status.running
            }
        }
        scope.launch {
            mutableState.map { state -> state.games.map { Triple(it.id, it.coverUri, it.title) } to state.coverQueue.toString() }.distinctUntilChanged().collect {
                if (connected()) sync.schedule(3_000L)
            }
        }
        sync.refreshSummary()
    }

    fun onAppForeground() {
        if (connected()) sync.schedule()
    }

    /** 同步数据 / 立即同步. Without a usable NextMoe account it opens the account page instead. */
    fun syncNow() {
        when {
            !connected() -> {
                navigation.openSettingsShortcut(KireiSettingsPage.COVER_ACCOUNTS)
                mutableState.showNotice("登录 NextMoe 后即可同步游玩时长")
            }
            !sync.enabled() -> navigation.openSettingsPage(KireiSettingsPage.COVERS)
            else -> sync.syncNow()
        }
    }

    fun setEnabled(value: Boolean) = sync.setEnabled(value)

    fun loadAttention() {
        scope.launch {
            val accountId = accounts.status.value[CoverSourceMode.NEXTMOE]?.id
            val games = withContext(Dispatchers.IO) { runCatching { sync.attention() }.getOrDefault(emptyList()) }
            val details = withContext(Dispatchers.IO) { Triple(sync.cloud(), sync.library(), sync.history()) }
            if (accountId != accounts.status.value[CoverSourceMode.NEXTMOE]?.id) return@launch
            mutableState.value = mutableState.value.copy(playtimeAttention = games, cloudPlaytimes = details.first, playtimeLibrary = details.second, playtimeHistory = details.third)
        }
    }

    fun confirm(
        gameId: Long,
        workId: String,
    ) {
        scope.launch {
            val result = withContext(Dispatchers.IO) { runCatching { sync.confirm(gameId, workId) } }
            mutableState.showNotice(if (result.isSuccess) "作品绑定成功" else "绑定失败，请稍后重试")
            loadAttention()
        }
    }

    /** 选择作品: decide this game again after the user picks a cover (a NextMoe pick binds it). */
    fun pickWork(gameId: Long) {
        val game = mutableState.value.games.firstOrNull { it.id == gameId } ?: return
        scope.launch {
            withContext(Dispatchers.IO) { runCatching { sync.forget(gameId) } }
            picker.openCoverSearch(game, CoverPickerOrigin.GAME_MENU)
        }
    }

    /** After a NextMoe login the first sync runs at once; after a sign-out the status line is re-read. */
    fun onAccountChanged(source: CoverSourceMode) {
        if (source != CoverSourceMode.NEXTMOE) return
        mutableState.value =
            mutableState.value.copy(
                cloudPlaytimes = emptyList(),
                playtimeLibrary = emptyList(),
                playtimeAttention = emptyList(),
                playtimeHistory = emptyList(),
                playRecordsPrivate = null
            )
        if (connected()) sync.syncNow() else sync.refreshSummary()
    }

    private fun connected(): Boolean = accounts.status.value[CoverSourceMode.NEXTMOE]?.let { it.connected && !it.needsReauth } == true
}
