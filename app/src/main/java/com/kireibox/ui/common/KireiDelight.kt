package com.kireibox.ui.common

import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

// Small delights shared by the pages: a press tilt that follows the finger, staggered entrances,
// a slow aurora backdrop, a glossy sweep, rolling numbers and light haptics. Every effect is drawn
// in graphicsLayer / draw lambdas (no recomposition per frame) and collapses to nothing under
// reduced motion, so the release build keeps 60 fps on the library grid.

// ---- haptics ----

/** Light haptic ticks; silent when the system has haptic feedback off. */
@Stable
internal class KireiHaptics(private val view: View) {
    /** Selection changed (tab, segment, switch). */
    fun tick() {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A confirming press (play, add). */
    fun confirm() {
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
    }
}

@Composable
internal fun rememberKireiHaptics(): KireiHaptics {
    val view = LocalView.current
    return remember(view) { KireiHaptics(view) }
}

// ---- press tilt ----

/**
 * Where the finger is on a pressed card, in -1..1 on both axes (0,0 = center). Written by
 * [kireiTrackPress], read in a graphicsLayer / draw lambda, so following the finger only
 * re-draws the card.
 */
@Stable
internal class KireiPressPoint {
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
}

/**
 * Tracks the finger without consuming anything: the card's own clickable and the grid's scroll
 * keep working. Pair with a press progress (0..1) so the tilt only shows while really pressed;
 * a scroll cancels the press and the card settles flat.
 */
internal fun Modifier.kireiTrackPress(point: KireiPressPoint): Modifier =
    pointerInput(point) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)

            fun place(position: Offset) {
                val w = size.width.coerceAtLeast(1)
                val h = size.height.coerceAtLeast(1)
                point.x = (position.x / w * 2f - 1f).coerceIn(-1f, 1f)
                point.y = (position.y / h * 2f - 1f).coerceIn(-1f, 1f)
            }
            place(down.position)
            var tracking = true
            while (tracking) {
                val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id }
                tracking = change != null && change.pressed
                if (tracking) place(change!!.position)
            }
        }
    }

/** Degrees a fully pressed card leans toward the finger. */
internal const val KIREI_TILT_DEGREES = 7f

/**
 * Leans a layer toward [point] by [press] (0..1). Call inside graphicsLayer: the near edge sinks,
 * like pressing a card on a soft surface.
 */
internal fun androidx.compose.ui.graphics.GraphicsLayerScope.kireiApplyTilt(
    point: KireiPressPoint,
    press: Float,
    degrees: Float = KIREI_TILT_DEGREES,
) {
    if (press <= 0f) return
    rotationY = point.x * degrees * press
    rotationX = -point.y * degrees * press
    cameraDistance = 14f * density
}

/** A soft specular spot under the finger while pressed; draw it over the cover. */
internal fun DrawScope.kireiDrawPressGlint(
    point: KireiPressPoint,
    press: Float,
) {
    if (press <= 0.01f) return
    val center = Offset((point.x + 1f) / 2f * size.width, (point.y + 1f) / 2f * size.height)
    val radius = size.maxDimension * .75f
    drawRect(
        Brush.radialGradient(
            listOf(Color.White.copy(alpha = .26f * press), Color.White.copy(alpha = 0f)),
            center = center,
            radius = radius,
        ),
        blendMode = BlendMode.Screen,
    )
}

// ---- staggered entrance ----

/**
 * Shared clock of one list's entrance: items composed within [windowMs] of [startMs] cascade in by
 * their index; items composed later (scrolled into view) rise in at once, quickly.
 */
@Stable
internal class KireiEntranceClock(
    val startMs: Long = SystemClock.uptimeMillis(),
    val windowMs: Long = 700L,
    val stepMs: Long = 32L,
    val maxSteps: Int = 14,
)

internal val LocalKireiEntranceClock = compositionLocalOf<KireiEntranceClock?> { null }

@Composable
internal fun rememberKireiEntranceClock(vararg keys: Any?): KireiEntranceClock = remember(*keys) { KireiEntranceClock() }

/**
 * Fade + rise + slight grow on first composition. [index] orders the cascade. Under reduced
 * motion, or when no [clock] is set, the content simply shows.
 */
