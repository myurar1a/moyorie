package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.DistanceMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

interface DistanceCalculator {
    fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double
}

object DistanceCalculators {
    val ekimemoGame: DistanceCalculator = EkimemoGameDistanceCalculator
    val simpleApprox: DistanceCalculator = SimpleApproxDistanceCalculator
    val geodesic: DistanceCalculator = GeodesicDistanceCalculator

    /**
     * Calculator for nearest-station judgment / ordering. Game-spec mode
     * (including legacy [DistanceMode.SIMPLE_APPROX], see
     * [DistanceMode.effective]) judges by raw lat/lng Euclidean distance;
     * precise mode judges by real (Vincenty) distance.
     */
    fun judgmentForMode(mode: DistanceMode): DistanceCalculator = when (mode.effective) {
        DistanceMode.EKIMEMO_GAME -> ekimemoGame
        DistanceMode.GEODESIC_VINCENTY -> geodesic
        // Unreachable: effective never returns SIMPLE_APPROX.
        DistanceMode.SIMPLE_APPROX -> ekimemoGame
    }

    /**
     * Calculator for real distance: display, radius filters and
     * notifications. Game-spec mode displays the simple approximation;
     * precise mode displays Vincenty (identical to judgment there).
     */
    fun realDistanceForMode(mode: DistanceMode): DistanceCalculator = when (mode.effective) {
        DistanceMode.EKIMEMO_GAME -> simpleApprox
        DistanceMode.GEODESIC_VINCENTY -> geodesic
        DistanceMode.SIMPLE_APPROX -> simpleApprox
    }

    /** Judgment calculator; kept for existing callers. See [judgmentForMode]. */
    fun forMode(mode: DistanceMode): DistanceCalculator = judgmentForMode(mode)
}

/**
 * Ekimemo game-spec distance: Euclidean distance on raw latitude/longitude
 * with NO cos(latitude) correction,
 * `d = R * hypot(deltaLatRad, deltaLngRad)` with `R = 6,371,000 m`.
 *
 * East-west separations are therefore inflated by `1 / cos(phi)` relative to
 * real distance (about 1.23x at Tokyo's latitude), which is exactly how the
 * game picks the nearest station. The result is a judgment metric only; it
 * must never be shown to the user as a real distance.
 */
object EkimemoGameDistanceCalculator : DistanceCalculator {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val DEG_TO_RAD = PI / 180.0

    override fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        if (lat1 == lat2 && lng1 == lng2) return 0.0
        val dLatRad = (lat2 - lat1) * DEG_TO_RAD
        val dLngRad = (lng2 - lng1) * DEG_TO_RAD
        return EARTH_RADIUS_M * hypot(dLatRad, dLngRad)
    }
}

/**
 * Fast planar equirectangular approximation using mid-latitude cosine
 * correction. This is the *real* distance shown in game-spec mode; it is
 * not the game judgment metric (see [EkimemoGameDistanceCalculator]).
 */
object SimpleApproxDistanceCalculator : DistanceCalculator {
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val DEG_TO_RAD = PI / 180.0

    override fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        if (lat1 == lat2 && lng1 == lng2) return 0.0
        val phi1 = lat1 * DEG_TO_RAD
        val phi2 = lat2 * DEG_TO_RAD
        val phiM = (phi1 + phi2) * 0.5
        val dLambda = (lng2 - lng1) * DEG_TO_RAD
        val dx = EARTH_RADIUS_M * dLambda * cos(phiM)
        val dy = EARTH_RADIUS_M * (phi2 - phi1)
        return hypot(dx, dy)
    }
}

/**
 * WGS84 Vincenty inverse formula with Haversine fallback for antipodal/non-convergent pairs.
 */
object GeodesicDistanceCalculator : DistanceCalculator {
    private const val WGS84_A = 6_378_137.0
    private const val WGS84_F = 1.0 / 298.257223563
    private const val WGS84_B = WGS84_A * (1.0 - WGS84_F)
    private const val HAVERSINE_RADIUS_M = 6_371_008.8
    private const val CONVERGENCE_THRESHOLD = 1e-12
    private const val MAX_ITERATIONS = 100
    private const val DEG_TO_RAD = PI / 180.0

