package com.kireibox.ui.interaction

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.displayTitle
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.KireiTokens
import com.kireibox.ui.common.kireiE3Shadow
import com.kireibox.ui.common.rememberKireiHaptics
import com.kireibox.ui.library.LibraryCoverArt
import com.kireibox.ui.library.LibraryOverviewPolicy
import com.kireibox.ui.library.addGameEngineLabel
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

// 按住浮起: hold a card and it lifts off the shelf into a larger preview with a fan of actions
// around it. Without letting go, slide onto an action and release to run it — one gesture from
// "which game" to "do this". Release anywhere else and the fan stays open as an ordinary menu.

/** The window's peek state; null where no shell provides one (previews, tests). */
internal val LocalKireiPeek = staticCompositionLocalOf<KireiPeekState?> { null }

/** Starts a game through the shell (curtain included). */
internal val LocalKireiLaunch = staticCompositionLocalOf<(Game) -> Unit> { {} }

/** One action bubble of the fan. */
internal data class KireiPeekAction(
    val label: String,
    val icon: ImageVector,
    val tile: KireiTileColor,
    val run: () -> Unit,
)

/** What a card asks to lift: the game, where the card is on screen, and its fan of actions. */
internal data class KireiPeekRequest(
    val game: Game,
    val origin: Rect,
    val actions: List<KireiPeekAction>,
)

@Stable
internal class KireiPeekState {
    var request by mutableStateOf<KireiPeekRequest?>(null)
        private set

    /** The finger is still down from the long press: release over a bubble runs it. */
    var dragging by mutableStateOf(false)
        private set

    /** Index of the bubble under the finger, or -1. */
    var hovered by mutableIntStateOf(-1)
        private set

    /** Bubble centers in root pixels, laid out by the overlay. */
    internal var bubbleCenters: List<Offset> = emptyList()
    internal var bubbleRadiusPx: Float = 0f

    fun start(request: KireiPeekRequest) {
        this.request = request
        dragging = true
        hovered = -1
    }

    fun move(pointer: Offset) {
        if (!dragging) return
        hovered = hit(pointer)
    }

    fun release(pointer: Offset) {
        if (!dragging) return
        dragging = false
        val index = hit(pointer)
        hovered = -1
        if (index >= 0) trigger(index)
    }

    fun trigger(index: Int) {
        val action = request?.actions?.getOrNull(index) ?: return
        dismiss()
        action.run()
    }

    fun dismiss() {
        request = null
        dragging = false
        hovered = -1
    }

    /** Nearest bubble within a generous radius (fingers overshoot while sliding). */
    private fun hit(pointer: Offset): Int {
        var best = -1
        var bestDistance = bubbleRadiusPx * HIT_SLACK
        bubbleCenters.forEachIndexed { i, center ->
            val d = (center - pointer).getDistance()
            if (d < bestDistance) {
                best = i
                bestDistance = d
            }
        }
        return best
    }

    private companion object {
        const val HIT_SLACK = 1.7f
    }
}

/**
 * Long-press → lift gesture for a card. Before the long-press timeout a move past the touch slop
 * gives the gesture back to the list (it scrolls); after it, every move and the release belong to
 * the peek and are consumed, so the card's own click never fires on the way out.
 */
internal fun Modifier.kireiPeekGesture(
    enabled: Boolean,
    onLift: (Rect) -> Unit,
    onMove: (Offset) -> Unit,
    onRelease: (Offset) -> Unit,
): Modifier =
    if (!enabled) {
        this
    } else {
        composed {
            var coordinates by remember { mutableStateOf<LayoutCoordinates?>(null) }
            onGloballyPositioned { coordinates = it }.pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val endedEarly =
                        withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                            var gone = false
                            while (!gone) {
                                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                                gone = change == null || !change.pressed || change.isConsumed ||
                                    (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                            }
                            true
                        }
                    val coords = coordinates
                    if (endedEarly == null && coords != null && coords.isAttached) {
                        onLift(coords.boundsInRoot())
                        var lifted = true
                        while (lifted) {
                            val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                            if (change == null) {
                                lifted = false
                            } else {
                                change.consume()
                                val root = if (coords.isAttached) coords.localToRoot(change.position) else change.position
                                if (change.pressed) onMove(root) else onRelease(root)
                                lifted = change.pressed
                            }
                        }
                    }
                }
            }
        }
    }

