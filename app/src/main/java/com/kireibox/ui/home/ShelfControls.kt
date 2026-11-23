package com.kireibox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

// 书架首页的控件：磨砂「开始游戏」按钮。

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
