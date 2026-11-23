package com.kireibox.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GridView
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.GameSearchIndex
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiMenu
import com.kireibox.ui.common.KireiMenuItem
import com.kireibox.ui.common.KireiMenuItemSpec
import com.kireibox.ui.common.KireiSearchField
import com.kireibox.ui.common.KireiSearchFieldOptions
import com.kireibox.ui.library.LibraryLastPlayedLabel
import com.kireibox.ui.library.LibraryOverviewPolicy
import com.kireibox.ui.library.LibraryOverviewSort
import java.text.Collator
import java.util.Locale

// 书架首页的"找游戏"层：排序、筛选、搜索，以及选中这本书的信息（引擎、时长、上次游玩）。

internal enum class ShelfSort(val label: String) {
    RECENT("最近游玩"),
    PLAY_TIME("游玩时长"),
    TITLE("名称"),
    ADDED("最近添加"),
}

internal enum class ShelfFilter(val label: String) {
    ALL("全部"),
    FAVORITE("收藏"),
    PLAYED("玩过"),
    UNPLAYED("没玩过"),
}

/** Which books the shelf shows and in what order; pure so it can be tested. */
internal object ShelfBrowsePolicy {
    fun arrange(
        games: List<Game>,
        sort: ShelfSort,
        filter: ShelfFilter,
        engine: EngineType?,
        query: String,
        searchIndex: Map<Long, String>,
    ): List<Game> {
        val kept =
            games.filter { g ->
                filter.accepts(g) &&
                    (engine == null || g.engine == engine) &&
                    GameSearchIndex.matches(searchIndex[g.id] ?: GameSearchIndex.build(g, emptyList()), query)
            }
        return when (sort) {
            ShelfSort.RECENT -> LibraryOverviewPolicy.sorted(kept, LibraryOverviewSort.RECENT)
            ShelfSort.PLAY_TIME -> LibraryOverviewPolicy.sorted(kept, LibraryOverviewSort.PLAY_TIME)
            ShelfSort.TITLE -> {
                // By initial first (Latin and pinyin share A–Z), so each letter is one run on the shelf.
                val collator = Collator.getInstance(Locale.CHINA)
                kept
                    .map { it to titleOf(it) }
                    .sortedWith { (_, a), (_, b) ->
                        val byInitial = initialOrder(initial(a)).compareTo(initialOrder(initial(b)))
                        if (byInitial != 0) byInitial else collator.compare(a, b)
                    }.map { it.first }
            }
            ShelfSort.ADDED -> kept.sortedWith(compareByDescending<Game> { it.createdAt }.thenBy { titleOf(it) })
        }
    }

