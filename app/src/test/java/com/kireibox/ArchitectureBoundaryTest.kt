package com.kireibox

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Keep the stable dependency direction while allowing files to move within their owner. */
class ArchitectureBoundaryTest {
    private val source = listOf(File("src/main/java"), File("app/src/main/java")).first { it.isDirectory }
    private val owned = File(source, "com/kireibox")

    private fun sources(root: File) = root.walkTopDown().filter { it.isFile && it.extension in setOf("kt", "java") && !it.name.startsWith("._") }

    @Test
    fun ownedCodeHasOneOfTheThreeOwnersOrIsAnApplicationEntry() {
        val entries = setOf("LauncherActivity.kt", "KireiBoxApp.kt", "CoverLoginActivity.kt", "YukiHubApp.kt")
        val unexpected =
            sources(source).filter { file ->
                val path = file.relativeTo(owned).invariantSeparatorsPath
                path !in entries && listOf("ui/", "data/", "launch/").none(path::startsWith)
            }.map { it.path }.toList()
        assertTrue("Unexpected source owners: $unexpected", unexpected.isEmpty())
    }

    @Test
    fun dataDoesNotDependOnPresentationOrLaunch() {
        val forbidden = Regex("(?m)^import com\\.kireibox\\.(?:ui|launch)(?:\\.|$)")
        val violations = sources(File(owned, "data")).filter { forbidden.containsMatchIn(it.readText()) }.map { it.path }.toList()
        assertTrue("Data depends on UI or launch: $violations", violations.isEmpty())
    }

    @Test
    fun engineDoesNotDependOnApplicationCode() {
        val engine = File(source, "../../../../engine/src/main/java").canonicalFile
        assertTrue("Engine sources must be inspected", engine.isDirectory)
        val forbidden = Regex("(?m)^import com\\.kireibox\\.")
        val violations = sources(engine).filter { forbidden.containsMatchIn(it.readText()) }.map { it.path }.toList()
        assertTrue("Engine depends on the application: $violations", violations.isEmpty())
    }
}
