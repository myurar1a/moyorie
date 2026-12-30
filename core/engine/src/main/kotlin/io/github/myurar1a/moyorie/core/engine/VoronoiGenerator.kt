package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiResult
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot

/**
 * Which metric a Voronoi diagram is built for. The projection's longitude
 * scale is the whole difference:
 * - [GAME_SPEC]: no cos(latitude) correction, matching
 *   [EkimemoGameDistanceCalculator]; a point inside a cell has that cell's
 *   seed as its game-spec nearest station.
 * - [REAL_DISTANCE]: cos(centre latitude) correction, matching the real
 *   (simple-approximation) distance.
 */
enum class VoronoiProjection {
    GAME_SPEC,
    REAL_DISTANCE,
    ;

    companion object {
        /** Projection carrying nearest/selected/accessed emphasis for [mode]. */
        fun judgmentForMode(mode: DistanceMode): VoronoiProjection =
            if (mode.isGameSpec) GAME_SPEC else REAL_DISTANCE
    }
}

/** Both diagrams for dual display; a side is null when not requested. */
data class DualVoronoiResult(
    val gameSpec: VoronoiResult?,
    val realDistance: VoronoiResult?,
)

/**
 * Pure Kotlin planar Voronoi generator using Bowyer-Watson Delaunay triangulation
 * and Sutherland-Hodgman polygon clipping.
 */
object VoronoiGenerator {
    const val MAX_SEEDS = 450
    const val MAX_VIEWPORT_SPAN_LAT_DEG = 1.5

    // Wide outer margins so clipped Voronoi borders sit off-screen
    // (eliminating visible square edges). In dense areas the seed margin is
    // shrunk stepwise toward the design minimum (docs/02: +35% seeds /
    // +20% clip) so the MAX_SEEDS suppression threshold is reached at the
    // designed zoom level instead of much earlier.
    const val SEED_MARGIN_FRACTION = 0.85
    const val MIN_SEED_MARGIN_FRACTION = 0.35
    const val CLIP_MARGIN_FRACTION = 0.65
    const val MIN_CLIP_MARGIN_FRACTION = 0.20
    private val SEED_MARGIN_STEPS = listOf(0.85, 0.65, 0.50, MIN_SEED_MARGIN_FRACTION)
    const val CLUSTER_DISTANCE_METERS = 0.5
    private const val EARTH_RADIUS_M = 6_371_000.0
    private const val DEG_TO_RAD = PI / 180.0
    private const val RAD_TO_DEG = 180.0 / PI

    /**
     * Generates both diagrams for dual display. Each side is generated only
     * when requested, so single-boundary display pays for one diagram.
     */
    fun generateDual(
        viewport: BoundingBox,
        grid: StationSpatialGrid,
        extraSeedStations: List<Station> = emptyList(),
        includeGameSpec: Boolean = true,
        includeRealDistance: Boolean = false,
    ): DualVoronoiResult = DualVoronoiResult(
        gameSpec = if (includeGameSpec) {
            generate(viewport, grid, extraSeedStations, VoronoiProjection.GAME_SPEC)
        } else {
            null
        },
        realDistance = if (includeRealDistance) {
            generate(viewport, grid, extraSeedStations, VoronoiProjection.REAL_DISTANCE)
        } else {
            null
        },
    )

