package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.ReNotifyMode
import kotlin.math.max

/**
 * Pure decision logic for the paused movement check (UX round 4).
 *
 * While paused, a periodic one-shot fix is compared with the baseline
 * fix taken at pause time. Detection is:
 * - effective movement (real distance minus both accuracy radii)
 *   exceeding the threshold, OR
 * - the nearest station changing, guarded against boundary flapping:
 *   the change only counts when the device also moved more than
 *   [STATION_CHANGE_MIN_MOVE_METERS], or the same new station is seen
 *   on two consecutive checks.
 *
 * Positions are compared in memory only; nothing is persisted or sent.
 */
object PauseMovementPolicy {

    const val STATION_CHANGE_MIN_MOVE_METERS = 50.0

    data class Result(
        val detected: Boolean,
        /** Consecutive checks that saw [candidateStationId] as nearest. */
        val consecutiveStationChangeCount: Int,
        val candidateStationId: String?,
        /** Distance after subtracting accuracy radii, floored at 0. */
        val effectiveDistanceMeters: Double,
    )

    fun effectiveDistanceMeters(
        rawDistanceMeters: Double,
        baselineAccuracyMeters: Float,
        fixAccuracyMeters: Float,
    ): Double {
        val baseline = if (baselineAccuracyMeters.isFinite()) {
            baselineAccuracyMeters.toDouble()
        } else {
            0.0
        }
        val fix = if (fixAccuracyMeters.isFinite()) fixAccuracyMeters.toDouble() else 0.0
        return max(0.0, rawDistanceMeters - baseline - fix)
    }

    fun evaluate(
        rawDistanceMeters: Double,
        baselineAccuracyMeters: Float,
        fixAccuracyMeters: Float,
        thresholdMeters: Int,
        baselineStationId: String?,
        currentStationId: String?,
        previousCandidateStationId: String?,
        previousConsecutiveCount: Int,
    ): Result {
        val effective = effectiveDistanceMeters(
            rawDistanceMeters,
            baselineAccuracyMeters,
            fixAccuracyMeters,
        )
        val stationChanged = baselineStationId != null &&
            currentStationId != null &&
            currentStationId != baselineStationId
        val consecutive = when {
            !stationChanged -> 0
            currentStationId == previousCandidateStationId ->
                previousConsecutiveCount + 1
            else -> 1
        }
        val detected = effective > thresholdMeters.coerceAtLeast(1) ||
            (stationChanged &&
                (effective > STATION_CHANGE_MIN_MOVE_METERS || consecutive >= 2))
        return Result(
            detected = detected,
            consecutiveStationChangeCount = consecutive,
            candidateStationId = if (stationChanged) currentStationId else null,
            effectiveDistanceMeters = effective,
        )
    }

    /**
     * Check interval in seconds. Synced mode follows the reminder
     * interval (fixed value, or the random range midpoint when the
     * reminder itself is random/off falls back to the fixed value);
     * otherwise the individually configured interval.
     */
    fun checkIntervalSeconds(settings: AppSettings): Int {
        val s = settings.normalized()
        if (!s.pauseMovementCheckSyncWithReminder) {
            return s.pauseMovementCheckIntervalSeconds.coerceIn(1, 120 * 60)
        }
        return when (s.reNotifyMode) {
            ReNotifyMode.RANDOM -> {
                val range = s.reNotifyRandomSecondsResolved()
                ((range.first + range.last) / 2).coerceIn(1, 120 * 60)
            }
            else -> s.reNotifyFixedSecondsResolved()
        }
    }
}
