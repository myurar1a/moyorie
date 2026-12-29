package io.github.myurar1a.moyorie.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.engine.DistanceCalculators
import io.github.myurar1a.moyorie.core.engine.NearbyQueryConfig
import io.github.myurar1a.moyorie.core.engine.NearbyStationResolver
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.engine.StationSearchResult
import io.github.myurar1a.moyorie.core.engine.VoronoiGenerator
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject
import kotlin.math.pow

enum class BottomSheetStage {
    COLLAPSED,
    HALF,
    EXPANDED,
}

data class HomeUiState(
    val tracking: TrackingUiSnapshot = TrackingUiSnapshot(),
    val settings: AppSettings = AppSettings(),
    val camera: MapCameraState = MapCameraState(),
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
) {
    val isSelectionMode: Boolean get() = selectedStation != null
}

@OptIn(FlowPreview::class)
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

    private var cachedLineTargetsByStationId: Map<String, List<LineSearchTarget>> = emptyMap()
    private var cachedExtraStationCount: Int = 0

    init {
        viewModelScope.launch {
            combine(
                trackingStateHolder.snapshot,
                appSettingsDataStore.settings,
                _cameraState.debounce(120L),
                _isDarkTheme,
                combine(_trackOverlayPoints, _selectedStationId, _selectedClusterIds) { t, s, c -> Triple(t, s, c) },
            ) { tracking, settings, camera, isDark, extra ->
                RefreshInput(tracking, settings, camera, isDark, extra.first, extra.second, extra.third)
            }.collect { input ->
                refreshMapPayload(input)
            }
        }
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                cachedLineTargetsByStationId = emptyMap()
                triggerRefresh()
            }
        }
    }

    fun setDarkTheme(isDark: Boolean) {
        _isDarkTheme.value = isDark
    }

    /** Updates shared camera state so switching MapLibre <-> Google Maps preserves exact position. */
    fun onCameraMoved(camera: MapCameraState) {
        _cameraState.value = camera
        _uiState.update { it.copy(camera = camera) }
    }

    /** Bottom-right My Location button: moves to GPS fix, enables followUser, exits Selection Mode. */
    fun onMyLocationClicked() {
        clearStationSelection()
        val fix = trackingStateHolder.snapshot.value.lastFix ?: return
        val next = _cameraState.value.copy(lat = fix.lat, lng = fix.lng, bearing = 0.0, followUser = true)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
    }

    /** Top-right Compass button: resets rotation to North-up. */
    fun resetBearingNorth() {
        val next = _cameraState.value.copy(bearing = 0.0, followUser = true)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
    }

    fun toggleLayerLines() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showLinePolylines = !it.showLinePolylines) } }
    }

    fun toggleLayerVoronoi() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showVoronoi = !it.showVoronoi) } }
    }

    fun toggleLayerDistanceCircles() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showRadarCircles = !it.showRadarCircles) } }
    }

    fun setMapEngine(engine: MapEngine) {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(mapEngine = engine) } }
    }

    fun toggleShowArchived() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showArchivedAccessedStations = !it.showArchivedAccessedStations) } }
    }

    fun toggleShowExtraClosed() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showExtraClosedStations = !it.showExtraClosedStations) } }
    }

    fun showTrackPointsOnMap(points: List<GeoPoint>) {
        _trackOverlayPoints.value = points
        points.firstOrNull()?.let { first ->
            val next = _cameraState.value.copy(lat = first.lat, lng = first.lng, zoom = 13.0, followUser = true)
            _cameraState.value = next
        }
    }

    fun clearTrackOverlay() {
        _trackOverlayPoints.value = emptyList()
    }

    fun onClusterTapped(selection: MapClusterSelection) {
        val firstId = selection.stationIds.firstOrNull() ?: return
        _selectedClusterIds.value = selection.stationIds
        _selectedStationId.value = firstId
        triggerRefresh()
    }

    fun selectStation(station: Station, moveCamera: Boolean = true) {
        _selectedClusterIds.value = listOf(station.stationId)
        _selectedStationId.value = station.stationId
        if (moveCamera) {
            val next = _cameraState.value.copy(
                lat = station.lat,
                lng = station.lng,
                zoom = maxOf(_cameraState.value.zoom, 13.5),
                followUser = true,
            )
            _cameraState.value = next
        }
        triggerRefresh()
    }

    fun selectStationById(stationId: String) {
        viewModelScope.launch {
            val station = withContext(Dispatchers.IO) {
                val grid = stationCatalogProvider.getOrLoadGrid()
                (grid.activeStations + grid.inactiveStations).firstOrNull { it.stationId == stationId }
            } ?: return@launch
            selectStation(station, moveCamera = true)
        }
    }

    fun clearStationSelection() {
        _selectedStationId.value = null
        _selectedClusterIds.value = emptyList()
        triggerRefresh()
    }

    fun updateSearchQuery(query: String) {
        viewModelScope.launch {
            val results = withContext(Dispatchers.Default) {
                ensureLineTargetsLoaded()
                val grid = stationCatalogProvider.getOrLoadGrid()
                val fix = trackingStateHolder.snapshot.value.lastFix
                StationSearchNormalizer.search(
                    query = query,
                    stations = grid.activeStations + grid.inactiveStations,
                    stationLinesByStationId = cachedLineTargetsByStationId,
                    currentLat = fix?.lat,
                    currentLng = fix?.lng,
                ).take(40)
            }
            _uiState.update { it.copy(searchQuery = query, searchResults = results) }
        }
    }

    fun toggleManualAccess(station: Station) {
        viewModelScope.launch {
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
            triggerRefresh()
        }
    }

    fun toggleTargetStation(station: Station) {
        viewModelScope.launch {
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
            triggerRefresh()
        }
    }

    fun resolveActiveRenderer(preferred: MapEngine): MapRenderer =
        renderersByEngine[preferred]
            ?: renderersByEngine[MapEngine.MAPLIBRE]
            ?: renderersByEngine.values.first()

    private fun triggerRefresh() {
        viewModelScope.launch {
            refreshMapPayload(
                RefreshInput(
                    tracking = trackingStateHolder.snapshot.value,
                    settings = _uiState.value.settings,
                    camera = _cameraState.value,
                    isDark = _isDarkTheme.value,
                    trackPts = _trackOverlayPoints.value,
                    selectedId = _selectedStationId.value,
                    clusterIds = _selectedClusterIds.value,
                ),
            )
        }
    }

    private suspend fun ensureLineTargetsLoaded() {
        if (cachedLineTargetsByStationId.isNotEmpty()) return
        val (map, extraCount) = stationDatabaseHolder.withReadLockSuspend { dao ->
            val linesById = dao.getAllLines().associateBy { it.lineId }
            val sl = dao.getAllStationLines()
            val metaExtra = dao.getMetadata()?.extraStationCount ?: 0
            val built = sl.groupBy { it.stationId }.mapValues { (_, list) ->
                list.mapNotNull { entry ->
                    linesById[entry.lineId]?.let { ln ->
                        LineSearchTarget(ln.lineId, ln.name, ln.nameKana)
                    }
                }
            }
            built to metaExtra
        }
        cachedLineTargetsByStationId = map
        cachedExtraStationCount = extraCount
    }

    private suspend fun refreshMapPayload(input: RefreshInput) {
        val (tracking, settings, camera, isDark, trackPts, selectedId, clusterIds) = input
        val computed = withContext(Dispatchers.Default) {
            val grid = stationCatalogProvider.getOrLoadGrid()
            val allById = (grid.activeStations + grid.inactiveStations).associateBy { it.stationId }
            val selectedStation = selectedId?.let { allById[it] }
            val clusterStations = clusterIds.mapNotNull { allById[it] }.ifEmpty {
                listOfNotNull(selectedStation)
            }

            // CRITICAL: Normal mode NEVER falls back to camera center for nearest highlight!
            val realGpsFix = tracking.lastFix
            val realNearestId = tracking.nearestStation?.station?.stationId

            val viewport = estimateViewport(camera)
            val expandedForPolys = viewport.expandedByFraction(0.35)

            // Bottom sheet nearby list follows selected station in Selection Mode, else real GPS (empty if no GPS).
            val nearby = when {
                selectedStation != null -> NearbyStationResolver.resolve(
                    grid = grid,
                    lat = selectedStation.lat,
                    lng = selectedStation.lng,
                    config = NearbyQueryConfig(
                        limitType = settings.nearbyLimitType,
                        count = settings.nearbyStationCount,
                        radiusKm = settings.nearbyRadiusKm,
                        distanceMode = settings.distanceMode,
                    ),
                )
                realGpsFix != null -> NearbyStationResolver.resolve(
                    grid = grid,
                    lat = realGpsFix.lat,
                    lng = realGpsFix.lng,
                    config = NearbyQueryConfig(
                        limitType = settings.nearbyLimitType,
                        count = settings.nearbyStationCount,
                        radiusKm = settings.nearbyRadiusKm,
                        distanceMode = settings.distanceMode,
                    ),
                )
                else -> emptyList()
            }

            val selectedDistFromGps = if (selectedStation != null && realGpsFix != null) {
                DistanceCalculators.forMode(settings.distanceMode).distanceMeters(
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
            val targetIds = userDao.getAllActiveTargets().filter { it.alertEnabled == 1 }.map { it.stationId }.toSet()

            val activeInView = grid.activeStationsInRect(expandedForPolys)
            val pins = ArrayList<MapStationPin>(activeInView.size + 32)
            val activeAllIds = grid.activeStations.map { it.stationId }.toSet()

            for (s in activeInView) {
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

            if (settings.showArchivedAccessedStations) {
                for (acc in accesses) {
                    if (acc.stationId !in activeAllIds && expandedForPolys.contains(acc.latSnapshot, acc.lngSnapshot)) {
                        pins.add(
                            MapStationPin(
                                stationId = acc.stationId,
                                name = acc.stationNameSnapshot,
                                primaryLineName = acc.lineNameSnapshot,
                                lat = acc.latSnapshot,
                                lng = acc.lngSnapshot,
                                kind = StationPinKind.ARCHIVED_ACCESSED,
                            ),
                        )
                    }
                }
            }

            if (settings.showExtraClosedStations && settings.includeExtraDataset) {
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

            val metaExtra = stationDatabaseHolder.withReadLockSuspend { it.getMetadata()?.extraStationCount ?: 0 }
            cachedExtraStationCount = metaExtra

            val lineSegments = if (settings.showLinePolylines) {
                stationDatabaseHolder.withReadLockSuspend { dao ->
                    val lines = dao.getAllLines().associateBy { it.lineId }
                    dao.getPolylinesInBounds(
                        minLat = expandedForPolys.minLat,
                        maxLat = expandedForPolys.maxLat,
                        minLng = expandedForPolys.minLng,
                        maxLng = expandedForPolys.maxLng,
                    ).mapNotNull { poly ->
                        val line = lines[poly.lineId] ?: return@mapNotNull null
                        val isExtra = line.isEkimemoActive == 0
                        if (isExtra && !(settings.showExtraClosedStations && settings.includeExtraDataset)) {
                            return@mapNotNull null
                        }
                        MapLineSegment(
                            lineId = poly.lineId,
                            encodedCoords = poly.encodedCoords,
                            colorHex = line.colorHex,
                            isExtra = isExtra,
                        )
                    }
                }
            } else {
                emptyList()
            }

            var voronoiCells: List<VoronoiCell> = emptyList()
            var suppressedReason: String? = null
            if (settings.showVoronoi) {
                val extraSeeds = buildList {
                    addAll(nearby.map { it.station })
                    selectedStation?.let(::add)
                }
                when (val vr = VoronoiGenerator.generate(viewport, grid, extraSeeds)) {
                    is VoronoiResult.Success -> voronoiCells = vr.cells
                    is VoronoiResult.ZoomOutSuppressed -> suppressedReason = vr.reason
                }
            }

            val styleUrl = if (isDark) settings.darkStyleUrl else settings.lightStyleUrl
            val payload = MapOverlayPayload(
                isDarkTheme = isDark,
                styleUrl = styleUrl,
                camera = camera,
                userLocation = realGpsFix?.let { UserLocationMarker(GeoPoint(it.lat, it.lng), it.accuracyMeters) },
                nearestStationId = realNearestId,
                selectedStationId = selectedStation?.stationId,
                pins = pins,
                lineSegments = lineSegments,
                voronoiCells = voronoiCells,
                trackPoints = trackPts,
                showLinePolylines = settings.showLinePolylines,
                showVoronoi = settings.showVoronoi,
                showDistanceCircles = settings.showRadarCircles,
                distanceCircleIntervalMeters = settings.distanceCircleIntervalMeters,
                distanceCircleCount = settings.distanceCircleCount,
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
                extraCount = metaExtra,
            )
        }

        _uiState.update {
            it.copy(
                tracking = tracking,
                settings = settings,
                camera = camera,
                mapPayload = computed.payload,
                nearbyStations = computed.nearby,
                voronoiSuppressedReason = computed.suppressedReason,
                selectedStation = computed.selectedStation,
                selectedDistanceFromGpsMeters = computed.selectedDist,
                selectedClusterStations = computed.clusterStations,
                accessedStationIds = computed.accessedIds,
                targetStationIds = computed.targetIds,
                showingTrackPoints = trackPts.isNotEmpty(),
                availableEngines = renderersByEngine.keys.sorted(),
                extraStationCount = computed.extraCount,
            )
        }
    }

    private fun estimateViewport(camera: MapCameraState): BoundingBox {
        val spanDeg = (180.0 / 2.0.pow(camera.zoom.coerceIn(3.0, 20.0))).coerceIn(0.01, 6.0)
        return BoundingBox(
            minLat = camera.lat - spanDeg * 0.65,
            maxLat = camera.lat + spanDeg * 0.65,
            minLng = camera.lng - spanDeg * 0.65,
            maxLng = camera.lng + spanDeg * 0.65,
        )
    }

    private data class RefreshInput(
        val tracking: TrackingUiSnapshot,
        val settings: AppSettings,
        val camera: MapCameraState,
        val isDark: Boolean,
        val trackPts: List<GeoPoint>,
        val selectedId: String?,
        val clusterIds: List<String>,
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
