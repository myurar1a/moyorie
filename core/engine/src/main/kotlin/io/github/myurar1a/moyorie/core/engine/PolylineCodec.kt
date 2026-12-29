package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.GeoPoint
import kotlin.math.roundToInt

/**
 * Google Encoded Polyline (precision = 1e5) codec.
 * Note: GeoJSON inputs use `[lng, lat]`, whereas Google Encoded Polyline encodes `[lat, lng]`.
 * Encoded strings use ASCII 63..126 including backslash (`\`), so always store via parameterized SQL.
 */
object PolylineCodec {
    private const val PRECISION = 1e5

    fun encode(points: List<GeoPoint>): String {
        val sb = StringBuilder(points.size * 4)
        var prevLat = 0
        var prevLng = 0
        for (pt in points) {
            val e5Lat = (pt.lat * PRECISION).roundToInt()
            val e5Lng = (pt.lng * PRECISION).roundToInt()
            encodeSigned(e5Lat - prevLat, sb)
            encodeSigned(e5Lng - prevLng, sb)
            prevLat = e5Lat
            prevLng = e5Lng
        }
        return sb.toString()
    }

    /** Encodes GeoJSON coordinate pairs `[lng, lat]` directly into `[lat, lng]` Google Encoded Polyline. */
    fun encodeGeoJsonLngLat(coords: List<Pair<Double, Double>>): String {
        val sb = StringBuilder(coords.size * 4)
        var prevLat = 0
        var prevLng = 0
        for ((lng, lat) in coords) {
            val e5Lat = (lat * PRECISION).roundToInt()
            val e5Lng = (lng * PRECISION).roundToInt()
            encodeSigned(e5Lat - prevLat, sb)
            encodeSigned(e5Lng - prevLng, sb)
            prevLat = e5Lat
            prevLng = e5Lng
        }
        return sb.toString()
    }

    fun decode(encoded: String): List<GeoPoint> {
        val points = ArrayList<GeoPoint>()
        var index = 0
        var lat = 0
        var lng = 0
        val len = encoded.length

        while (index < len) {
            val dLatResult = decodeSigned(encoded, index)
            lat += dLatResult.first
            index = dLatResult.second

            val dLngResult = decodeSigned(encoded, index)
            lng += dLngResult.first
            index = dLngResult.second

            points.add(GeoPoint(lat = lat / PRECISION, lng = lng / PRECISION))
        }
        return points
    }

    fun computeBoundingBoxFromGeoJsonLngLat(coords: List<Pair<Double, Double>>): BoundingBox {
        require(coords.isNotEmpty()) { "coords must not be empty" }
        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLng = Double.POSITIVE_INFINITY
        var maxLng = Double.NEGATIVE_INFINITY
        for ((lng, lat) in coords) {
            if (lat < minLat) minLat = lat
            if (lat > maxLat) maxLat = lat
            if (lng < minLng) minLng = lng
            if (lng > maxLng) maxLng = lng
        }
        return BoundingBox(minLat, maxLat, minLng, maxLng)
    }

    private fun encodeSigned(value: Int, sb: StringBuilder) {
        var v = if (value < 0) (value shl 1).inv() else (value shl 1)
        while (v >= 0x20) {
            sb.append(((0x20 or (v and 0x1F)) + 63).toChar())
            v = v ushr 5
        }
        sb.append((v + 63).toChar())
    }

    private fun decodeSigned(encoded: String, startIndex: Int): Pair<Int, Int> {
        var index = startIndex
        var shift = 0
        var result = 0
        while (true) {
            val b = encoded[index++].code - 63
            result = result or ((b and 0x1F) shl shift)
            shift += 5
            if (b < 0x20) break
        }
        val delta = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
        return delta to index
    }
}
