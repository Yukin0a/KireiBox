package com.kireibox.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class VnGlobalSettingsTest {
    @Test
    fun eachVisualArtsEngineOffersOnlyWhatGameLauncherAccepts() {
        // game_launcher's Nls::options: anything else silently falls back to Shift-JIS.
        assertEquals(listOf("auto", "sjis", "gbk", "big5", "utf8", "western", "korean"), VnGlobalSettings.encodingsFor(EngineType.REALLIVE))
        assertEquals(listOf("sjis", "gbk", "big5", "utf8"), VnGlobalSettings.encodingsFor(EngineType.AVG32))
        assertEquals(listOf("sjis", "gbk", "big5", "korean"), VnGlobalSettings.encodingsFor(EngineType.UK2))
        assertFalse("auto" in VnGlobalSettings.encodingsFor(EngineType.AVG32))
    }

    @Test
    fun defaultsUseEachEnginesFirstEncoding() {
        assertEquals("auto", VnGlobalSettings.defaultsFor(EngineType.REALLIVE).encoding)
        assertEquals("sjis", VnGlobalSettings.defaultsFor(EngineType.AVG32).encoding)
        assertEquals("sjis", VnGlobalSettings.defaultsFor(EngineType.UK2).encoding)
        assertEquals("auto", VnGlobalSettings.defaultsFor(EngineType.FVP).encoding)
    }
}
