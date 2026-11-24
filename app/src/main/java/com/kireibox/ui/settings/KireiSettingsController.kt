package com.kireibox.ui.settings

import android.app.Application
import com.kireibox.data.AccentChoice
import com.kireibox.data.DevLogger
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.ImmersiveGallerySettingsPolicy
import com.kireibox.data.ImmersiveVisualSettings
import com.kireibox.data.MotionMode
import com.kireibox.data.OrientationMode
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.data.ThemeMode
import com.kireibox.data.ThemeModePolicy
import com.kireibox.data.YukiSettingsStore
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.library.LibraryRefresh
import kotlinx.coroutines.flow.MutableStateFlow

internal class KireiSettingsController(
    private val mutableState: MutableStateFlow<KireiUiState>,
    private val settings: YukiSettingsStore,
    private val library: LibraryRefresh,
    private val app: Application,
) {
    fun setSortMode(mode: String) {
        settings.putString(com.kireibox.data.YukiSettingsStore.KEY_SORT_MODE, mode)
        library.refreshSettings()
        library.reloadOrderedGames()
    }

    fun setUseBuiltinFileChooser(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_USE_BUILTIN_FILE_CHOOSER, value)
        library.refreshSettings()
    }

    fun setShelfStripRight(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_SHELF_STRIP_RIGHT, value)
        library.refreshSettings()
    }

    fun setHideTitleTags(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_HIDE_TITLE_TAGS, value)
        com.kireibox.data.GameTitles.stripTags = value
        library.reload()
    }

    fun setAutoScanOnStartup(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_AUTO_SCAN_ON_STARTUP, value)
        library.refreshSettings()
    }

    fun setKeepRemovedGamesHiddenOnRefresh(value: Boolean) {
        settings.putBoolean(
            com.kireibox.data.YukiSettingsStore.KEY_KEEP_REMOVED_GAMES_HIDDEN_ON_REFRESH,
            value,
        )
        library.refreshSettings()
    }

    fun setKrEngineVersion(value: String) {
        settings.putString(com.kireibox.data.YukiSettingsStore.KEY_KR_ENGINE_VERSION, value)
        library.refreshSettings()
    }

    fun setKrCompat(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_KR_COMPAT_MODE, value)
        library.refreshSettings()
    }

    fun setArtemisScopedSaveDir(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_ARTEMIS_SCOPED_SAVE_DIR, value)
        library.refreshSettings()
    }

    fun setTyranoScopedSaveDir(value: Boolean) {
        settings.putBoolean(com.kireibox.data.YukiSettingsStore.KEY_TYRANO_SCOPED_SAVE_DIR, value)
        library.refreshSettings()
    }

    fun setKrSkipStartupInfoDialog(value: Boolean) {
        settings.putString(
            com.kireibox.data.YukiSettingsStore.KEY_KR_STARTUP_DIALOG_POLICY,
            if (value) {
                com.kireibox.data.YukiSettingsStore.DIALOG_POLICY_SKIP_SINGLE_BUTTON_STARTUP_INFO
            } else {
                com.kireibox.data.YukiSettingsStore.DIALOG_POLICY_SHOW_ALL
            }
        )
        library.refreshSettings()
    }

    /**
     * Persists the theme mode and applies it to the in-memory snapshot first, so Compose switches
     * immediately (no activity recreate). The follow-up reload is latest-wins: an older reload that
     * read the preferences before this write can no longer publish its stale snapshot over it.
     */
    fun setThemeMode(mode: ThemeMode) {
        settings.setThemeMode(mode)
        updateSettingsSnapshot { it.copy(themeMode = mode, darkMode = ThemeModePolicy.legacyDarkFor(mode) ?: it.darkMode) }
        library.refreshSettings()
    }

    fun setAccentChoice(choice: AccentChoice) {
        settings.setAccentChoice(choice)
        updateSettingsSnapshot { it.copy(accentChoice = choice) }
        library.refreshSettings()
    }

    /** Compatibility shim for the home theme toggle: a boolean maps to an explicit DARK/LIGHT mode. */
    fun setDarkMode(value: Boolean) = setThemeMode(if (value) ThemeMode.DARK else ThemeMode.LIGHT)

    private fun updateSettingsSnapshot(transform: (YukiSettingsStore.Snapshot) -> YukiSettingsStore.Snapshot) {
        val current = mutableState.value
        current.settings?.let { mutableState.value = current.copy(settings = transform(it)) }
    }

    fun setMotionMode(value: MotionMode) {
        settings.setMotionMode(value)
        library.refreshSettings()
    }

    fun setHomePresentationMode(mode: HomePresentationMode) {
        settings.setHomePresentationMode(mode)
        library.refreshSettings()
    }

    fun setImmersivePlayTimeVisible(visible: Boolean) {
        settings.setImmersivePlayTimeVisible(visible)
        library.refreshSettings()
    }

    /**
     * Persists immersive visual effects as one complete snapshot and publishes it optimistically.
     * The reload is latest-wins (like the gallery setters): two quick taps cannot let the first
     * tap's reload, which read the preferences before the second write, flip the second switch
     * back, nor let a control then rebuild its copy(...) from that reverted snapshot.
     */
    fun setImmersiveVisual(next: ImmersiveVisualSettings) {
        val normalized = next.normalized()
        settings.setImmersiveVisual(normalized)
        updateSettingsSnapshot { it.copy(immersiveVisual = normalized) }
        library.refreshSettings()
    }

    fun setOrientationMode(mode: OrientationMode) {
        settings.setOrientationMode(mode)
        library.refreshSettings()
    }

    fun setImmersiveGalleryMode(mode: SpotlightSelectionMode) {
        settings.setImmersiveGalleryMode(mode)
        library.refreshSettings()
    }

    fun setImmersiveGalleryIds(ids: List<Long>) {
        val normalized = ImmersiveGallerySettingsPolicy.normalizeIds(ids)
        settings.setImmersiveGalleryIds(ids)
        library.refreshSettings()
    }

    fun setImmersiveGallerySource(source: SpotlightSource) {
        val normalized = ImmersiveGallerySettingsPolicy.normalizeSource(source)
        settings.setImmersiveGallerySource(normalized)
        library.refreshSettings()
    }

    fun setImmersiveGalleryStrategy(strategy: SpotlightStrategy) {
        val normalized = strategy
        settings.setImmersiveGalleryStrategy(normalized)
        library.refreshSettings()
    }

    fun setImmersiveGalleryCount(count: Int) {
        val normalized = ImmersiveGallerySettingsPolicy.normalizeCount(count)
        settings.setImmersiveGalleryCount(normalized)
        library.refreshSettings()
    }

    fun setDiagnosticLogging(value: Boolean) {
        DevLogger.setEnabled(app, value)
        mutableState.value =
            mutableState.value.copy(
                diagnosticLoggingEnabled = DevLogger.isEnabled(),
                notice = if (value) "诊断日志已开启" else "诊断日志已关闭",
            )
    }
}
