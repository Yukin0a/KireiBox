package com.kireibox.launch

import com.kireibox.data.GuidePrefetch
import org.junit.Assert.assertEquals
import org.junit.Test

class LaunchGuideIdsTest {
    @Test
    fun theMatchedNextmoeWorkAndBothRefsGoAlong() {
        val ids = mapOf("nextmoe" to "53", "vndb" to "v16044", "bangumi" to "110467")
        assertEquals("53" to "vndb:v16044,bangumi:110467", GuidePrefetch.ids(ids, 1L))
    }

    @Test
    fun theBangumiMirrorStandsInForBangumi() {
        assertEquals(null to "bangumi:9", GuidePrefetch.ids(mapOf("bangumi_mirror" to "9"), 1L))
    }

    @Test
    fun aGameNobodyMatchedNamesNothing() {
        assertEquals(null to null, GuidePrefetch.ids(mapOf("ymgal" to "3", "nextmoe" to " "), 1L))
    }
}
