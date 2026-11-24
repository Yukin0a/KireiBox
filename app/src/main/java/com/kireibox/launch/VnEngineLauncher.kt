package com.kireibox.launch

import android.content.Context
import android.content.Intent
import android.util.Log
import com.kireibox.data.EngineType
import com.kireibox.data.VnGlobalSettings
import com.yuki.engine.vn.FramebufferVnActivity
import com.yuki.engine.vn.FvpActivity
import com.yuki.engine.vn.SiglusActivity
import com.yuki.engine.vn.VnGameActivity
import java.io.File

/**
 * Intents and save folders for the Rust-hosted engines: SiglusEngine, RealLive, AVG32 and UK2
 * (siglus_rs) and FVP (rfvp).
 */
object VnEngineLauncher {
    private const val TAG = "VnEngineLauncher"
    const val PACKAGE_SIGLUS = "internal.siglus"
    const val PACKAGE_FVP = "internal.fvp"
    const val PACKAGE_REALLIVE = "internal.reallive"
    const val PACKAGE_AVG32 = "internal.avg32"
    const val PACKAGE_UK2 = "internal.uk2"

    /** The engines siglus_rs's game_launcher runs frame by frame (FramebufferVnActivity). */
    @JvmField
    val FRAMEBUFFER_ENGINES = setOf(EngineType.REALLIVE, EngineType.AVG32, EngineType.UK2)
    private const val TRANSLATION_DATA_DIR = "StartData/GameData/data"

    @JvmStatic
    fun buildIntent(
        context: Context,
        engine: EngineType,
        rootUri: String?,
    ): Intent {
        val root = gameDirectory(rootUri)
        check(root != null && File(root).isDirectory) { "找不到游戏目录" }
        if (engine in FRAMEBUFFER_ENGINES) return buildFramebufferIntent(context, engine, root, rootUri)
        val activity = if (engine == EngineType.SIGLUS) SiglusActivity::class.java else FvpActivity::class.java
        val settings = VnGlobalSettings.load(context, engine)
        Log.i(TAG, "internal ${engine.name} root=$root backend=${settings.backend}")
        return Intent(context, activity).apply {
            putExtra("orientation", LauncherEngineOptions.orientation(context))
            if (settings.backend != VnGlobalSettings.BACKEND_AUTO) putExtra(VnGameActivity.EXTRA_BACKEND, settings.backend)
            putExtra(VnGameActivity.EXTRA_KEEP_SCREEN_ON, settings.keepScreenOn)
            putExtra(VnGameActivity.EXTRA_FILL_CUTOUT, settings.fillCutout)
            if (engine == EngineType.FVP) {
                putExtra(FvpActivity.EXTRA_NLS, settings.encoding)
                putExtra(FvpActivity.EXTRA_HIDPI_TEXT, settings.hidpiText)
                putExtra(FvpActivity.EXTRA_SYSTEM_FONT, settings.systemFont)
            } else {
                putExtra(SiglusActivity.EXTRA_PREFER_ORIGINAL, settings.sceneMode == VnGlobalSettings.SCENE_ORIGINAL)
            }
            putExtra("path", root)
            putExtra("gamePath", root)
            putExtra("rootUri", rootUri)
            putExtra("launchMode", if (engine == EngineType.SIGLUS) PACKAGE_SIGLUS else PACKAGE_FVP)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    private fun buildFramebufferIntent(
        context: Context,
        engine: EngineType,
        root: String,
        rootUri: String?,
    ): Intent {
        val settings = VnGlobalSettings.load(context, engine)
        Log.i(TAG, "internal ${engine.name} root=$root nls=${settings.encoding}")
        return Intent(context, FramebufferVnActivity::class.java).apply {
            putExtra("orientation", LauncherEngineOptions.orientation(context))
            putExtra(VnGameActivity.EXTRA_KEEP_SCREEN_ON, settings.keepScreenOn)
            putExtra(VnGameActivity.EXTRA_FILL_CUTOUT, settings.fillCutout)
            putExtra(FramebufferVnActivity.EXTRA_ENGINE_LABEL, engine.displayName)
            putExtra(FramebufferVnActivity.EXTRA_NLS, settings.encoding)
            putExtra("path", root)
            putExtra("gamePath", root)
            putExtra("rootUri", rootUri)
            putExtra("launchMode", packageFor(engine))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    @JvmStatic
    fun packageFor(engine: EngineType): String =
        when (engine) {
            EngineType.SIGLUS -> PACKAGE_SIGLUS
            EngineType.FVP -> PACKAGE_FVP
            EngineType.REALLIVE -> PACKAGE_REALLIVE
            EngineType.AVG32 -> PACKAGE_AVG32
            EngineType.UK2 -> PACKAGE_UK2
            else -> ""
        }

    /** The engine an `internal.*` package string stands for, or null for other engines. */
    @JvmStatic
    fun engineFor(packageName: String): EngineType? =
        when (packageName) {
            PACKAGE_SIGLUS -> EngineType.SIGLUS
            PACKAGE_FVP -> EngineType.FVP
            PACKAGE_REALLIVE -> EngineType.REALLIVE
            PACKAGE_AVG32 -> EngineType.AVG32
            PACKAGE_UK2 -> EngineType.UK2
            else -> null
        }

    @JvmStatic
    fun gameDirectory(rootUri: String?): String? = ScriptEngineLaunchers.stripFileScheme(ScriptEngineLaunchers.uriToFilePath(rootUri))?.trimEnd('/')

    /**
     * Where the engines keep saves: siglus_rs writes `savedata/` in the folder it opens (for a
     * translation patch over `StartData/GameData/data` that is the data folder), rfvp `save/` in
     * the game root, RealLive `savedata_rs/` in the game root. AVG32 and UK2 write their save files
     * loose into the game root: no folder of their own.
     */
    @JvmStatic
    fun saveDirectory(
        engine: EngineType,
        rootUri: String?,
    ): File? {
        val root = gameDirectory(rootUri)?.let(::File) ?: return null
        val translatedData = File(root, TRANSLATION_DATA_DIR).takeIf { File(it, "Gameexe.dat").isFile && !hasScenePck(root) }
        return when (engine) {
            EngineType.FVP -> File(root, "save")
            EngineType.REALLIVE -> File(root, "savedata_rs")
            EngineType.AVG32, EngineType.UK2 -> null
            else -> File(translatedData ?: root, "savedata")
        }
    }

    private fun hasScenePck(root: File): Boolean = root.list()?.any { it.equals("Scene.pck", ignoreCase = true) } == true
}
