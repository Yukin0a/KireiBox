package com.kireibox.ui.home

import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.kireibox.data.Game
import com.kireibox.data.MotionMode
import com.kireibox.ui.common.HeroCoverPrefetch
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.LocalResolvedMotionMode
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Spotlight pager of the components home: one full-width page per game, auto-advancing.

@Composable
internal fun HomeSpotlight(
    pages: List<Game>,
    colors: KireiColors,
    modifier: Modifier,
    onOpen: (Game) -> Unit,
    onLaunch: (Game) -> Unit,
    initialPage: Int = 0,
    onPageChanged: (Int) -> Unit = {},
) {
    val lifecycleOwner = LocalLifecycleOwner.current
    var isResumed by remember(lifecycleOwner) {
        mutableStateOf(lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
    }
    DisposableEffect(lifecycleOwner) {
        val observer =
            LifecycleEventObserver { _, _ ->
                isResumed = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val configuration = LocalConfiguration.current
    val density = LocalDensity.current
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }
    var isVisible by remember { mutableStateOf(true) }
    val reducedMotion = LocalResolvedMotionMode.current == MotionMode.REDUCED
    val scope = rememberCoroutineScope()
    val virtualPageCount = SpotlightCircularCarouselPolicy.virtualPageCount(pages.size)
    val pagerState =
        rememberPagerState(
            initialPage = SpotlightCircularCarouselPolicy.startVirtualPage(pages.size, initialPage),
        ) { virtualPageCount }
    val userDragActive by pagerState.interactionSource.collectIsDraggedAsState()
    val userPressActive by pagerState.interactionSource.collectIsPressedAsState()
    val timerPausedForDrag =
        SpotlightCarouselPolicy.timerPausedForPager(
            userDragActive = userDragActive,
            scrollInProgress = pagerState.isScrollInProgress,
        )
    val timerAnchorPage =
        SpotlightCarouselPolicy.timerAnchorPage(
            currentPage = pagerState.currentPage,
            settledPage = pagerState.settledPage,
        )
    val currentGameIndex =
        if (pages.isEmpty()) {
            0
        } else {
            SpotlightCircularCarouselPolicy.gameIndexForVirtualPage(pagerState.currentPage, pages.size)
        }

    LaunchedEffect(pages.map { it.id }) {
        if (pages.size <= 1) return@LaunchedEffect
        val currentIndex = SpotlightCircularCarouselPolicy.gameIndexForVirtualPage(pagerState.currentPage, pages.size)
        val target =
            SpotlightCircularCarouselPolicy.nearestVirtualPage(
                gameIndex = currentIndex,
                pageCount = pages.size,
                fromPage = pagerState.currentPage,
            )
        if (target != pagerState.currentPage) pagerState.scrollToPage(target)
    }
    LaunchedEffect(pagerState.settledPage) {
        if (pages.isNotEmpty()) {
            onPageChanged(SpotlightCircularCarouselPolicy.gameIndexForVirtualPage(pagerState.settledPage, pages.size))
        }
    }

    LaunchedEffect(
        pages.size,
        timerAnchorPage,
        timerPausedForDrag,
        userPressActive,
        isVisible,
        isResumed,
        reducedMotion,
    ) {
        val canAdvance = {
            SpotlightCarouselPolicy.shouldAutoAdvance(
                pageCount = pages.size,
                elapsedMillis = SpotlightCarouselPolicy.AUTO_ADVANCE_MILLIS,
                isVisible = isVisible,
                isResumed = isResumed,
                isDragging = timerPausedForDrag || userPressActive,
            )
        }
        if (!canAdvance()) return@LaunchedEffect
        delay(SpotlightCarouselPolicy.AUTO_ADVANCE_MILLIS)
        if (!canAdvance()) return@LaunchedEffect
        val next = SpotlightCarouselPolicy.nextPage(timerAnchorPage, virtualPageCount)
        if (reducedMotion) {
            pagerState.scrollToPage(next)
        } else {
            pagerState.animateScrollToPage(next, animationSpec = tween(SpotlightCarouselPolicy.ANIMATE_MILLIS))
        }
    }

    BoxWithConstraints(
        modifier.onGloballyPositioned { coordinates ->
            val bounds = coordinates.boundsInWindow()
            isVisible = bounds.width > 0f && bounds.height > 0f &&
                bounds.bottom > 0f && bounds.top < screenHeightPx
        },
    ) {
        val componentWidthPx = with(density) { maxWidth.roundToPx() }
        val componentHeightPx = with(density) { maxHeight.roundToPx() }
        HorizontalPager(
            state = pagerState,
            pageSize = PageSize.Fill,
            beyondViewportPageCount = 0,
            modifier = Modifier.fillMaxSize(),
        ) { page ->
            if (pages.isEmpty()) return@HorizontalPager
            val game = pages[SpotlightCircularCarouselPolicy.gameIndexForVirtualPage(page, pages.size)]
            SpotlightPage(game, colors, { onOpen(game) }) { onLaunch(game) }
        }
        if (pages.size > 1) {
            Row(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                pages.indices.forEach { index ->
                    val selected = index == currentGameIndex
                    Box(
                        Modifier.size(if (selected) 18.dp else 8.dp, 8.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (selected) .95f else .5f))
                            .semantics { contentDescription = "第${index + 1}页，共${pages.size}页" }
                            .clickable {
                                scope.launch {
                                    val target =
                                        SpotlightCircularCarouselPolicy.nearestVirtualPage(
                                            gameIndex = index,
                                            pageCount = pages.size,
                                            fromPage = pagerState.currentPage,
                                        )
                                    if (reducedMotion) {
                                        pagerState.scrollToPage(target)
                                    } else {
                                        pagerState.animateScrollToPage(
                                            target,
                                            animationSpec = tween(SpotlightCarouselPolicy.ANIMATE_MILLIS),
                                        )
                                    }
                                }
                            },
                    )
                }
            }
        }
        HeroCoverPrefetch(pages, currentGameIndex, componentWidthPx, componentHeightPx)
    }
}
