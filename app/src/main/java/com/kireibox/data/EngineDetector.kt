package com.kireibox.data

import android.util.Log
import androidx.documentfile.provider.DocumentFile
import java.util.Locale

/** Feature detector for KireiBox's built-in visual-novel engines. */
object EngineDetector {
    private const val TAG = "EngineDetector"

    class Result {
        @JvmField var engine: EngineType = EngineType.UNKNOWN

        @JvmField var confidence: Int = 0

        @JvmField var launchTarget: String = ""

        @JvmField var xp3Candidates: MutableList<String> = ArrayList()
    }

    @JvmStatic
    fun detect(dir: DocumentFile?): Result = detect(dir, 2)

    @JvmStatic
    fun detect(
        dir: DocumentFile?,
        featureDepth: Int,
    ): Result = detect(dir, featureDepth, null)

    @JvmStatic
    fun detect(
        dir: DocumentFile?,
        featureDepth: Int,
        rootFiles: Array<DocumentFile>?,
    ): Result {
        if (dir == null) return Result()
        return detect(
            StorageNodes.fromDocument(dir),
            featureDepth,
            rootFiles?.map { StorageNodes.fromDocument(it) },
        )
    }

    /**
     * [boundExe] tells whether a root-level exe carries its own XP3 archive (a KRKR 汉化 or
     * single-exe build); such an exe makes the folder a KRKR game and becomes its launch file.
     */
    @JvmStatic
    fun detect(
        dir: StorageNode?,
        featureDepth: Int = 2,
        rootFiles: List<StorageNode>? = null,
        startupProbe: ((StorageNode) -> Xp3StartupProbe.Status)? = null,
        boundExe: ((StorageNode) -> Boolean)? = null,
    ): Result {
        val result = Result()
        if (dir == null) return result
        val features = FeatureState()
        collectFeatures(dir, "", "", 1, featureDepth.coerceIn(1, 4), features, rootFiles)
        if (features.empty) return result

        features.xp3Files.sortWith(String.CASE_INSENSITIVE_ORDER)
        val firstXp3 = selectFirstXp3(features, dir.name)
        val krkrExes by lazy { boundExes(features, dir.name, boundExe) }

        val tyranoRuntime =
            features.hasTyranoDir || features.hasDataDir ||
                "tyrano.css" in features.names || "tyrano.base.js" in features.names ||
                "tyrano/tyrano.css" in features.relativeNames ||
                "tyrano/tyrano.base.js" in features.relativeNames
        val electronWrapper =
            features.hasResourcesDir &&
                (features.hasAppAsar || features.hasPackageJson || features.hasElectronPak)
        // SiglusEngine: Scene.pck (+ Gameexe.dat), a translation patch's scene.chs over the
        // original data, or the original layout spotted by its g00 image folder / launcher exe.
        val siglusExe = features.hasSiglusExe
        val siglusRuntime =
            features.hasScenePck ||
                (features.hasLocalizedScene && (features.hasGameexe || siglusExe || features.hasNestedSiglusData)) ||
                (features.hasGameexe && (features.hasG00Dir || siglusExe))
        val fvpRuntime = features.hasHcb
        // VisualArt's engines (siglus_rs game_launcher): UK2 by its config or MES scripts; AVG32 and
        // RealLive by Gameexe.ini + SEEN.TXT, told apart by AVG32's PDT image folder / RealLive's g00.
        val uk2Runtime = features.hasUk2Config || features.hasMesScript
        val seenRuntime = features.hasGameexeIni && features.hasSeen
        val artemisRuntime =
            (features.hasSystemIni && features.hasFirstIet) ||
                features.hasRootPfs || features.hasAnyPfsFile

        when {
            features.hasIndex && tyranoRuntime -> score(result, EngineType.TYRANO, 96, "[游戏目录]")
            features.hasAppAsar -> score(result, EngineType.TYRANO, 82, "[游戏目录]")
            features.hasIndex && !electronWrapper -> score(result, EngineType.TYRANO, 70, "[游戏目录]")
            artemisRuntime ->
                score(
                    result,
                    EngineType.ARTEMIS,
                    if ((features.hasSystemIni && features.hasFirstIet) || features.hasRootPfs) 95 else 90,
                    "[游戏目录]",
                )
            siglusRuntime ->
                score(
                    result,
                    EngineType.SIGLUS,
                    when {
                        features.hasScenePck && features.hasGameexe -> 97
                        features.hasScenePck || features.hasLocalizedScene -> 92
                        else -> 86
                    },
                    "[游戏目录]",
                )
            fvpRuntime -> score(result, EngineType.FVP, if (features.hasFvpArchive) 96 else 88, "[游戏目录]")
            uk2Runtime -> score(result, EngineType.UK2, if (features.hasUk2Config) 94 else 86, "[游戏目录]")
            seenRuntime && features.hasPdt && !features.hasG00Dir -> score(result, EngineType.AVG32, 92, "[游戏目录]")
            seenRuntime -> score(result, EngineType.REALLIVE, if (features.hasG00Dir) 94 else 88, "[游戏目录]")
            firstXp3 != null || features.hasStartupTjs || features.hasConfigTjs || krkrExes.isNotEmpty() -> {
                val located = startupProbe?.let { locateKrkrStartup(features, dir.name, krkrExes, it) }
                val entry = located?.target ?: krkrExes.firstOrNull() ?: firstXp3
                score(result, EngineType.KIRIKIRI, if (entry != null) 95 else 80, entry ?: "[游戏目录]")
                result.xp3Candidates.addAll(krkrExes)
                when {
                    features.dataXp3 == null && features.xp3Files.size > 1 -> result.xp3Candidates.addAll(features.xp3Files)
                    krkrExes.isNotEmpty() && firstXp3 != null -> result.xp3Candidates.add(firstXp3)
                }
            }
            features.hasOnsScript || features.hasOnsArchive ->
                score(
                    result,
                    EngineType.ONS,
                    if (features.hasOnsScript) 90 else 70,
                    "[游戏目录]",
                )
        }
        return result
    }

