package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kireibox.data.Game
import com.kireibox.ui.KireiActions
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.library.LibraryLastPlayedLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Scroll state of the shelf: a critically-damped-ish spring toward [target]. */
private class ShelfScroll(start: Float) {
    var pos by mutableFloatStateOf(start)
    var target by mutableIntStateOf(start.roundToInt())
    var vel = 0f
    var dragging = false

    /** Advances one 60 Hz step; returns true while still moving. */
    fun step(reduced: Boolean): Boolean {
        if (dragging) return true
        val t = target.toFloat()
        if (reduced) {
            pos = t
            vel = 0f
            return false
        }
        vel += (t - pos) * .075f
        vel *= .74f
        val next = pos + vel
        if (abs(t - next) < .0004f && abs(vel) < .0004f) {
            pos = t
            vel = 0f
            return false
        }
        pos = next
        return true
    }
}

private fun bookInfos(
    games: List<Game>,
    nowMs: Long,
): List<ShelfBookInfo> {
    val longest = games.maxOfOrNull { it.totalPlayTime } ?: 0L
    val ranks = games.map { g -> games.count { it.totalPlayTime > g.totalPlayTime } + 1 }
    return games.mapIndexed { i, g ->
        val (number, unit) = ShelfPlayLabels.number(g.totalPlayTime)
        ShelfBookInfo(
            id = g.id,
            title = g.title?.takeIf { it.isNotBlank() } ?: "未命名游戏",
            playNumber = number,
            playUnit = unit,
            lastPlayed = LibraryLastPlayedLabel.of(g.lastPlayedAt, nowMs),
            index = i + 1,
            rank = ranks[i],
            total = games.size,
            share = if (longest > 0L) g.totalPlayTime.toFloat() / longest else 0f,
            longestLabel = ShelfPlayLabels.longest(longest),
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
 * 书架1 / 书架2 home: the library as a row of bunko books on a shelf, seen at an angle. The
 * selected book slides out of the row, turns to show its jacket and settles in the middle of the
 * screen. Rendering is one Canvas: each frame projects the visible books and maps pre-painted
 * jacket/spine bitmaps onto their faces, so the cost per frame is a handful of bitmap draws.
 */
@Composable
internal fun ShelfHome(
    games: List<Game>,
    variant: ShelfVariant,
    colors: KireiColors,
    actions: KireiActions,
    safeDrawingPadding: PaddingValues,
    bottomContentPadding: Dp,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val dark = colors.isDark
    val textColor = if (dark) Color(0xFFF1F1F3) else Color(0xFF151518)
    if (games.isEmpty()) {
        Box(modifier.fillMaxSize().background(if (dark) Color(0xFF0B0C0F) else Color(0xFFE2E0DB)).testTag("shelf-home"), contentAlignment = Alignment.Center) {
            Text("游戏库还没有游戏", color = textColor.copy(alpha = .7f), fontSize = 15.sp)
        }
        return
    }
    var saved by rememberSaveable { mutableIntStateOf(0) }
    val scroll = remember { ShelfScroll(saved.coerceIn(0, games.lastIndex).toFloat()) }
    LaunchedEffect(games.size) {
        if (scroll.target > games.lastIndex) scroll.target = games.lastIndex
    }
    val selected by remember(games) { derivedStateOf { scroll.pos.roundToInt().coerceIn(0, games.lastIndex) } }
    LaunchedEffect(selected) { saved = selected }
    val infos = remember(games) { bookInfos(games, System.currentTimeMillis()) }
    val textures = remember(variant, dark) { mutableStateMapOf<Long, ShelfTextures>() }
    var timeSec by remember { mutableFloatStateOf(0f) }
    val reduced by rememberUpdatedState(reducedMotion)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dtMs = if (last == 0L) 16.7f else (now - last) / 1_000_000f
                last = now
                val steps = (dtMs / 16.7f).roundToInt().coerceIn(1, 4)
                repeat(steps) { scroll.step(reduced) }
                if (!reduced) timeSec = (now / 1_000_000_000.0 % 10_000.0).toFloat()
            }
        }
    }
    val shadowBitmap = remember { ShelfTexturePainter.shadowBitmap() }
    val selectedGame = games[selected]
    val swatches = textures[selectedGame.id]?.swatches ?: ShelfPalette.DEFAULT
    val bgCenter by animateColorAsState(
        if (dark) mix(swatches.darkMuted, 0xFF121317.toInt(), .7f) else mix(swatches.lightMuted, 0xFFECEBE7.toInt(), .55f),
        tween(600),
        label = "shelf-bg-center",
    )
    val bgMid by animateColorAsState(
        if (dark) mix(swatches.darkMuted, 0xFF0C0D10.toInt(), .18f) else mix(swatches.lightMuted, 0xFFDFDDD8.toInt(), .3f),
        tween(600),
        label = "shelf-bg-mid",
    )
    val bgEdge = if (dark) Color(0xFF0A0B0D) else Color(0xFFD8D6D0)

    BoxWithConstraints(modifier.fillMaxSize().testTag("shelf-home")) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val frame = ShelfFrame.forView(widthPx, heightPx)
        val layoutDirection = LocalLayoutDirection.current
        val unit = ShelfCamera(widthPx, heightPx, 0f, frame).unit
        // Textures are painted at the size the pulled-out book reaches (it comes ~10% closer).
        val pxPerUnit = (unit * 1.12f).coerceIn(1f, 2.8f)
        Box(
            Modifier.fillMaxSize().background(
                Brush.radialGradient(
                    0f to bgCenter,
                    .6f to bgMid,
                    1f to bgEdge,
                    center = Offset(widthPx / 2f, heightPx * .5f),
                    radius = max(widthPx, heightPx) * .62f,
                ),
            ),
        )
        // Texture loaders for the books around the scroll position.
        val center by remember { derivedStateOf { scroll.target } }
        val from = (center - TEXTURE_RADIUS).coerceAtLeast(0)
        val to = (center + TEXTURE_RADIUS).coerceAtMost(games.lastIndex)
        for (i in from..to) {
            val game = games[i]
            key(game.id) {
                ShelfTextureLoader(game, infos[i], variant, dark, pxPerUnit) { textures[game.id] = it }
                DisposableEffect(game.id) { onDispose { textures.remove(game.id) } }
            }
        }
        val lastFrame = remember { ArrayList<Pair<Int, ShelfBookQuads>>() }
        val sens = ShelfModel.GAP * unit
        val currentGames by rememberUpdatedState(games)
        val launch by rememberUpdatedState(actions.launchGame)
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures { offset ->
                        val hit =
                            lastFrame.asReversed().firstOrNull { (_, q) ->
                                q.cover?.contains(offset.x, offset.y) == true ||
                                    q.spine?.contains(offset.x, offset.y) == true ||
                                    q.top?.contains(offset.x, offset.y) == true
                            }?.first ?: return@detectTapGestures
                        val list = currentGames
                        if (hit == scroll.target && abs(scroll.pos - hit) < .05f) {
                            list.getOrNull(hit)?.let(launch)
                        } else {
                            scroll.target = hit.coerceIn(0, list.lastIndex)
                        }
                    }
                }.pointerInput(Unit) {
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
                            val fling = (-v / sens * .12f).coerceIn(-2.5f, 2.5f)
                            scroll.target = (scroll.pos + fling).roundToInt().coerceIn(0, currentGames.lastIndex)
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
                        if (p < 0f) p *= .35f
                        if (p > last) p = last + (p - last) * .35f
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
                val board = cam.shelfBoard(pos * ShelfModel.GAP - 900f, pos * ShelfModel.GAP + 900f)
                fillQuad(nc, board.first, ink.shelfTop)
                fillQuad(nc, board.second, ink.shelfFront)
                val center = pos.roundToInt()
                val drawn = ArrayList<Pair<Int, ShelfBookQuads>>()
                val poses = HashMap<Int, ShelfPose>()
                for (i in (center - ShelfModel.DRAW_RADIUS).coerceAtLeast(0)..(center + ShelfModel.DRAW_RADIUS).coerceAtMost(games.lastIndex)) {
                    val pose = ShelfMotion.pose(i, pos, t, reducedMotion)
                    poses[i] = pose
                    drawn += i to cam.book(pose)
                }
                drawn.sortBy { it.second.depth }
                val shadowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                for ((i, q) in drawn) {
                    val p = poses.getValue(i)
                    shadowPaint.alpha = ((ink.shadowAlpha - p.turn * .25f) * 255).roundToInt().coerceIn(0, 255)
                    mapBitmap(nc, shadowBitmap, q.shadow, shadowPaint)
                }
                val dimK = if (dark) .22f else .07f
                val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                for ((i, q) in drawn) {
                    val p = poses.getValue(i)
                    val tex = textures[games[i].id]
                    val dim = dimK * (1f - p.near)
                    q.back?.let { fillQuad(nc, it, ink.back) ; shade(nc, it, dim) }
                    q.top?.let { fillQuad(nc, it, ink.pages); shade(nc, it, dim) }
                    q.spine?.let {
                        if (tex != null) mapBitmap(nc, tex.spine, it, bitmapPaint) else fillQuad(nc, it, ink.placeholder)
                        shade(nc, it, dim * 1.3f)
                    }
                    q.cover?.let {
                        if (tex != null) mapBitmap(nc, tex.cover, it, bitmapPaint) else fillQuad(nc, it, ink.placeholder)
                        shade(nc, it, dim)
                    }
                }
                lastFrame.clear()
                lastFrame.addAll(drawn)
            }
        }
        AnimatedContent(
            targetState = infos[selected].title,
            transitionSpec = {
                (fadeIn(tween(420)) + slideInVertically(tween(420)) { it / 5 }) togetherWith fadeOut(tween(160))
            },
            label = "shelf-title",
            modifier =
                Modifier
                    .fillMaxWidth(if (frame.landscape) .42f else 1f)
                    .padding(
                        start = 24.dp + safeDrawingPadding.calculateLeftPadding(layoutDirection),
                        end = 24.dp + safeDrawingPadding.calculateRightPadding(layoutDirection),
                        top = safeDrawingPadding.calculateTopPadding() + 22.dp,
                    ),
        ) { title ->
            Text(
                title,
                color = textColor,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = 25.sp,
                lineHeight = 31.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("shelf-title"),
            )
        }
        Row(
            Modifier
                .align(if (frame.landscape) Alignment.BottomStart else Alignment.BottomCenter)
                .padding(
                    start = if (frame.landscape) 24.dp + safeDrawingPadding.calculateLeftPadding(layoutDirection) else 0.dp,
                    bottom = bottomContentPadding + 18.dp,
                )
                .height(46.dp)
                .clip(CircleShape)
                .background(if (dark) Color(0xFFF1F1F3) else Color(0xFF151518))
                .clickable(role = Role.Button, onClickLabel = "开始游戏") { games.getOrNull(selected)?.let(actions.launchGame) }
                .padding(horizontal = 34.dp)
                .testTag("shelf-start"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val onButton = if (dark) Color(0xFF151518) else Color.White
            Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = onButton, modifier = Modifier.size(20.dp))
            Text("开始游戏", color = onButton, fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = .8.sp)
        }
    }
}

