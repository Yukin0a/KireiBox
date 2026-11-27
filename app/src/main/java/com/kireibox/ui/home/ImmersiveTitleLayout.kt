package com.kireibox.ui.home

import kotlin.math.max

// How the portrait card lays out its title next to the play button.

/** The portrait play button sits this many of its own widths in from the card's right edge (see the layout). */
internal const val IMMERSIVE_PLAY_EDGE_FACTOR = 1.35f

/** The clear space between the end of a title line and the play button, in design px. */
internal const val IMMERSIVE_TITLE_PLAY_GAP_PX = 18f

/** The card's own text padding, in design px (the title block is inset by it on every side). */
internal const val IMMERSIVE_TITLE_PADDING_PX = 20f

/**
 * Extra room, beyond the card's text padding, the title keeps at its right: it ends [IMMERSIVE_TITLE_PLAY_GAP_PX]
 * before the play button's left edge, so a line that runs to the end of its room never touches the button.
 */
internal fun immersiveTitleEndInsetPx(
    playWidthPx: Float,
    scale: Float,
): Float = (playWidthPx * IMMERSIVE_PLAY_EDGE_FACTOR + (IMMERSIVE_TITLE_PLAY_GAP_PX - IMMERSIVE_TITLE_PADDING_PX) * scale).coerceAtLeast(0f)

/**
 * Where a portrait title that does not fit on one line breaks. The engine wraps at the last character that
 * still fits, which leaves a stray 「重色」 alone on the second line of 「9-nine-1 九次九日九重色」. A title with
 * spaces breaks at the space that gives the two most even lines, when both fit in [maxWidthPx]; any other
 * title (one line, no space, no fitting split) is returned as it is and left to the engine.
 */
internal fun immersiveTitleBreak(
    title: String,
    maxWidthPx: Float,
    measure: (String) -> Float,
): String {
    if (maxWidthPx <= 0f || title.none(Char::isWhitespace) || measure(title) <= maxWidthPx) return title
    var best: String? = null
    var bestWidest = Float.MAX_VALUE
    title.forEachIndexed { index, char ->
        if (!char.isWhitespace()) return@forEachIndexed
        val first = title.substring(0, index).trimEnd()
        val second = title.substring(index + 1).trimStart()
        if (first.isEmpty() || second.isEmpty()) return@forEachIndexed
        val widest = max(measure(first), measure(second))
        if (widest <= maxWidthPx && widest < bestWidest) {
            best = "$first\n$second"
            bestWidest = widest
        }
    }
    return best ?: title
}
