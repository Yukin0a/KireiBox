package com.kireibox.ui.home

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.kireibox.data.Game
import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

/** Phone tilt for the study's parallax, -1..1 on each axis; written by the sensor, read per frame. */
internal class ShelfTilt {
    @Volatile var x = 0f

    @Volatile var y = 0f
}

internal object ShelfStudy {
    /** The opening plays once per process, on the first time the study is shown. */
    var introPlayed = false

    const val INTRO_MS = 2300

    /** Books read most recently sit a little proud of the row, as if just put back. */
    fun proud(games: List<Game>): FloatArray {
        val out = FloatArray(games.size)
        val recent = games.indices.filter { games[it].lastPlayedAt > 0L }.sortedByDescending { games[it].lastPlayedAt }
        recent.getOrNull(0)?.let { out[it] = 7f }
        recent.getOrNull(1)?.let { out[it] = 4f }
        recent.getOrNull(2)?.let { out[it] = 2f }
        return out
    }

    /** Wear (0..1) from a book's share of the longest play time: heavily read books look read. */
    fun wear(share: Float): Float = sqrt(share.coerceIn(0f, 1f)) * .9f

    fun moodLabel(mood: ShelfMood): String =
        when (mood) {
            ShelfMood.NIGHT -> "夜读"
            ShelfMood.DAY -> "日光"
            ShelfMood.DUSK -> "黄昏"
        }

    /** High-passed tilt from a rotation vector: any resting posture drifts back to neutral. */
    internal class TiltFilter {
        private var basePitch = Float.NaN
        private var baseRoll = 0f
        private var lastNs = 0L
        private val rot = FloatArray(9)
        private val ori = FloatArray(3)

        fun update(
            values: FloatArray,
            nowNs: Long,
            out: ShelfTilt,
        ) {
            SensorManager.getRotationMatrixFromVector(rot, values)
            SensorManager.getOrientation(rot, ori)
            val pitch = ori[1]
            val roll = ori[2]
            val dt = if (lastNs == 0L) 0f else ((nowNs - lastNs) / 1e9f).coerceIn(0f, .2f)
            lastNs = nowNs
            if (basePitch.isNaN()) {
                basePitch = pitch
                baseRoll = roll
            }
            val k = (dt / 2.4f).coerceIn(0f, 1f)
            basePitch += (pitch - basePitch) * k
            baseRoll += wrap(roll - baseRoll) * k
            val tx = (wrap(roll - baseRoll) / .32f).coerceIn(-1f, 1f)
            val ty = ((pitch - basePitch) / .26f).coerceIn(-1f, 1f)
            val s = (dt / .07f).coerceIn(0f, 1f)
            out.x += (tx - out.x) * s
            out.y += (ty - out.y) * s
        }

        private fun wrap(a: Float): Float = atan2(sin(a), kotlin.math.cos(a))
    }
}

@Composable
internal fun rememberShelfTilt(enabled: Boolean): ShelfTilt {
    val context = LocalContext.current
    val tilt = remember { ShelfTilt() }
    DisposableEffect(enabled) {
        if (!enabled) return@DisposableEffect onDispose {}
        val sm = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR) ?: sm?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)
        if (sm == null || sensor == null) return@DisposableEffect onDispose {}
        val filter = ShelfStudy.TiltFilter()
        val listener =
            object : SensorEventListener {
                override fun onSensorChanged(event: SensorEvent) = filter.update(event.values, event.timestamp, tilt)

                override fun onAccuracyChanged(
                    sensor: Sensor?,
                    accuracy: Int,
                ) = Unit
            }
        sm.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_GAME)
        onDispose {
            sm.unregisterListener(listener)
            tilt.x = 0f
            tilt.y = 0f
        }
    }
    return tilt
}

/** The opening, 0→1 over [ShelfStudy.INTRO_MS] the first time; 1 straight away otherwise. */
@Composable
internal fun rememberShelfIntro(
    enabled: Boolean,
    night: Boolean,
): State<Float> {
    val play = remember { enabled && !ShelfStudy.introPlayed }
    val anim = remember { Animatable(if (play) 0f else 1f) }
    val view = LocalView.current
    LaunchedEffect(play) {
        if (!play) return@LaunchedEffect
        ShelfStudy.introPlayed = true
        // The lamp's switch (or, by day, the blinds) — one crisp tick as the light comes on.
        kotlinx.coroutines.delay(if (night) 220L else 120L)
        view.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        anim.animateTo(1f, tween(ShelfStudy.INTRO_MS, easing = LinearEasing))
    }
    return anim.asState()
}

