package io.github.myurar1a.moyorie.feature.home

import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import kotlin.math.hypot

/**
 * Pure Home-map decisions, separated from the ViewModel so they can be
 * unit-tested without Android, Room, or a map SDK.
 */
object HomeMapLogic {

    /**
     * Upper bound on pins handed to a renderer. At wide zooms the visible
     * region can contain most of the ~9,400 stations; MapLibre tolerates
     * that as one GeoJSON source, but Google Maps needs one Circle object
     * per pin. Beyond this count individual pins are visual clutter anyway,
     * so keep the meaningful ones (selected / nearest / target / accessed /
     * archived / extra) and fill the rest by distance from the map centre.
     */
    const val MAX_RENDERED_PINS = 2_500

    fun prioritizePins(
        pins: List<MapStationPin>,
        centerLat: Double,
        centerLng: Double,
        maxPins: Int = MAX_RENDERED_PINS,
    ): List<MapStationPin> {
        if (pins.size <= maxPins) return pins
        fun priority(pin: MapStationPin): Int = when {
            pin.isSelected -> 0
            pin.isNearest -> 1
            pin.kind == StationPinKind.TARGET -> 2
            pin.kind == StationPinKind.ACCESSED -> 3
            pin.kind == StationPinKind.ARCHIVED_ACCESSED -> 4
            pin.kind == StationPinKind.EXTRA_CLOSED -> 5
            else -> 6
        }
        return pins
            .sortedWith(
                compareBy<MapStationPin> { priority(it) }
                    .thenBy { hypot(it.lat - centerLat, it.lng - centerLng) }
                    .thenBy { it.stationId },
            )
            .take(maxPins)
    }

    /**
     * Archived = accessed station that no longer exists in the station DB at
     * all (neither active nor extra). This matches the Settings count and
     * the achievement calculator; previously Home compared against active
     * stations only, so an accessed extra station was drawn both as an
     * archived pin and (when enabled) as an extra pin.
     */
    fun isArchivedAccessed(stationId: String, allStationIds: Set<String>): Boolean =
        stationId !in allStationIds

    // --- Zoom buttons (design §4.3) ---

    const val MIN_ZOOM = 3.0
    const val MAX_ZOOM = 19.0
    const val ZOOM_STEP = 1.0

    /** Absolute zoom after a +/- button tap, clamped to the supported range. */
    fun zoomAfter(currentZoom: Double, delta: Double): Double =
        (currentZoom + delta).coerceIn(MIN_ZOOM, MAX_ZOOM)

    // --- Nearby-station drawer snapping (design §4.6) ---

    /** Fraction of the inter-anchor distance that counts as "dragged to next stage". */
    const val DRAWER_POSITIONAL_THRESHOLD_FRACTION = 0.35f

    /** Minimum positional threshold so short hops still need a deliberate drag. */
    const val DRAWER_MIN_POSITIONAL_THRESHOLD_DP = 56f

    /** Fling velocity (dp/s) that snaps to the next anchor regardless of position. */
    const val DRAWER_VELOCITY_THRESHOLD_DP_PER_SEC = 125f

    /**
     * Anchor offsets (sheet translationY in px, larger = more collapsed)
     * for the three drawer stages. The sheet itself is laid out at the
     * expanded height and translated, so dragging never re-layouts.
     */
    fun drawerAnchorOffsetsPx(
        containerHeightPx: Float,
        peekHeightPx: Float,
    ): Map<BottomSheetStage, Float> {
        val expandedHeight = containerHeightPx * 0.72f
        val halfHeight = containerHeightPx * 0.42f
        return mapOf(
            BottomSheetStage.EXPANDED to 0f,
            BottomSheetStage.HALF to (expandedHeight - halfHeight).coerceAtLeast(0f),
            BottomSheetStage.COLLAPSED to (expandedHeight - peekHeightPx).coerceAtLeast(0f),
        )
    }

    /**
     * Which stage a released drag settles on. Mirrors the thresholds handed
     * to AnchoredDraggableState (positional 35% / 56dp floor, velocity
     * 125dp/s) so the decision is unit-testable without Compose.
     *
     * [offsetPx] is the current translationY, [velocityPxPerSec] positive
     * when flinging down (collapsing). Anchors must be the map from
     * [drawerAnchorOffsetsPx]; [density] converts the dp thresholds.
     */
    fun drawerSnapTarget(
        currentStage: BottomSheetStage,
        offsetPx: Float,
        velocityPxPerSec: Float,
        anchorsPx: Map<BottomSheetStage, Float>,
        density: Float,
    ): BottomSheetStage {
        val sorted = anchorsPx.entries.sortedBy { it.value }
        if (sorted.isEmpty()) return currentStage
        val velocityThresholdPx = DRAWER_VELOCITY_THRESHOLD_DP_PER_SEC * density
        if (velocityPxPerSec >= velocityThresholdPx) {
            // Fling down: next anchor below the current offset.
            return sorted.firstOrNull { it.value > offsetPx + 1f }?.key ?: sorted.last().key
        }
        if (velocityPxPerSec <= -velocityThresholdPx) {
            return sorted.lastOrNull { it.value < offsetPx - 1f }?.key ?: sorted.first().key
        }
        val currentAnchor = anchorsPx[currentStage] ?: return nearestAnchor(offsetPx, sorted)
        if (offsetPx == currentAnchor) return currentStage
        val neighbour = if (offsetPx > currentAnchor) {
            sorted.firstOrNull { it.value > currentAnchor } ?: return currentStage
        } else {
            sorted.lastOrNull { it.value < currentAnchor } ?: return currentStage
        }
        val distance = kotlin.math.abs(neighbour.value - currentAnchor)
        val threshold = maxOf(
            distance * DRAWER_POSITIONAL_THRESHOLD_FRACTION,
            DRAWER_MIN_POSITIONAL_THRESHOLD_DP * density,
        )
        return if (kotlin.math.abs(offsetPx - currentAnchor) >= threshold) neighbour.key else currentStage
    }

    private fun nearestAnchor(
        offsetPx: Float,
        sorted: List<Map.Entry<BottomSheetStage, Float>>,
    ): BottomSheetStage = sorted.minByOrNull { kotlin.math.abs(it.value - offsetPx) }!!.key

    /** Header tap cycles collapsed -> half -> expanded -> collapsed. */
    fun nextDrawerStage(stage: BottomSheetStage): BottomSheetStage = when (stage) {
        BottomSheetStage.COLLAPSED -> BottomSheetStage.HALF
        BottomSheetStage.HALF -> BottomSheetStage.EXPANDED
        BottomSheetStage.EXPANDED -> BottomSheetStage.COLLAPSED
    }

    // --- One-shot location fallback (design §4.5) ---

    /** A last-known fix may stand in for a timed-out one-shot only this fresh. */
    const val ONE_SHOT_LAST_KNOWN_MAX_AGE_MS = 5L * 60L * 1_000L
    const val ONE_SHOT_TIMEOUT_MS = 10_000L

    /**
     * Age label for a stale fallback fix, or null when [fixTimeMs] is too
     * old (or in the future) to present as the current position at all.
     */
    fun oneShotStaleAgeMinutes(fixTimeMs: Long, nowMs: Long): Int? {
        val ageMs = nowMs - fixTimeMs
        if (ageMs < 0L || ageMs > ONE_SHOT_LAST_KNOWN_MAX_AGE_MS) return null
        return (ageMs / 60_000L).toInt()
    }
}
