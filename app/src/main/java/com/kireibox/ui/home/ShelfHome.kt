package com.kireibox.ui.home

import android.graphics.Paint
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.Game
import com.kireibox.data.playState
import com.kireibox.ui.KireiActions
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.guide.FeatureTip
import com.kireibox.ui.guide.FeatureTipTrigger
import com.kireibox.ui.guide.LocalFeatureTips
import com.kireibox.ui.interaction.kireiPinch
import com.kireibox.ui.library.LibraryLastPlayedLabel
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Scroll state of the shelf: a near-critically damped spring toward [target], integrated in real
 * time (so it feels the same at 60, 90 or 120 Hz). [vel] is in books per second.
 *
 * [focus] says how much the books near [pos] are pulled out of the row: it dips while the shelf
 * moves quickly, so a fast flick glides along the spines, and recovers gently as it settles.
 */
internal class ShelfScroll(start: Float) {
    var pos by mutableFloatStateOf(start)
    var target by mutableIntStateOf(start.roundToInt())
    var vel = 0f
    var dragging = false
    var scrubbing by mutableStateOf(false)
    var focus = 1f
        private set
    private var speed = 0f
    private var lastPos = start

    /** Advances by [dtSec]; returns true while still moving. */
    fun step(
        dtSec: Float,
        reduced: Boolean,
    ): Boolean {
        val dt = dtSec.coerceIn(0f, .05f)
        val moving = if (dragging) true else spring(dt, reduced)
        trackFocus(dt, reduced)
        return moving
    }

    private fun spring(
        dt: Float,
        reduced: Boolean,
    ): Boolean {
        val t = target.toFloat()
        if (reduced) {
            pos = t
            vel = 0f
            return false
        }
        // Far jumps (from the scrubber) travel faster so they never crawl past dozens of books.
        val far = abs(t - pos) > 3f
        val omega = if (far) ShelfFeel.OMEGA_FAR else ShelfFeel.OMEGA
        val zeta = ShelfFeel.DAMPING
        var p = pos
        var v = vel
        val n = (dt / (1f / 240f)).toInt().coerceAtLeast(1)
        val h = dt / n
        repeat(n) {
            v += (omega * omega * (t - p) - 2f * zeta * omega * v) * h
            p += v * h
        }
        if (abs(t - p) < .0008f && abs(v) < .02f) {
            pos = t
            vel = 0f
            return false
        }
        pos = p
        vel = v
        return true
    }

    private fun trackFocus(
        dt: Float,
        reduced: Boolean,
    ) {
        if (reduced || dt <= 0f) {
            focus = 1f
            lastPos = pos
            return
        }
        val instant = abs(pos - lastPos) / dt
        lastPos = pos
        speed += (instant - speed) * (1f - kotlin.math.exp(-dt / .06f))
        val goal = ShelfFeel.focusFor(speed)
        // Quick to tuck the books in when the shelf speeds up, unhurried when it lets one out.
        val tau = if (goal < focus) .07f else .2f
        focus += (goal - focus) * (1f - kotlin.math.exp(-dt / tau))
    }
}

/** Shelf drag tuning, pure so it can be tested: one book per [ShelfFeel.pxPerBook], flings travel further the faster they are. */
internal object ShelfFeel {
    /** Spring stiffness (rad/s) for ordinary moves and for long scrubber jumps. */
    const val OMEGA = 13f
    const val OMEGA_FAR = 19f

    /** Just under critical: lands cleanly, without the overshoot that pulled the next book out. */
    const val DAMPING = .94f

    /** Focus (how far books are pulled out) at a scroll speed in books per second. */
    fun focusFor(speedBooksPerSec: Float): Float = 1f - .72f * ShelfMotion.smooth((speedBooksPerSec - 1.6f) / 6f)

    fun pxPerBook(
        viewWidthPx: Float,
        unit: Float,
    ): Float = max(ShelfModel.GAP * unit * 1.5f, viewWidthPx * .2f)

    /** Books a release at [velocityPxPerSec] carries on for (negative = towards later books). */
    fun flingBooks(
        velocityPxPerSec: Float,
        pxPerBook: Float,
    ): Float = (-velocityPxPerSec / pxPerBook * .2f).coerceIn(-8f, 8f)

