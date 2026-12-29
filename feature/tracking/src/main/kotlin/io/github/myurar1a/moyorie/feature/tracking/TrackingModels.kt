package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.TrackingState

/**
 * Trigger origin passed to [TrackingForegroundService].
 * Kept explicitly separated so future `BOOT_COMPLETED` / `mediaPlayback` capability gating
 * can be toggled with minimal diff if required by real-device testing.
 */
enum class StartTrigger {
    USER_ACTIVITY,
    QUICK_TILE,
    BOOT_COMPLETED,
}

data class TargetStationAlertState(
    val isInside: Boolean = false,
    val lastTriggeredAtMs: Long = 0L,
)

data class TrackingUiSnapshot(
    val trackingState: TrackingState = TrackingState.Stopped,
    val startTrigger: StartTrigger? = null,
    val isAudioHardeningRestricted: Boolean = false,
    val nearestStation: NearbyStation? = null,
    val isNearestAccessed: Boolean = false,
    val lastFix: LocationFix? = null,
    val isSuppressedByForegroundApp: Boolean = false,
    val lastTtsSpoken: String? = null,
    val lastError: String? = null,
)
