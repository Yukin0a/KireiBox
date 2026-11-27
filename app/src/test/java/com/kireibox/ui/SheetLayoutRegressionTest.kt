package com.kireibox.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Two sheets whose layout broke on a real phone; the layout engine cannot run in a unit test, so the sources are pinned. */
class SheetLayoutRegressionTest {
    @Test
    fun theLastEndingOfAnOddNumberIsNotCollapsedToAOnePixelRow() {
        // 「3 个结局」 with two cards shown: the spacer that fills the odd row had a fixed 1 px height, which made
        // the wrap-content row ignore its match-parent cards and measure 1 px tall, so the third card vanished.
        val engine = listOf(File("../engine/src/main/java"), File("engine/src/main/java")).first { it.isDirectory }
        val sheet = File(engine, "com/yuki/yukihub/overlay/KireiGuideSheet.java").readText()
        val start = sheet.indexOf("routes.size() % 2 == 1")
        assertTrue(start >= 0)
        val spacer = sheet.substring(start, sheet.indexOf("row.addView(new View(", start))
        assertTrue("the spacer fills the row's height like the cards", spacer.contains("ViewGroup.LayoutParams.MATCH_PARENT, 1f"))
        assertFalse("no fixed 1 px spacer in the endings grid", spacer.contains("(0, 1, 1f)"))
    }

    @Test
    fun theCoverTaskListFillsTheSheetInsteadOfStoppingAt480dp() {
        // Pulled up into a page the list stopped 480 dp down and left the rest of the page empty.
        val tasks = UiSourceFiles.file("CoverTaskCenter.kt")
        assertFalse("no fixed list height left", tasks.contains("480.dp"))
        assertTrue(tasks.contains("CoverTaskCenterModel(queue, games, Dp.Infinity)"))
        assertTrue("the list takes the room the sheet has", tasks.contains("Modifier.weight(1f, fill = false)"))
    }
}
