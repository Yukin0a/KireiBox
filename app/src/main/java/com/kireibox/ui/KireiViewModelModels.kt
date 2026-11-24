package com.kireibox.ui

import com.kireibox.data.CoverCandidate
import com.kireibox.data.CoverQueueUiState
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.EngineType
import com.kireibox.data.ExternalShortcutDescriptor
import com.kireibox.data.Game
import com.kireibox.data.ImmersiveGallerySettings
import com.kireibox.data.KrkrGameSettings
import com.kireibox.data.ShortcutServiceStatus
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.data.UpdateUiState
import com.kireibox.launch.WinlatorGameOverride
import com.kireibox.ui.common.NoticeTone
import com.kireibox.ui.common.NoticeToneTag
import com.kireibox.ui.library.AddGameUi
import com.kireibox.ui.library.CoverPickerOrigin
import com.kireibox.ui.library.WinlatorGuideStage

enum class HomeLoadState { INITIAL_LOADING, LOADED, RELOAD_FAILED }

/**
 * Deduplicates automatic-cover scheduling. The stable key is derived from the game
 * identity set (ids), the active metadata source, and the relevant credential/token
 * state, so theme/layout-only reloads never enqueue again while game/source/credential
 * changes do. In-memory only; no database or settings keys are involved.
 */
internal class AutoCoverSchedulingGate {
    private var lastKey: String? = null

    @Synchronized fun reset() {
        lastKey = null
    }

    @Synchronized
    fun shouldSchedule(
        games: List<Game>,
        source: CoverSourceMode,
        credentialToken: String
    ): Boolean {
        val key =
            buildString {
                games.asSequence().map(Game::id).distinct().sorted().forEach { append(it).append(',') }
                append('|').append(source.key)
                append('|').append(if (source.isBangumiFamily) credentialToken else "")
            }
        if (key == lastKey) return false
        lastKey = key
        return true
    }
}

/** Small scoped gate used by rapid immersive-setting writes; only the newest token may apply. */
internal class LatestWinsGate {
    private var generation = 0L

    @Synchronized
    fun issue(): Long {
        generation += 1L
        return generation
    }

    @Synchronized
    fun current(): Long = generation

    @Synchronized
    fun isCurrent(token: Long): Boolean = token == generation
}

enum class KireiTab { HOME, GAMES, SETTINGS }

enum class KireiSettingsPage {
    ROOT,
    APPEARANCE,
    LIBRARY,
    COVERS,

    /** 来源账号: one card per cover-source account; a row of 封面与元数据 and a shortcut on the root (back returns to where it was opened). */
    COVER_ACCOUNTS,

    /** 全局引擎设置: the list of the engines' pages below. */
    ENGINES,
    KRKR,
    ONS,
    ARTEMIS,
    TYRANO,
    SIGLUS,
    FVP,

    /** RealLive / AVG32 / UK2 (siglus_rs game_launcher): screen and text encoding. */
    REALLIVE,
    AVG32,
    UK2,

    /** PC 游戏（外置 Winlator）的全局默认：容器、图形、语言环境。 */
    WINLATOR,
    ABOUT,
}

data class CoverSearchUi(
    val game: Game? = null,
    val source: CoverSourceMode = CoverSourceMode.NEXTMOE,
    val keyword: String = "",
    val candidates: List<CoverCandidate> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val selectedKey: String? = null,
    val attemptedKeywords: List<String> = emptyList(),
    val error: String? = null,
    val origin: CoverPickerOrigin = CoverPickerOrigin.GAME_MENU,
    val originalBindingMode: String = "NONE",
    val hadCoverOnEntry: Boolean = false,
    /** When true the candidates come from every usable source, not just [source]. */
    val searchAllSources: Boolean = false,
    /** Per-source match counts for the current hybrid search (0 = answered with no match). */
    val sourceHits: Map<CoverSourceMode, Int> = emptyMap(),
    /** Sources that never answered (timeout / unreachable), shown as skipped. */
    val sourceFailed: Set<CoverSourceMode> = emptySet(),
)