    /** Engines in the library, the most common first; the engine chips only appear with two or more. */
    fun engines(games: List<Game>): List<EngineType> =
        games
            .mapNotNull { it.engine?.takeIf { e -> e != EngineType.UNKNOWN } }
            .groupingBy { it }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }

    fun played(game: Game): Boolean = game.totalPlayTime > 0L || game.lastPlayedAt > 0L

    /** "Kirikiri · 12.5 小时 · 3 天前" under the title. */
    fun meta(
        game: Game,
        nowMs: Long,
    ): String =
        buildList {
            game.engine?.takeIf { it != EngineType.UNKNOWN }?.let { add(it.displayName) }
            if (played(game)) {
                if (game.totalPlayTime > 0L) add("已玩 " + LibraryOverviewPolicy.compactPlayTime(game.totalPlayTime))
                add("上次 " + LibraryLastPlayedLabel.of(game.lastPlayedAt, nowMs))
            } else {
                add("还没玩过")
            }
        }.joinToString("  ·  ")

    /** "12 / 32", or "3 / 5 · 共 32" while a filter or search narrows the shelf. */
    fun position(
        index: Int,
        shown: Int,
        total: Int,
    ): String = if (shown == total) "${index + 1} / $shown" else "${index + 1} / $shown  ·  共 $total"

    fun titleOf(game: Game): String = displayTitle(game.title)

    private val LEADING_TAGS = Regex("^\\s*(?:[\\[(（【〔［<《][^\\])）】〕］>》]{0,40}[\\])）】〕］>》]\\s*)+")

    /**
     * The title as a reader wants it: folder names often start with release tags —
     * "(v45247)(CN)(TY)密语-Silver Snow Sister-", "【KR】寄宿之恋" — that push the name itself out of
     * view. Leading tags and dangling separators go; a title that is all tags stays as it was.
     */
    fun displayTitle(raw: String?): String {
        val title = raw?.trim().orEmpty()
        if (title.isEmpty()) return "未命名游戏"
        val cleaned = title.replace(LEADING_TAGS, "").trim().trim('-', '_', '~', '～', '·', ' ').trim()
        return cleaned.ifEmpty { title }
    }

    // First characters of each pinyin initial in Chinese collation order (no I, U, V initials).
    private val PINYIN_BOUNDS =
        listOf(
            'A' to "阿", 'B' to "芭", 'C' to "擦", 'D' to "搭", 'E' to "蛾", 'F' to "发", 'G' to "噶", 'H' to "哈",
            'J' to "击", 'K' to "喀", 'L' to "垃", 'M' to "妈", 'N' to "拿", 'O' to "哦", 'P' to "啪", 'Q' to "期",
            'R' to "然", 'S' to "撒", 'T' to "塌", 'W' to "挖", 'X' to "昔", 'Y' to "压", 'Z' to "匝",
        )

    /** Index letter of a title: A–Z (Latin or pinyin), "#" for digits and symbols, "あ" for kana. */
    fun initial(title: String): String {
        val c = title.firstOrNull { it.isLetterOrDigit() } ?: return "#"
        val block = Character.UnicodeBlock.of(c)
        return when {
            c in 'a'..'z' || c in 'A'..'Z' -> c.uppercaseChar().toString()
            c in 'Ａ'..'Ｚ' || c in 'ａ'..'ｚ' -> (c.uppercaseChar() - 'Ａ' + 'A'.code).toChar().toString()
            block == Character.UnicodeBlock.HIRAGANA || block == Character.UnicodeBlock.KATAKANA -> "あ"
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS -> {
                val collator = Collator.getInstance(Locale.CHINA)
                val ch = c.toString()
                (PINYIN_BOUNDS.lastOrNull { collator.compare(ch, it.second) >= 0 }?.first ?: 'A').toString()
            }
            else -> "#"
        }
    }

    private fun initialOrder(initial: String): Int =
        when (initial) {
            "#" -> 0
            "あ" -> 100
            else -> initial[0].code
        }

    /** The overview's section a book falls in under [sort]: when it was played, how long, its initial. */
    fun section(
        game: Game,
        sort: ShelfSort,
        nowMs: Long,
    ): String {
        val day = 86_400_000L
        val hour = 3_600_000L
        return when (sort) {
            ShelfSort.RECENT -> {
                if (game.lastPlayedAt <= 0L) return "还没玩过"
                val days = daysBetween(game.lastPlayedAt, nowMs)
                when {
                    days <= 0L -> "今天"
                    days < 7L -> "这一周"
                    days < 30L -> "这个月"
                    days < 365L -> "今年"
                    else -> "更早"
                }
            }
            ShelfSort.PLAY_TIME ->
                when {
                    game.totalPlayTime >= 20 * hour -> "20 小时以上"
                    game.totalPlayTime >= 5 * hour -> "5 – 20 小时"
                    game.totalPlayTime >= hour -> "1 – 5 小时"
                    game.totalPlayTime > 0L -> "不到 1 小时"
                    else -> "还没玩过"
                }
            ShelfSort.TITLE -> initial(titleOf(game))
            ShelfSort.ADDED -> {
                val age = (nowMs - game.createdAt).coerceAtLeast(0L)
                when {
                    age < 7 * day -> "最近 7 天"
                    age < 30 * day -> "最近 30 天"
                    else -> "更早"
                }
            }
        }
    }

    /** Consecutive runs of the shelf under one section label, as (label, first index, count). */
    fun sections(
        games: List<Game>,
        sort: ShelfSort,
        nowMs: Long,
    ): List<ShelfSection> {
        val out = ArrayList<ShelfSection>()
        games.forEachIndexed { i, g ->
            val label = section(g, sort, nowMs)
            val last = out.lastOrNull()
            if (last != null && last.label == label) {
                out[out.lastIndex] = last.copy(count = last.count + 1)
            } else {
                out += ShelfSection(label, i, 1)
            }
        }
        return out
    }

    private fun daysBetween(
        fromMs: Long,
        toMs: Long,
    ): Long {
        val zone = java.time.ZoneId.systemDefault()
        val from = java.time.Instant.ofEpochMilli(fromMs).atZone(zone).toLocalDate()
        val to = java.time.Instant.ofEpochMilli(toMs).atZone(zone).toLocalDate()
        return java.time.temporal.ChronoUnit.DAYS.between(from, to)
    }

    private fun ShelfFilter.accepts(g: Game): Boolean =
        when (this) {
            ShelfFilter.ALL -> true
            ShelfFilter.FAVORITE -> g.favorite
            ShelfFilter.PLAYED -> played(g)
            ShelfFilter.UNPLAYED -> !played(g)
        }
}

