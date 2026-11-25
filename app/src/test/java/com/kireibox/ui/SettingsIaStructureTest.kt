package com.kireibox.ui

import com.kireibox.data.HomePresentationMode
import com.kireibox.data.ImmersiveCardSwitch
import com.kireibox.data.ImmersiveFxPreset
import com.kireibox.data.ImmersiveGallerySettings
import com.kireibox.data.ImmersiveVisualSettings
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.ui.settings.ImmersivePresetCardsSpec
import com.kireibox.ui.settings.ImmersivePresetGridPolicy
import com.kireibox.ui.settings.RecommendedImmersivePreset
import com.kireibox.ui.settings.homeContentSummary
import com.kireibox.ui.settings.homeStyleFooter
import com.kireibox.ui.settings.immersivePresetCardDescription
import com.kireibox.ui.settings.immersivePresetDescription
import com.kireibox.ui.settings.immersivePresetDisplayLine
import com.kireibox.ui.settings.immersivePresetSelection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * r4 S1 settings IA (user request 「外观和首页与沉浸式功能重复了」): 外观 owns everything about how the
 * whole app looks and behaves (theme, accent, 动画效果, 减少透明度, 增强对比度, 屏幕方向); 首页 owns
 * the home style, the shown games and the immersive effects. No setting is wired from two pages —
 * an effect that depends on a global switch links to 外观 instead.
 */
class SettingsIaStructureTest {
    private val settingsPages: Map<String, String> by lazy {
        UiSourceFiles.uiFiles().filter { it.name.startsWith("Settings") }.associate { it.name to it.readText() }
    }

    private val pageSources: Map<String, String> get() = settingsPages

    private val appearancePage: String by lazy { functionBody(UiSourceFiles.file("SettingsAppearancePage.kt"), "AppearanceSettings") }

    private val homePage: String by lazy {
        functionBody(UiSourceFiles.file("SettingsLibraryPages.kt"), "InterfaceSettings") +
            UiSourceFiles.file("SettingsHomePage.kt") +
            UiSourceFiles.file("SettingsImmersiveVisual.kt")
    }

    @Test
    fun everyAppWideSettingIsWiredFromExactlyOnePageAndThatPageIsAppearance() {
        listOf("setThemeMode", "setAccentChoice", "setMotionMode", "setOrientationMode").forEach { setter ->
            val sites = pageSources.flatMap { (name, text) -> List(occurrences(text, "viewModel.settings::$setter")) { name } }
            assertEquals("viewModel.settings::$setter is wired from exactly one settings page: $sites", listOf("SettingsAppearancePage.kt"), sites)
            assertTrue("$setter lives in AppearanceSettings", appearancePage.contains("viewModel.settings::$setter"))
            assertFalse("首页 does not duplicate $setter", homePage.contains("viewModel.settings::$setter"))
        }
    }

    @Test
    fun everyHomeSettingIsWiredFromTheHomePageOnly() {
        listOf(
            "setHomePresentationMode",
            "setImmersivePlayTimeVisible",
            "setImmersiveGalleryMode",
            "setImmersiveGalleryIds",
            "setImmersiveGallerySource",
            "setImmersiveGalleryStrategy",
            "setImmersiveGalleryCount"
        )
            .forEach { setter ->
                val sites = pageSources.filterValues { it.contains("viewModel.settings::$setter") }.keys
                assertEquals("viewModel.settings::$setter is wired once, on the 首页 page: $sites", 1, pageSources.values.sumOf { occurrences(it, "viewModel.settings::$setter") })
                assertTrue("$setter lives on 首页", homePage.contains("viewModel.settings::$setter"))
                assertFalse("外观 does not duplicate $setter", appearancePage.contains("viewModel.settings::$setter"))
            }
        // The effects write one normalized snapshot, from the 首页 effects panel only.
        val effectWrites = pageSources.filterValues { it.contains("viewModel.settings.setImmersiveVisual(") }.keys
        assertEquals(setOf("SettingsImmersiveVisual.kt"), effectWrites)
    }

