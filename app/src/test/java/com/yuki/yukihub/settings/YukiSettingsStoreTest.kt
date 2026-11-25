package com.yuki.yukihub.settings

import android.content.SharedPreferences
import com.kireibox.data.HomePresentationMode
import com.kireibox.data.ImmersiveBackdropStyle
import com.kireibox.data.ImmersiveFxPreset
import com.kireibox.data.ImmersiveGalleryAutoSource
import com.kireibox.data.ImmersiveGallerySettings
import com.kireibox.data.ImmersiveVisualSettings
import com.kireibox.data.ImmersiveVisualSettingsStore
import com.kireibox.data.MotionMode
import com.kireibox.data.SpotlightSelectionMode
import com.kireibox.data.SpotlightSource
import com.kireibox.data.SpotlightStrategy
import com.kireibox.data.YukiSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YukiSettingsStoreTest {
    @Test fun `simplified launcher migrates removed cover choices once without changing manual blur`() {
        val prefs = fakePrefs()
        prefs.edit().putString(YukiSettingsStore.KEY_METADATA_SOURCE, "vndb")
            .putBoolean(YukiSettingsStore.KEY_COVER_HYBRID_AUTO_MATCH, false)
            .putBoolean(YukiSettingsStore.KEY_COVER_STRICT_L2, true)
            .putBoolean(YukiSettingsStore.KEY_COVER_AUTO_MATCH_WIFI_ONLY, true).apply()
        val store = YukiSettingsStore(prefs)
        store.setNsfwBlurEnabled(false)
        store.markNsfwDetected(17)
        store.applySimplifiedCoverDefaults()
        val first = store.snapshot()
        assertEquals("nextmoe", first.metadataSource)
        assertTrue(first.coverHybridAutoMatch)
        assertFalse(first.coverStrictL2)
        assertFalse(first.coverAutoMatchWifiOnly)
        assertFalse(first.nsfwBlurEnabled)
        assertTrue(store.wasNsfwDetected(17))
        assertFalse(store.followsAutomaticCoverRating(17))
        prefs.edit().putString(YukiSettingsStore.KEY_METADATA_SOURCE, "bangumi").apply()
        store.applySimplifiedCoverDefaults()
        assertEquals("bangumi", store.snapshot().metadataSource)
    }

    @Test fun `default source is anonymous NextMoe and an explicit Bangumi choice survives`() {
        val prefs = fakePrefs()
        assertEquals("nextmoe", YukiSettingsStore(prefs).snapshot().metadataSource)
        prefs.edit().putString(YukiSettingsStore.KEY_METADATA_SOURCE, "bangumi").apply()
        assertEquals("bangumi", YukiSettingsStore(prefs).snapshot().metadataSource)
    }

    @Test fun `manual nsfw choice overrides automatic image tracking`() {
        val store = YukiSettingsStore(fakePrefs())
        store.markAutomaticCoverRating(1)
        assertTrue(store.followsAutomaticCoverRating(1))
        store.markNsfwDetected(1)
        assertFalse(store.followsAutomaticCoverRating(1))
        assertTrue(store.wasNsfwDetected(1))
    }

    // --- In-memory fake SharedPreferences for JVM round-trip tests ---

    private fun fakePrefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        return object : SharedPreferences {
            override fun getAll(): Map<String, *> = store.toMap()

            override fun getString(
                key: String?,
                defValue: String?,
            ): String? = store[key] as? String ?: defValue

            @Suppress("UNCHECKED_CAST")
            override fun getStringSet(
                key: String?,
                defValues: MutableSet<String>?,
            ): MutableSet<String>? = store[key] as? MutableSet<String> ?: defValues

            override fun getInt(
                key: String?,
                defValue: Int,
            ): Int = store[key] as? Int ?: defValue

            override fun getLong(
                key: String?,
                defValue: Long,
            ): Long = store[key] as? Long ?: defValue

            override fun getFloat(
                key: String?,
                defValue: Float,
            ): Float = store[key] as? Float ?: defValue

            override fun getBoolean(
                key: String?,
                defValue: Boolean,
            ): Boolean = store[key] as? Boolean ?: defValue

            override fun contains(key: String?): Boolean = store.containsKey(key)

            override fun edit(): SharedPreferences.Editor {
                val edits = mutableMapOf<String, Any?>()
                return object : SharedPreferences.Editor {
                    override fun putString(
                        key: String?,
                        value: String?,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = value
                        return this
                    }

                    override fun putStringSet(
                        key: String?,
                        values: MutableSet<String>?,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = values
                        return this
                    }

                    override fun putInt(
                        key: String?,
                        value: Int,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = value
                        return this
                    }

                    override fun putLong(
                        key: String?,
                        value: Long,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = value
                        return this
                    }

                    override fun putFloat(
                        key: String?,
                        value: Float,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = value
                        return this
                    }

                    override fun putBoolean(
                        key: String?,
                        value: Boolean,
                    ): SharedPreferences.Editor {
                        if (key != null) edits[key] = value
                        return this
                    }

                    override fun remove(key: String?): SharedPreferences.Editor {
                        if (key != null) edits[key] = null
                        return this
                    }

                    override fun clear(): SharedPreferences.Editor {
                        edits.clear()
                        return this
                    }

                    override fun commit(): Boolean {
                        store.putAll(edits)
                        return true
                    }

                    override fun apply() {
                        store.putAll(edits)
                    }
                }
            }

            override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}

            override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        }
    }

    // --- Snapshot data class default-value tests ---

    @Test fun activeMetadataSelectionsSurviveAndOnlyRetiredSourcesFallBack() {
        listOf("vndb", "bangumi", "nextmoe", "hikarinagi").forEach {
            assertEquals(it, YukiSettingsStore.normalizeMetadataSource(it))
        }
        listOf("ymgal", "bangumi_mirror").forEach {
            assertEquals("bangumi", YukiSettingsStore.normalizeMetadataSource(it))
        }
    }

    @Test fun unknownSourceUsesNextmoe() {
        listOf(null, "unknown").forEach { assertEquals("nextmoe", YukiSettingsStore.normalizeMetadataSource(it)) }
    }

    @Test
    fun `nsfw blur defaults on and persists global changes`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertTrue(store.snapshot().nsfwBlurEnabled)
        store.setNsfwBlurEnabled(false)
        assertFalse(YukiSettingsStore(prefs).snapshot().nsfwBlurEnabled)
        store.setNsfwBlurEnabled(true)
        assertTrue(YukiSettingsStore(prefs).snapshot().nsfwBlurEnabled)
    }

    @Test
    fun `cover hybrid auto match defaults on and round-trips through the persisted key`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertTrue(store.snapshot().coverHybridAutoMatch)
        store.setCoverHybridAutoMatch(false)
        assertFalse(YukiSettingsStore(prefs).snapshot().coverHybridAutoMatch)
        assertEquals(false, prefs.getBoolean("cover_hybrid_auto_match", true))
        store.setCoverHybridAutoMatch(true)
        assertTrue(YukiSettingsStore(prefs).snapshot().coverHybridAutoMatch)
    }

    @Test
    fun `strict l2 defaults off and round-trips through the persisted key`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertFalse(store.coverStrictL2())
        assertFalse(store.snapshot().coverStrictL2)
        store.setCoverStrictL2(true)
        assertTrue(YukiSettingsStore(prefs).coverStrictL2())
        assertTrue(YukiSettingsStore(prefs).snapshot().coverStrictL2)
        assertEquals(true, prefs.getBoolean("cover_strict_l2", false))
    }

    @Test
    fun `wifi only auto match defaults off and round-trips through the persisted key`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertFalse(store.coverAutoMatchWifiOnly())
        assertFalse(store.snapshot().coverAutoMatchWifiOnly)
        store.setCoverAutoMatchWifiOnly(true)
        assertTrue(YukiSettingsStore(prefs).coverAutoMatchWifiOnly())
        assertTrue(YukiSettingsStore(prefs).snapshot().coverAutoMatchWifiOnly)
        assertEquals(true, prefs.getBoolean("cover_auto_match_wifi_only", false))
    }

    @Test
    fun `no match store defaults empty and round-trips the raw payload`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertEquals("", store.coverNoMatchStore())
        assertEquals("", store.snapshot().coverNoMatchStore)
        store.setCoverNoMatchStore("[\"7:123\"]")
        assertEquals("[\"7:123\"]", YukiSettingsStore(prefs).coverNoMatchStore())
        assertEquals("[\"7:123\"]", YukiSettingsStore(prefs).snapshot().coverNoMatchStore)
    }

    @Test
    fun `nsfw detection marker is isolated per game and survives recreation`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertFalse(store.wasNsfwDetected(41L))
        store.markNsfwDetected(41L)

        assertTrue(YukiSettingsStore(prefs).wasNsfwDetected(41L))
        assertFalse(YukiSettingsStore(prefs).wasNsfwDetected(42L))
        assertEquals("nsfw_detected_41", YukiSettingsStore.nsfwDetectionKey(41L))
    }

    @Test
    fun `snapshot homePresentationMode defaults to immersive`() {
        val snap =
            YukiSettingsStore.Snapshot(
                scanRoots = emptyList(),
                scanRootEnabled = emptyList(),
                useBuiltinFileChooser = false,
                startupScanDepth = 1,
                autoScanOnStartup = false,
                sortMode = "",
                engineLabelPosition = "",
                metadataSource = "",
                bangumiToken = "",
                krEngineVersion = "",
                krCompatMode = false,
                krSkipStartupInfoDialog = false,
                artemisScopedSaveDir = false,
                tyranoScopedSaveDir = false,
                darkMode = false,
                motionMode = MotionMode.AUTO,
                reducedMotion = false,
                reducedTransparency = false,
                increasedContrast = false,
            )
        assertEquals(HomePresentationMode.IMMERSIVE, snap.homePresentationMode)
    }

    @Test
    fun `snapshot explicit homePresentationMode is stored`() {
        val snap =
            YukiSettingsStore.Snapshot(
                scanRoots = emptyList(),
                scanRootEnabled = emptyList(),
                useBuiltinFileChooser = false,
                startupScanDepth = 1,
                autoScanOnStartup = false,
                sortMode = "",
                engineLabelPosition = "",
                metadataSource = "",
                bangumiToken = "",
                krEngineVersion = "",
                krCompatMode = false,
                krSkipStartupInfoDialog = false,
                artemisScopedSaveDir = false,
                tyranoScopedSaveDir = false,
                darkMode = false,
                motionMode = MotionMode.AUTO,
                reducedMotion = false,
                reducedTransparency = false,
                increasedContrast = false,
                homePresentationMode = HomePresentationMode.COMPONENTS,
            )
        assertEquals(HomePresentationMode.COMPONENTS, snap.homePresentationMode)
    }

    // --- KEY constant tests ---

    @Test
    fun `settings key is the persisted contract`() {
        assertEquals("kireibox_home_presentation_mode", YukiSettingsStore.KEY_HOME_PRESENTATION_MODE)
        assertEquals("kireibox_immersive_gallery_auto", YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO)
        assertEquals(
            "kireibox_immersive_play_time_visible",
            YukiSettingsStore.KEY_IMMERSIVE_PLAY_TIME_VISIBLE,
        )
    }

    @Test
    fun `immersive play time visibility defaults on and survives store recreation`() {
        val prefs = fakePrefs()

        assertEquals(true, YukiSettingsStore(prefs).snapshot().immersivePlayTimeVisible)

        YukiSettingsStore(prefs).setImmersivePlayTimeVisible(false)
        assertEquals(false, YukiSettingsStore(prefs).snapshot().immersivePlayTimeVisible)

        YukiSettingsStore(prefs).setHomePresentationMode(HomePresentationMode.COMPONENTS)
        assertEquals(false, YukiSettingsStore(prefs).snapshot().immersivePlayTimeVisible)

        YukiSettingsStore(prefs).setImmersivePlayTimeVisible(true)
        assertEquals(true, YukiSettingsStore(prefs).snapshot().immersivePlayTimeVisible)
    }

    @Test
    fun `immersive gallery auto source defaults to the whole library and round-trips`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        // A fresh install shows every game (legacy mirror: RECENT_ALL), with no limit.
        assertEquals(ImmersiveGalleryAutoSource.RECENT_ALL, store.snapshot().immersiveGalleryAutoSource)
        assertEquals(SpotlightSource.ALL, store.snapshot().immersiveGallerySource)
        assertEquals(ImmersiveGallerySettings.ALL_COUNT, store.snapshot().immersiveGalleryCount)

        store.setImmersiveGalleryAutoSource(ImmersiveGalleryAutoSource.FAVORITES)
        assertEquals(ImmersiveGalleryAutoSource.FAVORITES, store.snapshot().immersiveGalleryAutoSource)
        assertEquals(
            "FAVORITES",
            prefs.getString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO, null),
        )

        store.setImmersiveGalleryAutoSource(ImmersiveGalleryAutoSource.RECENT_ALL)
        assertEquals(ImmersiveGalleryAutoSource.RECENT_ALL, store.snapshot().immersiveGalleryAutoSource)

        prefs.edit().putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO, "garbage").apply()
        assertEquals(ImmersiveGalleryAutoSource.RECENT_FIVE, store.snapshot().immersiveGalleryAutoSource)
    }

    // --- Real round-trip: setHomePresentationMode -> prefs -> snapshot ---

    @Test
    fun `setHomePresentationMode round-trip via fake prefs`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        // Default: no key set -> IMMERSIVE
        val snap1 = store.snapshot()
        assertEquals(HomePresentationMode.IMMERSIVE, snap1.homePresentationMode)

        // Set to COMPONENTS
        store.setHomePresentationMode(HomePresentationMode.COMPONENTS)
        val snap2 = store.snapshot()
        assertEquals(HomePresentationMode.COMPONENTS, snap2.homePresentationMode)

        // Set back to IMMERSIVE
        store.setHomePresentationMode(HomePresentationMode.IMMERSIVE)
        val snap3 = store.snapshot()
        assertEquals(HomePresentationMode.IMMERSIVE, snap3.homePresentationMode)
    }

    @Test
    fun `setHomePresentationMode persists across snapshot calls`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        store.setHomePresentationMode(HomePresentationMode.COMPONENTS)

        // Multiple snapshot calls should all return COMPONENTS
        repeat(3) {
            assertEquals(HomePresentationMode.COMPONENTS, store.snapshot().homePresentationMode)
        }

        // Change mid-stream
        store.setHomePresentationMode(HomePresentationMode.IMMERSIVE)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
    }

    // --- R1 correction: legacy key migration ---

    @Test
    fun `legacy immersive_cover alone migrates to immersive`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_landscape_home_style", "immersive_cover").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("immersive", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `legacy focus_poster alone migrates to immersive`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_landscape_home_style", "focus_poster").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("immersive", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `missing or unknown legacy style defaults to immersive`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("immersive", prefs.getString("kireibox_home_presentation_mode", null))

        val prefs2 = fakePrefs()
        prefs2.edit().putString("kireibox_landscape_home_style", "something_else").apply()
        val store2 = YukiSettingsStore(prefs2)
        assertEquals(HomePresentationMode.IMMERSIVE, store2.snapshot().homePresentationMode)
    }

    @Test
    fun `valid new components wins over legacy style`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_home_presentation_mode", "components").apply()
        prefs.edit().putString("kireibox_landscape_home_style", "immersive_cover").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.COMPONENTS, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("components", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `blank new key resolves immersive without consulting legacy`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_home_presentation_mode", "  ").apply()
        prefs.edit().putString("kireibox_landscape_home_style", "components").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("immersive", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `illegal new key resolves immersive without consulting legacy`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_home_presentation_mode", "banana").apply()
        prefs.edit().putString("kireibox_landscape_home_style", "components").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.IMMERSIVE, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("immersive", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `legacy components migrates to components when new key is absent`() {
        val prefs = fakePrefs()
        prefs.edit().putString("kireibox_landscape_home_style", "components").apply()
        val store = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.COMPONENTS, store.snapshot().homePresentationMode)
        store.migrateHomePresentationModeIfNeeded()
        assertEquals("components", prefs.getString("kireibox_home_presentation_mode", null))
    }

    @Test
    fun `setHomePresentationMode survives store recreation`() {
        val prefs = fakePrefs()
        YukiSettingsStore(prefs).setHomePresentationMode(HomePresentationMode.COMPONENTS)
        val recreated = YukiSettingsStore(prefs)
        assertEquals(HomePresentationMode.COMPONENTS, recreated.snapshot().homePresentationMode)
    }

    // --- Immersive gallery selection persistence ---

    @Test
    fun `snapshot immersive gallery defaults are backward compatible`() {
        val store = YukiSettingsStore(fakePrefs())
        val snap = store.snapshot()
        assertEquals(SpotlightSelectionMode.AUTOMATIC, snap.immersiveGalleryMode)
        assertEquals(emptyList<Long>(), snap.immersiveGalleryIds)
    }

    @Test
    fun `immersive gallery keys are the persisted contract`() {
        assertEquals("kireibox_immersive_gallery_mode", YukiSettingsStore.KEY_IMMERSIVE_GALLERY_MODE)
        assertEquals("kireibox_immersive_gallery_ids", YukiSettingsStore.KEY_IMMERSIVE_GALLERY_IDS)
    }

    @Test
    fun `immersive gallery selection survives store recreation`() {
        val prefs = fakePrefs()
        YukiSettingsStore(prefs).setImmersiveGalleryMode(SpotlightSelectionMode.MANUAL)
        YukiSettingsStore(prefs).setImmersiveGalleryIds(listOf(30L, 10L, 20L))
        val recreated = YukiSettingsStore(prefs)
        assertEquals(SpotlightSelectionMode.MANUAL, recreated.snapshot().immersiveGalleryMode)
        assertEquals(listOf(30L, 10L, 20L), recreated.snapshot().immersiveGalleryIds)
    }

    @Test
    fun `immersive gallery write normalizes invalid duplicates and cap`() {
        val store = YukiSettingsStore(fakePrefs())
        store.setImmersiveGalleryIds(listOf(0L, -3L, 7L, 7L, 1L, 2L, 3L, 4L, 5L, 6L))
        assertEquals(listOf(7L, 1L, 2L, 3L, 4L, 5L, 6L), store.snapshot().immersiveGalleryIds)
    }

    @Test
    fun `database duplicate merge remaps immersive gallery ids without duplicates`() {
        val store = YukiSettingsStore(fakePrefs())
        store.setImmersiveGalleryIds(listOf(30L, 20L, 10L))

        store.remapImmersiveGalleryIds(mapOf(30L to 10L, 20L to 10L))

        assertEquals(listOf(10L), store.snapshot().immersiveGalleryIds)
    }

    @Test
    fun `illegal stored immersive gallery values resolve to defaults`() {
        val prefs = fakePrefs()
        prefs.edit().putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_MODE, "garbage").apply()
        prefs.edit().putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_IDS, "x,,0,-1").apply()
        val snap = YukiSettingsStore(prefs).snapshot()
        assertEquals(SpotlightSelectionMode.AUTOMATIC, snap.immersiveGalleryMode)
        assertEquals(emptyList<Long>(), snap.immersiveGalleryIds)
    }

    @Test
    fun `legacy gallery settings migrate and canonical setters survive recreation`() {
        val prefs = fakePrefs()
        prefs.edit()
            .putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO, "RECENT_ALL")
            .putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_IDS, "9,2,9,8,7,6,5")
            .apply()

        YukiSettingsStore(prefs).migrateImmersiveGallerySettingsIfNeeded()
        val migrated = YukiSettingsStore(prefs).snapshot()
        assertEquals(SpotlightSource.RECENT, migrated.immersiveGallerySource)
        assertEquals(SpotlightStrategy.FIRST, migrated.immersiveGalleryStrategy)
        assertEquals(ImmersiveGallerySettings.ALL_COUNT, migrated.immersiveGalleryCount)
        assertEquals(listOf(9L, 2L, 8L, 7L, 6L, 5L), migrated.immersiveGalleryIds)

        YukiSettingsStore(prefs).setImmersiveGallerySource(SpotlightSource.ALL)
        YukiSettingsStore(prefs).setImmersiveGalleryStrategy(SpotlightStrategy.DAILY_RANDOM)
        YukiSettingsStore(prefs).setImmersiveGalleryCount(2)
        val recreated = YukiSettingsStore(prefs).snapshot()
        assertEquals(SpotlightSource.ALL, recreated.immersiveGallerySource)
        assertEquals(SpotlightStrategy.DAILY_RANDOM, recreated.immersiveGalleryStrategy)
        assertEquals(2, recreated.immersiveGalleryCount)
        assertEquals(ImmersiveGalleryAutoSource.RECENT_ALL, recreated.immersiveGalleryAutoSource)
    }

    @Test
    fun `old five-game default migrates once to the whole library but a picked source stays`() {
        val prefs = fakePrefs()
        prefs.edit().putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO, "RECENT_FIVE").apply()
        YukiSettingsStore(prefs).migrateImmersiveGallerySettingsIfNeeded()
        val migrated = YukiSettingsStore(prefs).snapshot()
        assertEquals(SpotlightSource.ALL, migrated.immersiveGallerySource)
        assertEquals(ImmersiveGallerySettings.ALL_COUNT, migrated.immersiveGalleryCount)

        // Once migrated, a later choice of 最近打开 · 5 is the user's and is kept.
        YukiSettingsStore(prefs).setImmersiveGallerySource(SpotlightSource.RECENT)
        YukiSettingsStore(prefs).setImmersiveGalleryCount(5)
        YukiSettingsStore(prefs).migrateImmersiveGallerySettingsIfNeeded()
        assertEquals(SpotlightSource.RECENT, YukiSettingsStore(prefs).snapshot().immersiveGallerySource)
        assertEquals(5, YukiSettingsStore(prefs).snapshot().immersiveGalleryCount)

        val favorites = fakePrefs()
        favorites.edit().putString(YukiSettingsStore.KEY_IMMERSIVE_GALLERY_AUTO, "FAVORITES").apply()
        YukiSettingsStore(favorites).migrateImmersiveGallerySettingsIfNeeded()
        assertEquals(SpotlightSource.FAVORITES, YukiSettingsStore(favorites).snapshot().immersiveGallerySource)
    }

    @Test
    fun `update metadata defaults are backward compatible`() {
        val snapshot = YukiSettingsStore(fakePrefs()).snapshot()

        assertEquals(0, snapshot.ignoredUpdateVersionCode)
        assertEquals("", snapshot.updateEtag)
        assertEquals(0L, snapshot.lastUpdateCheckAt)
    }

    @Test
    fun `update metadata survives store recreation`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)
        store.setIgnoredUpdateVersionCode(20)
        store.setUpdateEtag("release-etag")
        store.setLastUpdateCheckAt(123456789L)

        val recreated = YukiSettingsStore(prefs).snapshot()

        assertEquals(20, recreated.ignoredUpdateVersionCode)
        assertEquals("release-etag", recreated.updateEtag)
        assertEquals(123456789L, recreated.lastUpdateCheckAt)
    }

    @Test
    fun `update release cache survives process recreation and can be cleared`() {
        val prefs = fakePrefs()
        YukiSettingsStore(prefs).setUpdateReleaseCache("{\"releaseId\":13}")

        assertEquals("{\"releaseId\":13}", YukiSettingsStore(prefs).snapshot().updateReleaseCache)

        YukiSettingsStore(prefs).setUpdateReleaseCache("")
        assertEquals("", YukiSettingsStore(prefs).snapshot().updateReleaseCache)
    }

    @Test
    fun `file and SAF aliases replace one scan root in place`() {
        val store = YukiSettingsStore(fakePrefs())
        store.addOrReplaceScanRoot("file:///storage/emulated/0/Games")
        val change =
            store.addOrReplaceScanRoot(
                "content://com.android.externalstorage.documents/tree/primary%3AGames",
            )

        assertEquals(true, change?.replaced)
        assertEquals(
            listOf("content://com.android.externalstorage.documents/tree/primary%3AGames"),
            store.scanRoots(),
        )
        assertEquals(listOf(true), store.scanRootEnabled())
    }

    @Test
    fun `permission repair replaces requested root and removes colliding alias`() {
        val store = YukiSettingsStore(fakePrefs())
        store.replaceScanRoots(
            listOf(
                "file:///storage/emulated/0/Games",
                "content://com.android.externalstorage.documents/tree/primary%3AGames",
                "file:///storage/emulated/0/Other",
            ),
            listOf(true, false, true),
        )

        store.addOrReplaceScanRoot(
            "content://com.android.externalstorage.documents/tree/primary%3AGames",
            replacedUri = "file:///storage/emulated/0/Games",
        )

        assertEquals(2, store.scanRoots().size)
        assertEquals(1, store.scanRoots().count { it.contains("primary%3AGames") })
    }

    @Test
    fun `remove scan root uses canonical identity and keeps state arrays aligned`() {
        val store = YukiSettingsStore(fakePrefs())
        store.replaceScanRoots(
            listOf("file:///sdcard/Games", "file:///sdcard/Other"),
            listOf(false, true),
        )

        val removed =
            store.removeScanRoot(
                "content://com.android.externalstorage.documents/tree/primary%3AGames",
            )

        assertEquals(0, removed?.index)
        assertEquals(listOf("file:///sdcard/Other"), store.scanRoots())
        assertEquals(listOf(true), store.scanRootEnabled())
    }

    @Test
    fun `scan root migration keeps preferred SAF alias and merges enabled state`() {
        val store = YukiSettingsStore(fakePrefs())
        store.replaceScanRoots(
            listOf(
                "file:///storage/emulated/0/Games",
                "content://com.android.externalstorage.documents/tree/primary%3AGames",
                "file:///storage/emulated/0/Other",
            ),
            listOf(false, true, false),
        )

        store.migrateScanRootsIfNeeded()

        assertEquals(
            listOf(
                "content://com.android.externalstorage.documents/tree/primary%3AGames",
                "file:///storage/emulated/0/Other",
            ),
            store.scanRoots(),
        )
        assertEquals(listOf(true, false), store.scanRootEnabled())
    }

    @Test
    fun `immersive visual settings default to standard and round trip through dedicated keys`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        assertEquals(ImmersiveFxPreset.STANDARD, store.snapshot().immersiveVisual.preset)
        // r5 (user decision, supersedes r4's 氛围色): the standard preset paints 封面氛围 — the
        // enlarged current cover under the theme color, the look of the versions before alpha.17.
        assertEquals(ImmersiveBackdropStyle.COVER_ZOOM, store.snapshot().immersiveVisual.backdrop)
        assertTrue(store.snapshot().immersiveVisual.dynamicTint)

        val rich = ImmersiveVisualSettings.forPreset(ImmersiveFxPreset.RICH)
        store.setImmersiveVisual(rich)

        assertEquals(rich, YukiSettingsStore(prefs).snapshot().immersiveVisual)
        assertEquals(
            "rich",
            prefs.getString(ImmersiveVisualSettingsStore.KEY_PRESET, null),
        )
        assertEquals(
            "aurora",
            prefs.getString(ImmersiveVisualSettingsStore.KEY_BACKDROP, null),
        )
    }

    @Test
    fun `editing a preset detail promotes it to custom`() {
        val prefs = fakePrefs()
        val store = YukiSettingsStore(prefs)

        store.setImmersiveVisual(ImmersiveVisualSettings().copy(glow = false))

        val visual = store.snapshot().immersiveVisual
        assertEquals(ImmersiveFxPreset.CUSTOM, visual.preset)
        assertFalse(visual.glow)
    }
}
