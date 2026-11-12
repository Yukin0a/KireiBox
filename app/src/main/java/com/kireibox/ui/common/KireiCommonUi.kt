package com.kireibox.ui.common
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.os.PowerManager
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.MotionDecisionInputs
import com.kireibox.data.MotionMode
import com.kireibox.data.MotionModePolicy
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

// Shared shell widgets: glass controls, dock, notices and settings rows.

@Composable
internal fun GlassIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    description: String,
    colors: KireiColors,
    haze: HazeState?,
    onClick: () -> Unit,
    opaqueFill: Boolean = false,
) {
    GlassSurface(
        colors,
        haze,
        Modifier.size(48.dp),
        CircleShape,
        KireiGlassRole.ICON,
        onClick,
        opaqueFill = opaqueFill,
    ) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Icon(icon, description, tint = colors.text) }
    }
}

@Composable
internal fun PlayTriangleButton(
    colors: KireiColors,
    description: String,
    size: androidx.compose.ui.unit.Dp,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    val effectiveClick: () -> Unit =
        if (enabled) {
            onClick
        } else {
            { }
        }
    PressScaleBox(
        Modifier.size(size).semantics {
            contentDescription = description
            if (!enabled) disabled()
        },
        CircleShape,
        effectiveClick,
        pressedScale = .9f,
        enabled = enabled,
    ) {
        Box(
            Modifier.fillMaxSize().background(colors.accent, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                Icons.Rounded.PlayArrow,
                null,
                tint = colors.onAccent,
                modifier = Modifier.size(size * .56f).graphicsLayer { translationX = size.value * .035f }
            )
        }
    }
}

internal enum class KireiGlassRole { CONTENT, DOCK, ICON, NOTICE, ALERT }

/** Fill and lift of a [GlassSurface] (spec §5). */
internal object GlassFillPolicy {
    /**
     * Light-theme icon buttons are opaque surfaceOverlay, like the opaque header/overflow buttons
     * next to them: on a pale backdrop the white glass reads the same, and an opaque fill can carry
     * its lift without the shadow showing through.
     */
    fun opaque(
        role: KireiGlassRole,
        opaqueFill: Boolean,
        isDark: Boolean,
    ): Boolean = opaqueFill || (role == KireiGlassRole.ICON && !isDark)

    /**
     * e1 content has no shadow, icon buttons a light lift, the floating roles the e3 shadow. A
     * translucent icon fill gets none: its outline shadow would show through the glass as a hard
     * polygon (the light-theme "octagon"); the strokeStrong hairline outlines it instead.
     */
    fun elevation(
        role: KireiGlassRole,
        translucent: Boolean,
    ): Dp =
        when (role) {
            KireiGlassRole.CONTENT -> 0.dp
            KireiGlassRole.ICON -> if (translucent) 0.dp else ICON_LIFT
            else -> KireiElevation.e3Shadow
        }

    private val ICON_LIFT = 4.dp
}

@Composable
@OptIn(ExperimentalHazeApi::class)
internal fun GlassSurface(
    colors: KireiColors,
    haze: HazeState?,
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    role: KireiGlassRole = KireiGlassRole.CONTENT,
    onClick: (() -> Unit)? = null,
    reducedMotion: Boolean = false,
    containerColor: Color? = null,
    tint: Color? = null,
    hazeInputScale: HazeInputScale? = null,
    opaqueFill: Boolean = false,
    content: @Composable () -> Unit
) {
    // Spec §5: CONTENT is an e1 surface; the floating roles are e3 glass in both themes (glass
    // token under Haze on API 31+, opaque surfaceOverlay without it) with a strokeStrong edge.
    val contentRole = role == KireiGlassRole.CONTENT
    val base = containerColor ?: if (contentRole) colors.surface else colors.glass
    val solidBase = containerColor ?: if (contentRole) colors.surface else colors.surfaceOverlay
    val hazeBackgroundColor = containerColor?.takeUnless { it.alpha == 0f } ?: colors.background
    val blur =
        if (role == KireiGlassRole.CONTENT) {
            0.dp
        } else if (role == KireiGlassRole.DOCK) {
            28.dp
        } else {
            24.dp
        }
    val border = if (contentRole) colors.stroke else colors.strokeStrong
    val opaque = GlassFillPolicy.opaque(role, opaqueFill, colors.isDark)
    val elevation = GlassFillPolicy.elevation(role, translucent = !opaque && haze != null)
    val shadowInk = KireiElevation.shadowColor(KireiElevation.e3ShadowAlpha(colors.isDark))
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val scale =
        if (reducedMotion) {
            1f
        } else {
            animateFloatAsState(if (pressed) .97f else 1f, AppleMotion.Spring.Press, label = "glassPress").value
        }
    Box(
        modifier.shadow(elevation, shape, clip = false, ambientColor = shadowInk, spotColor = shadowInk)
            .then(
                if (onClick != null) {
                    Modifier.graphicsLayer {
                        scaleX = scale
                        scaleY = scale
                    }
                } else {
                    Modifier
                }
            )
            .clip(shape)
            .then(
                if (opaque) {
                    Modifier.background(solidBase.copy(alpha = 1f))
                } else if (haze != null && role != KireiGlassRole.CONTENT) {
                    Modifier.hazeEffect(haze) {
                        blurRadius = blur
                        inputScale = hazeInputScale ?: HazeInputScale.Auto
                        noiseFactor = 0f
                        backgroundColor = hazeBackgroundColor
                        tints = listOf(dev.chrisbanes.haze.HazeTint(tint ?: base))
                    }
                } else {
                    Modifier.background(solidBase)
                }
            )
            .border(.6.dp, border, shape)
            .then(if (onClick != null) Modifier.clickable(interactionSource = interaction, indication = null, onClick = onClick) else Modifier)
    ) { content() }
}

@Composable
internal fun PressScaleBox(
    modifier: Modifier,
    shape: androidx.compose.ui.graphics.Shape,
    onClick: () -> Unit,
    pressedScale: Float = .97f,
    enabled: Boolean = true,
    exposeClickSemantics: Boolean = true,
    onPressedChanged: (Boolean) -> Unit = {},
    content: @Composable () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    LaunchedEffect(pressed) { onPressedChanged(pressed) }
    val scale by animateFloatAsState(if (pressed) pressedScale else 1f, AppleMotion.Spring.Press, label = "pressScale")
    Box(
        modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        }.clip(shape)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick,
            )
            .then(if (enabled) Modifier else Modifier.semantics { disabled() })
            .then(if (exposeClickSemantics) Modifier else Modifier.clearAndSetSemantics { })
    ) { content() }
}

internal fun resolveMotionMode(
    context: Context,
    requested: MotionMode
): MotionMode {
    val activity = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val power = context.getSystemService(Context.POWER_SERVICE) as PowerManager
    return MotionModePolicy.resolve(
        requested,
        MotionDecisionInputs(
            animatorsEnabled = ValueAnimator.areAnimatorsEnabled(),
            lowRamDevice = activity.isLowRamDevice,
            memoryClassMb = activity.memoryClass,
            powerSaveMode = power.isPowerSaveMode
        )
    )
}
