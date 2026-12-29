package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.engine.StationSpatialGrid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single Source of Truth for tracking state observed by UI and Quick Settings Tile.
 */
@Singleton
class TrackingStateHolder @Inject constructor() {
    private val _snapshot = MutableStateFlow(TrackingUiSnapshot())
    val snapshot: StateFlow<TrackingUiSnapshot> = _snapshot.asStateFlow()

    fun update(transform: (TrackingUiSnapshot) -> TrackingUiSnapshot) {
        _snapshot.update(transform)
    }
}

/**
 * Lazily loads & caches the immutable [StationSpatialGrid], rebuilding whenever
 * [StationDatabaseHolder.stationDataVersion] increments after an atomic swap.
 */
@Singleton
class StationCatalogProvider @Inject constructor(
    private val stationDatabaseHolder: StationDatabaseHolder,
) {
    @Volatile
    private var cachedVersion: Long = -1L

    @Volatile
    private var cachedGrid: StationSpatialGrid? = null

    /**
     * Serializes loads. Without it, two concurrent loads for different DB
     * versions can finish out of order and the older grid overwrites the
     * newer cache entry (and every caller rebuilds the whole grid).
     */
    private val loadMutex = Mutex()

    suspend fun getOrLoadGrid(): StationSpatialGrid {
        val fastVersion = stationDatabaseHolder.stationDataVersion.value
        val fastGrid = cachedGrid
        if (fastGrid != null && cachedVersion == fastVersion) {
            return fastGrid
        }
        return loadMutex.withLock {
            // Re-check inside the lock: another caller may have loaded the
            // current version while this one waited.
            val currentVersion = stationDatabaseHolder.stationDataVersion.value
            val existing = cachedGrid
            if (existing != null && cachedVersion == currentVersion) {
                return@withLock existing
            }
            val stations = stationDatabaseHolder.withReadLockSuspend { dao ->
                dao.getAllStations().map { it.toDomain() }
            }
            val built = StationSpatialGrid(stations)
            // Label with the version read BEFORE loading. If a swap landed
            // during the load, the label stays stale and the next call
            // reloads, instead of mislabeling old stations as current.
            cachedVersion = currentVersion
            cachedGrid = built
            built
        }
    }
}
