package io.github.myurar1a.moyorie.feature.tracking

import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.engine.StationSpatialGrid
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

    suspend fun getOrLoadGrid(): StationSpatialGrid {
        val currentVersion = stationDatabaseHolder.stationDataVersion.value
        val existing = cachedGrid
        if (existing != null && cachedVersion == currentVersion) {
            return existing
        }
        val stations = stationDatabaseHolder.withReadLockSuspend { dao ->
            dao.getAllStations().map { it.toDomain() }
        }
        val built = StationSpatialGrid(stations)
        cachedVersion = currentVersion
        cachedGrid = built
        return built
    }
}
