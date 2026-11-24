package com.kireibox.data

import androidx.compose.runtime.mutableStateOf

/**
 * The title as shown. Folder names often start with release tags — "(v45247)(CN)(TY)密语-Silver Snow
 * Sister-", "【KR】寄宿之恋" — and with 隐藏名称前的标签 on ([stripTags], off by default) the leading
 * tags and dangling separators go; a title that is all tags stays as it was. Only for showing and
 * sorting: cover searches, cloud matching and renaming keep [Game.title] as stored.
 */
object GameTitles {
    const val UNTITLED = "未命名游戏"

    private val strip = mutableStateOf(false)

    /** The setting, mirrored here so every title on screen recomposes when it is switched. */
    @JvmStatic
    var stripTags: Boolean
        get() = strip.value
        set(value) {
            strip.value = value
        }

    private val LEADING_TAGS = Regex("^\\s*(?:[\\[(（【〔［<《][^\\])）】〕］>》]{0,40}[\\])）】〕］>》]\\s*)+")

    @JvmStatic
    fun display(raw: String?): String = display(raw, stripTags)

    @JvmStatic
    fun display(
        raw: String?,
        strip: Boolean,
    ): String {
        val title = raw?.trim().orEmpty()
        if (title.isEmpty()) return UNTITLED
        if (!strip) return title
        val cleaned = title.replace(LEADING_TAGS, "").trim().trim('-', '_', '~', '～', '·', ' ').trim()
        return cleaned.ifEmpty { title }
    }
}

/** [Game.title] without leading release tags, for every place a title is shown. */
val Game.displayTitle: String get() = GameTitles.display(title)
