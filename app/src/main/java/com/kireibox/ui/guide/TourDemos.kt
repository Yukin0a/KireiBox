package com.kireibox.ui.guide

import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.util.lerp
import kotlin.math.abs

// The demo scenes of the first-run tour (the gesture tips' own scenes are in TipDemo.kt). Each one
// reads like the others: a fingertip, the interface answering, 0..1 looping; the stepped (精简)
// frames at .13 and .5 must be the "before" and the "after".

/** 导入游戏: the finger taps the + of the library's header and the add sheet comes up. */
internal fun Scene.addGame() {
    val fade = smooth(t, 0f, .08f) * (1f - smooth(t, .42f, .5f))
    val open = smooth(t, .34f, .5f) - smooth(t, .82f, .94f)
    val press = smooth(t, .26f, .3f) - smooth(t, .3f, .36f)
    // Library header: the title bar and, at its right, the + button.
    roundRect(Offset(d(12f), d(12f)), Size(w * .3f, d(8f)), p.cardStrong, d(4f))
    val plus = Offset(w - d(20f), d(16f))
    draw.drawCircle(p.surface, d(10f), plus)
    draw.drawCircle(p.edge, d(10f), plus, style = Stroke(d(.8f)))
    val arm = d(4.2f)
    draw.drawLine(p.accent, plus - Offset(arm, 0f), plus + Offset(arm, 0f), d(1.6f), StrokeCap.Round)
    draw.drawLine(p.accent, plus - Offset(0f, arm), plus + Offset(0f, arm), d(1.6f), StrokeCap.Round)
    // A couple of cards under it, and the sheet that covers them.
    for (i in 0..1) roundRect(Offset(d(10f) + i * (w * .44f + d(6f)), d(32f)), Size(w * .44f, d(44f)), p.card, d(6f))
    val top = lerp(h + d(2f), h * .42f, open)
    roundRect(Offset(d(6f), top), Size(w - d(12f), h), p.surface, d(10f))
    draw.drawRoundRect(p.edge, Offset(d(6f), top), Size(w - d(12f), h), CornerRadius(d(10f)), style = Stroke(d(.8f)))
    for (i in 0..1) {
        val row = Offset(d(14f), top + d(10f) + i * d(17f))
        roundRect(row, Size(d(12f), d(12f)), if (i == 0) p.accentSoft else p.card, d(3.5f))
        roundRect(row + Offset(d(17f), d(2f)), Size(w * (if (i == 0) .5f else .38f), d(8f)), p.card, d(4f))
    }
    val start = Offset(w * .5f, h * .78f)
    finger(lerp(start, plus + Offset(d(2f), d(3f)), smooth(t, .06f, .26f)), fade, press)
}

/** 沉浸式主页: the finger drags the carousel one game over, then back. */
internal fun Scene.homeSwipe() {
    val fade = smooth(t, 0f, .1f) * (1f - smooth(t, .9f, 1f))
    // 0 → 1 → 0: how far the carousel has moved by one game.
    val s = smooth(t, .16f, .5f) - smooth(t, .62f, .9f)
    val pitch = w * .46f
    // The farthest card first, so the one in the middle is on top.
    for (i in (-1..2).sortedByDescending { abs(it - s) }) {
        val near = (1f - abs(i - s)).coerceIn(0f, 1f)
        val scale = lerp(.7f, 1f, near)
        val cw = w * .36f * scale
        val ch = h * .7f * scale
        val centre = Offset(w / 2f + (i - s) * pitch, h * .46f)
        roundRect(centre - Offset(cw / 2f, ch / 2f), Size(cw, ch), if (near > .5f) p.accentSoft else p.card, cw * .12f, lerp(.55f, 1f, near))
    }
    // Page dots: the game in front is the lit one.
    for (k in 0..2) {
        val lit = if (s < .5f) k == 0 else k == 1
        draw.drawCircle(if (lit) p.accent else p.cardStrong, d(2.2f), Offset(w / 2f + (k - 1) * d(9f), h - d(8f)))
    }
    finger(Offset(lerp(w * .64f, w * .36f, s), h * .5f), fade, press = 1f)
}

/** 云端时长: the play time of a game climbs from the phone to the cloud, and the cloud has it. */
internal fun Scene.cloudSync() {
    val travel = smooth(t, .14f, .5f)
    val done = smooth(t, .44f, .5f) - smooth(t, .86f, .94f)
    // The game card with its play-time bar, filling as the time is counted.
    val cardTl = Offset(d(10f), h * .3f)
    roundRect(cardTl, Size(w * .3f, h * .5f), p.card, d(6f))
    roundRect(cardTl + Offset(d(6f), d(8f)), Size(w * .3f - d(12f), d(6f)), p.cardStrong, d(3f))
    roundRect(cardTl + Offset(d(6f), d(22f)), Size((w * .3f - d(12f)) * lerp(.3f, .95f, travel), d(5f)), p.accentSoft, d(2.5f))
    // The cloud: three puffs on a flat base.
    val cloud = Offset(w * .72f, h * .46f)
    val tone = p.accentSoft
    draw.drawCircle(tone, d(8f), cloud + Offset(-d(9f), d(2f)))
    draw.drawCircle(tone, d(11f), cloud + Offset(d(1f), -d(3f)))
    draw.drawCircle(tone, d(8f), cloud + Offset(d(11f), d(2f)))
    roundRect(cloud + Offset(-d(17f), d(2f)), Size(d(35f), d(8f)), tone, d(4f))
    // The check that says it arrived.
    val tick = cloud + Offset(0f, d(1f))
    val mid = tick + Offset(-d(1.5f), d(3.5f))
    draw.drawLine(p.accent.copy(alpha = done), tick + Offset(-d(5f), 0f), mid, d(1.8f), StrokeCap.Round)
    draw.drawLine(p.accent.copy(alpha = done), mid, tick + Offset(d(5f), -d(4f)), d(1.8f), StrokeCap.Round)
    // Three dots travelling card → cloud, one behind the other.
    val from = cardTl + Offset(w * .3f + d(4f), h * .25f)
    val to = cloud + Offset(-d(16f), d(2f))
    for (k in 0..2) {
        val at = (travel * 1.5f - k * .25f).coerceIn(0f, 1f)
        val vis = smooth(at, 0f, .15f) * (1f - smooth(at, .85f, 1f))
        draw.drawCircle(p.accent.copy(alpha = vis), d(2.4f), lerp(from, to, at) - Offset(0f, d(6f) * (1f - abs(at - .5f) * 2f)))
    }
    chip("已记录到云端", done)
}
