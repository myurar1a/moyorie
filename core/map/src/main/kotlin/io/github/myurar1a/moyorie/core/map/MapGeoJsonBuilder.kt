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

    fun resolveLineColor(colorHex: String?, isDarkTheme: Boolean, isExtra: Boolean): String {
        if (isExtra) return if (isDarkTheme) "#78909C" else "#90A4AE"
        if (colorHex != null && HEX_COLOR_REGEX.matches(colorHex)) return colorHex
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
                val points = PolylineCodec.decode(seg.encodedCoords).filter { it.isValid() }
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

    /**
     * Highlights Voronoi cells by role:
     * - `"selected"`: user-tapped station (cyan/teal)
     * - `"nearest"`: real GPS nearest station (amber/orange)
     * - `"none"`: normal unhighlighted cell
     */
    fun buildVoronoiGeoJson(
        cells: List<VoronoiCell>,
        nearestStationId: String?,
        selectedStationId: String? = null,
    ): String {
        if (cells.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            var first = true
            for (cell in cells) {
                if (cell.polygon.size < 3 || cell.polygon.any { !it.isValid() }) continue
                if (!first) append(',')
                first = false
                val role = when {
                    selectedStationId != null && selectedStationId in cell.seed.memberStationIds -> "selected"
                    nearestStationId != null && nearestStationId in cell.seed.memberStationIds -> "nearest"
                    else -> "none"
                }
                val isNearest = role == "nearest"
                val closed = if (cell.polygon.first() == cell.polygon.last()) {
                    cell.polygon
                } else {
                    cell.polygon + cell.polygon.first()
                }
                append("""{"type":"Feature","properties":{"clusterId":${cell.seed.clusterId},"role":"$role","isNearest":$isNearest},"geometry":{"type":"Polygon","coordinates":[[""")
                appendCoords(closed)
                append("]]}}")
            }
            append("]}")
        }
    }

    fun buildTrackGeoJson(trackPoints: List<GeoPoint>): String {
        val validPoints = trackPoints.filter { it.isValid() }
        if (validPoints.size < 2) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"LineString","coordinates":[""")
            appendCoords(validPoints)
            append("]}}]}")
        }
    }

    /** Generates `[1..count] * intervalMeters` concentric geodesic circles around [center]. */
    fun buildDistanceCircleRadii(intervalMeters: Int, count: Int): List<Double> {
        val safeInterval = intervalMeters.coerceAtLeast(100)
        val safeCount = count.coerceIn(1, 10)
        return (1..safeCount).map { it * safeInterval.toDouble() }
    }

    fun buildDistanceCirclesGeoJson(
        center: GeoPoint?,
        intervalMeters: Int,
        count: Int,
    ): String {
        if (center == null || !center.isValid()) return EMPTY_COLLECTION
        val radii = buildDistanceCircleRadii(intervalMeters, count)
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            radii.forEachIndexed { idx, radiusM ->
                if (idx > 0) append(',')
                val ring = circleRing(center, radiusM, steps = 48)
                append("""{"type":"Feature","properties":{"radiusM":$radiusM},"geometry":{"type":"LineString","coordinates":[""")
                appendCoords(ring)
                append("]}}")
            }
            append("]}")
        }
    }

    fun buildUserLocationAccuracyGeoJson(user: UserLocationMarker?): String {
        if (user == null || !user.point.isValid() || user.accuracyMeters <= 0f || !user.accuracyMeters.isFinite()) {
            return EMPTY_COLLECTION
        }
        val ring = circleRing(user.point, user.accuracyMeters.toDouble(), steps = 36)
        return buildString {
            append("""{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"Polygon","coordinates":[[""")
            appendCoords(ring)
            append("]]}}]}")
        }
    }

    fun buildUserLocationDotGeoJson(user: UserLocationMarker?): String {
        if (user == null || !user.point.isValid()) return EMPTY_COLLECTION
        return """{"type":"FeatureCollection","features":[{"type":"Feature","properties":{},"geometry":{"type":"Point","coordinates":[${user.point.lng},${user.point.lat}]}}]}"""
    }

    fun buildPinsGeoJson(pins: List<MapStationPin>, isDarkTheme: Boolean): String {
        val validPins = pins.filter { GeoPoint(it.lat, it.lng).isValid() }
        if (validPins.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            validPins.forEachIndexed { idx, pin ->
                if (idx > 0) append(',')
                val color = pinColor(pin.kind, pin.isNearest, pin.isSelected, isDarkTheme)
                val stroke = if (pin.kind == StationPinKind.EXTRA_CLOSED) "#607D8B" else "#FFFFFF"
                val radius = when {
                    pin.isSelected -> 9.0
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

    fun pinColor(
        kind: StationPinKind,
        isNearest: Boolean,
        isSelected: Boolean,
        isDarkTheme: Boolean,
    ): String = when {
        isSelected -> "#00ACC1"
        isNearest -> "#FF6F00"
        kind == StationPinKind.TARGET -> "#D32F2F"
        kind == StationPinKind.ACCESSED -> "#2E7D32"
        kind == StationPinKind.ARCHIVED_ACCESSED -> if (isDarkTheme) "#78909C" else "#607D8B"
        kind == StationPinKind.EXTRA_CLOSED -> if (isDarkTheme) "#90A4AE" else "#B0BEC5"
        else -> "#1976D2"
    }

    /**
     * Resolves tapped station pin(s). Returns `null` when user taps empty map space far from any pin.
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
            ?.first ?: return null

        val cell = voronoiCells.firstOrNull { nearestPin.stationId in it.seed.memberStationIds }
        val ids = cell?.seed?.memberStationIds?.toList() ?: listOf(nearestPin.stationId)
        return MapClusterSelection(ids, nearestPin.lat, nearestPin.lng)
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

    private fun GeoPoint.isValid(): Boolean =
        lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0

    private fun esc(raw: String): String = buildString(raw.length) {
        for (ch in raw) {
            when (ch) {
                '\\' -> append("\\\\")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                '\b' -> append("\\b")
                '\u000C' -> append("\\f")
                else -> if (ch < ' ') {
                    append("\\u")
                    append(ch.code.toString(16).padStart(4, '0'))
                } else {
                    append(ch)
                }
            }
        }
    }

    private val HEX_COLOR_REGEX = Regex("^#[0-9A-Fa-f]{6}$")
}
