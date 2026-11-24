@file:Suppress("MatchingDeclarationName")

package com.kireibox.ui.interaction

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.displayTitle
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTokens
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.home.engineCoverColors
import com.kireibox.ui.library.addGameEngineLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.max

// 幕启: every game start opens like a curtain. The cover blooms out of the point the player touched
// until it fills the screen, the title settles in, the picture dims to black, and only then the
// engine starts, so leaving the shell for the game reads as one continuous movement instead of a cut.

/** Shared launch-curtain state; one per app window, read by [KireiCurtainOverlay]. */
@Stable
internal class KireiCurtainState(
    private val scope: CoroutineScope,
) {
    var game by mutableStateOf<Game?>(null)
        private set

    /** Where the bloom starts, in root pixels (the last touch). */
    var origin by mutableStateOf(Offset.Unspecified)
        private set

    /** 0 → 1 while the curtain opens. */
    val bloom = Animatable(0f)

    /** 0 → 1 while it lifts again after the engine took over. */
    val lift = Animatable(0f)

    /** Last finger-down position anywhere in the window, kept by [kireiTrackLastTouch]. */
    var lastTouch: Offset = Offset.Unspecified

    val active: Boolean get() = game != null

    /** Opens the curtain on [target] and calls [start] once it covers the screen; [reduced] skips straight to it. */
    fun play(
        target: Game,
        reduced: Boolean,
        start: () -> Unit,
    ) {
        if (reduced || active) {
            start()
            return
        }
        game = target
        origin = lastTouch
        scope.launch {
            lift.snapTo(0f)
            bloom.snapTo(0f)
            bloom.animateTo(1f, tween(OPEN_MS, easing = FastOutSlowInEasing))
            start()
            // The engine activity covers the shell; when the player comes back the curtain lifts.
            delay(HOLD_MS)
            lift.animateTo(1f, tween(LIFT_MS))
            game = null
        }
    }

    companion object {
        const val OPEN_MS = 620
        const val HOLD_MS = 650L
        const val LIFT_MS = 380
    }
}

@Composable
internal fun rememberKireiCurtainState(scope: CoroutineScope): KireiCurtainState = remember(scope) { KireiCurtainState(scope) }

/** Records every finger-down in the window (without consuming it) so the curtain knows where to bloom from. */
internal fun Modifier.kireiTrackLastTouch(curtain: KireiCurtainState): Modifier =
    pointerInput(curtain) {
        awaitEachGesture {
            curtain.lastTouch = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position
        }
    }

@Composable
internal fun KireiCurtainOverlay(curtain: KireiCurtainState) {
    val game = curtain.game ?: return
    BoxWithConstraints(
        Modifier.fillMaxSize()
            // Swallow touches while the curtain runs: a second tap must not start another game.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(pass = PointerEventPass.Initial).consume() } }
            .clearAndSetSemantics { },
    ) {
        val density = LocalDensity.current
        val widthPx = with(density) { maxWidth.roundToPx() }
        val heightPx = with(density) { maxHeight.roundToPx() }
        val bitmap = rememberCover(game.coverUri, CoverImageRole.HERO, widthPx, heightPx)
        val (gradientStart, gradientEnd) = remember(game.engine) { engineCoverColors(game.engine) }
        val circle = remember { Path() }
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = 1f - curtain.lift.value }
                .drawWithContent {
                    val p = curtain.bloom.value
                    val o = curtain.origin.takeIf { it.isSpecified } ?: Offset(size.width / 2f, size.height / 2f)
                    val far = max(max(hypot(o.x, o.y), hypot(size.width - o.x, o.y)), max(hypot(o.x, size.height - o.y), hypot(size.width - o.x, size.height - o.y)))
                    circle.reset()
                    circle.addOval(androidx.compose.ui.geometry.Rect(o, far * p))
                    clipPath(circle) { this@drawWithContent.drawContent() }
                    // The last stretch dims to black, where the engine's first frame begins.
                    val dark = ((p - .72f) / .28f).coerceIn(0f, 1f)
                    if (dark > 0f) drawRect(KireiTokens.OnImage.labelScrim.copy(alpha = dark))
                },
        ) {
            if (bitmap != null) {
                Image(
                    bitmap,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier =
                        Modifier.fillMaxSize().graphicsLayer {
                            // A slow push-in while it opens.
                            val s = 1.18f - .18f * curtain.bloom.value
                            scaleX = s
                            scaleY = s
                        },
                )
            } else {
                Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(gradientStart, gradientEnd))))
            }
            Box(
                Modifier.fillMaxSize().drawBehind {
                    drawRect(
                        Brush.verticalGradient(
                            0f to KireiTokens.OnImage.labelScrim.copy(alpha = 0f),
                            .55f to KireiTokens.OnImage.labelScrim.copy(alpha = .15f),
                            1f to KireiTokens.OnImage.labelScrim.copy(alpha = .85f),
                        ),
                    )
                },
            )
            Column(
                Modifier.align(Alignment.BottomStart)
                    .padding(start = KireiSpacing.xxl, bottom = KireiSpacing.xxl, end = KireiSpacing.xxl)
                    .graphicsLayer {
                        val t = ((curtain.bloom.value - .35f) / .4f).coerceIn(0f, 1f)
                        alpha = t
                        translationY = (1f - t) * 28.dp.toPx()
                    },
            ) {
                Text(
                    "正在启动 · ${game.engine?.let(::addGameEngineLabel).orEmpty()}",
                    color = KireiTokens.OnImage.ink.copy(alpha = .78f),
                    style = AppleTypography.labelLarge,
                )
                Text(
                    game.displayTitle,
                    color = KireiTokens.OnImage.ink,
                    style = AppleTypography.displayMedium.copy(fontWeight = FontWeight.Black),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
