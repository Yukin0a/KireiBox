package com.kireibox.ui

import android.app.Application
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.ImmersiveFxPreset
import com.kireibox.data.ImmersiveVisualSettings
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.data.YukiSettingsStore
import com.kireibox.testing.MemoryPreferences
import com.kireibox.ui.library.LibraryRefresh
import com.kireibox.ui.settings.KireiSettingsController
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings setters write the real store and only ask the library for a settings refresh (never a full reload). */
class KireiSettingsControllerTest {
    private class CountingRefresh : LibraryRefresh {
        var reloads = 0
        var settingsRefreshes = 0
        var orderedReloads = 0

        override fun reload() {
            reloads++
        }

        override suspend fun reloadInternal(settingsGeneration: Long?) {
            reloads++
        }

        override fun refreshSettings() {
            settingsRefreshes++
        }

        override fun reloadOrderedGames() {
            orderedReloads++
        }
    }

    private val store = YukiSettingsStore(MemoryPreferences())
    private val library = CountingRefresh()
    private val controller =
        KireiSettingsController(MutableStateFlow(KireiUiState()), store, library, Application())

    @Test
    fun `home presentation mode is written and only the settings are refreshed`() {
        controller.setHomePresentationMode(HomePresentationMode.COMPONENTS)
        assertEquals(HomePresentationMode.COMPONENTS, store.snapshot().homePresentationMode)
        controller.setHomePresentationMode(HomePresentationMode.IMMERSIVE)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        assertEquals(2, library.settingsRefreshes)
        assertEquals(0, library.reloads)
    }

    @Test
    fun `gallery mode and manual ids keep their order`() {
        controller.setImmersiveGalleryMode(SpotlightSelectionMode.MANUAL)
        controller.setImmersiveGalleryIds(listOf(5L, 3L, 1L))
        val snapshot = store.snapshot()
        assertEquals(SpotlightSelectionMode.MANUAL, snapshot.immersiveGalleryMode)
        assertEquals(listOf(5L, 3L, 1L), snapshot.immersiveGalleryIds)
        controller.setImmersiveGalleryMode(SpotlightSelectionMode.AUTOMATIC)
        assertEquals(SpotlightSelectionMode.AUTOMATIC, store.snapshot().immersiveGalleryMode)
        assertEquals(3, library.settingsRefreshes)
    }

    @Test
    fun `canonical gallery setters normalize what they write`() {
        controller.setImmersiveGallerySource(SpotlightSource.ALL)
        controller.setImmersiveGalleryStrategy(SpotlightStrategy.DAILY_RANDOM)
        controller.setImmersiveGalleryCount(99)
        val snapshot = store.snapshot()
        assertEquals(SpotlightSource.ALL, snapshot.immersiveGallerySource)
        assertEquals(SpotlightStrategy.DAILY_RANDOM, snapshot.immersiveGalleryStrategy)
        assertEquals("the count is clamped to the editor's 1–5", 5, snapshot.immersiveGalleryCount)
        assertEquals(3, library.settingsRefreshes)
    }

    @Test
    fun `immersive visual effects are written as one normalized snapshot`() {
        controller.setImmersiveVisual(ImmersiveVisualSettings.forPreset(ImmersiveFxPreset.RICH))
        val written = store.snapshot().immersiveVisual
        assertEquals(ImmersiveFxPreset.RICH, written.preset)
        assertTrue(written.sheen)
        assertEquals(1, library.settingsRefreshes)
    }

    @Test
    fun `a sort change re-reads only the ordered games`() {
        controller.setSortMode(YukiSettingsStore.SORT_NAME)
        assertEquals(YukiSettingsStore.SORT_NAME, store.snapshot().sortMode)
        assertEquals(1, library.orderedReloads)
        assertEquals(0, library.reloads)
    }

    @Test
    fun `switches never trigger a full library reload`() {
        controller.setUseBuiltinFileChooser(false)
        controller.setAutoScanOnStartup(false)
        controller.setKeepRemovedGamesHiddenOnRefresh(false)
        assertFalse(store.snapshot().useBuiltinFileChooser)
        assertFalse(store.snapshot().autoScanOnStartup)
        assertEquals(3, library.settingsRefreshes)
        assertEquals(0, library.reloads)
    }

    @Test
    fun `latest wins gate invalidates older tokens deterministically`() {
        val gate = LatestWinsGate()
        val first = gate.issue()
        val second = gate.issue()
        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
    }
}
