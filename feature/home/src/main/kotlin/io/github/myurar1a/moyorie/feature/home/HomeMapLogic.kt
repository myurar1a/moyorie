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
}
