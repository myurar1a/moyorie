package io.github.myurar1a.moyorie.core.engine

import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.Station
import java.util.PriorityQueue
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.min

/**
 * Immutable in-memory spatial grid separating active (`isEkimemoActive == true`) and
 * inactive (`extra`-only) stations for lock-free high-frequency nearest-station lookups.
 */
class StationSpatialGrid(
    stations: List<Station>,
) {
    val activeStations: List<Station>
    val inactiveStations: List<Station>
    private val activeGrid: Map<Long, List<Station>>
    private val inactiveGrid: Map<Long, List<Station>>

    init {
        val active = ArrayList<Station>(stations.size)
        val inactive = ArrayList<Station>()
        val activeBuckets = HashMap<Long, MutableList<Station>>()
        val inactiveBuckets = HashMap<Long, MutableList<Station>>()

        for (station in stations) {
            val key = packCell(latToCell(station.lat), lngToCell(station.lng))
            if (station.isEkimemoActive) {
                active.add(station)
                activeBuckets.getOrPut(key) { ArrayList() }.add(station)
            } else {
                inactive.add(station)
                inactiveBuckets.getOrPut(key) { ArrayList() }.add(station)
            }
        }
        activeStations = active
        inactiveStations = inactive
        activeGrid = activeBuckets
        inactiveGrid = inactiveBuckets
    }

    /**
     * Finds the [k] nearest active stations using expanding square-ring traversal with
     * lower-bound early exit. Falls back to full active scan if ring radius hits [MAX_RING_RADIUS].
     */
    fun findNearestActive(
        lat: Double,
        lng: Double,
        k: Int,
        calculator: DistanceCalculator,
    ): List<NearbyStation> {
        if (k <= 0 || activeStations.isEmpty()) return emptyList()
        if (activeStations.size <= k) {
            return activeStations
                .map { NearbyStation(it, calculator.distanceMeters(lat, lng, it.lat, it.lng)) }
                .sortedWith(NEARBY_COMPARATOR)
        }

        val cx = latToCell(lat)
        val cy = lngToCell(lng)
        // Max-heap by distance so peek() holds the current k-th closest station.
        val heap = PriorityQueue<NearbyStation>(k + 1) { a, b ->
            val cmp = b.distanceMeters.compareTo(a.distanceMeters)
            if (cmp != 0) cmp else b.station.stationId.compareTo(a.station.stationId)
        }

        var radius = 0
        while (radius <= MAX_RING_RADIUS) {
            val minLatCell = cx - radius
            val maxLatCell = cx + radius
            val minLngCell = cy - radius
            val maxLngCell = cy + radius

            for (lc in minLatCell..maxLatCell) {
                if (lc == minLatCell || lc == maxLatCell) {
                    for (nc in minLngCell..maxLngCell) {
                        addCellCandidates(lc, nc, lat, lng, k, calculator, heap)
                    }
                } else {
                    addCellCandidates(lc, minLngCell, lat, lng, k, calculator, heap)
                    addCellCandidates(lc, maxLngCell, lat, lng, k, calculator, heap)
                }
            }

            if (heap.size >= k) {
                val kthDistance = heap.peek()!!.distanceMeters
                val nextRingLowerBound = ringLowerBoundMeters(lat, lng, cx, cy, radius + 1)
                if (nextRingLowerBound > kthDistance) {
                    return heap.sortedWith(NEARBY_COMPARATOR)
                }
            }
            radius++
        }

        // Fallback when ring expansion exceeds r=30 (~150km) without early exit.
        return activeStations
            .map { NearbyStation(it, calculator.distanceMeters(lat, lng, it.lat, it.lng)) }
            .sortedWith(NEARBY_COMPARATOR)
            .take(k)
    }

    fun activeStationsInRect(bbox: BoundingBox): List<Station> = queryRect(activeGrid, bbox)

    fun inactiveStationsInRect(bbox: BoundingBox): List<Station> = queryRect(inactiveGrid, bbox)

    private fun queryRect(grid: Map<Long, List<Station>>, bbox: BoundingBox): List<Station> {
        val minLatCell = latToCell(bbox.minLat)
        val maxLatCell = latToCell(bbox.maxLat)
        val minLngCell = lngToCell(bbox.minLng)
        val maxLngCell = lngToCell(bbox.maxLng)
        val result = ArrayList<Station>()
        for (lc in minLatCell..maxLatCell) {
            for (nc in minLngCell..maxLngCell) {
                val bucket = grid[packCell(lc, nc)] ?: continue
                for (station in bucket) {
                    if (bbox.contains(station.lat, station.lng)) {
                        result.add(station)
                    }
                }
            }
        }
        return result
    }

    private fun addCellCandidates(
        latCell: Int,
        lngCell: Int,
        lat: Double,
        lng: Double,
        k: Int,
        calculator: DistanceCalculator,
        heap: PriorityQueue<NearbyStation>,
    ) {
        val bucket = activeGrid[packCell(latCell, lngCell)] ?: return
        for (station in bucket) {
            val d = calculator.distanceMeters(lat, lng, station.lat, station.lng)
            if (heap.size < k) {
                heap.offer(NearbyStation(station, d))
            } else {
                val worst = heap.peek()!!
                if (d < worst.distanceMeters ||
                    (d == worst.distanceMeters && station.stationId < worst.station.stationId)
                ) {
                    heap.poll()
                    heap.offer(NearbyStation(station, d))
                }
            }
        }
    }

    private fun ringLowerBoundMeters(
        lat: Double,
        lng: Double,
        cx: Int,
        cy: Int,
        nextRadius: Int,
    ): Double {
        val northEdgeLat = MIN_LAT + (cx + nextRadius) * CELL_SIZE_DEG
        val southEdgeLat = MIN_LAT + (cx - nextRadius + 1) * CELL_SIZE_DEG
        val eastEdgeLng = MIN_LNG + (cy + nextRadius) * CELL_SIZE_DEG
        val westEdgeLng = MIN_LNG + (cy - nextRadius + 1) * CELL_SIZE_DEG

        val minDLatDeg = min(abs(northEdgeLat - lat), abs(lat - southEdgeLat))
        val minDLngDeg = min(abs(eastEdgeLng - lng), abs(lng - westEdgeLng))
        val maxLatRad = Math.toRadians(maxOf(abs(northEdgeLat), abs(southEdgeLat)).coerceAtMost(89.0))
        // Conservative lower bound (slightly smaller than true WGS84 arc length) to prevent false pruning.
        val latMeters = minDLatDeg * 110_574.0
        val lngMeters = minDLngDeg * 110_574.0 * cos(maxLatRad).coerceAtLeast(0.0)
        return min(latMeters, lngMeters)
    }

    companion object {
        const val CELL_SIZE_DEG = 0.05
        const val MIN_LAT = 20.0
        const val MAX_LAT = 46.5
        const val MIN_LNG = 122.0
        const val MAX_LNG = 154.5
        const val MAX_RING_RADIUS = 30

        private val NEARBY_COMPARATOR = compareBy<NearbyStation> { it.distanceMeters }
            .thenBy { it.station.stationId }

        private fun latToCell(lat: Double): Int = floor((lat - MIN_LAT) / CELL_SIZE_DEG).toInt()
        private fun lngToCell(lng: Double): Int = floor((lng - MIN_LNG) / CELL_SIZE_DEG).toInt()

        private fun packCell(latCell: Int, lngCell: Int): Long =
            ((latCell.toLong() and 0xFFFF_FFFFL) shl 16) xor (lngCell.toLong() and 0xFFFFL)
    }
}