    @Test
    fun theRootPersonalGroupHoldsAppearanceAndHomeOnly() {
        val root = UiSourceFiles.file("SettingsRootPage.kt")
        val board = UiSourceFiles.file("SettingsBento.kt")
        // The board opens exactly these category pages, in this order; 首页 settings live inside 外观.
        assertEquals(
            listOf("APPEARANCE", "COVERS", "ENGINES", "LIBRARY", "ABOUT"),
            Regex("""BentoTileSpec\(\s*KireiSettingsPage\.([A-Z_]+),""").findAll(board).map { it.groupValues[1] }.toList(),
        )
        assertFalse("no inline setting on the root", Regex("""viewModel\.\w+::set""").containsMatchIn(root + board))
    }

    @Test
    fun theImmersiveContentAndEffectsOnlyShowInImmersiveMode() {
        val page = functionBody(UiSourceFiles.file("SettingsLibraryPages.kt"), "InterfaceSettings")
        val gate = page.indexOf("visible = homeMode == HomePresentationMode.IMMERSIVE,")
        assertTrue(gate >= 0)
        assertTrue(page.indexOf("HomeContentSettingsGroup(state, colors, viewModel)") > gate)
        assertTrue(page.indexOf("ImmersiveVisualSettingsPanel(state, colors, viewModel)") > page.indexOf("HomeContentSettingsGroup("))
        // 展示内容 opens the immersive home's own editor sheet, so both entries edit the same thing.
        val content = functionBody(UiSourceFiles.file("SettingsHomePage.kt"), "HomeContentSettingsGroup")
        assertTrue(content.contains("ImmersiveGalleryConfigSheet("))
        assertTrue(content.contains("LibraryOverviewPolicy.sorted(state.games, LibraryOverviewSort.RECENT)"))
    }

    @Test
    fun presetCardsRecommendStandardAndTheAdvancedOptionsStartCollapsed() {
        assertEquals(ImmersiveFxPreset.STANDARD, RecommendedImmersivePreset)
        assertTrue(immersivePresetCardDescription(ImmersiveFxPreset.STANDARD).contains("推荐"))
        ImmersiveFxPreset.entries.filter { it != RecommendedImmersivePreset }.forEach { assertFalse(immersivePresetCardDescription(it).contains("推荐")) }
        ImmersiveFxPreset.entries.forEach { preset ->
            val line = immersivePresetDescription(preset)
            assertTrue("$preset has a one-line description", line.isNotBlank() && line.length <= 16 && !line.contains("\n"))
        }
        val panel = functionBody(UiSourceFiles.file("SettingsImmersiveVisual.kt"), "ImmersiveVisualSettingsPanel")
        assertTrue("高级选项 is collapsed by default", panel.contains("var advancedOpen by rememberSaveable { mutableStateOf(false) }"))
        assertTrue("the 自定义 card opens 高级选项", panel.contains("if (preset == ImmersiveFxPreset.CUSTOM) advancedOpen = true"))
        assertTrue(panel.contains("visible = advancedOpen,"))
        assertTrue(panel.contains("ImmersiveRestoreDefaultsGroup(visual, colors, write)"))
        val restore = functionBody(UiSourceFiles.file("SettingsImmersiveVisual.kt"), "ImmersiveRestoreDefaultsGroup")
        assertTrue(
            "恢复默认 always asks first",
            restore.contains("KireiDialog(") && restore.indexOf("write(visual.withPreset(RecommendedImmersivePreset))") > restore.indexOf("KireiDialogAction(\"恢复默认\"")
        )
    }

