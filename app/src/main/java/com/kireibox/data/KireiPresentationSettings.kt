package com.kireibox.data

enum class MotionMode {
    AUTO,
    POLISHED,
    REDUCED,
    ;

    companion object {
        fun fromStored(value: String?): MotionMode =
            entries.firstOrNull {
                it.name.equals(value, ignoreCase = true)
            } ?: AUTO
    }
}

data class MotionDecisionInputs(
    val animatorsEnabled: Boolean,
    val lowRamDevice: Boolean,
    val memoryClassMb: Int,
    val powerSaveMode: Boolean,
)

object MotionModePolicy {
    /**
     * An explicit choice always wins: a user who picked 完整 (POLISHED) gets the full experience even
     * on a low-RAM device, in power-save mode or with the system/developer animation scale off. Only
     * 自动 (AUTO) consults the device, so a constrained device defaults to 精简 (REDUCED) until the
     * user overrides it.
     */
    fun resolve(
        requested: MotionMode,
        inputs: MotionDecisionInputs,
    ): MotionMode {
        if (requested != MotionMode.AUTO) return requested
        if (!inputs.animatorsEnabled) return MotionMode.REDUCED
        return if (inputs.lowRamDevice || inputs.memoryClassMb <= 192 || inputs.powerSaveMode) {
            MotionMode.REDUCED
        } else {
            MotionMode.POLISHED
        }
    }
}

enum class DashboardProfile(val columns: Int) { COMPACT(2), WIDE(4) }

enum class DashboardWidgetType { GAME_SPOTLIGHT, LIBRARY_OVERVIEW, RECENT_GAMES }

enum class SpotlightSource { FIXED, RECENT, FAVORITES, ALL }

enum class SpotlightStrategy { FIRST, RANDOM_EACH_LAUNCH, DAILY_RANDOM }

/**
 * Dashboard v6 spotlight selection contract. MANUAL keeps an explicit ordered 1-5 game id
 * list; AUTOMATIC keeps the legacy source/strategy pair (recent/favorites/all plus a
 * deterministic ordering). Legacy v5 FIXED+gameId widgets migrate to MANUAL.
 */
enum class SpotlightSelectionMode { MANUAL, AUTOMATIC }

/**
 * Immersive gallery settings are kept separate from dashboard drafts. The type aliases keep
 * the first-wave API compatible with the existing spotlight names used by the dashboard editor.
 */
typealias ImmersiveGallerySource = SpotlightSource
typealias ImmersiveGalleryStrategy = SpotlightStrategy
typealias ImmersiveGallerySelectionMode = SpotlightSelectionMode

data class ImmersiveGallerySettings(
    val selectionMode: ImmersiveGallerySelectionMode = SpotlightSelectionMode.AUTOMATIC,
    val manualIds: List<Long> = emptyList(),
    val source: ImmersiveGallerySource = SpotlightSource.ALL,
    val strategy: ImmersiveGalleryStrategy = SpotlightStrategy.FIRST,
    /** How many games to show; [ALL_COUNT] shows every game the source has. */
    val count: Int = DEFAULT_COUNT,
) {
    val orderedManualIds: List<Long> get() = manualIds
    val manualGameIds: List<Long> get() = manualIds
    val maxItems: Int get() = count

    fun normalized(validGameIds: Set<Long>? = null): ImmersiveGallerySettings = ImmersiveGallerySettingsPolicy.normalize(this, validGameIds)

    companion object {
        const val MIN_COUNT = 1

        /** Largest limited count; also the cap on manually picked games. */
        const val MAX_COUNT = 200

        /** No limit: every game the source has (the default since alpha.20). */
        const val ALL_COUNT = 0
        const val DEFAULT_COUNT = ALL_COUNT

        /** The old default (最近打开的 5 个), migrated once to [ALL_COUNT] over the whole library. */
        const val LEGACY_DEFAULT_COUNT = 5

        /** The choices the editor offers. */
        val COUNT_CHOICES = listOf(3, 5, 10, ALL_COUNT)

        /** The number of games [count] lets through. */
        fun limitOf(count: Int): Int = if (count <= 0) Int.MAX_VALUE else count
    }
}

data class DashboardWidgetSize(val columns: Int, val rows: Int)

data class DashboardWidgetSpec(
    val instanceId: String,
    val type: DashboardWidgetType,
    val size: DashboardWidgetSize,
    val gameId: Long? = null,
    val spotlightSource: SpotlightSource = SpotlightSource.RECENT,
    val spotlightStrategy: SpotlightStrategy = SpotlightStrategy.FIRST,
    val spotlightSelectionMode: SpotlightSelectionMode = SpotlightSelectionMode.AUTOMATIC,
    val spotlightGameIds: List<Long> = emptyList(),
    val spotlightMaxPages: Int = DEFAULT_SPOTLIGHT_MAX_PAGES,
    /** Height in [DashboardLayouts.HEIGHT_STEP_DP] steps, independent of the horizontal span. */
    val heightSteps: Int = 17,
) {
    companion object {
        const val DEFAULT_SPOTLIGHT_MAX_PAGES = 5
    }
}

data class DashboardLayout(val widgets: List<DashboardWidgetSpec>)

data class DashboardPlacement(
    val spec: DashboardWidgetSpec,
    val index: Int,
    val column: Int,
    val row: Int,
)
