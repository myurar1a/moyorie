package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiCell

/**
 * Camera position plus follow mode.
 *
 * [followUser] is a *mode* ("keep the camera centred on the GPS fix"), not a
 * one-shot move request. One-shot moves (station selection, track overlay,
 * compass reset) are expressed as [MapCameraCommand] so that a programmatic
 * move never has to impersonate follow mode, and a programmatic camera-idle
 * event never has to clear it. Only a real user gesture clears follow mode.
 */
data class MapCameraState(
    val lat: Double = 35.681236,
    val lng: Double = 139.767125,
    val zoom: Double = 12.0,
    val bearing: Double = 0.0,
    val followUser: Boolean = true,
)

/**
 * One-shot programmatic camera move. Renderers apply each [sequence] at most
 * once; re-emitting the same payload (recomposition, overlay refresh) must not
 * restart the animation. A freshly created renderer treats the sequence that
 * was already reflected in its initial camera position as applied, so
 * switching map engines preserves the current position instead of replaying
 * an old command.
 */
data class MapCameraCommand(
    val sequence: Long,
    val lat: Double,
    val lng: Double,
    val zoom: Double,
    val bearing: Double,
    val animate: Boolean = true,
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
    /** Increment to force a style reload after a load failure, even if [styleUrl] is unchanged. */
    val styleRetrySequence: Long = 0L,
    val camera: MapCameraState = MapCameraState(),
    val cameraCommand: MapCameraCommand? = null,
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
    /**
     * Camera came to rest (user gesture or programmatic move). [visibleBounds]
     * is the renderer's actual visible region when it can be determined; the
     * reported [MapCameraState.followUser] echoes the current mode and must
     * not be used to clear follow mode — see [onUserCameraGesture].
     */
    val onCameraMoved: (MapCameraState, BoundingBox?) -> Unit = { _, _ -> },
    /** A real user gesture (pan/pinch/rotate) started; this is what ends follow mode. */
    val onUserCameraGesture: () -> Unit = {},
    val onClusterTapped: (MapClusterSelection) -> Unit = {},
    /** Map style failed to load; renderer already fell back where possible. */
    val onStyleLoadFailed: (String) -> Unit = {},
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
