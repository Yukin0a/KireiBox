package com.kireibox

import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.EngineType
import com.kireibox.data.Game
import com.kireibox.data.GameRepository
import com.kireibox.data.MetadataRepository
import com.kireibox.data.MetadataSourceSettings
import com.kireibox.data.PlaySessionRepository
import com.kireibox.data.VnMetadata
import com.kireibox.launch.LauncherGameLaunchBridge
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class Alpha20StructureMigrationTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun installedLauncherIdentityResolvesToTheMovedEntryWithoutDuplicateIcons() {
        val pm = context.packageManager
        val old = ComponentName(context.packageName, "com.kireibox.app.LauncherActivity")
        assertEquals(LauncherActivity::class.java.name, pm.getActivityInfo(old, 0).targetActivity)
        val launchers =
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(context.packageName),
                0,
            )
        assertEquals(listOf(old.className), launchers.map { it.activityInfo.name })
        assertEquals(LauncherActivity::class.java.name, pm.getActivityInfo(ComponentName(context, LauncherActivity::class.java), 0).name)
    }

    @Test
    fun metadataRemainsPartitionedBySourceAndVisibleSourcePersists() {
        val games = GameRepository(context)
        val metadata = MetadataRepository(context)
        val sources = MetadataSourceSettings(context)
        val game = Game(title = "Source migration", rootUri = "test://alpha20-source-${System.nanoTime()}")
        games.insert(game)
        try {
            metadata.save(game.id, CoverSourceMode.VNDB, VnMetadata(id = "v17", originalTitle = "VNDB fixture"))
            metadata.save(game.id, CoverSourceMode.BANGUMI, VnMetadata(id = "17", originalTitle = "Bangumi fixture"))
            sources.setVisibleSource(game.id, CoverSourceMode.BANGUMI)
            assertEquals("VNDB fixture", MetadataRepository(context).get(game.id, CoverSourceMode.VNDB)?.originalTitle)
            assertEquals("Bangumi fixture", MetadataRepository(context).get(game.id, CoverSourceMode.BANGUMI)?.originalTitle)
            assertNull(metadata.get(game.id, CoverSourceMode.YMGAL))
            assertEquals(CoverSourceMode.BANGUMI, MetadataSourceSettings(context).visibleSource(game.id))
            assertEquals("bangumi", context.getSharedPreferences("yukihub_prefs", 0).getString("visible_metadata_source_${game.id}", null))
        } finally {
            sources.setVisibleSource(game.id, null)
            games.delete(game.id)
        }
    }

    @Test
    fun movedTyranoEngineRendersLocalContentAndSettlesOnReturn(): Unit =
        runBlocking {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            val games = GameRepository(context)
            val root = File(context.filesDir, "alpha20-engine-${System.nanoTime()}").apply { mkdirs() }
            val marker = "Alpha20 Tyrano module fixture"
            File(root, "index.html").writeText("<html><body style='background:#15223a;color:white;font-size:32px'>$marker</body></html>")
            val game = Game(title = marker, rootUri = Uri.fromFile(root).toString(), engine = EngineType.TYRANO)
            games.insert(game)
            try {
                val launched = LauncherGameLaunchBridge.launch(context, game)
                assertTrue(launched.message, launched.success)
                val deadline = System.currentTimeMillis() + 15000
                while (System.currentTimeMillis() < deadline && texts(instrumentation.uiAutomation.rootInActiveWindow).none { marker in it }) Thread.sleep(200)
                assertTrue("Tyrano engine must serve and render the local fixture", texts(instrumentation.uiAutomation.rootInActiveWindow).any { marker in it })
                Thread.sleep(1500)
                instrumentation.uiAutomation.takeScreenshot()?.let { bitmap ->
                    val evidence = File(context.getExternalFilesDir(null), "structure-evidence").apply { mkdirs() }
                    File(evidence, "tyrano-fixture.png").outputStream().use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
                }
                ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand("input keyevent 4")).use { it.readBytes() }
                Thread.sleep(300)
                val confirm = nodes(instrumentation.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == "结束游戏" && it.isClickable }
                assertTrue("The engine exit confirmation must be reachable", confirm != null)
                assertTrue(requireNotNull(confirm).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                Thread.sleep(1000)
                LauncherGameLaunchBridge.recoverPlaySessions(context)
                assertFalse(PlaySessionRepository(context).getOpenPlaySessions().any { it.sessionId == launched.sessionId })
            } finally {
                games.delete(game.id)
                root.deleteRecursively()
            }
        }

    private fun texts(root: AccessibilityNodeInfo?): List<String> = nodes(root).mapNotNull { it.text?.toString() }

    private fun nodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        if (root == null) return emptyList()
        return listOf(root) + (0 until root.childCount).flatMap { nodes(root.getChild(it)) }
    }
}
