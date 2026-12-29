package io.github.myurar1a.moyorie.core.database.user

import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.model.TrackingState

data class TrackPruneResult(
    val deletedRows: Int,
    val estimatedBytesAfter: Long,
    val pendingVacuumCountAfter: Int,
    val vacuumExecuted: Boolean,
)

/**
 * Manages `track_points` retention, 90%-target size pruning (`128L` bytes/row estimate),
 * and `VACUUM` trigger thresholds backed by [DeviceLocalStateDataSource].
 */
class TrackLogMaintenanceManager(
    private val userDatabase: UserDatabase,
    private val deviceLocalState: DeviceLocalStateDataSource,
) {
    suspend fun estimateUsedBytes(): Long =
        userDatabase.userDao().countTrackPoints() * UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW

    suspend fun pruneAndMaybeVacuum(
        retentionDays: Int,
        maxSizeMb: Int,
        trackingState: TrackingState,
        nowMs: Long,
        batchSize: Int = DEFAULT_BATCH_SIZE,
    ): TrackPruneResult {
        val dao = userDatabase.userDao()
        var deletedTotal = 0

        if (retentionDays >= 0) {
            val cutoff = nowMs - retentionDays * MILLIS_PER_DAY
            deletedTotal += dao.deleteTrackPointsOlderThan(cutoff)
        }

        if (maxSizeMb >= 0) {
            val limitBytes = maxSizeMb.toLong() * BYTES_PER_MIB
            val currentCount = dao.countTrackPoints()
            val currentBytes = currentCount * UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW
            if (currentBytes > limitBytes) {
                val targetBytes = (limitBytes * 9L) / 10L
                val targetRows = (targetBytes / UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW).toInt()
                var remainingToDelete = (currentCount - targetRows).coerceAtLeast(0)
                while (remainingToDelete > 0) {
                    val step = minOf(remainingToDelete, batchSize)
                    val deleted = dao.deleteOldestTrackPoints(step)
                    if (deleted <= 0) break
                    deletedTotal += deleted
                    remainingToDelete -= deleted
                }
            }
        }

        var pending = deviceLocalState.addPendingVacuumDeletedCount(deletedTotal)
        val shouldVacuum = when {
            pending >= VACUUM_THRESHOLD_FORCE_RUNNING -> true
            pending >= VACUUM_THRESHOLD_IDLE && trackingState != TrackingState.Running -> true
            else -> false
        }

        if (shouldVacuum) {
            userDatabase.runVacuum()
            deviceLocalState.markVacuumCompleted(nowMs)
            pending = 0
        }

        val remainingBytes = dao.countTrackPoints() * UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW
        return TrackPruneResult(
            deletedRows = deletedTotal,
            estimatedBytesAfter = remainingBytes,
            pendingVacuumCountAfter = pending,
            vacuumExecuted = shouldVacuum,
        )
    }

    suspend fun deleteAllManually(nowMs: Long): TrackPruneResult {
        val deleted = userDatabase.userDao().deleteAllTrackPoints()
        var pending = deviceLocalState.addPendingVacuumDeletedCount(deleted)
        val vacuumNow = deleted >= VACUUM_THRESHOLD_MANUAL
        if (vacuumNow) {
            userDatabase.runVacuum()
            deviceLocalState.markVacuumCompleted(nowMs)
            pending = 0
        }
        return TrackPruneResult(
            deletedRows = deleted,
            estimatedBytesAfter = 0L,
            pendingVacuumCountAfter = pending,
            vacuumExecuted = vacuumNow,
        )
    }

    companion object {
        const val MILLIS_PER_DAY = 86_400_000L
        const val BYTES_PER_MIB = 1024L * 1024L
        const val DEFAULT_BATCH_SIZE = 500
        const val VACUUM_THRESHOLD_IDLE = 10_000
        const val VACUUM_THRESHOLD_FORCE_RUNNING = 50_000
        const val VACUUM_THRESHOLD_MANUAL = 1_000
    }
}
