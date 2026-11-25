package com.kireibox.data

import android.content.Context
import java.io.File
import java.util.Locale

/**
 * Finds the KRKR launch file: the archive (or folder) that actually holds `startup.tjs`.
 *
 * Candidates are tried in the order krkr itself would use them on Windows — an exe with its own
 * archive, then data.xp3, then loose scripts in the folder — followed by the remaining archives
 * (one named after the game, then the largest, patches and asset packs last). Each one is opened
 * and its index read; the first that lists startup.tjs wins. When no index could be read the name
 * order alone decides, with an exe that did not prove itself kept behind data.xp3.
 */
object KrkrStartupLocator {
    const val DIRECTORY_TARGET = "[游戏目录]"

    data class Entry(
        /** Path relative to the game root, e.g. `data.xp3` or `chs/game.exe`. */
        val path: String,
        val size: Long,
        /** An exe that carries an XP3 archive (only these exes are worth passing). */
        val exe: Boolean = false,
    ) {
        val name: String get() = path.substringAfterLast('/').substringAfterLast('\\')
    }

    data class Pick(
        val target: String,
        val status: Xp3StartupProbe.Status,
    )

    /** Every candidate in try order (exe first, asset packs last); the launch target list for the UI. */
    @JvmStatic
    fun ordered(
        entries: List<Entry>,
        looseStartup: Boolean,
        folderName: String?,
    ): List<String> {
        val exes = ExeEntrySelector.rank(entries.filter(Entry::exe).map { ExeEntrySelector.Entry(it.name, it.size) }, folderName)
        val exePaths = exes.mapNotNull { name -> entries.firstOrNull { it.exe && it.name == name }?.path }
        val archives = entries.filterNot(Entry::exe)
        val best = Xp3EntrySelector.select(archives.map { Xp3EntrySelector.Entry(it.name, it.size) }, folderName, null)
        val rest =
            archives
                .sortedWith(
                    compareBy<Entry> { archiveTier(it, best) }
                        .thenByDescending { it.size }
                        .thenBy(String.CASE_INSENSITIVE_ORDER) { it.path },
                ).map(Entry::path)
        return buildList {
            addAll(exePaths)
            addAll(rest.takeWhile { archiveTierByPath(it, archives, best) <= 1 })
            if (looseStartup) add(DIRECTORY_TARGET)
            addAll(rest.dropWhile { archiveTierByPath(it, archives, best) <= 1 })
        }.distinct()
    }

    /**
     * The launch target: the first candidate whose index lists startup.tjs; otherwise the first
     * one that could not be read (an exe only after the archives), otherwise the first by name.
     */
    @JvmStatic
    fun locate(
        entries: List<Entry>,
        looseStartup: Boolean,
        folderName: String?,
        probe: (String) -> Xp3StartupProbe.Status,
    ): Pick? {
        val order = ordered(entries, looseStartup, folderName)
        if (order.isEmpty()) return null
        val statuses = LinkedHashMap<String, Xp3StartupProbe.Status>()
        for (target in order) {
            val status =
                if (target == DIRECTORY_TARGET) {
                    Xp3StartupProbe.Status.STARTUP
                } else {
                    runCatching { probe(target) }.getOrDefault(Xp3StartupProbe.Status.UNKNOWN)
                }
            if (status == Xp3StartupProbe.Status.STARTUP) return Pick(target, status)
            statuses[target] = status
        }
        val exePaths = entries.filter(Entry::exe).map(Entry::path).toSet()
        val unknown = statuses.filterValues { it == Xp3StartupProbe.Status.UNKNOWN }.keys
        val fallback =
            unknown.firstOrNull { it !in exePaths && !isAsset(it) } ?: unknown.firstOrNull { it !in exePaths }
                ?: unknown.firstOrNull() ?: order.firstOrNull { it !in exePaths && !isAsset(it) } ?: order.first()
        return Pick(fallback, statuses[fallback] ?: Xp3StartupProbe.Status.UNKNOWN)
    }

    /** Root-level launch candidates of a physical game folder. */
    @JvmStatic
    fun locate(root: File): Pick? {
        if (!root.isDirectory) return null
        val files = root.listFiles()?.filter(File::isFile).orEmpty()
        val entries =
            files.mapNotNull { file ->
                val lower = file.name.lowercase(Locale.ROOT)
                when {
                    lower.endsWith(".xp3") -> Entry(file.name, file.length())
                    KrkrBoundExe.isCandidateName(file.name) &&
                        runCatching { file.inputStream().use(KrkrBoundExe::isBound) }.getOrDefault(false) ->
                        Entry(file.name, file.length(), exe = true)
                    else -> null
                }
            }
        val looseStartup = files.any { it.name.equals(Xp3StartupProbe.STARTUP_SCRIPT, ignoreCase = true) }
        return locate(entries, looseStartup, root.name) { path -> Xp3StartupProbe.probe(File(root, path)) }
    }

    /** Same as [locate] for a library folder reached through SAF or the file system. */
    @JvmStatic
    fun locate(
        context: Context,
        root: StorageNode,
        entries: List<Entry>,
        looseStartup: Boolean,
    ): Pick? =
        locate(entries, looseStartup, root.name) { path ->
            var node: StorageNode? = root
            path.split('/').filter(String::isNotEmpty).forEach { part -> node = node?.findChild(part) }
            node?.let { Xp3StartupProbe.probe(context, it) } ?: Xp3StartupProbe.Status.UNKNOWN
        }

    private fun isAsset(path: String): Boolean = Xp3EntrySelector.isAssetName(path.substringAfterLast('/'))

    private fun isPatch(name: String): Boolean = name.lowercase(Locale.ROOT).startsWith("patch")

    /** 0 data.xp3, 1 the selector's pick, 2 other archives, 3 patches, 4 asset packs. */
    private fun archiveTier(
        entry: Entry,
        best: String?,
    ): Int =
        when {
            entry.name.equals("data.xp3", ignoreCase = true) -> 0
            best != null && entry.name.equals(best, ignoreCase = true) -> 1
            Xp3EntrySelector.isAssetName(entry.name) -> 4
            isPatch(entry.name) -> 3
            else -> 2
        }

    private fun archiveTierByPath(
        path: String,
        archives: List<Entry>,
        best: String?,
    ): Int = archives.firstOrNull { it.path == path }?.let { archiveTier(it, best) } ?: 2
}
