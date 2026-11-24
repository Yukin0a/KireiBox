package com.kireibox.ui.settings

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kireibox.data.Game
import com.kireibox.data.MotionMode
import com.kireibox.data.displayTitle
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiUiState
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.KireiButton
import com.kireibox.ui.common.KireiButtonOptions
import com.kireibox.ui.common.KireiButtonSize
import com.kireibox.ui.common.KireiButtonStyle
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiDialog
import com.kireibox.ui.common.KireiDialogAction
import com.kireibox.ui.common.KireiDialogSpec
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiListGroup
import com.kireibox.ui.common.KireiListRow
import com.kireibox.ui.common.KireiListRowSpec
import com.kireibox.ui.common.KireiRowTone
import com.kireibox.ui.common.KireiRowTrailing
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTextField
import com.kireibox.ui.common.KireiTextFieldOptions
import com.kireibox.ui.common.KireiTileColor
import com.kireibox.ui.common.LocalResolvedMotionMode
import com.kireibox.ui.home.GameCoverArtwork
import com.kireibox.ui.library.reviewTaskGameIds
import kotlin.math.roundToInt

// Fixed NextMoe-first defaults, the two privacy/search switches, accounts and per-game covers.

@Composable
internal fun CoverSettings(
    context: SettingsPageContext,
    scroll: ScrollState,
) {
    val state = context.state
    val colors = context.colors
    val viewModel = context.viewModel
    var sourceOrderOpen by remember { mutableStateOf(false) }
    KireiListGroup(colors, SettingsGroupSpacing, title = "封面") {
        item {
            KireiListRow(
                KireiListRowSpec(
                    title = "封面来源",
                    trailing = KireiRowTrailing.Value(com.kireibox.data.CoverSourcePriority.savedOrder(LocalContext.current).first().label)
                ),
                colors,
                onClick = {
                    sourceOrderOpen = true
                }
            )
        }
        item {
            SettingsToggleRow(
                "模糊成人内容封面",
                state.settings?.nsfwBlurEnabled != false,
                colors,
                subtitle = "按封面图片评级判断，手动选择优先",
                onCheckedChange = viewModel.coverAccount::setNsfwBlurEnabled
            )
        }
    }
    if (sourceOrderOpen) CoverSourceOrderDialog(colors) { sourceOrderOpen = false }
    KireiListGroup(colors, SettingsGroupSpacing) {
        item {
            KireiListRow(
                KireiListRowSpec(title = "封面来源账号", trailing = KireiRowTrailing.Value(coverAccountSummary(state))),
                colors,
                onClick = { viewModel.navigation.openSettingsPage(KireiSettingsPage.COVER_ACCOUNTS) },
            )
        }
    }
    PlaytimeSyncSettings(context)
    CoverManagementGroups(context, scroll)
}

/** 「已登录 n 个」 style summary of the three account-backed sources. */
internal fun coverAccountSummary(state: KireiUiState): String {
    val statuses = CoverAccountSources.mapNotNull { state.coverAccounts[it] }
    val connected = statuses.count { it.connected && !it.needsReauth }
    return when {
        statuses.any { it.needsReauth } -> "需要重新授权"
        connected > 0 -> "$connected 个已登录"
        else -> "未登录"
    }
}

/**
 * Bangumi signs in with a personal token (令牌 everywhere: card, dialog, field): verified, then
 * stored encrypted; without one, search stays anonymous.
 */
@Composable
internal fun BangumiTokenDialog(
    colors: KireiColors,
    viewModel: KireiViewModel,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var token by remember { mutableStateOf("") }
    KireiDialog(
        spec =
            KireiDialogSpec(
                title = "设置 Bangumi 令牌",
                message = "在 Bangumi 官方页面生成个人令牌，验证后加密保存。",
                confirm =
                    KireiDialogAction("验证并保存", {
                        viewModel.coverAccount.setBangumiToken(token.trim())
                        onClose()
                    }, enabled = token.isNotBlank()),
                dismiss = KireiDialogAction("取消", onClose, style = KireiButtonStyle.PLAIN),
            ),
        colors = colors,
        onDismissRequest = onClose,
    ) {
        KireiButton(
            "打开官方令牌页面",
            colors,
            Modifier.padding(bottom = KireiSpacing.xs),
            KireiButtonOptions(style = KireiButtonStyle.TEXT, size = KireiButtonSize.SMALL),
        ) { openKireiLink(context, BANGUMI_TOKEN_URL) { viewModel.navigation.showNotice("无法打开浏览器") } }
        KireiTextField(token, { token = it }, colors, options = KireiTextFieldOptions(label = "个人令牌", placeholder = "粘贴从官方页面生成的令牌", secret = true))
    }
}