/** The lifted card and its fan of actions, drawn above everything (dock included). */
@Suppress("LongMethod", "CyclomaticComplexMethod") // scrim, lifted card, plate and fan share one lift animation
@Composable
internal fun KireiPeekOverlay(
    peek: KireiPeekState,
    colors: KireiColors,
) {
    val request = peek.request
    val haptics = rememberKireiHaptics()
    // A tick when the peek lifts and whenever the finger moves onto another bubble.
    LaunchedEffect(peek) {
        snapshotFlow { peek.request?.game?.id to peek.hovered }.collect { (id, hovered) ->
            if (id != null) haptics.tick()
            if (hovered >= 0) haptics.tick()
        }
    }
    val shown by animateFloatAsState(if (request != null) 1f else 0f, tween(180), label = "peekScrim")
    if (request == null && shown == 0f) return
    var last by remember { mutableStateOf(request) }
    if (request != null) last = request
    val active = last ?: return
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val screenW = with(density) { maxWidth.toPx() }
        val screenH = with(density) { maxHeight.toPx() }
        val lift = remember(active) { Animatable(0f) }
        LaunchedEffect(active, request != null) {
            if (request != null) {
                lift.animateTo(1f, spring(dampingRatio = .72f, stiffness = 340f))
            } else {
                lift.animateTo(0f, tween(160))
            }
        }
        val geometry = remember(active, screenW, screenH) { peekGeometry(active.origin, active.actions.size, screenW, screenH, density.density) }
        peek.bubbleCenters = geometry.bubbles
        peek.bubbleRadiusPx = geometry.bubbleRadius
        // Scrim: tap outside to close once the finger is up.
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = shown }
                .background(colors.scrim)
                // Deeper than a dialog scrim: the lifted card and white labels need a dark stage.
                .background(KireiTokens.OnImage.labelScrim.copy(alpha = .38f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { peek.dismiss() },
        )
        // The card: from its place on the shelf to the lifted frame.
        val card = geometry.card
        Box(
            Modifier.offset { IntOffset(active.origin.left.roundToInt(), active.origin.top.roundToInt()) }
                .size(with(density) { active.origin.width.toDp() }, with(density) { active.origin.height.toDp() })
                .graphicsLayer {
                    val t = lift.value
                    val sx = 1f + (card.width / active.origin.width - 1f) * t
                    transformOrigin = androidx.compose.ui.graphics.TransformOrigin(0f, 0f)
                    translationX = (card.left - active.origin.left) * t
                    translationY = (card.top - active.origin.top) * t
                    scaleX = sx
                    scaleY = sx
                    rotationZ = -2.5f * t * (1f - t) * 4f
                    alpha = if (request == null) lift.value else 1f
                }
                .kireiE3Shadow(KireiShapes.lg, colors.isDark)
                .clip(KireiShapes.lg)
                .border(1.dp, colors.strokeStrong, KireiShapes.lg),
        ) {
            LibraryCoverArt(active.game, colors, Modifier.fillMaxSize())
        }
        // Title plate under (or beside) the lifted card.
        Column(
            Modifier.offset { IntOffset(card.left.roundToInt(), (card.bottom + 10.dp.toPx()).roundToInt()) }
                .width(with(density) { card.width.toDp() })
                .graphicsLayer {
                    val t = ((lift.value - .4f) / .6f).coerceIn(0f, 1f)
                    alpha = t
                    translationY = (1f - t) * 12.dp.toPx()
                },
        ) {
            Text(
                active.game.displayTitle,
                color = KireiTokens.OnImage.ink,
                style = AppleTypography.headlineSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxSize(),
            )
            Text(
                "${active.game.engine?.let(::addGameEngineLabel).orEmpty()} · ${LibraryOverviewPolicy.summaryPlayTime(active.game.totalPlayTime)}",
                color = KireiTokens.OnImage.ink.copy(alpha = .75f),
                style = AppleTypography.labelLarge,
                maxLines = 1,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxSize(),
            )
        }
        active.actions.forEachIndexed { i, action ->
            PeekBubble(
                action = action,
                center = geometry.bubbles[i],
                from = Offset(card.center.x, card.center.y),
                radiusPx = geometry.bubbleRadius,
                appear = { ((lift.value - i * .08f) / .7f).coerceIn(0f, 1.2f) },
                hovered = peek.hovered == i,
                colors = colors,
            ) { peek.trigger(i) }
        }
    }
}