    private class FeatureState {
        var empty = true
        val names = HashSet<String>()
        val relativeNames = HashSet<String>()
        val xp3Files = ArrayList<String>()
        val xp3Sizes = HashMap<String, Long>()
        var dataXp3: String? = null
        var hasIndex = false
        var hasTyranoDir = false
        var hasDataDir = false
        var hasResourcesDir = false
        var hasStartupTjs = false
        var hasConfigTjs = false
        var hasSystemIni = false
        var hasFirstIet = false
        var hasRootPfs = false
        var hasAnyPfsFile = false
        var hasScenePck = false
        var hasLocalizedScene = false
        var hasGameexe = false
        var hasHcb = false
        var hasFvpArchive = false
        var hasG00Dir = false
        var hasSiglusExe = false
        var hasNestedSiglusData = false
        var hasGameexeIni = false
        var hasSeen = false
        var hasPdt = false
        var hasUk2Config = false
        var hasMesScript = false
        var hasOnsScript = false
        var hasOnsArchive = false
        var hasAppAsar = false
        var hasPackageJson = false
        var hasElectronPak = false
        val rootExes = ArrayList<StorageNode>()
        val xp3Nodes = HashMap<String, StorageNode>()
        var hasRootStartupTjs = false
    }

    private fun collectFeatures(
        dir: StorageNode?,
        lowerPrefix: String,
        originalPrefix: String,
        level: Int,
        maxLevel: Int,
        state: FeatureState,
        knownFiles: List<StorageNode>?,
    ) {
        val files =
            try {
                if (dir?.isDirectory != true) return
                knownFiles ?: dir.children()
            } catch (error: Throwable) {
                Log.w(TAG, "feature scan failed uri=${safeUri(dir)}", error)
                return
            }
        for (file in files) {
            val original = safeName(file)
            val lower = original.lowercase(Locale.ROOT)
            if (lower.isEmpty()) continue
            val relative = if (lowerPrefix.isEmpty()) lower else "$lowerPrefix/$lower"
            val originalRelative = if (originalPrefix.isEmpty()) original else "$originalPrefix/$original"
            state.empty = false
            state.names += lower
            state.relativeNames += relative

            if (file.isDirectory) {
                if (lower == "tyrano") state.hasTyranoDir = true
                if (lower == "data") state.hasDataDir = true
                if (lower == "resources") state.hasResourcesDir = true
                if (level == 1 && lower == "g00") state.hasG00Dir = true
                // Translation patches keep the original Siglus data in StartData/GameData/data.
                if (level == 1 && lower == "startdata") state.hasNestedSiglusData = true
                if (level <= 2 && lower == "pdt") state.hasPdt = true
                if (level < maxLevel && lower in FEATURE_DIRECTORIES) {
                    collectFeatures(file, relative, originalRelative, level + 1, maxLevel, state, null)
                }
                continue
            }
            if (!file.isFile) continue

            if (lower == "index.html" || lower == "index.htm") state.hasIndex = true
            if (lower == "startup.tjs") state.hasStartupTjs = true
            if (level == 1 && lower == "startup.tjs") state.hasRootStartupTjs = true
            if (lower == "config.tjs") state.hasConfigTjs = true
            if (lower == "system.ini") state.hasSystemIni = true
            if (relative == "system/first.iet" || relative.endsWith("/system/first.iet")) state.hasFirstIet = true
            if (lower == "root.pfs") state.hasRootPfs = true
            if (lower.endsWith(".pfs")) state.hasAnyPfsFile = true
            if (level == 1) {
                // SiglusEngine: Scene.pck + Gameexe.dat; translation patches may rename both
                // (scene.chs / Gameexe.chs). FVP: the .hcb script and its .bin archives.
                if (lower == "scene.pck") state.hasScenePck = true
                if (lower in SIGLUS_LOCALIZED_SCENES) state.hasLocalizedScene = true
                if (lower.startsWith("gameexe") && !lower.endsWith(".ini")) state.hasGameexe = true
                if (lower.endsWith(".hcb")) state.hasHcb = true
                if (lower in FVP_ARCHIVES) state.hasFvpArchive = true
                if (lower.startsWith("siglusengine") && lower.endsWith(".exe")) state.hasSiglusExe = true
                if (lower == "gameexe.ini") state.hasGameexeIni = true
                if (lower == "uk2.cfg") state.hasUk2Config = true
                if (lower.endsWith(".mes")) state.hasMesScript = true
            }
            // SEEN.TXT (or loose SEEN0001.TXT scenes) sits in the root or DAT/.
            if (level <= 2 && lower.startsWith("seen") && lower.endsWith(".txt")) state.hasSeen = true
            if (lower.endsWith(".pdt")) state.hasPdt = true
            if (lower in ONS_SCRIPTS) state.hasOnsScript = true
            if (lower.endsWith(".nsa") || lower.endsWith(".sar") || lower.endsWith(".ns2")) state.hasOnsArchive = true
            if (lower == "app.asar" || relative.endsWith("/app.asar")) state.hasAppAsar = true
            if (lower == "package.json" || relative.endsWith("/package.json")) state.hasPackageJson = true
            if (lower.startsWith("chrome_") && lower.endsWith(".pak")) state.hasElectronPak = true
            if (level == 1 && lower.endsWith(".exe")) state.rootExes += file
            if (lower.endsWith(".xp3")) {
                state.xp3Files += originalRelative
                state.xp3Sizes[originalRelative] = runCatching { file.size }.getOrDefault(0L)
                state.xp3Nodes[originalRelative] = file
                if (lower == "data.xp3" && state.dataXp3 == null) state.dataXp3 = originalRelative
            }
        }
    }

