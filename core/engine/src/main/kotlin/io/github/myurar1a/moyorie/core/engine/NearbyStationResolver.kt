package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.NearbyStation

data class NearbyQueryConfig(
    val limitType: NearbyLimitType = NearbyLimitType.COUNT,
    val count: Int = 12,
    val radiusKm: Double = 10.0,
    val distanceMode: DistanceMode = DistanceMode.EKIMEMO_GAME,
)

/**
 * Resolves nearby active stations while guaranteeing that the #1 nearest station
 * is always returned first even if [NearbyQueryConfig.radiusKm] excludes it.
 *
 * Dual-distance rule: ordering (and the #1 guarantee) uses the *judgment*
 * distance ([DistanceCalculators.judgmentForMode] — game-spec in
 * [DistanceMode.EKIMEMO_GAME] mode), while the radius filter uses the *real*
 * distance ([DistanceCalculators.realDistanceForMode]). Every result carries
 * both: [NearbyStation.distanceMeters] is the judgment distance and
 * [NearbyStation.displayDistanceMeters] the real distance for display.
 * In precise mode the two coincide (both Vincenty).
 */
object NearbyStationResolver {
    fun resolve(
        grid: StationSpatialGrid,
        lat: Double,
        lng: Double,
        config: NearbyQueryConfig,
    ): List<NearbyStation> {
        if (grid.activeStations.isEmpty()) return emptyList()
        val judgmentCalc = DistanceCalculators.judgmentForMode(config.distanceMode)
        val realCalc = DistanceCalculators.realDistanceForMode(config.distanceMode)
        val radiusMeters = (config.radiusKm * 1_000.0).coerceAtLeast(0.0)
        val desiredCount = config.count.coerceAtLeast(1)

        return when (config.limitType) {
            NearbyLimitType.COUNT -> grid.findNearestActive(
                lat, lng, desiredCount, judgmentCalc, displayCalculator = realCalc,
            )

            NearbyLimitType.RADIUS -> {
                val sorted = grid.activeStations
                    .map { station ->
                        NearbyStation(
                            station = station,
                            distanceMeters = judgmentCalc.distanceMeters(
                                lat, lng, station.lat, station.lng,
                            ),
                            displayDistanceMeters = realCalc.distanceMeters(
                                lat, lng, station.lat, station.lng,
                            ),
                        )
                    }
                    .sortedWith(
                        compareBy<NearbyStation> { it.distanceMeters }
                            .thenBy { it.station.stationId },
                    )
                // Radius is a real-distance concept: a station east of the
                // user must not be dropped just because the game metric
                // inflates its east-west separation.
                val within = sorted.filter { it.displayDistanceMeters <= radiusMeters }
                within.ifEmpty { listOf(sorted.first()) }
            }

            NearbyLimitType.BOTH -> {
                val top = grid.findNearestActive(
                    lat, lng, desiredCount, judgmentCalc, displayCalculator = realCalc,
                )
                if (top.isEmpty()) return emptyList()
                val within = top.filter { it.displayDistanceMeters <= radiusMeters }
                within.ifEmpty { listOf(top.first()) }
            }
        }
    }
}