    /** Release speed in books per second, handed to the spring so the shelf carries on without a stall. */
    fun releaseVelocity(
        velocityPxPerSec: Float,
        pxPerBook: Float,
    ): Float = (-velocityPxPerSec / pxPerBook).coerceIn(-40f, 40f)
}

private fun bookInfos(
    games: List<Game>,
    nowMs: Long,
): List<ShelfBookInfo> {
    val longest = games.maxOfOrNull { it.totalPlayTime } ?: 0L
    val sorted = games.map { it.totalPlayTime }.sortedDescending()
    return games.mapIndexed { i, g ->
        val (number, unit) = ShelfPlayLabels.number(g.totalPlayTime)
        ShelfBookInfo(
            id = g.id,
            title = ShelfBrowsePolicy.titleOf(g),
            playNumber = number,
            playUnit = unit,
            lastPlayed = LibraryLastPlayedLabel.of(g.lastPlayedAt, nowMs),
            index = i + 1,
            rank = sorted.indexOfFirst { it == g.totalPlayTime } + 1,
            total = games.size,
            share = if (longest > 0L) g.totalPlayTime.toFloat() / longest else 0f,
            longestLabel = ShelfPlayLabels.longest(longest),
            state = g.playState,
        )
    }
}

private fun mix(
    a: Int,
    b: Int,
    t: Float,
): Color {
    val ca = Color(a)
    val cb = Color(b)
    return Color(
        red = ca.red * t + cb.red * (1 - t),
        green = ca.green * t + cb.green * (1 - t),
        blue = ca.blue * t + cb.blue * (1 - t),
    )
}

/**
 * 书架 home: the library as a row of bunko books on a shelf, seen at an angle. The
 * selected book slides out of the row, turns to show its jacket and settles above the middle of
 * the screen. Rendering is one Canvas: each frame projects the visible books and maps pre-painted
 * jacket/spine bitmaps onto their faces, so the cost per frame is a handful of bitmap draws.
 */
