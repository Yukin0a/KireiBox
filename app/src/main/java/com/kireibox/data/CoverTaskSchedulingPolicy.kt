package com.kireibox.data

internal object CoverTaskSchedulingPolicy {
    fun requests(
        games: List<Game>,
        source: CoverSourceMode,
    ): List<CoverTaskRequest> =
        games.mapNotNull { game ->
            if (
                game.id <= 0 ||
                !supportsAutomaticCover(game) ||
                !AutomaticCoverCommitPolicy.canCommit(game)
            ) {
                null
            } else {
                CoverTaskRequest(
                    gameId = game.id,
                    title = game.title.orEmpty(),
                    source = source,
                    automaticSearch = true,
                )
            }
        }

    private fun supportsAutomaticCover(game: Game): Boolean =
        if (game.engine == EngineType.ANDROID_APP) {
            ExternalShortcutIdentity.isExternalShortcut(game)
        } else {
            SupportedEngines.contains(game.engine)
        }
}
