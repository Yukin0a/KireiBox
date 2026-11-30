package com.kireibox.cover

import com.kireibox.data.AutomaticCoverArtwork
import com.kireibox.data.CoverSourceMode
import com.kireibox.data.CoverWorkEvidence
import com.kireibox.data.MetadataCover
import com.kireibox.data.RankedCoverCandidate
import com.kireibox.data.VnMetadata
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomaticCoverArtworkTest {
    private val wide = "https://example.test/wide.jpg"
    private val tall = "https://example.test/portrait.jpg"

    @Test
    fun downloadsPortraitBeforeSiteDefaultAndUsesItsImageRating() {
        val metadata = work()
        metadata.covers += MetadataCover(tall, 500, 800, sexual = "safe")
        val choices = AutomaticCoverArtwork.choices(RankedCoverCandidate(metadata, 100.0))
        assertEquals(listOf(tall, wide), choices.map { it.coverUrl })
        assertEquals(tall, choices.first().fullCoverUrl)
        assertEquals("", choices.first().thumbnailUrl)
        assertEquals(0.0, choices.first().coverSexual, 0.0)
        assertEquals(wide, metadata.coverUrl)
        assertEquals(listOf(wide), AutomaticCoverArtwork.choices(RankedCoverCandidate(work(), 100.0)).map { it.coverUrl })
    }

    @Test
    fun automaticSearchKeepsLookingUntilTheWinningWorkHasAPortrait() {
        val wideOnly = CoverSourceMode.BANGUMI to RankedCoverCandidate(work(), 100.0, sourceRank = 1)
        val unrelated = CoverSourceMode.VNDB to RankedCoverCandidate(
            VnMetadata(romanTitle = "Unrelated", covers = mutableListOf(MetadataCover(tall, 500, 800))), 0.0,
        )
        val portrait = CoverSourceMode.NEXTMOE to RankedCoverCandidate(
            work().apply { covers += MetadataCover(tall, 500, 800) }, 100.0,
        )
        val query = "糖调"
        assertFalse(CoverWorkEvidence.hasAutoBindWithPortrait(listOf(wideOnly, unrelated), query, strict = true))
        assertTrue(CoverWorkEvidence.hasAutoBindWithPortrait(listOf(wideOnly, portrait), query, strict = true))
    }

    private fun work() = VnMetadata(
        romanTitle = "Shugaten! -sugarfull tempering-",
        coverUrl = wide,
        thumbnailUrl = wide,
        coverSexual = 2.0,
        covers = mutableListOf(MetadataCover(wide, 793, 560, sexual = "explicit")),
    )
}