data class UndoRemoval(val game: Game, val index: Int)

data class UndoScanRootRemoval(
    val root: String,
    val previousRoots: List<String>,
    val previousEnabled: List<Boolean>,
    val gameIds: List<Long>,
)

/** Which launch file a game card's picker chooses: a KRKR archive (or exe with one inside) or a Winlator game's exe. */
enum class LaunchFileKind(
    val engine: EngineType,
    val extension: String,
    val pageTitle: String,
    val emptyText: String,
) {
    XP3(EngineType.KIRIKIRI, ".xp3", "选择启动文件", "这个游戏目录中没有找到 XP3 或内含 XP3 的 exe，请检查目录授权或重新添加游戏。"),
    EXE(EngineType.WINDOWS, ".exe", "选择启动程序", "目录内未找到可启动的 .exe，请检查目录授权或重新添加游戏。"),
}

data class Xp3PickerUi(
    val game: Game,
    val kind: LaunchFileKind = LaunchFileKind.XP3,
    val candidates: List<String> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

data class AndroidAppEntry(
    val packageName: String,
    val activityName: String,
    val label: String,
) {
    val componentKey: String get() = "$packageName/$activityName"
}

data class AndroidAppPickerUi(
    val entries: List<AndroidAppEntry> = emptyList(),
    val loading: Boolean = true,
    val error: String? = null,
)

data class ExternalShortcutPickerEntry(
    val shortcut: ExternalShortcutDescriptor,
    val imported: Boolean,
) {
    val stableKey: String get() = shortcut.stableKey
}

data class ExternalShortcutPickerUi(
    val entries: List<ExternalShortcutPickerEntry> = emptyList(),
    val selectedKeys: Set<String> = emptySet(),
    val loading: Boolean = true,
    val error: String? = null,
)

internal object ExternalShortcutPickerPolicy {
    fun visible(
        entries: List<ExternalShortcutPickerEntry>,
        query: String
    ): List<ExternalShortcutPickerEntry> {
        val normalized = query.trim()
        return if (normalized.isEmpty()) {
            entries
        } else {
            entries.filter {
                it.shortcut.title.contains(normalized, ignoreCase = true) ||
                    it.shortcut.appName.contains(normalized, ignoreCase = true) ||
                    it.shortcut.packageName.contains(normalized, ignoreCase = true) ||
                    it.shortcut.shortcutId.contains(normalized, ignoreCase = true)
            }
        }
    }

    fun toggle(
        entries: List<ExternalShortcutPickerEntry>,
        selectedKeys: Set<String>,
        stableKey: String,
    ): Set<String> {
        val entry = entries.firstOrNull { it.stableKey == stableKey } ?: return selectedKeys
        if (entry.imported) return selectedKeys
        return selectedKeys.toMutableSet().apply {
            if (!add(stableKey)) remove(stableKey)
        }
    }

    fun toggleAll(
        entries: List<ExternalShortcutPickerEntry>,
        selectedKeys: Set<String>
    ): Set<String> {
        val available =
            entries.filterNot(ExternalShortcutPickerEntry::imported)
                .mapTo(linkedSetOf()) { it.stableKey }
        return if (available.isNotEmpty() && selectedKeys.containsAll(available)) emptySet() else available
    }
}

data class KireiUiState(
    val coverAccounts: Map<CoverSourceMode, com.kireibox.data.CoverAccountStatus> = emptyMap(),
    val playtimeSync: com.kireibox.data.PlaytimeSyncStatus = com.kireibox.data.PlaytimeSyncStatus(),
    /** Games whose NextMoe work the user must confirm or pick, and games NextMoe refused (loaded by the sync page). */
    val playRecordsPrivate: Boolean? = null,
    val cloudPlaytimes: List<com.kireibox.data.CloudPlaytimeWork> = emptyList(),
    val playtimeLibrary: List<com.kireibox.data.PlaytimeGame> = emptyList(),
    val playtimeHistory: List<String> = emptyList(),
    val playtimeAttention: List<com.kireibox.data.PlaytimeGame> = emptyList(),
    val accountBusy: Boolean = false,
    val includeAdult: Boolean = false,
    val tab: KireiTab = KireiTab.HOME,
    val settingsPage: KireiSettingsPage = KireiSettingsPage.ROOT,
    val games: List<Game> = emptyList(),
    val settings: com.kireibox.data.YukiSettingsStore.Snapshot? = null,
    val selectedGame: Game? = null,
    val removedGames: List<Game> = emptyList(),
    val krkrEditorGame: Game? = null,
    val krkrSettings: KrkrGameSettings = KrkrGameSettings(),
    /** The game whose own Winlator choices are being edited (its sheet's 「Winlator 游戏设置」). */
    val winlatorEditorGame: Game? = null,
    val winlatorOverride: WinlatorGameOverride = WinlatorGameOverride(),
    /** First-use Winlator guide: the one-time notice after the first added exe game, then the tutorial sheet. */
    val winlatorGuide: WinlatorGuideStage = WinlatorGuideStage.NONE,
    val coverSearch: CoverSearchUi? = null,
    val xp3Picker: Xp3PickerUi? = null,
    val addGame: AddGameUi? = null,
    val androidAppPicker: AndroidAppPickerUi? = null,
    val externalShortcutPicker: ExternalShortcutPickerUi? = null,
    val shortcutServiceStatus: ShortcutServiceStatus = ShortcutServiceStatus.NOT_RUNNING,
    val undoRemoval: UndoRemoval? = null,
    val undoScanRootRemoval: UndoScanRootRemoval? = null,
    val busy: Boolean = false,
    val homeLoadState: HomeLoadState = HomeLoadState.INITIAL_LOADING,
    val homeLoadError: String? = null,
    val notice: String? = null,
    /** Tone set where [notice] was raised (see withNotice); ignored once another notice replaces it. */
    val noticeTone: NoticeToneTag? = null,
    val migrationMessage: String? = null,
    val gameSearchIndex: Map<Long, String> = emptyMap(),
    val diagnosticLoggingEnabled: Boolean = false,
    val immersiveGalleryMode: SpotlightSelectionMode = SpotlightSelectionMode.AUTOMATIC,
    val immersiveGalleryIds: List<Long> = emptyList(),
    val immersiveGallerySource: SpotlightSource = SpotlightSource.RECENT,
    val immersiveGalleryStrategy: SpotlightStrategy = SpotlightStrategy.FIRST,
    val immersiveGalleryCount: Int = ImmersiveGallerySettings.DEFAULT_COUNT,
    val coverQueue: CoverQueueUiState = CoverQueueUiState(emptyList(), com.kireibox.data.CoverQueueStatus.RUNNING),
    val taskCenterOpen: Boolean = false,
    val coverTaskGameIds: Set<Long> = emptySet(),
    val pendingCoverCount: Int = 0,
    val pendingCoverReviewCount: Int = 0,
    /** Review + failed cover tasks; drives the 设置 red dot and the 封面与元数据 row badge. */
    val coverAttentionCount: Int = 0,
    val updateState: UpdateUiState = UpdateUiState.Idle,
)

internal data class ReloadPayload(
    val games: List<Game>,
    val snapshot: com.kireibox.data.YukiSettingsStore.Snapshot,
    val searchIndex: Map<Long, String>,
    val removedGames: List<Game> = emptyList(),
)

/** Raises [message] with an explicit [tone]. */
internal fun KireiUiState.withNotice(
    message: String,
    tone: NoticeTone,
): KireiUiState = copy(notice = message, noticeTone = NoticeToneTag(message, tone))
