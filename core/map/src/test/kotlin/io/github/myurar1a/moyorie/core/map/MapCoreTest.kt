package io.github.myurar1a.moyorie.core.map

import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiSeed
import org.junit.Assert.assertEquals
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

        val seed = VoronoiSeed(0, 0.0, 0.0, 35.6812, 139.7671, "10", setOf("10", "11"))
        val cell = VoronoiCell(
            seed = seed,
            polygon = listOf(GeoPoint(35.68, 139.76), GeoPoint(35.69, 139.76), GeoPoint(35.69, 139.77)),
        )
        // Highlight matches non-representative member station "11"
        val voronoiJson = MapGeoJsonBuilder.buildVoronoiGeoJson(listOf(cell), nearestStationId = "11")
        assertTrue(voronoiJson.contains("\"isNearest\":true"))

        val pins = listOf(
            MapStationPin("10", "東京A", "線A", 35.6812, 139.7671, StationPinKind.ACCESSED),
            MapStationPin("11", "東京B", "線B", 35.6812, 139.7671, StationPinKind.UNACCESSED, isNearest = true),
        )
        val cluster = MapGeoJsonBuilder.resolveTappedCluster(35.6812, 139.7671, listOf(cell), pins)
        assertEquals(setOf("10", "11"), cluster?.stationIds?.toSet())
    }
}