@Suppress("LongParameterList") // geometry from the overlay plus the bubble's own state
@Composable
private fun PeekBubble(
    action: KireiPeekAction,
    center: Offset,
    from: Offset,
    radiusPx: Float,
    appear: () -> Float,
    hovered: Boolean,
    colors: KireiColors,
    onClick: () -> Unit,
) {
    val density = LocalDensity.current
    val grow by animateFloatAsState(if (hovered) 1f else 0f, spring(dampingRatio = .55f, stiffness = 520f), label = "bubbleHover")
    val size = with(density) { (radiusPx * 2f).toDp() }
    Column(
        Modifier.offset { IntOffset((center.x - radiusPx).roundToInt(), (center.y - radiusPx).roundToInt()) }
            .graphicsLayer {
                val t = appear()
                // Bubbles fly out of the card and overshoot a little into place.
                translationX = (from.x - center.x) * (1f - t.coerceAtMost(1f))
                translationY = (from.y - center.y) * (1f - t.coerceAtMost(1f))
                val s = t.coerceAtMost(1f) * (1f + .28f * grow)
                scaleX = s
                scaleY = s
                alpha = t.coerceAtMost(1f)
            },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier.size(size)
                .kireiE3Shadow(KireiShapes.full, colors.isDark)
                .clip(KireiShapes.full)
                .background(if (hovered) colors.accent else action.tile.container(colors.isDark))
                .border(1.dp, colors.strokeStrong, KireiShapes.full)
                .clickable(role = Role.Button, onClick = onClick)
                .semantics { contentDescription = action.label },
            contentAlignment = Alignment.Center,
        ) {
            Icon(action.icon, null, tint = if (hovered) colors.onAccent else action.tile.glyph(colors.isDark), modifier = Modifier.size(size * .46f))
        }
        Text(
            action.label,
            color = KireiTokens.OnImage.ink,
            style = AppleTypography.labelMedium,
            maxLines = 1,
            modifier =
                Modifier.padding(top = KireiSpacing.xxs)
                    .background(KireiTokens.OnImage.labelScrim.copy(alpha = .45f + .3f * grow), KireiShapes.full)
                    .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private class PeekGeometry(
    val card: Rect,
    val bubbles: List<Offset>,
    val bubbleRadius: Float,
)

/**
 * The lifted card grows ~1.4x around its own center, nudged on screen; the bubbles fan out along an
 * arc on the side with more room, so the thumb that is still on the card reaches every one.
 */
private fun peekGeometry(
    origin: Rect,
    count: Int,
    screenW: Float,
    screenH: Float,
    density: Float,
): PeekGeometry {
    val margin = 24f * density
    val plate = 52f * density
    val maxH = (screenH - margin * 2f - plate).coerceAtLeast(origin.height)
    val scale = (1.4f).coerceAtMost(maxH / origin.height).coerceAtLeast(1f)
    val w = origin.width * scale
    val h = origin.height * scale
    val onLeft = origin.center.x < screenW / 2f
    val bubbleRadius = 28f * density
    val gap = 22f * density
    // A crescent beside the card: an ellipse that hugs the card's own aspect, so tall covers do
    // not collide with the top and bottom bubbles.
    val rx = w / 2f + bubbleRadius + gap
    val ry = h / 2f + bubbleRadius * .4f
    val reach = rx + bubbleRadius
    // The card keeps to its side; the fan opens toward the other.
    val cx =
        if (onLeft) {
            clampSafe(origin.center.x, margin + w / 2f, screenW - margin - w / 2f - reach)
        } else {
            clampSafe(origin.center.x, margin + w / 2f + reach, screenW - margin - w / 2f)
        }
    val cy = clampSafe(origin.center.y, margin + h / 2f, screenH - margin - plate - h / 2f)
    val card = Rect(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    val span = (PI * .62).toFloat()
    val mid = if (onLeft) 0f else PI.toFloat()
    val bubbles =
        (0 until count).map { i ->
            val a = if (count == 1) mid else mid - span / 2f + span * i / (count - 1)
            val x = (cx + cos(a) * rx).coerceIn(bubbleRadius + 8f, screenW - bubbleRadius - 8f)
            val y = (cy + sin(a) * ry).coerceIn(bubbleRadius + 8f, screenH - bubbleRadius * 2f - 8f)
            Offset(x, y)
        }
    return PeekGeometry(card, bubbles, bubbleRadius)
}

/** coerceIn that tolerates an empty range (tiny windows): the lower bound wins. */
private fun clampSafe(
    value: Float,
    low: Float,
    high: Float,
): Float = if (high < low) low else value.coerceIn(low, high)
