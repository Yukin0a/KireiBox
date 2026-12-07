package com.kireibox.data
import android.content.Context

/** Source preferences shared by metadata search, cached covers and playtime sync. */
class MetadataSourceSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun visibleSource(gameId: Long): CoverSourceMode? {
        if (gameId <= 0) return null
        val raw = prefs.getString(KEY_VISIBLE_METADATA_SOURCE_PREFIX + gameId, null)
        return raw?.takeIf { it.isNotBlank() }?.let(CoverSourceMode::fromStored)
    }

    fun setVisibleSource(
        gameId: Long,
        source: CoverSourceMode?,
    ) {
        if (gameId <= 0) return
        val editor = prefs.edit()
        if (source == null) {
            editor.remove(KEY_VISIBLE_METADATA_SOURCE_PREFIX + gameId)
        } else {
            editor.putString(KEY_VISIBLE_METADATA_SOURCE_PREFIX + gameId, source.key)
        }
        editor.apply()
    }

    companion object {
        // Keep the exact YukiHub preference file so the Compose UI and native
        // engine/settings bridges read one authoritative set of options.
        const val PREFS_NAME = "yukihub_prefs"
        const val KEY_VISIBLE_METADATA_SOURCE_PREFIX = "visible_metadata_source_"
    }
}
