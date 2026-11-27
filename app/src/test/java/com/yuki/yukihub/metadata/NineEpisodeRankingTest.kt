package com.yuki.yukihub.metadata

import com.kireibox.data.TitleMatchScorer
import com.kireibox.data.TitleQueryPlanner
import com.kireibox.data.VnMetadata
import com.kireibox.data.YukiMetadataService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * "9-nine-3 春色春恋春熙风" found no cover: the series stem `9nine` retrieves the whole franchise, but
 * the stem alone was then the only evidence the candidates were scored against — the real episode
 * tied with its siblings, and a bare "9-nine-" entry matched the stem perfectly. The catalog data
 * below is what Bangumi and NextMoe actually return for it.
 */
class NineEpisodeRankingTest {
    private val folder = "9-nine-3 春色春恋春熙风"

    private fun bangumi(
        id: String,
        name: String,
        cn: String,
    ) = VnMetadata(id = id, romanTitle = name, originalTitle = name, chineseTitle = cn, coverUrl = "https://example.test/$id.jpg")

    private fun nextmoe(
        id: String,
        name: String,
    ) = VnMetadata(id = id, romanTitle = name, originalTitle = name, chineseTitle = name, coverUrl = "https://example.test/$id.jpg")

    private val bangumiSeries =
        listOf(
            bangumi("189739", "9-nine-ここのつここのかここのいろ Episode.1 Miyako Kujo", "9-nine-九次九日九重色"),
            bangumi("222145", "9-nine-そらいろそらうたそらのおと Episode.2 Sora Nimi", "9-nine-天色天歌天籁音"),
            bangumi("256657", "9-nine-はるいろはるこいはるのかぜ Episode.3 Haruka Kousaka", "9-nine-春色春恋春熙风"),
            bangumi("290856", "9-nine-ゆきいろゆきはなゆきのあと Episode.4 Yuki Noa", "9-nine-雪色雪花雪之痕"),
            bangumi("314651", "9-nine- NewEpisode", "9-nine- 新章"),
        )

    private val nextmoeSeries =
        listOf(
            nextmoe("212553", "9-nine-"),
            nextmoe("270329", "【Android版】9-nine-"),
            nextmoe("5048", "as:9-nine- アズナイン"),
            nextmoe("38", "9-nine- 新章"),
        )

    private fun rank(
        candidates: List<VnMetadata>,
        attempted: List<String>,
    ) = YukiMetadataService.rankCandidates(TitleQueryPlanner.scoringQueries(folder, attempted), candidates)

    @Test
    fun theStemAloneStillFindsTheEpisodeByTheFoldersOwnSubtitle() {
        // The hybrid probe sends one query per source: just the stem.
        val ranked = rank(bangumiSeries, TitleQueryPlanner.networkQueries(folder, 1))
        assertEquals(listOf("9nine"), TitleQueryPlanner.networkQueries(folder, 1))
        assertEquals("256657", ranked.first().metadata.id)
        assertTrue(ranked.first().score >= 96.0)
        assertTrue(TitleMatchScorer.isAutomaticMatch(ranked.map { TitleMatchScorer.Match(it.metadata, it.score) }))
    }

    @Test
    fun aBareFranchiseEntryIsNeverTheEpisode() {
        val ranked = rank(nextmoeSeries, TitleQueryPlanner.networkQueries(folder, 3))
        ranked.filter { it.metadata.id in setOf("212553", "270329", "5048") }.forEach {
            assertTrue("${it.metadata.id} scored ${it.score}", it.score <= 70.0)
        }
        assertFalse(
            "NextMoe has no episode 3, so nothing there may auto-bind",
            TitleMatchScorer.isAutomaticMatch(ranked.map { TitleMatchScorer.Match(it.metadata, it.score) }),
        )
    }

    @Test
    fun theStemIsNotEvidenceUnlessTheFolderIsJustTheFranchise() {
        assertFalse("9nine" in TitleQueryPlanner.scoringQueries(folder, listOf("9nine", folder)))
        assertTrue(TitleQueryPlanner.scoringQueries(folder, listOf("9nine")).contains("春色春恋春熙风"))
        // A folder that is only the franchise name keeps judging by it.
        val bare = TitleQueryPlanner.scoringQueries("9-nine-", listOf("9nine"))
        assertTrue(bare.isNotEmpty())
        val ranked = YukiMetadataService.rankCandidates(bare, nextmoeSeries)
        assertEquals(100.0, ranked.first { it.metadata.id == "212553" }.score, 0.001)
    }

    @Test
    fun theOtherEpisodesStayWellBehindTheRightOne() {
        val ranked = rank(bangumiSeries, listOf("9nine"))
        assertTrue(ranked.drop(1).all { it.score < 70.0 })
    }
}
