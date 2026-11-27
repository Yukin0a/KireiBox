package com.kireibox.ui.guide

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import com.yuki.yukihub.overlay.KireiOverlay
import kotlinx.coroutines.delay

// First-use tips for the gestures alpha.20 added. Each one is a small card with a looping demo,
// shown once, the first time the page that supports the gesture is up. Doing the gesture (or
// closing the card) settles it for good; 设置 › 关于 › 操作指南 lists them all again.

/** A gesture worth teaching once. [demo] is the animation that shows it. */
internal enum class FeatureTip(
    val key: String,
    val title: String,
    val body: String,
    val demo: TipDemo,
) {
    LIBRARY_PINCH(
        "library_pinch",
        "双指缩放，调整列数",
        "在游戏库里双指捏合或张开，卡片列数跟着手指实时变化",
        TipDemo.GRID_PINCH,
    ),
    SHELF_OVERVIEW(
        "shelf_overview",
        "捏合书架，一眼看全部",
        "在书架上双指捏合，所有书同屏展开；左右滑动翻书，长按看详情",
        TipDemo.SHELF_PINCH,
    ),
    DOCK_SCRUB(
        "dock_scrub",
        "在底栏上滑动切换页面",
        "手指按在底部 Dock 上左右拖动，选中框会跟着手指走",
        TipDemo.DOCK_SCRUB,
    ),
    SHEET_PULL(
        "sheet_pull",
        "弹窗可以上拉成整页",
        "往上拉弹窗的顶部，展开成整页；往下拉回半屏，再往下关闭",
        TipDemo.SHEET_PULL,
    ),
    GAME_MENU(
        "game_menu",
        "游戏里的悬浮按钮",
        "点屏幕边缘的圆形按钮打开菜单（超分、截图、攻略……），按住拖动可以换位置",
        TipDemo.GAME_MENU,
    ),
}

/** When a tip may speak up. Pure, so the rules can be tested. */
internal object FeatureTipPolicy {
    /** Two tips never follow each other closer than this, so a first visit is not a wall of cards. */
    const val MIN_GAP_MS = 45_000L

    /** A card that nobody touches goes away on its own and counts as shown. */
    const val AUTO_DISMISS_MS = 12_000L

    /** Tab switches before the dock tip: someone who has only just arrived is still looking around. */
    const val TAB_SWITCHES_BEFORE_DOCK_TIP = 3

    fun canShow(
        enabled: Boolean,
        seen: Boolean,
        showing: FeatureTip?,
        sinceLastDismissMs: Long?,
    ): Boolean = enabled && !seen && showing == null && (sinceLastDismissMs == null || sinceLastDismissMs >= MIN_GAP_MS)

    fun dockTipDue(tabSwitches: Int): Boolean = tabSwitches >= TAB_SWITCHES_BEFORE_DOCK_TIP
}

/** Where the tips' progress is kept. */
internal interface FeatureTipStorage {
    var enabled: Boolean

    fun isSeen(tip: FeatureTip): Boolean

    fun markSeen(tip: FeatureTip)

    fun clearSeen()

    /** Counts one more tab switch and returns the total (capped, it only needs to pass a small number). */
    fun bumpTabSwitches(): Int
}

internal class PrefsFeatureTipStorage(context: Context) : FeatureTipStorage {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    override var enabled: Boolean
        get() = prefs.getBoolean(KEY_ENABLED, true)
        set(value) {
            prefs.edit().putBoolean(KEY_ENABLED, value).apply()
        }

    override fun isSeen(tip: FeatureTip): Boolean = prefs.getBoolean(SEEN_PREFIX + tip.key, false)

    override fun markSeen(tip: FeatureTip) {
        prefs.edit().putBoolean(SEEN_PREFIX + tip.key, true).apply()
    }

    private val appContext = context.applicationContext

    override fun clearSeen() {
        prefs.edit().apply {
            FeatureTip.entries.forEach { remove(SEEN_PREFIX + it.key) }
            remove(KEY_TAB_SWITCHES)
        }.apply()
        // The hint on the in-game button lives with the engine's own menu settings.
        KireiOverlay.resetFirstUseHints(appContext)
    }

    override fun bumpTabSwitches(): Int {
        val next = (prefs.getInt(KEY_TAB_SWITCHES, 0) + 1).coerceAtMost(TAB_SWITCH_CAP)
        prefs.edit().putInt(KEY_TAB_SWITCHES, next).apply()
        return next
    }

