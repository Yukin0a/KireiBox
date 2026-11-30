package com.kireibox.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kireibox.data.CoverAccounts
import com.kireibox.data.CoverNoMatchStore
import com.kireibox.data.CoverTaskQueue
import com.kireibox.data.DevLogger
import com.kireibox.data.KireiCoverStore
import com.kireibox.data.KireiCoverTaskBackend
import com.kireibox.data.KrkrGameSettingsStore
import com.kireibox.data.MetadataRepository
import com.kireibox.data.NextmoePlaytimeSync
import com.kireibox.data.NsfwCoverBackfill
import com.kireibox.data.SingleCoreMigration
import com.kireibox.data.UpdateDownloader
import com.kireibox.data.UpdateRepository
import com.kireibox.data.YukiCoreFacade
import com.kireibox.data.YukiMetadataService
import com.kireibox.launch.ShizukuShortcutGateway
import com.kireibox.launch.UpdateInstaller
import com.kireibox.ui.library.KireiAddGameController
import com.kireibox.ui.library.KireiCoverPickerController
import com.kireibox.ui.library.KireiCoverTaskController
import com.kireibox.ui.library.KireiLibraryEntryController
import com.kireibox.ui.library.KireiLibraryMutationController
import com.kireibox.ui.library.KireiLibraryReloadController
import com.kireibox.ui.library.KireiScanRootController
import com.kireibox.ui.library.KireiWinlatorController
import com.kireibox.ui.library.loadLibraryPayload
import com.kireibox.ui.settings.KireiCoverAccountController
import com.kireibox.ui.settings.KireiPlaytimeSyncController
import com.kireibox.ui.settings.KireiSettingsController
import com.kireibox.ui.settings.KireiUpdateController
import com.kireibox.ui.settings.ReleaseUpdateService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * The app's single ViewModel: it builds the data services and the per-domain state owners, wires
 * them to one [KireiUiState] flow and runs the startup sequence. Pages call the owner of what they
 * change (`viewModel.settings.setThemeMode(...)`, `viewModel.coverPicker.openCoverSearch(...)`).
 */
