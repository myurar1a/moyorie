package io.github.myurar1a.moyorie.feature.settings

import android.content.Context
import android.provider.Settings
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.station.StationDatabase
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.database.user.UserDao
import io.github.myurar1a.moyorie.core.map.MapRenderer
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.DbMetadata
import io.github.myurar1a.moyorie.core.model.DistanceMode
import io.github.myurar1a.moyorie.core.model.MapEngine
import io.github.myurar1a.moyorie.core.model.MiniHudTapAction
import io.github.myurar1a.moyorie.core.model.ThemeMode
import io.github.myurar1a.moyorie.core.model.TtsTargetFilter
import io.github.myurar1a.moyorie.core.network.LatestCheckResult
import io.github.myurar1a.moyorie.core.network.StationDbEtlClient
import io.github.myurar1a.moyorie.core.privilege.PrivilegeExecutor
import io.github.myurar1a.moyorie.core.updater.AppUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val metadata: DbMetadata? = null,
    val archivedAccessedCount: Int = 0,
    val canDrawOverlays: Boolean = false,
    val availableEngines: List<MapEngine> = listOf(MapEngine.MAPLIBRE),
    val privilegeSupported: Boolean = false,
    val privilegeBackendName: String = "none",
    val updaterSupported: Boolean = false,
    val updaterChannelName: String = "store",
    val isUpdatingDb: Boolean = false,
    val dbStatusMessage: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val appSettingsDataStore: AppSettingsDataStore,
    private val stationDatabaseHolder: StationDatabaseHolder,
    private val userDao: UserDao,
    private val etlClient: StationDbEtlClient,
    private val privilegeExecutor: PrivilegeExecutor,
    private val appUpdater: AppUpdater,
    mapRenderers: Set<@JvmSuppressWildcards MapRenderer>,
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        SettingsUiState(
            availableEngines = mapRenderers.map { it.engine }.sorted(),
            privilegeSupported = privilegeExecutor.isSupported,
            privilegeBackendName = privilegeExecutor.backendName,
            updaterSupported = appUpdater.isSupported,
            updaterChannelName = appUpdater.channelName,
        ),
    )
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            appSettingsDataStore.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }
        viewModelScope.launch {
            stationDatabaseHolder.stationDataVersion.collect {
                refreshMetadataAndCounts()
            }
        }
    }

    fun refreshSystemState() {
        _uiState.update { it.copy(canDrawOverlays = Settings.canDrawOverlays(context)) }
        refreshMetadataAndCounts()
    }

    fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            appSettingsDataStore.update(transform)
        }
    }

    fun setDistanceMode(mode: DistanceMode) = updateSettings { it.copy(distanceMode = mode) }
    fun setThemeMode(mode: ThemeMode) = updateSettings { it.copy(themeMode = mode) }
    fun setMapEngine(engine: MapEngine) = updateSettings { it.copy(mapEngine = engine) }
    fun setTtsTargetFilter(filter: TtsTargetFilter) = updateSettings { it.copy(ttsTargetFilter = filter) }
    fun setMiniHudTapAction(action: MiniHudTapAction) = updateSettings { it.copy(miniHudTapAction = action) }

    fun addTargetAppPackage(pkg: String) {
        val trimmed = pkg.trim()
        if (trimmed.isEmpty()) return
        updateSettings { it.copy(targetAppPackages = it.targetAppPackages + trimmed) }
    }

    fun removeTargetAppPackage(pkg: String) {
        updateSettings { it.copy(targetAppPackages = it.targetAppPackages - pkg) }
    }

    /**
     * Online DB update using Plan B (`out/main/` authoritative, `extra == true` appended only when enabled).
     * Switching `includeExtra` from true -> false cleanly rebuilds from `out/main/json.zip`.
     */
    fun checkAndUpdateStationDb(forceIncludeExtra: Boolean? = null) {
        viewModelScope.launch {
            val targetExtra = forceIncludeExtra ?: _uiState.value.settings.includeExtraDataset
            _uiState.update { it.copy(isUpdatingDb = true, dbStatusMessage = "更新確認中...") }
            runCatching {
                withContext(Dispatchers.IO) {
                    val latest = etlClient.checkLatest(includeExtra = targetExtra)
                    val versionTag = when (latest) {
                        is LatestCheckResult.Available -> latest.mainVersionTag
                        LatestCheckResult.NotModified -> _uiState.value.metadata?.versionTag ?: "v20261225"
                    }
                    val staging = File(context.cacheDir, StationDatabase.STAGING_DB_NAME)
                    val built = etlClient.downloadAndBuildStagingDb(
                        context = context,
                        stagingFile = staging,
                        versionTag = versionTag,
                        includeExtra = targetExtra,
                        updatedAtMs = System.currentTimeMillis(),
                    )
                    stationDatabaseHolder.swapFromStaging(staging)
                    if (forceIncludeExtra != null) {
                        appSettingsDataStore.update { current ->
                            current.copy(
                                includeExtraDataset = targetExtra,
                                showExtraClosedStations = if (targetExtra) current.showExtraClosedStations else false,
                            )
                        }
                    }
                    built.metadata
                }
            }.onSuccess { meta ->
                _uiState.update {
                    it.copy(
                        isUpdatingDb = false,
                        metadata = meta.toDomain(),
                        dbStatusMessage = "更新完了: ${meta.versionTag}（駅 ${meta.stationCount} / 拡張 ${meta.extraStationCount}）",
                    )
                }
                refreshMetadataAndCounts()
            }.onFailure { err ->
                _uiState.update {
                    it.copy(isUpdatingDb = false, dbStatusMessage = "更新失敗: ${err.message}")
                }
            }
        }
    }

    fun clearDbMessage() {
        _uiState.update { it.copy(dbStatusMessage = null) }
    }

    private fun refreshMetadataAndCounts() {
        viewModelScope.launch {
            val (meta, archivedCount) = withContext(Dispatchers.IO) {
                val (m, allIds) = stationDatabaseHolder.withReadLockSuspend { dao ->
                    dao.getMetadata()?.toDomain() to dao.getAllStations().map { it.stationId }.toSet()
                }
                val accessed = userDao.getAllActiveAccesses()
                val archived = accessed.count { it.stationId !in allIds }
                m to archived
            }
            _uiState.update {
                it.copy(
                    metadata = meta,
                    archivedAccessedCount = archivedCount,
                    canDrawOverlays = Settings.canDrawOverlays(context),
                )
            }
        }
    }
}
