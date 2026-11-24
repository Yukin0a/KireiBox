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
 * Layout options of a [KireiSheet]. Every sheet peeks at its content's height, at most half the
 * window ([ExpandingSheetStops.HALF]), and can be pulled up into a full page; an [expanded] sheet's
 * content fills that page (a long action list), otherwise it wraps. [maxContentHeight] is kept for
 * callers and no longer caps the peek. Disable [scrollable] when the content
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
