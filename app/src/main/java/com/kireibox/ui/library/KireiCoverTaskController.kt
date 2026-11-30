package com.kireibox.ui.library

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import com.kireibox.data.CoverAccounts
import com.kireibox.data.CoverAutoMatchNetworkPolicy
import com.kireibox.data.CoverBindingCompletion
import com.kireibox.data.CoverCandidateAggregator
import com.kireibox.data.CoverCandidateEvidence
import com.kireibox.data.CoverNoMatchStore
import com.kireibox.data.CoverQueueUiState
import com.kireibox.data.CoverSourceHealth
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.CoverSourcePriority
import com.kireibox.data.CoverTaskQueue
import com.kireibox.data.CoverTaskSchedulingPolicy
import com.kireibox.data.CoverTaskStatus
import com.kireibox.data.Game
import com.kireibox.data.YukiSettingsStore
import com.kireibox.data.toCandidate
import com.kireibox.ui.AutoCoverSchedulingGate
import com.kireibox.ui.CoverSearchUi
import com.kireibox.ui.KireiUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

@Suppress("LongParameterList") // explicit dependencies instead of a back-reference to the ViewModel
internal class KireiCoverTaskController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val settings: YukiSettingsStore,
    private val accounts: CoverAccounts,
    private val coverQueue: CoverTaskQueue,
    private val coverNoMatchStore: CoverNoMatchStore,
    private val autoCoverGate: AutoCoverSchedulingGate,
    private val library: LibraryRefresh,
    private val app: Application,
) {
    private var bindingRefreshJob: Job? = null

    /**
     * After a library load: queue automatic cover searches for games without covers when the
     * sources, network policy and scheduling gate allow it.
     */
    fun onLibraryLoaded(
        games: List<Game>,
        settings: YukiSettingsStore.Snapshot,
    ) {
        val source = CoverSourceMode.fromStored(settings.metadataSource)
        if (!canRunAutomaticCoverSearch(source, settings.coverHybridAutoMatch)) return
        // Wi-Fi-only is checked before the scheduling gate so a metered reload does not consume the
        // gate and block a later unmetered pass.
        if (!CoverAutoMatchNetworkPolicy.shouldRun(isOnUnmeteredNetwork(), settings.coverAutoMatchWifiOnly) ||
            !autoCoverGate.shouldSchedule(games, source, settings.bangumiToken)
        ) {
            return
        }
        val previousMisses = coverNoMatchStore.snapshot()
        CoverTaskSchedulingPolicy.requests(games, source)
            .filterNot { request -> CoverNoMatchStore.key(request.gameId, request.title) in previousMisses }
            .forEach(coverQueue::enqueue)
    }

    /**
     * Whether the automatic pass may run at all. In hybrid mode any anonymous source (Bangumi/VNDB)
     * is enough, so a default source that merely needs a login must not disable cover matching —
     * that is the "nothing is logged in" case. In the legacy single-source path the selected source
     * is the only one queried, so it must itself be searchable.
     */
    private fun canRunAutomaticCoverSearch(
        source: CoverSourceMode,
        hybridAutoMatch: Boolean,
    ): Boolean = if (hybridAutoMatch) CoverSourceMode.active.any { accounts.canSearch(it) } else accounts.canSearch(source)

    /** True when the active data network is available and unmetered (Wi-Fi/Ethernet, or a VPN over them). */
    private fun isOnUnmeteredNetwork(): Boolean {
        val manager = app.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val capabilities = manager.getNetworkCapabilities(manager.activeNetwork)
        return capabilities != null &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            !manager.isActiveNetworkMetered
    }

    /** A cover chosen in the picker is on disk: settle its queue row and show it at once, without a reload. */
    internal fun resolvePersistedCoverImmediately(
        gameId: Long,
        mode: String,
        persistedCoverUri: String?,
        keepCompletedRow: Boolean,
        nsfw: Boolean? = null,
    ): KireiUiState {
        coverQueue.resolvePersistedCover(gameId, keepCompletedRow)
        val queue = coverQueue.state.value
        val games =
            mutableState.value.games.map { game ->
                if (game.id == gameId) {
                    game.copy(
                        coverUri = persistedCoverUri,
                        coverPersistUri = persistedCoverUri,
                        coverSourceType = if (persistedCoverUri == null) 0 else 1,
                        vndbBindingMode = mode,
                        nsfw = nsfw ?: game.nsfw,
                    )
                } else {
                    game
                }
            }
        return mutableState.value.copy(
            games = games,
            coverQueue = queue,
            coverTaskGameIds = queue.tasks.filter { it.status in ACTIVE_COVER_QUEUE_STATUSES }.mapTo(linkedSetOf()) { it.gameId },
            pendingCoverCount = queue.pendingCount,
            pendingCoverReviewCount = pendingCoverReviewCount(games, queue),
            coverAttentionCount = coverAttentionCount(games, queue),
        )
    }

    internal fun applyCoverQueueState(snapshot: CoverQueueUiState) {
        mutableState.value =
            mutableState.value.copy(
                coverQueue = snapshot,
                coverTaskGameIds =
                    snapshot.tasks
                        .filter { it.status in ACTIVE_COVER_QUEUE_STATUSES }
                        .mapTo(linkedSetOf()) { it.gameId },
                pendingCoverCount = snapshot.pendingCount,
                pendingCoverReviewCount = pendingCoverReviewCount(mutableState.value.games, snapshot),
                coverAttentionCount = coverAttentionCount(mutableState.value.games, snapshot),
            )
    }

    internal fun scheduleBindingRefresh(completion: CoverBindingCompletion) {
        if (!completion.success) return
        bindingRefreshJob?.cancel()
        bindingRefreshJob =
            scope.launch {
                delay(BINDING_REFRESH_DEBOUNCE_MS)
                library.reloadInternal()
            }
    }

    /** [games] is the library as it is now: tasks of any game outside it are dropped (see [CoverTaskQueue.retainGames]). */
    fun retainLibraryGames(games: List<Game>) = coverQueue.retainGames(games.mapTo(HashSet()) { it.id })

    fun suspendForEngineHandoff() = coverQueue.suspendForGame()

    fun resumeAfterEngineHandoff() = coverQueue.resumeAfterGame()

    fun pauseCoverQueue() {
        settings.setCoverQueuePaused(true)
        coverQueue.pause()
    }

    fun resumeCoverQueue() {
        settings.setCoverQueuePaused(false)
        coverQueue.resume()
    }

    fun cancelCoverTask(gameId: Long) = coverQueue.cancel(gameId)

    fun retryCoverTask(gameId: Long) {
        // An explicit retry must probe every source again instead of honouring the health cooldown
        // that parked a previously-unreachable source — otherwise 重试 fails instantly for 5 minutes.
        CoverSourceHealth.reset()
        coverQueue.retry(gameId)
    }

    fun dismissCoverTaskSessionRows() = coverQueue.dismissSessionRows()

    fun openCoverTaskCenter() {
        mutableState.value = mutableState.value.copy(taskCenterOpen = true)
    }

    fun closeCoverTaskCenter() {
        mutableState.value = mutableState.value.copy(taskCenterOpen = false)
    }

    fun openCoverReview(gameId: Long) {
        val task = mutableState.value.coverQueue.tasks.firstOrNull { it.gameId == gameId } ?: return
        if (task.status != CoverTaskStatus.NEEDS_REVIEW) return
        val game = mutableState.value.games.firstOrNull { it.id == gameId } ?: return
        val order = CoverSourcePriority.savedOrder(app).filter { accounts.canSearch(it) }
        val candidates =
            CoverCandidateEvidence.decorate(
                query = game.title.orEmpty(),
                candidates =
                    CoverCandidateAggregator.aggregate(
                        coverQueue.candidates(gameId).map { it.toCandidate(task.source) },
                        order,
                    ),
                order = order,
            )
        mutableState.value =
            mutableState.value.copy(
                taskCenterOpen = false,
                coverSearch =
                    CoverSearchUi(
                        game = game, source = task.source, keyword = game.title.orEmpty(), candidates = candidates,
                        selectedKey = candidates.firstOrNull()?.key, origin = CoverPickerOrigin.TASK_CENTER,
                        originalBindingMode = game.vndbBindingMode,
                        hadCoverOnEntry = !game.coverUri.isNullOrBlank(),
                    )
            )
    }
}
