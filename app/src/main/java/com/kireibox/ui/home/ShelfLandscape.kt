package com.kireibox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.ui.common.KireiColors

// 书架首页的横屏版式：左边是文字，右边是书。
//
// The pulled-out book is the hero, right of centre and as tall as the band between the overview
// row and the dock allows; the other books stack away to its right, as in portrait. Left of it,
// centred on the same band as the book's cover, one left-aligned editorial block: caption, the
// title a size up, the play line and 开始游戏 — read left to right, words then book. The small
// cover strip sits beside the dock — bottom-left under the words by default, bottom-right under
// the shelf if chosen in 设置 → 外观 — for jumping along the shelf; the overview button keeps the
// top-right corner.

/** How the landscape shelf divides the screen; the geometry fit reads the same numbers. */
internal object ShelfLandscapeLayout {
    /** Share of the width the text block takes. */
    const val PANEL_FRACTION = .4f

    /** Where the pulled-out book stands: just right of the text block, so the two read together. */
    const val SHELF_CENTER_X = .6f

    /** The fit may grow the scene this far: the book, not the room around it, fills the height. */
    const val MAX_SCALE = 1.4f

    /** Above the shelf: the overview button's row. Below: a breath over the dock. */
    val TOP = ShelfHeaderMetrics.TOP_PAD + 30.dp
    val BOTTOM = 6.dp
}

/** Everything drawn over the landscape shelf: the wash, the text block, the overview button and the strip. */
@Composable
internal fun BoxScope.ShelfLandscapeChrome(
    browse: ShelfBrowseState,
    selected: Game?,
    /** The compact cover strip beside the dock ([ShelfLandscapeInsets.stripRight] picks the side); null with a single book. */
    strip: (@Composable (Modifier) -> Unit)?,
    caption: String,
    textColor: Color,
    colors: KireiColors,
    dark: Boolean,
    reducedMotion: Boolean,
    insets: ShelfLandscapeInsets,
    showStart: Boolean,
    onOpenDetails: (Game) -> Unit,
    onOpenOverview: () -> Unit,
    start: @Composable () -> Unit,
) {
    // A soft wash behind the text, so books passing under it never fight the title.
    Box(
        Modifier
            .fillMaxHeight()
            .width(insets.panelWidth + 64.dp)
            .background(
                Brush.horizontalGradient(
                    0f to (if (dark) Color.Black.copy(alpha = .5f) else Color.White.copy(alpha = .6f)),
                    .62f to (if (dark) Color.Black.copy(alpha = .26f) else Color.White.copy(alpha = .3f)),
                    1f to Color.Transparent,
                ),
            ),
    )
    // Centred on the shelf's band, which is where the book's cover sits: title and book on one line.
    Column(
        Modifier
            .fillMaxHeight()
            .width(insets.panelWidth)
            .padding(start = insets.start, end = 24.dp, top = insets.top, bottom = insets.bottom)
            .testTag("shelf-landscape-panel"),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        ShelfCaption(caption, textColor, centered = false)
        ShelfTitleBlock(
            browse,
            selected,
            textColor,
            colors,
            reducedMotion,
            onOpenDetails,
            centered = false,
            modifier = Modifier.fillMaxWidth(),
            large = true,
        )
        if (showStart) {
            Spacer(Modifier.height(26.dp))
            start()
        }
    }
    ShelfOverviewButton(
        textColor,
        dark,
        onOpenOverview,
        Modifier
            .align(Alignment.TopEnd)
            .padding(end = insets.end, top = insets.headerTop),
    )
    if (showStart) {
        strip?.invoke(
            Modifier
                .align(if (insets.stripRight) Alignment.BottomEnd else Alignment.BottomStart)
                .padding(
                    start = if (insets.stripRight) 0.dp else insets.start,
                    end = if (insets.stripRight) insets.end else 0.dp,
                    bottom = insets.stripBottom,
                )
                .width(insets.sideSlot)
                .height(48.dp)
                .wrapContentHeight(Alignment.CenterVertically),
        )
    }
}

/** Where the landscape chrome sits. */
internal data class ShelfLandscapeInsets(
    val panelWidth: Dp,
    val start: Dp,
    val end: Dp,
    /** The overview button's top: under the status bar. */
    val headerTop: Dp,
    /** Top and bottom of the shelf's band (the text block centres in it). */
    val top: Dp,
    val bottom: Dp,
    /** The strip's bottom padding: its centre on the dock's. */
    val stripBottom: Dp,
    /** Width between the dock and the page gutter, for the cover strip. */
    val sideSlot: Dp,
    /** The strip beside the dock on the right; false (the default) puts it on the left. */
    val stripRight: Boolean = false,
)

/** Bottom padding that puts a 48dp-tall item's centre on the landscape dock's centre. */
internal fun landscapeDockRowBottom(
    windowHeight: Dp,
    safe: androidx.compose.foundation.layout.PaddingValues,
    bottomContentPadding: Dp,
): Dp {
    val safeHeight = windowHeight - safe.calculateTopPadding() - safe.calculateBottomPadding()
    val dockHeight =
        maxOf(
            com.kireibox.ui.common.AdaptiveLayoutConstants.DOCK_MIN_HEIGHT_DP.dp,
            safeHeight * com.kireibox.ui.common.AdaptiveLayoutConstants.DOCK_LANDSCAPE_HEIGHT_FRACTION,
        )
    val dockTop = bottomContentPadding - com.kireibox.ui.common.AdaptiveLayoutConstants.CONTENT_DOCK_CLEARANCE_DP.dp
    return (dockTop - dockHeight / 2 - 24.dp).coerceAtLeast(8.dp)
}

/** The room beside the landscape dock (to the page gutter, less a gap), as AdaptiveUiMetrics sizes the dock. */
internal fun landscapeSideSlot(
    windowWidth: Dp,
    windowHeight: Dp,
    safe: androidx.compose.foundation.layout.PaddingValues,
    gutter: Dp,
    layoutDirection: androidx.compose.ui.unit.LayoutDirection,
): Dp {
    val safeWidth = windowWidth - safe.calculateLeftPadding(layoutDirection) - safe.calculateRightPadding(layoutDirection)
    val safeHeight = windowHeight - safe.calculateTopPadding() - safe.calculateBottomPadding()
    val aspect = safeWidth / safeHeight
    val t = ((aspect - 16f / 9f) / (20f / 9f - 16f / 9f)).coerceIn(0f, 1f)
    val fraction =
        com.kireibox.ui.common.AdaptiveLayoutConstants.DOCK_LANDSCAPE_WIDTH_FRACTION_16_9 +
            (com.kireibox.ui.common.AdaptiveLayoutConstants.DOCK_LANDSCAPE_WIDTH_FRACTION_20_9 - com.kireibox.ui.common.AdaptiveLayoutConstants.DOCK_LANDSCAPE_WIDTH_FRACTION_16_9) * t
    return ((windowWidth - safeWidth * fraction) / 2 - gutter - 20.dp).coerceIn(96.dp, 280.dp)
}
