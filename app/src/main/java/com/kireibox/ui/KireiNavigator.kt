package com.kireibox.ui

import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.KrkrGameSettings
import com.kireibox.data.KrkrGameSettingsStore
import kotlinx.coroutines.flow.MutableStateFlow

/** Shows a plain notice (no tone). */
internal fun MutableStateFlow<KireiUiState>.showNotice(message: String) {
    value = value.copy(notice = message)
}

/** Tabs, settings pages and their back stack, the selected game and the transient notice. */
internal class KireiNavigator(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val krkrStore: KrkrGameSettingsStore,
) {
    /** The page opened as a shortcut (root row, cover picker); back from it returns to the root. */
    private var settingsShortcutOrigin: KireiSettingsPage? = null

    fun selectTab(tab: KireiTab) {
        settingsShortcutOrigin = null
        mutableState.value = mutableState.value.copy(tab = tab, settingsPage = KireiSettingsPage.ROOT)
    }

    fun openSettingsPage(page: KireiSettingsPage) {
        settingsShortcutOrigin = null
        mutableState.value = mutableState.value.copy(tab = KireiTab.SETTINGS, settingsPage = page)
    }

    /** A second-level page reached without its parent (root row, cover picker): back goes straight to the root. */
    fun openSettingsShortcut(page: KireiSettingsPage) {
        openSettingsPage(page)
        settingsShortcutOrigin = page
    }

    fun navigateUpSettings() {
        val parent = KireiBackPolicy.settingsBackTarget(mutableState.value.settingsPage, settingsShortcutOrigin)
        settingsShortcutOrigin = null
        mutableState.value = mutableState.value.copy(tab = KireiTab.SETTINGS, settingsPage = parent)
    }

    fun selectedGame(game: Game) {
        mutableState.value =
            mutableState.value.copy(
                selectedGame = game,
                krkrSettings = if (game.engine == EngineType.KIRIKIRI) krkrStore.load(game) else KrkrGameSettings(),
            )
    }

    fun dismissSelectedGame() {
        mutableState.value = mutableState.value.copy(selectedGame = null)
    }

    fun showNotice(message: String) = mutableState.showNotice(message)

    fun clearNotice() {
        mutableState.value = mutableState.value.copy(notice = null, noticeTone = null)
    }

    fun dismissHomeLoadError() {
        mutableState.value = mutableState.value.copy(homeLoadError = null)
    }
}
