package com.kireibox.data

enum class CoverTaskStatus {
    QUEUED,
    SEARCHING,
    DOWNLOADING,
    NEEDS_REVIEW,
    FAILED,
    COMPLETED,
    CANCELLED,
}

enum class CoverQueueStatus { RUNNING, PAUSED }

data class CoverTaskUi(
    val gameId: Long,
    val title: String,
    val source: CoverSourceMode,
    val status: CoverTaskStatus,
    val bytesRead: Long,
    val totalBytes: Long?,
    val candidateCount: Int,
    val matchScore: Double?,
    val error: String?,
) {
    fun downloadFraction(): Double {
        val total = totalBytes ?: 0L
        return if (total > 0L) (bytesRead.toDouble() / total).coerceIn(0.0, 1.0) else 0.0
    }
}

data class CoverQueueUiState(
    val tasks: List<CoverTaskUi>,
    val queueStatus: CoverQueueStatus,
) {
    val aggregateProgress: Float
        get() {
            if (tasks.isEmpty()) return 0f
            val completed =
                tasks.sumOf { task ->
                    when (task.status) {
                        CoverTaskStatus.COMPLETED -> 1.0
                        CoverTaskStatus.DOWNLOADING -> task.downloadFraction()
                        else -> 0.0
                    }
                }
            return (completed / tasks.size).toFloat()
        }
    val pendingCount: Int get() = tasks.count { it.status == CoverTaskStatus.NEEDS_REVIEW || it.status == CoverTaskStatus.FAILED }
    val hasActiveTasks: Boolean get() = tasks.any { it.status in ACTIVE_STATUSES }

    private companion object {
        val ACTIVE_STATUSES = setOf(CoverTaskStatus.QUEUED, CoverTaskStatus.SEARCHING, CoverTaskStatus.DOWNLOADING)
    }
}

enum class CoverTaskContainer { BOTTOM_SHEET, ANCHORED_POPOVER }

data class CoverTaskBadge(val pendingCount: Int, val hasFailure: Boolean)

enum class CoverTaskRowAction { SELECT, RETRY, CANCEL, UNDO, NONE }