    @Test
    fun presetSelectionKeepsDetailsForCustomAndResetsThemForNamedPresets() {
        val custom = ImmersiveVisualSettings.forPreset(ImmersiveFxPreset.RICH).copy(grain = false).normalized()
        assertEquals(ImmersiveFxPreset.CUSTOM, custom.preset)
        val standard = ImmersiveVisualSettings.forPreset(ImmersiveFxPreset.STANDARD)
        val toCustom = immersivePresetSelection(ImmersiveFxPreset.CUSTOM, standard)
        assertEquals(ImmersiveFxPreset.CUSTOM, toCustom.preset)
        assertTrue("自定义 starts from today's details", toCustom.sameDetailsAs(standard))
        assertEquals("…and stays custom once normalized", ImmersiveFxPreset.CUSTOM, toCustom.normalized().preset)
        assertEquals(ImmersiveVisualSettings.forPreset(ImmersiveFxPreset.MINIMAL), immersivePresetSelection(ImmersiveFxPreset.MINIMAL, custom))
        // 切换方式 is a general choice: picking any preset keeps it.
        val staggered = custom.copy(cardSwitch = ImmersiveCardSwitch.STAGGER)
        ImmersiveFxPreset.entries.forEach { assertEquals(ImmersiveCardSwitch.STAGGER, immersivePresetSelection(it, staggered).cardSwitch) }
    }

    @Test
    fun presetGridShowsThreeAcrossWhenTheyFitAndTwoOtherwise() {
        assertEquals("three presets on a 411dp phone", 3, ImmersivePresetGridPolicy.columns(3, 379f, 1f))
        assertEquals("four presets on a phone page", 2, ImmersivePresetGridPolicy.columns(4, 351f, 1f))
        assertEquals("four presets on a wide column", 4, ImmersivePresetGridPolicy.columns(4, 600f, 1f))
        assertEquals("large text drops to two", 2, ImmersivePresetGridPolicy.columns(3, 328f, 1.3f))
        assertTrue("never zero columns", ImmersivePresetGridPolicy.columns(4, 90f, 1f) >= 1)
        // Two columns only when two minimum-width cards fit: a 360dp phone at 2× text gets one card per row.
        assertEquals("very large text: one per row", 1, ImmersivePresetGridPolicy.columns(4, 328f, 2f))
    }

    @Test
    fun homeContentSummaryReadsAsOnePlainSentence() {
        fun summary(
            mode: SpotlightSelectionMode = SpotlightSelectionMode.AUTOMATIC,
            ids: List<Long> = emptyList(),
            source: SpotlightSource = SpotlightSource.RECENT,
            strategy: SpotlightStrategy = SpotlightStrategy.FIRST,
            count: Int = 5,
        ) = homeContentSummary(ImmersiveGallerySettings(mode, ids, source, strategy, count))
        assertEquals("最近打开的 5 个游戏", summary())
        assertEquals("收藏中的前 3 个游戏", summary(source = SpotlightSource.FAVORITES, count = 3))
        assertEquals("游戏库中的前 5 个游戏", summary(source = SpotlightSource.ALL))
        assertEquals("从收藏中随机 3 个，每天更换", summary(source = SpotlightSource.FAVORITES, strategy = SpotlightStrategy.DAILY_RANDOM, count = 3))
        assertEquals("从全部游戏中随机 5 个，每次启动更换", summary(source = SpotlightSource.ALL, strategy = SpotlightStrategy.RANDOM_EACH_LAUNCH))
        assertEquals("a legacy fixed source reads as 最近打开", "最近打开的 2 个游戏", summary(source = SpotlightSource.FIXED, count = 2))
        assertEquals("最近打开的 9 个游戏", summary(count = 9))
        assertEquals("游戏库中的全部游戏，最近玩过的在前", summary(source = SpotlightSource.ALL, count = ImmersiveGallerySettings.ALL_COUNT))
        assertEquals("收藏全部随机排列，每天更换", summary(source = SpotlightSource.FAVORITES, strategy = SpotlightStrategy.DAILY_RANDOM, count = 0))
        assertEquals("手动挑选的 2 个游戏", summary(mode = SpotlightSelectionMode.MANUAL, ids = listOf(3L, 7L, 3L)))
        assertEquals("手动挑选，还没有选择游戏", summary(mode = SpotlightSelectionMode.MANUAL))
    }

