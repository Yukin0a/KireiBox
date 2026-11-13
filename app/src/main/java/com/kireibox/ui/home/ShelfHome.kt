package com.kireibox.ui.home

import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import android.view.TextureView
import com.kireibox.data.Game
import com.kireibox.ui.KireiActions
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.library.LibraryLastPlayedLabel
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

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

    /** Scrubber x → book index. */
    fun scrubIndex(
        x: Float,
        width: Float,
        count: Int,
    ): Int {
        if (count <= 1 || width <= 0f) return 0
        return ((x / width).coerceIn(0f, 1f) * (count - 1)).roundToInt()
    }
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
            title = g.title?.takeIf { it.isNotBlank() } ?: "未命名游戏",
            playNumber = number,
            playUnit = unit,
            lastPlayed = LibraryLastPlayedLabel.of(g.lastPlayedAt, nowMs),
            index = i + 1,
            rank = sorted.indexOfFirst { it == g.totalPlayTime } + 1,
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
 * selected book slides out of the row, turns to show its jacket and settles above the middle of
 * the screen. Rendering is one Canvas: each frame projects the visible books and maps pre-painted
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
    /** 书架3: render the books with Filament (falls back to the Canvas renderer if it cannot start). */
    filament: Boolean = false,
) {
    val dark = colors.isDark
    val textColor = if (dark) Color(0xFFF1F1F3) else Color(0xFF1B1A18)
    if (games.isEmpty()) {
        Box(modifier.fillMaxSize().background(if (dark) Color(0xFF0B0C0F) else Color(0xFFEDEAE4)).testTag("shelf-home"), contentAlignment = Alignment.Center) {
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
    val haptic = LocalHapticFeedback.current
    LaunchedEffect(selected) {
        saved = selected
        // One light tick per book passed while the shelf is being moved.
        if (scroll.dragging || scroll.scrubbing || abs(scroll.vel) > .6f) haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }
    val infos = remember(games) { bookInfos(games, System.currentTimeMillis()) }
    val textures = remember(variant, dark) { mutableStateMapOf<Long, ShelfTextures>() }
    var timeSec by remember { mutableFloatStateOf(0f) }
    val reduced by rememberUpdatedState(reducedMotion)
    LaunchedEffect(Unit) {
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 1f / 60f else (now - last) / 1_000_000_000f
                last = now
                scroll.step(dt, reduced)
                if (!reduced) timeSec = (now / 1_000_000_000.0 % 10_000.0).toFloat()
            }
        }
    }
    // 书架3 「书斋」: time-of-day light, the opening, phone tilt, books just read sitting proud.
    val mood = remember(dark) { ShelfMood.of(dark, java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)) }
    val introState = rememberShelfIntro(filament && !reducedMotion, mood == ShelfMood.NIGHT)
    val tilt = rememberShelfTilt(filament && !reducedMotion)
    val proud = remember(games) { ShelfStudy.proud(games) }
    val proudNow by rememberUpdatedState(proud)
    fun poseOf(
        i: Int,
        pos: Float,
        t: Float,
        reducedNow: Boolean,
    ): ShelfPose {
        val introFocus = ShelfMotion.smooth((introState.value - .42f) / .44f)
        return ShelfMotion.pose(i, pos, t, reducedNow, scroll.focus * introFocus, proudNow.getOrElse(i) { 0f })
    }
    val contactShadow = remember(dark) { shadowBitmap(if (dark) ShelfSurfaceInk.DARK.shadowColor else ShelfSurfaceInk.LIGHT.shadowColor, soft = false) }
    val softShadow = remember(dark) { shadowBitmap(if (dark) ShelfSurfaceInk.DARK.shadowColor else ShelfSurfaceInk.LIGHT.shadowColor, soft = true) }
    val pages = remember { pagesBitmap() }
    val selectedGame = games[selected]
    val swatches = textures[selectedGame.id]?.swatches ?: ShelfPalette.DEFAULT
    // Light: warm paper with a breath of the cover's light muted tone. Dark: near-black lifted by the dark muted tone.
    val bgCenter by animateColorAsState(
        if (dark) mix(swatches.darkMuted, 0xFF15161A.toInt(), .62f) else mix(swatches.lightMuted, 0xFFF3F0EA.toInt(), .32f),
        tween(700),
        label = "shelf-bg-center",
    )
    val bgMid by animateColorAsState(
        if (dark) mix(swatches.darkMuted, 0xFF0C0D10.toInt(), .2f) else mix(swatches.lightMuted, 0xFFE6E2DA.toInt(), .24f),
        tween(700),
        label = "shelf-bg-mid",
    )
    val bgEdge by animateColorAsState(
        if (dark) Color(0xFF08090B) else mix(swatches.lightMuted, 0xFFD9D4CA.toInt(), .16f),
        tween(700),
        label = "shelf-bg-edge",
    )
    val glowColor by animateColorAsState(
        if (dark) Color(swatches.lightVibrant) else Color.White,
        tween(700),
        label = "shelf-glow",
    )
    val localHaze = remember { HazeState() }
    val context = LocalContext.current
    val gamesNow by rememberUpdatedState(games)
    val texturesNow by rememberUpdatedState(textures)
    val infosNow by rememberUpdatedState(infos)
    val filamentRenderer =
        if (filament) {
            remember(dark, mood) {
                FilamentShelfRenderer.createOrNull(context.applicationContext, dark, mood) {
                    val pos = scroll.pos
                    val t = timeSec
                    val list = gamesNow
                    val info = infosNow
                    val c = pos.roundToInt()
                    val books =
                        ((c - ShelfModel.DRAW_RADIUS).coerceAtLeast(0)..(c + ShelfModel.DRAW_RADIUS).coerceAtMost(list.lastIndex)).map { i ->
                            val share = info.getOrNull(i)?.share ?: 0f
                            FilamentShelfBook(
                                list[i].id,
                                poseOf(i, pos, t, reduced),
                                texturesNow[list[i].id],
                                wear = ShelfStudy.wear(share),
                                ribbon = if (list[i].totalPlayTime > 0L) share else -1f,
                            )
                        }
                    FilamentShelfFrame(
                        pos = pos,
                        books = books,
                        lastIndex = list.lastIndex,
                        timeSec = t,
                        intro = introState.value,
                        tiltX = tilt.x,
                        tiltY = tilt.y,
                        reduced = reduced,
                        focus = scroll.focus * ShelfMotion.smooth((introState.value - .42f) / .44f),
                    )
                }
            }
        } else {
            null
        }
    DisposableEffect(filamentRenderer) { onDispose { filamentRenderer?.destroy() } }

    BoxWithConstraints(modifier.fillMaxSize().testTag("shelf-home")) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.toPx() }
        val heightPx = with(density) { maxHeight.toPx() }
        val frame = ShelfFrame.forView(widthPx, heightPx)
        val layoutDirection = LocalLayoutDirection.current
        val unit = ShelfCamera(widthPx, heightPx, 0f, frame).unit
        // Textures are painted at the size the pulled-out book reaches (it comes ~10% closer).
        val pxPerUnit = (unit * 1.12f).coerceIn(1f, 2.8f)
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
        val sens = ShelfFeel.pxPerBook(widthPx, unit)
        val currentGames by rememberUpdatedState(games)
        val launch by rememberUpdatedState(actions.launchGame)
        Box(Modifier.fillMaxSize().hazeSource(localHaze)) {
            if (filamentRenderer == null) Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        0f to bgCenter,
                        .55f to bgMid,
                        1f to bgEdge,
                        center = Offset(widthPx * frame.centerX, heightPx * .42f),
                        radius = max(widthPx, heightPx) * .66f,
                    ),
                ),
            )
            if (filamentRenderer != null) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).apply { isOpaque = true }.also { filamentRenderer.attach(it) } },
                    modifier = Modifier.fillMaxSize().testTag("shelf-filament"),
                )
            }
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
                if (filamentRenderer != null) {
                    // Filament draws the books; the Canvas only keeps the projected faces for hit testing.
                    val c0 = pos.roundToInt()
                    lastFrame.clear()
                    for (i in (c0 - ShelfModel.DRAW_RADIUS).coerceAtLeast(0)..(c0 + ShelfModel.DRAW_RADIUS).coerceAtMost(games.lastIndex)) {
                        lastFrame += i to cam.book(poseOf(i, pos, t, reducedMotion))
                    }
                    lastFrame.sortBy { it.second.depth }
                    return@Canvas
                }
                drawIntoCanvas { canvas ->
                    val nc = canvas.nativeCanvas
                    val sel = pos.roundToInt().coerceIn(0, games.lastIndex)
                    val selPose = poseOf(sel, pos, t, reducedMotion)
                    // 1. Key light: a soft pool behind the selected book (a spot from above in the dark).
                    val glowAt = cam.point(selPose.x, selPose.y, selPose.z)
                    drawGlow(nc, glowAt[0], glowAt[1], size.width, size.height, glowColor.toArgb(), dark, selPose.turn)
                    // 2. The board, lit from the front.
                    val board = cam.shelfBoard(pos * ShelfModel.GAP - 900f, pos * ShelfModel.GAP + 900f)
                    drawBoard(nc, board.first, board.second, ink)
                    val center = pos.roundToInt()
                    val drawn = ArrayList<Pair<Int, ShelfBookQuads>>()
                    val poses = HashMap<Int, ShelfPose>()
                    for (i in (center - ShelfModel.DRAW_RADIUS).coerceAtLeast(0)..(center + ShelfModel.DRAW_RADIUS).coerceAtMost(games.lastIndex)) {
                        val pose = poseOf(i, pos, t, reducedMotion)
                        poses[i] = pose
                        drawn += i to cam.book(pose)
                    }
                    drawn.sortBy { it.second.depth }
                    // 3. Shadows: a wide penumbra away from the light, then tight contact occlusion that
                    //    fades as the selected book lifts off the board.
                    val shadowPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                    for ((i, q) in drawn) {
                        val p = poses.getValue(i)
                        shadowPaint.alpha = (ink.softAlpha * (.7f + .3f * p.turn) * 255).roundToInt().coerceIn(0, 255)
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
                    val dimK = if (dark) .24f else .06f
                    val bitmapPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
                    for ((i, q) in drawn) {
                        val p = poses.getValue(i)
                        val tex = textures[games[i].id]
                        val dim = dimK * (1f - p.near)
                        val ao = 1f - p.turn
                        q.back?.let { fillQuad(nc, it, ink.back); lightFace(nc, it, dim, ao) }
                        q.top?.let { mapBitmap(nc, pages, it, bitmapPaint); lightFace(nc, it, dim, 0f) }
                        q.spine?.let {
                            if (tex != null) mapBitmap(nc, tex.spine, it, bitmapPaint) else fillQuad(nc, it, ink.placeholder)
                            lightFace(nc, it, dim * 1.3f, ao)
                        }
                        q.cover?.let {
                            if (tex != null) mapBitmap(nc, tex.cover, it, bitmapPaint) else fillQuad(nc, it, ink.placeholder)
                            lightFace(nc, it, dim, ao)
                        }
                    }
                    lastFrame.clear()
                    lastFrame.addAll(drawn)
                }
            }
            if (filamentRenderer != null) {
                ShelfStudyAtmosphere(mood, frame, { timeSec }, { introState.value }, tilt)
                ShelfStudyScrims(Color(ShelfMoodLook(mood).room))
            }
            // Soft vignette that keeps the eye on the middle (the 3D study has its own lens vignette).
            if (filamentRenderer == null) Box(
                Modifier.fillMaxSize().background(
                    Brush.radialGradient(
                        0f to Color.Transparent,
                        .62f to Color.Transparent,
                        1f to Color.Black.copy(alpha = if (dark) .38f else .07f),
                        center = Offset(widthPx / 2f, heightPx * .45f),
                        radius = max(widthPx, heightPx) * .7f,
                    ),
                ),
            )
        }
        val studyDark = filamentRenderer != null && mood != ShelfMood.DAY
        val uiDark = if (filamentRenderer != null) studyDark else dark
        val uiText = if (filamentRenderer != null) (if (studyDark) Color(0xFFF3EEE6) else Color(0xFF1E1A16)) else textColor
        if (filamentRenderer != null) {
            ShelfStudyHeader(
                info = infos[selected],
                mood = mood,
                textColor = uiText,
                accent = Color(if (studyDark) swatches.lightVibrant else swatches.darkVibrant),
                intro = introState.value,
                width = if (frame.landscape) .42f else 1f,
                startPad = 26.dp + safeDrawingPadding.calculateLeftPadding(layoutDirection),
                endPad = 18.dp + safeDrawingPadding.calculateRightPadding(layoutDirection),
                topPad = safeDrawingPadding.calculateTopPadding() + 20.dp,
            )
        } else AnimatedContent(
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
        Column(
            Modifier
                .align(if (frame.landscape) Alignment.BottomStart else Alignment.BottomCenter)
                .fillMaxWidth(if (frame.landscape) .42f else 1f)
                .padding(
                    start = 24.dp + safeDrawingPadding.calculateLeftPadding(layoutDirection),
                    end = 24.dp + if (frame.landscape) 0.dp else safeDrawingPadding.calculateRightPadding(layoutDirection),
                    bottom = bottomContentPadding + 16.dp,
                ),
            horizontalAlignment = if (frame.landscape) Alignment.Start else Alignment.CenterHorizontally,
        ) {
            if (games.size > 1) {
                ShelfScrubber(
                    count = games.size,
                    scroll = scroll,
                    titleOf = { infos[it].title },
                    textColor = uiText,
                    dark = uiDark,
                    haze = localHaze,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(14.dp))
            }
            FrostedStartButton(uiDark, uiText, localHaze) { games.getOrNull(selected)?.let(actions.launchGame) }
        }
    }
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
