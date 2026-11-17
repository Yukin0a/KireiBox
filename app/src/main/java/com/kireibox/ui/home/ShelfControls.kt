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
import androidx.compose.ui.draw.shadow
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
import androidx.compose.foundation.layout.wrapContentSize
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

// 书架首页的控件：磨砂「开始游戏」按钮与快速定位刻度条。

/** The 开始游戏 pill: frosted glass over the shelf (Haze blur on API 31+, a tinted fill below). */
@Composable
internal fun FrostedStartButton(
    dark: Boolean,
    textColor: Color,
    haze: HazeState,
    onClick: () -> Unit,
) {
    val shape = CircleShape
    Row(
        Modifier
            .height(48.dp)
            .shadow(14.dp, shape, ambientColor = Color(0x1E203040), spotColor = Color(0x2E203040))
            .clip(shape)
            .hazeEffect(haze) {
                blurRadius = 16.dp
                noiseFactor = .05f
                backgroundColor = if (dark) Color(0xFF2C3038) else Color(0xFFEEF2F4)
                tints = listOf(HazeTint(if (dark) Color.White.copy(alpha = .1f) else Color.White.copy(alpha = .3f)))
            }.background(
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (dark) .18f else .55f),
                    .48f to Color.White.copy(alpha = if (dark) .03f else .08f),
                    1f to Color.White.copy(alpha = if (dark) .07f else .24f),
                ),
            ).border(
                1.dp,
                androidx.compose.ui.graphics.Brush.verticalGradient(
                    0f to Color.White.copy(alpha = if (dark) .55f else 1f),
                    .55f to Color.White.copy(alpha = if (dark) .07f else .35f),
                    1f to Color.White.copy(alpha = if (dark) .22f else .8f),
                ),
                shape,
            )
            .clickable(role = Role.Button, onClickLabel = "开始游戏", onClick = onClick)
            .padding(horizontal = 36.dp)
            .testTag("shelf-start"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = textColor, modifier = Modifier.size(20.dp))
        Text("开始游戏", color = textColor, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold, letterSpacing = .8.sp)
    }
}

/**
 * A ruler of ticks, one per game: drag or tap anywhere on it to jump straight to that position,
 * with a floating label naming the game under the finger.
 */
@Composable
internal fun ShelfScrubber(
    count: Int,
    scroll: ShelfScroll,
    titleOf: (Int) -> String,
    textColor: Color,
    dark: Boolean,
    haze: HazeState,
    modifier: Modifier,
) {
    var widthPx by remember { mutableFloatStateOf(1f) }
    var fingerX by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val sidePad = with(density) { 10.dp.toPx() }
    Box(modifier.height(26.dp).onSizeChanged { widthPx = it.width.toFloat() }) {
        Canvas(
            Modifier
                .fillMaxSize()
                .pointerInput(count) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        fun at(x: Float) {
                            fingerX = x.coerceIn(sidePad, widthPx - sidePad)
                            scroll.target = ShelfFeel.scrubIndex(x - sidePad, widthPx - 2 * sidePad, count)
                        }
                        scroll.scrubbing = true
                        at(down.position.x)
                        while (true) {
                            val event = awaitPointerEvent()
                            val c = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!c.pressed) break
                            at(c.position.x)
                            c.consume()
                        }
                        scroll.scrubbing = false
                    }
                }.testTag("shelf-scrubber"),
        ) {
            val w = size.width - 2 * sidePad
            val midY = size.height / 2f
            val step = if (count > 1) w / (count - 1) else 0f
            val minGap = 4.dp.toPx()
            val every = if (step <= 0f) 1 else max(1, (minGap / step).toInt() + 1)
            val tick = textColor.copy(alpha = if (dark) .2f else .16f)
            val major = textColor.copy(alpha = if (dark) .34f else .3f)
            var i = 0
            while (i < count) {
                val x = sidePad + i * step
                val tall = i % (every * 5) == 0
                val h = if (tall) 6.dp.toPx() else 3.5.dp.toPx()
                drawRect(if (tall) major else tick, Offset(x - .5.dp.toPx(), midY - h / 2f), Size(1.dp.toPx(), h))
                i += every
            }
            // Marker at the shelf's live position.
            val mx = sidePad + scroll.pos.coerceIn(0f, (count - 1).toFloat()) * step
            val mh = (if (scroll.scrubbing) 16.dp else 11.dp).toPx()
            val mw = 2.dp.toPx()
            drawRoundRect(textColor.copy(alpha = .85f), Offset(mx - mw / 2f, midY - mh / 2f), Size(mw, mh), CornerRadius(mw / 2f))
        }
        AnimatedVisibility(
            visible = scroll.scrubbing,
            enter = fadeIn(tween(120)),
            exit = fadeOut(tween(220)),
            modifier =
                Modifier
                    .wrapContentSize(align = Alignment.BottomStart, unbounded = true)
                    .offset {
                        IntOffset((fingerX - 80.dp.toPx()).roundToInt().coerceIn(0, (widthPx - 160.dp.toPx()).roundToInt().coerceAtLeast(0)), -36.dp.roundToPx())
                    },
        ) {
            val idx = scroll.target
            Box(
                Modifier
                    .widthIn(max = 160.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .hazeEffect(haze) {
                        blurRadius = 22.dp
                        noiseFactor = 0f
                        backgroundColor = if (dark) Color(0xFF101114) else Color(0xFFEDEAE4)
                        tints = listOf(HazeTint(if (dark) Color.White.copy(alpha = .12f) else Color.White.copy(alpha = .6f)))
                    }.padding(horizontal = 12.dp, vertical = 7.dp),
            ) {
                Column {
                    Text("${idx + 1} / $count", color = textColor.copy(alpha = .6f), fontSize = 10.sp, letterSpacing = .6.sp)
                    Text(titleOf(idx), color = textColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

