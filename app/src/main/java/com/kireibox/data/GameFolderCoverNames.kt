package com.kireibox.data

import java.text.Normalizer
import java.util.Locale

internal object GameFolderCoverNames {
    private val imageExtensions = setOf("jpg", "jpeg", "png", "webp", "bmp", "avif", "heic", "heif")
    private const val EAST_ASIAN_COVER_WORDS = "封面图|封面|海报|ジャケット|パッケージ"
    private const val COVER_WORDS = """front[\s._-]*cover|box[\s._-]*art|cover|folder|poster|jacket|package|$EAST_ASIAN_COVER_WORDS"""
    private const val SEPARATOR = """[\s._()\[\]【】-]"""
    private val coverPrefix = Regex("""^(?:(?:$COVER_WORDS)$SEPARATOR+|(?:$EAST_ASIAN_COVER_WORDS))""")
    private val coverSuffix = Regex("""(?:$SEPARATOR+(?:$COVER_WORDS)|$EAST_ASIAN_COVER_WORDS)[\s)\]】]*$""")
    private val numberedCover = Regex("""^(?:$COVER_WORDS)[\s._-]*0?1$""")
    private val genericCover = Regex("""^(?:(?:main|game)[\s._-]*cover|front|$COVER_WORDS)$""")
    private val bidirectionalTitleSeparators = Regex("""[|｜]""")
    private val imagePunctuation = Regex("""[\p{P}\p{S}\s]+""")

    fun score(
        filename: String,
        titleKeys: Set<String>,
    ): Int {
        val normalized = Normalizer.normalize(filename, Normalizer.Form.NFKC).lowercase(Locale.ROOT).trim()
        if (normalized.substringAfterLast('.', "") !in imageExtensions) return 0
        val stem = normalized.substringBeforeLast('.')
        val named = stem.replace(coverPrefix, "").replace(coverSuffix, "").trim()
        if (named != stem && titleKey(named) in titleKeys) return 120
        if (titleKey(stem) in titleKeys) return 110
        return when {
            stem == "cover" || stem == "封面" -> 100
            stem == "folder" -> 95
            genericCover.matches(stem) -> 90
            numberedCover.matches(stem) -> 80
            else -> 0
        }
    }

    fun titleKeys(title: String): Set<String> =
        buildSet {
            (bidirectionalTitleSeparators.split(title) + title)
                .map(::titleKey)
                .filter { it.length >= 2 && it.any(Char::isLetter) }
                .forEach(::add)
            TitleQueryPlanner.nineEpisodeNumber(title)?.let { episode ->
                add("9nine$episode")
                TitleQueryPlanner.nineSubtitle(TitleQueryPlanner.clean(title))?.let { add(titleKey(it)) }
            }
        }

    private fun titleKey(value: String): String =
        TitleQueryPlanner.clean(value).lowercase(Locale.ROOT).replace(imagePunctuation, "")
}
