package com.kireibox.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Two sheets whose layout broke on a real phone; the layout engine cannot run in a unit test, so the sources are pinned. */
class SheetLayoutRegressionTest {
    @Test
    fun theLastEndingOfAnOddNumberIsNotCollapsedToAOnePixelRow() {
        // Cards measure at their column width, and the content of each card determines its height.
        val engine = listOf(File("../engine/src/main/java"), File("engine/src/main/java")).first { it.isDirectory }
        val sheet = File(engine, "com/yuki/yukihub/overlay/KireiGuideSheet.java").readText()
        val grid = sheet.substringAfter("private void showEndings(").substringBefore("private View endingCard(")
        assertTrue("the card determines the row height", grid.contains("ViewGroup.LayoutParams.WRAP_CONTENT, 1f"))
        assertTrue("the spacer reserves only width", grid.contains("LinearLayout.LayoutParams(0, 0, 1f)"))
    }

    @Test
    fun theCoverTaskListFillsTheSheetInsteadOfStoppingAt480dp() {
        // Pulled up into a page the list stopped 480 dp down and left the rest of the page empty.
        val tasks = UiSourceFiles.file("CoverTaskCenter.kt")
        assertFalse("no fixed list height left", tasks.contains("480.dp"))
        assertTrue(tasks.contains("expanded = true, scrollable = false"))
        assertTrue("the list fills the remaining sheet height", tasks.contains("weight(1f, fill = model.inSheet)"))
    }
}
