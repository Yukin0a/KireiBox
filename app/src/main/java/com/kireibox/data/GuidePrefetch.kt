package com.kireibox.data

import android.content.Context
import com.yuki.yukihub.guide.GuideClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Quietly downloads a game's walkthrough and character pictures into the cache the in-game menu
 * reads, as soon as the library knows which work the game is. The 攻略 sheet then opens at once,
 * offline too.
 *
 * One game at a time, spaced out, so importing a whole folder stays well inside NextMoe's anonymous
 * quota (30 calls a minute, 1,000 a day). A game whose guide is already cached costs nothing.
 */
object GuidePrefetch {
    /** A fetch is about five calls; this keeps a long import near 20 calls a minute. */
    private const val SPACING_MS = 15_000L

    private val pending = ConcurrentHashMap.newKeySet<Long>()
    private val worker =
        Executors.newSingleThreadExecutor { task ->
            Thread(task, "GuidePrefetch").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }

    /** Sources whose ids can name a NextMoe work. */
    private val SOURCES = setOf("nextmoe", "vndb", "bangumi", "bangumi_mirror")

    fun isGuideSource(source: String): Boolean = source in SOURCES

    fun enqueue(
        context: Context,
        gameId: Long,
    ) {
        if (gameId <= 0 || !pending.add(gameId)) return
        val app = context.applicationContext
        worker.execute {
            try {
                prefetch(app, gameId)
            } catch (_: Throwable) {
                // Best effort: the sheet fetches for itself when opened.
            } finally {
                pending.remove(gameId)
            }
        }
    }

    private fun prefetch(
        context: Context,
        gameId: Long,
    ) {
        val (nextmoe, refs) = ids(MetadataRepository(context).sourceIds(gameId), gameId)
        if (nextmoe == null && refs == null) return
        val client = GuideClient(context.cacheDir)
        if (client.isFresh(nextmoe, refs)) return
        val result = client.load(nextmoe, refs, false)
        client.prefetchPortraits(result)
        Thread.sleep(SPACING_MS)
    }

    /**
     * (NextMoe work id, comma-joined VNDB/Bangumi refs) for a game's cached source ids; either may be
     * null. A wrong match only shows the wrong guide, and the sheet lets the player pick another.
     */
    fun ids(
        ids: Map<String, String>,
        gameId: Long,
    ): Pair<String?, String?> {
        val binding =
            GameBinding(
                gameId = gameId,
                visibleSource = null,
                bindingMode = "",
                nextmoeId = ids["nextmoe"],
                vndbId = ids["vndb"],
                bangumiId = ids["bangumi"] ?: ids["bangumi_mirror"],
            )
        val nextmoe = binding.nextmoeId?.trim()?.takeIf { it.isNotEmpty() }
        val refs = NextmoeWorkPlan.refs(binding).joinToString(",").takeIf { it.isNotEmpty() }
        return nextmoe to refs
    }
}