internal data class ShelfSection(
    val label: String,
    val first: Int,
    val count: Int,
)

/** What the browse header shows and changes; the shelf owns the state. */
internal class ShelfBrowseState {
    var sort by mutableStateOf(ShelfSort.RECENT)
    var filter by mutableStateOf(ShelfFilter.ALL)
    var engine by mutableStateOf<EngineType?>(null)
    var query by mutableStateOf("")
    var searching by mutableStateOf(false)

    val narrowed: Boolean get() = filter != ShelfFilter.ALL || engine != null || query.isNotBlank()

    fun clear() {
        filter = ShelfFilter.ALL
        engine = null
        query = ""
        searching = false
    }

    companion object {
        /** Sort and filters survive leaving the home page; an open search does not. */
        val Saver: Saver<ShelfBrowseState, Any> =
            listSaver(
                save = { listOf(it.sort.name, it.filter.name, it.engine?.name.orEmpty()) },
                restore = { saved ->
                    ShelfBrowseState().apply {
                        sort = ShelfSort.entries.firstOrNull { it.name == saved.getOrNull(0) } ?: ShelfSort.RECENT
                        filter = ShelfFilter.entries.firstOrNull { it.name == saved.getOrNull(1) } ?: ShelfFilter.ALL
                        engine = EngineType.entries.firstOrNull { it.name == saved.getOrNull(2) }
                    }
                },
            )
    }
}

/**
 * The top of the shelf: a toolbar (position, search, sort), the selected book's title (tap for
 * details) with its engine / play time / last played, and filter chips.
 */
