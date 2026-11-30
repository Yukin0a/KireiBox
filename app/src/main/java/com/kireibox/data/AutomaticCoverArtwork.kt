package com.kireibox.data

internal object AutomaticCoverArtwork {
    fun isPortrait(width: Int, height: Int): Boolean = width > 0 && height > width

    fun hasPortrait(metadata: VnMetadata): Boolean =
        metadata.covers.any { it.url.isNotBlank() && isPortrait(it.width, it.height) }

    fun withDimensions(cover: MetadataCover, other: MetadataCover): MetadataCover =
        if ((cover.width <= 0 || cover.height <= 0) && other.width > 0 && other.height > 0) {
            cover.copy(width = other.width, height = other.height)
        } else {
            cover
        }

    fun choices(candidate: RankedCoverCandidate): List<VnMetadata> {
        val metadata = candidate.metadata
        return buildList {
            metadata.covers.asSequence()
                .filter { it.url.isNotBlank() && isPortrait(it.width, it.height) }
                .distinctBy(MetadataCover::url)
                .sortedByDescending { it.url == metadata.coverUrl }
                .take(3)
                .forEach { cover ->
                    add(
                        if (cover.url == metadata.coverUrl) metadata else metadata.copy(
                            coverUrl = cover.url,
                            fullCoverUrl = cover.url,
                            thumbnailUrl = "",
                            coverSexual = AccountCatalogClient.sexualScore(cover.sexual),
                            coverViolence = 0.0,
                        ),
                    )
                }
            if (none { it.coverUrl == metadata.coverUrl }) add(metadata)
        }
    }
}
