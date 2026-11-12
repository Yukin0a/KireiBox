package com.kireibox.launch

import android.content.Context
import android.content.Intent
import android.util.Log
import com.kireibox.data.EngineType
import com.yuki.engine.vn.FvpActivity
import com.yuki.engine.vn.SiglusActivity
import java.io.File

/** Intents and save folders for the Rust-hosted engines: SiglusEngine (siglus_rs) and FVP (rfvp). */
object VnEngineLauncher {
    private const val TAG = "VnEngineLauncher"
    const val PACKAGE_SIGLUS = "internal.siglus"
    const val PACKAGE_FVP = "internal.fvp"
    private const val TRANSLATION_DATA_DIR = "StartData/GameData/data"

    @JvmStatic
    fun buildIntent(
        context: Context,
        engine: EngineType,
        rootUri: String?,
    ): Intent {
        val root = gameDirectory(rootUri)
        check(root != null && File(root).isDirectory) { "找不到游戏目录" }
        val activity = if (engine == EngineType.SIGLUS) SiglusActivity::class.java else FvpActivity::class.java
        Log.i(TAG, "internal ${engine.name} root=$root")
        return Intent(context, activity).apply {
            putExtra("path", root)
            putExtra("gamePath", root)
            putExtra("rootUri", rootUri)
            putExtra("launchMode", if (engine == EngineType.SIGLUS) PACKAGE_SIGLUS else PACKAGE_FVP)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }

    /** The engine an `internal.*` package string stands for, or null for other engines. */
    @JvmStatic
    fun engineFor(packageName: String): EngineType? =
        when (packageName) {
            PACKAGE_SIGLUS -> EngineType.SIGLUS
            PACKAGE_FVP -> EngineType.FVP
            else -> null
        }

    @JvmStatic
    fun gameDirectory(rootUri: String?): String? = ScriptEngineLaunchers.stripFileScheme(ScriptEngineLaunchers.uriToFilePath(rootUri))?.trimEnd('/')

    /**
     * Where the engines keep saves: siglus_rs writes `savedata/` in the folder it opens (for a
     * translation patch over `StartData/GameData/data` that is the data folder), rfvp `save/` in
     * the game root.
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
            else -> File(translatedData ?: root, "savedata")
        }
    }

    private fun hasScenePck(root: File): Boolean = root.list()?.any { it.equals("Scene.pck", ignoreCase = true) } == true
}
