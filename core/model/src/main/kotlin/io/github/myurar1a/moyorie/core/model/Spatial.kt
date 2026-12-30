package io.github.myurar1a.moyorie.core.model

enum class TrackingState {
    Stopped,
    Running,
    Paused,
}

data class GeoPoint(
    val lat: Double,
    val lng: Double,
)

data class BoundingBox(
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
) {
    fun contains(lat: Double, lng: Double): Boolean =
        lat in minLat..maxLat && lng in minLng..maxLng

    fun expandedByFraction(fraction: Double): BoundingBox {
        val dLat = (maxLat - minLat) * fraction
        val dLng = (maxLng - minLng) * fraction
        return BoundingBox(
            minLat = minLat - dLat,
            maxLat = maxLat + dLat,
            minLng = minLng - dLng,
            maxLng = maxLng + dLng,
        )
    }
}

data class NearbyStation(
    val station: Station,
    /**
     * Judgment distance used for ordering (game-spec in EKIMEMO_GAME mode,
     * real distance in precise mode). Not for display.
     */
    val distanceMeters: Double,
    /** Real distance for display (m/km), radius checks, and notifications. */
    val displayDistanceMeters: Double = distanceMeters,
)

/**
 * Clustered Voronoi seed preserving all station IDs within 0.5m projection distance.
 * Always compare highlights/taps using `nearestStationId in seed.memberStationIds`.
 */
data class VoronoiSeed(
    val clusterId: Int,
    val x: Double,
    val y: Double,
    val lat: Double,
    val lng: Double,
    val representativeStationId: String,
    val memberStationIds: Set<String>,
)

data class VoronoiCell(
    val seed: VoronoiSeed,
    val polygon: List<GeoPoint>,
)

sealed interface VoronoiResult {
    data class Success(val cells: List<VoronoiCell>) : VoronoiResult
    data class ZoomOutSuppressed(val reason: String) : VoronoiResult
}

data class LineSearchTarget(
    val lineId: String,
    val name: String,
    val nameKana: String,
    val nameFormal: String? = null,
)
