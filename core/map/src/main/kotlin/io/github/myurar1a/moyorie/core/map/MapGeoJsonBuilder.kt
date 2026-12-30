package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineKind
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.StationPinStyle
import io.github.myurar1a.moyorie.core.model.StationPinStyleResolver
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure GeoJSON string builders shared by MapLibre layers and unit tests.
 */
object MapGeoJsonBuilder {
    const val EMPTY_COLLECTION = """{"type":"FeatureCollection","features":[]}"""

    /**
     * JR and Shinkansen share one railway map symbol — black outline, band,
     * coloured dashes on top — with band/dash colours switching by
     * (kind x light/dark):
     *
     * | kind       | theme | band      | dash      |
     * |------------|-------|-----------|-----------|
     * | JR         | light | `#DEE2E6` | `#A0A0A0` |
     * | Shinkansen | light | `#FFFFFF` | `#118CA1` |
     * | JR         | dark  | `#8FA1AB` | `#161616` |
     * | Shinkansen | dark  | `#0F778A` | `#161616` |
     *
     * The outline is always black. All three railway layers are opaque.
     * Dash length is 6x and gap 3x the band width (MapLibre
     * `lineDasharray [6, 3]`, whose units are line-width multiples; Google
     * Dash/Gap in px = band width px x 6 / x 3).
     */
    const val RAIL_OUTLINE_HEX = "#000000"
    const val JR_BAND_LIGHT_HEX = "#DEE2E6"
    const val JR_DASH_LIGHT_HEX = "#A0A0A0"
    const val JR_BAND_DARK_HEX = "#8FA1AB"
    const val JR_DASH_DARK_HEX = "#161616"
    const val SHINKANSEN_BAND_LIGHT_HEX = "#FFFFFF"
    const val SHINKANSEN_DASH_LIGHT_HEX = "#118CA1"
    const val SHINKANSEN_BAND_DARK_HEX = "#0F778A"
    const val SHINKANSEN_DASH_DARK_HEX = "#161616"

    /** Dash / gap length as multiples of the band (dash layer) width. */
    const val RAIL_DASH_WIDTH_MULTIPLE = 6f
    const val RAIL_GAP_WIDTH_MULTIPLE = 3f

    /** Colours of the three railway layers for one (kind, theme) pair. */
    data class RailLineColors(
        val outlineHex: String,
        val bandHex: String,
        val dashHex: String,
    )

    /**
     * Railway symbol colours for [kind], or null for [LineKind.OTHER]
     * (ordinary solid line in its own colour). Extra (closed) lines are
     * handled by the caller and never reach the railway symbol.
     */
    fun resolveRailColors(kind: LineKind, isDarkTheme: Boolean): RailLineColors? = when (kind) {
        LineKind.JR -> RailLineColors(
            outlineHex = RAIL_OUTLINE_HEX,
            bandHex = if (isDarkTheme) JR_BAND_DARK_HEX else JR_BAND_LIGHT_HEX,
            dashHex = if (isDarkTheme) JR_DASH_DARK_HEX else JR_DASH_LIGHT_HEX,
        )
        LineKind.SHINKANSEN -> RailLineColors(
            outlineHex = RAIL_OUTLINE_HEX,
            bandHex = if (isDarkTheme) SHINKANSEN_BAND_DARK_HEX else SHINKANSEN_BAND_LIGHT_HEX,
            dashHex = if (isDarkTheme) SHINKANSEN_DASH_DARK_HEX else SHINKANSEN_DASH_LIGHT_HEX,
        )
        LineKind.OTHER -> null
    }

    /**
     * Line widths. The JR/Shinkansen symbol's total width (its outline) is
     * only ~1.2-1.35x an ordinary line, so it reads as a railway symbol
     * without dominating the map; the band and the dashes share the
     * narrower width inside it.
     */
    const val MAPLIBRE_OTHER_LINE_WIDTH = 3.0f
    const val MAPLIBRE_RAIL_OUTLINE_WIDTH = 4.0f
    const val MAPLIBRE_RAIL_BAND_WIDTH = 3.2f
    const val GOOGLE_OTHER_LINE_WIDTH_PX = 7f
    const val GOOGLE_RAIL_OUTLINE_WIDTH_PX = 9.5f
    const val GOOGLE_RAIL_BAND_WIDTH_PX = 8f

    fun resolveLineColor(colorHex: String?, isDarkTheme: Boolean, isExtra: Boolean): String {
        if (isExtra) return if (isDarkTheme) "#78909C" else "#90A4AE"
        if (colorHex != null && HEX_COLOR_REGEX.matches(colorHex)) return colorHex
        return if (isDarkTheme) MapOverlayPayload.FALLBACK_LINE_DARK else MapOverlayPayload.FALLBACK_LINE_LIGHT
    }

