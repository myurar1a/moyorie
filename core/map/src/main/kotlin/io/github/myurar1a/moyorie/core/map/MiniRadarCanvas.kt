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
import androidx.compose.ui.tooling.preview.Preview
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min

/**
 * Lightweight pure-Compose Canvas mini radar (concentric rings + simplified Voronoi edges + station dots).
 */
@Composable
fun MiniRadarCanvas(
    center: GeoPoint?,
    pins: List<MapStationPin>,
    voronoiCells: List<VoronoiCell> = emptyList(),
    radiusMeters: Double = 2_000.0,
    isDarkTheme: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (isDarkTheme) Color(0xFF1A1F24) else Color(0xFFF5F7FA)
    val ringColor = if (isDarkTheme) Color(0x5590CAF9) else Color(0x661976D2)
    val voronoiColor = if (isDarkTheme) Color(0x44CFD8DC) else Color(0x44455A64)
    val userColor = Color(0xFF00B0FF)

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

        if (center != null) {
            val cosLat = cos(center.lat * PI / 180.0).coerceAtLeast(0.01)
            fun toOffset(lat: Double, lng: Double): Offset {
                val dxM = (lng - center.lng) * 111_320.0 * cosLat
                val dyM = (lat - center.lat) * 111_320.0
                return Offset(
                    x = cx + (dxM / radiusMeters).toFloat() * maxR,
                    y = cy - (dyM / radiusMeters).toFloat() * maxR,
                )
            }

            // 2. Simplified Voronoi lines
            val dash = PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f)
            for (cell in voronoiCells) {
                val poly = cell.polygon
                if (poly.size < 3) continue
                for (i in poly.indices) {
                    val a = toOffset(poly[i].lat, poly[i].lng)
                    val b = toOffset(poly[(i + 1) % poly.size].lat, poly[(i + 1) % poly.size].lng)
                    drawLine(color = voronoiColor, start = a, end = b, strokeWidth = 1.2f, pathEffect = dash)
                }
            }

            // 3. Station dots
            for (pin in pins) {
                val pt = toOffset(pin.lat, pin.lng)
                val colorHex = MapGeoJsonBuilder.pinColor(pin.kind, pin.isNearest, pin.isSelected, isDarkTheme)
                val dotColor = Color(android.graphics.Color.parseColor(colorHex))
                val r = if (pin.isNearest) 8f else 5f
                drawCircle(color = dotColor, radius = r, center = pt)
                if (pin.isNearest) {
                    drawCircle(color = Color.White, radius = r + 2f, center = pt, style = Stroke(width = 2f))
                }
            }
        }

        // 4. User dot at center
        drawCircle(color = userColor, radius = 6f, center = Offset(cx, cy))
        drawCircle(color = Color.White, radius = 7.5f, center = Offset(cx, cy), style = Stroke(width = 2f))
    }
}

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
