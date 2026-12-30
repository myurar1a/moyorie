package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiResult
import kotlin.math.abs
import kotlin.math.cos
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class GameSpecDistanceTest {
    private fun station(id: String, lat: Double, lng: Double) = Station(
        stationId = id,
        sourceCode = "${id}00",
        name = "駅$id",
        nameKana = "えき",
        searchText = "えき",
        lat = lat,
        lng = lng,
        prefectureCode = 13,
        isEkimemoActive = true,
        isRealClosed = false,
        primaryLineId = "1",
        primaryLineName = "テスト線",
        lineCount = 1,
    )

    @Test
    fun gameSpecInflatesEastWestByInverseCosLatitude() {
        val lat = 35.0
        val lng = 139.0
        val gameEast = EkimemoGameDistanceCalculator.distanceMeters(lat, lng, lat, lng + 0.01)
        val realEast = SimpleApproxDistanceCalculator.distanceMeters(lat, lng, lat, lng + 0.01)
        // East-west: game = real / cos(phi).
        assertEquals(1.0 / cos(Math.toRadians(lat)), gameEast / realEast, 1e-9)
        // North-south: game and real agree.
        val gameNorth = EkimemoGameDistanceCalculator.distanceMeters(lat, lng, lat + 0.01, lng)
        val realNorth = SimpleApproxDistanceCalculator.distanceMeters(lat, lng, lat + 0.01, lng)
        assertEquals(realNorth, gameNorth, 1e-6)
        // Same degree delta east vs north is the same game distance.
        assertEquals(gameNorth, gameEast, 1e-6)
    }

    @Test
    fun modeMappingJudgmentVsRealAndLegacyEffective() {
        assertEquals(DistanceMode.EKIMEMO_GAME, DistanceMode.SIMPLE_APPROX.effective)
        assertTrue(DistanceMode.SIMPLE_APPROX.isGameSpec)
        assertSame(
            EkimemoGameDistanceCalculator,
            DistanceCalculators.judgmentForMode(DistanceMode.EKIMEMO_GAME),
        )
        assertSame(
            EkimemoGameDistanceCalculator,
            DistanceCalculators.judgmentForMode(DistanceMode.SIMPLE_APPROX),
        )
        assertSame(
            SimpleApproxDistanceCalculator,
            DistanceCalculators.realDistanceForMode(DistanceMode.EKIMEMO_GAME),
        )
        assertSame(
            SimpleApproxDistanceCalculator,
            DistanceCalculators.realDistanceForMode(DistanceMode.SIMPLE_APPROX),
        )
        assertSame(
            GeodesicDistanceCalculator,
            DistanceCalculators.judgmentForMode(DistanceMode.GEODESIC_VINCENTY),
        )
        assertSame(
            GeodesicDistanceCalculator,
            DistanceCalculators.realDistanceForMode(DistanceMode.GEODESIC_VINCENTY),
        )
        assertSame(
            DistanceCalculators.judgmentForMode(DistanceMode.EKIMEMO_GAME),
            DistanceCalculators.forMode(DistanceMode.EKIMEMO_GAME),
        )
        assertEquals(
            VoronoiProjection.GAME_SPEC,
            VoronoiProjection.judgmentForMode(DistanceMode.SIMPLE_APPROX),
        )
        assertEquals(
            VoronoiProjection.REAL_DISTANCE,
            VoronoiProjection.judgmentForMode(DistanceMode.GEODESIC_VINCENTY),
        )
    }

    @Test
    fun nearestRankingReversesBetweenRealAndGameSpec() {
        // East station: real ~910 m, game ~1112 m.
        // North station: real = game ~1056 m.
        // Real distance says east is nearer; the game picks north.
        val east = station("east", 35.0, 139.01)
        val north = station("north", 35.0095, 139.0)
        val grid = StationSpatialGrid(listOf(east, north))

        val game = NearbyStationResolver.resolve(
            grid, 35.0, 139.0,
            NearbyQueryConfig(
                limitType = NearbyLimitType.COUNT, count = 2,
                distanceMode = DistanceMode.EKIMEMO_GAME,
            ),
        )
        assertEquals(listOf("north", "east"), game.map { it.station.stationId })
        // Judgment distance is the game metric; display is real.
        assertEquals(1056.0, game[0].distanceMeters, 2.0)
        assertEquals(game[0].distanceMeters, game[0].displayDistanceMeters, 2.0)
        assertEquals(1112.0, game[1].distanceMeters, 2.0)
        assertEquals(910.0, game[1].displayDistanceMeters, 5.0)

        val precise = NearbyStationResolver.resolve(
            grid, 35.0, 139.0,
            NearbyQueryConfig(
                limitType = NearbyLimitType.COUNT, count = 2,
                distanceMode = DistanceMode.GEODESIC_VINCENTY,
            ),
        )
        assertEquals(listOf("east", "north"), precise.map { it.station.stationId })
        assertEquals(
            precise[0].distanceMeters, precise[0].displayDistanceMeters, 1e-9,
        )
    }

    @Test
    fun radiusFilterUsesRealDistanceNotJudgment() {
        val east = station("east", 35.0, 139.01) // real ~910 m, game ~1112 m
        val north = station("north", 35.0095, 139.0) // real = game ~1056 m
        val grid = StationSpatialGrid(listOf(east, north))
        // 1 km radius: east is inside by real distance even though its
        // judgment distance exceeds 1 km; north is outside by both.
        val within = NearbyStationResolver.resolve(
            grid, 35.0, 139.0,
            NearbyQueryConfig(
                limitType = NearbyLimitType.RADIUS, radiusKm = 1.0,
                distanceMode = DistanceMode.EKIMEMO_GAME,
            ),
        )
        assertEquals(listOf("east"), within.map { it.station.stationId })

        val both = NearbyStationResolver.resolve(
            grid, 35.0, 139.0,
            NearbyQueryConfig(
                limitType = NearbyLimitType.BOTH, count = 2, radiusKm = 1.0,
                distanceMode = DistanceMode.EKIMEMO_GAME,
            ),
        )
        assertEquals(listOf("east"), both.map { it.station.stationId })

        // Nothing within radius: #1 by judgment distance is still returned.
        val fallback = NearbyStationResolver.resolve(
            grid, 35.0, 139.0,
            NearbyQueryConfig(
                limitType = NearbyLimitType.RADIUS, radiusKm = 0.1,
                distanceMode = DistanceMode.EKIMEMO_GAME,
            ),
        )
        assertEquals(listOf("north"), fallback.map { it.station.stationId })
    }

    @Test
    fun gridKNearestMatchesBruteForceUnderGameSpec() {
        // Ring lower-bound must never false-prune under the game metric.
        val random = Random(42)
        val stations = (0 until 300).map { i ->
            station(
                "s$i",
                lat = 34.5 + random.nextDouble(1.0),
                lng = 138.5 + random.nextDouble(1.0),
            )
        }
        val grid = StationSpatialGrid(stations)
        repeat(20) {
            val lat = 34.5 + random.nextDouble(1.0)
            val lng = 138.5 + random.nextDouble(1.0)
            val viaGrid = grid.findNearestActive(
                lat, lng, 12, EkimemoGameDistanceCalculator,
                displayCalculator = SimpleApproxDistanceCalculator,
            )
            val brute = stations
                .map {
                    it.stationId to EkimemoGameDistanceCalculator
                        .distanceMeters(lat, lng, it.lat, it.lng)
                }
                .sortedWith(compareBy<Pair<String, Double>> { it.second }.thenBy { it.first })
                .take(12)
            assertEquals(brute.map { it.first }, viaGrid.map { it.station.stationId })
            for (nearby in viaGrid) {
                assertEquals(
                    SimpleApproxDistanceCalculator.distanceMeters(
                        lat, lng, nearby.station.lat, nearby.station.lng,
                    ),
                    nearby.displayDistanceMeters,
                    1e-9,
                )
            }
        }
    }

    @Test
    fun voronoiCellsAgreeWithJudgmentNearest() {
        val stations = ArrayList<Station>()
        var idx = 0
        for (row in 0 until 5) {
            for (col in 0 until 5) {
                stations.add(
                    station(
                        "v${idx++}",
                        lat = 35.62 + row * 0.02,
                        lng = 139.68 + col * 0.02,
                    ),
                )
            }
        }
        val grid = StationSpatialGrid(stations)
        val viewport = BoundingBox(35.60, 35.72, 139.66, 139.78)

        assertCellConsistency(
            viewport, grid, VoronoiProjection.GAME_SPEC, EkimemoGameDistanceCalculator,
        )
        assertCellConsistency(
            viewport, grid, VoronoiProjection.REAL_DISTANCE, SimpleApproxDistanceCalculator,
        )

        // Dual generation honours the include flags.
        val dual = VoronoiGenerator.generateDual(
            viewport, grid, includeGameSpec = true, includeRealDistance = false,
        )
        assertTrue(dual.gameSpec is VoronoiResult.Success)
        assertEquals(null, dual.realDistance)
    }

    private fun assertCellConsistency(
        viewport: BoundingBox,
        grid: StationSpatialGrid,
        projection: VoronoiProjection,
        judgment: DistanceCalculator,
    ) {
        val result = VoronoiGenerator.generate(viewport, grid, projection = projection)
        assertTrue(result is VoronoiResult.Success)
        val cells = (result as VoronoiResult.Success).cells
        assertTrue(cells.isNotEmpty())
        val random = Random(7)
        var checked = 0
        repeat(400) {
            val lat = viewport.minLat + random.nextDouble() * (viewport.maxLat - viewport.minLat)
            val lng = viewport.minLng + random.nextDouble() * (viewport.maxLng - viewport.minLng)
            val cell = cells.firstOrNull { pointInPolygon(lat, lng, it.polygon) }
                ?: return@repeat
            val distances = grid.activeStations.map { s ->
                s.stationId to judgment.distanceMeters(lat, lng, s.lat, s.lng)
            }.sortedBy { it.second }
            // Skip points essentially on a bisector (tie).
            if (distances.size > 1 && abs(distances[0].second - distances[1].second) < 1.0) {
                return@repeat
            }
            assertTrue(
                "point ($lat,$lng) in cell of ${cell.seed.memberStationIds} " +
                    "but judgment nearest is ${distances[0].first} ($projection)",
                distances[0].first in cell.seed.memberStationIds,
            )
            checked++
        }
        assertTrue("expected many checked points, got $checked", checked > 200)
    }

    private fun pointInPolygon(lat: Double, lng: Double, polygon: List<GeoPoint>): Boolean {
        var inside = false
        var j = polygon.size - 1
        for (i in polygon.indices) {
            val a = polygon[i]
            val b = polygon[j]
            if ((a.lat > lat) != (b.lat > lat)) {
                val lngAtLat = a.lng + (lat - a.lat) / (b.lat - a.lat) * (b.lng - a.lng)
                if (lng < lngAtLat) inside = !inside
            }
            j = i
        }
        return inside
    }
}
