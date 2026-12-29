package io.github.myurar1a.moyorie.feature.tracking

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

data class TargetAlertEvaluation(
    val shouldFire: Boolean,
    val nextState: TargetStationAlertState,
    val rearmRadiusMeters: Float,
)

/**
 * Entering-edge trigger with hysteresis and minimum cooldown per docs/03 §2.
 */
object TargetAlertEvaluator {
    const val TARGET_ALERT_MIN_COOLDOWN_MS = 60_000L

    fun rearmRadiusMeters(effectiveRadiusMeters: Int): Float =
        max(effectiveRadiusMeters * 1.25f, effectiveRadiusMeters + 100f)

    fun evaluate(
        previous: TargetStationAlertState?,
        alertEnabled: Boolean,
        distanceMeters: Double,
        effectiveRadiusMeters: Int,
        nowMs: Long,
    ): TargetAlertEvaluation {
        val state = previous ?: TargetStationAlertState()
        val rearmRadius = rearmRadiusMeters(effectiveRadiusMeters)

        if (!alertEnabled) {
            return TargetAlertEvaluation(shouldFire = false, nextState = state.copy(isInside = false), rearmRadiusMeters = rearmRadius)
        }

        if (!state.isInside) {
            val withinRadius = distanceMeters <= effectiveRadiusMeters.toDouble()
            val cooldownElapsed = nowMs - state.lastTriggeredAtMs >= TARGET_ALERT_MIN_COOLDOWN_MS
            return if (withinRadius && cooldownElapsed) {
                TargetAlertEvaluation(
                    shouldFire = true,
                    nextState = TargetStationAlertState(isInside = true, lastTriggeredAtMs = nowMs),
                    rearmRadiusMeters = rearmRadius,
                )
            } else {
                TargetAlertEvaluation(shouldFire = false, nextState = state, rearmRadiusMeters = rearmRadius)
            }
        }

        // Inside -> only rearm after crossing outer hysteresis boundary.
        return if (distanceMeters >= rearmRadius.toDouble()) {
            TargetAlertEvaluation(
                shouldFire = false,
                nextState = state.copy(isInside = false),
                rearmRadiusMeters = rearmRadius,
            )
        } else {
            TargetAlertEvaluation(shouldFire = false, nextState = state, rearmRadiusMeters = rearmRadius)
        }
    }
}

/**
 * Per-station re-notification cooldown tracker (`reNotifyCooldownMinutes`).
 */
class StationNotificationCooldownTracker {
    private val lastNotifiedAtMs = ConcurrentHashMap<String, Long>()

    fun shouldNotify(stationId: String, nowMs: Long, cooldownMinutes: Int): Boolean {
        if (cooldownMinutes <= 0) return true
        val prev = lastNotifiedAtMs[stationId] ?: return true
        return nowMs - prev >= cooldownMinutes.toLong() * 60_000L
    }

    fun recordNotified(stationId: String, nowMs: Long) {
        lastNotifiedAtMs[stationId] = nowMs
    }

    fun remove(stationId: String) {
        lastNotifiedAtMs.remove(stationId)
    }

    fun reset() {
        lastNotifiedAtMs.clear()
    }
}