    /**
     * Dash/line colour by kind: for JR/Shinkansen this is the dash colour
     * of the railway symbol (see [resolveRailColors] for band/outline).
     * Everything else keeps its line colour. Extra (closed) lines stay
     * grey regardless of kind, per docs/04.
     */
    fun resolveLineColor(segment: MapLineSegment, isDarkTheme: Boolean): String = when {
        segment.isExtra -> resolveLineColor(segment.colorHex, isDarkTheme, isExtra = true)
        else -> resolveRailColors(segment.lineKind, isDarkTheme)?.dashHex
            ?: resolveLineColor(segment.colorHex, isDarkTheme, isExtra = false)
    }

    /** Band colour by kind; ordinary/extra lines repeat their line colour. */
    fun resolveBandColor(segment: MapLineSegment, isDarkTheme: Boolean): String = when {
        segment.isExtra -> resolveLineColor(segment, isDarkTheme)
        else -> resolveRailColors(segment.lineKind, isDarkTheme)?.bandHex
            ?: resolveLineColor(segment, isDarkTheme)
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
                val color = resolveLineColor(seg, isDarkTheme)
                val bandColor = resolveBandColor(seg, isDarkTheme)
                append("""{"type":"Feature","properties":{"lineId":"${esc(seg.lineId)}","color":"${esc(color)}","bandColor":"${esc(bandColor)}","outlineColor":"$RAIL_OUTLINE_HEX","kind":"${seg.lineKind.name}"},"geometry":{"type":"LineString","coordinates":[""")
                appendCoords(points)
                append("]}}")
            }
            append("]}")
        }
    }

    /**
     * Voronoi cells with data-driven fill/boundary properties.
     *
     * Fill role and boundary role are resolved separately
     * ([VoronoiCellStyleResolver]): with the accessed fill on, an accessed
     * nearest/selected cell keeps the user's fill colour and is marked by a
     * thick orange/cyan boundary instead (boundary-emphasis scheme).
     * [showBoundary] controls the normal cell borders; the nearest/selected
     * emphasis boundary is drawn even when borders are off, as long as cells
     * exist (fill-only mode). [normalBoundaryColorHex] is the configured
     * boundary colour for this diagram (game-spec / real-distance); invalid
     * values fall back to the default grey-blue. Callers building the
     * non-judgment diagram pass no nearest/selected/accessed input, so it
     * renders as plain boundaries in that colour.
     */
    fun buildVoronoiGeoJson(
        cells: List<VoronoiCell>,
        nearestStationId: String?,
        selectedStationId: String? = null,
        accessedStationIds: Set<String> = emptySet(),
        accessedFillEnabled: Boolean = false,
        accessedFillColorHex: String = VoronoiCellStyleResolver.DEFAULT_ACCESSED_FILL_HEX,
        accessedFillOpacity: Float = 0.18f,
        showBoundary: Boolean = true,
        normalBoundaryColorHex: String? = null,
    ): String {
        if (cells.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            var first = true
            for (cell in cells) {
                if (cell.polygon.size < 3 || cell.polygon.any { !it.isValid() }) continue
                if (!first) append(',')
                first = false
                val style = VoronoiCellStyleResolver.resolve(
                    cell = cell,
                    nearestStationId = nearestStationId,
                    selectedStationId = selectedStationId,
                    accessedStationIds = accessedStationIds,
                    accessedFillEnabled = accessedFillEnabled,
                    accessedFillColorHex = accessedFillColorHex,
                    accessedFillOpacity = accessedFillOpacity,
                )
                val role = style.fillRole.name.lowercase()
                val isNearest = style.boundaryRole == VoronoiBoundaryRole.NEAREST
                val fillColor = style.fillColorHex ?: "#000000"
                val boundaryColor = when (style.boundaryRole) {
                    VoronoiBoundaryRole.SELECTED -> "#00ACC1"
                    VoronoiBoundaryRole.NEAREST -> "#FF6F00"
                    VoronoiBoundaryRole.NONE -> normalBoundaryColorHex
                        ?.takeIf { HEX_COLOR_REGEX.matches(it) } ?: "#607D8B"
                }
                val boundaryWidth = when (style.boundaryRole) {
                    VoronoiBoundaryRole.SELECTED, VoronoiBoundaryRole.NEAREST -> 3.0
                    VoronoiBoundaryRole.NONE -> if (showBoundary) 1.2 else 0.0
                }
                val boundaryOpacity = when (style.boundaryRole) {
                    VoronoiBoundaryRole.SELECTED, VoronoiBoundaryRole.NEAREST -> 0.95
                    VoronoiBoundaryRole.NONE -> if (showBoundary) 0.6 else 0.0
                }
                val closed = if (cell.polygon.first() == cell.polygon.last()) {
                    cell.polygon
                } else {
                    cell.polygon + cell.polygon.first()
                }
                append(
                    """{"type":"Feature","properties":{"clusterId":${cell.seed.clusterId},"role":"$role","isNearest":$isNearest,""" +
                        """"fillColor":"$fillColor","fillOpacity":${style.fillOpacity},""" +
                        """"boundaryColor":"$boundaryColor","boundaryWidth":$boundaryWidth,"boundaryOpacity":$boundaryOpacity},""" +
                        """"geometry":{"type":"Polygon","coordinates":[[""",
                )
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

    /**
     * Resolves a pin's drawing style through the shared
     * [StationPinStyleResolver] (core/model), so MapLibre, Google Maps and
     * the mini radar all colour stations identically in both colour modes.
     */
    fun pinStyle(
        pin: MapStationPin,
        mode: StationPinColorMode,
        outlineEnabled: Boolean,
    ): StationPinStyle = StationPinStyleResolver.resolve(
        mode = mode,
        attr = pin.ekimemoAttr,
        accessed = pin.isAccessed || pin.kind == StationPinKind.ACCESSED,
        designated = pin.isDesignated || pin.kind == StationPinKind.TARGET,
        nearest = pin.isNearest,
        selected = pin.isSelected,
        deleted = pin.isDeleted,
        outlineEnabled = outlineEnabled,
        newStationState = pin.newStationState,
    )

    /** Base pin radius in MapLibre circle units, before [StationPinStyle.radiusScale]. */
    fun pinBaseRadius(pin: MapStationPin): Double = when {
        pin.isSelected -> 9.0
        pin.isNearest -> 8.0
        pin.kind == StationPinKind.TARGET -> 7.0
        pin.isDeleted -> 4.5
        else -> 5.5
    }

    fun buildPinsGeoJson(
        pins: List<MapStationPin>,
        isDarkTheme: Boolean,
        mode: StationPinColorMode = StationPinColorMode.ACCESS_STATE,
        outlineEnabled: Boolean = true,
    ): String {
        val validPins = pins.filter { GeoPoint(it.lat, it.lng).isValid() }
        if (validPins.isEmpty()) return EMPTY_COLLECTION
        return buildString {
            append("""{"type":"FeatureCollection","features":[""")
            validPins.forEachIndexed { idx, pin ->
                if (idx > 0) append(',')
                val style = pinStyle(pin, mode, outlineEnabled)
                val radius = pinBaseRadius(pin) * style.radiusScale
                // Designated-station ring (attribute mode): drawn by a second
                // circle layer; ringAlpha 0 hides it without a layer filter.
                val ringColor = style.ringArgb?.let { argbToHex(it) } ?: "#000000"
                val ringAlpha = if (style.ringArgb != null) 1.0 else 0.0
                val ringRadius = radius * 1.55
                // Accessed-station centre dot (attribute mode): a third
                // circle layer above the pin; centerDotAlpha 0 hides it.
                // Its radius stays well inside the pin, clear of the ring.
                val centerDotColor = style.centerDotArgb?.let { argbToHex(it) } ?: "#000000"
                val centerDotAlpha = if (style.centerDotArgb != null) 1.0 else 0.0
                val centerDotRadius = radius * style.centerDotRadiusScale
                val centerDotStrokeWidth = if (style.centerDotArgb != null) 1.0 else 0.0
                append(
                    """{"type":"Feature","properties":{"stationId":"${esc(pin.stationId)}","kind":"${pin.kind.name}",""" +
                        """"color":"${argbToHex(style.fillArgb)}","alpha":${style.alpha.coerceIn(0f, 1f)},""" +
                        """"stroke":"${argbToHex(style.strokeArgb)}","strokeWidth":${style.strokeWidthPx},""" +
                        """"radius":$radius,"ringColor":"$ringColor","ringAlpha":$ringAlpha,"ringRadius":$ringRadius,""" +
                        """"centerDotColor":"$centerDotColor","centerDotAlpha":$centerDotAlpha,"centerDotRadius":$centerDotRadius,"centerDotStrokeWidth":$centerDotStrokeWidth},""" +
                        """"geometry":{"type":"Point","coordinates":[${pin.lng},${pin.lat}]}}""",
                )
            }
            append("]}")
        }
    }

    /** Legacy access-state fill colour, kept for callers that only need a hex swatch. */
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

    /** 0xAARRGGBB (as Long) -> "#RRGGBB"; alpha travels separately. */
    fun argbToHex(argb: Long): String {
        val rgb = argb and 0xFFFFFFL
        return "#" + rgb.toString(16).uppercase().padStart(6, '0')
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
