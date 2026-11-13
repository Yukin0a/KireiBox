package com.kireibox.data

enum class HomePresentationMode(val storedValue: String, val displayName: String) {
    IMMERSIVE("immersive", "沉浸式"),
    COMPONENTS("components", "组件模式"),
    /** Bunko shelf with the 信息层次 labels (rank + share-of-longest bar on the obi). */
    SHELF_LAYERED("shelf1", "书架1"),
    /** Bunko shelf with the 精修细节 labels (framed obi, double-ring mark). */
    SHELF_REFINED("shelf2", "书架2"),
    /** 书架2's labels rendered with Filament (PBR materials, soft shadows); experimental. */
    SHELF_FILAMENT("shelf3", "书架3"),
    ;

    companion object {
        fun fromStored(value: String?): HomePresentationMode {
            if (value.isNullOrBlank()) return IMMERSIVE
            return when (value.lowercase().trim()) {
                "immersive" -> IMMERSIVE
                "components" -> COMPONENTS
                "shelf1" -> SHELF_LAYERED
                "shelf2" -> SHELF_REFINED
                "shelf3" -> SHELF_FILAMENT
                "immersive_cover", "focus_poster" -> IMMERSIVE
                else -> IMMERSIVE
            }
        }
    }
}
