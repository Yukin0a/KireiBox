package com.kireibox.ui.library

import com.kireibox.data.CoverSourceMode
import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.GameSearchIndex
import com.kireibox.data.ImmersiveGallerySettingsPolicy
import com.kireibox.data.MetadataRepository
import com.kireibox.data.YukiCoreFacade
import com.kireibox.data.YukiSettingsStore
import com.kireibox.ui.HomeLoadState
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.LatestWinsGate
import com.kireibox.ui.ReloadPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the other state owners ask of the library after they wrote something. */
internal interface LibraryRefresh {
    /** Full reload: games, aliases, hidden games and settings. */
    fun reload()

    suspend fun reloadInternal(settingsGeneration: Long? = null)

    /** A preference was written: publish the new settings snapshot only. */
    fun refreshSettings()

    /** The sort order changed: re-read the ordered game list only. */
    fun reloadOrderedGames()
}

private val LIBRARY_ENGINES =
    setOf(
        EngineType.KIRIKIRI, EngineType.ONS, EngineType.TYRANO, EngineType.ARTEMIS, EngineType.SIGLUS, EngineType.FVP,
        EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2, EngineType.ANDROID_APP, EngineType.WINDOWS,
    )

private fun isLibraryGame(game: Game): Boolean = !game.hidden && game.engine in LIBRARY_ENGINES

/** Reads everything the library shows: visible games with their search index, hidden games and the settings snapshot. */
internal fun loadLibraryPayload(
    core: YukiCoreFacade,
    metadata: MetadataRepository,
): ReloadPayload {
    val games = core.games.getSorted(core.settings.snapshot().sortMode).filter(::isLibraryGame)
    val searchIndex =
        games.associate { game ->
            val aliases =
                if (game.coverUri.isNullOrBlank()) {
                    emptyList()
                } else {
                    CoverSourceMode.entries.flatMap { source ->
                        metadata.get(game.id, source)?.let { item ->
                            buildList {
                                add(item.chineseTitle)
                                add(item.originalTitle)
                                add(item.romanTitle)
                                addAll(item.titleAliases)
                            }
                        }.orEmpty()
                    }
                }
            game.id to GameSearchIndex.build(game, aliases)
        }
    val removedGames = core.games.loadAllIncludingHidden().filter { it.hidden }.sortedByDescending { it.updatedAt }
    return ReloadPayload(games = games, snapshot = core.settings.snapshot(), searchIndex = searchIndex, removedGames = removedGames)
}

/** Owns the library state: games, search index, hidden games and the published settings snapshot. */
internal class KireiLibraryReloadController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val settings: YukiSettingsStore,
    private val loadPayload: suspend () -> ReloadPayload,
    private val listOrderedGames: () -> List<Game>,
    private val onLibraryLoaded: (List<Game>, YukiSettingsStore.Snapshot) -> Unit = { _, _ -> },
) : LibraryRefresh {
    private val settingsGate = LatestWinsGate()
    private var settingsRefreshJob: Job? = null

    override fun reload() {
        scope.launch(Dispatchers.IO) { reloadInternal() }
    }

    /**
     * Settings-only refresh after a preference write: re-reads the settings snapshot and publishes
     * it, without the game list, metadata aliases or hidden games. Latest-wins: a refresh (or a
     * full reload) that read the preferences before a newer write never publishes its settings.
     */
    override fun refreshSettings() {
        val token = settingsGate.issue()
        settingsRefreshJob?.cancel()
        settingsRefreshJob =
            scope.launch(Dispatchers.IO) {
                val snapshot = runCatching { settings.snapshot() }.getOrNull() ?: return@launch
                withContext(Dispatchers.Main) {
                    if (settingsGate.isCurrent(token)) publishSettings(snapshot, mutableState.value.games)
                }
            }
    }

    override fun reloadOrderedGames() {
        scope.launch(Dispatchers.IO) {
            val games = runCatching { listOrderedGames().filter(::isLibraryGame) }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) { mutableState.value = mutableState.value.copy(games = games) }
        }
    }

    override suspend fun reloadInternal(settingsGeneration: Long?) {
        val observedSettings = settingsGeneration ?: settingsGate.current()
        if (mutableState.value.homeLoadState == HomeLoadState.RELOAD_FAILED) {
            mutableState.value = mutableState.value.copy(homeLoadState = HomeLoadState.INITIAL_LOADING, homeLoadError = null)
        }
        val result = runCatching { withContext(Dispatchers.IO) { loadPayload() } }
        result.onSuccess { payload ->
            withContext(Dispatchers.Main) {
                mutableState.value =
                    mutableState.value.copy(
                        games = payload.games,
                        removedGames = payload.removedGames,
                        gameSearchIndex = payload.searchIndex,
                        busy = false,
                        homeLoadState = HomeLoadState.LOADED,
                        homeLoadError = null,
                        pendingCoverReviewCount = pendingCoverReviewCount(payload.games, mutableState.value.coverQueue),
                        coverAttentionCount = coverAttentionCount(payload.games, mutableState.value.coverQueue),
                    )
                // A settings write that happened while this reload ran wins over its older snapshot.
                if (settingsGate.isCurrent(observedSettings)) publishSettings(payload.snapshot, payload.games)
            }
            onLibraryLoaded(payload.games, mutableState.value.settings ?: payload.snapshot)
        }.onFailure { error ->
            withContext(Dispatchers.Main) {
                mutableState.value =
                    mutableState.value.copy(
                        busy = false,
                        homeLoadState = HomeLoadState.RELOAD_FAILED,
                        homeLoadError = error.message ?: "加载失败",
                    )
            }
        }
    }

    /** Publishes [payloadSnapshot]; manual gallery ids that no longer name a game in [games] are dropped (and saved). */
    private fun publishSettings(
        payloadSnapshot: YukiSettingsStore.Snapshot,
        games: List<Game>,
    ) {
        val normalizedManualIds =
            if (games.isEmpty()) {
                payloadSnapshot.immersiveGalleryIds
            } else {
                ImmersiveGallerySettingsPolicy.normalizeIds(payloadSnapshot.immersiveGalleryIds, games.mapTo(linkedSetOf()) { it.id })
            }
        val snapshot =
            if (normalizedManualIds == payloadSnapshot.immersiveGalleryIds) {
                payloadSnapshot
            } else {
                settings.setImmersiveGalleryIds(normalizedManualIds)
                payloadSnapshot.copy(immersiveGalleryIds = normalizedManualIds)
            }
        mutableState.value =
            mutableState.value.copy(
                settings = snapshot,
                immersiveGalleryMode = snapshot.immersiveGalleryMode,
                immersiveGalleryIds = snapshot.immersiveGalleryIds,
                immersiveGallerySource = snapshot.immersiveGallerySource,
                immersiveGalleryStrategy = snapshot.immersiveGalleryStrategy,
                immersiveGalleryCount = snapshot.immersiveGalleryCount,
            )
    }
}
