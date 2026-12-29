package io.github.myurar1a.moyorie.core.database.user

import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.model.TrackingState
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class TrackPruneResult(
    val deletedRows: Int,
    val estimatedBytesAfter: Long,
    val pendingVacuumCountAfter: Int,
    val vacuumExecuted: Boolean,
)

/**
 * Manages `track_points` retention, 90%-target size pruning (`128L` bytes/row estimate),
 * and `VACUUM` trigger thresholds backed by [DeviceLocalStateDataSource].
 *
 * All maintenance operations are serialized by an internal [Mutex]: concurrent
 * prune/manual-delete calls (tracking service + records screen) must not
 * double-count deletions, race the pending-VACUUM counter, or run VACUUM
 * twice. Note this does not exclude concurrent `track_points` inserts from
 * the tracking service; SQLite locking arbitrates those (see docs/01 3.4).
 */
class TrackLogMaintenanceManager(
    private val userDatabase: UserDatabase,
    private val deviceLocalState: DeviceLocalStateDataSource,
) {
    private val maintenanceMutex = Mutex()

    suspend fun estimateUsedBytes(): Long =
        userDatabase.userDao().countTrackPoints() * UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW

    suspend fun pruneAndMaybeVacuum(
        retentionDays: Int,
        maxSizeMb: Int,
        trackingState: TrackingState,
        nowMs: Long,
        batchSize: Int = DEFAULT_BATCH_SIZE,
    ): TrackPruneResult = maintenanceMutex.withLock {
        pruneAndMaybeVacuumLocked(retentionDays, maxSizeMb, trackingState, nowMs, batchSize)
    }

    private suspend fun pruneAndMaybeVacuumLocked(
        retentionDays: Int,
        maxSizeMb: Int,
        trackingState: TrackingState,
        nowMs: Long,
        batchSize: Int,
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
                // Clamp before narrowing: a huge maxSizeMb would otherwise
                // overflow Int and delete far more than intended.
                val targetRows = (targetBytes / UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW)
                    .coerceAtMost(currentCount.toLong()).toInt()
                var remainingToDelete = (currentCount - targetRows).coerceAtLeast(0)
                val effectiveBatchSize = batchSize.coerceAtLeast(1)
                while (remainingToDelete > 0) {
                    val step = minOf(remainingToDelete, effectiveBatchSize)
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
            pending = deviceLocalState.markVacuumCompleted(nowMs, consumedCount = pending)
        }

        val remainingBytes = dao.countTrackPoints() * UserDatabase.ESTIMATED_BYTES_PER_TRACK_ROW
        return TrackPruneResult(
            deletedRows = deletedTotal,
            estimatedBytesAfter = remainingBytes,
            pendingVacuumCountAfter = pending,
            vacuumExecuted = shouldVacuum,
        )
    }

    suspend fun deleteAllManually(nowMs: Long): TrackPruneResult =
        maintenanceMutex.withLock { deleteAllManuallyLocked(nowMs) }

    private suspend fun deleteAllManuallyLocked(nowMs: Long): TrackPruneResult {
        val deleted = userDatabase.userDao().deleteAllTrackPoints()
        var pending = deviceLocalState.addPendingVacuumDeletedCount(deleted)
        // Manual deletion is an idle context: also drain a large pending
        // count accumulated earlier instead of waiting for the next prune.
        val vacuumNow = deleted >= VACUUM_THRESHOLD_MANUAL || pending >= VACUUM_THRESHOLD_IDLE
        if (vacuumNow) {
            userDatabase.runVacuum()
            pending = deviceLocalState.markVacuumCompleted(nowMs, consumedCount = pending)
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