internal fun Modifier.kireiEntrance(
    index: Int,
    clock: KireiEntranceClock?,
    reducedMotion: Boolean,
): Modifier =
    if (clock == null || reducedMotion) {
        this
    } else {
        composed {
            val progress = remember { Animatable(0f) }
            LaunchedEffect(Unit) {
                val sinceStart = SystemClock.uptimeMillis() - clock.startMs
                val inWindow = sinceStart < clock.windowMs
                if (inWindow) {
                    val wait = min(index, clock.maxSteps) * clock.stepMs - sinceStart
                    if (wait > 0) delay(wait)
                } else {
                    // Scrolled into view: only a short settle, not a full entrance.
                    progress.snapTo(.6f)
                }
                progress.animateTo(
                    1f,
                    if (inWindow) spring(dampingRatio = .78f, stiffness = 260f) else spring(dampingRatio = 1f, stiffness = 520f),
                )
            }
            graphicsLayer {
                val v = progress.value
                alpha = v.coerceIn(0f, 1f)
                translationY = (1f - v) * 26.dp.toPx()
                val s = .94f + .06f * v
                scaleX = s
                scaleY = s
            }
        }
    }

// ---- aurora ----

/**
 * Three soft color blobs drifting slowly behind a card (radial gradients, no blur pass). The drift
 * is read in the draw lambda only; under reduced motion the blobs hold still.
 */
internal fun Modifier.kireiAurora(
    colors: List<Color>,
    reducedMotion: Boolean,
    intensity: Float = 1f,
): Modifier =
    composed {
        val phase: State<Float>? =
            if (reducedMotion) {
                null
            } else {
                rememberInfiniteTransition(label = "aurora").animateFloat(
                    initialValue = 0f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(18_000, easing = LinearEasing), RepeatMode.Restart),
                    label = "auroraPhase",
                )
            }
        drawBehind {
            val t = (phase?.value ?: .15f) * 2f * PI.toFloat()
            val w = size.width
            val h = size.height
            val r = size.maxDimension * .62f
            val spots =
                listOf(
                    Offset(w * (.18f + .10f * cos(t)), h * (.30f + .22f * sin(t))),
                    Offset(w * (.78f + .10f * sin(t * 1.3f)), h * (.22f + .20f * cos(t * .7f))),
                    Offset(w * (.55f + .14f * cos(t * .6f + 1f)), h * (.95f + .12f * sin(t * 1.1f))),
                )
            spots.forEachIndexed { i, center ->
                val c = colors[i % colors.size]
                drawCircle(
                    Brush.radialGradient(listOf(c.copy(alpha = c.alpha * .55f * intensity), c.copy(alpha = 0f)), center, r),
                    radius = r,
                    center = center,
                )
            }
        }
    }

// ---- glossy sweep ----

/**
 * A diagonal band of light that crosses the content every [periodMs] (the "this is the button"
 * hint on 继续游戏). Drawn over the content, clipped by the caller's shape.
 */
internal fun Modifier.kireiGlossSweep(
    reducedMotion: Boolean,
    periodMs: Int = 4_200,
    strength: Float = .32f,
): Modifier =
    if (reducedMotion) {
        this
    } else {
        composed {
            val sweep by rememberInfiniteTransition(label = "gloss").animateFloat(
                initialValue = -1f,
                targetValue = 2.4f,
                animationSpec = infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart),
                label = "glossX",
            )
            drawWithContent {
                drawContent()
                // Only the first ~40% of the period moves across; the rest is a pause.
                if (sweep !in -.4f..1.4f) return@drawWithContent
                val band = size.width * .35f
                val x = sweep * size.width
                drawRect(
                    Brush.linearGradient(
                        listOf(Color.White.copy(alpha = 0f), Color.White.copy(alpha = strength), Color.White.copy(alpha = 0f)),
                        start = Offset(x - band, 0f),
                        end = Offset(x + band, size.height),
                    ),
                    blendMode = BlendMode.Screen,
                )
            }
        }
    }

