package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MapCoreTest {
    @Test
    fun miniMapLifecycleBridgeIsMonotonicAndDuplicateFree() {
        val log = mutableListOf<String>()
        val bridge = MiniMapLifecycleBridge(
            object : MiniMapViewAdapter {
                override fun onCreate() { log.add("onCreate") }
                override fun onStart() { log.add("onStart") }
                override fun onResume() { log.add("onResume") }
                override fun onPause() { log.add("onPause") }
                override fun onStop() { log.add("onStop") }
                override fun onDestroy() { log.add("onDestroy") }
                override fun onLowMemory() { log.add("onLowMemory") }
            },
        )

        // onLowMemory ignored when destroyed
        bridge.onLowMemory()
        assertTrue(log.isEmpty())

        bridge.moveToStage(MiniMapLifecycleBridge.Stage.RESUMED)
        assertEquals(listOf("onCreate", "onStart", "onResume"), log)

        // Duplicate RESUMED does nothing
        bridge.moveToStage(MiniMapLifecycleBridge.Stage.RESUMED)
        assertEquals(listOf("onCreate", "onStart", "onResume"), log)

        // SCREEN_OFF lowers to CREATED (onPause -> onStop), repeated SCREEN_OFF is a no-op
        bridge.moveToStage(MiniMapLifecycleBridge.Stage.CREATED)
        bridge.moveToStage(MiniMapLifecycleBridge.Stage.CREATED)
        assertEquals(listOf("onCreate", "onStart", "onResume", "onPause", "onStop"), log)

        bridge.onLowMemory()
        assertEquals("onLowMemory", log.last())

        // Destroy
        bridge.moveToStage(MiniMapLifecycleBridge.Stage.DESTROYED)
        bridge.moveToStage(MiniMapLifecycleBridge.Stage.DESTROYED)
        assertEquals(
            listOf("onCreate", "onStart", "onResume", "onPause", "onStop", "onLowMemory", "onDestroy"),
            log,
        )
    }

    @Test
    fun geoJsonBuilderHandlesFallbackColorsMemberStationHighlightAndClusterTap() {
        assertEquals("#546E7A", MapGeoJsonBuilder.resolveLineColor(null, isDarkTheme = false, isExtra = false))
        assertEquals("#90A4AE", MapGeoJsonBuilder.resolveLineColor(null, isDarkTheme = true, isExtra = false))
        assertEquals("#0000FF", MapGeoJsonBuilder.resolveLineColor("#0000FF", isDarkTheme = false, isExtra = false))

        assertEquals(
            "#00ACC1",
            MapGeoJsonBuilder.pinColor(StationPinKind.UNACCESSED, isNearest = true, isSelected = true, isDarkTheme = false),
        )
        assertEquals(
            "#FF6F00",
            MapGeoJsonBuilder.pinColor(StationPinKind.UNACCESSED, isNearest = true, isSelected = false, isDarkTheme = false),
        )

        val seed = VoronoiSeed(0, 0.0, 0.0, 35.6812, 139.7671, "10", setOf("10", "11"))
        val cell = VoronoiCell(
            seed = seed,
            polygon = listOf(GeoPoint(35.68, 139.76), GeoPoint(35.69, 139.76), GeoPoint(35.69, 139.77)),
        )
        // Normal mode with no GPS nearest station -> role is "none" (no center-screen highlight)
        val noneJson = MapGeoJsonBuilder.buildVoronoiGeoJson(listOf(cell), nearestStationId = null, selectedStationId = null)
        assertTrue(noneJson.contains("\"role\":\"none\""))
        assertTrue(noneJson.contains("\"isNearest\":false"))

        // Highlight matches non-representative member station "11"
        val nearestJson = MapGeoJsonBuilder.buildVoronoiGeoJson(listOf(cell), nearestStationId = "11", selectedStationId = null)
        assertTrue(nearestJson.contains("\"role\":\"nearest\""))
        assertTrue(nearestJson.contains("\"isNearest\":true"))

        // Selection Mode takes visual priority with distinct "selected" role
        val selectedJson = MapGeoJsonBuilder.buildVoronoiGeoJson(listOf(cell), nearestStationId = "11", selectedStationId = "10")
        assertTrue(selectedJson.contains("\"role\":\"selected\""))
        assertTrue(selectedJson.contains("\"isNearest\":false"))

        val pins = listOf(
            MapStationPin("10", "東京A", "線A", 35.6812, 139.7671, StationPinKind.ACCESSED),
            MapStationPin("11", "東京B", "線B", 35.6812, 139.7671, StationPinKind.UNACCESSED, isNearest = true),
        )
        val cluster = MapGeoJsonBuilder.resolveTappedCluster(35.6812, 139.7671, listOf(cell), pins)
        assertEquals(setOf("10", "11"), cluster?.stationIds?.toSet())

        // Tapping empty map far from any pin returns null
        assertNull(MapGeoJsonBuilder.resolveTappedCluster(36.0, 140.0, listOf(cell), pins))
    }

    @Test
    fun distanceCirclesAndUserLocationMarkersBuildCorrectGeoJson() {
        assertEquals(listOf(500.0, 1000.0, 1500.0), MapGeoJsonBuilder.buildDistanceCircleRadii(500, 3))
        assertEquals(listOf(1000.0, 2000.0, 3000.0, 4000.0, 5000.0), MapGeoJsonBuilder.buildDistanceCircleRadii(1000, 5))
        assertEquals(10, MapGeoJsonBuilder.buildDistanceCircleRadii(200, 99).size)

        val circles = MapGeoJsonBuilder.buildDistanceCirclesGeoJson(GeoPoint(35.6812, 139.7671), 500, 3)
        assertTrue(circles.contains("\"radiusM\":500.0"))
        assertTrue(circles.contains("\"radiusM\":1000.0"))
        assertTrue(circles.contains("\"radiusM\":1500.0"))
        assertEquals(MapGeoJsonBuilder.EMPTY_COLLECTION, MapGeoJsonBuilder.buildDistanceCirclesGeoJson(null, 500, 3))

        val user = UserLocationMarker(GeoPoint(35.6812, 139.7671), accuracyMeters = 25f)
        assertTrue(MapGeoJsonBuilder.buildUserLocationDotGeoJson(user).contains("\"type\":\"Point\""))
        assertTrue(MapGeoJsonBuilder.buildUserLocationAccuracyGeoJson(user).contains("\"type\":\"Polygon\""))
        assertEquals(MapGeoJsonBuilder.EMPTY_COLLECTION, MapGeoJsonBuilder.buildUserLocationDotGeoJson(null))
        assertEquals(MapGeoJsonBuilder.EMPTY_COLLECTION, MapGeoJsonBuilder.buildUserLocationAccuracyGeoJson(user.copy(accuracyMeters = 0f)))
    }
}