    fun generate(
        viewport: BoundingBox,
        grid: StationSpatialGrid,
        extraSeedStations: List<Station> = emptyList(),
        projection: VoronoiProjection = VoronoiProjection.GAME_SPEC,
    ): VoronoiResult {
        val spanLat = viewport.maxLat - viewport.minLat
        if (spanLat > MAX_VIEWPORT_SPAN_LAT_DEG) {
            return VoronoiResult.ZoomOutSuppressed("viewportSpanLatDeg=$spanLat > $MAX_VIEWPORT_SPAN_LAT_DEG")
        }

        val centerLat = (viewport.minLat + viewport.maxLat) * 0.5
        val centerLng = (viewport.minLng + viewport.maxLng) * 0.5
        // Longitude scale of the local plane: 1.0 for game-spec (raw
        // lat/lng Euclidean), cos(centre latitude) for real distance.
        // Seed clustering below measures the 0.5 m threshold in this same
        // projected metric, so clustering follows the projection too.
        val lngScale = when (projection) {
            VoronoiProjection.GAME_SPEC -> 1.0
            VoronoiProjection.REAL_DISTANCE -> cos(centerLat * DEG_TO_RAD)
        }

        var chosenSeedMargin = MIN_SEED_MARGIN_FRACTION
        var seeds: List<VoronoiSeed> = emptyList()
        for (margin in SEED_MARGIN_STEPS) {
            val seedRect = viewport.expandedByFraction(margin)
            val merged = LinkedHashMap<String, Station>()
            for (s in extraSeedStations) {
                if (s.isEkimemoActive) merged[s.stationId] = s
            }
            for (s in grid.activeStationsInRect(seedRect)) {
                merged[s.stationId] = s
            }
            // Cheap pre-check: skip clustering an oversized set when a
            // narrower margin may still fit under the seed cap.
            if (merged.size > MAX_SEEDS && margin > MIN_SEED_MARGIN_FRACTION) continue
            val clustered = clusterStations(
                merged.values.toList(), centerLat, centerLng, lngScale,
            )
            chosenSeedMargin = margin
            seeds = clustered
            if (clustered.size <= MAX_SEEDS) break
        }
        if (seeds.size > MAX_SEEDS) {
            return VoronoiResult.ZoomOutSuppressed("seeds.size=${seeds.size} > $MAX_SEEDS")
        }
        if (seeds.isEmpty()) {
            return VoronoiResult.Success(emptyList())
        }

        val clipMargin = (chosenSeedMargin - 0.20)
            .coerceIn(MIN_CLIP_MARGIN_FRACTION, CLIP_MARGIN_FRACTION)
        val clipRect = viewport.expandedByFraction(clipMargin)
        val clipMinX = projectX(clipRect.minLng, centerLng, lngScale)
        val clipMaxX = projectX(clipRect.maxLng, centerLng, lngScale)
        val clipMinY = projectY(clipRect.minLat, centerLat)
        val clipMaxY = projectY(clipRect.maxLat, centerLat)
        val clipBox = listOf(
            Pt(clipMinX, clipMinY),
            Pt(clipMaxX, clipMinY),
            Pt(clipMaxX, clipMaxY),
            Pt(clipMinX, clipMaxY),
        )

        if (seeds.size == 1) {
            val poly = clipBox.map { unproject(it, centerLat, centerLng, lngScale) }
            return VoronoiResult.Success(listOf(VoronoiCell(seeds[0], poly)))
        }

        val spanX = (clipMaxX - clipMinX).coerceAtLeast(1_000.0)
        val spanY = (clipMaxY - clipMinY).coerceAtLeast(1_000.0)
        var minX = clipMinX
        var maxX = clipMaxX
        var minY = clipMinY
        var maxY = clipMaxY
        for (s in seeds) {
            if (s.x < minX) minX = s.x
            if (s.x > maxX) maxX = s.x
            if (s.y < minY) minY = s.y
            if (s.y > maxY) maxY = s.y
        }
        val dMax = maxOf(maxX - minX, maxY - minY, spanX, spanY)
        val midX = (minX + maxX) * 0.5
        val midY = (minY + maxY) * 0.5

        val n = seeds.size
        val points = ArrayList<Pt>(n + 3)
        for (s in seeds) points.add(Pt(s.x, s.y))
        // Super-triangle enclosing all seeds with huge margin.
        val superScale = dMax * 20.0
        points.add(Pt(midX - superScale, midY - superScale))
        points.add(Pt(midX, midY + superScale * 2.0))
        points.add(Pt(midX + superScale, midY - superScale))

        val triangles = bowyerWatson(points, n)
        // Map each site index -> list of circumcenters of incident triangles (including super-triangle).
        val circumcentersBySite = Array(n) { ArrayList<Pt>() }
        for (tri in triangles) {
            val cc = tri.circumcenter ?: continue
            if (tri.a < n) circumcentersBySite[tri.a].add(cc)
            if (tri.b < n) circumcentersBySite[tri.b].add(cc)
            if (tri.c < n) circumcentersBySite[tri.c].add(cc)
        }

        val cells = ArrayList<VoronoiCell>(n)
        for (i in 0 until n) {
            val raw = circumcentersBySite[i]
            if (raw.size < 3) continue
            val site = points[i]
            val ordered = raw.sortedBy { atan2(it.y - site.y, it.x - site.x) }
            val clipped = clipPolygonToRect(ordered, clipMinX, clipMaxX, clipMinY, clipMaxY)
            if (clipped.size >= 3) {
                val geoPoly = clipped.map { unproject(it, centerLat, centerLng, lngScale) }
                cells.add(VoronoiCell(seeds[i], geoPoly))
            }
        }
        return VoronoiResult.Success(cells)
    }

