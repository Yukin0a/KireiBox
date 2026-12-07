package com.kireibox.ui.home

/**
 * One shared play-button size rule for both home modes. It mirrors the SpotlightPage cell
 * rule exactly: cells narrower than 240dp use 48dp, cells shorter than 216dp use 54dp,
 * and regular cells use 62dp. The immersive home resolves its center card frame through
 * the same resolver so both modes agree on the same device.
 */
internal object SharedControlSizePolicy {
    const val NARROW_CELL_WIDTH_DP = 240f
    const val COMPACT_CELL_HEIGHT_DP = 216f
    const val PLAY_NARROW_DP = 48f
    const val PLAY_COMPACT_DP = 54f
    const val PLAY_REGULAR_DP = 62f

    fun playSizeDp(
        cellWidthDp: Float,
        cellHeightDp: Float
    ): Float =
        when {
            cellWidthDp < NARROW_CELL_WIDTH_DP -> PLAY_NARROW_DP
            cellHeightDp < COMPACT_CELL_HEIGHT_DP -> PLAY_COMPACT_DP
            else -> PLAY_REGULAR_DP
        }
}
