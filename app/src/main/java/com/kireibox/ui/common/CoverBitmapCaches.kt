package com.kireibox.ui.common

/**
 * Cache budgets for launcher cover bitmap memory (single source of truth).
 * KireiBoxApp wiring consumes these through CoverDecodePolicy constants.
 */
internal object CoverBitmapCaches {
    /** Ordinary thumbnail cover bitmap cache: 8 MiB. */
    const val ORDINARY_KIB: Int = 8 * 1024

    /** High-resolution game-library card cache: 24 MiB. */
    const val LIBRARY_CARD_KIB: Int = 24 * 1024

    /** Hero cover bitmap cache: 20 MiB. */
    const val HERO_KIB: Int = 20 * 1024

    /** Immersive backdrop cover bitmap cache: 12 MiB. */
    const val BACKDROP_KIB: Int = 12 * 1024

    /** Total cover bitmap budget: 64 MiB. */
    const val TOTAL_KIB: Int = ORDINARY_KIB + LIBRARY_CARD_KIB + HERO_KIB + BACKDROP_KIB

    /** Bounded tone cache capacity (entries), keeping extracted tones off the bitmap caches. */
    const val TONE_CACHE_CAPACITY: Int = 64

    /** Hero covers are kept up to this much on a large heap. */
    const val HERO_MAX_KIB: Int = 48 * 1024

    /** Small preview covers are kept up to this much on a large heap. */
    const val ORDINARY_MAX_KIB: Int = 16 * 1024

    /**
     * The budget the live caches use: [budgetKibFor], grown on devices with a large heap.
     *
     * The immersive gallery shows seven full-size covers at once (about 3.5 MB each) and prefetches
     * more beside them, so the 20 MiB hero budget was smaller than one screen of them: every swipe
     * evicted covers that were about to be needed, and a fast swipe could not keep up with the decoding.
     * The fixed budgets stay the floor (and the figure on small heaps); the hero and the small caches
     * take up to an eighth / a sixteenth of the heap, within their own cap.
     */
    fun scaledKib(
        role: CoverImageRole,
        maxMemoryBytes: Long,
    ): Int {
        val base = budgetKibFor(role)
        val heapKib = (maxMemoryBytes / 1024L).coerceAtLeast(0L)
        val (share, cap) =
            when (role) {
                CoverImageRole.HERO -> heapKib / 8L to HERO_MAX_KIB
                CoverImageRole.THUMBNAIL -> heapKib / 16L to ORDINARY_MAX_KIB
                CoverImageRole.LIBRARY_CARD, CoverImageRole.IMMERSIVE_BACKDROP -> return base
            }
        return share.coerceIn(base.toLong(), cap.toLong()).toInt()
    }

    /** Single mapping from an image role to its bitmap cache budget; every caller routes here. */
    fun budgetKibFor(role: CoverImageRole): Int =
        when (role) {
            CoverImageRole.THUMBNAIL -> ORDINARY_KIB
            CoverImageRole.LIBRARY_CARD -> LIBRARY_CARD_KIB
            CoverImageRole.HERO -> HERO_KIB
            CoverImageRole.IMMERSIVE_BACKDROP -> BACKDROP_KIB
        }
}

/**
 * Single bounded, access-ordered tone cache used by [CoverToneExtractor]: the same key returns the
 * same tone, a changed key recomputes, and the oldest least-recently-used entry is evicted once the
 * capacity is exceeded.
 *
 * [getOrCompute] never holds the lock while [compute] runs: only lookups and inserts are
 * synchronized, so a slow computation for one key can never block another key's lookup or
 * computation. Concurrent misses for the same key may compute redundantly; the last insert wins and
 * every caller still receives a valid tone.
 */
internal class CoverToneCache(
    private val capacity: Int = CoverBitmapCaches.TONE_CACHE_CAPACITY,
) {
    private val lock = Any()
    private val tones =
        object : LinkedHashMap<String, CoverTone>(capacity, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CoverTone>?): Boolean = size > capacity
        }

    /** Cache hit or null; never computes. */
    fun get(key: String): CoverTone? = synchronized(lock) { tones[key] }

    /** Inserts a tone for [key]; callers must not insert fallback tones. */
    fun put(
        key: String,
        tone: CoverTone
    ) {
        synchronized(lock) { tones[key] = tone }
    }

    fun getOrCompute(
        key: String,
        compute: () -> CoverTone
    ): CoverTone {
        get(key)?.let { return it }
        val tone = compute()
        put(key, tone)
        return tone
    }

    fun clear() = synchronized(lock) { tones.clear() }
}
