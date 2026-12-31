package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineKind
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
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
    /** Station-memory attribute for [StationPinColorMode.EKIMEMO_ATTR]; null = not imported. */
    val ekimemoAttr: EkimemoAttr? = null,
    /**
     * Access/designated state kept separately from [kind]: [kind] collapses
     * them (TARGET wins over ACCESSED), but attribute-mode colouring needs
     * both (fill = attribute, centre dot = accessed, ring = designated).
     */
    val isAccessed: Boolean = false,
    val isDesignated: Boolean = false,
    /** Red/yellow/today classification for the centre dot; null = unknown. */
    val newStationState: NewStationState? = null,
) {
    val isDeleted: Boolean
        get() = kind == StationPinKind.ARCHIVED_ACCESSED || kind == StationPinKind.EXTRA_CLOSED
}

data class MapLineSegment(
    val lineId: String,
    val encodedCoords: String,
    val colorHex: String?,
    val isExtra: Boolean,
    /**
     * JR and Shinkansen render as the same outline + band + dashes railway
     * symbol; band/dash colours switch by (kind x light/dark), see
     * MapGeoJsonBuilder.resolveRailColors.
     */
    val lineKind: LineKind = LineKind.OTHER,
)

/** Which metric a Voronoi diagram was built for (see core/engine VoronoiProjection). */
enum class VoronoiDiagramKind {
    GAME_SPEC,
    REAL_DISTANCE,
}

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
    /**
     * Legacy single-diagram cells (the judgment diagram). Kept for
     * compatibility: renderers use it only as a fallback for the judgment
     * side when the corresponding dual field below is empty. New callers
     * should populate [voronoiGameCells] / [voronoiRealCells] instead and
     * leave this empty.
     */
    val voronoiCells: List<VoronoiCell> = emptyList(),
    /** Game-spec (raw lat/lng Euclidean) Voronoi cells. */
    val voronoiGameCells: List<VoronoiCell> = emptyList(),
    /** Real-distance (cos-corrected) Voronoi cells. */
    val voronoiRealCells: List<VoronoiCell> = emptyList(),
    /** Boundary display toggles, mirroring the AppSettings of the same name. */
    val voronoiShowGameSpec: Boolean = true,
    val voronoiShowRealDistance: Boolean = false,
    /** Normal boundary colours "#RRGGBB" per diagram. */
    val voronoiGameColorHex: String = "#1E88E5",
    val voronoiRealColorHex: String = "#607D8B",
    /**
     * Which diagram is the judgment diagram for the current distance mode
     * (game-spec mode -> [VoronoiDiagramKind.GAME_SPEC], precise mode ->
     * [VoronoiDiagramKind.REAL_DISTANCE]). Nearest/selected emphasis and
     * the accessed fill apply to this side only; the other side is plain
     * boundary lines in its configured colour.
     */
    val voronoiJudgmentKind: VoronoiDiagramKind = VoronoiDiagramKind.GAME_SPEC,
    val trackPoints: List<GeoPoint> = emptyList(),
    val showLinePolylines: Boolean = true,
    /** Voronoi boundary lines. Cells are also generated when only the accessed fill is on. */
    val showVoronoi: Boolean = true,
    val showDistanceCircles: Boolean = false,
    val distanceCircleIntervalMeters: Int = 500,
    val distanceCircleCount: Int = 3,
    /**
     * Effective pin colour mode. Callers resolve the attribute-data fallback
     * (EKIMEMO_ATTR with no imported attributes -> ACCESS_STATE) before
     * building the payload, so renderers never second-guess it.
     */
    val pinColorMode: StationPinColorMode = StationPinColorMode.ACCESS_STATE,
    val stationPinAttrAccessOutlineEnabled: Boolean = true,
    /** Accessed-area (Voronoi cell) fill; boundary emphasis marks nearest/selected. */
    val voronoiAccessedFillEnabled: Boolean = false,
    val voronoiAccessedFillColorHex: String = "#43A047",
    val voronoiAccessedFillOpacity: Float = 0.30f,
    /**
     * Accessed station ids intersecting the rendered cells. Empty when the
     * fill is off, so access changes do not churn the payload diff then.
     */
    val accessedStationIds: Set<String> = emptySet(),
    /**
     * Top viewport padding in px (bottom edge of the top status bar).
     * Renderers apply it via the SDK padding API so the camera centre
     * sits midway between the bar's bottom edge and the screen bottom
     * (UX round 4). 0 = no obstruction (wide landscape side panel).
     */
    val viewportTopPaddingPx: Int = 0,
) {
    /** Game cells, falling back to legacy [voronoiCells] on the judgment side. */
    val effectiveGameVoronoiCells: List<VoronoiCell>
        get() = voronoiGameCells.ifEmpty {
            if (voronoiJudgmentKind == VoronoiDiagramKind.GAME_SPEC) voronoiCells else emptyList()
        }

    /** Real-distance cells, falling back to legacy [voronoiCells] on the judgment side. */
    val effectiveRealVoronoiCells: List<VoronoiCell>
        get() = voronoiRealCells.ifEmpty {
            if (voronoiJudgmentKind == VoronoiDiagramKind.REAL_DISTANCE) voronoiCells else emptyList()
        }

    /** Cells of the judgment diagram (emphasis / accessed fill / tap target). */
    val judgmentVoronoiCells: List<VoronoiCell>
        get() = when (voronoiJudgmentKind) {
            VoronoiDiagramKind.GAME_SPEC -> effectiveGameVoronoiCells
            VoronoiDiagramKind.REAL_DISTANCE -> effectiveRealVoronoiCells
        }

    companion object {
        const val DEFAULT_OPENFREEMAP_LIGHT = "https://tiles.openfreemap.org/styles/liberty"

        /** Fallback dark style (Fiord), used when a custom style fails to load. */
        const val DEFAULT_OPENFREEMAP_DARK = "https://tiles.openfreemap.org/styles/fiord"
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
    /**
     * Live bearing while the camera is moving (not only at idle), so the
     * compass button can appear/reset during a rotation gesture. Renderers
     * throttle to meaningful changes; this must not trigger data refreshes.
     */
    val onBearingChanged: (Double) -> Unit = {},
    val onClusterTapped: (MapClusterSelection) -> Unit = {},
    /** Map style failed to load; renderer already fell back where possible. */
    val onStyleLoadFailed: (String) -> Unit = {},
)

fun Station.toMapPin(
    kind: StationPinKind,
    isNearest: Boolean,
    isSelected: Boolean = false,
    isAccessed: Boolean = kind == StationPinKind.ACCESSED,
    isDesignated: Boolean = kind == StationPinKind.TARGET,
    newStationState: NewStationState? = null,
): MapStationPin = MapStationPin(
    stationId = stationId,
    name = name,
    primaryLineName = primaryLineName,
    lat = lat,
    lng = lng,
    kind = kind,
    isNearest = isNearest,
    isSelected = isSelected,
    ekimemoAttr = ekimemoAttr,
    isAccessed = isAccessed,
    isDesignated = isDesignated,
    newStationState = newStationState,
)