/**
 * Light you can see: by night a soft cone from the lamp with dust drifting through it; by day and
 * at dusk slanted shafts through the blinds with a few motes. Drawn over the 3D view, screen-blended.
 */
@Composable
internal fun ShelfStudyAtmosphere(
    mood: ShelfMood,
    frame: ShelfFrame,
    time: () -> Float,
    intro: () -> Float,
    tilt: ShelfTilt,
    modifier: Modifier = Modifier,
) {
    val motes = remember { List(54) { i -> floatArrayOf(hash(i, 0), hash(i, 1), hash(i, 2), hash(i, 3)) } }
    Canvas(modifier.fillMaxSize().graphicsLayer { alpha = .999f }.testTag("shelf-atmosphere")) {
        val t = time()
        val on = ShelfMotion.smooth((intro() - .3f) / .4f)
        if (on <= 0f) return@Canvas
        val cam = ShelfCamera(size.width, size.height, 0f, frame)
        val rest = ShelfMotion.pose(0, 0f, 0f, true)
        val stage = cam.world(rest.x, rest.y, rest.z)
        if (mood == ShelfMood.NIGHT) {
            // Same place as the lamp in FilamentStudyLights (design space is y down).
            val lamp = cam.projectWorld(stage[0] - FilamentStudyLights.LAMP_X - tilt.x * 110f, stage[1] - FilamentStudyLights.LAMP_Y - tilt.y * 70f, stage[2] + FilamentStudyLights.LAMP_Z)
            val pool = cam.projectWorld(stage[0] + 20f, stage[1] + 70f, stage[2] - 60f)
            val lx = lamp[0]
            val ly = lamp[1]
            val dx = pool[0] - lx
            val dy = pool[1] - ly
            val len = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
            val nx = -dy / len
            val ny = dx / len
            val spread = len * .62f
            val path =
                Path().apply {
                    moveTo(lx + nx * 8f, ly + ny * 8f)
                    lineTo(pool[0] + nx * spread, pool[1] + ny * spread)
                    lineTo(pool[0] - nx * spread, pool[1] - ny * spread)
                    lineTo(lx - nx * 8f, ly - ny * 8f)
                    close()
                }
            drawPath(
                path,
                Brush.linearGradient(
                    0f to Color(0xFFFFD9A8).copy(alpha = .16f * on),
                    .55f to Color(0xFFFFD9A8).copy(alpha = .06f * on),
                    1f to Color.Transparent,
                    start = Offset(lx, ly),
                    end = Offset(lx + dx * 1.15f, ly + dy * 1.15f),
                ),
                blendMode = BlendMode.Screen,
            )
            for (m in motes) {
                val along = ((m[0] + t * (.006f + .01f * m[2])) % 1f) * .9f + .08f
                val across = (m[1] * 2f - 1f) * .8f + .08f * sin(t * (.3f + m[3]) + m[2] * 6f)
                val w = spread * along
                val x = lx + dx * along + nx * w * across
                val y = ly + dy * along + ny * w * across
                val fade = (1f - kotlin.math.abs(across)) * (1f - along * .6f)
                val twinkle = .55f + .45f * sin(t * (1.1f + m[3] * 2f) + m[0] * 20f)
                drawCircle(Color(0xFFFFE6C4).copy(alpha = (.3f * fade * twinkle * on).coerceIn(0f, 1f)), radius = (.45f + .9f * m[2]) * density, center = Offset(x, y), blendMode = BlendMode.Screen)
            }
        } else {
            val dusk = mood == ShelfMood.DUSK
            val tint = if (dusk) Color(0xFFFFB27A) else Color(0xFFFFF6E2)
            // Shafts slant down to the right, as the sun comes from the upper left.
            val angle = if (dusk) .42f else .95f
            val dirX = kotlin.math.cos(angle)
            val dirY = sin(angle)
            val reach = max(size.width, size.height) * 1.6f
            val bands = 5
            for (b in 0 until bands) {
                val o = (b - 1.5f) / bands * size.width * 1.1f + tilt.x * 30f * density
                val w = (24f + 30f * hash(b, 7)) * density
                val sx = size.width * .1f + o
                val sy = -size.height * .1f
                val px = -dirY
                val py = dirX
                val path =
                    Path().apply {
                        moveTo(sx - px * w, sy - py * w)
                        lineTo(sx + px * w, sy + py * w)
                        lineTo(sx + px * w * 1.8f + dirX * reach, sy + py * w * 1.8f + dirY * reach)
                        lineTo(sx - px * w * 1.8f + dirX * reach, sy - py * w * 1.8f + dirY * reach)
                        close()
                    }
                drawPath(
                    path,
                    Brush.linearGradient(
                        0f to tint.copy(alpha = (if (dusk) .1f else .07f) * on),
                        .7f to tint.copy(alpha = .02f * on),
                        1f to Color.Transparent,
                        start = Offset(sx, sy),
                        end = Offset(sx + dirX * reach * .7f, sy + dirY * reach * .7f),
                    ),
                    blendMode = BlendMode.Screen,
                )
            }
            for ((i, m) in motes.withIndex()) {
                if (i % 2 == 1) continue
                val x = ((m[0] + t * .004f * (1f + m[2])) % 1f) * size.width
                val y = ((m[1] + t * .0025f * (1f + m[3])) % 1f) * size.height * .8f
                val twinkle = .5f + .5f * sin(t * (.9f + m[3] * 2f) + m[0] * 20f)
                drawCircle(tint.copy(alpha = .22f * twinkle * on), radius = (.45f + .8f * m[2]) * density, center = Offset(x, y), blendMode = BlendMode.Screen)
            }
        }
    }
}

