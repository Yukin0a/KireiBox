package com.kireibox.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Global defaults of the Rust-hosted engines (SiglusEngine, FVP, and RealLive / AVG32 / UK2 through
 * siglus_rs's game_launcher). Each engine keeps its own copy so a device that only runs one of them
 * well on Vulkan can pin the other to GL, and a Chinese patch of one VisualArt's engine does not
 * change the encoding of another. They live
 * in the app's prefs; [com.kireibox.launch.VnEngineLauncher] copies them into the engine intent
 * because the engines run in their own processes.
 */
data class VnGlobalSettings(
    /** [BACKEND_AUTO], [BACKEND_VULKAN] or [BACKEND_GL]. */
    val backend: String = BACKEND_AUTO,
    val keepScreenOn: Boolean = true,
    /** Draw under the punch hole / notch; the engine letterboxes on the whole screen. */
    val fillCutout: Boolean = true,
    /**
     * Text encoding, from [encodingsFor]. FVP: [ENCODING_AUTO] guesses from the .hcb bytes.
     * RealLive: [ENCODING_AUTO] uses what RLdev recorded in the scenarios. AVG32 / UK2 have no
     * auto and default to Shift-JIS.
     */
    val encoding: String = ENCODING_AUTO,
    /** FVP: render text at screen resolution instead of the game's. */
    val hidpiText: Boolean = true,
    /** FVP: fall back to the system CJK font for glyphs the game font lacks. */
    val systemFont: Boolean = true,
    /** Siglus: [SCENE_AUTO] prefers a translation patch's scene.chs/cht; [SCENE_ORIGINAL] runs Scene.pck. */
    val sceneMode: String = SCENE_AUTO,
) {
    companion object {
        const val BACKEND_AUTO = "auto"
        const val BACKEND_VULKAN = "vulkan"
        const val BACKEND_GL = "gl"
        val BACKENDS = listOf(BACKEND_AUTO, BACKEND_VULKAN, BACKEND_GL)

        const val ENCODING_AUTO = "auto"
        const val ENCODING_SJIS = "sjis"
        val ENCODINGS = listOf(ENCODING_AUTO, ENCODING_SJIS, "gbk")

        /** The encodings an engine understands, default first (game_launcher's Nls::options). */
        @JvmStatic
        fun encodingsFor(engine: EngineType): List<String> =
            when (engine) {
                EngineType.REALLIVE -> listOf(ENCODING_AUTO, ENCODING_SJIS, "gbk", "big5", "utf8", "western", "korean")
                EngineType.AVG32 -> listOf(ENCODING_SJIS, "gbk", "big5", "utf8")
                EngineType.UK2 -> listOf(ENCODING_SJIS, "gbk", "big5", "korean")
                else -> ENCODINGS
            }

        @JvmStatic
        fun defaultsFor(engine: EngineType): VnGlobalSettings = VnGlobalSettings(encoding = encodingsFor(engine).first())

        const val SCENE_AUTO = "auto"
        const val SCENE_ORIGINAL = "original"
        val SCENE_MODES = listOf(SCENE_AUTO, SCENE_ORIGINAL)

        private const val PREF_NAME = "kirei_vn_engines"

        private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

        private fun prefix(engine: EngineType): String =
            when (engine) {
                EngineType.FVP -> "fvp_"
                EngineType.REALLIVE -> "reallive_"
                EngineType.AVG32 -> "avg32_"
                EngineType.UK2 -> "uk2_"
                else -> "siglus_"
            }

        @JvmStatic
        fun load(
            context: Context,
            engine: EngineType,
        ): VnGlobalSettings {
            val p = prefs(context)
            val k = prefix(engine)
            val defaults = defaultsFor(engine)
            val encodings = encodingsFor(engine)
            return VnGlobalSettings(
                backend = p.getString(k + "backend", null)?.takeIf { it in BACKENDS } ?: defaults.backend,
                keepScreenOn = p.getBoolean(k + "keep_screen_on", defaults.keepScreenOn),
                fillCutout = p.getBoolean(k + "fill_cutout", defaults.fillCutout),
                encoding = p.getString(k + "encoding", null)?.takeIf { it in encodings } ?: defaults.encoding,
                hidpiText = p.getBoolean(k + "hidpi_text", defaults.hidpiText),
                systemFont = p.getBoolean(k + "system_font", defaults.systemFont),
                sceneMode = p.getString(k + "scene_mode", null)?.takeIf { it in SCENE_MODES } ?: defaults.sceneMode,
            )
        }

        @JvmStatic
        fun save(
            context: Context,
            engine: EngineType,
            settings: VnGlobalSettings,
        ) {
            val k = prefix(engine)
            prefs(context).edit()
                .putString(k + "backend", settings.backend)
                .putBoolean(k + "keep_screen_on", settings.keepScreenOn)
                .putBoolean(k + "fill_cutout", settings.fillCutout)
                .putString(k + "encoding", settings.encoding)
                .putBoolean(k + "hidpi_text", settings.hidpiText)
                .putBoolean(k + "system_font", settings.systemFont)
                .putString(k + "scene_mode", settings.sceneMode)
                .apply()
        }
    }
}
