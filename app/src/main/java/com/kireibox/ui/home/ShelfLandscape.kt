package com.kireibox.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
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

// 书架首页的横屏版式：一本书是主角，文字是它的说明。
//
// The shelf sits right of centre and is drawn as large as the height allows, so the pulled-out
// book is the one thing the eye lands on. Left of it, on the same horizontal axis as the book's
// cover, a left-aligned editorial block: the caption, the title a size up, the play line and the
// one 开始游戏 button. Nothing else: the shelf already shows the neighbouring books, so the
// portrait filmstrip is left out.

/** How the landscape shelf divides the width; the geometry fit reads the same numbers. */
internal object ShelfLandscapeLayout {
    /** Share of the width the text block takes; the shelf is centred in the rest. */
    const val PANEL_FRACTION = .42f

    /**
     * Where the pulled-out book stands, as a share of the width: just right of the text block, not
     * in the middle of what is left, so title and book read together and the books stacked to its
     * right stay clear of the overview button.
     */
    const val SHELF_CENTER_X = .63f

    /** The fit may grow the scene this far: the book, not the room around it, fills the height. */
    const val MAX_SCALE = 1.4f

    /** Above the shelf: the overview button's row. Below: a breath over the dock. */
    val TOP = ShelfHeaderMetrics.TOP_PAD + 30.dp
    val BOTTOM = 6.dp

    /** The text block's own measure: a title wider than this wraps rather than running into the shelf. */
    val TEXT_MAX = 340.dp
}

/** Everything drawn over the landscape shelf: the wash, the text block and the overview button. */
@Composable
internal fun BoxScope.ShelfLandscapeChrome(
    browse: ShelfBrowseState,
    selected: Game?,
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
    // A soft wash behind the text, so spines passing under it never fight the title.
    Box(
        Modifier
            .fillMaxHeight()
            .width(insets.panelWidth + 64.dp)
            .background(
                Brush.horizontalGradient(
                    0f to (if (dark) Color.Black.copy(alpha = .5f) else Color.White.copy(alpha = .6f)),
                    .62f to (if (dark) Color.Black.copy(alpha = .28f) else Color.White.copy(alpha = .32f)),
                    1f to Color.Transparent,
                ),
            ),
    )
    // Centred on the shelf's band (between the overview row and the dock), which is where the
    // book's cover sits, so title and book read as one line across the screen.
    Column(
        Modifier
            .fillMaxHeight()
            .width(insets.panelWidth)
            .padding(start = insets.start, end = 20.dp, top = insets.top, bottom = insets.bottom)
            .testTag("shelf-landscape-panel"),
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Center,
        horizontalAlignment = Alignment.Start,
    ) {
        Column(Modifier.fillMaxWidth().padding(end = 0.dp)) {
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
                // The pill's own shadow needs a few dp; it starts flush with the title's left edge.
                Box(Modifier.offset(x = (-2).dp)) { start() }
            }
        }
    }
    ShelfOverviewButton(
        textColor,
        dark,
        onOpenOverview,
        Modifier
            .align(Alignment.TopEnd)
            .padding(end = insets.end, top = insets.overviewTop),
    )
}

/** Where the landscape chrome sits: the text block's width and the page's insets. */
internal data class ShelfLandscapeInsets(
    val panelWidth: Dp,
    val start: Dp,
    val end: Dp,
    /** Top and bottom of the shelf's band (the text block centres in it). */
    val top: Dp,
    val bottom: Dp,
    val overviewTop: Dp,
)
