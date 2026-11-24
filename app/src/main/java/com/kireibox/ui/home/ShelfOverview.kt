package com.kireibox.ui.home

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.Game
import com.kireibox.data.GamePlayState
import com.kireibox.data.playState
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiMenu
import com.kireibox.ui.common.KireiMenuItem
import com.kireibox.ui.common.KireiMenuItemSpec
import com.kireibox.ui.common.KireiSearchField
import com.kireibox.ui.common.KireiSearchFieldOptions
import com.kireibox.ui.common.PlayStateGlyph
import com.kireibox.ui.library.LibraryCoverArt
import com.kireibox.ui.library.LibraryOverviewPolicy
import kotlinx.coroutines.launch

// 书架总览：一屏看到书架上的全部封面（跟随当前的排序、筛选与搜索），按排序分组，
// 顶部的分组条一点就跳过去；点封面回到书架上的那本书，长按看详情（界面上不再写出这句提示）。

/** Grid position of each section header: headers take a full row, so they shift the books after them. */
internal fun overviewHeaderIndex(
    sections: List<ShelfSection>,
    section: Int,
): Int = sections.take(section).sumOf { it.count + 1 }

@OptIn(ExperimentalFoundationApi::class, ExperimentalLayoutApi::class)
@Composable
internal fun ShelfOverview(
    browse: ShelfBrowseState,
    totalCount: Int,
    games: List<Game>,
    sections: List<ShelfSection>,
    selected: Int,
    colors: KireiColors,
    textColor: Color,
    dark: Boolean,
    safeDrawingPadding: PaddingValues,
    bottomContentPadding: Dp,
    onPick: (Int) -> Unit,
    onDetails: (Game) -> Unit,
    onClose: () -> Unit,
) {
    val layoutDirection = LocalLayoutDirection.current
    val grid = rememberLazyGridState()
    val scope = rememberCoroutineScope()
    val now = remember { System.currentTimeMillis() }
    // Open on the book the shelf is showing, with its section heading in view when it is near it.
    LaunchedEffect(Unit) {
        val section = sections.indexOfLast { it.first <= selected }.coerceAtLeast(0)
        val within = selected - (sections.getOrNull(section)?.first ?: 0)
        val header = overviewHeaderIndex(sections, section)
        grid.scrollToItem(if (within < 6) header else header + 1 + within)
    }
    // A new order or filter starts the grid from the top.
    LaunchedEffect(browse.sort, browse.filter, browse.engine, browse.query) {
        if (grid.firstVisibleItemIndex > 0) grid.scrollToItem(0)
    }
    val focusManager = LocalFocusManager.current
    // Tablets and unfolded screens (both sides roomy); a phone on its side keeps phone-size covers.
    val wide = LocalConfiguration.current.run { screenWidthDp >= 600 && screenHeightDp >= 600 }
    val start = 16.dp + safeDrawingPadding.calculateLeftPadding(layoutDirection)
    val end = 16.dp + safeDrawingPadding.calculateRightPadding(layoutDirection)
    Column(
        Modifier
            .fillMaxSize()
            .background(if (dark) Color(0xFF0B0C0F) else Color(0xFFEDEAE4))
            .testTag("shelf-overview"),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(start = start + 4.dp, end = end, top = safeDrawingPadding.calculateTopPadding() + 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (browse.searching) {
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                KireiSearchField(
                    value = browse.query,
                    onValueChange = { browse.query = it },
                    colors = colors,
                    modifier = Modifier.weight(1f),
                    options = KireiSearchFieldOptions(placeholder = "搜索书名", focusRequester = focus, onSearch = { focusManager.clearFocus() }),
                )
            } else {
                Row(Modifier.weight(1f)) {
                    Text("全部书目", color = textColor, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.alignByBaseline())
                    // Only a narrowed list says how many it shows.
                    if (games.size != totalCount) {
                        Text(
                            "${games.size} / $totalCount",
                            color = textColor.copy(alpha = .55f),
                            fontSize = 13.sp,
                            maxLines = 1,
                            modifier = Modifier.alignByBaseline().padding(start = 8.dp),
                        )
                    }
                }
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(textColor.copy(alpha = if (dark) .09f else .06f))
                        .clickable(role = Role.Button, onClickLabel = "搜索书名") { browse.searching = true }
                        .testTag("shelf-overview-search"),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Rounded.Search, contentDescription = "搜索书名", tint = textColor.copy(alpha = .85f), modifier = Modifier.size(22.dp))
                }
            }
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(textColor.copy(alpha = if (dark) .09f else .06f))
                    .clickable(role = Role.Button, onClickLabel = if (browse.searching) "关闭搜索" else "关闭总览") {
                        if (browse.searching) {
                            focusManager.clearFocus(force = true)
                            browse.query = ""
                            browse.searching = false
                        } else {
                            onClose()
                        }
                    }
                    .testTag("shelf-overview-close"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Close, contentDescription = "关闭总览", tint = textColor.copy(alpha = .85f), modifier = Modifier.size(22.dp))
            }
        }
        // Order and filters right here, so finding a game never means leaving the overview. The
        // order is one drop-down pill; the filters wrap rather than run off the edge of a narrow screen.
        FlowRow(
            Modifier
                .fillMaxWidth()
                .padding(start = start, end = end, top = 12.dp)
                .testTag("shelf-overview-controls"),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OverviewSortPill(browse, colors, textColor, dark)
            ShelfFilter.entries.drop(1).forEach { f ->
                ShelfChip(f.label, browse.filter == f, textColor, dark) { browse.filter = if (browse.filter == f) ShelfFilter.ALL else f }
            }
        }
        // Section index: jump straight to 这一周 / 5 – 20 小时 / M …
        if (sections.size > 1) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(start = start, end = end, top = 12.dp, bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                sections.forEachIndexed { i, s ->
                    Row(
                        Modifier
                            .height(30.dp)
                            .clip(CircleShape)
                            .background(textColor.copy(alpha = if (dark) .07f else .05f))
                            .clickable(role = Role.Button) { scope.launch { grid.animateScrollToItem(overviewHeaderIndex(sections, i)) } }
                            .padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(s.label, color = textColor.copy(alpha = .85f), fontSize = 12.5.sp, maxLines = 1)
                        Spacer(Modifier.width(5.dp))
                        Text("${s.count}", color = textColor.copy(alpha = .45f), fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        if (games.isEmpty()) {
            Text(
                if (browse.query.isNotBlank()) "没有找到「${browse.query.trim()}」" else "没有符合条件的游戏",
                color = textColor.copy(alpha = .6f),
                fontSize = 14.sp,
                modifier = Modifier.padding(start = start + 4.dp, top = 24.dp),
            )
        }
        LazyVerticalGrid(
            // Bigger covers on tablets and unfolded screens, so they never turn into a sea of stamps.
            columns = GridCells.Adaptive(if (wide) 132.dp else 100.dp),
            state = grid,
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(top = 6.dp)
                    // Covers scrolling up fade out under the controls instead of being cut off there.
                    .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            Brush.verticalGradient(0f to Color.Transparent, 1f to Color.Black, startY = 0f, endY = 18.dp.toPx()),
                            blendMode = BlendMode.DstIn,
                        )
                    }.testTag("shelf-overview-grid"),
            contentPadding = PaddingValues(start = start, end = end, top = 10.dp, bottom = bottomContentPadding + 24.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            sections.forEach { section ->
                item(key = "h-${section.label}-${section.first}", span = { GridItemSpan(maxLineSpan) }) {
                    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.Bottom) {
                        Text(section.label, color = textColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(8.dp))
                        Text("${section.count} 款", color = textColor.copy(alpha = .45f), fontSize = 12.sp)
                    }
                }
                items(
                    (section.first until section.first + section.count).toList(),
                    key = { games[it].id },
                ) { i ->
                    val game = games[i]
                    val on = i == selected
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .combinedClickable(
                                role = Role.Button,
                                onClickLabel = "在书架上查看",
                                onLongClickLabel = "游戏详情",
                                onLongClick = { onDetails(game) },
                            ) { onPick(i) },
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .aspectRatio(.72f)
                                .clip(RoundedCornerShape(8.dp))
                                .then(if (on) Modifier.border(2.5.dp, textColor, RoundedCornerShape(8.dp)) else Modifier),
                        ) {
                            LibraryCoverArt(game, colors, Modifier.fillMaxSize())
                            if (game.favorite) {
                                Icon(
                                    Icons.Rounded.Star,
                                    contentDescription = "已收藏",
                                    tint = Color(0xFFE8B64A),
                                    modifier =
                                        Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(4.dp)
                                            .size(18.dp)
                                            .background(Color(0x66000000), CircleShape)
                                            .padding(2.dp),
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            ShelfBrowsePolicy.titleOf(game),
                            color = textColor,
                            fontSize = 12.5.sp,
                            lineHeight = 16.sp,
                            fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            PlayStateGlyph(game.playState, colors, size = 9.dp)
                            Spacer(Modifier.width(4.dp))
                            Text(
                                overviewMeta(game, now),
                                color = textColor.copy(alpha = .5f),
                                fontSize = 10.5.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** "Kirikiri · 12 小时" / "ONScripter · 未玩" / "Kirikiri · 已通关" under each cover, after its mark. */
private fun overviewMeta(
    game: Game,
    nowMs: Long,
): String {
    val engine = game.engine?.takeIf { it != com.kireibox.data.EngineType.UNKNOWN }?.displayName
    val play =
        when {
            game.playState != GamePlayState.PLAYING -> game.playState.label
            game.totalPlayTime > 0L -> LibraryOverviewPolicy.compactPlayTime(game.totalPlayTime)
            else -> com.kireibox.ui.library.LibraryLastPlayedLabel.of(game.lastPlayedAt, nowMs)
        }
    return listOfNotNull(engine, play).joinToString(" · ")
}

/** The overview's order as one pill: the current order and a drop-down of the others. */
@Composable
private fun OverviewSortPill(
    browse: ShelfBrowseState,
    colors: KireiColors,
    textColor: Color,
    dark: Boolean,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier
                .height(30.dp)
                .clip(CircleShape)
                .background(textColor.copy(alpha = .9f))
                .clickable(role = Role.DropdownList, onClickLabel = "排序") { open = true }
                .padding(start = 13.dp, end = 8.dp)
                .testTag("shelf-overview-sort"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val ink = if (dark) Color(0xFF111215) else Color(0xFFF7F5F1)
            Text(browse.sort.label, color = ink, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            Icon(Icons.Rounded.ArrowDropDown, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        }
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
