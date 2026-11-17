package com.kireibox.data

enum class HomePresentationMode(val storedValue: String, val displayName: String) {
    IMMERSIVE("immersive", "沉浸式"),
    COMPONENTS("components", "组件模式"),

    /** Bunko shelf: the library as a row of books seen at an angle. */
    SHELF("shelf", "书架"),
    ;

    companion object {
        fun fromStored(value: String?): HomePresentationMode {
            if (value.isNullOrBlank()) return IMMERSIVE
            return when (value.lowercase().trim()) {
                "immersive" -> IMMERSIVE
                "components" -> COMPONENTS
                // shelf1/2/3 were the three shelf variants before they became one.
                "shelf", "shelf1", "shelf2", "shelf3" -> SHELF
                "immersive_cover", "focus_poster" -> IMMERSIVE
                else -> IMMERSIVE
            }
        }
    }
}
