package com.kireibox.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Update
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import com.kireibox.data.UpdateUiState
import com.kireibox.ui.KireiBackPolicy
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiRowTone
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.home.HomeOrientation
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Settings root: large title, overview card, then the bento board of categories (SettingsBento.kt).
// Every category tile has its own hue (spec §2.3), so no two tiles on the root look alike.

@Composable
internal fun SettingsRootPage(context: SettingsPageContext) {
    val state = context.state
    val colors = context.colors
    val viewModel = context.viewModel
    val adaptiveMetrics = context.adaptiveMetrics
    val categoryPages =
        remember {
            listOf(
                KireiSettingsPage.APPEARANCE,
                KireiSettingsPage.COVERS,
                KireiSettingsPage.ENGINES,
                KireiSettingsPage.LIBRARY,
                KireiSettingsPage.ABOUT,
            )
        }
    val categoryFocusRequesters = remember { categoryPages.associateWith { FocusRequester() } }
    var lastFocusedCategory by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        lastFocusedCategory
            ?.let { saved -> categoryPages.firstOrNull { it.name == saved } }
            ?.let { categoryFocusRequesters[it] }
            ?.requestFocus()
    }
    val openCategory: (KireiSettingsPage) -> Unit = { page ->
        lastFocusedCategory = page.name
        // A second-level page (来源账号) opened from here is a shortcut: back returns to this root.
        if (KireiBackPolicy.settingsParent(page) == KireiSettingsPage.ROOT) viewModel.navigation.openSettingsPage(page) else viewModel.navigation.openSettingsShortcut(page)
    }
    val rows = SettingsCategoryRowContext(colors, categoryFocusRequesters, adaptiveMetrics.orientation, openCategory)
    val scroll = rememberScrollState()
    SettingsPageScaffold(SettingsHeaderSpec(settingsPageTitle(KireiSettingsPage.ROOT)), context, scroll) {
        SettingsOverviewCard(
            state,
            colors,
            compact = adaptiveMetrics.orientation == HomeOrientation.LANDSCAPE,
            SettingsOverviewActions(
                onOpenPendingCovers = {
                    context.reveal.requestPendingCovers()
                    openCategory(KireiSettingsPage.COVERS)
                },
                onOpenPlayTime = context.openPlayTimeOverview,
                onOpenSync = { openCategory(KireiSettingsPage.COVERS) },
            ),
        )
        Spacer(Modifier.height(KireiSpacing.groupGap))
        // 外观 / 封面 / 引擎 / 目录与权限 / 关于 / 检查更新 as a bento board (SettingsBento.kt).
        SettingsBentoBoard(state, viewModel, rows)
    }
}

/**
 * 检查更新 command row shared by the root and the About page: ACTION tone like every command that
 * runs at once (清除无结果记录, 检查访问权限). [subtitle] is the current version on the root and the
 * last check on 关于, whose header already shows the version. There is no 「新版本」 badge: an
 * available, downloading or ready release always raises the modal update prompt, and dismissing it
 * (稍后) ignores that release, so a badge on this row could never be seen.
 */
internal fun updateRowSpec(
    update: UpdateUiState,
    tile: KireiTileColor,
    subtitle: String,
): KireiListRowSpec =
    KireiListRowSpec(
        title = "检查更新",
        subtitle = subtitle,
        icon = Icons.Rounded.Update,
        tile = tile,
        tone = KireiRowTone.ACTION,
        trailing = if (update is UpdateUiState.Checking) KireiRowTrailing.Value("正在检查…", chevron = false) else KireiRowTrailing.None,
    )

/** 关于's 检查更新 subtitle: when the last check ran (the stored automatic or manual check time). */
internal fun lastUpdateCheckLabel(checkedAtMillis: Long?): String =
    if (checkedAtMillis == null || checkedAtMillis <= 0L) {
        "尚未检查过更新"
    } else {
        "上次检查：${SimpleDateFormat("M月d日 HH:mm", Locale.CHINA).format(Date(checkedAtMillis))}"
    }

/** What the overview card can open: 待确认封面, 游玩记录 and the sync section of 封面. */
internal data class SettingsOverviewActions(
    val onOpenPendingCovers: () -> Unit,
    val onOpenPlayTime: () -> Unit = {},
    val onOpenSync: () -> Unit = {},
)

/** A root category row: tile, title, subtitle and either the current value, a badge or a chevron. */
internal data class SettingsCategoryRowSpec(
    val icon: ImageVector,
    val title: String,
    val subtitle: String?,
    val tile: KireiTileColor,
    val badgeCount: Int = 0,
    val value: String? = null,
)

/** What every root category row shares: palette, focus restoration, row metrics and navigation. */
internal data class SettingsCategoryRowContext(
    val colors: KireiColors,
    val focusRequesters: Map<KireiSettingsPage, FocusRequester>,
    val orientation: HomeOrientation,
    val open: (KireiSettingsPage) -> Unit,
)

@Composable
internal fun SettingsCategoryRow(
    page: KireiSettingsPage,
    spec: SettingsCategoryRowSpec,
    context: SettingsCategoryRowContext,
) {
    val trailing =
        when {
            spec.badgeCount > 0 -> KireiRowTrailing.Badge(spec.badgeCount)
            spec.value != null -> KireiRowTrailing.Value(spec.value)
            else -> KireiRowTrailing.Chevron
        }
    KireiListRow(
        spec =
            KireiListRowSpec(title = spec.title, subtitle = spec.subtitle, icon = spec.icon, tile = spec.tile, trailing = trailing)
                .withCategoryMetrics(resolveSettingsCategoryRowMetrics(context.orientation)),
        colors = context.colors,
        modifier = Modifier.focusRequester(context.focusRequesters.getValue(page)),
        onClick = { context.open(page) },
    )
}