    override fun distanceMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        if (lat1 == lat2 && lng1 == lng2) return 0.0

        val u1 = kotlin.math.atan((1.0 - WGS84_F) * kotlin.math.tan(lat1 * DEG_TO_RAD))
        val u2 = kotlin.math.atan((1.0 - WGS84_F) * kotlin.math.tan(lat2 * DEG_TO_RAD))
        val l = (lng2 - lng1) * DEG_TO_RAD
        val sinU1 = sin(u1)
        val cosU1 = cos(u1)
        val sinU2 = sin(u2)
        val cosU2 = cos(u2)

        var lambda = l
        var sinSigma = 0.0
        var cosSigma = 0.0
        var sigma = 0.0
        var cosSqAlpha = 0.0
        var cos2SigmaM = 0.0
        var converged = false

        for (i in 0 until MAX_ITERATIONS) {
            val sinLambda = sin(lambda)
            val cosLambda = cos(lambda)
            val t1 = cosU2 * sinLambda
            val t2 = cosU1 * sinU2 - sinU1 * cosU2 * cosLambda
            sinSigma = sqrt(t1 * t1 + t2 * t2)
            if (sinSigma == 0.0) return 0.0
            cosSigma = sinU1 * sinU2 + cosU1 * cosU2 * cosLambda
            sigma = atan2(sinSigma, cosSigma)
            val sinAlpha = (cosU1 * cosU2 * sinLambda) / sinSigma
            cosSqAlpha = 1.0 - sinAlpha * sinAlpha
            cos2SigmaM = if (cosSqAlpha == 0.0) 0.0 else cosSigma - (2.0 * sinU1 * sinU2) / cosSqAlpha
            val c = (WGS84_F / 16.0) * cosSqAlpha * (4.0 + WGS84_F * (4.0 - 3.0 * cosSqAlpha))
            val prevLambda = lambda
            lambda = l + (1.0 - c) * WGS84_F * sinAlpha * (
                sigma + c * sinSigma * (cos2SigmaM + c * cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM))
            )
            if (abs(lambda - prevLambda) < CONVERGENCE_THRESHOLD) {
                converged = true
                break
            }
        }

        if (!converged) {
            return haversineMeters(lat1, lng1, lat2, lng2)
        }

        val uSq = cosSqAlpha * (WGS84_A * WGS84_A - WGS84_B * WGS84_B) / (WGS84_B * WGS84_B)
        val aCoeff = 1.0 + (uSq / 16384.0) * (4096.0 + uSq * (-768.0 + uSq * (320.0 - 175.0 * uSq)))
        val bCoeff = (uSq / 1024.0) * (256.0 + uSq * (-128.0 + uSq * (74.0 - 47.0 * uSq)))
        val deltaSigma = bCoeff * sinSigma * (
            cos2SigmaM + (bCoeff / 4.0) * (
                cosSigma * (-1.0 + 2.0 * cos2SigmaM * cos2SigmaM) -
                    (bCoeff / 6.0) * cos2SigmaM * (-3.0 + 4.0 * sinSigma * sinSigma) *
                    (-3.0 + 4.0 * cos2SigmaM * cos2SigmaM)
            )
        )
        return WGS84_B * aCoeff * (sigma - deltaSigma)
    }

    internal fun haversineMeters(lat1: Double, lng1: Double, lat2: Double, lng2: Double): Double {
        val dLat = (lat2 - lat1) * DEG_TO_RAD
        val dLng = (lng2 - lng1) * DEG_TO_RAD
        val p1 = lat1 * DEG_TO_RAD
        val p2 = lat2 * DEG_TO_RAD
        val sLat = sin(dLat * 0.5)
        val sLng = sin(dLng * 0.5)
        val h = sLat * sLat + cos(p1) * cos(p2) * sLng * sLng
        return 2.0 * HAVERSINE_RADIUS_M * atan2(sqrt(h), sqrt((1.0 - h).coerceAtLeast(0.0)))
    }
}
