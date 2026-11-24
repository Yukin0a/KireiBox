package com.kireibox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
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

// 书架首页的横屏版式：书架居中，左右两边的书都看得见。
//
// The shelf is the page: centred and as large as the band between the header and the dock
// allows, so the pulled-out book sits in the middle with its neighbours on both sides, ready to
// be swiped or tapped. The words stay out of its way: one compact header line at the top (title,
// play state, engine) with the overview button opposite, and 开始游戏 at the bottom-left, level
// with the dock, where the thumb rests.

/** How the landscape shelf divides the screen; the geometry fit reads the same numbers. */
internal object ShelfLandscapeLayout {
    /** The pulled-out book stands in the middle: as many books show on its left as on its right. */
    const val SHELF_CENTER_X = .5f

    /** How far (design px) the books left of the chosen one step out from behind its cover. */
    const val LEFT_SPREAD = 112f

    /** The fit may grow the scene this far: the books, not the room around them, fill the band. */
    const val MAX_SCALE = 1.3f

    /** The header above the shelf: one title line (29sp) and the play line under it. */
    val TOP = ShelfHeaderMetrics.TOP_PAD + 29.dp + 5.dp + 20.dp + 10.dp

    /** Below the shelf: a breath over the dock. */
    val BOTTOM = 4.dp

    /** The header's measure, so a long title ellipsizes before it reaches the overview button. */
    val HEADER_MAX = 520.dp
}

/** Everything drawn over the landscape shelf: the top wash, the header, the overview button and 开始游戏. */
@Composable
internal fun BoxScope.ShelfLandscapeChrome(
    browse: ShelfBrowseState,
    selected: Game?,
    /** The compact cover strip, opposite 开始游戏 beside the dock; null with a single book. */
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
    // A soft wash down from the top edge, so the header reads over the tops of the spines.
    Box(
        Modifier
            .fillMaxWidth()
            .height(insets.top + 24.dp)
            .background(
                Brush.verticalGradient(
                    0f to (if (dark) Color.Black.copy(alpha = .5f) else Color.White.copy(alpha = .6f)),
                    .7f to (if (dark) Color.Black.copy(alpha = .2f) else Color.White.copy(alpha = .25f)),
                    1f to Color.Transparent,
                ),
            ),
    )
    Row(
        Modifier
            .fillMaxWidth()
            .padding(start = insets.start, end = insets.end, top = insets.headerTop)
            .testTag("shelf-landscape-panel"),
        verticalAlignment = Alignment.Top,
    ) {
        Column(Modifier.weight(1f).widthIn(max = ShelfLandscapeLayout.HEADER_MAX)) {
            ShelfTitleBlock(
                browse,
                selected,
                textColor,
                colors,
                reducedMotion,
                onOpenDetails,
                centered = false,
                modifier = Modifier.widthIn(max = ShelfLandscapeLayout.HEADER_MAX),
                oneLine = true,
            )
        }
        // The caption (filter, section) sits by the overview button instead of above the title.
        if (caption.isNotBlank()) {
            Box(Modifier.padding(end = 12.dp).height(ShelfHeaderMetrics.TITLE_LINE), contentAlignment = Alignment.CenterEnd) {
                ShelfCaption(caption, textColor, centered = false)
            }
        }
        Box(Modifier.height(ShelfHeaderMetrics.TITLE_LINE), contentAlignment = Alignment.Center) {
            ShelfOverviewButton(textColor, dark, onOpenOverview)
        }
    }
    if (showStart) {
        Box(
            Modifier
                .align(Alignment.BottomStart)
                .padding(start = insets.start, bottom = insets.startBottom),
        ) { start() }
        strip?.invoke(
            Modifier
                .align(Alignment.BottomEnd)
                .padding(end = insets.end, bottom = insets.startBottom)
                .width(insets.sideSlot)
                .height(48.dp)
                .wrapContentHeight(Alignment.CenterVertically),
        )
    }
}

/** Where the landscape chrome sits. */
internal data class ShelfLandscapeInsets(
    val start: Dp,
    val end: Dp,
    /** The header's top: under the status bar. */
    val headerTop: Dp,
    /** The shelf band's top (the wash fades out just below it). */
    val top: Dp,
    /** 开始游戏's bottom padding: its centre on the dock's. */
    val startBottom: Dp,
    /** Width between the dock and the page gutter, for the cover strip. */
    val sideSlot: Dp,
)

/** Bottom padding that puts the 48dp 开始游戏 pill's centre on the landscape dock's centre. */
internal fun landscapeStartBottom(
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
