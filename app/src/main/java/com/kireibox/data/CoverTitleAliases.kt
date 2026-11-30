package com.kireibox.data

import java.util.Locale

/** Catalog names for short translated titles and releases that share a series name. */
internal enum class CoverTitleAliases(val queries: List<String>) {
    SHUGATEN(listOf("Shugaten", "しゅがてん")),
    KOIKARI_FD(listOf("Koikari", "恋愛、借りちゃいました")),
    KOIKARI_FD1(listOf("借恋FD1", "恋愛、借りちゃいました 椿 ちなつ こなつ")),
    KOIKARI_FD2(listOf("借恋FD2", "恋愛、借りちゃいました 絵未 八純")),
    ;

    fun matches(metadata: VnMetadata): Boolean {
        val titles = (listOf(metadata.chineseTitle, metadata.originalTitle, metadata.romanTitle) + metadata.titleAliases).map(::key)
        return when (this) {
            SHUGATEN -> metadata.id == "v20196" || titles.any { it in shugatenKeys }
            KOIKARI_FD -> metadata.id !in setOf("v26418", "v26419") &&
                titles.none { story(it) != null } && titles.any { it in combinedFdKeys }
            KOIKARI_FD1 -> metadata.id == "v26419" || titles.any { story(it) == KOIKARI_FD1 }
            KOIKARI_FD2 -> metadata.id == "v26418" || titles.any { story(it) == KOIKARI_FD2 }
        }
    }

    companion object {
        private val punctuation = Regex("""[\p{P}\p{S}\s]+""")
        private val shugatenKeys =
            setOf("糖调", "糖調", "甜糖热恋", "甜糖熱戀", "糖调sugarfulltempering", "糖調sugarfulltempering",
                "shugaten", "shugatensugarfulltempering", "しゅがてん", "しゅがてんsugarfulltempering", "sugarsweettemptation")
        private val koikariRoots =
            setOf("恋爱我借走了", "恋爱我就借走了", "戀愛我借走了", "戀愛我就借走了", "恋爱我就借走咯",
                "恋愛借りちゃいました", "renaikarichaimashita", "koikari", "借恋", "借戀",
                "想谈个恋爱吗那就给钱吧", "想谈恋爱吗那就给钱吧", "想談個戀愛嗎那就給錢吧", "想談戀愛嗎那就給錢吧")
        private val combinedFdKeys = koikariRoots.flatMap { root ->
            listOf(root + "fd", root + "miniafterstory", root + "ミニアフターストーリー")
        }.toSet()

        fun fromQuery(value: String?): CoverTitleAliases? {
            if (value.isNullOrBlank()) return null
            val title = key(value)
            if (title in shugatenKeys) return SHUGATEN
            return story(title) ?: KOIKARI_FD.takeIf { title in combinedFdKeys }
        }

        private fun story(value: String): CoverTitleAliases? {
            val suffix = koikariRoots.firstOrNull { value.startsWith(it) }
                ?.let(value::removePrefix) ?: return null
            return when {
                suffix == "fd1" || suffix.startsWith("fd1椿") ||
                    listOf("椿", "tsubakichinatsukonatsu").any(suffix::startsWith) -> KOIKARI_FD1
                suffix == "fd2" || suffix.startsWith("fd2绘未") ||
                    listOf("绘未", "繪未", "絵未", "emihasumi").any(suffix::startsWith) -> KOIKARI_FD2
                else -> null
            }
        }

        private fun key(value: String): String =
            TitleQueryPlanner.clean(value).lowercase(Locale.ROOT).replace(punctuation, "")
    }
}
