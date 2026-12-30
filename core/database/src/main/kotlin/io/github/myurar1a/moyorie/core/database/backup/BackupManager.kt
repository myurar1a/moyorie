package io.github.myurar1a.moyorie.core.database.backup

import androidx.room.withTransaction
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.user.StationAccessEntity
import io.github.myurar1a.moyorie.core.database.user.StationAccessMonthEntity
import io.github.myurar1a.moyorie.core.database.user.TargetStationEntity
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import io.github.myurar1a.moyorie.core.database.user.inferredAccessMonths
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class BackupRestoreMode {
    MERGE,
    OVERWRITE,
}

@Serializable
data class BackupAccessDto(
    @SerialName("station_id") val stationId: String,
    @SerialName("first_accessed_at") val firstAccessedAt: Long,
    @SerialName("last_accessed_at") val lastAccessedAt: Long,
    @SerialName("access_count") val accessCount: Int,
    @SerialName("access_source") val accessSource: Int,
    @SerialName("station_name_snapshot") val stationNameSnapshot: String,
    @SerialName("line_name_snapshot") val lineNameSnapshot: String,
    @SerialName("lat_snapshot") val latSnapshot: Double,
    @SerialName("lng_snapshot") val lngSnapshot: Double,
)

/**
 * One `station_access_months` row. Added within schema v1: older apps
 * ignore the unknown `access_months` key, and backups without it restore
 * with month rows inferred from each access's first/last timestamps.
 */
@Serializable
data class BackupAccessMonthDto(
    @SerialName("station_id") val stationId: String,
    @SerialName("year_month") val yearMonth: String,
    @SerialName("first_accessed_at") val firstAccessedAt: Long,
    @SerialName("access_count") val accessCount: Int,
    @SerialName("is_inferred") val isInferred: Boolean = false,
)

@Serializable
data class BackupTargetDto(
    @SerialName("station_id") val stationId: String,
    @SerialName("alert_enabled") val alertEnabled: Boolean,
    @SerialName("alert_radius_meters") val alertRadiusMeters: Int? = null,
    @SerialName("memo") val memo: String? = null,
    @SerialName("station_name_snapshot") val stationNameSnapshot: String,
    @SerialName("lat_snapshot") val latSnapshot: Double,
    @SerialName("lng_snapshot") val lngSnapshot: Double,
    @SerialName("created_at") val createdAt: Long,
)

/**
 * Schema for `moyorie_backup_v1.json`.
 * Excludes `track_points` and `DeviceLocalState`.
 */