@Composable
internal fun ShelfHome(
    allGames: List<Game>,
    searchIndex: Map<Long, String>,
    colors: KireiColors,
    actions: KireiActions,
    safeDrawingPadding: PaddingValues,
    bottomContentPadding: Dp,
    reducedMotion: Boolean,
    /** Page gutters shared with the library page, so titles and buttons line up across tabs. */
    gutterLeft: Dp,
    gutterRight: Dp,
    modifier: Modifier = Modifier,
    /** Landscape: the cover strip beside the dock on the right instead of the left (设置 → 外观). */
    stripRight: Boolean = false,
) {
    val dark = colors.isDark
    val textColor = if (dark) Color(0xFFF1F1F3) else Color(0xFF1B1A18)
    val browse = rememberSaveable(saver = ShelfBrowseState.Saver) { ShelfBrowseState() }
    val games =
        remember(allGames, searchIndex, browse.sort, browse.filter, browse.engine, browse.query) {
            ShelfBrowsePolicy.arrange(allGames, browse.sort, browse.filter, browse.engine, browse.query, searchIndex)
        }
    val sections = remember(games, browse.sort) { ShelfBrowsePolicy.sections(games, browse.sort, System.currentTimeMillis()) }
    var overview by rememberSaveable { mutableStateOf(false) }
    // First-use tip: with a few books on the shelf, pinching them together opens the overview.
    val tips = LocalFeatureTips.current
    FeatureTipTrigger(FeatureTip.SHELF_OVERVIEW, active = games.size >= SHELF_TIP_MIN_BOOKS && !overview && !browse.searching)
    BackHandler(enabled = overview && !browse.searching) { overview = false }
    // Back closes the search before it leaves the overview or the home page.
    BackHandler(enabled = browse.searching) {
        browse.query = ""
        browse.searching = false
    }
    val layoutDirection = LocalLayoutDirection.current
    val header: @Composable (Game?, String) -> Unit = { game, caption ->
        ShelfBrowseHeader(
            browse = browse,
            selected = game,
            caption = caption,
            textColor = textColor,
            colors = colors,
            dark = dark,
            reducedMotion = reducedMotion,
            onOpenDetails = actions.selectedGame,
            onOpenOverview = { overview = true },
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(
                        start = gutterLeft,
                        end = gutterRight,
                        top = safeDrawingPadding.calculateTopPadding() + ShelfHeaderMetrics.TOP_PAD,
                    ),
        )
    }
    val overviewLayer: @Composable (Int, (Int) -> Unit) -> Unit = { selectedIndex, pick ->
        AnimatedVisibility(
            visible = overview,
            enter = fadeIn(tween(if (reducedMotion) 0 else 220)) + scaleIn(tween(if (reducedMotion) 0 else 260), initialScale = 1.04f),
            exit = fadeOut(tween(if (reducedMotion) 0 else 180)),
        ) {
            ShelfOverview(
                browse = browse,
                totalCount = allGames.size,
                games = games,
                sections = sections,
                selected = selectedIndex,
                colors = colors,
                textColor = textColor,
                dark = dark,
                safeDrawingPadding = safeDrawingPadding,
                bottomContentPadding = bottomContentPadding,
                onPick = { i ->
                    pick(i)
                    overview = false
                },
                onDetails = actions.selectedGame,
                onClose = { overview = false },
            )
        }
    }
    if (games.isEmpty()) {
        Box(modifier.fillMaxSize().background(if (dark) Color(0xFF0B0C0F) else Color(0xFFEDEAE4)).testTag("shelf-home"), contentAlignment = Alignment.Center) {
            val studio = remember(dark) { ShelfLightStudio(dark) }
            Canvas(Modifier.fillMaxSize()) {
                drawIntoCanvas { studio.draw(it.nativeCanvas, 0, size.width / 2f, size.height / 2f) }
            }
            if (allGames.isEmpty()) {
                Text("游戏库还没有游戏", color = textColor.copy(alpha = .7f), fontSize = 15.sp)
            } else {
                Box(Modifier.fillMaxSize()) {
                    header(null, ShelfBrowsePolicy.caption(browse, null))
                    Text(
                        "清除筛选",
                        color = textColor,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier =
                            Modifier
                                .align(Alignment.Center)
                                .clickable { browse.clear() }
                                .padding(16.dp)
                                .testTag("shelf-clear-filters"),
                    )
                }
                overviewLayer(0) { }
            }
        }
        return
    }
    var savedId by rememberSaveable { mutableLongStateOf(-1L) }
    val scroll = remember { ShelfScroll(games.indexOfFirst { it.id == savedId }.coerceAtLeast(0).toFloat()) }
    val selected by remember(games) { derivedStateOf { scroll.pos.roundToInt().coerceIn(0, games.lastIndex) } }
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(games) {
        // A new order or filter keeps the same book in front when it is still on the shelf.
        val at = games.indexOfFirst { it.id == savedId }.coerceAtLeast(0)
        if (scroll.target != at || abs(scroll.pos - at) > .001f) {
            scroll.target = at
            scroll.pos = at.toFloat()
            scroll.vel = 0f
        }
        snapshotFlow { scroll.pos.roundToInt().coerceIn(0, games.lastIndex) }.collect { i ->
            savedId = games[i].id
            // One light tick per book passed while the shelf is being moved.
            if (scroll.dragging || scroll.scrubbing || abs(scroll.vel) > .6f) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        }
    }
    val infos = remember(games) { bookInfos(games, System.currentTimeMillis()) }
    val textures = remember(dark) { mutableStateMapOf<Long, ShelfTextures>() }
    var timeSec by remember { mutableFloatStateOf(0f) }
    val reduced by rememberUpdatedState(reducedMotion)
    LaunchedEffect(Unit) {
        var last = 0L
        var lastTick = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else (now - last) / 1_000_000_000f
                last = now
                val moving = scroll.step(dt, reduced) || scroll.dragging
                // At rest only the selected book's slow sway moves: on a 90/120 Hz screen it is
                // redrawn at about 60 fps instead of every refresh, which looks the same and
                // halves the idle cost. Any movement of the shelf runs at the full rate.
                if (!reduced && (moving || now - lastTick >= 14_000_000L)) {
                    lastTick = now
                    timeSec = (now / 1_000_000_000.0 % 10_000.0).toFloat()
                }
            }
        }
    }
    val contactShadow = remember(dark) { shadowBitmap(if (dark) ShelfSurfaceInk.DARK.shadowColor else ShelfSurfaceInk.LIGHT.shadowColor, soft = false) }
    val softShadow = remember(dark) { shadowBitmap(if (dark) ShelfSurfaceInk.DARK.shadowColor else ShelfSurfaceInk.LIGHT.shadowColor, soft = true) }
    val pages = remember { pagesBitmap() }
    // Drawing objects reused every frame, so a frame allocates next to nothing.
    val frameBuf = remember { ShelfFrameBuffers() }
    val selectedGame = games[selected]
    val swatches = textures[selectedGame.id]?.swatches ?: ShelfPalette.DEFAULT
    // A breath of the selected book's colour in the studio light behind it.
    val studioTint by animateColorAsState(
        if (dark) Color(swatches.vibrant).copy(alpha = .16f) else Color(swatches.lightVibrant).copy(alpha = .2f),
        tween(if (reducedMotion) 0 else 900),
        label = "shelf-studio-tint",
    )
    val studio = remember(dark) { ShelfLightStudio(dark) }
    val caustic = remember(dark) { ShelfLightStudio.causticStrip(dark) }
    // Per-pixel lit books (Android 13+); otherwise the baked textures.
    val material = remember(dark) { shelfBookMaterialOrNull(dark) }
    val localHaze = remember { HazeState() }

    BoxWithConstraints(modifier.fillMaxSize().testTag("shelf-home")) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val landscapeView = widthPx > heightPx
        // Landscape: the text block on the left, the shelf right of it (ShelfLandscape.kt).
        val panelWidth = maxWidth * ShelfLandscapeLayout.PANEL_FRACTION
        val topRoomPx =
            with(density) {
                (safeDrawingPadding.calculateTopPadding() + if (landscapeView) ShelfLandscapeLayout.TOP else ShelfHeaderMetrics.HEADER).toPx()
            }
        val bottomRoomPx =
            with(density) { (bottomContentPadding + if (landscapeView) ShelfLandscapeLayout.BOTTOM else ShelfHeaderMetrics.CONTROLS).toPx() }
        val shelfCenterX = ShelfLandscapeLayout.SHELF_CENTER_X
        val frame =
            remember(widthPx, heightPx, topRoomPx, bottomRoomPx) {
                if (landscapeView) {
                    ShelfFrame.fitLandscape(widthPx, heightPx, shelfCenterX, topRoomPx, heightPx - bottomRoomPx)
                } else {
                    ShelfFrame.fitPortrait(widthPx, heightPx, topRoomPx, heightPx - bottomRoomPx)
                }
            }
        val unit = ShelfCamera(widthPx, heightPx, 0f, frame).unit
        // Textures are painted at the size the pulled-out book reaches (it comes ~10% closer).
        val pxPerUnit = (unit * 1.12f).coerceIn(1f, 2.8f)
        // Finished textures come from ShelfTextureCache (memory, then disk, then built once).
        val nsfwBlur = LocalNsfwBlurEnabled.current
        val appContext = LocalContext.current.applicationContext
        val bake = material == null
        val textureKeys =
            remember(games, infos, dark, bake, pxPerUnit, nsfwBlur) {
                games.mapIndexed { i, g -> ShelfTextureCache.key(g, infos[i], dark, bake, pxPerUnit, g.nsfw && nsfwBlur) }
            }
        // When a texture first arrived, for a short fade-in instead of a pop.
        val readyAt = remember(dark) { HashMap<Long, Long>() }
        // Loaders reach a few books beyond what is drawn, so a fling lands on finished books.
        val center by remember { derivedStateOf { scroll.target } }
        val from = (center - TEXTURE_RADIUS - PREFETCH_EXTRA).coerceAtLeast(0)
        val to = (center + TEXTURE_RADIUS + PREFETCH_EXTRA).coerceAtMost(games.lastIndex)
        for (i in from..to) {
            val game = games[i]
            key(game.id) {
                ShelfTextureLoader(game, infos[i], textureKeys[i], dark, bake, pxPerUnit, game.nsfw && nsfwBlur, abs(i - center)) { tex, fresh ->
                    if (fresh) readyAt[game.id] = System.nanoTime()
                    textures[game.id] = tex
                }
                DisposableEffect(game.id, textures) { onDispose { textures.remove(game.id) } }
            }
        }
        // Once the shelf is up, build the rest of the library into the disk cache, nearest first,
        // so later flings and later launches read finished books instead of decoding covers.
        LaunchedEffect(textureKeys) {
            // Only after the books on screen are in, so it never competes with them.
            delay(1500)
            var waited = 0
            while (waited < 20 && (center - ShelfModel.DRAW_RADIUS..center + ShelfModel.DRAW_RADIUS).any { it in games.indices && ShelfTextureCache.peek(textureKeys[it]) == null }) {
                delay(500)
                waited++
            }
            val order = games.indices.sortedBy { abs(it - scroll.target) }
            for (i in order) {
                val k = textureKeys[i]
                if (ShelfTextureCache.peek(k) != null || withContext(Dispatchers.IO) { ShelfTextureCache.onDisk(appContext, k) }) continue
                ShelfTextureCache.obtain(
                    appContext, k, games[i], infos[i], dark, bake, pxPerUnit, games[i].nsfw && nsfwBlur,
                    remember = abs(i - scroll.target) <= TEXTURE_RADIUS + PREFETCH_EXTRA,
                )
            }
        }
        val lastFrame = remember { ArrayList<Pair<Int, ShelfBookQuads>>() }
        val sens = ShelfFeel.pxPerBook(widthPx, unit)
        val currentGames by rememberUpdatedState(games)
        val launch by rememberUpdatedState(actions.launchGame)
        val openDetails by rememberUpdatedState(actions.selectedGame)
        Box(
            Modifier
                .fillMaxSize()
                .hazeSource(localHaze)
                // Pinch the shelf together to see every book at once.
                .kireiPinch(
                    enabled = !overview,
                    onPinch = { _, _ -> tips?.complete(FeatureTip.SHELF_OVERVIEW) },
                    onPinchEnd = { scale -> if (scale < .85f) overview = true },
                ),
        ) {
            Canvas(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        fun hitAt(
                            x: Float,
                            y: Float
                        ): Int? =
                            lastFrame.asReversed().firstOrNull { (_, q) ->
                                q.cover?.contains(x, y) == true ||
                                    q.spine?.contains(x, y) == true ||
                                    q.top?.contains(x, y) == true
                            }?.first
                        detectTapGestures(
                            // Long press on any book: its details, without moving the shelf.
                            onLongPress = { offset ->
                                val hit = hitAt(offset.x, offset.y) ?: return@detectTapGestures
                                currentGames.getOrNull(hit)?.let {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    openDetails(it)
                                }
                            },
                        ) { offset ->
                            val hit = hitAt(offset.x, offset.y) ?: return@detectTapGestures
                            val list = currentGames
                            if (hit == scroll.target && abs(scroll.pos - hit) < .05f) {
                                list.getOrNull(hit)?.let(launch)
                            } else {
                                scroll.target = hit.coerceIn(0, list.lastIndex)
                            }
                        }
                    }.pointerInput(sens) {
                        val tracker = VelocityTracker()
                        var startPos = 0f
                        var dragged = 0f
                        detectHorizontalDragGestures(
                            onDragStart = {
                                tracker.resetTracking()
                                scroll.dragging = true
                                scroll.vel = 0f
                                startPos = scroll.pos
                                dragged = 0f
                            },
                            onDragEnd = {
                                val v = tracker.calculateVelocity().x
                                val fling = ShelfFeel.flingBooks(v, sens)
                                scroll.target = (scroll.pos + fling).roundToInt().coerceIn(0, currentGames.lastIndex)
                                // Past the ends the rubber band springs back from rest.
                                val inside = scroll.pos >= 0f && scroll.pos <= currentGames.lastIndex
                                scroll.vel = if (inside) ShelfFeel.releaseVelocity(v, sens) else 0f
                                scroll.dragging = false
                            },
                            onDragCancel = {
                                scroll.target = scroll.pos.roundToInt().coerceIn(0, currentGames.lastIndex)
                                scroll.dragging = false
                            },
                        ) { change, amount ->
                            change.consume()
                            tracker.addPosition(change.uptimeMillis, change.position)
                            dragged += amount
                            val last = currentGames.lastIndex.toFloat()
                            var p = startPos - dragged / sens
                            if (p < 0f) p *= .3f
                            if (p > last) p = last + (p - last) * .3f
                            scroll.pos = p
                        }
                    },
            ) {
                val pos = scroll.pos
                val t = timeSec
                val cam = ShelfCamera(size.width, size.height, pos, frame)
                val ink = if (dark) ShelfSurfaceInk.DARK else ShelfSurfaceInk.LIGHT
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    val sel = pos.roundToInt().coerceIn(0, games.lastIndex)
                    val selPose = ShelfMotion.pose(sel, pos, t, reducedMotion, scroll.focus)
                    // 1. The studio: a seamless sweep and one soft light, the selected book's colour behind it.
                    val glowAt = cam.point(selPose.x, selPose.y, selPose.z)
                    studio.draw(nc, studioTint.toArgb(), glowAt[0], glowAt[1])
                    val center = pos.roundToInt()
                    val drawn = frameBuf.drawn
                    val poses = frameBuf.poses
                    drawn.clear()
                    poses.clear()
                    for (i in (center - ShelfModel.DRAW_RADIUS).coerceAtLeast(0)..(center + ShelfModel.DRAW_RADIUS).coerceAtMost(games.lastIndex)) {
                        val pose = ShelfMotion.pose(i, pos, t, reducedMotion, scroll.focus)
                        val quads = cam.book(pose)
                        // Books wholly off screen are neither drawn nor shadowed nor mirrored.
                        if (!quads.onScreen(size.width, size.height)) continue
                        poses[i] = pose
                        drawn += i to quads
                    }
                    // Exact back-to-front order, so a book sliding out of the row is never painted
                    // over the neighbour that still hides part of it.
                    frameBuf.order.sort(drawn, poses, cam.eyeTrack)
                    val track = pos * ShelfModel.GAP
                    // 2. The floor under the floating glass shelf: the plate's own faint shadow, the
                    //    books' shadows through it, and the bright line its front edge bends there.
                    val floorY = ShelfLightStudio.FLOOR_Y
                    val front = ShelfModel.SHELF_DEPTH / 2f + BOARD_EXTRA_FRONT
                    val floorPaint = frameBuf.floorPaint
                    floorPaint.alpha = if (dark) 90 else 26
                    mapBitmap(nc, softShadow, cam.floorStrip(track - 1100f, track + 1100f, floorY, -ShelfModel.SHELF_DEPTH / 2f - 30f, front + 40f), floorPaint)
                    for ((i, _) in drawn) {
                        val p = poses.getValue(i)
                        floorPaint.alpha = ((if (dark) 70 else 30) * (1f - p.turn * .5f)).roundToInt()
                        mapBitmap(nc, softShadow, cam.footprint(p, floorY, ShelfModel.BOOK_W / 2f + 22f, ShelfModel.BOOK_D / 2f + 18f, 10f, 6f), floorPaint)
                    }
                    floorPaint.alpha = 255
                    // The glint sits under the selected book and travels with it.
                    mapBitmap(nc, caustic, cam.floorStrip(selPose.x - 120f, selPose.x + 120f, floorY, front - 6f, front + 40f), floorPaint)
                    // 3. The glass shelf, with the books mirrored in it.
                    val board = cam.shelfBoard(track - 900f, track + 900f, extraFront = BOARD_EXTRA_FRONT)
                    val reflectPaint = frameBuf.reflectPaint.apply { alpha = if (dark) 96 else 88 }
                    val feetY = cam.point(track, 0f, ShelfModel.BOOK_D / 2f)[1]
                    drawGlassBoard(nc, board.first, board.second, dark, feetY, size.height * .085f) { rc ->
                        for ((i, _) in drawn) {
                            val tex = textures[games[i].id] ?: ShelfTextureCache.peek(textureKeys.getOrNull(i)) ?: continue
                            val m = cam.book(poses.getValue(i), mirror = true)
                            m.spine?.let { mapBitmap(rc, tex.spine, it, reflectPaint) }
                            m.cover?.let { mapBitmap(rc, tex.cover, it, reflectPaint) }
                        }
                    }
                    // 3. Shadows: a wide penumbra away from the light, then tight contact occlusion that
                    //    fades as the selected book lifts off the board.
                    val shadowPaint = frameBuf.shadowPaint
                    for ((i, q) in drawn) {
                        val p = poses.getValue(i)
                        // The lifted book keeps a soft shadow under it, so it reads as floating
                        // just above the glass rather than pasted on the backdrop.
                        shadowPaint.alpha = (ink.softAlpha * (.75f + .5f * p.turn) * 255).roundToInt().coerceIn(0, 255)
                        mapBitmap(nc, softShadow, q.soft, shadowPaint)
                    }
                    for ((i, q) in drawn) {
                        val p = poses.getValue(i)
                        val a = ink.contactAlpha * (1f - p.turn * .85f)
                        if (a < .01f) continue
                        shadowPaint.alpha = (a * 255).roundToInt().coerceIn(0, 255)
                        mapBitmap(nc, contactShadow, q.contact, shadowPaint)
                    }
                    // 4. Books, far to near.
                    val dimK = if (dark) .24f else .03f
                    val soft = if (dark) 1f else .45f
                    val bitmapPaint = frameBuf.bitmapPaint
                    if (Build.VERSION.SDK_INT >= 33) material?.begin(cam)
                    val obi = OBI_UV
                    for ((i, q) in drawn) {
                        val p = poses.getValue(i)
                        val tex = textures[games[i].id] ?: ShelfTextureCache.peek(textureKeys.getOrNull(i))
                        val fade = readyAt[games[i].id]?.let { ((System.nanoTime() - it) / 160_000_000f).coerceIn(0f, 1f) } ?: 1f
                        val texAlpha = (fade * 255).roundToInt()
                        val dim = dimK * (1f - p.near)
                        val ao = 1f - p.turn
                        q.back?.let {
                            fillQuad(nc, it, ink.back)
                            lightFace(nc, it, dim, ao, soft)
                        }
                        q.top?.let {
                            if (Build.VERSION.SDK_INT < 33 || material?.face(nc, pages, it, ShelfBookMaterial.ALL, ShelfBookMaterial.NONE, ShelfModel.BOOK_W / pages.width, dim, 0f, 255) != true) {
                                bitmapPaint.alpha = 255
                                mapBitmap(nc, pages, it, bitmapPaint)
                                lightFace(nc, it, dim, 0f, soft)
                            }
                        }
                        bitmapPaint.alpha = texAlpha
                        // A blank volume until the texture arrives, then the texture fades in over it.
                        q.spine?.let {
                            if (tex == null || texAlpha < 255) fillQuad(nc, it, ink.placeholder)
                            // The spine is printed jacket (laminate) down to the obi: no paper label.
                            if (tex == null || Build.VERSION.SDK_INT < 33 || material?.face(nc, tex.spine, it, obi, ShelfBookMaterial.NONE, ShelfModel.BOOK_H / tex.spine.height, dim * 1.3f, ao, texAlpha) != true) {
                                if (tex != null) mapBitmap(nc, tex.spine, it, bitmapPaint)
                                lightFace(nc, it, dim * 1.3f, ao, soft)
                            }
                        }
                        q.cover?.let {
                            if (tex == null || texAlpha < 255) fillQuad(nc, it, ink.placeholder)
                            if (tex == null || Build.VERSION.SDK_INT < 33 || material?.face(nc, tex.cover, it, obi, ShelfBookMaterial.NONE, ShelfModel.BOOK_H / tex.cover.height, dim, ao, texAlpha) != true) {
                                if (tex != null) mapBitmap(nc, tex.cover, it, bitmapPaint)
                                lightFace(nc, it, dim, ao, soft)
                                sheen(nc, it, 1f - ShelfModel.OBI_FRACTION, dark)
                            }
                        }
                    }
                    lastFrame.clear()
                    lastFrame.addAll(drawn)
                }
            }
        }
        val section = sections.lastOrNull { it.first <= selected }?.label
        val caption = ShelfBrowsePolicy.caption(browse, section)
        val strip: @Composable (Modifier) -> Unit = { m ->
            if (games.size > 1) {
                // The books either side, as covers: what is left and right of this one at a glance.
                ShelfFilmstrip(games = games, sections = sections, scroll = scroll, colors = colors, textColor = textColor, modifier = m)
            }
        }
        val start: @Composable () -> Unit = {
            FrostedStartButton(dark, textColor, localHaze) { games.getOrNull(selected)?.let(actions.launchGame) }
        }
        // While the search keyboard is up the controls would ride up over the books: they wait below it.
        val imeUp = WindowInsets.ime.getBottom(density) > 0
        if (landscapeView) {
            ShelfLandscapeChrome(
                browse = browse,
                selected = games[selected],
                strip =
                    if (games.size > 1) {
                        { m -> ShelfFilmstrip(games = games, sections = sections, scroll = scroll, colors = colors, textColor = textColor, modifier = m, compact = true) }
                    } else {
                        null
                    },
                caption = caption,
                textColor = textColor,
                colors = colors,
                dark = dark,
                reducedMotion = reducedMotion,
                insets =
                    ShelfLandscapeInsets(
                        panelWidth = panelWidth,
                        start = gutterLeft,
                        end = gutterRight,
                        headerTop = safeDrawingPadding.calculateTopPadding() + ShelfHeaderMetrics.TOP_PAD,
                        top = with(density) { topRoomPx.toDp() },
                        bottom = with(density) { bottomRoomPx.toDp() },
                        stripBottom = landscapeDockRowBottom(maxHeight, safeDrawingPadding, bottomContentPadding),
                        sideSlot = landscapeSideSlot(maxWidth, maxHeight, safeDrawingPadding, if (stripRight) gutterRight else gutterLeft, layoutDirection),
                        stripRight = stripRight,
                    ),
                showStart = !imeUp,
                onOpenDetails = actions.selectedGame,
                onOpenOverview = { overview = true },
                start = start,
            )
        } else {
            header(games[selected], caption)
            if (!imeUp) {
                Column(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(start = gutterLeft, end = gutterRight, bottom = bottomContentPadding + 16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    strip(Modifier.widthIn(max = ShelfHeaderMetrics.MAX_COLUMN))
                    if (games.size > 1) Spacer(Modifier.height(16.dp))
                    start()
                }
            }
        }
        overviewLayer(selected) { i -> scroll.target = i.coerceIn(0, games.lastIndex) }
    }
}

