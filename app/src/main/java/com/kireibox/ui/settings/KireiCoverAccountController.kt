package com.kireibox.ui.settings

import com.kireibox.data.CoverAccounts
import com.kireibox.data.CoverSourceHealth
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.CoverTaskQueue
import com.kireibox.data.YukiSettingsStore
import com.kireibox.ui.AutoCoverSchedulingGate
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.library.KireiCoverPickerController
import com.kireibox.ui.library.LibraryRefresh
import com.kireibox.ui.showNotice
import com.kireibox.ui.withNotice
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val PROFILE_RETRY_MS = 10 * 60 * 1000L

@Suppress("LongParameterList") // explicit dependencies instead of a back-reference to the ViewModel
internal class KireiCoverAccountController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val settings: YukiSettingsStore,
    private val accounts: CoverAccounts,
    private val coverQueue: CoverTaskQueue,
    private val autoCoverGate: AutoCoverSchedulingGate,
    private val library: LibraryRefresh,
    private val picker: KireiCoverPickerController,
    private val playtime: KireiPlaytimeSyncController,
) {
    private var accountJob: Job? = null
    private val profileAttemptAt = mutableMapOf<CoverSourceMode, Long>()

    fun setMetadataSource(source: CoverSourceMode) {
        if (!source.isActive) return
        if (!accounts.canSearch(source)) {
            mutableState.showNotice("请先连接自己的 ${source.label} 账号")
            return
        }
        settings.putString(com.kireibox.data.YukiSettingsStore.KEY_METADATA_SOURCE, source.key)
        library.reload()
    }

    fun setNsfwBlurEnabled(value: Boolean) {
        settings.setNsfwBlurEnabled(value)
        library.refreshSettings()
    }

    /** Toggles the hybrid background auto-match path (off = legacy single-source flow). */
    fun setCoverHybridAutoMatch(value: Boolean) {
        settings.setCoverHybridAutoMatch(value)
        autoCoverGate.reset()
        library.reload()
    }

    /** Strict L2: only lexical evidence may auto-bind; the cross-source rule is disabled. */
    fun setCoverStrictL2(value: Boolean) {
        settings.setCoverStrictL2(value)
        autoCoverGate.reset()
        library.reload()
    }

    /** Gate the background automatic cover task on an unmetered/Wi-Fi network. */
    fun setCoverAutoMatchWifiOnly(value: Boolean) {
        settings.setCoverAutoMatchWifiOnly(value)
        autoCoverGate.reset()
        library.reload()
    }

    fun setBangumiToken(token: String) {
        accountJob?.cancel()
        mutableState.value = mutableState.value.copy(accountBusy = true)
        accountJob =
            scope.launch {
                try {
                    com.kireibox.data.MetadataRequests.run(CoverSourceMode.BANGUMI) { accounts.connectBangumi(token) }
                    autoCoverGate.reset()
                    library.reload()
                    mutableState.showNotice("Bangumi 账号已连接")
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Exception text ("Token 无效或已过期…") carries no failure wording: tag the tone.
                    mutableState.value = mutableState.value.withNotice(error.message ?: "账号验证失败", NoticeTone.ERROR)
                } finally {
                    mutableState.value = mutableState.value.copy(accountBusy = false)
                }
            }
    }

    fun cancelAccountConnection() {
        accountJob?.cancel()
    }

    /**
     * NextMoe's id_token carries no user name, so a fresh login (or an account saved before this fix)
     * shows a stand-in until the userinfo endpoint answers. Cosmetic: failures are silent and retried
     * at most once per [PROFILE_RETRY_MS]. [force] (right after a login) skips both checks so a renamed
     * account is picked up too.
     */
    fun refreshCoverProfile(
        source: CoverSourceMode,
        force: Boolean = false,
    ) {
        val now = System.currentTimeMillis()
        if (!force && (!accounts.needsProfile(source) || now - (profileAttemptAt[source] ?: 0L) < PROFILE_RETRY_MS)) return
        profileAttemptAt[source] = now
        scope.launch(Dispatchers.IO) { runCatching { accounts.refreshProfile(source) } }
    }

    fun disconnectCoverAccount(source: CoverSourceMode) {
        coverQueue.removeSource(source)
        if (mutableState.value.coverSearch?.source == source) {
            picker.cancelSearchAndSave()
            mutableState.value = mutableState.value.copy(coverSearch = mutableState.value.coverSearch?.copy(loading = false, saving = false, candidates = emptyList(), selectedKey = null))
        }
        scope.launch(Dispatchers.IO) {
            val result = runCatching { accounts.disconnect(source) }
            withContext(Dispatchers.Main) {
                mutableState.showNotice(if (result.isSuccess) "${source.label} 已断开" else "清除账号失败，请重试")
                playtime.onAccountChanged(source)
            }
        }
    }

    fun completeCoverLogin(
        source: CoverSourceMode,
        success: Boolean,
        message: String,
        selectDefault: Boolean
    ) {
        // The login activity already knows the outcome; "授权已取消/已超时" must not read as success.
        mutableState.value = mutableState.value.withNotice(message, if (success) NoticeTone.SUCCESS else NoticeTone.WARNING)
        if (!success) return
        refreshCoverProfile(source, force = true)
        playtime.onAccountChanged(source)
        autoCoverGate.reset()
        library.reload()
        if (selectDefault) setMetadataSource(source)
        // The picker is always hybrid, so a freshly connected source must re-run the whole search.
        if (mutableState.value.coverSearch != null) picker.retryCoverSearch()
    }

    /** Persists a custom Bangumi API base (empty = automatic official → mirror fallback). */
    fun setBangumiApiBase(base: String) {
        settings.setBangumiApiBase(base)
        // A new mirror must be probed immediately instead of waiting out the old host's cooldown.
        CoverSourceHealth.reset()
        mutableState.value =
            mutableState.value.copy(
                settings = mutableState.value.settings?.copy(bangumiApiBase = base.trim()),
            )
        mutableState.showNotice(if (base.isBlank()) "Bangumi 镜像地址已设为自动" else "Bangumi 镜像地址已保存")
    }
}