@Serializable
data class MoyorieBackupV1(
    @SerialName("backup_schema_version") val backupSchemaVersion: Int = CURRENT_SCHEMA_VERSION,
    @SerialName("station_db_version") val stationDbVersion: String,
    @SerialName("exported_at_epoch_ms") val exportedAtEpochMs: Long,
    val settings: AppSettings,
    val accesses: List<BackupAccessDto>,
    val targets: List<BackupTargetDto>,
    @SerialName("access_months") val accessMonths: List<BackupAccessMonthDto> = emptyList(),
) {
    companion object {
        const val FILE_NAME = "moyorie_backup_v1.json"
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

class BackupManager(
    private val userDatabase: UserDatabase,
    private val appSettingsDataStore: AppSettingsDataStore,
) {
    private val userDao get() = userDatabase.userDao()
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    suspend fun exportJson(stationDbVersion: String, nowMs: Long): String {
        val accesses = userDao.getAllActiveAccesses().map { it.toDto() }
        val accessMonths = userDao.getAllActiveAccessMonths().map { it.toDto() }
        val targets = userDao.getAllActiveTargets().map { it.toDto() }
        val settings = appSettingsDataStore.get()
        val payload = MoyorieBackupV1(
            stationDbVersion = stationDbVersion,
            exportedAtEpochMs = nowMs,
            settings = settings,
            accesses = accesses,
            targets = targets,
            accessMonths = accessMonths,
        )
        return json.encodeToString(payload)
    }

    suspend fun restoreJson(
        rawJson: String,
        mode: BackupRestoreMode,
        nowMs: Long,
        mergeSumCount: Boolean = false,
    ): MoyorieBackupV1 {
        val backup = json.decodeFromString<MoyorieBackupV1>(rawJson)
        validateBackup(backup)

        // Settings live in DataStore, outside the Room transaction. Apply them
        // first and roll them back if the database transaction fails, so a
        // failed restore never leaves half-restored records behind. (Process
        // death between the two steps can still leave new settings with old
        // records; records themselves are never partially restored.)
        val previousSettings = appSettingsDataStore.get()
        appSettingsDataStore.set(backup.settings.normalized())
        try {
            userDatabase.withTransaction {
                restoreRecords(backup, mode, nowMs, mergeSumCount)
            }
        } catch (t: Throwable) {
            runCatching { appSettingsDataStore.set(previousSettings) }
            throw t
        }
        return backup
    }

    private fun validateBackup(backup: MoyorieBackupV1) {
        require(backup.backupSchemaVersion == MoyorieBackupV1.CURRENT_SCHEMA_VERSION) {
            "Unsupported backup_schema_version: ${backup.backupSchemaVersion}"
        }
        require(backup.accesses.map { it.stationId }.distinct().size == backup.accesses.size) {
            "Duplicate station_id in backup accesses"
        }
        require(backup.targets.map { it.stationId }.distinct().size == backup.targets.size) {
            "Duplicate station_id in backup targets"
        }
        for (access in backup.accesses) {
            require(access.stationId.isNotBlank()) { "Blank station_id in backup access" }
            require(access.firstAccessedAt >= 0L && access.lastAccessedAt >= 0L) {
                "Negative access timestamp for station ${access.stationId}"
            }
            require(access.firstAccessedAt <= access.lastAccessedAt) {
                "first_accessed_at after last_accessed_at for station ${access.stationId}"
            }
            require(AccessSource.entries.any { it.code == access.accessSource }) {
                "Unknown access_source ${access.accessSource} for station ${access.stationId}"
            }
            requireValidCoordinates(access.latSnapshot, access.lngSnapshot, access.stationId)
        }
        val accessIds = backup.accesses.map { it.stationId }.toSet()
        require(
            backup.accessMonths.map { it.stationId to it.yearMonth }.distinct().size ==
                backup.accessMonths.size,
        ) { "Duplicate (station_id, year_month) in backup access_months" }
        for (month in backup.accessMonths) {
            require(month.stationId in accessIds) {
                "access_months station ${month.stationId} has no matching access"
            }
            require(month.firstAccessedAt > 0L) {
                "access_months first_accessed_at must be positive for station ${month.stationId}"
            }
            require(NewStationClassifier.yearMonthKey(month.firstAccessedAt) == month.yearMonth) {
                "access_months year_month ${month.yearMonth} does not match first_accessed_at " +
                    "for station ${month.stationId}"
            }
            require(month.accessCount >= 1) {
                "access_months access_count must be positive for station ${month.stationId}"
            }
        }
        for (target in backup.targets) {
            require(target.stationId.isNotBlank()) { "Blank station_id in backup target" }
            require(target.alertRadiusMeters == null || target.alertRadiusMeters >= 0) {
                "Negative alert_radius_meters for station ${target.stationId}"
            }
            requireValidCoordinates(target.latSnapshot, target.lngSnapshot, target.stationId)
        }
        // A restored style URL must not silently redirect map tile requests
        // (which reveal the displayed area) to an arbitrary cleartext host.
        for (url in listOf(backup.settings.lightStyleUrl, backup.settings.darkStyleUrl)) {
            require(url.startsWith("https://")) { "Map style URL must use https: $url" }
        }
    }

    private fun requireValidCoordinates(lat: Double, lng: Double, stationId: String) {
        require(lat.isFinite() && lat in -90.0..90.0 && lng.isFinite() && lng in -180.0..180.0) {
            "Invalid coordinates for station $stationId: $lat, $lng"
        }
    }

    private suspend fun restoreRecords(
        backup: MoyorieBackupV1,
        mode: BackupRestoreMode,
        nowMs: Long,
        mergeSumCount: Boolean,
    ) {
        if (mode == BackupRestoreMode.OVERWRITE) {
            userDao.softDeleteAllActiveAccesses(nowMs)
            userDao.softDeleteAllActiveTargets(nowMs)
        }

        val monthsByStation = backup.accessMonths.groupBy { it.stationId }
        for (access in backup.accesses) {
            // Months from the backup when present; otherwise (backups made
            // before access_months existed) inferred from first/last.
            val months = monthsByStation[access.stationId]
                ?.map { it.toEntity() }
                ?: inferredAccessMonths(
                    stationId = access.stationId,
                    firstAccessedAt = access.firstAccessedAt,
                    lastAccessedAt = access.lastAccessedAt,
                    accessCount = access.accessCount,
                )
            if (mode == BackupRestoreMode.OVERWRITE) {
                userDao.putAccess(
                    StationAccessEntity(
                        stationId = access.stationId,
                        firstAccessedAt = access.firstAccessedAt,
                        lastAccessedAt = access.lastAccessedAt,
                        accessCount = access.accessCount.coerceAtLeast(1),
                        // Preserve the original source for round-trip fidelity.
                        accessSource = access.accessSource,
                        stationNameSnapshot = access.stationNameSnapshot,
                        lineNameSnapshot = access.lineNameSnapshot,
                        latSnapshot = access.latSnapshot,
                        lngSnapshot = access.lngSnapshot,
                        updatedAt = nowMs,
                        isDeleted = 0,
                    ),
                )
                // All month rows were soft-deleted above; write exactly the
                // restored set so erased months stay erased.
                for (month in months) {
                    userDao.putAccessMonth(month.copy(isDeleted = 0))
                }
            } else {
                userDao.upsertAccess(
                    stationId = access.stationId,
                    eventTimestampMs = access.lastAccessedAt,
                    accessSource = AccessSource.JSON_RESTORE,
                    stationNameSnapshot = access.stationNameSnapshot,
                    lineNameSnapshot = access.lineNameSnapshot,
                    latSnapshot = access.latSnapshot,
                    lngSnapshot = access.lngSnapshot,
                    nowMs = nowMs,
                    importedCountOrOne = access.accessCount.coerceAtLeast(1),
                    isMergeImport = true,
                    mergeSumCount = mergeSumCount,
                    // Month rows are union-merged explicitly below; letting
                    // upsertAccess write one would record the total access
                    // count as this month's count.
                    recordMonth = false,
                )
                // Ensure the older known first_accessed_at wins in merge
                // mode; the 0 "unknown date" sentinel never overwrites a
                // known date, and a known date replaces the sentinel.
                val current = userDao.getActiveAccess(access.stationId)
                if (current != null && access.firstAccessedAt > 0L &&
                    (current.firstAccessedAt <= 0L || access.firstAccessedAt < current.firstAccessedAt)
                ) {
                    userDao.putAccess(current.copy(firstAccessedAt = access.firstAccessedAt, updatedAt = nowMs))
                }
                // Union merge: earlier first_accessed_at, larger count.
                for (month in months) {
                    userDao.mergeAccessMonth(month)
                }
            }
        }

        for (target in backup.targets) {
            val existing = userDao.findTargetRawForUpsert(target.stationId)
            if (mode == BackupRestoreMode.OVERWRITE || existing == null || existing.isDeleted == 1) {
                // Restore exactly as backed up. In particular, merging into a
                // soft-deleted target must not force alertEnabled=true or reset
                // createdAt the way a fresh UI registration does.
                userDao.putTarget(
                    TargetStationEntity(
                        stationId = target.stationId,
                        alertEnabled = if (target.alertEnabled) 1 else 0,
                        alertRadiusMeters = target.alertRadiusMeters,
                        memo = target.memo,
                        stationNameSnapshot = target.stationNameSnapshot,
                        latSnapshot = target.latSnapshot,
                        lngSnapshot = target.lngSnapshot,
                        createdAt = target.createdAt,
                        updatedAt = nowMs,
                        isDeleted = 0,
                    ),
                )
            } else {
                userDao.upsertTarget(
                    stationId = target.stationId,
                    alertEnabled = target.alertEnabled,
                    alertRadiusMeters = target.alertRadiusMeters,
                    memo = target.memo,
                    stationNameSnapshot = target.stationNameSnapshot,
                    latSnapshot = target.latSnapshot,
                    lngSnapshot = target.lngSnapshot,
                    nowMs = nowMs,
                )
            }
        }
    }

    private fun StationAccessEntity.toDto() = BackupAccessDto(
        stationId = stationId,
        firstAccessedAt = firstAccessedAt,
        lastAccessedAt = lastAccessedAt,
        accessCount = accessCount,
        accessSource = accessSource,
        stationNameSnapshot = stationNameSnapshot,
        lineNameSnapshot = lineNameSnapshot,
        latSnapshot = latSnapshot,
        lngSnapshot = lngSnapshot,
    )

    private fun StationAccessMonthEntity.toDto() = BackupAccessMonthDto(
        stationId = stationId,
        yearMonth = yearMonth,
        firstAccessedAt = firstAccessedAt,
        accessCount = accessCount,
        isInferred = isInferred == 1,
    )

    private fun BackupAccessMonthDto.toEntity() = StationAccessMonthEntity(
        stationId = stationId,
        yearMonth = yearMonth,
        firstAccessedAt = firstAccessedAt,
        accessCount = accessCount.coerceAtLeast(1),
        isInferred = if (isInferred) 1 else 0,
        isDeleted = 0,
    )

    private fun TargetStationEntity.toDto() = BackupTargetDto(
        stationId = stationId,
        alertEnabled = alertEnabled == 1,
        alertRadiusMeters = alertRadiusMeters,
        memo = memo,
        stationNameSnapshot = stationNameSnapshot,
        latSnapshot = latSnapshot,
        lngSnapshot = lngSnapshot,
        createdAt = createdAt,
    )
}
