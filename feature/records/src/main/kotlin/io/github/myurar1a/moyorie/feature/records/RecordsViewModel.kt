package io.github.myurar1a.moyorie.feature.records

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.myurar1a.moyorie.core.database.backup.BackupManager
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.CsvColumnMapping
import io.github.myurar1a.moyorie.core.database.backup.CsvImportPlan
import io.github.myurar1a.moyorie.core.database.backup.CsvPreview
import io.github.myurar1a.moyorie.core.database.backup.CsvResolutionResult
import io.github.myurar1a.moyorie.core.database.backup.CsvStationImporter
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.database.user.TrackLogMaintenanceManager
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.engine.StationSearchResult
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.Line
import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationLine
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

enum class RecordsTab(val index: Int, val label: String) {
    ACCESS_HISTORY(0, "アクセス履歴"),
    TRACK_LOGS(1, "移動記録"),
    ACHIEVEMENT(2, "達成率"),
    SEARCH_AND_MANAGE(3, "検索・管理"),
}

data class TrackSessionSummary(
    val sessionId: String,
    val startAtMs: Long,
    val endAtMs: Long,
    val pointCount: Int,
    val estimatedDistanceMeters: Double,
)

data class RecordsUiState(
    val defaultTab: RecordsTab = RecordsTab.ACCESS_HISTORY,
    val accessHistory: List<StationAccessEntity> = emptyList(),
    val trackSessions: List<TrackSessionSummary> = emptyList(),
    val summary: AchievementSummary = AchievementSummary(0, 0, 0, 0, emptyList(), emptyList()),
    val searchQuery: String = "",
    val searchResults: List<StationSearchResult> = emptyList(),
    val accessedStationIds: Set<String> = emptySet(),
    val targetStationIds: Set<String> = emptySet(),
    val trackPointCount: Int = 0,
    val trackEstimatedBytes: Long = 0L,
    val isVacuumRunning: Boolean = false,
    val csvPreview: CsvPreview? = null,
    val csvPlan: CsvImportPlan? = null,
    val pendingCsvBytes: ByteArray? = null,
    val message: String? = null,
)

