package com.kireibox.ui.guide

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.MotionMode
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.GlassSurface
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonSize
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiGlassRole
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSheet
import com.kireibox.ui.common.KireiSheetSpec
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.LocalResolvedMotionMode
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

/**
 * The tip card over the shell: [bottomInset] keeps it clear of the dock. It takes no touches
 * outside itself, so the user can try the gesture with the card still up.
 */
@Composable
internal fun FeatureTipHost(
    state: FeatureTipState,
    colors: KireiColors,
    haze: HazeState?,
    bottomInset: Dp,
) {
    val tip = state.current
    // The card keeps its content while it slides out.
    var shown by remember { mutableStateOf(tip) }
    if (tip != null) shown = tip
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    LaunchedEffect(tip) {
        if (tip != null) {
            delay(FeatureTipPolicy.AUTO_DISMISS_MS)
            state.dismiss()
        }
    }
    AnimatedVisibility(
        visible = tip != null,
        enter = if (reducedMotion) fadeIn(tween(120)) else fadeIn(tween(200)) + slideInVertically(tween(260)) { it / 2 },
        exit = if (reducedMotion) fadeOut(tween(120)) else fadeOut(tween(160)) + slideOutVertically(tween(180)) { it / 2 },
    ) {
        shown?.let { current ->
            Box(
                Modifier.fillMaxSize().padding(start = CardGutter, end = CardGutter, bottom = bottomInset),
                contentAlignment = Alignment.BottomCenter,
            ) {
                FeatureTipCard(current, colors, haze, onClose = state::dismiss)
            }
        }
    }
}

@Composable
internal fun FeatureTipCard(
    tip: FeatureTip,
    colors: KireiColors,
    haze: HazeState?,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    GlassSurface(
        colors,
        haze,
        modifier.widthIn(max = CardMaxWidth).fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
        KireiShapes.lg,
        KireiGlassRole.NOTICE,
    ) {
        Row(Modifier.padding(KireiSpacing.sm), verticalAlignment = Alignment.CenterVertically) {
            TipDemoView(tip.demo, colors)
            Column(Modifier.weight(1f).padding(start = KireiSpacing.md)) {
                Text(tip.title, color = colors.text, style = AppleTypography.bodyMediumEmphasis)
                Text(tip.body, color = colors.secondary, style = AppleTypography.bodySmall, modifier = Modifier.padding(top = KireiSpacing.xxs))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    KireiButton("知道了", colors, options = KireiButtonOptions(style = KireiButtonStyle.TEXT, size = KireiButtonSize.SMALL), onClick = onClose)
                }
            }
        }
    }
}

/** 设置 › 关于 › 操作指南: every tip with its demo, for looking a gesture up again. */
@Composable
internal fun FeatureTipGuideSheet(
    colors: KireiColors,
    onDismiss: () -> Unit,
) {
    KireiSheet(colors, onDismiss, KireiSheetSpec(title = "操作指南", expanded = true)) {
        FeatureTip.entries.forEach { tip ->
            Row(
                Modifier.fillMaxWidth().padding(horizontal = KireiSpacing.lg, vertical = KireiSpacing.sm),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TipDemoView(tip.demo, colors)
                Column(Modifier.weight(1f).padding(start = KireiSpacing.md)) {
                    Text(tip.title, color = colors.text, style = AppleTypography.bodyMediumEmphasis)
                    Text(tip.body, color = colors.secondary, style = AppleTypography.bodySmall, modifier = Modifier.padding(top = KireiSpacing.xxs))
                }
            }
        }
    }
}

private val CardGutter = 16.dp
private val CardMaxWidth = 380.dp
