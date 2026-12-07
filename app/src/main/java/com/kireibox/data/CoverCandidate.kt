package com.kireibox.data

data class CoverCandidate(
    val metadata: VnMetadata,
    val source: CoverSourceMode,
    val score: Double,
    /** Every catalog that contributed to this work (includes [source]); empty for a single-source card. */
    val sources: List<CoverSourceMode> = emptyList(),
    /**
     * Which catalog each cover URL came from. Hybrid cards merge covers across catalogs, so the
     * chosen variant must be downloaded with the headers of *its* catalog, not the card's primary
     * one (VNDB images, for example, need the `vndb_img` cookie that Bangumi images do not).
     */
    val coverSources: Map<String, CoverSourceMode> = emptyMap(),
    /** Best (lowest) result rank this work held in its contributing sources; 1 = first, 0 = unknown. */
    val bestRank: Int = 0,
    /** True when the merged work was linked by an id/anchor rather than only by title. */
    val linkedById: Boolean = false,
    /** Confidence reasons produced by [CoverMatchConfidence.evaluate] for this card. */
    val matchReasons: List<CoverMatchDecision.Reason> = emptyList(),
    /** True when this card's best lexical hit came from an alias rather than a primary title. */
    val aliasHit: Boolean = false,
) {
    /**
     * Stable per-work identity. Deliberately excludes the cover URL: choosing a variant mutates
     * [VnMetadata.coverUrl] in place and the selection key must not move with it.
     */
    val key: String get() = "${source.key}:${metadata.id.ifBlank { metadata.coverUrl }}"

    /** Sources to badge on the card; a plain single-source card badges just its own source. */
    val sourceBadges: List<CoverSourceMode> get() = sources.ifEmpty { listOf(source) }

    /** True when at least two catalogs contributed this same work. */
    val crossSource: Boolean get() = sourceBadges.size >= 2

    /** A single source returning exactly one result is a hint only, never an automatic bind. */
    val isUniqueResult: Boolean get() = sourceBadges.size == 1 && bestRank == 1

    /** Human-readable confidence badges shown on the picker card, in priority order. */
    val matchBadges: List<String> get() =
        buildList {
            val lexical = CoverMatchDecision.Reason.LEXICAL in matchReasons
            if (crossSource && bestRank == 1) add("跨源一致")
            if (aliasHit || linkedById || CoverMatchDecision.Reason.ID_LINK in matchReasons) add("别名命中")
            // A sole result is a hint only; suppress it when a stronger lexical hit already explains it.
            if (isUniqueResult && !lexical) add("唯一结果")
        }
}
