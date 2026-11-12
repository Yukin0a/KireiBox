package com.kireibox.ui.interaction

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Casino
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.GameSearchIndex
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.GlassIconButton
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiSearchField
import com.kireibox.ui.common.KireiSearchFieldOptions
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.kireiReducedMotion
import com.kireibox.ui.common.rememberKireiHaptics
import com.kireibox.ui.library.LibraryCoverArt
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.random.Random

// 随心启动: swipe up on the dock from anywhere and a launcher rises over the page — type a few
// letters and tap, or let 随机一部 roll the shelf like a slot machine when you cannot decide.

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // search, roll and grid share the launcher state
@Composable
internal fun KireiQuickLauncher(
    games: List<Game>,
    searchIndex: Map<Long, String>,
    colors: KireiColors,
    haze: HazeState?,
    contentPadding: PaddingValues,
    onLaunch: (Game) -> Unit,
    onDismiss: () -> Unit,
) {
    val reduced = kireiReducedMotion()
    val haptics = rememberKireiHaptics()
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    // Recently played first; never-played games keep the library order after them.
    val shelf = remember(games) { games.filterNot { it.hidden }.sortedByDescending { it.lastPlayedAt } }
    val results = remember(shelf, searchIndex, query) { shelf.filter { GameSearchIndex.matches(searchIndex[it.id], query) } }
    var rolling by remember { mutableStateOf(false) }
    var highlighted by remember { mutableIntStateOf(-1) }
    var landed by remember { mutableStateOf(false) }
    val gridState = rememberLazyGridState()
    val rise = remember { Animatable(if (reduced) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { rise.animateTo(1f, spring(dampingRatio = .8f, stiffness = 300f)) }
    val close: () -> Unit = {
        if (!closing) {
            closing = true
            scope.launch {
                if (!reduced) rise.animateTo(0f, tween(200))
                onDismiss()
            }
        }
    }
    BackHandler { close() }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) {
        delay(250)
        runCatching { focus.requestFocus() }
    }
    LaunchedEffect(query) {
        highlighted = -1
        landed = false
    }

    fun roll() {
        if (rolling || results.isEmpty()) return
        rolling = true
        landed = false
        scope.launch {
            // Slot machine: quick ticks that slow down, each one a light haptic, landing on a random card.
            val target = Random.nextInt(results.size)
            val steps = if (reduced) 1 else 18 + Random.nextInt(6)
            var index = if (results.size == 1) 0 else Random.nextInt(results.size)
            for (step in 0 until steps) {
                index = if (step == steps - 1) target else (index + 1 + Random.nextInt(results.size.coerceAtLeast(1))) % results.size
                highlighted = index
                haptics.tick()
                runCatching { gridState.animateScrollToItem(index) }
                delay(35L + (step * step * 1.3f).toLong())
            }
            highlighted = target
            landed = true
            haptics.confirm()
            rolling = false
        }
    }

    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = rise.value.coerceIn(0f, 1f) }
            .background(colors.scrim)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = close)
            .semantics { paneTitle = "随心启动" },
    ) {
        Column(
            Modifier.fillMaxSize()
                .padding(contentPadding)
                .padding(horizontal = KireiSpacing.lg, vertical = KireiSpacing.md)
                .graphicsLayer {
                    translationY = (1f - rise.value) * size.height * .35f
                }
                .clip(KireiShapes.xl)
                .background(colors.background)
                .border(1.dp, colors.strokeStrong, KireiShapes.xl)
                // Taps inside the panel stay inside.
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                .padding(KireiSpacing.md),
            verticalArrangement = Arrangement.spacedBy(KireiSpacing.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(KireiSpacing.xs)) {
                Column(Modifier.weight(1f)) {
                    Text("随心启动", color = colors.text, style = AppleTypography.headlineMedium)
                    Text(
                        if (landed) "就决定是这部了！点一下开始" else "搜一搜，或者交给运气",
                        color = colors.secondary,
                        style = AppleTypography.bodySmall,
                    )
                }
                KireiSearchField(
                    value = query,
                    onValueChange = { query = it },
                    colors = colors,
                    modifier = Modifier.weight(1.4f),
                    options = KireiSearchFieldOptions(placeholder = "搜索游戏名、引擎…", focusRequester = focus),
                )
                RollButton(colors, rolling, enabled = results.isNotEmpty(), onClick = ::roll)
                GlassIconButton(Icons.Rounded.Close, "关闭", colors, haze, onClick = close, opaqueFill = true)
            }
            if (results.isEmpty()) {
                Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(if (shelf.isEmpty()) "游戏库还是空的" else "没有找到「$query」", color = colors.secondary, style = AppleTypography.bodyMedium)
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(LauncherCardWidth),
                    state = gridState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(KireiSpacing.sm),
                    verticalArrangement = Arrangement.spacedBy(KireiSpacing.sm),
                ) {
                    itemsIndexed(results, key = { _, g -> g.id }) { i, game ->
                        LauncherCard(game, colors, highlighted = i == highlighted, landed = landed && i == highlighted) {
                            haptics.confirm()
                            onLaunch(game)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RollButton(
    colors: KireiColors,
    rolling: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val spin = remember { Animatable(0f) }
    LaunchedEffect(rolling) {
        if (rolling) spin.animateTo(spin.value + 720f, tween(1_400))
    }
    Row(
        Modifier.height(48.dp)
            .clip(KireiShapes.full)
            .background(colors.accent)
            .clickable(enabled = enabled && !rolling, role = Role.Button, onClick = onClick)
            .padding(horizontal = KireiSpacing.md),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Casino, null, tint = colors.onAccent, modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = spin.value })
        Spacer(Modifier.size(6.dp))
        Text("随机一部", color = colors.onAccent, style = AppleTypography.labelLarge)
    }
}

@Composable
private fun LauncherCard(
    game: Game,
    colors: KireiColors,
    highlighted: Boolean,
    landed: Boolean,
    onClick: () -> Unit,
) {
    val lift by animateFloatAsState(if (highlighted) 1f else 0f, spring(dampingRatio = .5f, stiffness = 600f), label = "launcherLift")
    Column(
        Modifier.graphicsLayer {
            val s = 1f + .08f * lift
            scaleX = s
            scaleY = s
        }.clickable(role = Role.Button, onClick = onClick),
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(.75f)
                .clip(KireiShapes.md)
                .border(if (highlighted) 3.dp else 1.dp, if (highlighted) colors.accent else colors.stroke, KireiShapes.md),
        ) {
            LibraryCoverArt(game, colors, Modifier.fillMaxSize())
            if (landed) {
                Box(
                    Modifier.align(Alignment.Center)
                        .size(52.dp)
                        .clip(KireiShapes.full)
                        .background(colors.accent),
                    contentAlignment = Alignment.Center,
                ) { Icon(Icons.Rounded.PlayArrow, "开始游戏", tint = colors.onAccent, modifier = Modifier.size(30.dp)) }
            }
        }
        Text(
            game.title.orEmpty(),
            color = if (highlighted) colors.accent else colors.text,
            style = AppleTypography.labelLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

private val LauncherCardWidth: Dp = 104.dp
