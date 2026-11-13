package com.kireibox.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * 书架3's backdrop: the whole room takes the chosen cover's colour. Light mode is a pale wash of
 * its light vibrant swatch over warm paper, dark mode a deep tone of its dark vibrant swatch. The
 * floor sits between the centre and the mid tone so it melts into the backdrop. ARGB ints.
 */
internal data class ShelfColorField(
    val center: Int,
    val mid: Int,
    val edge: Int,
    val floor: Int,
) {
    companion object {
        fun of(
            s: ShelfSwatches,
            dark: Boolean,
        ): ShelfColorField {
            val center: Int
            val mid: Int
            val edge: Int
            if (dark) {
                center = mix(s.darkVibrant, 0xFF1A1B20.toInt(), .38f)
                mid = mix(s.darkVibrant, 0xFF0E0F12.toInt(), .58f)
                edge = mix(s.darkMuted, 0xFF060708.toInt(), .72f)
            } else {
                center = mix(s.lightVibrant, 0xFFF6F3EE.toInt(), .45f)
                mid = mix(mix(s.lightVibrant, s.vibrant, .22f), 0xFFE9E5DE.toInt(), .5f)
                edge = mix(s.muted, 0xFFDCD6CC.toInt(), .55f)
            }
            return ShelfColorField(center, mid, edge, mix(mid, center, if (dark) .4f else .3f))
        }

        /** `a * (1 - t) + b * t` per channel, opaque. */
        fun mix(
            a: Int,
            b: Int,
            t: Float,
        ): Int {
            fun ch(shift: Int): Int {
                val x = (a shr shift) and 0xFF
                val y = (b shr shift) and 0xFF
                return (x + (y - x) * t + .5f).toInt().coerceIn(0, 255)
            }
            return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}

/** 书架3's title block, set like a catalogue entry: number, a large serif title, a rule and the record. */
@Composable
internal fun ShelfExhibitTitle(
    info: ShelfBookInfo,
    textColor: Color,
    accent: Color,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = info,
        contentKey = { it.id },
        transitionSpec = {
            (fadeIn(tween(520, delayMillis = 60)) + slideInVertically(tween(620, easing = FastOutSlowInEasing)) { it / 6 }) togetherWith
                fadeOut(tween(180))
        },
        label = "shelf-exhibit-title",
        modifier = modifier,
    ) { book ->
        Column {
            Text(
                "No.%02d  /  %02d".format(book.index, book.total),
                color = accent.copy(alpha = .92f),
                fontSize = 11.sp,
                letterSpacing = 3.sp,
                fontWeight = FontWeight.Medium,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                book.title,
                color = textColor,
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                fontSize = 30.sp,
                lineHeight = 37.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.testTag("shelf-title"),
            )
            Spacer(Modifier.height(14.dp))
            Box(Modifier.size(width = 28.dp, height = 1.dp).background(accent.copy(alpha = .7f)))
            Spacer(Modifier.height(10.dp))
            val record = listOf("已玩 ${book.playNumber} ${book.playUnit}", book.lastPlayed).filter { it.isNotBlank() }
            Text(
                record.joinToString("  ·  "),
                color = textColor.copy(alpha = .6f),
                fontSize = 12.sp,
                letterSpacing = .6.sp,
            )
        }
    }
}
