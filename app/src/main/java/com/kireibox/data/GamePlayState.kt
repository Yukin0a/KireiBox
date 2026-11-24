package com.kireibox.data

/**
 * Where the player is with a game: 未玩, 在玩 or 已通关. 在玩 needs no marking — a game that has been
 * played and not marked cleared is 在玩 — so `games.play_status` only stores what the player chose:
 *
 * - [AUTO] ("unplayed", the column's old default): follow the play history (played → 在玩, else 未玩);
 * - [PLAYING] / [COMPLETED]: marked 在玩 / 已通关;
 * - [UNSTARTED]: marked 未玩 although it has play time; the next play session clears it back to auto.
 *
 * Picking the state the history already gives stores [AUTO], so the game keeps following its history.
 */
enum class GamePlayState(val label: String) {
    UNPLAYED("未玩"),
    PLAYING("在玩"),
    CLEARED("已通关"),
    ;

    companion object {
        const val AUTO = "unplayed"
        const val PLAYING_MARK = "playing"
        const val COMPLETED = "completed"
        const val UNSTARTED = "unstarted"

        @JvmStatic
        fun played(game: Game): Boolean = game.totalPlayTime > 0L || game.lastPlayedAt > 0L

        @JvmStatic
        fun of(game: Game): GamePlayState =
            when (game.playStatus) {
                COMPLETED -> CLEARED
                PLAYING_MARK -> PLAYING
                UNSTARTED -> UNPLAYED
                else -> if (played(game)) PLAYING else UNPLAYED
            }

        /** What to store when the player picks [choice] for [game]. */
        @JvmStatic
        fun storedFor(
            game: Game,
            choice: GamePlayState,
        ): String {
            val derived = if (played(game)) PLAYING else UNPLAYED
            return when {
                choice == CLEARED -> COMPLETED
                choice == derived -> AUTO
                choice == PLAYING -> PLAYING_MARK
                else -> UNSTARTED
            }
        }
    }
}

val Game.playState: GamePlayState get() = GamePlayState.of(this)
