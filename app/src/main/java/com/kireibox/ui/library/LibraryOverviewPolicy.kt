package com.kireibox.ui.library

import com.kireibox.data.Game
import com.kireibox.data.displayTitle
import kotlin.math.max

enum class LibraryOverviewSort { RECENT, PLAY_TIME }

data class PlayRecordEntry(
    val key: String,
    val title: String,
    val milliseconds: Long,
    val game: Game? = null,
    val cloud: com.kireibox.data.CloudPlaytimeWork? = null,
    val sync: com.kireibox.data.PlaytimeLedgerRow? = null,
)

object LibraryOverviewPolicy {
    /** Cloud snapshots never create launchable Game rows. Suggestions stay separate until bound. */
    fun records(
        games: List<Game>,
        playtimes: List<com.kireibox.data.PlaytimeGame>,
        cloud: List<com.kireibox.data.CloudPlaytimeWork>,
        sort: LibraryOverviewSort,
    ): List<PlayRecordEntry> {
        val rows = playtimes.associateBy { it.gameId }
        val consumed = mutableSetOf<String>()
        val local =
            games.map { game ->
                val row = rows[game.id]?.row
                val remote = cloud.firstOrNull { it.workId == row?.workId || (it.match == "BOUND" && it.gameId == game.id) }
                remote?.let { consumed += it.workId }
                PlayRecordEntry("local:${game.id}", game.displayTitle, maxOf(game.totalPlayTime, (remote?.minutes ?: 0) * 60_000L), game, remote, row)
            }
        val remote =
            cloud.distinctBy { it.workId }.filter { it.workId !in consumed }.map { work ->
                val metadata = work.metadata
                PlayRecordEntry(
                    "cloud:${work.workId}",
                    metadata?.chineseTitle?.ifBlank {
                        metadata.originalTitle
                    }?.ifBlank { metadata.romanTitle }?.ifBlank { "作品 ${work.workId}" } ?: "作品 ${work.workId}",
                    work.minutes * 60_000L,
                    cloud = work
                )
            }
        return (local + remote).sortedWith(
            when (sort) {
                LibraryOverviewSort.PLAY_TIME -> compareByDescending<PlayRecordEntry> { it.milliseconds }.thenBy { it.title }
                // Snapshot fetch time is not a play date; cloud-only entries have no last-played date.
                LibraryOverviewSort.RECENT -> compareByDescending<PlayRecordEntry> { it.game?.lastPlayedAt ?: 0L }.thenBy { it.title }
            }
        )
    }

    private const val MILLIS_PER_MINUTE = 60_000L
    private const val MILLIS_PER_HOUR = 3_600_000L

    fun sorted(
        games: List<Game>,
        sort: LibraryOverviewSort
    ): List<Game> =
        when (sort) {
            LibraryOverviewSort.RECENT ->
                games.sortedWith(
                    compareByDescending<Game> { it.lastPlayedAt > 0L }
                        .thenByDescending { it.lastPlayedAt }
                        .thenBy { it.title.orEmpty() }
                )
            LibraryOverviewSort.PLAY_TIME ->
                games.sortedWith(
                    compareByDescending<Game> { it.totalPlayTime }
                        .thenBy { it.title.orEmpty() }
                )
        }

    /** "45 分钟" / "12.5 小时": the overview sheet's play time, same units as [summaryPlayTime] plus one decimal. */
    fun compactPlayTime(milliseconds: Long): String {
        if (milliseconds <= 0L) return "0 分钟"
        if (milliseconds < MILLIS_PER_HOUR) {
            return "${max(1L, milliseconds / MILLIS_PER_MINUTE)} 分钟"
        }
        val tenthsOfHour = (milliseconds * 10L + MILLIS_PER_HOUR / 2L) / MILLIS_PER_HOUR
        return if (tenthsOfHour % 10L == 0L) {
            "${tenthsOfHour / 10L} 小时"
        } else {
            "${tenthsOfHour / 10L}.${tenthsOfHour % 10L} 小时"
        }
    }

    /**
     * The play time as number/unit pairs for the 游玩记录 page, e.g. [2 小时, 36 分] or [45 分钟];
     * empty when there is none. Under a minute rounds up to 1 分钟 so a played game never reads 0.
     */
    fun clockParts(milliseconds: Long): List<Pair<String, String>> {
        if (milliseconds <= 0L) return emptyList()
        val minutes = max(1L, milliseconds / MILLIS_PER_MINUTE)
        if (minutes < 60L) return listOf("$minutes" to "分钟")
        val hours = minutes / 60L
        val rest = minutes % 60L
        return if (rest == 0L) listOf("$hours" to "小时") else listOf("$hours" to "小时", "$rest" to "分")
    }

    /** Each record's bar on the 游玩记录 page: its share of the longest record, 0..1. */
    fun shares(entries: List<PlayRecordEntry>): List<Float> {
        val longest = entries.maxOfOrNull { it.milliseconds }?.takeIf { it > 0L } ?: return entries.map { 0f }
        return entries.map { (it.milliseconds.coerceAtLeast(0L).toDouble() / longest).toFloat() }
    }

    fun summaryPlayTime(milliseconds: Long): String {
        val safeMilliseconds = milliseconds.coerceAtLeast(0L)
        return if (safeMilliseconds < MILLIS_PER_HOUR) {
            "${safeMilliseconds / MILLIS_PER_MINUTE} 分钟"
        } else {
            "${safeMilliseconds / MILLIS_PER_HOUR} 小时"
        }
    }

    fun immersivePlayTime(milliseconds: Long): String {
        val safeMilliseconds = milliseconds.coerceAtLeast(0L)
        if (safeMilliseconds == 0L) return "尚未游玩"
        if (safeMilliseconds < MILLIS_PER_MINUTE) return "不足 1 分钟"
        val totalMinutes = safeMilliseconds / MILLIS_PER_MINUTE
        if (totalMinutes < 60L) return "已游玩 $totalMinutes 分钟"
        val hours = totalMinutes / 60L
        val minutes = totalMinutes % 60L
        return if (minutes == 0L) {
            "已游玩 $hours 小时"
        } else {
            "已游玩 $hours 小时 $minutes 分钟"
        }
    }

    /** 66dp Dock + 28dp outer vertical padding + 12dp readable clearance. */
    fun dockContentPaddingDp(navigationBarInsetDp: Float): Float = navigationBarInsetDp.coerceAtLeast(0f) + 106f
}
