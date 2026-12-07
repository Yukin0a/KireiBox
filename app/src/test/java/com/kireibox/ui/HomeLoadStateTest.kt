package com.kireibox.ui

import com.kireibox.data.Game
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.MotionMode
import com.kireibox.data.YukiSettingsStore
import com.kireibox.testing.MemoryPreferences
import com.kireibox.ui.library.KireiLibraryReloadController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HomeLoadStateTest {
    @Before
    fun setUpMain() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun tearDownMain() {
        Dispatchers.resetMain()
    }

    private fun snapshot(): YukiSettingsStore.Snapshot =
        YukiSettingsStore.Snapshot(
            scanRoots = emptyList(),
            scanRootEnabled = emptyList(),
            useBuiltinFileChooser = true,
            startupScanDepth = 2,
            autoScanOnStartup = false,
            sortMode = "",
            engineLabelPosition = "",
            metadataSource = "",
            bangumiToken = "",
            krEngineVersion = "",
            krCompatMode = false,
            krSkipStartupInfoDialog = false,
            artemisScopedSaveDir = true,
            tyranoScopedSaveDir = true,
            darkMode = true,
            motionMode = MotionMode.AUTO,
            reducedMotion = false,
            reducedTransparency = false,
            increasedContrast = false,
            homePresentationMode = HomePresentationMode.IMMERSIVE,
        )

    private fun payload(games: List<Game> = emptyList()): ReloadPayload =
        ReloadPayload(
            games = games,
            snapshot = snapshot(),
            searchIndex = emptyMap(),
        )

    /** The library state owner on a real (in-memory) settings store, fed by [loader]. */
    private class Harness(loader: suspend () -> ReloadPayload) {
        val state = MutableStateFlow(KireiUiState())
        val library =
            KireiLibraryReloadController(
                state,
                CoroutineScope(Dispatchers.Main),
                YukiSettingsStore(MemoryPreferences()),
                loadPayload = loader,
                listOrderedGames = { emptyList() },
            )
    }

    private fun viewModel(loader: suspend () -> ReloadPayload) = Harness(loader)

    @Test
    fun `initial ui state starts in initial loading with no error`() {
        val state = KireiUiState()
        assertEquals(HomeLoadState.INITIAL_LOADING, state.homeLoadState)
        assertNull(state.homeLoadError)
    }

    @Test
    fun `successful reload marks loaded and empty success`() =
        runTest {
            val vm = viewModel { payload(emptyList()) }
            vm.library.reloadInternal()
            assertEquals(HomeLoadState.LOADED, vm.state.value.homeLoadState)
            assertNull(vm.state.value.homeLoadError)
            assertTrue(vm.state.value.games.isEmpty())
        }

    @Test
    fun `failed reload keeps games and transports repository error`() =
        runTest {
            var fail = false
            val vm =
                viewModel {
                    if (fail) throw IllegalStateException("simulated repository failure") else payload(listOf(Game()))
                }
            vm.library.reloadInternal()
            assertEquals(HomeLoadState.LOADED, vm.state.value.homeLoadState)
            assertEquals(1, vm.state.value.games.size)

            fail = true
            vm.library.reloadInternal()
            assertEquals(HomeLoadState.RELOAD_FAILED, vm.state.value.homeLoadState)
            assertEquals("simulated repository failure", vm.state.value.homeLoadError)
            assertEquals(1, vm.state.value.games.size)
        }
}