private const val BANGUMI_TOKEN_URL = "https://next.bgm.tv/demo/access-token"

private const val COVER_PREVIEW_LIMIT = 5

/**
 * Rows 显示更多 adds per tap. The page is a plain scrolling column and every row decodes its cover
 * thumbnail, so a large library is revealed in bounded pages instead of composing (and decoding)
 * every game at once.
 */
private const val COVER_PAGE_SIZE = 20

/** How many rows of a 封面管理 list are composed: the preview, then whole pages, never past [total]. */
internal fun coverRowsShown(
    requested: Int,
    total: Int,
): Int = requested.coerceIn(minOf(COVER_PREVIEW_LIMIT, total), total)

/** Cover thumbnails lead the 封面管理 rows (3:4, sm radius); the 显示更多 row reserves the same slot. */
internal val SettingsCoverThumbWidth = 36.dp
private val SettingsCoverThumbHeight = 48.dp

/** A game's cover as a list-row leading thumbnail (engine default artwork when it has none). */
@Composable
internal fun SettingsCoverThumbnail(
    game: Game,
    colors: KireiColors,
) {
    GameCoverArtwork(
        game = game,
        modifier = Modifier.size(SettingsCoverThumbWidth, SettingsCoverThumbHeight).border(KireiElevation.strokeWidth, colors.stroke, KireiShapes.sm),
        contentScale = ContentScale.Crop,
        cornerRadius = KireiShapes.Radius.sm,
        role = CoverImageRole.THUMBNAIL,
        showFallbackMetadata = false,
    )
}

/**
 * 封面管理: 待确认封面 (review-first) and 已设置封面, each showing [COVER_PREVIEW_LIMIT] rows and
 * growing by [COVER_PAGE_SIZE] per 显示更多. When the overview card asked for it, the 待确认 group
 * is scrolled up under the top bar once laid out.
 */
@Composable
private fun CoverManagementGroups(
    context: SettingsPageContext,
    scroll: ScrollState,
) {
    val state = context.state
    // Saveable: the expanded lists survive rotation (the settings page owns a SaveableStateProvider).
    var pendingRequested by rememberSaveable { mutableIntStateOf(COVER_PREVIEW_LIMIT) }
    var configuredRequested by rememberSaveable { mutableIntStateOf(COVER_PREVIEW_LIMIT) }
    val coverGroups = CoverSettingsPolicy.groups(state.games)
    // The overview card's "待确认封面" button lands here: covers awaiting review lead the capped list.
    val pendingFirst =
        remember(coverGroups.pending, state.coverQueue, state.coverTaskGameIds) {
            CoverSettingsPolicy.reviewFirst(coverGroups.pending, reviewTaskGameIds(state.coverQueue), state.coverTaskGameIds)
        }
    var pendingTop by remember { mutableFloatStateOf(-1f) }
    RevealPendingCovers(context, scroll, pendingTop, hasPending = pendingFirst.isNotEmpty())
    CoverGameGroup(
        CoverGameGroupSpec(
            title = "待确认封面",
            games = pendingFirst,
            shown = coverRowsShown(pendingRequested, pendingFirst.size),
            empty = KireiListRowSpec("没有待确认的封面", icon = Icons.Rounded.TaskAlt, tile = KireiTileColor.GREEN),
            onShowMore = { pendingRequested = coverRowsShown(pendingRequested, pendingFirst.size) + COVER_PAGE_SIZE },
            onCollapse = { pendingRequested = COVER_PREVIEW_LIMIT },
        ),
        context,
        SettingsGroupSpacing.onGloballyPositioned { pendingTop = it.positionInParent().y },
    )
    CoverGameGroup(
        CoverGameGroupSpec(
            title = "已设置封面",
            games = coverGroups.configured,
            shown = coverRowsShown(configuredRequested, coverGroups.configured.size),
            empty = KireiListRowSpec("还没有已设置的封面", icon = Icons.Rounded.Image, tile = KireiTileColor.GRAY),
            onShowMore = { configuredRequested = coverRowsShown(configuredRequested, coverGroups.configured.size) + COVER_PAGE_SIZE },
            onCollapse = { configuredRequested = COVER_PREVIEW_LIMIT },
        ),
        context,
        SettingsGroupSpacing,
    )
}

