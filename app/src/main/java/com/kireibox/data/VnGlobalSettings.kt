package com.kireibox.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Global defaults of the two Rust-hosted engines (SiglusEngine, FVP). Each engine keeps its own
 * copy so a device that only runs one of them well on Vulkan can pin the other to GL. They live
 * in the app's prefs; [com.kireibox.launch.VnEngineLauncher] copies them into the engine intent
 * because the engines run in their own processes.
 */
data class VnGlobalSettings(
    /** [BACKEND_AUTO], [BACKEND_VULKAN] or [BACKEND_GL]. */
    val backend: String = BACKEND_AUTO,
    val keepScreenOn: Boolean = true,
    /** Draw under the punch hole / notch; the engine letterboxes on the whole screen. */
    val fillCutout: Boolean = true,
    /** FVP: [ENCODING_AUTO] (guessed from the .hcb bytes), "sjis" or "gbk". */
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
        val ENCODINGS = listOf(ENCODING_AUTO, "sjis", "gbk")

        const val SCENE_AUTO = "auto"
        const val SCENE_ORIGINAL = "original"
        val SCENE_MODES = listOf(SCENE_AUTO, SCENE_ORIGINAL)

        private const val PREF_NAME = "kirei_vn_engines"

        private fun prefs(context: Context): SharedPreferences = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

        private fun prefix(engine: EngineType): String = if (engine == EngineType.FVP) "fvp_" else "siglus_"

        @JvmStatic
        fun load(
            context: Context,
            engine: EngineType,
        ): VnGlobalSettings {
            val p = prefs(context)
            val k = prefix(engine)
            val defaults = VnGlobalSettings()
            return VnGlobalSettings(
                backend = p.getString(k + "backend", null)?.takeIf { it in BACKENDS } ?: defaults.backend,
                keepScreenOn = p.getBoolean(k + "keep_screen_on", defaults.keepScreenOn),
                fillCutout = p.getBoolean(k + "fill_cutout", defaults.fillCutout),
                encoding = p.getString(k + "encoding", null)?.takeIf { it in ENCODINGS } ?: defaults.encoding,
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
