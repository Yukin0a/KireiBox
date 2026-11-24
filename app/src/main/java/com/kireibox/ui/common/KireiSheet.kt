package com.kireibox.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Layout options of a [KireiSheet]. [expanded] sheets peek at 88% of the window and give the content
 * the remaining height; otherwise the sheet peeks at its content's height, at most [maxContentHeight]
 * of content. Either way it can be pulled up into a full page. Disable [scrollable] when the content
 * owns its own lazy list. A [grouped] sheet holds grouped list cards: in light mode it takes the
 * grouped page background, so the white cards stand off it the way they do on a settings page (dark
 * keeps surfaceOverlay).
 */
internal data class KireiSheetSpec(
    val title: String? = null,
    val expanded: Boolean = false,
    val scrollable: Boolean = true,
    val maxContentHeight: Dp = 560.dp,
    val grouped: Boolean = false,
)

internal object KireiSheetDefaults {
    val HandleWidth = 36.dp
    val HandleHeight = 5.dp
    const val EXPANDED_HEIGHT_FRACTION = .88f

    /** A content-height sheet peeks at no more than this share of the window. */
    const val CONTENT_HEIGHT_FRACTION = .9f

    /** Handle/title bar above the content and the gap under it, added to [KireiSheetSpec.maxContentHeight]. */
    val ChromeHeight = 80.dp
}

/**
 * The one bottom-sheet look (spec §5/§8) on [KireiExpandingSheet]: surfaceOverlay container with xl
 * top corners, 36×5 tertiary handle, scrim-token backdrop and a centered headlineMedium title; pulled
 * up it becomes a full page with a back button. The content clears the navigation bar (and the
 * keyboard) here, inside its scroll, so it scrolls under the clear gesture bar.
 */
@Composable
internal fun KireiSheet(
    colors: KireiColors,
    onDismiss: () -> Unit,
    spec: KireiSheetSpec = KireiSheetSpec(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val sheetColor = if (spec.grouped && !colors.isDark) colors.background else colors.surfaceOverlay
    KireiExpandingSheet(
        title = spec.title,
        colors = colors,
        onDismiss = onDismiss,
        containerColor = sheetColor,
        peekFraction = if (spec.expanded) KireiSheetDefaults.EXPANDED_HEIGHT_FRACTION else KireiSheetDefaults.CONTENT_HEIGHT_FRACTION,
        maxPeekHeight = if (spec.expanded) Dp.Infinity else spec.maxContentHeight + KireiSheetDefaults.ChromeHeight,
    ) {
        // An expanded sheet's content fills the sheet; otherwise it wraps and the sheet peeks at it.
        Column(
            Modifier.fillMaxWidth()
                .weight(1f, fill = spec.expanded)
                .imePadding()
                .then(if (spec.scrollable) Modifier.verticalScroll(rememberScrollState()) else Modifier),
        ) {
            if (spec.scrollable) {
                content()
                Spacer(Modifier.padding(bottom = KireiSpacing.md).navigationBarsPadding())
            } else {
                Column(Modifier.fillMaxWidth().weight(1f, fill = spec.expanded), content = content)
                Spacer(Modifier.padding(bottom = KireiSpacing.md).navigationBarsPadding())
            }
        }
    }
}