/** Per-frame drawing objects of the 2D shelf, kept across frames instead of reallocated. */
private class ShelfFrameBuffers {
    val drawn = ArrayList<Pair<Int, ShelfBookQuads>>(2 * ShelfModel.DRAW_RADIUS + 1)
    val poses = HashMap<Int, ShelfPose>(2 * (2 * ShelfModel.DRAW_RADIUS + 1))
    val floorPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val reflectPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val shadowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    val order = ShelfDrawOrder()
}

/** The obi band's uv rect (u0, v0, u1, v1) on jacket and spine: matte paper. */
private val OBI_UV = floatArrayOf(0f, 1f - ShelfModel.OBI_FRACTION, 1f, 1f)

/** Gets one book's finished textures from [ShelfTextureCache]; `fresh` is false for a memory hit. */
@Composable
private fun ShelfTextureLoader(
    game: Game,
    info: ShelfBookInfo,
    cacheKey: String,
    dark: Boolean,
    bakeMaterial: Boolean,
    pxPerUnit: Float,
    blurred: Boolean,
    /** Books from the centre: the nearest start first, so the selected book never waits behind prefetch. */
    distance: Int,
    onReady: (ShelfTextures, Boolean) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val ready by rememberUpdatedState(onReady)
    LaunchedEffect(cacheKey) {
        ShelfTextureCache.peek(cacheKey)?.let {
            ready(it, false)
            return@LaunchedEffect
        }
        delay(distance * 45L)
        // Retries: a cover can fail for a moment (slow storage, memory pressure, a memory trim that
        // cancelled the load), and a failure is never cached, so the book would stay blank for good.
        var tex = ShelfTextureCache.obtain(context, cacheKey, game, info, dark, bakeMaterial, pxPerUnit, blurred)
        for (pause in TEXTURE_RETRY_PAUSES_MS) {
            if (tex != null) break
            delay(pause)
            tex = ShelfTextureCache.obtain(context, cacheKey, game, info, dark, bakeMaterial, pxPerUnit, blurred)
        }
        tex?.let { ready(it, true) }
    }
}

private val TEXTURE_RETRY_PAUSES_MS = longArrayOf(1_500L, 4_000L)

/** Fewer books than this and there is no overview worth a tip. */
private const val SHELF_TIP_MIN_BOOKS = 3
