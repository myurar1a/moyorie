package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure GeoJSON string builders shared by MapLibre layers and unit tests.
 */
object MapGeoJsonBuilder {
    const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

    private val RADAR_RADII_METERS = doubleArrayOf(500.0, 1_000.0, 2_000.0)

    fun resolveLineColor(colorHex: String?, isDarkTheme: Boolean, isExtra: Boolean): String {
        if (isExtra) return if (isDarkTheme) "#78909C" else "#90A4AE"
        if (!colorHex.isNullOrBlank()) return colorHex
        return if (isDarkTheme) MapOverlayPayload.FALLBACK_LINE_DARK else MapOverlayPayload.FALLBACK_LINE_LIGHT
    }

    fun buildLinesGeoJson(
        segments: List<MapLineSegment>,
        isDarkTheme: Boolean,
        extraOnly: Boolean,
    ): String {
        val filtered = segments.filter { it.isExtra == extraOnly }
        if (filtered.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            var first = true
            for (seg in filtered) {
                val points = PolylineCodec.decode(seg.encodedCoords)
                if (points.size < 2) continue
                if (!first) append(',')
                first = false
                val color = resolveLineColor(seg.colorHex, isDarkTheme, seg.isExtra)
                append("""{"type":"Feature","properties":{"lineId":"${esc(seg.lineId)}","color":"${esc(color)}"},"geometry":{"type":"LineString","coordinates":[""")
                appendCoords(points)
                append("]}}")
            }
            append("]}")
        }
    }

    fun buildVoronoiGeoJson(
        cells: List<VoronoiCell>,
        nearestStationId: String?,
    ): String {
        if (cells.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            var first = true
            for (cell in cells) {
                if (cell.polygon.size < 3) continue
                if (!first) append(',')
                first = false
                val isNearest = nearestStationId != null && nearestStationId in cell.seed.memberStationIds
                val closed = if (cell.polygon.first() == cell.polygon.last()) {
                    cell.polygon
                } else {
                    cell.polygon + cell.polygon.first()
                }
                append("""{"type":"Feature","properties":{"clusterId":${cell.seed.clusterId},"isNearest":$isNearest},"geometry":{"type":"Polygon","coordinates":[[""")
                appendCoords(closed)
                append("]]}}")
            }
            append("]}")
        }
    }

    fun buildTrackGeoJson(trackPoints: List<GeoPoint>): String {
        if (trackPoints.size < 2) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
            appendCoords(trackPoints)
            append("]}}]}")
        }
    }

    fun buildRadarCirclesGeoJson(center: GeoPoint?): String {
        if (center == null) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            RADAR_RADII_METERS.forEachIndexed { idx, radiusM ->
                if (idx > 0) append(',')
                val ring = circleRing(center, radiusM, steps = 48)
                append("""{"type":"Feature","properties":{"radiusM":$radiusM},"geometry":{"type":"LineString","coordinates":[""")
                appendCoords(ring)
                append("]}}")
            }
            append("]}")
        }
    }

    fun buildPinsGeoJson(pins: List<MapStationPin>, isDarkTheme: Boolean): String {
        if (pins.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            pins.forEachIndexed { idx, pin ->
                if (idx > 0) append(',')
                val color = pinColor(pin.kind, pin.isNearest, isDarkTheme)
                val stroke = if (pin.kind == StationPinKind.EXTRA_CLOSED) "#607D8B" else "#FFFFFF"
                val radius = when {
                    pin.isNearest -> 8.0
                    pin.kind == StationPinKind.TARGET -> 7.0
                    pin.kind == StationPinKind.EXTRA_CLOSED || pin.kind == StationPinKind.ARCHIVED_ACCESSED -> 4.5
                    else -> 5.5
                }
                append(
                    """{"type":"Feature","properties":{"stationId":"${esc(pin.stationId)}","kind":"${pin.kind.name}","color":"$color","stroke":"$stroke","radius":$radius},"geometry":{"type":"Point","coordinates":[${pin.lng},${pin.lat}]}}""",
                )
            }
            append("]}")
        }
    }

    fun pinColor(kind: StationPinKind, isNearest: Boolean, isDarkTheme: Boolean): String = when {
        isNearest -> "#FF6F00"
        kind == StationPinKind.TARGET -> "#D32F2F"
        kind == StationPinKind.ACCESSED -> "#2E7D32"
        kind == StationPinKind.ARCHIVED_ACCESSED -> if (isDarkTheme) "#78909C" else "#607D8B"
        kind == StationPinKind.EXTRA_CLOSED -> if (isDarkTheme) "#90A4AE" else "#B0BEC5"
        else -> "#1976D2"
    }

    /**
     * Resolves all station IDs belonging to the tapped pin/Voronoi cluster using `memberStationIds`.
     */
    fun resolveTappedCluster(
        tapLat: Double,
        tapLng: Double,
        voronoiCells: List<VoronoiCell>,
        pins: List<MapStationPin>,
        maxTapDistanceMeters: Double = 350.0,
    ): MapClusterSelection? {
        val nearestPin = pins
            .map { it to SimpleApproxDistanceCalculator.distanceMeters(tapLat, tapLng, it.lat, it.lng) }
            .filter { it.second <= maxTapDistanceMeters }
            .minByOrNull { it.second }
            ?.first

        if (nearestPin != null) {
            val cell = voronoiCells.firstOrNull { nearestPin.stationId in it.seed.memberStationIds }
            val ids = cell?.seed?.memberStationIds?.toList() ?: listOf(nearestPin.stationId)
            return MapClusterSelection(ids, nearestPin.lat, nearestPin.lng)
        }

        val nearestCell = voronoiCells
            .map { it to SimpleApproxDistanceCalculator.distanceMeters(tapLat, tapLng, it.seed.lat, it.seed.lng) }
            .minByOrNull { it.second }
            ?.first
        return nearestCell?.let {
            MapClusterSelection(it.seed.memberStationIds.toList(), it.seed.lat, it.seed.lng)
        }
    }

    private fun circleRing(center: GeoPoint, radiusMeters: Double, steps: Int): List<GeoPoint> {
        val dLat = radiusMeters / 111_320.0
        val cosLat = cos(center.lat * PI / 180.0).coerceAtLeast(0.01)
        val dLng = radiusMeters / (111_320.0 * cosLat)
        return (0..steps).map { step ->
            val angle = (2.0 * PI * step) / steps
            GeoPoint(
                lat = center.lat + dLat * sin(angle),
                lng = center.lng + dLng * cos(angle),
            )
        }
    }

    private fun StringBuilder.appendCoords(points: List<GeoPoint>) {
        points.forEachIndexed { idx, pt ->
            if (idx > 0) append(',')
            append('[').append(pt.lng).append(',').append(pt.lat).append(']')
        }
    }

    private fun esc(raw: String): String =
        raw.replace("\\", "\\\\").replace("\"", "\\\"")
}