private const val TEXTURE_RADIUS = ShelfModel.DRAW_RADIUS

private class ShelfSurfaceInk(
    val shelfTop: Int,
    val shelfFront: Int,
    val pages: Int,
    val back: Int,
    val placeholder: Int,
    val shadowAlpha: Float,
) {
    companion object {
        val LIGHT = ShelfSurfaceInk(0xFFEFEDE8.toInt(), 0xFFCFCCC5.toInt(), 0xFFF3EEE3.toInt(), 0xFFD9D6CF.toInt(), 0xFFD2CFC8.toInt(), .55f)
        val DARK = ShelfSurfaceInk(0xFF24252B.toInt(), 0xFF121317.toInt(), 0xFFCFC9BC.toInt(), 0xFF2A2B30.toInt(), 0xFF2E2F35.toInt(), .8f)
    }
}

private val quadPath = Path()
private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
private val quadMatrix = Matrix()

private fun quadToPath(q: ShelfQuad): Path {
    quadPath.reset()
    quadPath.moveTo(q.pts[0], q.pts[1])
    quadPath.lineTo(q.pts[2], q.pts[3])
    quadPath.lineTo(q.pts[4], q.pts[5])
    quadPath.lineTo(q.pts[6], q.pts[7])
    quadPath.close()
    return quadPath
}

