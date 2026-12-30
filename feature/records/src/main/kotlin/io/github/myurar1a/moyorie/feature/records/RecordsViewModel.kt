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
import io.github.myurar1a.moyorie.core.database.user.MonthlyAccessSummary
import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.database.user.TrackLogMaintenanceManager
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import io.github.myurar1a.moyorie.core.engine.SimpleApproxDistanceCalculator
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.engine.StationSearchResult
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.GeoPoint
import io.github.myurar1a.moyorie.core.model.Line
import io.github.myurar1a.moyorie.core.model.LineSearchTarget
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationLine
import io.github.myurar1a.moyorie.feature.tracking.TrackingStateHolder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
    /** Red/yellow/today badge per station_id, estimated from moyorie records. */
    val accessBadges: Map<String, String> = emptyMap(),
    val monthlySummary: MonthlyAccessSummary? = null,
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
    val isCsvBusy: Boolean = false,
    /** Restore staged from a picked file, awaiting explicit confirmation. */
    val pendingRestoreMode: BackupRestoreMode? = null,
    val isRestoring: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class RecordsViewModel @Inject constructor(
    private val stationDatabaseHolder: StationDatabaseHolder,
    private val userDao: UserDao,
    private val userDatabase: UserDatabase,
    private val trackLogMaintenanceManager: TrackLogMaintenanceManager,
    private val backupManager: BackupManager,
    private val csvStationImporter: CsvStationImporter,
    private val trackingStateHolder: TrackingStateHolder,
) : ViewModel() {

    private val _uiState = MutableStateFlow(RecordsUiState())
    val uiState: StateFlow<RecordsUiState> = _uiState.asStateFlow()

    @Volatile private var cachedStations: List<Station> = emptyList()
    private var cachedLines: List<Line> = emptyList()
    private var cachedStationLines: List<StationLine> = emptyList()
    @Volatile private var cachedLineTargetsByStationId: Map<String, List<LineSearchTarget>> = emptyMap()
    private var catalogLoadedForVersion: Long = Long.MIN_VALUE

    private var reloadJob: Job? = null
    private var searchJob: Job? = null
    private var trackLoadJob: Job? = null
    private val mutationMutex = Mutex()

    // Held in the ViewModel (survives rotation, unlike composition state)
    // so picking a destination file after rotating does not lose the export.
    private var pendingExportJson: String? = null
    private var stagedRestoreJson: String? = null

    init {
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                reloadAll()
            }
        }
    }

    fun reloadAll() {
        // Cancel a superseded reload so an older, slower load cannot
        // overwrite newer state (tab taps + DB-version events + mutations
        // all funnel through here).
        reloadJob?.cancel()
        reloadJob = viewModelScope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) {
                    // Station catalog only changes on DB swap; reloading all
                    // stations/lines/station-lines after every toggle/delete
                    // was the main cost of this screen.
                    val version = stationDatabaseHolder.stationDataVersion.value
                    if (catalogLoadedForVersion != version || cachedStations.isEmpty()) {
                        val (stations, lines, sl) = stationDatabaseHolder.withReadLockSuspend { dao ->
                            Triple(
                                dao.getAllStations().map { it.toDomain() },
                                dao.getAllLines().map { it.toDomain() },
                                dao.getAllStationLines().map { it.toDomain() },
                            )
                        }
                        cachedStations = stations
                        cachedLines = lines
                        cachedStationLines = sl
                        val lineById = lines.associateBy { it.lineId }
                        cachedLineTargetsByStationId = sl.groupBy { it.stationId }.mapValues { (_, list) ->
                            list.mapNotNull { entry ->
                                lineById[entry.lineId]?.let { ln -> LineSearchTarget(ln.lineId, ln.name, ln.nameKana, nameFormal = ln.nameFormal) }
                            }
                        }
                        catalogLoadedForVersion = version
                    }
                    val activeAccesses = userDao.getAllActiveAccesses()
                    val accessed = activeAccesses.map { it.stationId }.toSet()
                    // Designated state = active target row exists, regardless
                    // of alertEnabled, matching the toggle action.
                    val targets = userDao.getAllActiveTargets().map { it.stationId }.toSet()
                    // NOTE: session summaries still need every track point
                    // because UserDao exposes no aggregate query; that is a
                    // core/database change (see quality memo). The DAO
                    // returns rows ordered by recorded_at, so grouping
                    // preserves per-session order without re-sorting.
                    val allPoints = userDao.getAllTrackPoints()
                    val sessions = allPoints
                        .groupBy { it.sessionId }
                        .map { (sid, pts) ->
                            var dist = 0.0
                            for (i in 1 until pts.size) {
                                dist += SimpleApproxDistanceCalculator.distanceMeters(
                                    pts[i - 1].lat,
                                    pts[i - 1].lng,
                                    pts[i].lat,
                                    pts[i].lng,
                                )
                            }
                            TrackSessionSummary(
                                sessionId = sid,
                                startAtMs = pts.first().recordedAt,
                                endAtMs = pts.last().recordedAt,
                                pointCount = pts.size,
                                estimatedDistanceMeters = dist,
                            )
                        }
                        .sortedByDescending { it.endAtMs }

                    val trackCount = allPoints.size
                    val trackBytes = trackLogMaintenanceManager.estimateUsedBytes()
                    val summary = AchievementCalculator.compute(cachedStations, cachedLines, cachedStationLines, accessed)
                    val nowMs = System.currentTimeMillis()
                    val monthlySummary = userDao.getMonthlyAccessSummary(nowMs)
                    val monthFirstByStation = userDao
                        .getActiveAccessMonths(NewStationClassifier.yearMonthKey(nowMs))
                        .associate { it.stationId to it.firstAccessedAt }
                    val badges = activeAccesses.associate {
                        it.stationId to NewStationBadges.badgeLabel(it, monthFirstByStation[it.stationId], nowMs)
                    }
                    LoadedRecords(
                        activeAccesses, sessions, accessed, targets, trackCount, trackBytes, summary,
                        badges, monthlySummary,
                    )
                }
                _uiState.update {
                    it.copy(
                        accessHistory = loaded.accessHistory,
                        accessBadges = loaded.accessBadges,
                        monthlySummary = loaded.monthlySummary,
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "記録の読み込みに失敗しました: ${e.message}") }
            }
        }
    }

    fun updateSearchQuery(query: String) {
        // Reflect typed text synchronously (the field is controlled by this
        // state) and run the ~9,400-station search off the main thread;
        // previously it ran synchronously on every keystroke.
        _uiState.update { it.copy(searchQuery = query) }
        searchJob?.cancel()
        if (query.isBlank()) {
            _uiState.update { it.copy(searchResults = emptyList()) }
            return
        }
        val stations = cachedStations
        val lineTargets = cachedLineTargetsByStationId
        val fix = trackingStateHolder.snapshot.value.lastFix
        searchJob = viewModelScope.launch {
            try {
                val results = withContext(Dispatchers.Default) {
                    StationSearchNormalizer.search(
                        query = query,
                        stations = stations,
                        stationLinesByStationId = lineTargets,
                        currentLat = fix?.lat,
                        currentLng = fix?.lng,
                    ).take(60)
                }
                if (_uiState.value.searchQuery == query) {
                    _uiState.update { it.copy(searchResults = results) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (_uiState.value.searchQuery == query) {
                    _uiState.update { it.copy(searchResults = emptyList(), message = "検索に失敗しました: ${e.message}") }
                }
            }
        }
    }

    fun deleteAccess(stationId: String) {
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        userDao.softDeleteAccess(stationId, System.currentTimeMillis())
                    }
                }
                reloadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "削除に失敗しました: ${e.message}") }
            }
        }
    }

    fun toggleManualAccess(station: Station) {
        viewModelScope.launch {
            try {
                // Serialized so a double tap cannot read the same pre-state
                // twice and apply the toggle twice.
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
                reloadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "記録の更新に失敗しました: ${e.message}") }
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
                reloadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "指定駅の更新に失敗しました: ${e.message}") }
            }
        }
    }

    fun loadTrackPointsForSession(sessionId: String?, onLoaded: (List<GeoPoint>) -> Unit) {
        trackLoadJob?.cancel()
        trackLoadJob = viewModelScope.launch {
            try {
                val pts = withContext(Dispatchers.IO) {
                    val rows = if (sessionId != null) {
                        userDao.getTrackPointsForSession(sessionId)
                    } else {
                        userDao.getAllTrackPoints()
                    }
                    rows.map { GeoPoint(it.lat, it.lng) }
                }
                onLoaded(pts)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "移動記録の読み込みに失敗しました: ${e.message}") }
            }
        }
    }

    fun deleteTrackSession(sessionId: String) {
        viewModelScope.launch {
            try {
                val deleted = mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        userDao.deleteTrackSession(sessionId)
                    }
                }
                _uiState.update { it.copy(message = "移動セッションを削除しました（${deleted}点）") }
                reloadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "移動セッションの削除に失敗しました: ${e.message}") }
            }
        }
    }

    fun deleteAllTrackPoints() {
        if (_uiState.value.isVacuumRunning) return
        viewModelScope.launch {
            _uiState.update { it.copy(isVacuumRunning = true, message = null) }
            try {
                val result = mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        trackLogMaintenanceManager.deleteAllManually(System.currentTimeMillis())
                    }
                }
                _uiState.update {
                    it.copy(
                        isVacuumRunning = false,
                        message = "移動記録を ${result.deletedRows} 件削除しました",
                    )
                }
                reloadAll()
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isVacuumRunning = false) }
                throw e
            } catch (e: Exception) {
                // Previously an exception here left the modal progress
                // dialog on screen forever.
                _uiState.update {
                    it.copy(isVacuumRunning = false, message = "移動記録の削除に失敗しました: ${e.message}")
                }
            }
        }
    }

    fun exportBackupJson(onReady: () -> Unit) {
        viewModelScope.launch {
            try {
                val raw = withContext(Dispatchers.IO) {
                    val ver = stationDatabaseHolder.withReadLockSuspend { it.getMetadata()?.versionTag } ?: "unknown"
                    backupManager.exportJson(ver, System.currentTimeMillis())
                }
                pendingExportJson = raw
                onReady()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(message = "バックアップの作成に失敗しました: ${e.message}") }
            }
        }
    }

    /** Returns and clears the export payload prepared by [exportBackupJson]. */
    fun consumePendingExportJson(): String? {
        val raw = pendingExportJson
        pendingExportJson = null
        return raw
    }

    fun onExportWritten() {
        _uiState.update { it.copy(message = "バックアップ JSON を出力しました") }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(message = message) }
    }

    /**
     * Stages a picked backup file for explicit confirmation instead of
     * restoring immediately: the mode was chosen before the file picker, so
     * the user confirms mode + effect after seeing which file they picked.
     */
    fun stageRestoreBackupJson(rawJson: String, mode: BackupRestoreMode) {
        stagedRestoreJson = rawJson
        _uiState.update { it.copy(pendingRestoreMode = mode) }
    }

    fun cancelStagedRestore() {
        stagedRestoreJson = null
        _uiState.update { it.copy(pendingRestoreMode = null) }
    }

    fun confirmStagedRestore() {
        val raw = stagedRestoreJson ?: return
        val mode = _uiState.value.pendingRestoreMode ?: return
        if (_uiState.value.isRestoring) return
        stagedRestoreJson = null
        _uiState.update { it.copy(pendingRestoreMode = null, isRestoring = true) }
        viewModelScope.launch {
            try {
                mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        backupManager.restoreJson(raw, mode, System.currentTimeMillis())
                    }
                }
                _uiState.update { it.copy(isRestoring = false, message = "バックアップを復元しました") }
                reloadAll()
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isRestoring = false) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isRestoring = false, message = "復元失敗: ${e.message}") }
            }
        }
    }

    fun loadCsvBytes(bytes: ByteArray) {
        if (_uiState.value.isCsvBusy) return
        _uiState.update { it.copy(isCsvBusy = true) }
        viewModelScope.launch {
            try {
                // Decoding + parsing the whole file used to run on the main
                // thread in the picker callback path.
                val preview = withContext(Dispatchers.Default) {
                    csvStationImporter.preview(bytes, maxRows = 5)
                }
                _uiState.update {
                    it.copy(
                        isCsvBusy = false,
                        pendingCsvBytes = bytes,
                        csvPreview = preview,
                        csvPlan = null,
                        message = "文字コード判定: ${preview.charsetName}（先頭 ${preview.rows.size} 行プレビュー）",
                    )
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isCsvBusy = false) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isCsvBusy = false, message = "CSVの読み込みに失敗しました: ${e.message}") }
            }
        }
    }

    fun runCsvDryRun(mapping: CsvColumnMapping) {
        val bytes = _uiState.value.pendingCsvBytes ?: return
        if (_uiState.value.isCsvBusy) return
        _uiState.update { it.copy(isCsvBusy = true) }
        viewModelScope.launch {
            try {
                val stations = cachedStations
                val plan = withContext(Dispatchers.Default) {
                    csvStationImporter.planImport(bytes, mapping, stations, System.currentTimeMillis())
                }
                // Ignore the result if a different file was picked meanwhile.
                if (_uiState.value.pendingCsvBytes === bytes) {
                    _uiState.update { it.copy(isCsvBusy = false, csvPlan = plan) }
                } else {
                    _uiState.update { it.copy(isCsvBusy = false) }
                }
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isCsvBusy = false) }
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(isCsvBusy = false, message = "CSVの取り込み確認に失敗しました: ${e.message}") }
            }
        }
    }

    fun commitCsvPlan(extraResolved: List<CsvResolutionResult.Resolved> = emptyList()) {
        val plan = _uiState.value.csvPlan ?: return
        // Guard against double-tap committing the same plan twice; the plan
        // is consumed up front and only restored on failure.
        if (_uiState.value.isCsvBusy) return
        _uiState.update { it.copy(isCsvBusy = true, csvPlan = null) }
        viewModelScope.launch {
            try {
                val all = plan.resolved + extraResolved
                val result = mutationMutex.withLock {
                    withContext(Dispatchers.IO) {
                        csvStationImporter.commitResolved(all, userDatabase, System.currentTimeMillis())
                    }
                }
                _uiState.update {
                    it.copy(
                        isCsvBusy = false,
                        csvPreview = null,
                        csvPlan = null,
                        pendingCsvBytes = null,
                        message = "CSVから ${result.importedRowCount} 件のアクセス記録を取り込みました" +
                            "（赤新 ${result.redNewCount} 駅・黄新 ${result.yellowNewCount} 駅" +
                            "・今日新 ${result.todayNewCount} 駅・日時不明 ${result.unknownDateCount} 件）",
                    )
                }
                reloadAll()
            } catch (e: CancellationException) {
                _uiState.update { it.copy(isCsvBusy = false, csvPlan = plan) }
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isCsvBusy = false, csvPlan = plan, message = "CSVの取り込みに失敗しました: ${e.message}")
                }
            }
        }
    }

    fun clearMessage() {
        _uiState.update { it.copy(message = null) }
    }

    private data class LoadedRecords(
        val accessHistory: List<StationAccessEntity>,
        val trackSessions: List<TrackSessionSummary>,
        val accessed: Set<String>,
        val targets: Set<String>,
        val trackCount: Int,
        val trackBytes: Long,
        val summary: AchievementSummary,
        val accessBadges: Map<String, String>,
        val monthlySummary: MonthlyAccessSummary,
    )
}
