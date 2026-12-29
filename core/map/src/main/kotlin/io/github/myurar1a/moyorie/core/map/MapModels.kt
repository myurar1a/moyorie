package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiCell

data class MapCameraState(
    val lat: Double = 35.681236,
    val lng: Double = 139.767125,
    val zoom: Double = 12.0,
    val bearing: Double = 0.0,
    val followUser: Boolean = true,
)

enum class StationPinKind {
    UNACCESSED,
    ACCESSED,
    TARGET,
    ARCHIVED_ACCESSED,
    EXTRA_CLOSED,
}

data class MapStationPin(
    val stationId: String,
    val name: String,
    val primaryLineName: String,
    val lat: Double,
    val lng: Double,
    val kind: StationPinKind,
    val isNearest: Boolean = false,
    val isSelected: Boolean = false,
)

data class MapLineSegment(
    val lineId: String,
    val encodedCoords: String,
    val colorHex: String?,
    val isExtra: Boolean,
)

data class UserLocationMarker(
    val point: GeoPoint,
    val accuracyMeters: Float,
)

data class MapOverlayPayload(
    val isDarkTheme: Boolean = false,
    val styleUrl: String = DEFAULT_OPENFREEMAP_LIGHT,
    val camera: MapCameraState = MapCameraState(),
    val userLocation: UserLocationMarker? = null,
    val nearestStationId: String? = null,
    val selectedStationId: String? = null,
    val pins: List<MapStationPin> = emptyList(),
    val lineSegments: List<MapLineSegment> = emptyList(),
    val voronoiCells: List<VoronoiCell> = emptyList(),
    val trackPoints: List<GeoPoint> = emptyList(),
    val showLinePolylines: Boolean = true,
    val showVoronoi: Boolean = true,
    val showDistanceCircles: Boolean = false,
    val distanceCircleIntervalMeters: Int = 500,
    val distanceCircleCount: Int = 3,
) {
    companion object {
        const val DEFAULT_OPENFREEMAP_LIGHT = "https://tiles.openfreemap.org/styles/liberty"
        const val DEFAULT_OPENFREEMAP_DARK = "https://tiles.openfreemap.org/styles/dark"
        const val FALLBACK_LINE_LIGHT = "#546E7A"
        const val FALLBACK_LINE_DARK = "#90A4AE"
    }
}

data class MapClusterSelection(
    val stationIds: List<String>,
    val primaryLat: Double,
    val primaryLng: Double,
)

data class MapCallbacks(
    val onCameraMoved: (MapCameraState) -> Unit = {},
    val onClusterTapped: (MapClusterSelection) -> Unit = {},
)

fun Station.toMapPin(
    kind: StationPinKind,
    isNearest: Boolean,
    isSelected: Boolean = false,
): MapStationPin = MapStationPin(
    stationId = stationId,
    name = name,
    primaryLineName = primaryLineName,
    lat = lat,
    lng = lng,
    kind = kind,
    isNearest = isNearest,
    isSelected = isSelected,
)
