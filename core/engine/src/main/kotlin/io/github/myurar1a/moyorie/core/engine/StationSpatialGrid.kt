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
     *
     * Ordering is by [calculator] (the judgment distance). When
     * [displayCalculator] is given, each result also carries the real
     * distance in [NearbyStation.displayDistanceMeters]; it never affects
     * ordering or pruning.
     */
    fun findNearestActive(
        lat: Double,
        lng: Double,
        k: Int,
        calculator: DistanceCalculator,
        displayCalculator: DistanceCalculator? = null,
    ): List<NearbyStation> {
        if (k <= 0 || activeStations.isEmpty()) return emptyList()
        if (activeStations.size <= k) {
            return activeStations
                .map { nearby(it, lat, lng, calculator, displayCalculator) }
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
                        addCellCandidates(lc, nc, lat, lng, k, calculator, displayCalculator, heap)
                    }
                } else {
                    addCellCandidates(lc, minLngCell, lat, lng, k, calculator, displayCalculator, heap)
                    addCellCandidates(lc, maxLngCell, lat, lng, k, calculator, displayCalculator, heap)
                }
            }

            if (heap.size >= k) {
                val kthDistance = heap.peek()!!.distanceMeters
                val nextRingLowerBound = ringLowerBoundMeters(
                    lat, lng, cx, cy, radius + 1,
                    gameSpec = calculator === EkimemoGameDistanceCalculator,
                )
                if (nextRingLowerBound > kthDistance) {
                    return heap.sortedWith(NEARBY_COMPARATOR)
                }
            }
            radius++
        }

        // Fallback when ring expansion exceeds r=30 (~150km) without early exit.
        return activeStations
            .map { nearby(it, lat, lng, calculator, displayCalculator) }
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

    private fun nearby(
        station: Station,
        lat: Double,
        lng: Double,
        calculator: DistanceCalculator,
        displayCalculator: DistanceCalculator?,
    ): NearbyStation {
        val judgment = calculator.distanceMeters(lat, lng, station.lat, station.lng)
        return NearbyStation(
            station = station,
            distanceMeters = judgment,
            displayDistanceMeters = displayCalculator
                ?.distanceMeters(lat, lng, station.lat, station.lng)
                ?: judgment,
        )
    }

    private fun addCellCandidates(
        latCell: Int,
        lngCell: Int,
        lat: Double,
        lng: Double,
        k: Int,
        calculator: DistanceCalculator,
        displayCalculator: DistanceCalculator?,
        heap: PriorityQueue<NearbyStation>,
    ) {
        val bucket = activeGrid[packCell(latCell, lngCell)] ?: return
        for (station in bucket) {
            val d = calculator.distanceMeters(lat, lng, station.lat, station.lng)
            if (heap.size < k) {
                heap.offer(nearbyWithJudgment(station, lat, lng, d, displayCalculator))
            } else {
                val worst = heap.peek()!!
                if (d < worst.distanceMeters ||
                    (d == worst.distanceMeters && station.stationId < worst.station.stationId)
                ) {
                    heap.poll()
                    heap.offer(nearbyWithJudgment(station, lat, lng, d, displayCalculator))
                }
            }
        }
    }

    private fun nearbyWithJudgment(
        station: Station,
        lat: Double,
        lng: Double,
        judgmentMeters: Double,
        displayCalculator: DistanceCalculator?,
    ): NearbyStation = NearbyStation(
        station = station,
        distanceMeters = judgmentMeters,
        displayDistanceMeters = displayCalculator
            ?.distanceMeters(lat, lng, station.lat, station.lng)
            ?: judgmentMeters,
    )

    private fun ringLowerBoundMeters(
        lat: Double,
        lng: Double,
        cx: Int,
        cy: Int,
        nextRadius: Int,
        gameSpec: Boolean,
    ): Double {
        val northEdgeLat = MIN_LAT + (cx + nextRadius) * CELL_SIZE_DEG
        val southEdgeLat = MIN_LAT + (cx - nextRadius + 1) * CELL_SIZE_DEG
        val eastEdgeLng = MIN_LNG + (cy + nextRadius) * CELL_SIZE_DEG
        val westEdgeLng = MIN_LNG + (cy - nextRadius + 1) * CELL_SIZE_DEG

        val minDLatDeg = min(abs(northEdgeLat - lat), abs(lat - southEdgeLat))
        val minDLngDeg = min(abs(eastEdgeLng - lng), abs(lng - westEdgeLng))
        val maxLatRad = Math.toRadians(maxOf(abs(northEdgeLat), abs(southEdgeLat)).coerceAtMost(89.0))
        // Conservative lower bound (slightly smaller than true WGS84 arc
        // length) to prevent false pruning. The coefficient must stay below
        // the judgment metric's metres-per-degree on BOTH axes:
        //  - real-distance metrics: longitude metres/degree shrink with
        //    cos(phi), hence the cos factor (using the farthest latitude
        //    keeps it a lower bound over the whole next ring);
        //  - game-spec metric: NO cos correction, so a degree of longitude
        //    is worth R * pi / 180 = 111,195 m in judgment distance. The
        //    cos-scaled bound would still be a valid (smaller) lower bound
        //    and never false-prune, but it would expand many extra rings
        //    east-west; use the unscaled conservative coefficient instead.
        //    110,574 < 111,195, so the bound stays strictly below any
        //    game-spec distance crossing that edge.
        val latMeters = minDLatDeg * 110_574.0
        val lngMeters = if (gameSpec) {
            minDLngDeg * 110_574.0
        } else {
            minDLngDeg * 110_574.0 * cos(maxLatRad).coerceAtLeast(0.0)
        }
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
