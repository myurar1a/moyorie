package io.github.myurar1a.moyorie.core.map

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.tooling.preview.Preview
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min

/**
 * Lightweight pure-Compose Canvas mini radar (concentric rings + simplified
 * Voronoi edges + station dots).
 *
 * [center] is the user's current position; when it is null there is no user
 * position to show, so no user dot is drawn (previously a dot was drawn at
 * the canvas centre even with no fix, implying a position that did not
 * exist). Pins outside [radiusMeters] are omitted rather than drawn
 * off-canvas at misleading positions.
 */
@Composable
fun MiniRadarCanvas(
    center: GeoPoint?,
    pins: List<MapStationPin>,
    voronoiCells: List<VoronoiCell> = emptyList(),
    radiusMeters: Double = 2_000.0,
    isDarkTheme: Boolean = false,
    pinColorMode: StationPinColorMode = StationPinColorMode.ACCESS_STATE,
    stationPinAttrAccessOutlineEnabled: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (isDarkTheme) Color(0xFF1A1F24) else Color(0xFFF5F7FA)
    val ringColor = if (isDarkTheme) Color(0x5590CAF9) else Color(0x661976D2)
    val voronoiColor = if (isDarkTheme) Color(0x44CFD8DC) else Color(0x44455A64)
    val userColor = Color(0xFF00B0FF)
    val safeRadiusMeters = radiusMeters.takeIf { it.isFinite() && it > 0.0 } ?: 2_000.0
    val validCenter = center?.takeIf {
        it.lat.isFinite() && it.lng.isFinite() && it.lat in -90.0..90.0 && it.lng in -180.0..180.0
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val maxR = min(size.width, size.height) * 0.45f

        // 1. Concentric radar rings
        listOf(0.25f, 0.5f, 1.0f).forEach { frac ->
            drawCircle(
                color = ringColor,
                radius = maxR * frac,
                center = Offset(cx, cy),
                style = Stroke(width = 1.5f),
            )
        }

        if (validCenter != null) {
            val cosLat = cos(validCenter.lat * PI / 180.0).coerceAtLeast(0.01)
            // Metres per degree for R = 6,371,000 m, matching the engine's
            // simple approximation, on both axes.
            fun offsetMeters(lat: Double, lng: Double): Pair<Double, Double> {
                val dxM = (lng - validCenter.lng) * METERS_PER_DEGREE * cosLat
                val dyM = (lat - validCenter.lat) * METERS_PER_DEGREE
                return dxM to dyM
            }
            fun toOffset(lat: Double, lng: Double): Offset {
                val (dxM, dyM) = offsetMeters(lat, lng)
                return Offset(
                    x = cx + (dxM / safeRadiusMeters).toFloat() * maxR,
                    y = cy - (dyM / safeRadiusMeters).toFloat() * maxR,
                )
            }

            clipRect(left = cx - maxR, top = cy - maxR, right = cx + maxR, bottom = cy + maxR) {
                // 2. Simplified Voronoi lines
                val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
                for (cell in voronoiCells) {
                    val poly = cell.polygon
                    if (poly.size < 3 || poly.any { !it.lat.isFinite() || !it.lng.isFinite() }) continue
                    for (i in poly.indices) {
                        val a = toOffset(poly[i].lat, poly[i].lng)
                        val b = toOffset(poly[(i + 1) % poly.size].lat, poly[(i + 1) % poly.size].lng)
                        drawLine(color = voronoiColor, start = a, end = b, strokeWidth = 1.2f, pathEffect = dash)
                    }
                }

                // 3. Station dots within the radar radius, styled by the
                // same StationPinStyleResolver as the full maps.
                for (pin in pins) {
                    if (!pin.lat.isFinite() || !pin.lng.isFinite()) continue
                    val (dxM, dyM) = offsetMeters(pin.lat, pin.lng)
                    if (hypot(dxM, dyM) > safeRadiusMeters) continue
                    val pt = toOffset(pin.lat, pin.lng)
                    val style = MapGeoJsonBuilder.pinStyle(
                        pin, pinColorMode, stationPinAttrAccessOutlineEnabled,
                    )
                    val baseR = when {
                        pin.isSelected -> 9f
                        pin.isNearest -> 8f
                        pin.isDeleted -> 4f
                        else -> 5f
                    }
                    val r = baseR * style.radiusScale
                    style.ringArgb?.let { ringArgb ->
                        drawCircle(
                            color = Color(ringArgb.toInt()),
                            radius = r * 1.55f,
                            center = pt,
                            style = Stroke(width = 2f),
                        )
                    }
                    drawCircle(
                        color = Color(style.fillArgb.toInt()).copy(alpha = style.alpha.coerceIn(0f, 1f)),
                        radius = r,
                        center = pt,
                    )
                    // Accessed-station centre dot (attribute mode), well
                    // inside the pin and clear of the designated ring.
                    style.centerDotArgb?.let { centerDotArgb ->
                        drawCircle(
                            color = Color.White,
                            radius = r * style.centerDotRadiusScale + 1f,
                            center = pt,
                        )
                        drawCircle(
                            color = Color(centerDotArgb.toInt()),
                            radius = r * style.centerDotRadiusScale,
                            center = pt,
                        )
                    }
                    drawCircle(
                        color = Color(style.strokeArgb.toInt()),
                        radius = r,
                        center = pt,
                        style = Stroke(width = style.strokeWidthPx.coerceAtLeast(1f)),
                    )
                }
            }

            // 4. User dot at centre, only when a real centre was supplied.
            drawCircle(color = userColor, radius = 6f, center = Offset(cx, cy))
            drawCircle(color = Color.White, radius = 7.5f, center = Offset(cx, cy), style = Stroke(width = 2f))
        }
    }
}

private const val METERS_PER_DEGREE = 111_194.9266

@Preview(showBackground = true, widthDp = 220, heightDp = 220)
@Composable
private fun MiniRadarCanvasPreview() {
    MaterialTheme {
        val center = GeoPoint(35.6812, 139.7671)
        MiniRadarCanvas(
            center = center,
            pins = listOf(
                MapStationPin("1", "東京", "JR山手線", 35.6812, 139.7671, StationPinKind.ACCESSED, isNearest = true),
                MapStationPin("2", "有楽町", "JR山手線", 35.6750, 139.7630, StationPinKind.UNACCESSED),
                MapStationPin("3", "神田", "JR山手線", 35.6917, 139.7709, StationPinKind.TARGET),
            ),
            voronoiCells = listOf(
                VoronoiCell(
                    VoronoiSeed(0, 0.0, 0.0, 35.6812, 139.7671, "1", setOf("1")),
                    listOf(
                        GeoPoint(35.676, 139.760),
                        GeoPoint(35.687, 139.760),
                        GeoPoint(35.687, 139.775),
                        GeoPoint(35.676, 139.775),
                    ),
                ),
            ),
        )
    }
}