    internal fun clusterStations(
        stations: List<Station>,
        centerLat: Double,
        centerLng: Double,
        lngScale: Double,
    ): List<VoronoiSeed> {
        // [lngScale] is 1.0 for game-spec and cos(centre latitude) for real
        // distance; the CLUSTER_DISTANCE_METERS threshold is applied in the
        // projected metric, so it follows the projection.
        val sorted = stations.sortedBy { it.stationId }
        val clusters = ArrayList<MutableCluster>()
        for (s in sorted) {
            val x = projectX(s.lng, centerLng, lngScale)
            val y = projectY(s.lat, centerLat)
            val match = clusters.firstOrNull { hypot(it.x - x, it.y - y) < CLUSTER_DISTANCE_METERS }
            if (match != null) {
                match.memberIds.add(s.stationId)
            } else {
                clusters.add(
                    MutableCluster(
                        clusterId = clusters.size,
                        x = x,
                        y = y,
                        lat = s.lat,
                        lng = s.lng,
                        representativeId = s.stationId,
                        memberIds = linkedSetOf(s.stationId),
                    ),
                )
            }
        }
        return clusters.map {
            VoronoiSeed(
                clusterId = it.clusterId,
                x = it.x,
                y = it.y,
                lat = it.lat,
                lng = it.lng,
                representativeStationId = it.representativeId,
                memberStationIds = it.memberIds,
            )
        }
    }

    private fun bowyerWatson(points: List<Pt>, siteCount: Int): List<Triangle> {
        val triangles = ArrayList<Triangle>()
        makeTriangle(points, siteCount, siteCount + 1, siteCount + 2)?.let(triangles::add)

        for (i in 0 until siteCount) {
            val p = points[i]
            val bad = ArrayList<Triangle>()
            for (t in triangles) {
                val cc = t.circumcenter ?: continue
                val dx = p.x - cc.x
                val dy = p.y - cc.y
                if (dx * dx + dy * dy <= t.circumRadiusSq) {
                    bad.add(t)
                }
            }

            val edgeCounts = HashMap<EdgeKey, Int>()
            for (t in bad) {
                for (edge in arrayOf(
                    EdgeKey.of(t.a, t.b),
                    EdgeKey.of(t.b, t.c),
                    EdgeKey.of(t.c, t.a),
                )) {
                    edgeCounts[edge] = (edgeCounts[edge] ?: 0) + 1
                }
            }

            triangles.removeAll(bad.toSet())
            for ((edge, count) in edgeCounts) {
                if (count == 1) {
                    makeTriangle(points, edge.u, edge.v, i)?.let(triangles::add)
                }
            }
        }
        return triangles
    }

