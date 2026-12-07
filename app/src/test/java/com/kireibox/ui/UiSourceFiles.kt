package com.kireibox.ui

import java.io.File

/**
 * Source-text access for wiring tests.
 *
 * Historically every wiring test read a single `KireiBoxApp.kt`. The shell was since split into
 * several files (`KireiBoxApp.kt`, `LibraryPages.kt`, `PickerPages.kt`, `KireiShellModels.kt`, ...),
 * so these helpers resolve the UI source directory and expose either one file, a name-prefixed
 * group of files, or the concatenation of every Kotlin file under `ui/` plus the Compose entry (recursively).
 * Concatenated reads keep wiring assertions working no matter which file a given call site
 * currently lives in, including files moved into ui sub-packages or into the design system.
 */
object UiSourceFiles {
    private val uiDir: File by lazy {
        listOf(
            File("src/main/java/com/kireibox/ui"),
            File("../app/src/main/java/com/kireibox/ui"),
        ).firstOrNull { it.isDirectory }
            ?: error("ui source dir not found from ${File("").absolutePath}")
    }

    private val designSystemDir: File get() = File(uiDir, "common")

    private val designSystemNames =
        setOf(
            "AppleDesignTheme.kt",
            "AppleMotion.kt",
            "AppleTypography.kt",
            "KireiColors.kt",
            "KireiMotionLocal.kt",
            "KireiThemeResolver.kt",
            "KireiTokens.kt",
            "KireiButtons.kt",
            "KireiComponentSupport.kt",
            "KireiDialog.kt",
            "KireiFeedback.kt",
            "KireiLargeTopBar.kt",
            "KireiListGroup.kt",
            "KireiListRow.kt",
            "KireiMenu.kt",
            "KireiSearchField.kt",
            "KireiSelectionControls.kt",
            "KireiSheet.kt",
            "KireiSlider.kt",
            "KireiStatusChip.kt",
            "KireiTextField.kt",
        )

    /** A single file anywhere under `ui/` by its file name (e.g. `KireiBoxApp.kt`, `ImmersiveHome.kt` in `ui/home/`). */
    fun file(name: String): String {
        val target = uiFiles().firstOrNull { it.name == name }
        checkNotNull(target) { "$name not found under ${uiDir.absolutePath}" }
        return target.readText()
    }

    /** A single design-system file by its path relative to `ui/common/` (e.g. `components/KireiSheet.kt`). */
    fun designSystemFile(relative: String): String {
        val target = File(designSystemDir, relative.removePrefix("components/"))
        check(target.isFile) { "$relative not found under ${designSystemDir.absolutePath}" }
        return target.readText()
    }

    /** Every design-system `.kt` file (recursively) as (relative path, text) pairs. */
    fun designSystemSources(): List<Pair<String, String>> =
        nestedKotlinFiles(designSystemDir, includeTopLevel = true).filter {
            it.name in designSystemNames
        }.map { it.relativeTo(designSystemDir).invariantSeparatorsPath to it.readText() }

    /**
     * Concatenation of every `.kt` file under `ui/common/`, recursively (sorted by
     * relative path). Negative assertions run on it, so a component moved into a sub-folder must
     * stay covered instead of making them pass vacuously (plan §4.3).
     */
    fun components(): String {
        val dir = designSystemDir
        check(dir.isDirectory) { "ui/common/components not found under ${designSystemDir.absolutePath}" }
        val files =
            nestedKotlinFiles(dir, includeTopLevel = true).filter {
                it.name in
                    setOf(
                        "KireiButtons.kt",
                        "KireiComponentSupport.kt",
                        "KireiDialog.kt",
                        "KireiFeedback.kt",
                        "KireiLargeTopBar.kt",
                        "KireiListGroup.kt",
                        "KireiListRow.kt",
                        "KireiMenu.kt",
                        "KireiSearchField.kt",
                        "KireiSelectionControls.kt",
                        "KireiSheet.kt",
                        "KireiSlider.kt",
                        "KireiStatusChip.kt",
                        "KireiTextField.kt",
                    )
            }
        check(files.isNotEmpty()) { "no component sources under ${dir.absolutePath}" }
        return files.joinToString("\n") { it.readText() }
    }

    /**
     * Concatenation of every `.kt` file under `ui/` (recursively, sorted by file name so indexOf-based
     * slices resolve to the same first occurrence whichever page folder a file lives in), then the
     * design-system files sorted by relative path.
     */
    fun all(): String =
        uiFiles()
            .joinToString("\n") { it.readText() }

    /**
     * Name-sorted concatenation of the ui files whose name starts with [prefix]
     * (e.g. `group("ImmersiveHome")` reads `ImmersiveHome.kt`, `ImmersiveHomeCards.kt`, ...), so a
     * feature can be split across sibling files without breaking its wiring assertions.
     */
    fun group(prefix: String): String {
        val files = uiFiles().filter { it.name.startsWith(prefix) }
        check(files.isNotEmpty()) { "no ui file starts with $prefix under ${uiDir.absolutePath}" }
        return files.joinToString("\n") { it.readText() }
    }

    private fun File.isKotlinSource(): Boolean = isFile && extension == "kt" && !name.startsWith("._")

    /** Every ui Kotlin file, top-level and in the page folders (home/, library/, settings/, common/). */
    fun uiFiles(): List<File> =
        (uiDir.walkTopDown().filter { it.isKotlinSource() }.toList() + File(uiDir.parentFile, "KireiBoxApp.kt"))
            .sortedBy { it.name }

    private fun nestedKotlinFiles(
        root: File,
        includeTopLevel: Boolean = false,
    ): List<File> =
        root.walkTopDown()
            .filter { it.isKotlinSource() && (includeTopLevel || it.parentFile != root) }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
            .toList()
}
