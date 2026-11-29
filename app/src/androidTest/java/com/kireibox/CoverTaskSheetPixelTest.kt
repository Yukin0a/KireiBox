package com.kireibox

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kireibox.data.CoverQueueStatus
import com.kireibox.data.CoverQueueUiState
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.CoverTaskStatus
import com.kireibox.data.CoverTaskUi
import com.kireibox.ui.common.AppleDesignTheme
import com.kireibox.ui.common.kireiColorsFromTokens
import com.kireibox.ui.library.CoverTaskBottomSheet
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class CoverTaskSheetPixelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun expandedSheetUsesTheAvailableHeight() {
        val tasks = List(35) { index ->
            CoverTaskUi(index.toLong(), "封面 ${index + 1}", CoverSourceMode.NEXTMOE, CoverTaskStatus.QUEUED, 0, null, 0, null, null)
        }
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            scenario.onActivity {
                it.setContent {
                    AppleDesignTheme {
                        CoverTaskBottomSheet(
                            CoverQueueUiState(tasks, CoverQueueStatus.PAUSED),
                            rememberLazyListState(),
                            kireiColorsFromTokens(isDark = false),
                            onClose = {},
                            onPause = {},
                            onResume = {},
                            onReview = {},
                            onRetry = {},
                            onCancel = {},
                        )
                    }
                }
            }
            val peek = titleBounds { it.top > 0 }
            val command = "input swipe ${peek.centerX()} ${peek.centerY()} ${peek.centerX()} 20 400"
            ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }
            titleBounds { it.top < peek.top / 2 }
            assertTrue("the expanded list should expose more rows", visibleText("封面 8") != null)
            screenshot("cover-task-full.png")
        }
    }

    private fun titleBounds(matches: (Rect) -> Boolean): Rect {
        repeat(40) {
            visibleText("封面任务")?.let { node -> Rect().apply { node.getBoundsInScreen(this) } }
                ?.takeIf(matches)?.let { return it }
            Thread.sleep(200)
        }
        screenshot("cover-task-error.png")
        throw AssertionError("封面任务 did not reach the expected position")
    }

    private fun visibleText(text: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && node.text?.toString() == text) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        return find(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun screenshot(name: String) {
        val evidence = File(instrumentation.targetContext.filesDir, name)
        instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
            evidence.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}