private fun fillQuad(
    c: android.graphics.Canvas,
    q: ShelfQuad,
    color: Int,
) {
    fillPaint.color = color
    c.drawPath(quadToPath(q), fillPaint)
}

/** Lambert-ish shading from the face's light term plus the "not selected" dim. */
private fun shade(
    c: android.graphics.Canvas,
    q: ShelfQuad,
    dim: Float,
) {
    val lightShade = (1f - q.light.coerceIn(0f, 1f)) * .32f
    val a = 1f - (1f - lightShade) * (1f - dim)
    if (a < .004f) return
    fillPaint.color = android.graphics.Color.argb((a * 255).roundToInt().coerceIn(0, 255), 0, 0, 0)
    c.drawPath(quadToPath(q), fillPaint)
}

private fun mapBitmap(
    c: android.graphics.Canvas,
    bmp: Bitmap,
    q: ShelfQuad,
    paint: Paint,
) {
    val w = bmp.width.toFloat()
    val h = bmp.height.toFloat()
    val ok = quadMatrix.setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, q.pts, 0, 4)
    if (!ok) return
    c.drawBitmap(bmp, quadMatrix, paint)
}

/** Loads one book's cover, extracts its palette and paints its jacket/spine textures off the UI thread. */
@Composable
private fun ShelfTextureLoader(
    game: Game,
    info: ShelfBookInfo,
    variant: ShelfVariant,
    dark: Boolean,
    pxPerUnit: Float,
    onReady: (ShelfTextures) -> Unit,
) {
    val blurred = game.nsfw && LocalNsfwBlurEnabled.current
    val cover =
        rememberCover(
            uri = game.coverUri,
            role = CoverImageRole.HERO,
            componentWidthPx = (ShelfModel.BOOK_D * pxPerUnit).roundToInt(),
            componentHeightPx = (ShelfModel.BOOK_H * pxPerUnit).roundToInt(),
            blurred = blurred,
        )
    val ready by rememberUpdatedState(onReady)
    LaunchedEffect(cover, info, variant, dark, pxPerUnit) {
        val textures =
            withContext(Dispatchers.Default) {
                val soft = cover?.asAndroidBitmap()?.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }
                val swatches =
                    soft?.let {
                        val small = Bitmap.createScaledBitmap(it, 48, 68, true)
                        val px = IntArray(small.width * small.height)
                        small.getPixels(px, 0, small.width, 0, 0, small.width, small.height)
                        if (small !== it) small.recycle()
                        ShelfPalette.extract(px)
                    } ?: ShelfPalette.DEFAULT
                ShelfTexturePainter.paint(info, soft, swatches, variant, dark, pxPerUnit)
            }
        ready(textures)
    }
}
