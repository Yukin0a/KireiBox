package com.kireibox.ui.library
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.DesktopWindows
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Remove
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.GamePlayState
import com.kireibox.data.YukiSettingsStore
import com.kireibox.data.displayTitle
import com.kireibox.data.playState
import com.kireibox.ui.common.AppleTypography
import com.kireibox.ui.common.CoverDecodePolicy
import com.kireibox.ui.common.CoverImageRole
import com.kireibox.ui.common.GlassIconButton
import com.kireibox.ui.common.KireiBadge
import com.kireibox.ui.common.KireiBadgeTone
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiElevation
import com.kireibox.ui.common.KireiMenu
import com.kireibox.ui.common.KireiMenuItem
import com.kireibox.ui.common.KireiMenuItemSpec
import com.kireibox.ui.common.KireiPressPoint
import com.kireibox.ui.common.KireiShapes
import com.kireibox.ui.common.KireiSkeleton
import com.kireibox.ui.common.KireiSpacing
import com.kireibox.ui.common.KireiTokens
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.common.PlayStateGlyph
import com.kireibox.ui.common.kireiApplyTilt
import com.kireibox.ui.common.kireiDrawPressGlint
import com.kireibox.ui.common.kireiE2Shadow
import com.kireibox.ui.common.kireiPressScale
import com.kireibox.ui.common.kireiShadow
import com.kireibox.ui.common.kireiTrackPress
import com.kireibox.ui.common.onDanger
import com.kireibox.ui.common.rememberCover
import com.kireibox.ui.common.rememberPressProgress
import com.kireibox.ui.home.engineCoverColors
import com.kireibox.ui.interaction.KireiPeekAction
import com.kireibox.ui.interaction.KireiPeekRequest
import com.kireibox.ui.interaction.LocalKireiPeek
import com.kireibox.ui.interaction.kireiPeekGesture
import com.kireibox.ui.settings.choiceLabel
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.delay

// Library sort menu and the game card.

/**
 * Library sort trigger plus its KireiMenu: a 48dp glass icon button like its neighbours, the same in
 * the browse header and in edit mode. The menu marks the current choice with a check.
 */
@Composable
internal fun LibraryEditSortMenu(
    value: String,
    colors: KireiColors,
    onChange: (String) -> Unit,
    haze: HazeState? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    val selected = value.ifBlank { "recent" }
    Box {
        GlassIconButton(Icons.AutoMirrored.Rounded.Sort, "排序：${choiceLabel(selected)}", colors, haze, onClick = { expanded = true }, opaqueFill = true)
        KireiMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            colors = colors,
            modifier = Modifier.widthIn(min = 180.dp),
        ) {
            listOf("recent", "newest", "name", YukiSettingsStore.SORT_MANUAL).forEach { option ->
                KireiMenuItem(KireiMenuItemSpec(choiceLabel(option), selected = selected == option), colors) {
                    expanded = false
                    onChange(option)
                }
            }
        }
    }
}

/** Engine glyph of a filter chip and of the no-cover fallback. */
internal fun libraryEngineIcon(engine: EngineType?): ImageVector =
    when (engine) {
        EngineType.KIRIKIRI -> EngineIcons.Kirikiri
        EngineType.ONS -> EngineIcons.Ons
        EngineType.TYRANO -> EngineIcons.Tyrano
        EngineType.ARTEMIS -> EngineIcons.Artemis
        EngineType.SIGLUS -> EngineIcons.Siglus
        EngineType.REALLIVE -> EngineIcons.RealLive
        EngineType.AVG32 -> EngineIcons.Avg32
        EngineType.UK2 -> EngineIcons.Uk2
        EngineType.FVP -> EngineIcons.Fvp
        EngineType.ANDROID_APP -> Icons.Rounded.Android
        EngineType.WINDOWS -> Icons.Rounded.DesktopWindows
        else -> Icons.Rounded.Gamepad
    }