@HiltViewModel
class RecordsViewModel @Inject constructor(
    private val stationDatabaseHolder: StationDatabaseHolder,
    private val userDao: UserDao,
    private val trackLogMaintenanceManager: TrackLogMaintenanceManager,
    private val backupManager: BackupManager,
    private val csvStationImporter: CsvStationImporter,
    private val trackingStateHolder: TrackingStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecordsUiState())
    val uiState: StateFlow<RecordsUiState> = _uiState.asStateFlow()

    private var cachedStations: List<Station> = emptyList()
    private var cachedLineTargetsByStationId: Map<String, List<LineSearchTarget>> = emptyMap()

    init {
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                reloadAll()
            }
        }
    }

    fun reloadAll() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val (stations, lines, sl) = stationDatabaseHolder.withReadLockSuspend { dao ->
                    Triple(
                        dao.getAllStations().map { it.toDomain() },
                        dao.getAllLines().map { it.toDomain() },
                        dao.getAllStationLines().map { it.toDomain() },
                    )
                }
                val activeAccesses = userDao.getAllActiveAccesses()
                val accessed = activeAccesses.map { it.stationId }.toSet()
                val targets = userDao.getAllActiveTargets().filter { it.alertEnabled == 1 }.map { it.stationId }.toSet()
                val allPoints = userDao.getAllTrackPoints()
                val sessions = allPoints
                    .groupBy { it.sessionId }
                    .map { (sid, pts) ->
                        val sorted = pts.sortedBy { it.recordedAt }
                        var dist = 0.0
                        for (i in 1 until sorted.size) {
                            dist += SimpleApproxDistanceCalculator.distanceMeters(
                                sorted[i - 1].lat,
                                sorted[i - 1].lng,
                                sorted[i].lat,
                                sorted[i].lng,
                            )
                        }
                        TrackSessionSummary(
                            sessionId = sid,
                            startAtMs = sorted.first().recordedAt,
                            endAtMs = sorted.last().recordedAt,
                            pointCount = sorted.size,
                            estimatedDistanceMeters = dist,
                        )
                    }
                    .sortedByDescending { it.endAtMs }

                val trackCount = allPoints.size
                val trackBytes = trackLogMaintenanceManager.estimateUsedBytes()
                val summary = AchievementCalculator.compute(stations, lines, sl, accessed)
                val lineById = lines.associateBy { it.lineId }
                val lineMap = sl.groupBy { it.stationId }.mapValues { (_, list) ->
                    list.mapNotNull { entry ->
                        lineById[entry.lineId]?.let { ln -> LineSearchTarget(ln.lineId, ln.name, ln.nameKana) }
                    }
                }
                LoadedRecords(stations, lineMap, activeAccesses, sessions, accessed, targets, trackCount, trackBytes, summary)
            }
            cachedStations = loaded.stations
            cachedLineTargetsByStationId = loaded.lineMap
            _uiState.update {
                it.copy(
                    accessHistory = loaded.accessHistory,
                    trackSessions = loaded.trackSessions,
                    summary = loaded.summary,
                    accessedStationIds = loaded.accessed,
                    targetStationIds = loaded.targets,
                    trackPointCount = loaded.trackCount,
                    trackEstimatedBytes = loaded.trackBytes,
                )
            }
            if (_uiState.value.searchQuery.isNotBlank()) {
                updateSearchQuery(_uiState.value.searchQuery)
            }
        }
    }

    fun updateSearchQuery(query: String) {
        val fix = trackingStateHolder.snapshot.value.lastFix
        val results = StationSearchNormalizer.search(
            query = query,
            stations = cachedStations,
            stationLinesByStationId = cachedLineTargetsByStationId,
            currentLat = fix?.lat,
            currentLng = fix?.lng,
        ).take(60)
        _uiState.update { it.copy(searchQuery = query, searchResults = results) }
    }

    fun deleteAccess(stationId: String) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                userDao.softDeleteAccess(stationId, System.currentTimeMillis())
            }
            reloadAll()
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
            reloadAll()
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
            reloadAll()
        }
    }

    fun loadTrackPointsForSession(sessionId: String?, onLoaded: (List<GeoPoint>) -> Unit) {
        viewModelScope.launch {
            val pts = withContext(Dispatchers.IO) {
                val rows = if (sessionId != null) {
                    userDao.getTrackPointsForSession(sessionId)
                } else {
                    userDao.getAllTrackPoints()
                }
                rows.map { GeoPoint(it.lat, it.lng) }
            }
            onLoaded(pts)
        }
    }

    fun deleteTrackSession(sessionId: String) {
        viewModelScope.launch {
            val deleted = withContext(Dispatchers.IO) {
                userDao.deleteTrackSession(sessionId)
            }
            _uiState.update { it.copy(message = "移動セッションを削除しました（${deleted}点）") }
            reloadAll()
        }
    }

    fun deleteAllTrackPoints() {
        viewModelScope.launch {
            _uiState.update { it.copy(isVacuumRunning = true, message = null) }
            val result = withContext(Dispatchers.IO) {
                trackLogMaintenanceManager.deleteAllManually(System.currentTimeMillis())
            }
            _uiState.update {
                it.copy(
                    isVacuumRunning = false,
                    message = "移動記録を ${result.deletedRows} 件削除しました",
                )
            }
            reloadAll()
        }
    }

    fun exportBackupJson(onExported: (String) -> Unit) {
        viewModelScope.launch {
            val raw = withContext(Dispatchers.IO) {
                val ver = stationDatabaseHolder.withReadLockSuspend { it.getMetadata()?.versionTag } ?: "unknown"
                backupManager.exportJson(ver, System.currentTimeMillis())
            }
            onExported(raw)
            _uiState.update { it.copy(message = "バックアップ JSON を出力しました") }
        }
    }

    fun restoreBackupJson(rawJson: String, mode: BackupRestoreMode) {
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    backupManager.restoreJson(rawJson, mode, System.currentTimeMillis())
                }
            }.onSuccess {
                _uiState.update { it.copy(message = "バックアップを復元しました") }
                reloadAll()
            }.onFailure { err ->
                _uiState.update { it.copy(message = "復元失敗: ${err.message}") }
            }
        }
    }

    fun loadCsvBytes(bytes: ByteArray) {
        val preview = csvStationImporter.preview(bytes, maxRows = 5)
        _uiState.update {
            it.copy(
                pendingCsvBytes = bytes,
                csvPreview = preview,
                csvPlan = null,
                message = "文字コード判定: ${preview.charsetName}（先頭 ${preview.rows.size} 行プレビュー）",
            )
        }
    }

    fun runCsvDryRun(mapping: CsvColumnMapping) {
        val bytes = _uiState.value.pendingCsvBytes ?: return
        val plan = csvStationImporter.planImport(bytes, mapping, cachedStations, System.currentTimeMillis())
        _uiState.update { it.copy(csvPlan = plan) }
    }

    fun commitCsvPlan(extraResolved: List<CsvResolutionResult.Resolved> = emptyList()) {
        val plan = _uiState.value.csvPlan ?: return
        viewModelScope.launch {
            val all = plan.resolved + extraResolved
            withContext(Dispatchers.IO) {
                csvStationImporter.commitResolved(all, userDao, System.currentTimeMillis())
            }
            _uiState.update {
                it.copy(
                    csvPreview = null,
                    csvPlan = null,
                    pendingCsvBytes = null,
                    message = "CSVから ${all.size} 件のアクセス記録を取り込みました",
                )
            }
            reloadAll()
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private data class LoadedRecords(
        val stations: List<Station>,
        val lineMap: Map<String, List<LineSearchTarget>>,
        val accessHistory: List<StationAccessEntity>,
        val trackSessions: List<TrackSessionSummary>,
        val accessed: Set<String>,
        val targets: Set<String>,
        val trackCount: Int,
        val trackBytes: Long,
        val summary: AchievementSummary,
    )
}
