package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.NearbyStation

data class NearbyQueryConfig(
    val limitType: NearbyLimitType = NearbyLimitType.COUNT,
    val count: Int = 12,
    val radiusKm: Double = 10.0,
    val distanceMode: DistanceMode = DistanceMode.SIMPLE_APPROX,
)

/**
 * Resolves nearby active stations while guaranteeing that the #1 nearest station
 * is always returned first even if [NearbyQueryConfig.radiusKm] excludes it.
 */
object NearbyStationResolver {
    fun resolve(
        grid: StationSpatialGrid,
        lat: Double,
        lng: Double,
        config: NearbyQueryConfig,
    ): List<NearbyStation> {
        if (grid.activeStations.isEmpty()) return emptyList()
        val calc = DistanceCalculators.forMode(config.distanceMode)
        val radiusMeters = (config.radiusKm * 1_000.0).coerceAtLeast(0.0)
        val desiredCount = config.count.coerceAtLeast(1)

        return when (config.limitType) {
            NearbyLimitType.COUNT -> grid.findNearestActive(lat, lng, desiredCount, calc)

            NearbyLimitType.RADIUS -> {
                val sorted = grid.activeStations
                    .map { NearbyStation(it, calc.distanceMeters(lat, lng, it.lat, it.lng)) }
                    .sortedWith(compareBy<NearbyStation> { it.distanceMeters }.thenBy { it.station.stationId })
                val within = sorted.filter { it.distanceMeters <= radiusMeters }
                within.ifEmpty { listOf(sorted.first()) }
            }

            NearbyLimitType.BOTH -> {
                val top = grid.findNearestActive(lat, lng, desiredCount, calc)
                if (top.isEmpty()) return emptyList()
                val within = top.filter { it.distanceMeters <= radiusMeters }
                within.ifEmpty { listOf(top.first()) }
            }
        }
    }
}
