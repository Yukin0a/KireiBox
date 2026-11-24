package com.kireibox.ui.library

import com.kireibox.data.EngineType
import com.kireibox.data.ExternalShortcutIdentity
import com.kireibox.data.Game
import com.kireibox.data.GameLibraryOrdering
import com.kireibox.data.GamePlayState
import com.kireibox.data.GameRepository
import com.kireibox.data.YukiSettingsStore
import com.kireibox.ui.ExternalShortcutPickerUi
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.UndoRemoval
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.withNotice
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class KireiLibraryMutationController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val scope: CoroutineScope,
    private val settings: YukiSettingsStore,
    private val repository: GameRepository,
    private val library: LibraryRefresh,
) {
    /** Per-game NSFW cover blur; an explicit choice wins over later metadata refreshes. */
    fun toggleNsfwCover(game: Game) {
        if (game.id <= 0L) return
        scope.launch(Dispatchers.IO) {
            val updated = game.copy(nsfw = !game.nsfw, updatedAt = System.currentTimeMillis())
            val result =
                runCatching {
                    check(repository.update(updated) == 1) { "保存 NSFW 封面设置失败" }
                    settings.markNsfwDetected(game.id)
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            games = mutableState.value.games.map { if (it.id == updated.id) updated else it },
                            selectedGame = mutableState.value.selectedGame?.let { if (it.id == updated.id) updated else it },
                            notice = if (updated.nsfw) "NSFW 封面模糊已开启" else "NSFW 封面模糊已关闭",
                        )
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "保存 NSFW 封面设置失败", NoticeTone.ERROR)
                    }
            }
        }
    }

    /** 未玩 / 在玩 / 已通关, picked in the game's sheet; the sheet stays open on the updated game. */
    fun setPlayState(
        game: Game,
        state: GamePlayState,
    ) {
        if (game.id <= 0L) return
        val stored = GamePlayState.storedFor(game, state)
        if (stored == game.playStatus) return
        val updated = game.copy(playStatus = stored, updatedAt = System.currentTimeMillis())

        // Optimistic: the marker moves under the finger; a failed save puts the old game back.
        fun apply(g: Game) {
            mutableState.value =
                mutableState.value.copy(
                    games = mutableState.value.games.map { if (it.id == g.id) g else it },
                    selectedGame = mutableState.value.selectedGame?.let { if (it.id == g.id) g else it },
                )
        }
        apply(updated)
        scope.launch(Dispatchers.IO) {
            val saved = runCatching { repository.update(updated) == 1 }.getOrDefault(false)
            if (!saved) {
                withContext(Dispatchers.Main) {
                    apply(game)
                    mutableState.value = mutableState.value.withNotice("游玩状态保存失败", NoticeTone.ERROR)
                }
            }
        }
    }

    fun renameGame(
        game: Game,
        title: String
    ) {
        val normalized = title.trim()
        if (normalized.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            game.title = normalized
            game.updatedAt = System.currentTimeMillis()
            repository.update(game)
            withContext(Dispatchers.Main) {
                mutableState.value = mutableState.value.copy(selectedGame = null, notice = "游戏名称已更新")
            }
            library.reloadInternal()
        }
    }

    fun toggleFavorite(game: Game) {
        scope.launch(Dispatchers.IO) {
            val updated = game.copy(favorite = !game.favorite, updatedAt = System.currentTimeMillis())
            val result =
                runCatching {
                    check(repository.update(updated) == 1) { "收藏状态保存失败" }
                    if (mutableState.value.settings?.sortMode == com.kireibox.data.YukiSettingsStore.SORT_MANUAL) {
                        check(repository.appendManualOrder(updated.id, updated.favorite)) { "收藏排序保存失败" }
                    }
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            selectedGame = null,
                            notice = if (updated.favorite) "已收藏并置顶" else "已取消收藏"
                        )
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "收藏状态保存失败", NoticeTone.ERROR)
                    }
            }
            if (result.isSuccess) library.reloadInternal()
        }
    }

    fun removeFromLibrary(game: Game) {
        val originalIndex = mutableState.value.games.indexOfFirst { it.id == game.id }.coerceAtLeast(0)
        scope.launch(Dispatchers.IO) {
            val hiddenGame = game.copy(hidden = true, updatedAt = System.currentTimeMillis())
            val result =
                runCatching {
                    check(repository.update(hiddenGame) == 1) { "无法移出游戏库" }
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            games = mutableState.value.games.filterNot { it.id == game.id },
                            removedGames =
                                (mutableState.value.removedGames + hiddenGame)
                                    .distinctBy { it.id }
                                    .sortedByDescending { it.updatedAt },
                            externalShortcutPicker =
                                markShortcutImported(
                                    mutableState.value.externalShortcutPicker,
                                    game,
                                    imported = false,
                                ),
                            selectedGame = null,
                            undoRemoval = UndoRemoval(game.copy(hidden = false), originalIndex),
                            notice = null
                        )
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "无法移出游戏库", NoticeTone.ERROR)
                    }
            }
        }
    }

    fun undoLastRemoval() {
        val undo = mutableState.value.undoRemoval ?: return
        scope.launch(Dispatchers.IO) {
            val restoredGame = undo.game.copy(hidden = false, updatedAt = System.currentTimeMillis())
            val result = runCatching { check(repository.update(restoredGame) == 1) { "恢复失败" } }
            withContext(Dispatchers.Main) {
                if (result.isSuccess) {
                    val restored =
                        mutableState.value.games.toMutableList().apply {
                            if (none { it.id == restoredGame.id }) add(undo.index.coerceIn(0, size), restoredGame)
                        }
                    mutableState.value =
                        mutableState.value.copy(
                            games = GameLibraryOrdering.sorted(restored, mutableState.value.settings?.sortMode.orEmpty()),
                            removedGames = mutableState.value.removedGames.filterNot { it.id == restoredGame.id },
                            externalShortcutPicker =
                                markShortcutImported(
                                    mutableState.value.externalShortcutPicker,
                                    restoredGame,
                                    imported = true,
                                ),
                            undoRemoval = null,
                            notice = "已恢复 ${restoredGame.title ?: "游戏"}"
                        )
                } else {
                    mutableState.value = mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "恢复失败", NoticeTone.ERROR)
                }
            }
        }
    }

    fun dismissUndoRemoval() {
        mutableState.value = mutableState.value.copy(undoRemoval = null)
    }

    fun saveManualOrder(
        favoriteIds: List<Long>,
        regularIds: List<Long>
    ) {
        val before = mutableState.value.games
        val favoriteOrder = favoriteIds.withIndex().associate { it.value to (it.index + 1L) * 1024L }
        val regularOrder = regularIds.withIndex().associate { it.value to (it.index + 1L) * 1024L }
        val optimistic =
            before.map { game ->
                val order = if (game.favorite) favoriteOrder[game.id] else regularOrder[game.id]
                if (order == null) game else game.copy(manualOrder = order)
            }
        mutableState.value =
            mutableState.value.copy(
                games = GameLibraryOrdering.sorted(optimistic, com.kireibox.data.YukiSettingsStore.SORT_MANUAL),
            )
        scope.launch(Dispatchers.IO) {
            val result =
                runCatching {
                    repository.reorderManualGroups(favoriteIds, regularIds)
                    settings.putString(
                        com.kireibox.data.YukiSettingsStore.KEY_SORT_MODE,
                        com.kireibox.data.YukiSettingsStore.SORT_MANUAL,
                    )
                }
            if (result.isSuccess) {
                library.reloadInternal()
            } else {
                withContext(Dispatchers.Main) {
                    mutableState.value =
                        mutableState.value.copy(games = before).withNotice(result.exceptionOrNull()?.message ?: "自定义排序保存失败", NoticeTone.ERROR)
                }
            }
        }
    }

    fun setArtemisVersion(
        game: Game,
        version: com.kireibox.launch.ArtemisVersion
    ) {
        if (game.id <= 0L || game.engine != EngineType.ARTEMIS) return
        scope.launch(Dispatchers.IO) {
            val updated =
                game.copy(
                    emulatorPackage = version.emulatorPackage,
                    updatedAt = System.currentTimeMillis(),
                )
            val result =
                runCatching {
                    check(repository.update(updated) == 1) { "保存 Artemis 版本失败" }
                }
            withContext(Dispatchers.Main) {
                mutableState.value =
                    if (result.isSuccess) {
                        mutableState.value.copy(
                            games = mutableState.value.games.map { if (it.id == updated.id) updated else it },
                            selectedGame = updated,
                            notice = "Artemis 版本已设为 ${version.displayName}",
                        )
                    } else {
                        mutableState.value.withNotice(result.exceptionOrNull()?.message ?: "保存 Artemis 版本失败", NoticeTone.ERROR)
                    }
            }
        }
    }

    private fun markShortcutImported(
        picker: ExternalShortcutPickerUi?,
        game: Game,
        imported: Boolean,
    ): ExternalShortcutPickerUi? {
        val identity = ExternalShortcutIdentity.fromGame(game) ?: return picker
        val key = "${identity.userId}/${identity.packageName}/${identity.shortcutId}"
        return picker?.copy(
            entries =
                picker.entries.map { entry ->
                    if (entry.stableKey == key) entry.copy(imported = imported) else entry
                },
            selectedKeys = if (imported) picker.selectedKeys - key else picker.selectedKeys,
        )
    }
}