class KireiViewModel(
    application: Application,
) : AndroidViewModel(application) {
    internal val mutableState = MutableStateFlow(KireiUiState())
    val state: StateFlow<KireiUiState> = mutableState.asStateFlow()
    private val homeSpotlightPageState = MutableStateFlow(0)
    val homeSpotlightPage: StateFlow<Int> = homeSpotlightPageState.asStateFlow()

    private val core = YukiCoreFacade(application)
    private val repository = core.games
    private val metadata by lazy { YukiMetadataService(application) }
    private val metadataRepository by lazy { MetadataRepository(application) }
    private val coverStore by lazy { KireiCoverStore(application) }
    private val krkrStore by lazy { KrkrGameSettingsStore(application) }
    private val shortcutGateway by lazy { ShizukuShortcutGateway(application) }
    private val accounts by lazy { CoverAccounts.get(application) }
    private val playtimeSync by lazy { NextmoePlaytimeSync.get(application) }
    private val coverNoMatchStore by lazy { CoverNoMatchStore(core.settings.rawPreferences()) }
    private val autoCoverGate = AutoCoverSchedulingGate()
    private val coverQueue by lazy {
        CoverTaskQueue(
            scope = viewModelScope,
            backend = KireiCoverTaskBackend(metadata, coverStore, repository, core.settings),
            onAutomaticNoMatch = { request -> coverNoMatchStore.add(CoverNoMatchStore.key(request.gameId, request.title)) },
        )
    }

    /**
     * The check must fail fast on a flaky network, while the APK download is large and long, so
     * they use separate clients: a bounded one for the API, an unbounded-call one for the transfer.
     */
    private val updateService by lazy {
        ReleaseUpdateService(
            UpdateRepository(
                OkHttpClient.Builder()
                    .connectTimeout(8, TimeUnit.SECONDS)
                    .readTimeout(15, TimeUnit.SECONDS)
                    .callTimeout(25, TimeUnit.SECONDS)
                    .followSslRedirects(false)
                    .build(),
            ),
            UpdateDownloader(
                OkHttpClient.Builder()
                    .connectTimeout(15, TimeUnit.SECONDS)
                    .readTimeout(30, TimeUnit.SECONDS)
                    .followSslRedirects(false)
                    .build(),
                File(application.cacheDir, "updates"),
            ),
            UpdateInstaller(application),
        )
    }

    internal val navigation by lazy { KireiNavigator(mutableState, krkrStore) }
    internal val library: KireiLibraryReloadController by lazy {
        KireiLibraryReloadController(
            mutableState,
            viewModelScope,
            core.settings,
            loadPayload = { loadLibraryPayload(core, metadataRepository) },
            listOrderedGames = { repository.getSorted(core.settings.snapshot().sortMode) },
            // Deferred: the cover-task owner itself depends on the library.
            onLibraryLoaded = { games, snapshot -> coverTasks.onLibraryLoaded(games, snapshot) },
        )
    }
    internal val updates by lazy { KireiUpdateController(mutableState, viewModelScope, core.settings, updateService, File(application.cacheDir, "updates")) }
    internal val coverTasks by lazy {
        KireiCoverTaskController(mutableState, viewModelScope, core.settings, accounts, coverQueue, coverNoMatchStore, autoCoverGate, library, application)
    }
    internal val coverPicker by lazy {
        KireiCoverPickerController(mutableState, viewModelScope, accounts, coverStore, metadata, repository, library, coverTasks, navigation, application)
    }
    internal val playtime by lazy { KireiPlaytimeSyncController(mutableState, viewModelScope, playtimeSync, accounts, repository, core.playSessions, library, navigation, coverPicker) }
    internal val coverAccount by lazy {
        KireiCoverAccountController(mutableState, viewModelScope, core.settings, accounts, coverQueue, autoCoverGate, library, coverPicker, playtime)
    }
    internal val settings by lazy { KireiSettingsController(mutableState, core.settings, library, application) }
    internal val scanRoots by lazy { KireiScanRootController(mutableState, viewModelScope, core, repository, library) }
    internal val mutations by lazy { KireiLibraryMutationController(mutableState, viewModelScope, core.settings, repository, library) }
    internal val entries by lazy { KireiLibraryEntryController(mutableState, viewModelScope, repository, krkrStore, shortcutGateway, library, application) }
    internal val winlator by lazy { KireiWinlatorController(mutableState, viewModelScope, application) }
    internal val addGame by lazy { KireiAddGameController(mutableState, viewModelScope, core, repository, winlator, library, application) }

    init {
        core.settings.applySimplifiedCoverDefaults()
        mutableState.value =
            mutableState.value.copy(
                diagnosticLoggingEnabled = DevLogger.isEnabled(),
                shortcutServiceStatus = shortcutGateway.status(),
            )
        viewModelScope.launch {
            accounts.status.collect { statuses ->
                mutableState.value = mutableState.value.copy(coverAccounts = statuses, includeAdult = accounts.includesAdult())
            }
        }
        viewModelScope.launch(Dispatchers.IO) { runCatching { accounts.migrateBangumi() } }
        playtime.start()
        viewModelScope.launch(Dispatchers.IO) { runCatching { updates.cleanupStaleUpdateFiles() } }
        viewModelScope.launch { coverQueue.state.collect(coverTasks::applyCoverQueueState) }
        // A game that leaves the library (pruned from its folder, removed, hidden) takes its cover task with it.
        viewModelScope.launch { mutableState.map { it.games }.distinctUntilChanged().collect(coverTasks::retainLibraryGames) }
        viewModelScope.launch { coverQueue.bindingCompletions.collect(coverTasks::scheduleBindingRefresh) }
        viewModelScope.launch(Dispatchers.IO) {
            val paused = core.settings.isCoverQueuePaused()
            core.settings.migrateScanRootsIfNeeded()
            core.settings.migrateHomePresentationModeIfNeeded()
            core.settings.migrateImmersiveGallerySettingsIfNeeded()
            withContext(Dispatchers.Main) { if (paused) coverQueue.pause() }
            val migration = SingleCoreMigration.run(application)
            NsfwCoverBackfill(application).run()
            withContext(Dispatchers.Main) {
                mutableState.value = mutableState.value.copy(migrationMessage = migration.message)
                library.reloadInternal()
                updates.checkForUpdates(manual = false)
            }
        }
    }

    fun setHomeSpotlightPage(page: Int) {
        homeSpotlightPageState.value = page.coerceAtLeast(0)
    }

    /** The launcher came back: rescan the enabled directories and schedule a playtime sync. */
    fun onAppForeground() {
        scanRoots.refreshOnForeground()
        playtime.onAppForeground()
    }
}