/**
 * The title block, set like a book's half-title page: a small spaced overline (number, mood), the
 * title in a large serif, then a hairline and the reading record. A tiny vertical colophon on the
 * right edge.
 */
@Composable
internal fun ShelfStudyHeader(
    info: ShelfBookInfo,
    mood: ShelfMood,
    textColor: Color,
    accent: Color,
    intro: Float,
    width: Float,
    startPad: Dp,
    endPad: Dp,
    topPad: Dp,
    modifier: Modifier = Modifier,
) {
    val reveal = ShelfMotion.smoother((intro - .62f) / .34f)
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = reveal; translationY = (1f - reveal) * 18f * density }) {
        Column(
            Modifier
                .fillMaxWidth(width)
                .padding(start = startPad, end = endPad + 22.dp, top = topPad),
        ) {
            Text(
                "NO.%02d  /  %02d     %s".format(info.index, info.total, ShelfStudy.moodLabel(mood)),
                color = textColor.copy(alpha = .58f),
                fontFamily = FontFamily.Serif,
                fontSize = 10.5.sp,
                letterSpacing = .28.em,
            )
            Spacer(Modifier.height(10.dp))
            AnimatedContent(
                targetState = info.title,
                transitionSpec = { (fadeIn(tween(520)) + slideInVertically(tween(520)) { it / 6 }) togetherWith fadeOut(tween(180)) },
                label = "study-title",
            ) { title ->
                Text(
                    title,
                    color = textColor,
                    fontFamily = FontFamily.Serif,
                    fontWeight = FontWeight.Bold,
                    fontSize = 31.sp,
                    lineHeight = 38.sp,
                    letterSpacing = .01.em,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("shelf-title"),
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.width(22.dp).height(1.5.dp).background(accent))
                Text(
                    "游玩 ${info.playNumber} ${info.playUnit}    上次 ${info.lastPlayed}",
                    color = textColor.copy(alpha = .72f),
                    fontSize = 12.sp,
                    letterSpacing = .08.em,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        // Colophon.
        Column(
            Modifier.align(Alignment.TopEnd).padding(end = endPad, top = topPad + 2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            for (ch in "KIREI·LIBRARY") {
                Text(
                    ch.toString(),
                    color = textColor.copy(alpha = .32f),
                    fontFamily = FontFamily.Serif,
                    fontSize = 8.5.sp,
                    lineHeight = 11.sp,
                )
            }
            Spacer(Modifier.size(4.dp))
        }
    }
}

/** A soft wash behind the header and the controls so type stays legible over the 3D scene. */
@Composable
internal fun ShelfStudyScrims(
    room: Color,
    modifier: Modifier = Modifier,
) {
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(230.dp).background(Brush.verticalGradient(0f to room.copy(alpha = .78f), .55f to room.copy(alpha = .36f), 1f to Color.Transparent)),
        )
        Box(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(200.dp).background(Brush.verticalGradient(0f to Color.Transparent, 1f to room.copy(alpha = .62f))),
        )
    }
}

private fun hash(
    i: Int,
    ch: Int,
): Float {
    var h = i * 0x27D4EB2D xor (ch * 0x165667B1)
    h = (h xor (h ushr 15)) * 0x2C1B3C6D
    h = h xor (h ushr 13)
    return (h and 0xFFFF) / 65535f
}
