package com.kireibox

import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.kireibox.data.AccentChoice
import com.kireibox.data.Game
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.MotionMode
import com.kireibox.data.UpdateUiState
import com.kireibox.ui.BuiltinFileBrowserRequest
import com.kireibox.ui.HomeLoadState
import com.kireibox.ui.KireiActions
import com.kireibox.ui.KireiBackDestination
import com.kireibox.ui.KireiBackPolicy
import com.kireibox.ui.KireiPrompt
import com.kireibox.ui.KireiPromptHost
import com.kireibox.ui.KireiSettingsPage
import com.kireibox.ui.KireiTab
import com.kireibox.ui.KireiViewModel
import com.kireibox.ui.LocalSystemBarIconTone
import com.kireibox.ui.UpdatePromptHost
import com.kireibox.ui.common.AppleColorPalette
import com.kireibox.ui.common.AppleDesignTheme
import com.kireibox.ui.common.AppleMotion
import com.kireibox.ui.common.KireiColors
import com.kireibox.ui.common.KireiMainDock
import com.kireibox.ui.common.KireiThemeResolver
import com.kireibox.ui.common.LocalAppleColors
import com.kireibox.ui.common.LocalNsfwBlurEnabled
import com.kireibox.ui.common.LocalResolvedMotionMode
import com.kireibox.ui.common.MainDockSpec
import com.kireibox.ui.common.Notice
import com.kireibox.ui.common.NoticeTonePolicy
import com.kireibox.ui.common.ResponsiveLayoutPolicy
import com.kireibox.ui.common.SystemBarVisibilityPolicy
import com.kireibox.ui.common.UndoRemovalNotice
import com.kireibox.ui.common.activityOrientation
import com.kireibox.ui.common.animateKireiColorsAsState
import com.kireibox.ui.common.rememberSystemNight
import com.kireibox.ui.common.resolveAdaptiveUiMetrics
import com.kireibox.ui.common.resolveDockRenderRect
import com.kireibox.ui.common.resolveMotionMode
import com.kireibox.ui.displayCutoutBoundsDp
import com.kireibox.ui.findActivity
import com.kireibox.ui.guide.AppTour
import com.kireibox.ui.guide.FeatureTipHost
import com.kireibox.ui.guide.FeatureTipState
import com.kireibox.ui.guide.LocalFeatureTips
import com.kireibox.ui.guide.LocalTour
import com.kireibox.ui.guide.LocalTourTargets
import com.kireibox.ui.guide.PrefsFeatureTipStorage
import com.kireibox.ui.guide.PrefsTourStorage
import com.kireibox.ui.guide.TourAppearance
import com.kireibox.ui.guide.TourInsets
import com.kireibox.ui.guide.TourPolicy
import com.kireibox.ui.guide.TourSession
import com.kireibox.ui.guide.TourState
import com.kireibox.ui.guide.TourTargets
import com.kireibox.ui.home.HomePage
import com.kireibox.ui.home.HomePresentationPolicy
import com.kireibox.ui.home.LocalImmersiveFx
import com.kireibox.ui.home.immersiveDockKireiColors
import com.kireibox.ui.home.rememberImmersiveFx
import com.kireibox.ui.interaction.KireiCurtainOverlay
import com.kireibox.ui.interaction.KireiPeekOverlay
import com.kireibox.ui.interaction.KireiPeekState
import com.kireibox.ui.interaction.LocalKireiLaunch
import com.kireibox.ui.interaction.LocalKireiPeek
import com.kireibox.ui.interaction.kireiTrackLastTouch
import com.kireibox.ui.interaction.rememberKireiCurtainState
import com.kireibox.ui.legacyLayoutMode
import com.kireibox.ui.library.AddGameHost
import com.kireibox.ui.library.AndroidAppPickerPage
import com.kireibox.ui.library.BuiltinFileBrowserPage
import com.kireibox.ui.library.CoverPickerPage
import com.kireibox.ui.library.ExternalShortcutPickerPage
import com.kireibox.ui.library.GameActionSheet
import com.kireibox.ui.library.LibraryOverviewSheet
import com.kireibox.ui.library.LibraryOverviewSort
import com.kireibox.ui.library.LibraryPage
import com.kireibox.ui.library.RemoveGameSheet
import com.kireibox.ui.library.RenameGameDialog
import com.kireibox.ui.library.WinlatorGuideNotice
import com.kireibox.ui.library.WinlatorGuideSheet
import com.kireibox.ui.library.WinlatorGuideStage
import com.kireibox.ui.library.Xp3PickerPage
import com.kireibox.ui.library.coverAttentionCount
import com.kireibox.ui.library.resolveLibraryGridBottomContentPaddingDp
import com.kireibox.ui.settings.GamePlaytimeDialog
import com.kireibox.ui.settings.KrkrGameSettingsPage
import com.kireibox.ui.settings.SettingsPage
import com.kireibox.ui.settings.WinlatorGameSettingsPage
import com.kireibox.ui.settings.nextmoeConnected
import com.kireibox.ui.settings.playtimeSyncDot
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun KireiBoxApp(
    viewModel: KireiViewModel,
    actions: KireiActions,
    prompt: KireiPrompt? = null,
    onPromptDismiss: () -> Unit = {},
    fileBrowserRequest: BuiltinFileBrowserRequest? = null,
    onFileBrowserDismiss: () -> Unit = {},
    onFileBrowserUseSaf: () -> Unit = {},
    onFileBrowserSelected: (Uri) -> Unit = {},
    /** Lets the Activity keep system-bar icon tone readable against the real page background. */
    onSystemBarIconsLight: (Boolean) -> Unit = {}
) {
    val state by viewModel.state.collectAsState()
    val settings = state.settings
    val dark =
        KireiThemeResolver.resolveDark(
            themeMode = settings?.themeMode,
            systemNight = rememberSystemNight(),
            activityNight = KireiThemeResolver.isNightUiMode(LocalConfiguration.current.uiMode),
        )
    val immersiveHome =
        state.tab == KireiTab.HOME &&
            (settings?.homePresentationMode ?: HomePresentationMode.IMMERSIVE) == HomePresentationMode.IMMERSIVE
    LaunchedEffect(dark, immersiveHome) {
        onSystemBarIconsLight(SystemBarVisibilityPolicy.statusBarIconsLight(dark, immersiveHome))
    }
    AppleDesignTheme(
        darkTheme = dark,
        accent = settings?.accentChoice ?: AccentChoice.DEFAULT,
        highContrast = settings?.increasedContrast == true,
    ) {
        val context = LocalContext.current
        // Null until settings load: keep the orientation LauncherActivity locked in onCreate.
        val orientationMode = settings?.orientationMode
        LaunchedEffect(orientationMode, context) {
            if (orientationMode != null) context.findActivity()?.requestedOrientation = orientationMode.activityOrientation()
        }
        val resolvedMotion =
            remember(settings?.motionMode, context) {
                resolveMotionMode(context, settings?.motionMode ?: MotionMode.AUTO)
            }
        val reducedMotion = resolvedMotion == MotionMode.REDUCED
        // 隐藏名称前的标签: titles read the setting through GameTitles (off by default).
        com.kireibox.data.GameTitles.stripTags = settings?.hideTitleTags == true
        CompositionLocalProvider(
            LocalResolvedMotionMode provides resolvedMotion,
            LocalNsfwBlurEnabled provides (settings?.nsfwBlurEnabled != false),
            LocalImmersiveFx provides rememberImmersiveFx(settings, resolvedMotion),
        ) {
            CompositionLocalProvider(
                LocalSystemBarIconTone provides SystemBarVisibilityPolicy.statusBarIconsLight(dark, immersiveHome),
            ) {
                val apple = LocalAppleColors.current
                val colorDuration = if (reducedMotion) 0 else AppleMotion.Duration.MEDIUM
                val colors = animateKireiColorsAsState(remember(apple) { kireiColorsOf(apple) }, colorDuration)
                var renameGame by remember { mutableStateOf<Game?>(null) }
                var renameText by remember { mutableStateOf("") }
                var removeGame by remember { mutableStateOf<Game?>(null) }
                var removingGameId by remember { mutableStateOf<Long?>(null) }
                val homeSpotlightPage by viewModel.homeSpotlightPage.collectAsState()
                // Saveable: the play-time page and its editor survive the activity being recreated.
                var showLibraryOverview by rememberSaveable { mutableStateOf(false) }
                var playtimeEditGameId by rememberSaveable { mutableStateOf<Long?>(null) }
                var libraryOverviewSort by rememberSaveable { mutableStateOf(LibraryOverviewSort.RECENT) }
                val openPlayTimeOverview: () -> Unit = {
                    libraryOverviewSort = LibraryOverviewSort.PLAY_TIME
                    showLibraryOverview = true
                }
                val uiScope = rememberCoroutineScope()
                // 幕启 / 按住浮起: shell-wide interaction layers above every page.
                val curtain = rememberKireiCurtainState(uiScope)
                val peek = remember { KireiPeekState() }
                // First-use tips for the gestures (pinch, dock scrub…): one card at a time, once each.
                val tips = remember { FeatureTipState(PrefsFeatureTipStorage(context)) }
                // The first-run tour: a few steps with a spotlight and 跳过; the targets are the controls it lights.
                val tour = remember { TourState(PrefsTourStorage(context)) }
                val tourTargets = remember { TourTargets() }
                val stageActions =
                    remember(actions, curtain, reducedMotion) {
                        actions.copy(launchGame = { game -> curtain.play(game, reducedMotion) { actions.launchGame(game) } })
                    }
                val rootBackHasPriorityScreen =
                    prompt == null &&
                        fileBrowserRequest == null &&
                        state.xp3Picker == null &&
                        state.androidAppPicker == null &&
                        state.externalShortcutPicker == null &&
                        state.addGame == null &&
                        state.krkrEditorGame == null &&
                        state.winlatorEditorGame == null &&
                        state.coverSearch == null &&
                        state.selectedGame == null &&
                        !showLibraryOverview &&
                        renameGame == null &&
                        removeGame == null
                val rootBackDestination = KireiBackPolicy.resolveRoot(state.tab, state.settingsPage)
                BackHandler(enabled = rootBackHasPriorityScreen && rootBackDestination != KireiBackDestination.EXIT) {
                    when (rootBackDestination) {
                        KireiBackDestination.SETTINGS_PARENT -> viewModel.navigation.navigateUpSettings()
                        KireiBackDestination.HOME -> viewModel.navigation.selectTab(KireiTab.HOME)
                        KireiBackDestination.EXIT -> Unit
                    }
                }
                CompositionLocalProvider(
                    LocalKireiPeek provides peek,
                    LocalKireiLaunch provides stageActions.launchGame,
                    LocalFeatureTips provides tips,
                    LocalTour provides tour,
                    LocalTourTargets provides tourTargets,
                ) {
                    Surface(Modifier.fillMaxSize(), color = colors.background) {
                        val haze = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && settings?.reducedTransparency != true) remember { HazeState() } else null
                        val navigationBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                        val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
                        BoxWithConstraints(Modifier.fillMaxSize()) {
                            val safeDrawingPadding = WindowInsets.safeDrawing.asPaddingValues()
                            val statusBarBottomDp = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                            val displayCutout = displayCutoutBoundsDp(LocalView.current, LocalDensity.current)
                            val layoutDirection = LocalLayoutDirection.current
                            val safeWidth =
                                maxWidth - safeDrawingPadding.calculateLeftPadding(layoutDirection) -
                                    safeDrawingPadding.calculateRightPadding(layoutDirection)
                            val safeHeight =
                                maxHeight - safeDrawingPadding.calculateTopPadding() -
                                    safeDrawingPadding.calculateBottomPadding()
                            val configuration = LocalConfiguration.current
                            val windowClass =
                                ResponsiveLayoutPolicy.resolveWindowClass(
                                    safeWidthDp = safeWidth.value,
                                    safeHeightDp = safeHeight.value,
                                    smallestScreenWidthDp = configuration.smallestScreenWidthDp,
                                    screenLayoutSize = configuration.screenLayout and Configuration.SCREENLAYOUT_SIZE_MASK,
                                )
                            // Keep legacy callers, such as the task center, on the compact branch for a
                            // compact phone landscape. They must not infer Pad/WIDE from aspect alone.
                            val layoutMode = windowClass.legacyLayoutMode()
                            val adaptiveMetrics =
                                resolveAdaptiveUiMetrics(
                                    windowWidthDp = maxWidth.value,
                                    windowHeightDp = maxHeight.value,
                                    safeLeftDp = safeDrawingPadding.calculateLeftPadding(layoutDirection).value,
                                    safeTopDp = safeDrawingPadding.calculateTopPadding().value,
                                    safeRightDp = safeDrawingPadding.calculateRightPadding(layoutDirection).value,
                                    safeBottomDp = safeDrawingPadding.calculateBottomPadding().value,
                                )
                            val responsiveDockContentPadding = adaptiveMetrics.bottomContentPaddingDp.dp
                            val libraryDockContentPadding =
                                resolveLibraryGridBottomContentPaddingDp(
                                    windowHeightDp = maxHeight.value,
                                    dockRect = adaptiveMetrics.dockRect,
                                    safeBottomDp = safeDrawingPadding.calculateBottomPadding().value,
                                ).dp
                            val editorGame = state.krkrEditorGame
                            val winlatorEditorGame = state.winlatorEditorGame
                            val coverSearch = state.coverSearch
                            val xp3Picker = state.xp3Picker
                            val androidAppPicker = state.androidAppPicker
                            val externalShortcutPicker = state.externalShortcutPicker
                            val addGame = state.addGame
                            val showMainDock =
                                fileBrowserRequest == null &&
                                    xp3Picker == null &&
                                    androidAppPicker == null &&
                                    externalShortcutPicker == null &&
                                    addGame == null &&
                                    editorGame == null &&
                                    winlatorEditorGame == null &&
                                    coverSearch == null
                            Box(
                                Modifier.fillMaxSize().then(if (haze != null) Modifier.hazeSource(haze) else Modifier).kireiTrackLastTouch(curtain)
                            ) {
                                when {
                                    fileBrowserRequest != null ->
                                        BuiltinFileBrowserPage(
                                            request = fileBrowserRequest,
                                            colors = colors,
                                            haze = haze,
                                            onDismiss = onFileBrowserDismiss,
                                            onUseSaf = onFileBrowserUseSaf,
                                            onSelected = onFileBrowserSelected
                                        )
                                    xp3Picker != null ->
                                        Xp3PickerPage(
                                            picker = xp3Picker,
                                            colors = colors,
                                            haze = haze,
                                            onDismiss = viewModel.entries::dismissXp3Picker,
                                            onSelected = viewModel.entries::selectXp3LaunchTarget,
                                        )
                                    androidAppPicker != null ->
                                        AndroidAppPickerPage(
                                            picker = androidAppPicker,
                                            colors = colors,
                                            haze = haze,
                                            onDismiss = viewModel.entries::dismissAndroidAppPicker,
                                            onSelected = viewModel.entries::selectAndroidApp,
                                        )
                                    externalShortcutPicker != null ->
                                        ExternalShortcutPickerPage(
                                            picker = externalShortcutPicker,
                                            colors = colors,
                                            haze = haze,
                                            onDismiss = viewModel.entries::dismissExternalShortcutPicker,
                                            onToggle = viewModel.entries::toggleExternalShortcutSelection,
                                            onToggleAll = viewModel.entries::toggleAllExternalShortcuts,
                                            onImport = viewModel.entries::importSelectedExternalShortcuts,
                                        )
                                    addGame != null ->
                                        AddGameHost(
                                            state = state,
                                            colors = colors,
                                            haze = haze,
                                            viewModel = viewModel,
                                            actions = stageActions,
                                        )
                                    editorGame != null ->
                                        Box(Modifier.fillMaxSize()) {
                                            KrkrGameSettingsPage(
                                                game = editorGame,
                                                state = state,
                                                colors = colors,
                                                haze = haze,
                                                viewModel = viewModel
                                            )
                                        }
                                    winlatorEditorGame != null ->
                                        Box(Modifier.fillMaxSize()) {
                                            WinlatorGameSettingsPage(
                                                game = winlatorEditorGame,
                                                state = state,
                                                colors = colors,
                                                haze = haze,
                                                viewModel = viewModel
                                            )
                                        }
                                    coverSearch != null ->
                                        Box(Modifier.fillMaxSize()) {
                                            CoverPickerPage(
                                                search = coverSearch,
                                                colors = colors,
                                                haze = haze,
                                                viewModel = viewModel,
                                                actions = stageActions,
                                            )
                                        }
                                    else ->
                                        Box(Modifier.fillMaxSize()) {
                                            // The new tab fades in on top while the old one stays fully opaque under
                                            // it until covered: no moment where both are half-transparent over the
                                            // bare background (the flash between the dark home and the light pages).
                                            AnimatedContent(
                                                targetState = state.tab,
                                                transitionSpec = {
                                                    if (reducedMotion) {
                                                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                                                    } else {
                                                        ContentTransform(
                                                            targetContentEnter = fadeIn(tween(TAB_FADE_MS)),
                                                            initialContentExit = fadeOut(tween(0, delayMillis = TAB_FADE_MS)),
                                                            targetContentZIndex = 1f,
                                                        )
                                                    }
                                                },
                                                label = "mainNavigation"
                                            ) { tab ->
                                                // Opaque page: the incoming tab fully covers the outgoing one while it fades in.
                                                Box(Modifier.fillMaxSize().background(colors.background)) {
                                                    when (tab) {
                                                        KireiTab.HOME ->
                                                            HomePage(
                                                                state = state, colors = colors, haze = haze, viewModel = viewModel,
                                                                actions = stageActions, layoutMode = layoutMode, safeDrawingPadding = safeDrawingPadding,
                                                                bottomContentPadding = responsiveDockContentPadding,
                                                                navigationBottom = navigationBottom,
                                                                statusBarBottomDp = statusBarBottomDp,
                                                                displayCutout = displayCutout,
                                                                adaptiveMetrics = adaptiveMetrics,
                                                                windowClass = windowClass,
                                                                currentSpotlightPage = homeSpotlightPage,
                                                                onSpotlightPageChanged = viewModel::setHomeSpotlightPage,
                                                                onOpenOverview = openPlayTimeOverview,
                                                            )
                                                        KireiTab.GAMES ->
                                                            LibraryPage(
                                                                state, colors, haze, viewModel, stageActions, removingGameId, layoutMode,
                                                                safeDrawingPadding, libraryDockContentPadding, adaptiveMetrics, windowClass
                                                            ) { removeGame = it }
                                                        KireiTab.SETTINGS ->
                                                            SettingsPage(
                                                                state, colors, haze, viewModel, stageActions, layoutMode,
                                                                safeDrawingPadding, responsiveDockContentPadding, adaptiveMetrics,
                                                                onOpenPlayTimeOverview = openPlayTimeOverview,
                                                            )
                                                    }
                                                }
                                            }
                                        }
                                }
                            }
                            val immersiveHomeShown =
                                state.tab == KireiTab.HOME &&
                                    (state.settings?.homePresentationMode ?: HomePresentationMode.IMMERSIVE) ==
                                    HomePresentationMode.IMMERSIVE
                            val dockShown =
                                showMainDock && !imeVisible &&
                                    HomePresentationPolicy.shouldShowGlobalDock(
                                        state.tab,
                                        state.settings?.homePresentationMode,
                                    )
                            if (dockShown) {
                                // The tour moves between tabs itself; only the user's own switches count towards the dock tip.
                                LaunchedEffect(state.tab) { if (!tour.running) tips.onTabShown() }
                                KireiMainDock(
                                    spec =
                                        MainDockSpec(
                                            tab = state.tab,
                                            // Covers needing attention (review or failed).
                                            settingsBadgeCount = state.coverAttentionCount,
                                            metrics = adaptiveMetrics,
                                            reducedTransparency = state.settings?.reducedTransparency == true,
                                            settingsDot = playtimeSyncDot(state.playtimeSync, state.nextmoeConnected()),
                                        ),
                                    colors = if (immersiveHomeShown) immersiveDockKireiColors(colors) else colors,
                                    haze = haze,
                                    onSelectTab = viewModel.navigation::selectTab,
                                    modifier = Modifier.align(Alignment.BottomCenter)
                                )
                            }
                            state.notice?.let { notice ->
                                Notice(
                                    message = notice,
                                    tone = NoticeTonePolicy.resolve(notice, state.noticeTone),
                                    colors = colors,
                                    haze = haze,
                                    onDismiss = viewModel.navigation::clearNotice,
                                )
                            }
                            when (state.winlatorGuide) {
                                WinlatorGuideStage.NONE -> Unit
                                WinlatorGuideStage.NOTICE ->
                                    WinlatorGuideNotice(
                                        colors = colors,
                                        haze = haze,
                                        stacked = state.notice != null,
                                        onOpen = viewModel.winlator::openGuide,
                                        onDismiss = viewModel.winlator::dismissGuide,
                                    )
                                WinlatorGuideStage.SHEET ->
                                    WinlatorGuideSheet(colors, onDone = viewModel.winlator::completeGuide, onDismiss = viewModel.winlator::dismissGuide)
                            }
                            state.undoRemoval?.let { undo ->
                                UndoRemovalNotice(undo.game.title ?: "游戏", colors, haze, viewModel.mutations::undoLastRemoval, viewModel.mutations::dismissUndoRemoval)
                            }
                            state.undoScanRootRemoval?.let { undo ->
                                UndoRemovalNotice(
                                    "目录和 ${undo.gameIds.size} 部游戏",
                                    colors,
                                    haze,
                                    viewModel.scanRoots::undoScanRootRemoval,
                                    viewModel.scanRoots::dismissUndoScanRootRemoval,
                                )
                            }
                            state.selectedGame?.let { game ->
                                GameActionSheet(
                                    game = game,
                                    state = state,
                                    colors = colors,
                                    viewModel = viewModel,
                                    actions = stageActions,
                                    onDismiss = viewModel.navigation::dismissSelectedGame,
                                    onRename = {
                                        renameText = game.title.orEmpty()
                                        renameGame = game
                                        viewModel.navigation.dismissSelectedGame()
                                    },
                                    onRemove = {
                                        removeGame = game
                                        viewModel.navigation.dismissSelectedGame()
                                    }
                                )
                            }
                            LaunchedEffect(showLibraryOverview) { if (showLibraryOverview) viewModel.playtime.loadAttention() }
                            if (showLibraryOverview) {
                                LibraryOverviewSheet(
                                    games = state.games,
                                    sort = libraryOverviewSort,
                                    playtimes = state.playtimeLibrary,
                                    cloud = state.cloudPlaytimes,
                                    blurCloudCovers = state.settings?.nsfwBlurEnabled != false,
                                    onCloud = {
                                        showLibraryOverview = false
                                        viewModel.navigation.openSettingsPage(KireiSettingsPage.COVERS)
                                    },
                                    colors = colors,
                                    onSortChange = { libraryOverviewSort = it },
                                    onDismiss = { showLibraryOverview = false },
                                    onGame = { game ->
                                        showLibraryOverview = false
                                        viewModel.navigation.selectedGame(game)
                                    },
                                    // The page stays open under the editor, so the new time shows in place.
                                    onEditPlaytime = { game -> playtimeEditGameId = game.id },
                                )
                            }
                            playtimeEditGameId?.let { id ->
                                state.games.firstOrNull { it.id == id }?.let { game ->
                                    GamePlaytimeDialog(game, state, colors, viewModel) { playtimeEditGameId = null }
                                }
                            }
                            renameGame?.let { game ->
                                RenameGameDialog(
                                    game = game,
                                    value = renameText,
                                    onValueChange = { renameText = it },
                                    colors = colors,
                                    onDismiss = { renameGame = null },
                                    onSave = {
                                        viewModel.mutations.renameGame(game, renameText)
                                        renameGame = null
                                    }
                                )
                            }
                            removeGame?.let { game ->
                                RemoveGameSheet(
                                    game = game,
                                    colors = colors,
                                    onDismiss = { removeGame = null },
                                    onConfirm = {
                                        removeGame = null
                                        removingGameId = game.id
                                        uiScope.launch {
                                            delay(if (reducedMotion) 100 else 180)
                                            viewModel.mutations.removeFromLibrary(game)
                                            removingGameId = null
                                        }
                                    }
                                )
                            }
                            if (state.homeLoadState == HomeLoadState.INITIAL_LOADING &&
                                state.games.isEmpty() &&
                                prompt == null
                            ) {
                                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                    CircularProgressIndicator(color = colors.accent)
                                }
                            }
                            val homeErrorPrompt =
                                if (prompt == null &&
                                    state.homeLoadState == HomeLoadState.RELOAD_FAILED &&
                                    state.homeLoadError != null
                                ) {
                                    KireiPrompt(
                                        title = "加载失败",
                                        message = state.homeLoadError ?: "加载失败",
                                        confirmLabel = "重试",
                                        dismissLabel = "稍后",
                                        onConfirm = viewModel.library::reload,
                                        onDismiss = viewModel.navigation::dismissHomeLoadError,
                                    )
                                } else {
                                    null
                                }
                            KireiPromptHost(
                                prompt = prompt ?: homeErrorPrompt,
                                colors = colors,
                                haze = haze,
                                reducedMotion = reducedMotion,
                                onPromptDismiss = {
                                    if (prompt != null) onPromptDismiss() else viewModel.navigation.dismissHomeLoadError()
                                }
                            )
                            KireiPeekOverlay(peek, colors)
                            // Above the dock when the dock is a bar along the bottom, else above the gesture area.
                            val dockBar = resolveDockRenderRect(adaptiveMetrics.dockRect)
                            val tipBottomInset =
                                if (dockShown && dockBar.w >= dockBar.h) maxHeight - dockBar.y.dp + TIP_DOCK_CLEARANCE else navigationBottom + TIP_DOCK_CLEARANCE
                            FeatureTipHost(tips, colors, haze, tipBottomInset)
                            // The tour sits on a clear screen: a main page with no dialog, picker or sheet of the app's own
                            // (a new version is not one: it waits for the tour instead).
                            val tourClear =
                                prompt == null &&
                                    homeErrorPrompt == null &&
                                    showMainDock &&
                                    state.selectedGame == null &&
                                    !showLibraryOverview &&
                                    playtimeEditGameId == null &&
                                    renameGame == null &&
                                    removeGame == null
                            AppTour(
                                tour = tour,
                                targets = tourTargets,
                                tips = tips,
                                session =
                                    TourSession(
                                        state,
                                        viewModel.navigation,
                                        loaded = settings != null && state.homeLoadState == HomeLoadState.LOADED,
                                        clear = tourClear,
                                    ),
                                appearance = TourAppearance(colors, haze, TourInsets(tipBottomInset)),
                            )
                            KireiCurtainOverlay(curtain)
                            UpdatePromptHost(
                                state =
                                    if (prompt == null && homeErrorPrompt == null && !TourPolicy.holdsUpdatePrompt(tour.wanted, tour.running, state.updateState)) {
                                        state.updateState
                                    } else {
                                        UpdateUiState.Idle
                                    },
                                colors = colors,
                                haze = haze,
                                onDownload = viewModel.updates::downloadAvailableUpdate,
                                onCancelDownload = viewModel.updates::cancelUpdateDownload,
                                onInstall = actions.installUpdate,
                                onDiscard = viewModel.updates::discardReadyUpdate,
                                onIgnore = viewModel.updates::ignoreAvailableUpdate,
                                onDismiss = viewModel.updates::dismissUpdateUi,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Gap between a first-use tip card and the dock (or the screen's bottom edge) under it. */
private val TIP_DOCK_CLEARANCE = 12.dp

/** Tab switch: the incoming page's fade-in; the outgoing page is removed when it ends. */
private const val TAB_FADE_MS = 200

/**
 * The single construction site of the app palette: maps the resolved theme ([LocalAppleColors],
 * built from the design tokens for the current theme mode, accent and contrast) onto [KireiColors].
 */
internal fun kireiColorsOf(apple: AppleColorPalette): KireiColors =
    KireiColors(
        background = apple.background,
        surface = apple.surface,
        surfaceRaised = apple.surfaceAlt,
        text = apple.textPrimary,
        secondary = apple.textSecondary,
        accent = apple.primary,
        success = apple.success,
        outline = apple.outline,
        onAccent = apple.onPrimary,
        danger = apple.danger,
        isDark = apple.isDark,
        surface3 = apple.surface3,
        surfaceOverlay = apple.surfaceOverlay,
        stroke = apple.stroke,
        strokeStrong = apple.strokeStrong,
        tertiary = apple.textTertiary,
        accentContainer = apple.primaryContainer,
        warning = apple.warning,
        scrim = apple.scrim,
        glass = apple.glass,
        highContrast = apple.highContrast,
    )
