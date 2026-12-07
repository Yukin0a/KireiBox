package com.kireibox.ui.library

import com.kireibox.data.CoverQueueUiState
import com.kireibox.data.CoverTaskStatus
import com.kireibox.data.Game
import com.kireibox.ui.settings.CoverSettingsPolicy

internal val ACTIVE_COVER_QUEUE_STATUSES =
    setOf(
        CoverTaskStatus.QUEUED,
        CoverTaskStatus.SEARCHING,
        CoverTaskStatus.DOWNLOADING,
    )

/** Number of games that still need an explicit cover decision; shared by reload and queue projections. */
internal fun pendingCoverReviewCount(
    games: List<Game>,
    queue: CoverQueueUiState
): Int =
    buildSet {
        games.filter(CoverSettingsPolicy::needsUserReview).forEach { add(it.id) }
        queue.tasks.filter { task ->
            task.status == CoverTaskStatus.NEEDS_REVIEW &&
                games.firstOrNull { it.id == task.gameId }?.coverUri.isNullOrBlank()
        }.forEach { add(it.gameId) }
    }.size

/**
 * Games whose cover still needs the user's attention: awaiting review **or** a failed automatic
 * match. This is what the 设置 tab's red dot / the 封面与元数据 row badge counts, so a batch that
 * failed (the common offline / blocked-network case) is not silently invisible in settings.
 */
internal fun coverAttentionCount(
    games: List<Game>,
    queue: CoverQueueUiState
): Int =
    buildSet {
        games.filter(CoverSettingsPolicy::needsAttention).forEach { add(it.id) }
        queue.tasks.filter { task ->
            task.status in COVER_ATTENTION_TASK_STATUSES &&
                games.firstOrNull { it.id == task.gameId }?.coverUri.isNullOrBlank()
        }.forEach { add(it.gameId) }
    }.size

internal val COVER_ATTENTION_TASK_STATUSES =
    setOf(
        CoverTaskStatus.NEEDS_REVIEW,
        CoverTaskStatus.FAILED,
    )

/** Games whose queued cover task is waiting for the user's choice. */
internal fun reviewTaskGameIds(queue: CoverQueueUiState): Set<Long> = queue.tasks.filter { it.status == CoverTaskStatus.NEEDS_REVIEW }.mapTo(HashSet()) { it.gameId }

internal const val BINDING_REFRESH_DEBOUNCE_MS = 200L
