package io.github.myurar1a.moyorie.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.engine.DistanceCalculators
import io.github.myurar1a.moyorie.core.engine.NearbyQueryConfig
import io.github.myurar1a.moyorie.core.engine.NearbyStationResolver
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.engine.StationSearchResult
import io.github.myurar1a.moyorie.core.engine.StationSpatialGrid
import io.github.myurar1a.moyorie.core.engine.VoronoiGenerator
import io.github.myurar1a.moyorie.core.map.MapCameraCommand
import io.github.myurar1a.moyorie.core.map.MapCameraLogic
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapClusterSelection
import io.github.myurar1a.moyorie.core.map.MapLineSegment
import io.github.myurar1a.moyorie.core.map.MapOverlayPayload
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.map.UserLocationMarker
import io.github.myurar1a.moyorie.core.map.toMapPin
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.VoronoiResult
import io.github.myurar1a.moyorie.feature.tracking.StationCatalogProvider
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import io.github.myurar1a.moyorie.feature.tracking.TrackingUiSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class BottomSheetStage {
    COLLAPSED,
    HALF,
    EXPANDED,
}

data class HomeUiState(
    val tracking: TrackingUiSnapshot = TrackingUiSnapshot(),
    val settings: AppSettings = AppSettings(),
    val camera: MapCameraState = MapCameraState(),
    /** Latest one-shot camera move; merged into the payload by the screen so it is not delayed by a data refresh. */
    val cameraCommand: MapCameraCommand? = null,
    val styleRetrySequence: Long = 0L,
    val mapPayload: MapOverlayPayload = MapOverlayPayload(),
    val nearbyStations: List<NearbyStation> = emptyList(),
    val voronoiSuppressedReason: String? = null,
    // Station Selection Mode (distinct from normal GPS nearest tracking)
    val selectedStation: Station? = null,
    val selectedDistanceFromGpsMeters: Double? = null,
    val selectedClusterStations: List<Station> = emptyList(),
    val accessedStationIds: Set<String> = emptySet(),
    val targetStationIds: Set<String> = emptySet(),
    // Local station search modal
    val searchQuery: String = "",
    val searchResults: List<StationSearchResult> = emptyList(),
    // Track overlay & engines
    val showingTrackPoints: Boolean = false,
    val availableEngines: List<MapEngine> = listOf(MapEngine.MAPLIBRE),
    val extraStationCount: Int = 0,
    val errorMessage: String? = null,
    val mapStyleError: String? = null,
) {
    val isSelectionMode: Boolean get() = selectedStation != null
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val trackingStateHolder: TrackingStateHolder,
    private val appSettingsDataStore: AppSettingsDataStore,
    private val stationDatabaseHolder: StationDatabaseHolder,
    private val stationCatalogProvider: StationCatalogProvider,
    private val userDao: UserDao,
    mapRenderers: Set<@JvmSuppressWildcards MapRenderer>,
) : ViewModel() {

    val renderersByEngine: Map<MapEngine, MapRenderer> = mapRenderers.associateBy { it.engine }

    private val _cameraState = MutableStateFlow(MapCameraState())
    val cameraState: StateFlow<MapCameraState> = _cameraState.asStateFlow()

    private val _uiState = MutableStateFlow(
        HomeUiState(availableEngines = renderersByEngine.keys.sorted()),
    )
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    private val _trackOverlayPoints = MutableStateFlow<List<GeoPoint>>(emptyList())
    private val _isDarkTheme = MutableStateFlow(false)
    private val _selectedStationId = MutableStateFlow<String?>(null)
    private val _selectedClusterIds = MutableStateFlow<List<String>>(emptyList())
    private val _visibleBounds = MutableStateFlow<BoundingBox?>(null)
    private val _cameraCommand = MutableStateFlow<MapCameraCommand?>(null)
    private val _styleRetrySequence = MutableStateFlow(0L)
    private val _refreshNonce = MutableStateFlow(0L)

    private var cameraCommandSequence = 0L
    @Volatile private var pendingOptimisticSettings: AppSettings? = null
    private var searchJob: Job? = null
    private val mutationMutex = Mutex()
    private val auxMutex = Mutex()

    // Station-DB-derived caches, invalidated when the DB version changes.
    // Rebuilding the id map / line map / metadata query on every GPS fix was
    // the bulk of the refresh cost.
    @Volatile private var cachedGrid: StationSpatialGrid? = null
    @Volatile private var cachedAllById: Map<String, Station> = emptyMap()
    @Volatile private var cachedLineTargetsByStationId: Map<String, List<LineSearchTarget>>? = null
    @Volatile private var cachedLineInfoById: Map<String, Pair<String?, Boolean>>? = null
    @Volatile private var cachedExtraStationCount: Int = 0

    init {
        // Single refresh pipeline: collectLatest cancels a superseded
        // computation instead of letting an older refresh finish after a
        // newer one and overwrite it (the old triggerRefresh launched
        // independent coroutines that raced the combine collector).
        viewModelScope.launch {
            val primary = combine(
                trackingStateHolder.snapshot,
                appSettingsDataStore.settings,
                _cameraState,
                _isDarkTheme,
                combine(_trackOverlayPoints, _selectedStationId, _selectedClusterIds) { t, s, c -> Triple(t, s, c) },
            ) { tracking, settings, camera, isDark, extra ->
                PrimaryInput(tracking, settings, camera, isDark, extra.first, extra.second, extra.third)
            }
            combine(
                primary,
                _visibleBounds,
                _cameraCommand,
                _styleRetrySequence,
                _refreshNonce,
            ) { p, bounds, command, retry, _ ->
                RefreshInput(
                    tracking = p.tracking,
                    settings = p.settings,
                    camera = p.camera,
                    isDark = p.isDark,
                    trackPts = p.trackPts,
                    selectedId = p.selectedId,
                    clusterIds = p.clusterIds,
                    visibleBounds = bounds,
                    cameraCommand = command,
                    styleRetrySequence = retry,
                )
            }.collectLatest { input ->
                try {
                    refreshMapPayload(input)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Keep the last good payload; a failed refresh must not
                    // kill the collector and freeze the screen forever.
                    _uiState.update { it.copy(errorMessage = "地図データの更新に失敗しました: ${e.message}") }
                }
            }
        }
        // Follow mode: move the camera target with each new fix. The screen
        // merges uiState.camera into the payload, so the renderer animates
        // immediately without waiting for the data refresh above.
        viewModelScope.launch {
            trackingStateHolder.snapshot.collect { snapshot ->
                val fix = snapshot.lastFix ?: return@collect
                val camera = _cameraState.value
                if (!camera.followUser) return@collect
                if (kotlin.math.abs(camera.lat - fix.lat) <= MapCameraLogic.TARGET_EPSILON_DEG &&
                    kotlin.math.abs(camera.lng - fix.lng) <= MapCameraLogic.TARGET_EPSILON_DEG
                ) {
                    return@collect
                }
                val next = camera.copy(lat = fix.lat, lng = fix.lng)
                _cameraState.value = next
                _uiState.update { it.copy(camera = next) }
            }
        }
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                cachedGrid = null
                cachedAllById = emptyMap()
                cachedLineTargetsByStationId = null
                cachedLineInfoById = null
                triggerRefresh()
            }
        }
    }

    fun setDarkTheme(isDark: Boolean) {
        _isDarkTheme.value = isDark
    }

    /** Camera came to rest; preserves follow mode (only a user gesture ends it). */
    fun onCameraMoved(camera: MapCameraState, visibleBounds: BoundingBox?) {
        val current = _cameraState.value
        val next = camera.copy(followUser = current.followUser)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
        if (MapCameraLogic.isUsableBounds(visibleBounds) &&
            MapCameraLogic.boundsChanged(_visibleBounds.value, visibleBounds!!)
        ) {
            _visibleBounds.value = visibleBounds
        }
    }

    /** Real user gesture on the map: end follow mode immediately. */
    fun onUserCameraGesture() {
        val camera = _cameraState.value
        if (!camera.followUser) return
        val next = camera.copy(followUser = false)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
    }

    /** Bottom-right My Location button: moves to GPS fix, enables follow mode, exits Selection Mode. */
    fun onMyLocationClicked() {
        clearStationSelection()
        val fix = trackingStateHolder.snapshot.value.lastFix ?: return
        issueCameraCommand(
            _cameraState.value.copy(lat = fix.lat, lng = fix.lng, bearing = 0.0, followUser = true),
        )
    }

    /** Top-right Compass button: resets rotation to North-up, preserving follow mode. */
    fun resetBearingNorth() {
        issueCameraCommand(_cameraState.value.copy(bearing = 0.0))
    }

    private fun issueCameraCommand(camera: MapCameraState) {
        val command = MapCameraCommand(
            sequence = ++cameraCommandSequence,
            lat = camera.lat,
            lng = camera.lng,
            zoom = camera.zoom,
            bearing = camera.bearing,
        )
        _cameraState.value = camera
        _cameraCommand.value = command
        _uiState.update { it.copy(camera = camera, cameraCommand = command) }
    }

    fun toggleLayerLines() {
        val next = !_uiState.value.settings.showLinePolylines
        updateSettingsOptimistically({ it.copy(showLinePolylines = next) })
    }

    fun toggleLayerVoronoi() {
        val next = !_uiState.value.settings.showVoronoi
        updateSettingsOptimistically({ it.copy(showVoronoi = next) })
    }

    fun toggleLayerDistanceCircles() {
        val next = !_uiState.value.settings.showRadarCircles
        updateSettingsOptimistically({ it.copy(showRadarCircles = next) })
    }

    fun setMapEngine(engine: MapEngine) {
        updateSettingsOptimistically({ it.copy(mapEngine = engine) })
    }

    fun toggleShowArchived() {
        val next = !_uiState.value.settings.showArchivedAccessedStations
        updateSettingsOptimistically({ it.copy(showArchivedAccessedStations = next) })
    }

    fun toggleShowExtraClosed() {
        val next = !_uiState.value.settings.showExtraClosedStations
        updateSettingsOptimistically({ it.copy(showExtraClosedStations = next) })
    }

    /**
     * Applies the change to the UI state immediately (switches/chips must not
     * lag behind the async DataStore write or revert under the user's
     * finger), then persists the same set-value transform. Set-value (not
     * toggle-inside-transform) also makes a rapid double tap deterministic.
     */
    private fun updateSettingsOptimistically(transform: (AppSettings) -> AppSettings) {
        _uiState.update {
            val next = transform(it.settings)
            pendingOptimisticSettings = next
            it.copy(settings = next)
        }
        viewModelScope.launch {
            try {
                appSettingsDataStore.update(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "設定の保存に失敗しました: ${e.message}") }
                triggerRefresh()
            }
        }
    }

    fun showTrackPointsOnMap(points: List<GeoPoint>) {
        _trackOverlayPoints.value = points
        points.firstOrNull()?.let { first ->
            issueCameraCommand(
                _cameraState.value.copy(lat = first.lat, lng = first.lng, zoom = 13.0, followUser = false),
            )
        }
    }

    fun clearTrackOverlay() {
        _trackOverlayPoints.value = emptyList()
    }

    fun onClusterTapped(selection: MapClusterSelection) {
        val firstId = selection.stationIds.firstOrNull() ?: return
        _selectedClusterIds.value = selection.stationIds
        _selectedStationId.value = firstId
    }

    fun selectStation(station: Station, moveCamera: Boolean = true) {
        _selectedClusterIds.value = listOf(station.stationId)
        _selectedStationId.value = station.stationId
        if (moveCamera) {
            issueCameraCommand(
                _cameraState.value.copy(
                    lat = station.lat,
                    lng = station.lng,
                    zoom = maxOf(_cameraState.value.zoom, 13.5),
                    followUser = false,
                ),
            )
        }
    }

    fun selectStationById(stationId: String) {
        viewModelScope.launch {
            try {
                val station = withContext(Dispatchers.IO) {
                    val grid = stationCatalogProvider.getOrLoadGrid()
                    (grid.activeStations + grid.inactiveStations).firstOrNull { it.stationId == stationId }
                } ?: return@launch
                selectStation(station, moveCamera = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "駅の読み込みに失敗しました: ${e.message}") }
            }
        }
    }

    fun clearStationSelection() {
        _selectedStationId.value = null
        _selectedClusterIds.value = emptyList()
    }

    fun updateSearchQuery(query: String) {
        // Reflect the typed text synchronously; the field is controlled by
        // this state, so waiting for the async search dropped characters
        // and broke IME composition.
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.Default) {
                    ensureAuxLoaded()
                    val grid = stationCatalogProvider.getOrLoadGrid()
                    val fix = trackingStateHolder.snapshot.value.lastFix
                    StationSearchNormalizer.search(
                        query = query,
                        stations = grid.activeStations + grid.inactiveStations,
                        stationLinesByStationId = cachedLineTargetsByStationId.orEmpty(),
                        currentLat = fix?.lat,
                        currentLng = fix?.lng,
                    ).take(40)
                }
                // A superseded search must not overwrite newer results.
                if (_uiState.value.searchQuery == query) {
                    _uiState.update { it.copy(searchResults = results) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_uiState.value.searchQuery == query) {
                    _uiState.update {
                        it.copy(searchResults = emptyList(), errorMessage = "検索に失敗しました: ${e.message}")
                    }
                }
            }
        }
    }

    fun toggleManualAccess(station: Station) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val now = System.currentTimeMillis()
                    withContext(Dispatchers.IO) {
                        if (userDao.getActiveAccess(station.stationId) != null) {
                            userDao.softDeleteAccess(station.stationId, now)
                        } else {
                            userDao.upsertAccess(
                                stationId = station.stationId,
                                eventTimestampMs = now,
                                accessSource = AccessSource.MANUAL,
                                stationNameSnapshot = station.name,
                                lineNameSnapshot = station.primaryLineName,
                                latSnapshot = station.lat,
                                lngSnapshot = station.lng,
                                nowMs = now,
                            )
                        }
                    }
                }
                triggerRefresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "記録の更新に失敗しました: ${e.message}") }
            }
        }
    }

    fun toggleTargetStation(station: Station) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val now = System.currentTimeMillis()
                    withContext(Dispatchers.IO) {
                        if (userDao.getActiveTarget(station.stationId) != null) {
                            userDao.softDeleteTarget(station.stationId, now)
                        } else {
                            userDao.upsertTarget(
                                stationId = station.stationId,
                                alertEnabled = true,
                                alertRadiusMeters = null,
                                memo = null,
                                stationNameSnapshot = station.name,
                                latSnapshot = station.lat,
                                lngSnapshot = station.lng,
                                nowMs = now,
                            )
                        }
                    }
                }
                triggerRefresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(errorMessage = "指定駅の更新に失敗しました: ${e.message}") }
            }
        }
    }

    fun onStyleLoadFailed(message: String) {
        _uiState.update { if (it.mapStyleError == message) it else it.copy(mapStyleError = message) }
    }

    fun retryMapStyle() {
        _uiState.update { it.copy(mapStyleError = null, styleRetrySequence = it.styleRetrySequence + 1) }
        _styleRetrySequence.value = _uiState.value.styleRetrySequence
    }

    fun dismissError() {
        _uiState.update { it.copy(errorMessage = null) }
    }

    fun dismissStyleError() {
        _uiState.update { it.copy(mapStyleError = null) }
    }

    fun resolveActiveRenderer(preferred: MapEngine): MapRenderer =
        renderersByEngine[preferred]
            ?: renderersByEngine[MapEngine.MAPLIBRE]
            ?: renderersByEngine.values.first()

    private fun triggerRefresh() {
        _refreshNonce.update { it + 1 }
    }

    /** Loads line targets / line colours / extra count once per station DB version. */
    private suspend fun ensureAuxLoaded() {
        if (cachedLineTargetsByStationId != null && cachedLineInfoById != null) return
        auxMutex.withLock {
            if (cachedLineTargetsByStationId != null && cachedLineInfoById != null) return
            val (targets, lineInfo, extraCount) = stationDatabaseHolder.withReadLockSuspend { dao ->
                val lines = dao.getAllLines()
                val linesById = lines.associateBy { it.lineId }
                val built = dao.getAllStationLines().groupBy { it.stationId }.mapValues { (_, list) ->
                    list.mapNotNull { entry ->
                        linesById[entry.lineId]?.let { ln ->
                            LineSearchTarget(ln.lineId, ln.name, ln.nameKana, nameFormal = ln.nameFormal)
                        }
                    }
                }
                val info = lines.associate { it.lineId to (it.colorHex to (it.isEkimemoActive == 0)) }
                Triple(built, info, dao.getMetadata()?.extraStationCount ?: 0)
            }
            cachedLineTargetsByStationId = targets
            cachedLineInfoById = lineInfo
            cachedExtraStationCount = extraCount
        }
    }

    private suspend fun refreshMapPayload(input: RefreshInput) {
        val computed = withContext(Dispatchers.Default) {
            val grid = stationCatalogProvider.getOrLoadGrid()
            if (cachedGrid !== grid) {
                cachedAllById = (grid.activeStations + grid.inactiveStations).associateBy { it.stationId }
                cachedGrid = grid
            }
            val allById = cachedAllById
            val selectedStation = input.selectedId?.let { allById[it] }
            val clusterStations = input.clusterIds.mapNotNull { allById[it] }.ifEmpty {
                listOfNotNull(selectedStation)
            }

            // CRITICAL: Normal mode NEVER falls back to camera center for nearest highlight!
            val realGpsFix = input.tracking.lastFix
            val realNearestId = input.tracking.nearestStation?.station?.stationId

            // Prefer the renderer's measured visible region; fall back to a
            // Mercator estimate only until the first camera-idle report.
            val viewport = input.visibleBounds?.takeIf { MapCameraLogic.isUsableBounds(it) }
                ?: MapCameraLogic.estimateVisibleBounds(input.camera)
            val expandedForPolys = viewport.expandedByFraction(0.35)

            // Bottom sheet nearby list follows selected station in Selection Mode, else real GPS (empty if no GPS).
            val nearbyConfig = NearbyQueryConfig(
                limitType = input.settings.nearbyLimitType,
                count = input.settings.nearbyStationCount,
                radiusKm = input.settings.nearbyRadiusKm,
                distanceMode = input.settings.distanceMode,
            )
            val nearby = when {
                selectedStation != null -> NearbyStationResolver.resolve(
                    grid = grid,
                    lat = selectedStation.lat,
                    lng = selectedStation.lng,
                    config = nearbyConfig,
                )
                realGpsFix != null -> NearbyStationResolver.resolve(
                    grid = grid,
                    lat = realGpsFix.lat,
                    lng = realGpsFix.lng,
                    config = nearbyConfig,
                )
                else -> emptyList()
            }

            val selectedDistFromGps = if (selectedStation != null && realGpsFix != null) {
                DistanceCalculators.forMode(input.settings.distanceMode).distanceMeters(
                    realGpsFix.lat,
                    realGpsFix.lng,
                    selectedStation.lat,
                    selectedStation.lng,
                )
            } else {
                null
            }

            val accesses = userDao.getAllActiveAccesses()
            val accessedIds = accesses.map { it.stationId }.toSet()
            // Designated state = an active target row exists, regardless of
            // alertEnabled (see HomeMapLogic / toggle behaviour).
            val targetIds = userDao.getAllActiveTargets().map { it.stationId }.toSet()

            val pins = ArrayList<MapStationPin>()
            for (s in grid.activeStationsInRect(expandedForPolys)) {
                val kind = when {
                    s.stationId in targetIds -> StationPinKind.TARGET
                    s.stationId in accessedIds -> StationPinKind.ACCESSED
                    else -> StationPinKind.UNACCESSED
                }
                pins.add(
                    s.toMapPin(
                        kind = kind,
                        isNearest = s.stationId == realNearestId,
                        isSelected = s.stationId == selectedStation?.stationId,
                    ),
                )
            }

            if (input.settings.showArchivedAccessedStations) {
                for (acc in accesses) {
                    if (HomeMapLogic.isArchivedAccessed(acc.stationId, allById.keys) &&
                        expandedForPolys.contains(acc.latSnapshot, acc.lngSnapshot)
                    ) {
                        pins.add(
                            MapStationPin(
                                stationId = acc.stationId,
                                name = acc.stationNameSnapshot,
                                primaryLineName = acc.lineNameSnapshot,
                                lat = acc.latSnapshot,
                                lng = acc.lngSnapshot,
                                kind = StationPinKind.ARCHIVED_ACCESSED,
                                isSelected = acc.stationId == selectedStation?.stationId,
                            ),
                        )
                    }
                }
            }

            if (input.settings.showExtraClosedStations && input.settings.includeExtraDataset) {
                for (s in grid.inactiveStationsInRect(expandedForPolys)) {
                    pins.add(
                        s.toMapPin(
                            kind = StationPinKind.EXTRA_CLOSED,
                            isNearest = false,
                            isSelected = s.stationId == selectedStation?.stationId,
                        ),
                    )
                }
            }

            ensureAuxLoaded()
            val lineInfoById = cachedLineInfoById.orEmpty()
            val lineSegments = if (input.settings.showLinePolylines) {
                stationDatabaseHolder.withReadLockSuspend { dao ->
                    dao.getPolylinesInBounds(
                        minLat = expandedForPolys.minLat,
                        maxLat = expandedForPolys.maxLat,
                        minLng = expandedForPolys.minLng,
                        maxLng = expandedForPolys.maxLng,
                    ).mapNotNull { poly ->
                        val (colorHex, isExtra) = lineInfoById[poly.lineId] ?: return@mapNotNull null
                        if (isExtra && !(input.settings.showExtraClosedStations && input.settings.includeExtraDataset)) {
                            return@mapNotNull null
                        }
                        MapLineSegment(
                            lineId = poly.lineId,
                            encodedCoords = poly.encodedCoords,
                            colorHex = colorHex,
                            isExtra = isExtra,
                        )
                    }
                }
            } else {
                emptyList()
            }

            var voronoiCells: List<VoronoiCell> = emptyList()
            var suppressedReason: String? = null
            if (input.settings.showVoronoi) {
                val extraSeeds = buildList {
                    addAll(nearby.map { it.station })
                    selectedStation?.let(::add)
                }
                when (val vr = VoronoiGenerator.generate(viewport, grid, extraSeeds)) {
                    is VoronoiResult.Success -> voronoiCells = vr.cells
                    is VoronoiResult.ZoomOutSuppressed -> suppressedReason = vr.reason
                }
            }

            val styleUrl = if (input.isDark) input.settings.darkStyleUrl else input.settings.lightStyleUrl
            val payload = MapOverlayPayload(
                isDarkTheme = input.isDark,
                styleUrl = styleUrl,
                styleRetrySequence = input.styleRetrySequence,
                camera = input.camera,
                cameraCommand = input.cameraCommand,
                userLocation = realGpsFix?.let { UserLocationMarker(GeoPoint(it.lat, it.lng), it.accuracyMeters) },
                nearestStationId = realNearestId,
                selectedStationId = selectedStation?.stationId,
                pins = HomeMapLogic.prioritizePins(pins, input.camera.lat, input.camera.lng),
                lineSegments = lineSegments,
                voronoiCells = voronoiCells,
                trackPoints = input.trackPts,
                showLinePolylines = input.settings.showLinePolylines,
                showVoronoi = input.settings.showVoronoi,
                showDistanceCircles = input.settings.showRadarCircles,
                distanceCircleIntervalMeters = input.settings.distanceCircleIntervalMeters,
                distanceCircleCount = input.settings.distanceCircleCount,
            )
            ComputedHome(
                payload = payload,
                nearby = nearby,
                suppressedReason = suppressedReason,
                selectedStation = selectedStation,
                selectedDist = selectedDistFromGps,
                clusterStations = clusterStations,
                accessedIds = accessedIds,
                targetIds = targetIds,
                extraCount = cachedExtraStationCount,
            )
        }

        _uiState.update {
            it.copy(
                tracking = input.tracking,
                // Keep a not-yet-persisted optimistic edit from being
                // reverted by a refresh whose snapshot predates it; any
                // other settings change (e.g. from the Settings tab) wins.
                settings = if (pendingOptimisticSettings != null &&
                    it.settings == pendingOptimisticSettings &&
                    input.settings != pendingOptimisticSettings
                ) {
                    it.settings
                } else {
                    if (input.settings == pendingOptimisticSettings) pendingOptimisticSettings = null
                    input.settings
                },
                camera = _cameraState.value,
                cameraCommand = _cameraCommand.value,
                mapPayload = computed.payload,
                nearbyStations = computed.nearby,
                voronoiSuppressedReason = computed.suppressedReason,
                selectedStation = computed.selectedStation,
                selectedDistanceFromGpsMeters = computed.selectedDist,
                selectedClusterStations = computed.clusterStations,
                accessedStationIds = computed.accessedIds,
                targetStationIds = computed.targetIds,
                showingTrackPoints = input.trackPts.isNotEmpty(),
                availableEngines = renderersByEngine.keys.sorted(),
                extraStationCount = computed.extraCount,
            )
        }
    }

    private data class PrimaryInput(
        val tracking: TrackingUiSnapshot,
        val settings: AppSettings,
        val camera: MapCameraState,
        val isDark: Boolean,
        val trackPts: List<GeoPoint>,
        val selectedId: String?,
        val clusterIds: List<String>,
    )

    private data class RefreshInput(
        val tracking: TrackingUiSnapshot,
        val settings: AppSettings,
        val camera: MapCameraState,
        val isDark: Boolean,
        val trackPts: List<GeoPoint>,
        val selectedId: String?,
        val clusterIds: List<String>,
        val visibleBounds: BoundingBox?,
        val cameraCommand: MapCameraCommand?,
        val styleRetrySequence: Long,
    )

    private data class ComputedHome(
        val payload: MapOverlayPayload,
        val nearby: List<NearbyStation>,
        val suppressedReason: String?,
        val selectedStation: Station?,
        val selectedDist: Double?,
        val clusterStations: List<Station>,
        val accessedIds: Set<String>,
        val targetIds: Set<String>,
        val extraCount: Int,
    )
}