@Suppress("LongParameterList", "LongMethod", "CyclomaticComplexMethod") // edit, reorder, tilt and peek all live on the one card
@Composable
@OptIn(ExperimentalFoundationApi::class)
internal fun GameCard(
    game: Game,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    editMode: Boolean,
    removing: Boolean,
    reducedMotion: Boolean,
    compact: Boolean,
    /** Width of the card at the grid's column count: corner radius and text density follow it. */
    cardWidthDp: Float = 0f,
    onOpen: () -> Unit,
    customOrderPosition: Int?,
    customSelectionActive: Boolean,
    onLongClick: () -> Unit,
    onEditClick: () -> Unit,
    onRemove: () -> Unit,
    /** 按住浮起 actions; null keeps the old long-press (edit mode). */
    peekActions: (() -> List<KireiPeekAction>)? = null,
) {
    val peek = LocalKireiPeek.current
    val usePeek = peek != null && peekActions != null && !editMode
    var coverBounds by remember { mutableStateOf(Rect.Zero) }
    val interaction = remember { MutableInteractionSource() }
    val press = rememberPressProgress(interaction)
    // The pressed card leans toward the finger and catches a glint of light there.
    val pressPoint = remember { KireiPressPoint() }
    val tilt = !editMode && !reducedMotion
    // Read in the layer scope below: the jiggle never recomposes the card. Reduced motion: no jiggle.
    val jiggle =
        if (editMode && !reducedMotion) {
            rememberInfiniteTransition(label = "libraryEdit").animateFloat(
                initialValue = -EDIT_JIGGLE_DEGREES,
                targetValue = EDIT_JIGGLE_DEGREES,
                animationSpec = infiniteRepeatable(tween(125), RepeatMode.Reverse),
                label = "cardJiggle"
            )
        } else {
            null
        }
    val removeProgress by animateFloatAsState(
        targetValue = if (removing) 0f else 1f,
        animationSpec = tween(if (reducedMotion) 120 else 180),
        label = "cardRemoval"
    )
    val engineLabel = libraryCardEngineLabel(game.engine)
    val nsfwBlurred = game.nsfw && LocalNsfwBlurEnabled.current
    val density = LibraryCardLayoutPolicy.density(cardWidthDp, compact)
    // Small type and badges from three columns on; the shape keeps its proportions at any width.
    val small = density != LibraryCardDensity.REGULAR
    val coverShape = remember(cardWidthDp) { RoundedCornerShape(LibraryCardLayoutPolicy.coverRadiusDp(cardWidthDp).dp) }
    Column(
        modifier.fillMaxWidth()
            .graphicsLayer {
                val scale = kireiPressScale(press) * (REMOVE_MIN_SCALE + (1f - REMOVE_MIN_SCALE) * removeProgress)
                rotationZ = jiggle?.value ?: 0f
                // While this card is lifted into the peek, a faint ghost stays on the shelf.
                val lifted = peek?.request?.game?.id == game.id
                alpha = removeProgress * (if (lifted) .18f else 1f)
                scaleX = scale
                scaleY = scale
            }
            .then(if (tilt) Modifier.kireiTrackPress(pressPoint) else Modifier)
            .kireiPeekGesture(
                enabled = usePeek,
                onLift = { peek?.start(KireiPeekRequest(game, coverBounds, peekActions?.invoke().orEmpty())) },
                onMove = { peek?.move(it) },
                onRelease = { peek?.release(it) },
            )
            .combinedClickable(
                interactionSource = interaction,
                indication = null,
                role = Role.Button,
                onClick = {
                    if (!editMode) {
                        onOpen()
                    } else if (customSelectionActive) {
                        onEditClick()
                    }
                },
                onLongClick = if (usePeek) null else onLongClick,
            )
    ) {
        Box(
            Modifier.fillMaxWidth()
                .aspectRatio(LibraryCardLayoutPolicy.coverAspectRatio(compact))
                .onGloballyPositioned { coverBounds = it.boundsInRoot() }
                .graphicsLayer { if (tilt) kireiApplyTilt(pressPoint, press) }
                .libraryCoverFrame(coverShape, colors)
                .drawWithContent {
                    drawContent()
                    if (tilt) kireiDrawPressGlint(pressPoint, press)
                }
        ) {
            LibraryCardCover(
                game = game,
                colors = colors,
                role = CoverImageRole.LIBRARY_CARD,
                blurred = nsfwBlurred,
                modifier = Modifier.fillMaxSize(),
            )
            Row(
                Modifier.align(Alignment.TopStart).padding(if (small) KireiSpacing.xs else KireiSpacing.sm),
                horizontalArrangement = Arrangement.spacedBy(KireiSpacing.xxs),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editMode && customOrderPosition != null) {
                    KireiBadge(customOrderPosition.toString(), colors, tone = KireiBadgeTone.ACCENT)
                }
                if (game.favorite) LibraryCoverBadge(Icons.Rounded.Favorite, "已收藏", small)
                // Only 已通关 earns a mark on the art; the line under the title carries all three.
                if (game.playState == GamePlayState.CLEARED) LibraryCoverBadge(Icons.Rounded.TaskAlt, "已通关", small)
                if (nsfwBlurred) LibraryCoverBadge(Icons.Rounded.VisibilityOff, "已模糊", small)
            }
            if (editMode) LibraryRemoveButton(colors, small, Modifier.align(Alignment.TopEnd), onRemove)
        }
        Text(
            game.displayTitle,
            color = colors.text,
            maxLines = LibraryCardLayoutPolicy.titleMaxLines(compact),
            overflow = TextOverflow.Ellipsis,
            style = if (small) CompactCardTitleStyle else CardTitleStyle,
            modifier = Modifier.padding(top = (if (small) LibraryCardLayoutPolicy.MIN_TITLE_GAP_DP else LibraryCardLayoutPolicy.titleGapDp(compact)).dp),
        )
        // Four columns and more: the title alone; a play line that narrow is only an ellipsis.
        if (density != LibraryCardDensity.MINI) {
            val now = remember { System.currentTimeMillis() }
            val state = game.playState
            val stateLine =
                when (state) {
                    GamePlayState.PLAYING -> LibraryLastPlayedLabel.of(game.lastPlayedAt, now)
                    else -> state.label
                }
            Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayStateGlyph(state, colors, size = if (small) 9.dp else 10.dp)
                Spacer(Modifier.width(5.dp))
                Text(
                    "$engineLabel · $stateLine",
                    color = colors.secondary,
                    style = if (small) AppleTypography.labelMedium else AppleTypography.labelLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** The card's cover art (bitmap, skeleton or the poster fallback) for other surfaces: the peek, the quick launcher. */
@Composable
internal fun LibraryCoverArt(
    game: Game,
    colors: KireiColors,
    modifier: Modifier = Modifier,
    role: CoverImageRole = CoverImageRole.LIBRARY_CARD,
) {
    LibraryCardCover(game, colors, role, blurred = game.nsfw && LocalNsfwBlurEnabled.current, modifier = modifier)
}

/**
 * The cover: the decoded bitmap, a skeleton while it decodes, and the engine fallback for a game
 * without a (decodable) cover. A cover that never arrives falls back after [COVER_SKELETON_LIMIT_MS]
 * instead of shimmering forever.
 */
@Composable
private fun LibraryCardCover(
    game: Game,
    colors: KireiColors,
    role: CoverImageRole,
    blurred: Boolean,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val bitmap =
            rememberCover(
                uri = game.coverUri,
                role = role,
                componentWidthPx = with(density) { maxWidth.roundToPx() },
                componentHeightPx = with(density) { maxHeight.roundToPx() },
                blurred = blurred,
            )
        val hasCover = !game.coverUri.isNullOrBlank()
        var gaveUp by remember(game.coverUri) { mutableStateOf(false) }
        if (bitmap == null && hasCover && !gaveUp) {
            LaunchedEffect(game.coverUri) {
                delay(COVER_SKELETON_LIMIT_MS)
                gaveUp = true
            }
        }
        when {
            bitmap != null ->
                Image(
                    bitmap = bitmap,
                    contentDescription = null,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                    filterQuality = CoverDecodePolicy.filterQuality(role),
                )
            hasCover && !gaveUp -> KireiSkeleton(colors, Modifier.fillMaxSize(), RectangleShape)
            else -> LibraryCoverFallback(game.engine, game.title, Modifier.fillMaxSize())
        }
    }
}

/**
 * No cover: a little poster made from what we know. The engine's gradient, a soft light from the
 * top corner, the engine glyph large and cropped by the edge as a watermark, and the title's first
 * character set big like a book spine initial. The engine name stays on the card's meta line.
 */
@Composable
private fun LibraryCoverFallback(
    engine: EngineType?,
    title: String?,
    modifier: Modifier,
) {
    val (start, end) = remember(engine) { engineCoverColors(engine) }
    val initial = remember(title) { title?.trim()?.firstOrNull { !it.isWhitespace() }?.uppercase().orEmpty() }
    BoxWithConstraints(
        modifier.drawBehind {
            drawRect(Brush.linearGradient(listOf(start, end), start = Offset.Zero, end = Offset(size.width, size.height)))
            drawRect(
                Brush.radialGradient(
                    listOf(KireiTokens.OnImage.ink.copy(alpha = .28f), KireiTokens.OnImage.ink.copy(alpha = 0f)),
                    center = Offset(size.width * .15f, 0f),
                    radius = size.maxDimension * .8f,
                ),
            )
            // Hairline rings echo a record / spotlight: quiet texture instead of a flat fill.
            val ring = KireiTokens.OnImage.ink.copy(alpha = .07f)
            val center = Offset(size.width * 1.05f, size.height * 1.02f)
            for (i in 1..4) {
                drawCircle(ring, radius = size.minDimension * (.32f * i), center = center, style = Stroke(width = 1.2.dp.toPx()))
            }
        },
    ) {
        val glyphSize = maxWidth * .72f
        Icon(
            libraryEngineIcon(engine),
            contentDescription = null,
            tint = KireiTokens.OnImage.ink.copy(alpha = .16f),
            modifier =
                Modifier.size(glyphSize).align(Alignment.BottomEnd).graphicsLayer {
                    translationX = glyphSize.toPx() * .22f
                    translationY = glyphSize.toPx() * .14f
                    rotationZ = -12f
                },
        )
        if (initial.isNotEmpty()) {
            val fontSize = with(LocalDensity.current) { (maxWidth * .42f).toSp() }
            Text(
                initial,
                color = KireiTokens.OnImage.ink.copy(alpha = .92f),
                style = AppleTypography.headlineLarge.copy(fontSize = fontSize, lineHeight = fontSize, fontWeight = FontWeight.Black),
                maxLines = 1,
                modifier = Modifier.align(Alignment.TopStart).padding(start = maxWidth * .1f, top = maxWidth * .08f),
            )
        } else {
            Icon(
                libraryEngineIcon(engine),
                contentDescription = null,
                tint = KireiTokens.OnImage.ink.copy(alpha = FALLBACK_GLYPH_ALPHA),
                modifier = Modifier.size(FALLBACK_GLYPH_SIZE).align(Alignment.Center),
            )
        }
    }
}

/**
 * Small glass badge on the cover (favourite, NSFW-blurred): a light scrim with a hairline and white
 * ink, ≥ 3:1 over any cover (WCAG 1.4.11); a page-colored glass with an accent heart was ~2.2:1.
 */
@Composable
private fun LibraryCoverBadge(
    icon: ImageVector,
    description: String,
    compact: Boolean,
) {
    Box(
        Modifier.size(if (compact) COMPACT_BADGE_SIZE else BADGE_SIZE)
            .background(KireiTokens.OnImage.labelScrim.copy(alpha = BADGE_SCRIM_ALPHA), KireiShapes.full)
            .border(KireiElevation.strokeWidth, KireiTokens.OnImage.ink.copy(alpha = BADGE_STROKE_ALPHA), KireiShapes.full),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, tint = KireiTokens.OnImage.ink, modifier = Modifier.size(if (compact) COMPACT_BADGE_GLYPH else BADGE_GLYPH))
    }
}

/** Edit-mode 移出游戏库: a 28dp danger disc inside a 48dp touch target in the cover corner. */
@Composable
private fun LibraryRemoveButton(
    colors: KireiColors,
    compact: Boolean,
    modifier: Modifier,
    onRemove: () -> Unit,
) {
    Box(modifier.size(REMOVE_TOUCH_SIZE).clickable(role = Role.Button, onClick = onRemove), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(if (compact) COMPACT_REMOVE_SIZE else REMOVE_SIZE)
                .kireiShadow(KireiElevation.controlShadow, KireiShapes.full, KireiElevation.e2ShadowAlpha(colors.isDark))
                .background(colors.danger, KireiShapes.full),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.Remove, "移出游戏库", tint = colors.onDanger, modifier = Modifier.size(if (compact) COMPACT_REMOVE_GLYPH else REMOVE_GLYPH))
        }
    }
}

