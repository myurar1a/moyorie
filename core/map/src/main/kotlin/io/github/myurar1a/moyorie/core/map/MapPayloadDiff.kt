package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.VoronoiCell

/**
 * Which overlay groups must be rebuilt when moving from one payload to the
 * next. Shared by both renderers so the diff rules (and their tests) exist
 * once: a GPS fix that only moved the user dot must not rebuild pins,
 * lines, or Voronoi GeoJSON, and a camera-only change rebuilds nothing.
 */
data class MapOverlayGroupDiff(
    val lines: Boolean,
    val voronoi: Boolean,
    val track: Boolean,
    val radar: Boolean,
    val pins: Boolean,
    val userLocation: Boolean,
) {
    val any: Boolean get() = lines || voronoi || track || radar || pins || userLocation

    companion object {
        val NONE = MapOverlayGroupDiff(false, false, false, false, false, false)
        val ALL = MapOverlayGroupDiff(true, true, true, true, true, true)
    }
}

object MapPayloadDiff {

    fun diff(previous: MapOverlayPayload?, next: MapOverlayPayload): MapOverlayGroupDiff {
        if (previous == null) return MapOverlayGroupDiff.ALL
        return MapOverlayGroupDiff(
            lines = previous.lineSegments != next.lineSegments ||
                previous.showLinePolylines != next.showLinePolylines ||
                previous.isDarkTheme != next.isDarkTheme,
            voronoi = previous.voronoiCells != next.voronoiCells ||
                previous.voronoiGameCells != next.voronoiGameCells ||
                previous.voronoiRealCells != next.voronoiRealCells ||
                previous.voronoiShowGameSpec != next.voronoiShowGameSpec ||
                previous.voronoiShowRealDistance != next.voronoiShowRealDistance ||
                previous.voronoiGameColorHex != next.voronoiGameColorHex ||
                previous.voronoiRealColorHex != next.voronoiRealColorHex ||
                previous.voronoiJudgmentKind != next.voronoiJudgmentKind ||
                previous.nearestStationId != next.nearestStationId ||
                previous.selectedStationId != next.selectedStationId ||
                previous.showVoronoi != next.showVoronoi ||
                previous.voronoiAccessedFillEnabled != next.voronoiAccessedFillEnabled ||
                previous.voronoiAccessedFillColorHex != next.voronoiAccessedFillColorHex ||
                previous.voronoiAccessedFillOpacity != next.voronoiAccessedFillOpacity ||
                previous.accessedStationIds != next.accessedStationIds,
            track = previous.trackPoints != next.trackPoints,
            radar = previous.userLocation != next.userLocation ||
                previous.showDistanceCircles != next.showDistanceCircles ||
                previous.distanceCircleIntervalMeters != next.distanceCircleIntervalMeters ||
                previous.distanceCircleCount != next.distanceCircleCount,
            pins = previous.pins != next.pins ||
                previous.isDarkTheme != next.isDarkTheme ||
                previous.pinColorMode != next.pinColorMode ||
                previous.stationPinAttrAccessOutlineEnabled != next.stationPinAttrAccessOutlineEnabled,
            userLocation = previous.userLocation != next.userLocation,
        )
    }
}

/** Fill role of a Voronoi cell; [ACCESSED] wins over nearest/selected when the fill is on. */
enum class VoronoiFillRole { SELECTED, NEAREST, ACCESSED, NONE }

/** Boundary emphasis role, kept independent so both facts survive (design §7.5). */
enum class VoronoiBoundaryRole { SELECTED, NEAREST, NONE }

data class VoronoiCellStyle(
    val fillRole: VoronoiFillRole,
    val boundaryRole: VoronoiBoundaryRole,
    /** #RRGGBB, or null for transparent. */
    val fillColorHex: String?,
    val fillOpacity: Float,
    val isAccessed: Boolean,
)

object VoronoiCellStyleResolver {
    const val SELECTED_FILL_HEX = "#00ACC1"
    const val SELECTED_FILL_OPACITY = 0.22f
    const val NEAREST_FILL_HEX = "#FF8F00"
    const val NEAREST_FILL_OPACITY = 0.16f
    const val DEFAULT_ACCESSED_FILL_HEX = "#43A047"

    private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")

    fun resolve(
        cell: VoronoiCell,
        nearestStationId: String?,
        selectedStationId: String?,
        accessedStationIds: Set<String>,
        accessedFillEnabled: Boolean,
        accessedFillColorHex: String,
        accessedFillOpacity: Float,
    ): VoronoiCellStyle {
        val members = cell.seed.memberStationIds
        val isSelected = selectedStationId != null && selectedStationId in members
        val isNearest = nearestStationId != null && nearestStationId in members
        // Same-position cluster: accessed if any member is accessed.
        val isAccessed = members.any { it in accessedStationIds }
        val boundaryRole = when {
            isSelected -> VoronoiBoundaryRole.SELECTED
            isNearest -> VoronoiBoundaryRole.NEAREST
            else -> VoronoiBoundaryRole.NONE
        }
        // Boundary-emphasis scheme: an accessed cell keeps the user's fill
        // colour even when nearest/selected; the thick orange/cyan boundary
        // carries the nearest/selected fact. Unaccessed nearest/selected
        // cells keep their legacy tinted fill.
        return when {
            accessedFillEnabled && isAccessed -> VoronoiCellStyle(
                fillRole = VoronoiFillRole.ACCESSED,
                boundaryRole = boundaryRole,
                fillColorHex = accessedFillColorHex.takeIf { HEX_COLOR_REGEX.matches(it) }
                    ?: DEFAULT_ACCESSED_FILL_HEX,
                fillOpacity = accessedFillOpacity.coerceIn(0f, 1f),
                isAccessed = true,
            )
            isSelected -> VoronoiCellStyle(
                VoronoiFillRole.SELECTED, boundaryRole,
                SELECTED_FILL_HEX, SELECTED_FILL_OPACITY, isAccessed,
            )
            isNearest -> VoronoiCellStyle(
                VoronoiFillRole.NEAREST, boundaryRole,
                NEAREST_FILL_HEX, NEAREST_FILL_OPACITY, isAccessed,
            )
            else -> VoronoiCellStyle(
                VoronoiFillRole.NONE, boundaryRole, null, 0f, isAccessed,
            )
        }
    }
}
