package io.github.myurar1a.moyorie.feature.home

import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.TrackingState
import java.time.Instant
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

    @Test
    fun cameraReportDoesNotOverwriteFollowTarget() {
        val following = MapCameraState(lat = 35.0, lng = 139.0, zoom = 14.0, followUser = true)
        // Renderer reports the stale pre-fix centre after the animation.
        val reported = MapCameraState(lat = 34.0, lng = 138.0, zoom = 15.0, followUser = false)
        val merged = HomeMapLogic.mergeCameraReport(following, reported)
        assertEquals(35.0, merged.lat, 0.0)
        assertEquals(139.0, merged.lng, 0.0)
        assertEquals(15.0, merged.zoom, 0.0)
        assertTrue(merged.followUser)

        // Not following: the report wins as-is.
        val free = following.copy(followUser = false)
        val mergedFree = HomeMapLogic.mergeCameraReport(free, reported)
        assertEquals(34.0, mergedFree.lat, 0.0)
        assertFalse(mergedFree.followUser)
    }

    @Test
    fun trackingStartAutoFollows() {
        assertTrue(
            HomeMapLogic.shouldAutoFollowOnTrackingStart(null, TrackingState.Running),
        )
        assertTrue(
            HomeMapLogic.shouldAutoFollowOnTrackingStart(
                TrackingState.Stopped,
                TrackingState.Running,
            ),
        )
        assertTrue(
            HomeMapLogic.shouldAutoFollowOnTrackingStart(
                TrackingState.Paused,
                TrackingState.Running,
            ),
        )
        assertFalse(
            HomeMapLogic.shouldAutoFollowOnTrackingStart(
                TrackingState.Running,
                TrackingState.Running,
            ),
        )
        assertFalse(
            HomeMapLogic.shouldAutoFollowOnTrackingStart(
                TrackingState.Running,
                TrackingState.Paused,
            ),
        )
    }

    @Test
    fun classificationMapAndDotColors() {
        fun ms(iso: String) = Instant.parse(iso).toEpochMilli()
        // 2026-12-30 12:00 JST.
        val now = ms("2026-12-30T03:00:00Z")
        val states = HomeMapLogic.classifyAccesses(
            listOf(
                "today" to AccessFacts(ms("2026-01-01T00:00:00Z"), ms("2026-12-30T01:00:00Z")),
                "thisMonth" to AccessFacts(ms("2026-01-01T00:00:00Z"), ms("2026-12-10T01:00:00Z")),
                "lastMonth" to AccessFacts(ms("2026-01-01T00:00:00Z"), ms("2026-11-20T01:00:00Z")),
                "unknown" to AccessFacts(0L, 0L),
            ),
            now,
        )
        assertEquals(NewStationState.ACCESSED_TODAY, states["today"])
        assertEquals(NewStationState.TODAY_CANDIDATE, states["thisMonth"])
        assertEquals(NewStationState.YELLOW_CANDIDATE, states["lastMonth"])
        assertEquals(NewStationState.ACCESSED_UNKNOWN_DATE, states["unknown"])
        // Absent from the map = never accessed = red candidate.
        assertEquals(
            NewStationState.RED_CANDIDATE,
            HomeMapLogic.newStationStateFor(states, "never"),
        )
        // Dot colours: red = none, yellow, brown, white.
        assertEquals(null, HomeMapLogic.centerDotArgb(NewStationState.RED_CANDIDATE))
        assertEquals(0xFFF9A825L, HomeMapLogic.centerDotArgb(NewStationState.YELLOW_CANDIDATE))
        assertEquals(0xFF6D4C41L, HomeMapLogic.centerDotArgb(NewStationState.TODAY_CANDIDATE))
        assertEquals(0xFFFFFFFFL, HomeMapLogic.centerDotArgb(NewStationState.ACCESSED_TODAY))
        assertEquals("2026-12-30", HomeMapLogic.classificationDateKey(now))
    }
}
