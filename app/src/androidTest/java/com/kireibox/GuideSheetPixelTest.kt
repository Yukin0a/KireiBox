package com.kireibox

import android.content.Intent
import android.graphics.Bitmap
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.yuki.yukihub.overlay.KireiMenuCard
import com.yuki.yukihub.overlay.KireiMenuHost
import com.yuki.yukihub.overlay.KireiOverlay
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The in-game menu's walkthrough sheet against the live NextMoe catalog (anonymous, a handful of
 * calls): opens the menu over the launcher, opens 攻略, picks a heroine and saves screenshots to
 * the app's external files under guide-shots/ for a look by eye.
 */
@RunWith(AndroidJUnit4::class)
class GuideSheetPixelTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun sabbat() = walk("53", "サノバウィッチ", "因幡巡", "绫地宁宁", tag = "sabbat")

    @Test fun senren() = walk("15", "千恋＊万花", "鞍马小春", "朝武芳乃", tag = "senren")

    @Test fun atriShowsTheOddEndingAndItsUnlockCondition() {
        ActivityScenario.launch(LauncherActivity::class.java).use { scenario ->
            lateinit var overlay: KireiOverlay
            scenario.onActivity { activity ->
                activity.intent = Intent(activity.intent).putExtra(KireiOverlay.EXTRA_GUIDE_NEXTMOE, "12")
                overlay = KireiOverlay.attach(activity, null, FakeHost("ATRI -My Dear Moments-"), true)
                overlay.show()
                call(overlay, "open")
                call(overlay, "openGuide")
            }
            val sheet = field(overlay, "guide") as ViewGroup
            assertTrue(waitFor { findCell(sheet, "亚托莉") != null })
            scenario.onActivity { findCell(sheet, "亚托莉")!!.performClick() }
            assertTrue("all three endings must have a measurable card", waitFor {
                listOf("END1", "BADEND", "TRUE END").all { (findText(sheet, it)?.height ?: 0) > 1 }
            })
            assertTrue("TRUE END must explain the prior clears", waitFor {
                findText(sheet, "END1和BADEND后从标题画面") != null
            })
            scenario.onActivity { scrollOf(sheet)?.fullScroll(View.FOCUS_DOWN) }
            shot("atri-three-endings")
            scenario.onActivity { overlay.detach() }
        }
    }

    private fun walk(
        nextmoeId: String,
        title: String,
        heroine: String,
        severalEndings: String,
        tag: String,
    ) {
        val start =
            Intent(instrumentation.targetContext, LauncherActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        ActivityScenario.launch<LauncherActivity>(start).use { scenario ->
            lateinit var overlay: KireiOverlay
            scenario.onActivity { activity ->
                activity.intent = Intent(activity.intent).putExtra(KireiOverlay.EXTRA_GUIDE_NEXTMOE, nextmoeId)
                overlay = KireiOverlay.attach(activity, null, FakeHost(title), true)
                overlay.show()
            }
            Thread.sleep(1500)
            scenario.onActivity { call(overlay, "open") }
            Thread.sleep(600)
            shot("$tag-1-menu")
            val panel = field(overlay, "panel")!!
            scenario.onActivity {
                panel.javaClass.getDeclaredMethod("showPage", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(panel, 2, false)
            }
            Thread.sleep(400)
            shot("$tag-1b-settings")
            scenario.onActivity {
                panel.javaClass.getDeclaredMethod("showPage", Int::class.javaPrimitiveType, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(panel, 0, false)
            }
            scenario.onActivity { call(overlay, "openGuide") }
            val sheet = field(overlay, "guide") as ViewGroup
            assertTrue("no route list within 30 s", waitFor { findText(sheet, heroine) != null })
            Thread.sleep(3000)
            shot("$tag-2-routes")
            scenario.onActivity {
                val cell = findCell(sheet, heroine)
                assertNotNull(cell)
                cell!!.performClick()
            }
            Thread.sleep(800)
            shot("$tag-3-chart")
            scenario.onActivity { scrollOf(sheet)?.fullScroll(View.FOCUS_DOWN) }
            Thread.sleep(800)
            shot("$tag-4-chart-end")
            scenario.onActivity { (sheet.javaClass.getDeclaredMethod("goBack").apply { isAccessible = true }).invoke(sheet) }
            Thread.sleep(400)
            scenario.onActivity { findCell(sheet, severalEndings)?.performClick() }
            Thread.sleep(800)
            shot("$tag-4b-endings")
            scenario.onActivity { (sheet.javaClass.getDeclaredMethod("goBack").apply { isAccessible = true }).invoke(sheet) }
            Thread.sleep(400)
            scenario.onActivity { findCell(sheet, "搜索攻略")?.performClick() }
            Thread.sleep(2500)
            shot("$tag-5-search")
            scenario.onActivity { overlay.detach() }
        }
    }

    private fun waitFor(check: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 30_000
        while (System.currentTimeMillis() < deadline) {
            var ok = false
            instrumentation.runOnMainSync { ok = check() }
            if (ok) return true
            Thread.sleep(250)
        }
        return false
    }

    private fun shot(name: String) {
        instrumentation.waitForIdleSync()
        val bitmap = instrumentation.uiAutomation.takeScreenshot() ?: return
        val dir = File(instrumentation.targetContext.getExternalFilesDir(null), "guide-shots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun findText(
        root: View,
        text: String,
    ): TextView? {
        if (root is TextView && root.text?.toString() == text) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) findText(root.getChildAt(i), text)?.let { return it }
        return null
    }

    private fun findCell(
        root: View,
        text: String,
    ): View? {
        if (root.contentDescription?.toString() == text && root.isClickable) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) findCell(root.getChildAt(i), text)?.let { return it }
        return null
    }

    private fun scrollOf(root: View): ScrollView? {
        if (root is ScrollView) return root
        if (root is ViewGroup) for (i in 0 until root.childCount) scrollOf(root.getChildAt(i))?.let { return it }
        return null
    }

    private fun call(
        target: Any,
        name: String,
    ) {
        target.javaClass.getDeclaredMethod(name).apply { isAccessible = true }.invoke(target)
    }

    private fun field(
        target: Any,
        name: String,
    ): Any? = target.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(target)

    private class FakeHost(private val title: String) : KireiMenuHost {
        private val cards = KireiMenuCard.standardCards()

        override fun title() = title

        override fun subtitle() = "KRKR · 本次 12:05"

        override fun cover(): Bitmap? = null

        override fun surface(): SurfaceView? = null

        override fun gameKey() = "guide-pixel-test"

        override fun cards(): Array<KireiMenuCard> = cards

        override fun onCardTapped(card: KireiMenuCard) = Unit
    }
}
