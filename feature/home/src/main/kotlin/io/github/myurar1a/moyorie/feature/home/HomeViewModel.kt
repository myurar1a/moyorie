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
import io.github.myurar1a.moyorie.core.engine.VoronoiProjection
import io.github.myurar1a.moyorie.core.map.MapCameraCommand
import io.github.myurar1a.moyorie.core.map.MapCameraLogic
import io.github.myurar1a.moyorie.core.map.MapCameraState
import io.github.myurar1a.moyorie.core.map.MapClusterSelection
import io.github.myurar1a.moyorie.core.map.MapLineSegment
import io.github.myurar1a.moyorie.core.map.MapOverlayPayload
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.map.MapStationPin
import io.github.myurar1a.moyorie.core.map.StationPinKind
import io.github.myurar1a.moyorie.core.map.VoronoiDiagramKind
import io.github.myurar1a.moyorie.core.location.LocationFix
import io.github.myurar1a.moyorie.core.location.LocationSource
import io.github.myurar1a.moyorie.core.map.UserLocationMarker
import io.github.myurar1a.moyorie.core.map.toMapPin
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.BoundingBox
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.NearbyStation
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationPinColorMode
import io.github.myurar1a.moyorie.core.model.TrackingState
import io.github.myurar1a.moyorie.core.model.VoronoiCell
import io.github.myurar1a.moyorie.core.model.classifyLineKind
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
    /**
     * Red/yellow/today classification for every accessed station
     * (absent = never accessed = red candidate). Estimated from
     * moyorie's own records; drives pin centre dots and badges.
     */
    val newStationStates: Map<String, NewStationState> = emptyMap(),
    val targetStationIds: Set<String> = emptySet(),
    // Local station search modal
    val searchQuery: String = "",
    val searchResults: List<StationSearchResult> = emptyList(),
    // Track overlay & engines
    val showingTrackPoints: Boolean = false,
    val availableEngines: List<MapEngine> = listOf(MapEngine.MAPLIBRE),
    val extraStationCount: Int = 0,
    // One-shot current location (design §4.5); display-only, never recorded.
    val oneShotFix: LocationFix? = null,
    val oneShotInProgress: Boolean = false,
    /** Minutes-old label when [oneShotFix] is a stale last-known fallback. */
    val oneShotStaleAgeMinutes: Int? = null,
    val oneShotError: String? = null,
    /**
     * True when attribute colour mode is selected but no station carries an
     * imported attribute yet; pins then fall back to access-state colours.
     */
    val attributeColorFallbackActive: Boolean = false,
    /** Whether any imported station carries an Ekimemo attribute. */
    val attributeDataAvailable: Boolean = false,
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
    private val locationSource: LocationSource,
    mapRenderers: Set<@JvmSuppressWildcards MapRenderer>,
) : ViewModel() {

    val renderersByEngine: Map<MapEngine, MapRenderer> = mapRenderers.associateBy { it.engine }

    private val _cameraState = MutableStateFlow(MapCameraState(followUser = false))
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
    private var oneShotJob: Job? = null
    private val mutationMutex = Mutex()
    private val auxMutex = Mutex()

    // Station-DB-derived caches, invalidated when the DB version changes.
    // Rebuilding the id map / line map / metadata query on every GPS fix was
    // the bulk of the refresh cost.
    @Volatile private var cachedGrid: StationSpatialGrid? = null
    @Volatile private var cachedAllById: Map<String, Station> = emptyMap()
    @Volatile private var cachedLineTargetsByStationId: Map<String, List<LineSearchTarget>>? = null
    @Volatile private var cachedLineInfoById: Map<String, LineInfo>? = null
    @Volatile private var cachedExtraStationCount: Int = 0
    @Volatile private var cachedAttributeDataAvailable: Boolean = false

    // Single-entry memoisation for the expensive payload groups. A GPS fix
    // refreshes nearest/nearby/user-dot, but pins, line segments and
    // Voronoi cells only change with their actual inputs (viewport,
    // access/target sets, selection, layer flags); recomputing them on
    // every fix was pure churn (see redraw investigation in the report).
    @Volatile private var pinsMemo: Pair<PinsMemoKey, List<MapStationPin>>? = null
    @Volatile private var linesMemo: Pair<LinesMemoKey, List<MapLineSegment>>? = null
    @Volatile private var voronoiMemo: Pair<VoronoiMemoKey, Triple<List<VoronoiCell>, List<VoronoiCell>, String?>>? = null

    init {
        // Single refresh pipeline: collectLatest cancels a superseded
        // computation instead of letting an older refresh finish after a
        // newer one and overwrite it (the old triggerRefresh launched
        // independent coroutines that raced the combine collector).
        viewModelScope.launch {
            // Camera state is deliberately NOT a refresh trigger: it changes
            // on every follow fix and camera idle, and the heavy payload
            // groups depend on the visible bounds (separate flow, gated by
            // boundsChanged), not on the camera target itself. The screen
            // merges the live camera into the payload, and refresh reads a
            // camera snapshot only for the pre-first-bounds estimate and
            // pin prioritisation centre.
            val primary = combine(
                trackingStateHolder.snapshot,
                appSettingsDataStore.settings,
                _isDarkTheme,
                combine(_trackOverlayPoints, _selectedStationId, _selectedClusterIds) { t, s, c -> Triple(t, s, c) },
            ) { tracking, settings, isDark, extra ->
                PrimaryInput(tracking, settings, isDark, extra.first, extra.second, extra.third)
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
                    camera = _cameraState.value,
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
            var previousTrackingState: TrackingState? = null
            trackingStateHolder.snapshot.collect { snapshot ->
                // Tracking start auto-enables follow (default ON); only a
                // user drag ends it afterwards.
                if (HomeMapLogic.shouldAutoFollowOnTrackingStart(
                        previousTrackingState,
                        snapshot.trackingState,
                    ) && !_cameraState.value.followUser
                ) {
                    val fix0 = snapshot.lastFix
                    val next = _cameraState.value.copy(
                        lat = fix0?.lat ?: _cameraState.value.lat,
                        lng = fix0?.lng ?: _cameraState.value.lng,
                        followUser = true,
                    )
                    _cameraState.value = next
                    _uiState.update { it.copy(camera = next) }
                }
                previousTrackingState = snapshot.trackingState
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
                pinsMemo = null
                linesMemo = null
                voronoiMemo = null
                triggerRefresh()
            }
        }
    }

    fun setDarkTheme(isDark: Boolean) {
        _isDarkTheme.value = isDark
    }

    /** Camera came to rest; preserves follow mode (only a user gesture ends it). */
    fun onCameraMoved(camera: MapCameraState, visibleBounds: BoundingBox?) {
        // While following, the renderer's report target is stale and
        // must not overwrite the follow target (see HomeMapLogic).
        val next = HomeMapLogic.mergeCameraReport(_cameraState.value, camera)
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

    /**
     * Live bearing from the renderer during a rotation gesture. Updates
     * only the camera state (compass button visibility/rotation); it must
     * not trigger a payload refresh.
     */
    fun onBearingChanged(bearing: Double) {
        val camera = _cameraState.value
        if (MapCameraLogic.bearingDifference(camera.bearing, bearing) <= MapCameraLogic.BEARING_EPSILON_DEG) {
            return
        }
        val next = camera.copy(bearing = bearing)
        _cameraState.value = next
        _uiState.update { it.copy(camera = next) }
    }

    /** Zoom +/- buttons: absolute command, follow mode preserved (design §4.3). */
    fun zoomBy(delta: Double) {
        val camera = _cameraState.value
        val zoom = HomeMapLogic.zoomAfter(camera.zoom, delta)
        if (zoom == camera.zoom) return
        issueCameraCommand(camera.copy(zoom = zoom))
    }

    /**
     * My Location button. While tracking, moves to the live fix and enables
     * follow mode. While paused/stopped, runs a one-shot location request
     * (design §4.5) that never touches tracking, recording, or
     * notifications; follow mode stays off. Permission must already be
     * granted by the caller (the activity runs the permission launcher).
     */
    fun onMyLocationClicked() {
        val snapshot = trackingStateHolder.snapshot.value
        val fix = snapshot.lastFix
        if (snapshot.trackingState == TrackingState.Running && fix != null &&
            _cameraState.value.followUser
        ) {
            // Already following: tapping again only recentres. It never
            // turns follow off (only a user drag does) and keeps the
            // current selection and bearing.
            issueCameraCommand(_cameraState.value.copy(lat = fix.lat, lng = fix.lng))
            return
        }
        clearStationSelection()
        if (snapshot.trackingState == TrackingState.Running && fix != null) {
            _uiState.update {
                it.copy(oneShotFix = null, oneShotStaleAgeMinutes = null, oneShotError = null)
            }
            issueCameraCommand(
                _cameraState.value.copy(lat = fix.lat, lng = fix.lng, bearing = 0.0, followUser = true),
            )
            return
        }
        if (oneShotJob?.isActive == true) return
        _uiState.update { it.copy(oneShotInProgress = true, oneShotError = null) }
        oneShotJob = viewModelScope.launch {
            try {
                val current = locationSource.getCurrentLocation(HomeMapLogic.ONE_SHOT_TIMEOUT_MS)
                if (current != null) {
                    applyOneShotFix(current, staleAgeMinutes = null)
                    return@launch
                }
                // Timed out / failed: a fresh-enough last-known fix may stand
                // in, clearly labelled; anything older must not move the map.
                val lastKnown = locationSource.getLastKnownLocation()
                val staleAge = lastKnown?.let {
                    HomeMapLogic.oneShotStaleAgeMinutes(it.timeMs, System.currentTimeMillis())
                }
                if (lastKnown != null && staleAge != null) {
                    applyOneShotFix(lastKnown, staleAgeMinutes = staleAge)
                } else {
                    _uiState.update {
                        it.copy(oneShotError = "現在地を取得できませんでした（位置情報の設定を確認してください）")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(oneShotError = "現在地を取得できませんでした: ${e.message}") }
            } finally {
                _uiState.update { it.copy(oneShotInProgress = false) }
            }
        }
    }

    private fun applyOneShotFix(fix: LocationFix, staleAgeMinutes: Int?) {
        _uiState.update {
            it.copy(oneShotFix = fix, oneShotStaleAgeMinutes = staleAgeMinutes, oneShotError = null)
        }
        issueCameraCommand(
            _cameraState.value.copy(lat = fix.lat, lng = fix.lng, followUser = false),
        )
        // The accuracy circle comes from the payload's userLocation; refresh
        // so it appears even though no tracking fix arrived.
        triggerRefresh()
    }

    fun dismissOneShot() {
        _uiState.update {
            it.copy(oneShotFix = null, oneShotStaleAgeMinutes = null, oneShotError = null)
        }
        triggerRefresh()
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

    /** Dual Voronoi boundary toggles (game-spec / real-distance). */
    fun setVoronoiShowGameSpec(show: Boolean) {
        updateSettingsOptimistically({ it.copy(voronoiShowGameSpec = show, showVoronoi = show || it.voronoiShowRealDistance) })
    }

    fun setVoronoiShowRealDistance(show: Boolean) {
        updateSettingsOptimistically({ it.copy(voronoiShowRealDistance = show, showVoronoi = show || it.voronoiShowGameSpec) })
    }

    fun setVoronoiGameColor(colorHex: String) {
        updateSettingsOptimistically({ it.copy(voronoiGameColorHex = colorHex) })
    }

    fun setVoronoiRealColor(colorHex: String) {
        updateSettingsOptimistically({ it.copy(voronoiRealColorHex = colorHex) })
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

    fun setStationPinColorMode(mode: StationPinColorMode) {
        updateSettingsOptimistically({ it.copy(stationPinColorMode = mode) })
    }

    fun setStationPinAttrAccessOutlineEnabled(enabled: Boolean) {
        updateSettingsOptimistically({ it.copy(stationPinAttrAccessOutlineEnabled = enabled) })
    }

    fun setVoronoiAccessedFillEnabled(enabled: Boolean) {
        updateSettingsOptimistically({ it.copy(voronoiAccessedFillEnabled = enabled) })
    }

    fun setVoronoiAccessedFillColor(colorHex: String, opacityPercent: Int) {
        updateSettingsOptimistically({
            it.copy(
                voronoiAccessedFillColorHex = colorHex,
                voronoiAccessedFillOpacityPercent = opacityPercent.coerceIn(0, 100),
            )
        })
    }

    fun setZoomButtonsVisible(visible: Boolean) {
        updateSettingsOptimistically({ it.copy(zoomButtonsVisible = visible) })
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

    /**
     * Manual "アクセスを記録" action, separate from the toggle/delete
     * path: always records (upserts) an access for [station] now, even
     * if one already exists (refreshing last-accessed). Deletion stays
     * on [toggleManualAccess] behind its confirmation dialog. Uses the
     * existing UserDao.upsertAccess API; no dedicated manual-record API
     * exists yet (integration point if the DB layer adds one, e.g. to
     * preserve count semantics differently).
     */
    fun recordManualAccess(station: Station) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    val now = System.currentTimeMillis()
                    withContext(Dispatchers.IO) {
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
                val info = lines.associate {
                    it.lineId to LineInfo(
                        colorHex = it.colorHex,
                        isExtra = it.isEkimemoActive == 0,
                        name = it.name,
                        companyName = it.companyName,
                    )
                }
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
                // Attribute colour mode falls back to access-state colours
                // until an attribute-bearing station DB is imported.
                cachedAttributeDataAvailable = grid.activeStations.any { it.ekimemoAttr != null }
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

            // Display distance is always the real (geodesic) distance,
            // even in game-spec judgment mode.
            val selectedDistFromGps = if (selectedStation != null && realGpsFix != null) {
                DistanceCalculators.geodesic.distanceMeters(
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
            val nowMs = System.currentTimeMillis()
            val newStationStates = HomeMapLogic.classifyAccesses(
                accesses.map {
                    it.stationId to AccessFacts(it.firstAccessedAt, it.lastAccessedAt)
                },
                nowMs,
            )
            // Designated state = an active target row exists, regardless of
            // alertEnabled (see HomeMapLogic / toggle behaviour).
            val targetIds = userDao.getAllActiveTargets().map { it.stationId }.toSet()
            val showExtra = input.settings.showExtraClosedStations && input.settings.includeExtraDataset

            val pinsKey = PinsMemoKey(
                gridIdentity = System.identityHashCode(grid),
                bounds = expandedForPolys,
                accessedIds = accessedIds,
                targetIds = targetIds,
                accessesFingerprint = accesses.hashCode(),
                // Dots/badges roll over at midnight and month start even
                // when no access data changed.
                classificationDateKey = HomeMapLogic.classificationDateKey(nowMs),
                newStationStatesFingerprint = newStationStates.hashCode(),
                nearestStationId = realNearestId,
                selectedStationId = selectedStation?.stationId,
                showArchived = input.settings.showArchivedAccessedStations,
                showExtra = showExtra,
            )
            val pins = pinsMemo?.takeIf { it.first == pinsKey }?.second ?: run {
                val built = ArrayList<MapStationPin>()
                for (station in grid.activeStationsInRect(expandedForPolys)) {
                    val isAccessed = station.stationId in accessedIds
                    val isDesignated = station.stationId in targetIds
                    val kind = when {
                        isDesignated -> StationPinKind.TARGET
                        isAccessed -> StationPinKind.ACCESSED
                        else -> StationPinKind.UNACCESSED
                    }
                    built.add(
                        station.toMapPin(
                            kind = kind,
                            isNearest = station.stationId == realNearestId,
                            isSelected = station.stationId == selectedStation?.stationId,
                            isAccessed = isAccessed,
                            isDesignated = isDesignated,
                            newStationState = HomeMapLogic.newStationStateFor(
                                newStationStates, station.stationId,
                            ),
                        ),
                    )
                }
                if (input.settings.showArchivedAccessedStations) {
                    for (acc in accesses) {
                        if (HomeMapLogic.isArchivedAccessed(acc.stationId, allById.keys) &&
                            expandedForPolys.contains(acc.latSnapshot, acc.lngSnapshot)
                        ) {
                            built.add(
                                MapStationPin(
                                    stationId = acc.stationId,
                                    name = acc.stationNameSnapshot,
                                    primaryLineName = acc.lineNameSnapshot,
                                    lat = acc.latSnapshot,
                                    lng = acc.lngSnapshot,
                                    kind = StationPinKind.ARCHIVED_ACCESSED,
                                    isSelected = acc.stationId == selectedStation?.stationId,
                                    isAccessed = true,
                                ),
                            )
                        }
                    }
                }
                if (showExtra) {
                    for (station in grid.inactiveStationsInRect(expandedForPolys)) {
                        built.add(
                            station.toMapPin(
                                kind = StationPinKind.EXTRA_CLOSED,
                                isNearest = false,
                                isSelected = station.stationId == selectedStation?.stationId,
                                isAccessed = station.stationId in accessedIds,
                                isDesignated = station.stationId in targetIds,
                                newStationState = HomeMapLogic.newStationStateFor(
                                    newStationStates, station.stationId,
                                ),
                            ),
                        )
                    }
                }
                // Prioritisation centre is part of the memoised result; the
                // bounds in the key already bound how stale the centre can be.
                val prioritized = HomeMapLogic.prioritizePins(built, input.camera.lat, input.camera.lng)
                pinsMemo = pinsKey to prioritized
                prioritized
            }

            ensureAuxLoaded()
            val lineInfoById = cachedLineInfoById.orEmpty()
            val linesKey = LinesMemoKey(
                bounds = expandedForPolys,
                showExtra = showExtra,
                lineInfoIdentity = System.identityHashCode(lineInfoById),
            )
            val lineSegments = if (!input.settings.showLinePolylines) {
                emptyList()
            } else {
                linesMemo?.takeIf { it.first == linesKey }?.second ?: run {
                    val built = stationDatabaseHolder.withReadLockSuspend { dao ->
                        dao.getPolylinesInBounds(
                            minLat = expandedForPolys.minLat,
                            maxLat = expandedForPolys.maxLat,
                            minLng = expandedForPolys.minLng,
                            maxLng = expandedForPolys.maxLng,
                        ).mapNotNull { poly ->
                            val info = lineInfoById[poly.lineId] ?: return@mapNotNull null
                            if (info.isExtra && !showExtra) return@mapNotNull null
                            MapLineSegment(
                                lineId = poly.lineId,
                                encodedCoords = poly.encodedCoords,
                                colorHex = info.colorHex,
                                isExtra = info.isExtra,
                                lineKind = classifyLineKind(info.name, info.companyName),
                            )
                        }
                    }
                    linesMemo = linesKey to built
                    built
                }
            }

            // Dual Voronoi: game-spec and real-distance diagrams, each
            // generated when its boundary toggle is on; the judgment
            // side is also generated for the accessed fill. Emphasis /
            // fill apply to the judgment side only (renderer side).
            val judgmentProjection =
                VoronoiProjection.judgmentForMode(input.settings.distanceMode)
            val includeGameCells = input.settings.voronoiShowGameSpec ||
                (input.settings.voronoiAccessedFillEnabled &&
                    judgmentProjection == VoronoiProjection.GAME_SPEC)
            val includeRealCells = input.settings.voronoiShowRealDistance ||
                (input.settings.voronoiAccessedFillEnabled &&
                    judgmentProjection == VoronoiProjection.REAL_DISTANCE)
            var voronoiGameCells: List<VoronoiCell> = emptyList()
            var voronoiRealCells: List<VoronoiCell> = emptyList()
            var suppressedReason: String? = null
            if (includeGameCells || includeRealCells) {
                val extraSeedIds = buildList {
                    addAll(nearby.map { it.station.stationId })
                    selectedStation?.let { add(it.stationId) }
                }
                val voronoiKey = VoronoiMemoKey(
                    gridIdentity = System.identityHashCode(grid),
                    viewport = viewport,
                    extraSeedIds = extraSeedIds,
                    includeGameSpec = includeGameCells,
                    includeRealDistance = includeRealCells,
                )
                val memoised = voronoiMemo?.takeIf { it.first == voronoiKey }?.second
                if (memoised != null) {
                    voronoiGameCells = memoised.first
                    voronoiRealCells = memoised.second
                    suppressedReason = memoised.third
                } else {
                    val extraSeeds = buildList {
                        addAll(nearby.map { it.station })
                        selectedStation?.let(::add)
                    }
                    val dual = VoronoiGenerator.generateDual(
                        viewport = viewport,
                        grid = grid,
                        extraSeedStations = extraSeeds,
                        includeGameSpec = includeGameCells,
                        includeRealDistance = includeRealCells,
                    )
                    when (val vr = dual.gameSpec) {
                        is VoronoiResult.Success -> voronoiGameCells = vr.cells
                        is VoronoiResult.ZoomOutSuppressed -> suppressedReason = vr.reason
                        null -> Unit
                    }
                    when (val vr = dual.realDistance) {
                        is VoronoiResult.Success -> voronoiRealCells = vr.cells
                        is VoronoiResult.ZoomOutSuppressed ->
                            if (suppressedReason == null) suppressedReason = vr.reason
                        null -> Unit
                    }
                    voronoiMemo = voronoiKey to
                        Triple(voronoiGameCells, voronoiRealCells, suppressedReason)
                }
            }

            val attributeFallback = input.settings.stationPinColorMode == StationPinColorMode.EKIMEMO_ATTR &&
                !cachedAttributeDataAvailable
            val effectivePinColorMode = if (attributeFallback) {
                StationPinColorMode.ACCESS_STATE
            } else {
                input.settings.stationPinColorMode
            }
            // One-shot fix only fills the user marker while not tracking;
            // it never feeds nearest/nearby/recording decisions above.
            val markerFix = realGpsFix ?: _uiState.value.oneShotFix

            // Map theme is independent of the app theme (UX round 4):
            // style URL, rail colours and Google scheme follow it.
            val mapDark = input.settings.mapThemeMode.isDark(input.isDark)
            val styleUrl = if (mapDark) input.settings.darkStyleUrl else input.settings.lightStyleUrl
            val payload = MapOverlayPayload(
                isDarkTheme = mapDark,
                styleUrl = styleUrl,
                styleRetrySequence = input.styleRetrySequence,
                camera = input.camera,
                cameraCommand = input.cameraCommand,
                userLocation = markerFix?.let { UserLocationMarker(GeoPoint(it.lat, it.lng), it.accuracyMeters) },
                nearestStationId = realNearestId,
                selectedStationId = selectedStation?.stationId,
                pins = pins,
                lineSegments = lineSegments,
                voronoiGameCells = voronoiGameCells,
                voronoiRealCells = voronoiRealCells,
                voronoiShowGameSpec = input.settings.voronoiShowGameSpec,
                voronoiShowRealDistance = input.settings.voronoiShowRealDistance,
                voronoiGameColorHex = input.settings.voronoiGameColorHex,
                voronoiRealColorHex = input.settings.voronoiRealColorHex,
                voronoiJudgmentKind = when (judgmentProjection) {
                    VoronoiProjection.GAME_SPEC -> VoronoiDiagramKind.GAME_SPEC
                    VoronoiProjection.REAL_DISTANCE -> VoronoiDiagramKind.REAL_DISTANCE
                },
                trackPoints = input.trackPts,
                showLinePolylines = input.settings.showLinePolylines,
                // Legacy single-boundary flag kept in sync with the dual
                // toggles. Per-pin new-station state has no payload field
                // yet; newStationStates is distributed via HomeUiState.
                showVoronoi = input.settings.voronoiShowGameSpec ||
                    input.settings.voronoiShowRealDistance,
                showDistanceCircles = input.settings.showRadarCircles,
                distanceCircleIntervalMeters = input.settings.distanceCircleIntervalMeters,
                distanceCircleCount = input.settings.distanceCircleCount,
                pinColorMode = effectivePinColorMode,
                stationPinAttrAccessOutlineEnabled = input.settings.stationPinAttrAccessOutlineEnabled,
                voronoiAccessedFillEnabled = input.settings.voronoiAccessedFillEnabled,
                voronoiAccessedFillColorHex = input.settings.voronoiAccessedFillColorHex,
                voronoiAccessedFillOpacity = input.settings.voronoiAccessedFillOpacityPercent.coerceIn(0, 100) / 100f,
                accessedStationIds = if (input.settings.voronoiAccessedFillEnabled) accessedIds else emptySet(),
            )
            ComputedHome(
                payload = payload,
                nearby = nearby,
                suppressedReason = suppressedReason,
                selectedStation = selectedStation,
                selectedDist = selectedDistFromGps,
                clusterStations = clusterStations,
                accessedIds = accessedIds,
                newStationStates = newStationStates,
                targetIds = targetIds,
                extraCount = cachedExtraStationCount,
                attributeFallback = attributeFallback,
                attributeDataAvailable = cachedAttributeDataAvailable,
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
                newStationStates = computed.newStationStates,
                targetStationIds = computed.targetIds,
                showingTrackPoints = input.trackPts.isNotEmpty(),
                availableEngines = renderersByEngine.keys.sorted(),
                extraStationCount = computed.extraCount,
                attributeColorFallbackActive = computed.attributeFallback,
                attributeDataAvailable = computed.attributeDataAvailable,
                // A live tracking fix supersedes the one-shot marker/chip.
                oneShotFix = if (input.tracking.trackingState == TrackingState.Running) null else it.oneShotFix,
                oneShotStaleAgeMinutes = if (input.tracking.trackingState == TrackingState.Running) {
                    null
                } else {
                    it.oneShotStaleAgeMinutes
                },
            )
        }
    }

    private data class PrimaryInput(
        val tracking: TrackingUiSnapshot,
        val settings: AppSettings,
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
        val newStationStates: Map<String, NewStationState>,
        val targetIds: Set<String>,
        val extraCount: Int,
        val attributeFallback: Boolean,
        val attributeDataAvailable: Boolean,
    )

    private data class LineInfo(
        val colorHex: String?,
        val isExtra: Boolean,
        val name: String,
        val companyName: String?,
    )

    private data class PinsMemoKey(
        val gridIdentity: Int,
        val bounds: BoundingBox,
        val accessedIds: Set<String>,
        val targetIds: Set<String>,
        val accessesFingerprint: Int,
        val classificationDateKey: String,
        val newStationStatesFingerprint: Int,
        val nearestStationId: String?,
        val selectedStationId: String?,
        val showArchived: Boolean,
        val showExtra: Boolean,
    )

    private data class LinesMemoKey(
        val bounds: BoundingBox,
        val showExtra: Boolean,
        val lineInfoIdentity: Int,
    )

    private data class VoronoiMemoKey(
        val gridIdentity: Int,
        val viewport: BoundingBox,
        val extraSeedIds: List<String>,
        val includeGameSpec: Boolean,
        val includeRealDistance: Boolean,
    )
}