    private companion object {
        const val PREFS = "kirei_ui"
        const val KEY_ENABLED = "feature_tips_enabled"
        const val SEEN_PREFIX = "feature_tip_seen_"
        const val KEY_TAB_SWITCHES = "feature_tip_tab_switches"
        const val TAB_SWITCH_CAP = 99
    }
}

/**
 * The window's tip state: which card is up, what has been seen, and the rules above. Pages ask
 * through [request] (usually via [FeatureTipTrigger]) and report the gesture through [complete].
 */
@Stable
internal class FeatureTipState(
    private val storage: FeatureTipStorage,
    private val clock: () -> Long = { System.nanoTime() / NANOS_PER_MILLI },
) {
    /** The card on screen, if any. */
    var current by mutableStateOf<FeatureTip?>(null)
        private set

    /** The 设置 switch; off keeps every automatic tip quiet. */
    var enabled by mutableStateOf(storage.enabled)
        private set

    /** A guided tour is on screen: no tip card talks over it. */
    var paused by mutableStateOf(false)
        private set

    private var lastDismissedAt: Long? = null
    private var firstTabShown = false

    fun request(tip: FeatureTip): Boolean {
        val since = lastDismissedAt?.let { clock() - it }
        if (paused || !FeatureTipPolicy.canShow(enabled, storage.isSeen(tip), current, since)) return false
        current = tip
        return true
    }

    /** The user did what the tip teaches: it never needs to show again. */
    fun complete(tip: FeatureTip) {
        if (!storage.isSeen(tip)) storage.markSeen(tip)
        if (current == tip) hide()
    }

    /** The card was closed, or timed out: shown once is enough. */
    fun dismiss() {
        current?.let { complete(it) }
    }

    /** The page the card belongs to went away before the user could take it in: it may come back. */
    fun withdraw(tip: FeatureTip) {
        if (current == tip) hide()
    }

    fun isSeen(tip: FeatureTip): Boolean = storage.isSeen(tip)

    /** The tour starts: the card on screen (if any) goes and none comes until [resume]. */
    fun pause() {
        paused = true
        current = null
    }

    /** The tour is over: tips may speak again, but not right away. */
    fun resume() {
        if (!paused) return
        paused = false
        lastDismissedAt = clock()
    }

    fun updateEnabled(value: Boolean) {
        enabled = value
        storage.enabled = value
        if (!value) current = null
    }

    /** 设置 › 重新显示引导. */
    fun resetAll() {
        storage.clearSeen()
        lastDismissedAt = null
        current = null
    }

    /** A tab came up: after a few switches by tapping, the dock tip says the dock can be dragged too. */
    suspend fun onTabShown() {
        if (!firstTabShown) {
            firstTabShown = true
            return
        }
        // Switches are only counted while the tip is still to come.
        val due = !storage.isSeen(FeatureTip.DOCK_SCRUB) && FeatureTipPolicy.dockTipDue(storage.bumpTabSwitches())
        if (due) {
            delay(DOCK_TIP_DELAY_MS)
            request(FeatureTip.DOCK_SCRUB)
        }
    }

    private fun hide() {
        current = null
        lastDismissedAt = clock()
    }

    private companion object {
        const val NANOS_PER_MILLI = 1_000_000L
        const val DOCK_TIP_DELAY_MS = 1_200L
    }
}

/** The window's tip state; null where no shell provides one (previews, tests, the in-game process). */
internal val LocalFeatureTips = staticCompositionLocalOf<FeatureTipState?> { null }

/**
 * Raises [tip] shortly after the page it belongs to is up and [active] (the page has what the
 * gesture needs: games to pinch, not in edit mode…). Leaving the page, or [active] turning false,
 * takes the card back without counting it as seen.
 */
@Composable
internal fun FeatureTipTrigger(
    tip: FeatureTip,
    active: Boolean,
    delayMs: Long = TRIGGER_DELAY_MS,
) {
    val tips = LocalFeatureTips.current ?: return
    LaunchedEffect(tip, active, tips.enabled) {
        if (active && tips.enabled) {
            delay(delayMs)
            tips.request(tip)
        } else {
            tips.withdraw(tip)
        }
    }
    DisposableEffect(tip) { onDispose { tips.withdraw(tip) } }
}

private const val TRIGGER_DELAY_MS = 1_400L
