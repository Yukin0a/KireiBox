package com.kireibox.data

/**
 * The title as a reader wants it: folder names often start with release tags —
 * "(v45247)(CN)(TY)密语-Silver Snow Sister-", "【KR】寄宿之恋" — that push the name itself out of
 * view. Leading tags and dangling separators go; a title that is all tags stays as it was. Only for
 * showing and sorting: cover searches, cloud matching and renaming keep [Game.title] as stored.
 */
object GameTitles {
    const val UNTITLED = "未命名游戏"

    private val LEADING_TAGS = Regex("^\\s*(?:[\\[(（【〔［<《][^\\])）】〕］>》]{0,40}[\\])）】〕］>》]\\s*)+")

    @JvmStatic
    fun display(raw: String?): String {
        val title = raw?.trim().orEmpty()
        if (title.isEmpty()) return UNTITLED
        val cleaned = title.replace(LEADING_TAGS, "").trim().trim('-', '_', '~', '～', '·', ' ').trim()
        return cleaned.ifEmpty { title }
    }
}

/** [Game.title] without leading release tags, for every place a title is shown. */
val Game.displayTitle: String get() = GameTitles.display(title)