    @Test
    fun keyboardFocusIsVisibleOnEveryCardAndSwatch() {
        // WCAG 2.4.7: the preset cards, theme cards and accent swatches use indication = null, so focus has its own ring.
        val appearance = UiSourceFiles.file("SettingsAppearancePage.kt")
        val presets = UiSourceFiles.file("SettingsImmersivePresets.kt")
        assertTrue(functionBody(appearance, "FocusRing").contains("border(SelectionRingWidth, colors.text, shape)"))
        assertTrue(functionBody(presets, "ImmersivePresetCard").contains("FocusRing(focused, colors, PresetRingShape, Modifier.matchParentSize())"))
        assertTrue(functionBody(appearance, "ThemeModeCard").contains("FocusRing(focused, colors, ThemeCardRingShape, Modifier.matchParentSize())"))
        assertTrue(functionBody(appearance, "AccentSwatch").contains("FocusRing(focused, colors, CircleShape, Modifier.size(SwatchRingSize))"))
        listOf(functionBody(presets, "ImmersivePresetCard"), functionBody(appearance, "ThemeModeCard"), functionBody(appearance, "AccentSwatch")).forEach { card ->
            assertTrue(card.contains("val focused by interaction.collectIsFocusedAsState()"))
        }
    }

    @Test
    fun presetDescriptionsBreakOnlyBetweenPhrases() {
        ImmersiveFxPreset.entries.forEach { preset ->
            val line = immersivePresetDisplayLine(immersivePresetDescription(preset))
            // Every line break opportunity left is right after 「，」 or 「、」.
            line.forEachIndexed { index, char ->
                if (index > 0 && char != '\u2060' && line[index - 1] != '\u2060') {
                    assertTrue("$preset: unjoined break inside a phrase at $index", line[index - 1] in "，、")
                }
            }
            assertEquals("the visible text is unchanged", immersivePresetDescription(preset), line.replace("\u2060", ""))
        }
        val spec = ImmersivePresetCardsSpec(ImmersiveVisualSettings())
        assertEquals(immersivePresetDescription(ImmersiveFxPreset.MINIMAL), spec.description(ImmersiveFxPreset.MINIMAL))
    }

    @Test
    fun theOverviewCardOnlyOffersWhatWaitsForTheUser() {
        val root = functionBody(UiSourceFiles.file("SettingsRootPage.kt"), "SettingsRootPage")
        assertTrue("游戏时长 opens the play-time ranking", root.contains("onOpenPlayTime = context.openPlayTimeOverview"))
        assertTrue("同步 attention opens the 封面 page, where the sync section lives", root.contains("onOpenSync = { openCategory(KireiSettingsPage.COVERS) }"))
        val card = UiSourceFiles.file("SettingsOverviewCard.kt")
        assertTrue(card.contains("OverviewStat(\"游戏时长\", LibraryOverviewPolicy.summaryPlayTime(totalPlayTime), colors, Modifier.weight(1f).fillMaxHeight(), actions.onOpenPlayTime)"))
        assertTrue(card.contains("OverviewStat(\"游戏数\", visibleGames.toString(), colors, Modifier.weight(1f).fillMaxHeight())"))
        assertFalse("sync status lives in the sync section, not on the card", card.contains("上次同步"))
        assertEquals("在首页菜单的「编辑首页」调整布局。", homeStyleFooter(HomePresentationMode.COMPONENTS))
        assertNull("only components mode says where its layout is edited", homeStyleFooter(HomePresentationMode.IMMERSIVE))
    }

    private fun occurrences(
        text: String,
        needle: String,
    ): Int = Regex(Regex.escape(needle) + """\b""").findAll(text).count()

    /** Source of the top-level function (or extension) [name]: from its `fun` keyword to the next top-level declaration. */
    private fun functionBody(
        source: String,
        name: String,
    ): String {
        val start = Regex("""fun (?:<[^>]+> )?(?:\w+\.)?$name\(""").find(source)?.range?.first ?: error("fun $name( not found")
        val end = Regex("""\n(?=[@A-Za-z/])""").find(source, start)?.range?.first ?: source.length
        return source.substring(start, end)
    }
}
