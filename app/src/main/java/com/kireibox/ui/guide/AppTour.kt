package com.kireibox.ui.guide

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.UpdateUiState

// The first-run tour: a few steps, one after the other, each with a title, a line of text, a small
// demo and a spotlight on the real control where there is one. 不看了 ends it at any step, and
// 设置 › 关于 › 使用指南 can play it again. The gesture tips (FeatureTip.kt) are the lighter,
// contextual cousins; the tour hands over to them when it is done.

/** The controls a step points at: a page marks its control with [tourTarget] so the spotlight finds it. */
internal enum class TourTarget { ADD_GAME, NEXTMOE_ACCOUNT }

/** Where a step is taught; the tour takes the app there before showing the step. */
internal enum class TourPlace { LIBRARY, HOME, COVER_ACCOUNTS }

internal enum class TourStep(
    val title: String,
    val body: String,
    val demo: TipDemo,
    val place: TourPlace,
    val target: TourTarget? = null,
) {
    IMPORT_GAMES(
        "先把游戏导进来",
        "点右上角的 +，批量添加游戏文件夹，或添加单个游戏，会自动识别引擎",
        TipDemo.ADD_GAME,
        TourPlace.LIBRARY,
        TourTarget.ADD_GAME,
    ),
    HOME_SWIPE(
        "左右滑动切换游戏",
        "在沉浸式主页左右滑动，切换到上一部、下一部游戏",
        TipDemo.HOME_SWIPE,
        TourPlace.HOME,
    ),
    LIBRARY_PINCH(
        "双指缩放，调整列数",
        "在游戏库里双指捏合或张开，卡片列数跟着手指变化",
        TipDemo.GRID_PINCH,
        TourPlace.LIBRARY,
    ),
    CLOUD_PLAYTIME(
        "登录 NextMoe，时长上云",
        "登录 NextMoe 账号，封面搜索额度更多，游玩时长可记录到云端",
        TipDemo.CLOUD_SYNC,
        TourPlace.COVER_ACCOUNTS,
        TourTarget.NEXTMOE_ACCOUNT,
    ),
}

/** What happened when a tour ended: the steps the user got to see (the furthest one reached counts), and whether it ran to the end. */
internal data class TourEnd(
    val reached: List<TourStep>,
    val completed: Boolean,
)

/** What the tour needs to know about the app to start. Pure, so the rules can be tested. */
internal object TourPolicy {
    /** The steps that apply to this app: swiping through games is the immersive home's own gesture. */
    fun steps(home: HomePresentationMode?): List<TourStep> = TourStep.entries.filter { it != TourStep.HOME_SWIPE || (home ?: HomePresentationMode.IMMERSIVE) == HomePresentationMode.IMMERSIVE }

    /** A tour is wanted, none is running, and the app is settled on a main page with no dialog of its own. */
    fun mayStart(
        wanted: Boolean,
        running: Boolean,
        ready: Boolean,
    ): Boolean = wanted && !running && ready

    /**
     * Where the user is left. Seeing the tour through to its last step leaves them on that page —
     * the cover accounts, with NextMoe's login in reach — rather than sending them back; leaving
     * early puts them back where they were.
     */
    fun staysWhereItEnded(end: TourEnd): Boolean = end.completed

    /**
     * The tour goes first: a new version found while it is waiting to start or on screen is kept back
     * and offered once the tour is over, instead of landing on top of it (or ahead of it).
     */
    fun holdsUpdatePrompt(
        wanted: Boolean,
        running: Boolean,
        update: UpdateUiState,
    ): Boolean = running || (wanted && update is UpdateUiState.Available)
}

/** Where the tour's progress is kept. */
internal interface TourStorage {
    var done: Boolean
}

internal class PrefsTourStorage(context: Context) : TourStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override var done: Boolean
        get() = prefs.getBoolean(KEY_DONE, false)
        set(value) {
            prefs.edit().putBoolean(KEY_DONE, value).apply()
        }

    private companion object {
        const val PREFS = "kirei_ui"
        const val KEY_DONE = "app_tour_done"
    }
}

/**
 * The window's tour: whether one is wanted (a first run, or [replay]), which step is up, and how it
 * ends. Finishing — or skipping — counts as done for good.
 */
@Stable
internal class TourState(private val storage: TourStorage) {
    /** A tour is waiting to start: first run, or asked for again. */
    var wanted by mutableStateOf(!storage.done)
        private set

    var steps by mutableStateOf(emptyList<TourStep>())
        private set

    private var index by mutableIntStateOf(NONE)

    /** The furthest step the user has been shown, so going back does not forget what they saw. */
    private var furthest = NONE

    /** The step on screen; null when no tour is running. */
    val step: TourStep? get() = steps.getOrNull(index)

    /** Position of the step on screen, 0-based. */
    val position: Int get() = index

    val running: Boolean get() = step != null

    /** There is a step before this one to go back to. */
    val canGoBack: Boolean get() = index > 0

    /** 设置 › 重新观看新手引导. */
    fun replay() {
        wanted = true
    }

    fun start(steps: List<TourStep>) {
        wanted = false
        if (steps.isEmpty()) return
        this.steps = steps
        furthest = 0
        index = 0
    }

    /** To the next step; on the last one, the end of the tour. */
    fun next(): TourEnd? {
        if (index + 1 < steps.size) {
            index += 1
            furthest = maxOf(furthest, index)
            return null
        }
        return finish()
    }

    /** Back to the step before; the first step has none, and stays. */
    fun previous() {
        if (index > 0) index -= 1
    }

    fun skip(): TourEnd = finish()

    private fun finish(): TourEnd {
        val end = TourEnd(steps.take(furthest + 1), completed = index >= steps.lastIndex)
        storage.done = true
        index = NONE
        furthest = NONE
        return end
    }

    private companion object {
        const val NONE = -1
    }
}

/** Screen frames of the controls the tour points at. */
@Stable
internal class TourTargets {
    private val frames = mutableStateMapOf<TourTarget, Rect>()

    fun bounds(target: TourTarget): Rect? = frames[target]

    fun report(
        target: TourTarget,
        bounds: Rect,
    ) {
        if (frames[target] != bounds) frames[target] = bounds
    }

    fun clear(target: TourTarget) {
        frames.remove(target)
    }
}

/** The window's targets; null where no shell provides them (previews, tests). */
internal val LocalTourTargets = staticCompositionLocalOf<TourTargets?> { null }

/** Marks this control as the spotlight [target] of the tour; forgotten once it leaves the screen. */
@Composable
internal fun Modifier.tourTarget(target: TourTarget): Modifier {
    val targets = LocalTourTargets.current ?: return this
    DisposableEffect(targets, target) { onDispose { targets.clear(target) } }
    return onGloballyPositioned { targets.report(target, it.boundsInRoot()) }
}
