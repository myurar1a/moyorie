package io.github.myurar1a.moyorie.feature.home

import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeMapLogicTest {

    private fun pin(
        id: String,
        kind: StationPinKind = StationPinKind.UNACCESSED,
        lat: Double = 35.0,
        lng: Double = 139.0,
        isNearest: Boolean = false,
        isSelected: Boolean = false,
    ) = MapStationPin(id, "駅$id", "線", lat, lng, kind, isNearest, isSelected)

    @Test
    fun pinCapKeepsMeaningfulPinsAndNearestFill() {
        val pins = buildList {
            // Far-away unaccessed pins that should be dropped first.
            repeat(20) { add(pin("far$it", lat = 45.0, lng = 145.0)) }
            add(pin("selected", isSelected = true, lat = 36.0))
            add(pin("nearest", isNearest = true, lat = 36.0))
            add(pin("target", StationPinKind.TARGET, lat = 36.0))
            add(pin("accessed", StationPinKind.ACCESSED, lat = 36.0))
            add(pin("close", lat = 35.001))
        }
        val capped = HomeMapLogic.prioritizePins(pins, centerLat = 35.0, centerLng = 139.0, maxPins = 5)
        assertEquals(
            listOf("selected", "nearest", "target", "accessed", "close"),
            capped.map { it.stationId },
        )
        // Under the cap the list is returned untouched.
        assertEquals(pins, HomeMapLogic.prioritizePins(pins, 35.0, 139.0, maxPins = 100))
    }

    @Test
    fun archivedMeansMissingFromWholeStationDb() {
        val allIds = setOf("1", "2", "20000") // 20000 = extra (inactive) station
        assertFalse(HomeMapLogic.isArchivedAccessed("1", allIds))
        // An accessed extra station is not archived; it is shown via the
        // extra layer, matching Settings/Achievement counting.
        assertFalse(HomeMapLogic.isArchivedAccessed("20000", allIds))
        assertTrue(HomeMapLogic.isArchivedAccessed("99999", allIds))
    }
}
