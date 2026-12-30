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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    /**
     * Whether the installed station DB carries Ekimemo attribute data.
     * Null until the first metadata refresh completes.
     */
    val ekimemoAttrAvailable: Boolean? = null,
    val dbStatusMessage: String? = null,
    val settingsStatusMessage: String? = null,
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

    private var refreshJob: Job? = null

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
        // Optimistic local update so switches/chips/sliders do not lag or
        // revert while the DataStore write is in flight. All transforms
        // used by the UI are set-value (idempotent), so applying the same
        // transform again inside DataStore is safe.
        val previous = _uiState.value.settings
        _uiState.update { it.copy(settings = transform(it.settings)) }
        viewModelScope.launch {
            try {
                appSettingsDataStore.update(transform)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // e.g. undecodable stored settings: revert the optimistic
                // value instead of silently diverging from disk.
                _uiState.update {
                    it.copy(
                        settings = previous,
                        settingsStatusMessage = "設定の保存に失敗しました: ${e.message}",
                    )
                }
            }
        }
    }

    fun clearSettingsMessage() {
        _uiState.update { it.copy(settingsStatusMessage = null) }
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
     * Forces a station DB rebuild even when the version tag is unchanged.
     * Used to pick up Ekimemo attribute data after the schema migration,
     * where the regular update check would skip the download.
     */
    fun forceRebuildStationDb() = checkAndUpdateStationDb(forceIncludeExtra = null, forceRebuild = true)

    /**
     * Online DB update using Plan B (`out/main/` authoritative, `extra == true` appended only when enabled).
     * Switching `includeExtra` from true -> false cleanly rebuilds from `out/main/json.zip`.
     */
    fun checkAndUpdateStationDb(forceIncludeExtra: Boolean? = null, forceRebuild: Boolean = false) {
        // Re-entry guard: concurrent ETL runs would share the staging file.
        if (_uiState.value.isUpdatingDb) return
        _uiState.update { it.copy(isUpdatingDb = true, dbStatusMessage = "更新確認中...") }
        viewModelScope.launch {
            val targetExtra = forceIncludeExtra ?: _uiState.value.settings.includeExtraDataset
            runCatching {
                withContext(Dispatchers.IO) {
                    val latest = etlClient.checkLatest(includeExtra = targetExtra)
                    val currentMeta = _uiState.value.metadata
                    // Skip the ZIP download + swap entirely when nothing
                    // changed: either the ETag check says NotModified, or
                    // the latest tags already match the installed metadata
                    // (extra tag included). A forced extra on/off toggle
                    // always rebuilds, since the dataset composition changes.
                    val alreadyCurrent = !forceRebuild && forceIncludeExtra == null && currentMeta != null && when (latest) {
                        LatestCheckResult.NotModified -> true
                        is LatestCheckResult.Available ->
                            latest.mainVersionTag == currentMeta.versionTag &&
                                (!targetExtra || latest.extraVersionTag == currentMeta.extraVersionTag)
                    }
                    if (alreadyCurrent) {
                        return@withContext currentMeta!!
                    }
                    val versionTag = when (latest) {
                        is LatestCheckResult.Available -> latest.mainVersionTag
                        LatestCheckResult.NotModified -> currentMeta?.versionTag ?: "v20261225"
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
                    built.metadata.toDomain()
                }
            }.onSuccess { meta ->
                _uiState.update {
                    it.copy(
                        isUpdatingDb = false,
                        metadata = meta,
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
        refreshJob?.cancel()
        refreshJob = viewModelScope.launch {
            try {
                refreshMetadataAndCountsInternal()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update { it.copy(settingsStatusMessage = "設定情報の読み込みに失敗しました: ${e.message}") }
            }
        }
    }

    private suspend fun refreshMetadataAndCountsInternal() {
            val (meta, archivedCount, attrAvailable) = withContext(Dispatchers.IO) {
                val (m, stations) = stationDatabaseHolder.withReadLockSuspend { dao ->
                    dao.getMetadata()?.toDomain() to dao.getAllStations()
                }
                val allIds = stations.map { it.stationId }.toSet()
                val accessed = userDao.getAllActiveAccesses()
                val archived = accessed.count { it.stationId !in allIds }
                // Attribute data counts as available once any station
                // carries a non-null attribute (UNKNOWN included).
                val attrAvailable = stations.any { it.toDomain().ekimemoAttr != null }
                Triple(m, archived, attrAvailable)
            }
            _uiState.update {
                it.copy(
                    metadata = meta,
                    archivedAccessedCount = archivedCount,
                    ekimemoAttrAvailable = attrAvailable,
                    canDrawOverlays = Settings.canDrawOverlays(context),
                )
            }
    }
}
