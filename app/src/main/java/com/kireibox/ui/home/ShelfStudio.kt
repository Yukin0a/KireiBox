package com.kireibox.ui.home

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Opaque seamless paper backdrop, with broad light falloff instead of a visible spotlight. */
@Composable
internal fun ShelfStudioBackdrop(dark: Boolean, accent: Color) {
    Canvas(Modifier.fillMaxSize()) {
        drawRect(Brush.verticalGradient(
            if (dark) listOf(Color(0xFF24272D), Color(0xFF17191E), Color(0xFF101115))
            else listOf(Color(0xFFFDFDFE), Color(0xFFF1F2F4), Color(0xFFE6E8EC)),
        ))
        drawRect(Brush.radialGradient(
            listOf(Color.White.copy(alpha = if (dark) .055f else .68f), Color.Transparent),
            center = Offset(size.width * .18f, size.height * .25f),
            radius = size.maxDimension * .7f,
        ))
        drawRect(Brush.radialGradient(
            listOf(accent.copy(alpha = if (dark) .045f else .035f), Color.Transparent),
            center = Offset(size.width * .85f, size.height * .55f),
            radius = size.maxDimension * .48f,
        ))
    }
}

@Composable
internal fun ShelfStudioTitle(title: String, detail: String, index: Int, count: Int, textColor: Color) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("我的收藏", color = textColor.copy(alpha = .5f), fontSize = 11.sp, letterSpacing = 2.sp)
            Text("${(index + 1).toString().padStart(2, '0')} / ${count.toString().padStart(2, '0')}", color = textColor.copy(alpha = .42f), fontSize = 11.sp, letterSpacing = 1.sp)
        }
        Text(title, color = textColor, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 35.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("shelf-title"))
        Text(detail, color = textColor.copy(alpha = .5f), fontSize = 12.sp, lineHeight = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun ShelfStudioStartButton(dark: Boolean, reducedMotion: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale by animateFloatAsState(if (pressed && !reducedMotion) .97f else 1f, if (reducedMotion) snap() else spring(dampingRatio = .85f, stiffness = 500f), label = "studio-start-press")
    val ink = if (dark) Color(0xFF191B20) else Color.White
    Row(
        Modifier.graphicsLayer { scaleX = scale; scaleY = scale }
            .height(50.dp).clip(CircleShape)
            .background(if (dark) Color(0xFFF4F5F7) else Color(0xFF22242A))
            .clickable(interactionSource = interaction, indication = null, role = Role.Button, onClickLabel = "开始游戏", onClick = onClick)
            .padding(horizontal = 30.dp).testTag("shelf-start"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Rounded.PlayArrow, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Text("开始游戏", color = ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, letterSpacing = .5.sp)
    }
}