/** A slow breathing value 0..1 for halos and pulses; constant .5 under reduced motion. */
@Composable
internal fun rememberKireiBreath(
    reducedMotion: Boolean,
    periodMs: Int = 2_400,
): State<Float> {
    if (reducedMotion) return remember { mutableFloatStateOf(.5f) }
    return rememberInfiniteTransition(label = "breath").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(periodMs, easing = androidx.compose.animation.core.FastOutSlowInEasing), RepeatMode.Reverse),
        label = "breathValue",
    )
}

// ---- rolling numbers ----

/**
 * Text whose digits roll (up when the number grows, down when it shrinks) instead of snapping;
 * other characters cross-fade. Each character animates on its own so "12" -> "13" only rolls the 3.
 */
@Composable
internal fun KireiRollingText(
    text: String,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier,
) {
    val reduced = kireiReducedMotion()
    var previous by remember { mutableFloatStateOf(text.filter(Char::isDigit).toFloatOrNull() ?: 0f) }
    val current = text.filter(Char::isDigit).toFloatOrNull() ?: 0f
    val up = current >= previous
    LaunchedEffect(text) { previous = current }
    Row(modifier) {
        // Right-aligned indexing: the ones digit keeps its slot when the number gains a digit.
        text.forEachIndexed { i, ch ->
            val slot = text.length - i
            androidx.compose.runtime.key(slot) {
                AnimatedContent(
                    targetState = ch,
                    transitionSpec = {
                        if (reduced) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            val dir = if (up) 1 else -1
                            (
                                slideInVertically(spring(dampingRatio = .8f, stiffness = Spring.StiffnessMediumLow)) { it * dir } +
                                    fadeIn(tween(160))
                            ) togetherWith (
                                slideOutVertically(tween(180)) { -it * dir } + fadeOut(tween(120))
                            )
                        }
                    },
                    label = "rollingChar",
                ) { c -> Text(c.toString(), style = style, color = color, maxLines = 1) }
            }
        }
    }
}

/** Counts a number up from 0 the first time it shows (stat tiles, play time). */
@Composable
internal fun rememberKireiCountUp(
    target: Long,
    reducedMotion: Boolean,
    durationMs: Int = 900,
): Long {
    val anim = remember { Animatable(if (reducedMotion) target.toFloat() else 0f) }
    LaunchedEffect(target, reducedMotion) {
        if (reducedMotion) {
            anim.snapTo(target.toFloat())
        } else {
            launch { anim.animateTo(target.toFloat(), tween(durationMs, easing = androidx.compose.animation.core.FastOutSlowInEasing)) }
        }
    }
    return anim.value.toLong()
}

// ---- floating ----

/** A gentle up-down float with a hint of rotation, for empty-state art. */
internal fun Modifier.kireiFloat(
    reducedMotion: Boolean,
    amplitudeDp: Float = 6f,
    periodMs: Int = 3_200,
): Modifier =
    if (reducedMotion) {
        this
    } else {
        composed {
            val t by rememberInfiniteTransition(label = "float").animateFloat(
                initialValue = 0f,
                targetValue = 2f * PI.toFloat(),
                animationSpec = infiniteRepeatable(tween(periodMs, easing = LinearEasing), RepeatMode.Restart),
                label = "floatPhase",
            )
            graphicsLayer {
                translationY = sin(t) * amplitudeDp.dp.toPx()
                rotationZ = sin(t + .8f) * 2.2f
            }
        }
    }

/** Greeting for the current hour, the small human touch on the settings and library headers. */
internal fun kireiGreeting(hour: Int): String =
    when (hour) {
        in 5..10 -> "早上好"
        in 11..13 -> "中午好"
        in 14..17 -> "下午好"
        in 18..22 -> "晚上好"
        else -> "夜深了"
    }

/** A line under the greeting that changes with the hour. */
internal fun kireiGreetingLine(hour: Int): String =
    when (hour) {
        in 5..10 -> "新的一天，从一段新的故事开始"
        in 11..13 -> "午休时间，读一章刚刚好"
        in 14..17 -> "泡杯茶，继续上次的剧情吧"
        in 18..22 -> "今晚想和谁的故事一起度过？"
        else -> "记得早点休息，故事明天也还在"
    }
