package com.kireibox.data

/**
 * The components home's fixed layouts: a spotlight, the library overview and recent games per
 * profile. Widgets are placed first-fit in a column grid whose rows are [HEIGHT_STEP_DP] steps.
 */
object DashboardLayouts {
    const val MAX_SPOTLIGHT_PAGES = 5
    const val HEIGHT_STEP_DP = 8
    private const val GAP_STEPS = 1

    fun default(profile: DashboardProfile): DashboardLayout {
        val suffix = if (profile == DashboardProfile.WIDE) "wide" else "compact"
        return DashboardLayout(
            listOf(
                DashboardWidgetSpec("default-game-$suffix", DashboardWidgetType.GAME_SPOTLIGHT, DashboardWidgetSize(2, 2), heightSteps = 34),
                DashboardWidgetSpec("default-overview-$suffix", DashboardWidgetType.LIBRARY_OVERVIEW, DashboardWidgetSize(2, 1), heightSteps = 17),
                DashboardWidgetSpec("default-recent-$suffix", DashboardWidgetType.RECENT_GAMES, DashboardWidgetSize(2, 1), heightSteps = 17),
            ),
        )
    }

    /** First-fit placement: each widget takes the top-most, then left-most free slot. */
    fun pack(
        layout: DashboardLayout,
        profile: DashboardProfile,
    ): List<DashboardPlacement> {
        val occupied = ArrayList<BooleanArray>()
        val placements = ArrayList<DashboardPlacement>()
        layout.widgets.forEachIndexed { index, spec ->
            val width = spec.size.columns.coerceIn(1, profile.columns)
            val height = spec.heightSteps + GAP_STEPS
            var row = 0
            while (true) {
                while (occupied.size < row + height) occupied += BooleanArray(profile.columns)
                val column =
                    (0..profile.columns - width).firstOrNull { x ->
                        (row until row + height).all { y -> (x until x + width).none { occupied[y][it] } }
                    }
                if (column != null) {
                    for (y in row until row + height) for (x in column until column + width) occupied[y][x] = true
                    placements += DashboardPlacement(spec, index, column, row)
                    break
                }
                row++
            }
        }
        return placements
    }
}
