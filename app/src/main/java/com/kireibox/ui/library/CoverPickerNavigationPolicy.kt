package com.kireibox.ui.library

enum class CoverPickerOrigin { GAME_MENU, TASK_CENTER }

object CoverPickerNavigationPolicy {
    fun shouldRestoreTaskCenter(origin: CoverPickerOrigin): Boolean = origin == CoverPickerOrigin.TASK_CENTER
}