    /** Root exes that hold an XP3 archive, the likeliest launch file first (a Chinese build before the original). */
    private fun boundExes(
        features: FeatureState,
        folderName: String?,
        boundExe: ((StorageNode) -> Boolean)?,
    ): List<String> {
        if (boundExe == null) return emptyList()
        val bound =
            features.rootExes
                .filter { !ExeEntrySelector.isAuxiliary(safeName(it)) && runCatching { boundExe(it) }.getOrDefault(false) }
                .map { ExeEntrySelector.Entry(safeName(it), runCatching { it.size }.getOrDefault(0L)) }
        return ExeEntrySelector.rank(bound, folderName)
    }

    /** The launch file that really holds startup.tjs, read from the archives' indexes. */
    private fun locateKrkrStartup(
        features: FeatureState,
        folderName: String?,
        krkrExes: List<String>,
        probe: (StorageNode) -> Xp3StartupProbe.Status,
    ): KrkrStartupLocator.Pick? {
        val exeNodes = features.rootExes.filter { safeName(it) in krkrExes }.associateBy(::safeName)
        val entries =
            exeNodes.map { (name, node) -> KrkrStartupLocator.Entry(name, runCatching { node.size }.getOrDefault(0L), exe = true) } +
                features.xp3Files.map { KrkrStartupLocator.Entry(it, features.xp3Sizes[it] ?: 0L) }
        return KrkrStartupLocator.locate(entries, features.hasRootStartupTjs, folderName) { path ->
            (exeNodes[path] ?: features.xp3Nodes[path])?.let(probe) ?: Xp3StartupProbe.Status.UNKNOWN
        }
    }

    private fun selectFirstXp3(
        features: FeatureState,
        folderName: String?,
    ): String? {
        val entries =
            features.xp3Files.map { relative ->
                Xp3EntrySelector.Entry(
                    name = relative.substringAfterLast('/'),
                    size = features.xp3Sizes[relative] ?: 0L,
                )
            }
        val picked = Xp3EntrySelector.select(entries, folderName, null) ?: return null
        return features.xp3Files.firstOrNull { it.substringAfterLast('/').equals(picked, ignoreCase = true) }
    }

    private fun safeName(file: StorageNode?): String = runCatching { file?.name.orEmpty() }.getOrDefault("")

    private fun safeUri(file: StorageNode?): String = runCatching { file?.uri?.toString().orEmpty() }.getOrDefault("unknown")

    private fun score(
        result: Result,
        engine: EngineType,
        confidence: Int,
        launchTarget: String,
    ) {
        if (confidence <= result.confidence) return
        result.engine = engine
        result.confidence = confidence
        result.launchTarget = launchTarget
    }

    private val FEATURE_DIRECTORIES = setOf("resources", "app", "tyrano", "data", "scenario", "system", "dat")
    private val SIGLUS_LOCALIZED_SCENES = setOf("scene.chs", "scene.cht", "scene.chj")
    private val FVP_ARCHIVES =
        setOf(
            "graph.bin", "graph_bg.bin", "graph_bs.bin", "graph_fc.bin", "graph_vis.bin",
            "voice.bin", "bgm.bin", "se.bin", "movie.bin", "sysgraph.bin",
        )
    private val ONS_SCRIPTS = setOf("0.txt", "00.txt", "nscr_sec.dat", "nscript.dat", "onscript.nt2", "onscript.nt3")
}
