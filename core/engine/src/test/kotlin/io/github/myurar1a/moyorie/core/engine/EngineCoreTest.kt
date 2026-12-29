package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.NearbyLimitType
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EngineCoreTest {
    private fun station(
        id: String,
        name: String,
        nameKana: String,
        lat: Double,
        lng: Double,
        active: Boolean = true,
        originalName: String = name,
        primaryLineName: String = "テスト線",
    ) = Station(
        stationId = id,
        sourceCode = "${id}00",
        name = name,
        nameKana = nameKana,
        searchText = StationSearchNormalizer.buildStationSearchText(name, originalName, nameKana),
        lat = lat,
        lng = lng,
        prefectureCode = 13,
        isEkimemoActive = active,
        isRealClosed = !active,
        primaryLineId = "1",
        primaryLineName = primaryLineName,
        lineCount = 1,
    )

    @Test
    fun polylineCodecMatchesVerifiedStationDatabaseSample() {
        val sampleLngLat = listOf(
            138.91395 to 35.12741,
            138.91367 to 35.12736,
            138.91156 to 35.12702,
            138.90782 to 35.1264,
            138.90698 to 35.12625,
        )
        val expected = """iykuEesznYHv@bAdLzBjV\fD"""
        val encoded = PolylineCodec.encodeGeoJsonLngLat(sampleLngLat)
        assertEquals(expected, encoded)

        val decoded = PolylineCodec.decode(encoded)
        assertEquals(sampleLngLat.size, decoded.size)
        for (i in sampleLngLat.indices) {
            assertEquals(sampleLngLat[i].second, decoded[i].lat, 1e-6)
            assertEquals(sampleLngLat[i].first, decoded[i].lng, 1e-6)
        }

        val bbox = PolylineCodec.computeBoundingBoxFromGeoJsonLngLat(sampleLngLat)
        assertEquals(35.12625, bbox.minLat, 1e-6)
        assertEquals(35.12741, bbox.maxLat, 1e-6)
        assertEquals(138.90698, bbox.minLng, 1e-6)
        assertEquals(138.91395, bbox.maxLng, 1e-6)
    }

    @Test
    fun distanceCalculatorsAgreeForTokyoToShinagawa() {
        val approx = SimpleApproxDistanceCalculator.distanceMeters(35.681236, 139.767125, 35.628471, 139.738760)
        val vincenty = GeodesicDistanceCalculator.distanceMeters(35.681236, 139.767125, 35.628471, 139.738760)
        assertEquals(6_400.0, approx, 150.0)
        assertEquals(approx, vincenty, 20.0)

        // Antipodal fallback produces finite positive distance without hanging.
        val antipodal = GeodesicDistanceCalculator.distanceMeters(0.0, 0.0, 0.0, 180.0)
        assertTrue(antipodal.isFinite() && antipodal > 19_000_000.0)
    }

    @Test
    fun spatialGridSeparatesActiveAndInactiveAndFallsBackBeyondR30() {
        val activeNear = station("1", "東京", "とうきょう", 35.6812, 139.7671, active = true)
        val inactiveCloser = station("20000", "旧廃駅", "きゅうはいえき", 35.6812, 139.7671, active = false)
        val activeFar = station("2", "函館", "はこだて", 41.7737, 140.7264, active = true)
        val grid = StationSpatialGrid(listOf(activeNear, inactiveCloser, activeFar))

        val nearest = grid.findNearestActive(35.6812, 139.7671, 1, DistanceCalculators.simpleApprox)
        assertEquals(listOf("1"), nearest.map { it.station.stationId })

        val inactiveInRect = grid.inactiveStationsInRect(BoundingBox(35.6, 35.7, 139.7, 139.8))
        assertEquals(listOf("20000"), inactiveInRect.map { it.stationId })

        // Far point triggers r=30 fallback scan and still resolves #1 nearest station.
        val fallbackResolved = NearbyStationResolver.resolve(
            grid = grid,
            lat = 26.2,
            lng = 127.6,
            config = NearbyQueryConfig(
                limitType = NearbyLimitType.RADIUS,
                radiusKm = 1.0,
                distanceMode = DistanceMode.GEODESIC_VINCENTY,
            ),
        )
        assertEquals(1, fallbackResolved.size)
        assertEquals("1", fallbackResolved.first().station.stationId)
    }

    @Test
    fun spatialGridLowerBoundDoesNotPruneTrueNearestAcrossCellBoundary() {
        // Regression: longitude lower bound must stay below the simple
        // calculator's metres-per-degree, or B (true nearest) is pruned.
        val a = station("1", "A", "えー", 35.045482, 139.025)
        val b = station("2", "B", "びー", 35.025, 139.05001)
        val grid = StationSpatialGrid(listOf(a, b))
        val nearest = grid.findNearestActive(35.025, 139.025, 1, DistanceCalculators.simpleApprox)
        assertEquals(listOf("2"), nearest.map { it.station.stationId })
    }

    @Test
    fun spatialGridEqualDistanceTieBreaksByStationIdAtKBoundary() {
        val stations = (13 downTo 1).map { i ->
            station(i.toString().padStart(2, '0'), "駅$i", "えき", 35.6812, 139.7671)
        }
        val nearest = StationSpatialGrid(stations)
            .findNearestActive(35.6812, 139.7671, 12, DistanceCalculators.simpleApprox)
        assertEquals((1..12).map { it.toString().padStart(2, '0') }, nearest.map { it.station.stationId })
    }

    @Test
    fun voronoiClustersDuplicateCoordinatesAndSuppressesZoomOut() {
        val s1 = station("10", "東京A", "とうきょうえー", 35.681200, 139.767100)
        val s2 = station("11", "東京B", "とうきょうびー", 35.681201, 139.767101) // < 0.5m
        val s3 = station("12", "新宿", "しんじゅく", 35.689600, 139.700500)
        val s4 = station("13", "渋谷", "しぶや", 35.658000, 139.701600)
        val s5 = station("14", "品川", "しながわ", 35.628500, 139.738800)
        val grid = StationSpatialGrid(listOf(s1, s2, s3, s4, s5))

        val viewport = BoundingBox(35.60, 35.72, 139.65, 139.80)
        val result = VoronoiGenerator.generate(viewport, grid)
        assertTrue(result is VoronoiResult.Success)
        val cells = (result as VoronoiResult.Success).cells
        val tokyoCell = cells.first { "10" in it.seed.memberStationIds }
        assertTrue("11" in tokyoCell.seed.memberStationIds)
        assertTrue(tokyoCell.polygon.size >= 3)

        // Zoom out span suppression
        val wide = VoronoiGenerator.generate(BoundingBox(34.0, 36.0, 139.0, 141.0), grid)
        assertTrue(wide is VoronoiResult.ZoomOutSuppressed)

        // > 450 seeds suppression
        val manyStations = (0 until 451).map { idx ->
            station(
                id = "${idx + 1}",
                name = "駅$idx",
                nameKana = "えき",
                lat = 35.60 + (idx / 25) * 0.005,
                lng = 139.70 + (idx % 25) * 0.005,
            )
        }
        val suppressed = VoronoiGenerator.generate(viewport, StationSpatialGrid(manyStations))
        assertTrue(suppressed is VoronoiResult.ZoomOutSuppressed)
    }

    @Test
    fun searchNormalizerMatchesOriginalNameKatakanaAndLineFormal() {
        val fukushima = station("852", "福島(福島)", "ふくしま", 37.7541, 140.4596, originalName = "福島")
        val fukushimaOsaka = station("999", "福島(大阪)", "ふくしま", 34.6972, 135.4867, originalName = "福島", primaryLineName = "JR大阪環状線")
        val lineMap = mapOf(
            "999" to listOf(LineSearchTarget("10", "JR京都線", "じぇいあーるきょうとせん", nameFormal = "東海道本線")),
        )
        val extra = station("20000", "福島廃駅", "ふくしまはいえき", 37.7541, 140.4596, active = false)

        val byKana = StationSearchNormalizer.search("フクシマ", listOf(extra, fukushimaOsaka, fukushima), lineMap)
        assertEquals(3, byKana.size)
        assertTrue(byKana[0].station.isEkimemoActive)
        assertFalse(byKana.last().station.isEkimemoActive)

        val byOriginal = StationSearchNormalizer.search("福島", listOf(fukushima))
        assertEquals(1, byOriginal.size)
        assertEquals(1, byOriginal[0].rank)

        val byFormal = StationSearchNormalizer.search("東海道本線", listOf(fukushima, fukushimaOsaka), lineMap)
        assertEquals(listOf("999"), byFormal.map { it.station.stationId })
        assertEquals(5, byFormal[0].rank)
    }

    @Test
    fun voronoiShrinksSeedMarginInsteadOfSuppressingEarlyInDenseRing() {
        // 100 stations inside the viewport plus 400 in the ring between the
        // +35% design margin and the +85% wide margin. The wide margin alone
        // would exceed MAX_SEEDS and suppress; shrinking the margin must
        // keep generation alive at the designed threshold.
        val viewport = BoundingBox(35.60, 35.72, 139.65, 139.80)
        val inside = (0 until 100).map { idx ->
            station(
                id = "in$idx", name = "駅$idx", nameKana = "えき",
                lat = 35.61 + (idx / 10) * 0.01,
                lng = 139.66 + (idx % 10) * 0.01,
            )
        }
        val ring = (0 until 400).map { idx ->
            station(
                id = "ring$idx", name = "環$idx", nameKana = "かん",
                // North of the +65% rect (maxLat 35.798), inside +85% (35.822).
                lat = 35.81,
                lng = 139.55 + (idx % 40) * 0.01,
            )
        }
        val result = VoronoiGenerator.generate(viewport, StationSpatialGrid(inside + ring))
        assertTrue(result is VoronoiResult.Success)
        assertTrue((result as VoronoiResult.Success).cells.isNotEmpty())
    }

    @Test
    fun searchNormalizationKeepsLongVowelMarkAndKanaExactIsRank2() {
        assertEquals("かー", StationSearchNormalizer.normalize("カー"))
        assertEquals("か", StationSearchNormalizer.normalize("カ"))
        assertEquals("とうきょう", StationSearchNormalizer.normalize("トウキョウ"))
        assertEquals("すゞ", StationSearchNormalizer.normalize("スヾ"))

        val tokyo = station("1", "東京", "とうきょう", 35.6812, 139.7671)
        val byKanaExact = StationSearchNormalizer.search("とうきょう", listOf(tokyo))
        assertEquals(1, byKanaExact.size)
        assertEquals(2, byKanaExact[0].rank)
        val byNameExact = StationSearchNormalizer.search("東京", listOf(tokyo))
        assertEquals(1, byNameExact[0].rank)

        // A station whose reading contains ー is not matched by dropping it.
        val longVowel = station("2", "カー駅", "かーえき", 35.0, 139.0)
        assertTrue(StationSearchNormalizer.search("かえき", listOf(longVowel)).isEmpty())
        assertEquals(1, StationSearchNormalizer.search("かーえき", listOf(longVowel)).size)
    }
}