    private fun makeTriangle(points: List<Pt>, a: Int, b: Int, c: Int): Triangle? {
        val p1 = points[a]
        val p2 = points[b]
        val p3 = points[c]
        val d = 2.0 * (p1.x * (p2.y - p3.y) + p2.x * (p3.y - p1.y) + p3.x * (p1.y - p2.y))
        if (kotlin.math.abs(d) < 1e-9) return null
        val p1Sq = p1.x * p1.x + p1.y * p1.y
        val p2Sq = p2.x * p2.x + p2.y * p2.y
        val p3Sq = p3.x * p3.x + p3.y * p3.y
        val ux = (p1Sq * (p2.y - p3.y) + p2Sq * (p3.y - p1.y) + p3Sq * (p1.y - p2.y)) / d
        val uy = (p1Sq * (p3.x - p2.x) + p2Sq * (p1.x - p3.x) + p3Sq * (p2.x - p1.x)) / d
        val rSq = (p1.x - ux) * (p1.x - ux) + (p1.y - uy) * (p1.y - uy)
        return Triangle(a, b, c, Pt(ux, uy), rSq)
    }

    private fun clipPolygonToRect(
        polygon: List<Pt>,
        minX: Double,
        maxX: Double,
        minY: Double,
        maxY: Double,
    ): List<Pt> {
        var output = polygon
        output = clipEdge(output, { it.x >= minX }) { a, b -> intersectVertical(a, b, minX) }
        output = clipEdge(output, { it.x <= maxX }) { a, b -> intersectVertical(a, b, maxX) }
        output = clipEdge(output, { it.y >= minY }) { a, b -> intersectHorizontal(a, b, minY) }
        output = clipEdge(output, { it.y <= maxY }) { a, b -> intersectHorizontal(a, b, maxY) }
        return output
    }

    private inline fun clipEdge(
        input: List<Pt>,
        inside: (Pt) -> Boolean,
        intersect: (Pt, Pt) -> Pt,
    ): List<Pt> {
        if (input.isEmpty()) return emptyList()
        val output = ArrayList<Pt>(input.size + 1)
        var prev = input.last()
        var prevInside = inside(prev)
        for (curr in input) {
            val currInside = inside(curr)
            if (currInside) {
                if (!prevInside) output.add(intersect(prev, curr))
                output.add(curr)
            } else if (prevInside) {
                output.add(intersect(prev, curr))
            }
            prev = curr
            prevInside = currInside
        }
        return output
    }

    private fun intersectVertical(a: Pt, b: Pt, x: Double): Pt {
        val dx = b.x - a.x
        if (kotlin.math.abs(dx) < 1e-12) return Pt(x, a.y)
        val t = (x - a.x) / dx
        return Pt(x, a.y + t * (b.y - a.y))
    }

    private fun intersectHorizontal(a: Pt, b: Pt, y: Double): Pt {
        val dy = b.y - a.y
        if (kotlin.math.abs(dy) < 1e-12) return Pt(a.x, y)
        val t = (y - a.y) / dy
        return Pt(a.x + t * (b.x - a.x), y)
    }

    private fun projectX(lng: Double, centerLng: Double, lngScale: Double): Double =
        EARTH_RADIUS_M * (lng - centerLng) * DEG_TO_RAD * lngScale

    private fun projectY(lat: Double, centerLat: Double): Double =
        EARTH_RADIUS_M * (lat - centerLat) * DEG_TO_RAD

    private fun unproject(pt: Pt, centerLat: Double, centerLng: Double, lngScale: Double): GeoPoint =
        GeoPoint(
            lat = centerLat + (pt.y / EARTH_RADIUS_M) * RAD_TO_DEG,
            lng = centerLng + (pt.x / (EARTH_RADIUS_M * lngScale)) * RAD_TO_DEG,
        )

    private data class Pt(val x: Double, val y: Double)

    private data class Triangle(
        val a: Int,
        val b: Int,
        val c: Int,
        val circumcenter: Pt?,
        val circumRadiusSq: Double,
    )

    private data class EdgeKey(val u: Int, val v: Int) {
        companion object {
            fun of(a: Int, b: Int): EdgeKey = if (a < b) EdgeKey(a, b) else EdgeKey(b, a)
        }
    }

    private class MutableCluster(
        val clusterId: Int,
        val x: Double,
        val y: Double,
        val lat: Double,
        val lng: Double,
        val representativeId: String,
        val memberIds: LinkedHashSet<String>,
    )
}
