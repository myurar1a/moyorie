package io.github.myurar1a.moyorie.feature.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.engine.NearbyQueryConfig
import io.github.myurar1a.moyorie.core.engine.NearbyStationResolver
import io.github.myurar1a.moyorie.core.engine.VoronoiGenerator
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapClusterSelection
import io.github.myurar1a.moyorie.core.map.MapLineSegment
import io.github.myurar1a.moyorie.core.map.MapOverlayPayload
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.map.toMapPin
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.GeoPoint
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
    val selectedClusterStations: List<Station> = emptyList(),
    val showingTrackPoints: Boolean = false,
    val availableEngines: List<MapEngine> = listOf(MapEngine.MAPLIBRE),
)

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

    init {
        viewModelScope.launch {
            combine(
                trackingStateHolder.snapshot,
                appSettingsDataStore.settings,
                _cameraState.debounce(150L),
                _isDarkTheme,
                _trackOverlayPoints,
            ) { tracking, settings, camera, isDark, trackPts ->
                Quint(tracking, settings, camera, isDark, trackPts)
            }.collect { (tracking, settings, camera, isDark, trackPts) ->
                refreshMapPayload(tracking, settings, camera, isDark, trackPts)
            }
        }
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                refreshMapPayload(
                    trackingStateHolder.snapshot.value,
                    _uiState.value.settings,
                    _cameraState.value,
                    _isDarkTheme.value,
                    _trackOverlayPoints.value,
                )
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

    fun centerOnUser() {
        val fix = trackingStateHolder.snapshot.value.lastFix ?: return
        val next = _cameraState.value.copy(lat = fix.lat, lng = fix.lng, followUser = true)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
    }

    fun toggleLayerLines() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showLinePolylines = !it.showLinePolylines) } }
    }

    fun toggleLayerVoronoi() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showVoronoi = !it.showVoronoi) } }
    }

    fun toggleLayerRadar() {
        viewModelScope.launch { appSettingsDataStore.update { it.copy(showRadarCircles = !it.showRadarCircles) } }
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
        viewModelScope.launch {
            val stations = withContext(Dispatchers.IO) {
                val grid = stationCatalogProvider.getOrLoadGrid()
                val byId = (grid.activeStations + grid.inactiveStations).associateBy { it.stationId }
                selection.stationIds.mapNotNull { byId[it] }
            }
            _uiState.update { it.copy(selectedClusterStations = stations) }
        }
    }

    fun dismissClusterDialog() {
        _uiState.update { it.copy(selectedClusterStations = emptyList()) }
    }

    fun resolveActiveRenderer(preferred: MapEngine): MapRenderer =
        renderersByEngine[preferred]
            ?: renderersByEngine[MapEngine.MAPLIBRE]
            ?: renderersByEngine.values.first()

    private suspend fun refreshMapPayload(
        tracking: TrackingUiSnapshot,
        settings: AppSettings,
        camera: MapCameraState,
        isDark: Boolean,
        trackPts: List<GeoPoint>,
    ) {
        val computed = withContext(Dispatchers.Default) {
            val grid = stationCatalogProvider.getOrLoadGrid()
            val centerLat = tracking.lastFix?.lat ?: camera.lat
            val centerLng = tracking.lastFix?.lng ?: camera.lng
            val viewport = estimateViewport(camera)

            val nearby = NearbyStationResolver.resolve(
                grid = grid,
                lat = centerLat,
                lng = centerLng,
                config = NearbyQueryConfig(
                    limitType = settings.nearbyLimitType,
                    count = settings.nearbyStationCount,
                    radiusKm = settings.nearbyRadiusKm,
                    distanceMode = settings.distanceMode,
                ),
            )
            val nearestId = tracking.nearestStation?.station?.stationId ?: nearby.firstOrNull()?.station?.stationId

            val accesses = userDao.getAllActiveAccesses()
            val accessedIds = accesses.map { it.stationId }.toSet()
            val targetIds = userDao.getAllActiveTargets().filter { it.alertEnabled == 1 }.map { it.stationId }.toSet()

            val activeInView = grid.activeStationsInRect(viewport.expandedByFraction(0.15))
            val pins = ArrayList<MapStationPin>(activeInView.size + 32)
            val activeAllIds = grid.activeStations.map { it.stationId }.toSet()

            for (s in activeInView) {
                val kind = when {
                    s.stationId in targetIds -> StationPinKind.TARGET
                    s.stationId in accessedIds -> StationPinKind.ACCESSED
                    else -> StationPinKind.UNACCESSED
                }
                pins.add(s.toMapPin(kind = kind, isNearest = s.stationId == nearestId))
            }

            if (settings.showArchivedAccessedStations) {
                for (acc in accesses) {
                    if (acc.stationId !in activeAllIds && viewport.contains(acc.latSnapshot, acc.lngSnapshot)) {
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
                for (s in grid.inactiveStationsInRect(viewport.expandedByFraction(0.15))) {
                    pins.add(s.toMapPin(kind = StationPinKind.EXTRA_CLOSED, isNearest = false))
                }
            }

            val lineSegments = if (settings.showLinePolylines) {
                stationDatabaseHolder.withReadLockSuspend { dao ->
                    val lines = dao.getAllLines().associateBy { it.lineId }
                    dao.getPolylinesInBounds(
                        minLat = viewport.minLat,
                        maxLat = viewport.maxLat,
                        minLng = viewport.minLng,
                        maxLng = viewport.maxLng,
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
                when (val vr = VoronoiGenerator.generate(viewport, grid, nearby.map { it.station })) {
                    is VoronoiResult.Success -> voronoiCells = vr.cells
                    is VoronoiResult.ZoomOutSuppressed -> suppressedReason = vr.reason
                }
            }

            val styleUrl = if (isDark) settings.darkStyleUrl else settings.lightStyleUrl
            val payload = MapOverlayPayload(
                isDarkTheme = isDark,
                styleUrl = styleUrl,
                camera = camera,
                userLocation = tracking.lastFix?.let { GeoPoint(it.lat, it.lng) },
                nearestStationId = nearestId,
                pins = pins,
                lineSegments = lineSegments,
                voronoiCells = voronoiCells,
                trackPoints = trackPts,
                showLinePolylines = settings.showLinePolylines,
                showVoronoi = settings.showVoronoi,
                showRadarCircles = settings.showRadarCircles,
            )
            Triple(payload, nearby, suppressedReason)
        }

        _uiState.update {
            it.copy(
                tracking = tracking,
                settings = settings,
                camera = camera,
                mapPayload = computed.first,
                nearbyStations = computed.second,
                voronoiSuppressedReason = computed.third,
                showingTrackPoints = trackPts.isNotEmpty(),
                availableEngines = renderersByEngine.keys.sorted(),
            )
        }
    }

    private fun estimateViewport(camera: MapCameraState): BoundingBox {
        val spanDeg = (180.0 / 2.0.pow(camera.zoom.coerceIn(3.0, 20.0))).coerceIn(0.01, 6.0)
        return BoundingBox(
            minLat = camera.lat - spanDeg * 0.6,
            maxLat = camera.lat + spanDeg * 0.6,
            minLng = camera.lng - spanDeg * 0.6,
            maxLng = camera.lng + spanDeg * 0.6,
        )
    }

    private data class Quint<A, B, C, D, E>(val a: A, val b: B, val c: C, val d: D, val e: E)
}