/**
 * Library cover frame (plan P4): lg-rounded cover with the e2 lift and a hairline edge, so a
 * pale cover still separates from the light page instead of melting into it.
 */
private fun Modifier.libraryCoverFrame(
    shape: Shape,
    colors: KireiColors,
): Modifier = kireiE2Shadow(shape, colors.isDark).clip(shape).border(KireiElevation.strokeWidth, colors.stroke, shape)

/** Edit-mode wobble: just enough to read as "movable"; the card scales to [REMOVE_MIN_SCALE] while it is removed. */
private const val EDIT_JIGGLE_DEGREES = .45f
private const val REMOVE_MIN_SCALE = .92f
private const val COVER_SKELETON_LIMIT_MS = 4_000L
private const val FALLBACK_GLYPH_ALPHA = .6f
private const val BADGE_SCRIM_ALPHA = .44f
private const val BADGE_STROKE_ALPHA = .28f
private val FALLBACK_GLYPH_SIZE = 40.dp
private val BADGE_SIZE = 24.dp
private val COMPACT_BADGE_SIZE = 20.dp
private val BADGE_GLYPH = 14.dp
private val COMPACT_BADGE_GLYPH = 12.dp
private val REMOVE_TOUCH_SIZE = 48.dp
private val REMOVE_SIZE = 28.dp
private val COMPACT_REMOVE_SIZE = 24.dp
private val REMOVE_GLYPH = 18.dp
private val COMPACT_REMOVE_GLYPH = 16.dp

/**
 * Card titles use whole line boxes (no first/last-line trim): Latin and CJK fonts have different
 * ascent/descent, and trimming made a one-line "Riddle Joker" shorter than "千恋＊万花", so the
 * meta lines of neighbouring cards sat at different heights.
 */
private val UntrimmedLines = LineHeightStyle(alignment = LineHeightStyle.Alignment.Center, trim = LineHeightStyle.Trim.None)
private val CardTitleStyle = AppleTypography.bodyMedium.copy(lineHeightStyle = UntrimmedLines)
private val CompactCardTitleStyle = AppleTypography.labelLarge.copy(lineHeightStyle = UntrimmedLines)