/** Scrolls the 待确认封面 group (at [groupTop] in the page column) up under the top bar, once. */
@Composable
private fun RevealPendingCovers(
    context: SettingsPageContext,
    scroll: ScrollState,
    groupTop: Float,
    hasPending: Boolean,
) {
    val reveal = context.reveal
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    LaunchedEffect(reveal.pendingCovers, groupTop >= 0f) {
        if (!reveal.pendingCovers || groupTop < 0f) return@LaunchedEffect
        withFrameNanos { }
        if (hasPending) {
            val target = groupTop.roundToInt().coerceAtMost(scroll.maxValue)
            if (reducedMotion) scroll.scrollTo(target) else scroll.animateScrollTo(target)
        }
        reveal.consumePendingCovers()
    }
}

/** One 封面管理 list: the first [shown] of [games] and the 显示更多 / 收起列表 row, or the [empty] row while it has no games. */
private data class CoverGameGroupSpec(
    val title: String,
    val games: List<Game>,
    val shown: Int,
    val empty: KireiListRowSpec,
    val onShowMore: () -> Unit,
    val onCollapse: () -> Unit,
) {
    val total: Int get() = games.size
}

@Composable
private fun CoverGameGroup(
    spec: CoverGameGroupSpec,
    context: SettingsPageContext,
    modifier: Modifier,
) {
    val colors = context.colors
    KireiListGroup(colors, modifier, title = spec.title) {
        if (spec.total == 0) item(key = "cover-list-empty") { KireiListRow(spec.empty, colors) }
        spec.games.take(spec.shown).forEach { game ->
            item(key = game.id) { CoverGameRow(game, context.state, colors) { context.viewModel.coverPicker.openCoverSearch(game) } }
        }
        if (spec.total > COVER_PREVIEW_LIMIT) {
            val more = spec.shown < spec.total
            item(key = "cover-list-toggle") {
                KireiListRow(
                    KireiListRowSpec(
                        title = if (more) "显示更多（还有 ${spec.total - spec.shown} 个）" else "收起列表",
                        tone = KireiRowTone.ACTION,
                        reserveIconSpace = true,
                        tileSize = SettingsCoverThumbWidth,
                        trailing = KireiRowTrailing.Glyph(if (more) Icons.Rounded.ExpandMore else Icons.Rounded.ExpandLess),
                    ),
                    colors,
                    onClick = if (more) spec.onShowMore else spec.onCollapse,
                )
            }
        }
    }
}

@Composable
private fun CoverGameRow(
    game: Game,
    state: KireiUiState,
    colors: KireiColors,
    onClick: () -> Unit,
) {
    KireiListRow(
        KireiListRowSpec(
            title = game.displayTitle,
            subtitle = coverBindingStatus(game, state),
            leading = { SettingsCoverThumbnail(game, colors) },
            tileSize = SettingsCoverThumbWidth,
            trailing = KireiRowTrailing.Chevron,
            subtitleMaxLines = 1,
        ),
        colors,
        onClick = onClick,
    )
}

private fun coverBindingStatus(
    game: Game,
    state: KireiUiState,
): String =
    when {
        game.id in state.coverTaskGameIds -> "正在后台匹配…"
        game.vndbBindingMode == "REVIEW" -> "待确认 · 最高匹配 ${game.vndbMatchScore.toInt()}%"
        game.vndbBindingMode == "RETRY" -> "匹配失败 · 点按重试"
        game.vndbBindingMode == "AUTO" -> "已自动匹配 ${game.vndbMatchScore.toInt()}%"
        game.vndbBindingMode == "MANUAL" -> "已手动选择"
        game.vndbBindingMode == "DISABLED" -> "使用引擎默认封面"
        else -> "尚未匹配"
    }

@Composable
private fun CoverSourceOrderDialog(
    colors: KireiColors,
    onClose: () -> Unit
) {
    val androidContext = LocalContext.current
    var order by remember { mutableStateOf(com.kireibox.data.CoverSourcePriority.savedOrder(androidContext)) }
    KireiDialog(
        KireiDialogSpec(
            title = "封面来源排序",
            message = "点按来源上移一位，优先使用排在前面的来源。",
            confirm = KireiDialogAction("完成", onClose)
        ),
        colors,
        onClose
    ) {
        order.forEachIndexed { index, source ->
            KireiListRow(
                KireiListRowSpec(
                    title = "${index + 1}. ${source.label}",
                    trailing = if (index > 0) KireiRowTrailing.Glyph(Icons.Rounded.ExpandLess) else KireiRowTrailing.Value("优先", chevron = false)
                ),
                colors,
                onClick = {
                    if (index > 0) {
                        order =
                            order.toMutableList().apply {
                                removeAt(index)
                                add(index - 1, source)
                            }
                        com.kireibox.data.CoverSourcePriority.saveOrder(androidContext, order)
                    }
                }
            )
        }
    }
}