@Composable
internal fun ShelfBrowseHeader(
    browse: ShelfBrowseState,
    selected: Game?,
    position: String,
    engines: List<EngineType>,
    colors: KireiColors,
    textColor: Color,
    dark: Boolean,
    reducedMotion: Boolean,
    onOpenDetails: (Game) -> Unit,
    onOpenOverview: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val focusManager = LocalFocusManager.current
    Column(modifier) {
        Row(Modifier.fillMaxWidth().height(40.dp), verticalAlignment = Alignment.CenterVertically) {
            if (browse.searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                KireiSearchField(
                    value = browse.query,
                    onValueChange = { browse.query = it },
                    colors = colors,
                    modifier = Modifier.weight(1f).testTag("shelf-search"),
                    options =
                        KireiSearchFieldOptions(
                            placeholder = "搜索书架",
                            focusRequester = focus,
                            onSearch = { focusManager.clearFocus() },
                        ),
                )
                Spacer(Modifier.width(6.dp))
                ShelfToolButton(Icons.Rounded.Close, "关闭搜索", textColor, dark) {
                    focusManager.clearFocus(force = true)
                    browse.query = ""
                    browse.searching = false
                }
            } else {
                // The way to see every book at once: the overview, with where the shelf is now.
                Row(Modifier.weight(1f)) {
                    Row(
                        Modifier
                            .height(36.dp)
                            .clip(CircleShape)
                            .background(textColor.copy(alpha = if (dark) .09f else .06f))
                            .border(1.dp, textColor.copy(alpha = if (dark) .12f else .1f), CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "全部书目", onClick = onOpenOverview)
                            .padding(start = 10.dp, end = 13.dp)
                            .testTag("shelf-overview-open"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.GridView, contentDescription = null, tint = textColor.copy(alpha = .85f), modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("全部", color = textColor.copy(alpha = .9f), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            position,
                            color = textColor.copy(alpha = .55f),
                            fontSize = 11.5.sp,
                            fontFamily = FontFamily.Monospace,
                            maxLines = 1,
                            modifier = Modifier.testTag("shelf-position"),
                        )
                    }
                }
                ShelfToolButton(Icons.Rounded.Search, "搜索书架", textColor, dark) { browse.searching = true }
                Spacer(Modifier.width(8.dp))
                ShelfSortButton(browse, colors, textColor, dark)
            }
        }
        Spacer(Modifier.height(10.dp))
        AnimatedContent(
            targetState = selected,
            contentKey = { it?.id },
            transitionSpec = {
                (fadeIn(tween(if (reducedMotion) 0 else 380)) + slideInVertically(tween(if (reducedMotion) 0 else 380)) { it / 6 }) togetherWith
                    fadeOut(tween(if (reducedMotion) 0 else 140))
            },
            label = "shelf-title",
        ) { game ->
            if (game == null) {
                Text(
                    if (browse.query.isNotBlank()) "没有找到「${browse.query.trim()}」" else "没有符合条件的游戏",
                    color = textColor.copy(alpha = .7f),
                    fontSize = 17.sp,
                    modifier = Modifier.padding(vertical = 6.dp),
                )
            } else {
                val now = remember(game.id) { System.currentTimeMillis() }
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button, onClickLabel = "查看详情") { onOpenDetails(game) }
                        .testTag("shelf-title-block"),
                ) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(
                            ShelfBrowsePolicy.titleOf(game),
                            color = textColor,
                            fontFamily = FontFamily.Serif,
                            fontWeight = FontWeight.Bold,
                            fontSize = 22.sp,
                            lineHeight = 28.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false).testTag("shelf-title"),
                        )
                        if (game.favorite) {
                            Icon(
                                Icons.Rounded.Star,
                                contentDescription = "已收藏",
                                tint = Color(0xFFE8B64A),
                                modifier = Modifier.padding(start = 6.dp, top = 5.dp).size(18.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(5.dp))
                    Text(
                        ShelfBrowsePolicy.meta(game, now),
                        color = textColor.copy(alpha = .62f),
                        fontSize = 12.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("shelf-meta"),
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).testTag("shelf-filters"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ShelfFilter.entries.forEach { f ->
                ShelfChip(f.label, browse.filter == f, textColor, dark) { browse.filter = f }
            }
            if (engines.size > 1) {
                Box(Modifier.padding(horizontal = 4.dp).width(1.dp).height(14.dp).background(textColor.copy(alpha = .18f)))
                engines.forEach { e ->
                    ShelfChip(e.displayName, browse.engine == e, textColor, dark) {
                        browse.engine = if (browse.engine == e) null else e
                    }
                }
            }
        }
    }
}

@Composable
private fun ShelfSortButton(
    browse: ShelfBrowseState,
    colors: KireiColors,
    textColor: Color,
    dark: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        ShelfToolButton(Icons.AutoMirrored.Rounded.Sort, "排序：" + browse.sort.label, textColor, dark, label = browse.sort.label) { open = true }
        KireiMenu(expanded = open, onDismissRequest = { open = false }, colors = colors) {
            ShelfSort.entries.forEach { s ->
                KireiMenuItem(KireiMenuItemSpec(s.label, selected = browse.sort == s), colors) {
                    browse.sort = s
                    open = false
                }
            }
        }
    }
}

/** A round (or, with [label], pill) translucent button on the shelf backdrop. */
@Composable
private fun ShelfToolButton(
    icon: ImageVector,
    description: String,
    textColor: Color,
    dark: Boolean,
    label: String? = null,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .height(36.dp)
            .clip(CircleShape)
            .background(textColor.copy(alpha = if (dark) .09f else .06f))
            .border(1.dp, textColor.copy(alpha = if (dark) .12f else .1f), CircleShape)
            .clickable(role = Role.Button, onClickLabel = description, onClick = onClick)
            .padding(horizontal = if (label == null) 8.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, contentDescription = if (label == null) description else null, tint = textColor.copy(alpha = .85f), modifier = Modifier.size(20.dp))
        if (label != null) Text(label, color = textColor.copy(alpha = .85f), fontSize = 12.5.sp, maxLines = 1)
    }
}

@Composable
internal fun ShelfChip(
    label: String,
    on: Boolean,
    textColor: Color,
    dark: Boolean,
    onClick: () -> Unit,
) {
    val ink = if (dark) Color(0xFF111215) else Color(0xFFF7F5F1)
    Box(
        Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(if (on) textColor.copy(alpha = .9f) else textColor.copy(alpha = if (dark) .07f else .05f))
            .border(1.dp, if (on) Color.Transparent else textColor.copy(alpha = if (dark) .12f else .1f), CircleShape)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 13.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            color = if (on) ink else textColor.copy(alpha = .78f),
            fontSize = 12.5.sp,
            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/** The round 详情 button beside 开始游戏, same frosted look at a smaller size. */
@Composable
internal fun ShelfDetailsButton(
    textColor: Color,
    dark: Boolean,
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(textColor.copy(alpha = if (dark) .1f else .07f))
            .border(1.dp, textColor.copy(alpha = if (dark) .16f else .12f), CircleShape)
            .clickable(role = Role.Button, onClickLabel = "游戏详情", onClick = onClick)
            .testTag("shelf-details"),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.Rounded.Info, contentDescription = "游戏详情", tint = textColor.copy(alpha = .85f), modifier = Modifier.size(22.dp))
    }
}
