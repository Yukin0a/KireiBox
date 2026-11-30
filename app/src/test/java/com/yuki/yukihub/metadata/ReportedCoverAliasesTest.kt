package com.yuki.yukihub.metadata

import com.kireibox.data.CoverSourceMode
import com.kireibox.data.CoverWorkEvidence
import com.kireibox.data.RankedCoverCandidate
import com.kireibox.data.TitleQueryPlanner
import com.kireibox.data.VnMetadata
import com.kireibox.data.YukiMetadataService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportedCoverAliasesTest {
    private val sugar = work("v20196", "Shugaten! -sugarfull tempering-")
    private val fd1 = work("v26419", "恋愛、借りちゃいました 椿＆ちなつ＆こなつ ミニアフターストーリー")
    private val fd2 = work("v26418", "恋愛、借りちゃいました 絵未＆八純 ミニアフターストーリー")
    private val bundled = work("pack", "恋愛、借りちゃいました ミニアフターストーリー")
    private val original = work("v25366", "恋愛、借りちゃいました")

    @Test
    fun translatedSugarTitleCanAutoBindWithoutASourceProvidingChinese() {
        val query = "【KR】糖调！"
        assertEquals("Shugaten", TitleQueryPlanner.networkQueries(query, 1).single())
        assertTrue(CoverWorkEvidence.hasAutoBind(listOf(ranked(sugar)), query, strict = true))
        assertFalse(CoverWorkEvidence.hasAutoBind(listOf(ranked(work("v24320", "Sugar*Style"))), query))
    }

    @Test
    fun distinguishesBundleAndBothFanDiskReleasesEvenWhenOnlyOneIsReturned() {
        val query = "恋爱我借走了FD"
        listOf(original, fd1, fd2).forEach {
            assertFalse(it.id, CoverWorkEvidence.hasAutoBind(listOf(ranked(it)), query, strict = true))
        }
        assertTrue(CoverWorkEvidence.hasAutoBind(listOf(ranked(bundled)), query, strict = true))
        assertTrue(CoverWorkEvidence.hasAutoBind(listOf(ranked(fd1)), "恋爱我借走了FD1", strict = true))
        assertTrue(CoverWorkEvidence.hasAutoBind(listOf(ranked(fd2)), "戀愛，我就借走了ＦＤ２", strict = true))
        assertFalse(CoverWorkEvidence.hasAutoBind(listOf(ranked(fd1)), "恋爱我借走了FD2"))
        assertEquals("借恋FD1", TitleQueryPlanner.networkQueries("恋爱我借走了FD1", 1).single())
        val ranked = YukiMetadataService.rankCandidates("恋爱我借走了FD2", listOf(original, fd1, fd2))
        assertEquals(fd2.id, ranked.first().metadata.id)
        assertEquals(100.0, ranked.first().score, 0.0)
    }

    @Test
    fun localizedEmiAndHasumiFolderBindsTheSecondFanDiskInStrictMode() {
        val query = "想谈个恋爱吗？那就给钱吧 绘未&八纯_迷你小剧场"
        assertEquals("借恋FD2", TitleQueryPlanner.networkQueries(query, 1).single())
        assertTrue(CoverWorkEvidence.hasAutoBind(listOf(ranked(fd2)), query, strict = true))
        assertFalse(CoverWorkEvidence.hasAutoBind(listOf(ranked(fd1)), query))
        assertFalse(CoverWorkEvidence.hasAutoBind(listOf(ranked(original)), query))

        val ranked = YukiMetadataService.rankCandidates(query, listOf(original, fd1, fd2))
        assertEquals(fd2.id, ranked.first().metadata.id)
        assertEquals(100.0, ranked.first().score, 0.0)
    }

    private fun work(id: String, title: String) = VnMetadata(id = id, originalTitle = title, coverUrl = "https://example.test/$id.jpg")

    private fun ranked(metadata: VnMetadata) =
        CoverSourceMode.VNDB to RankedCoverCandidate(metadata, 0.0, sourceRank = 1)
}
