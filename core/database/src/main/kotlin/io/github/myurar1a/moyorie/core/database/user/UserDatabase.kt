package io.github.myurar1a.moyorie.core.database.user

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import io.github.myurar1a.moyorie.core.model.AccessSource

@Entity(
    tableName = "station_accesses",
    indices = [
        Index(value = ["is_deleted", "last_accessed_at"], name = "idx_accesses_active"),
    ],
)
data class StationAccessEntity(
    @PrimaryKey
    @ColumnInfo(name = "station_id")
    val stationId: String,
    @ColumnInfo(name = "first_accessed_at")
    val firstAccessedAt: Long,
    @ColumnInfo(name = "last_accessed_at")
    val lastAccessedAt: Long,
    @ColumnInfo(name = "access_count", defaultValue = "1")
    val accessCount: Int,
    @ColumnInfo(name = "access_source")
    val accessSource: Int,
    @ColumnInfo(name = "station_name_snapshot")
    val stationNameSnapshot: String,
    @ColumnInfo(name = "line_name_snapshot")
    val lineNameSnapshot: String,
    @ColumnInfo(name = "lat_snapshot")
    val latSnapshot: Double,
    @ColumnInfo(name = "lng_snapshot")
    val lngSnapshot: Double,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Int = 0,
)

@Entity(tableName = "target_stations")
data class TargetStationEntity(
    @PrimaryKey
    @ColumnInfo(name = "station_id")
    val stationId: String,
    @ColumnInfo(name = "alert_enabled", defaultValue = "1")
    val alertEnabled: Int,
    @ColumnInfo(name = "alert_radius_meters")
    val alertRadiusMeters: Int?,
    @ColumnInfo(name = "memo")
    val memo: String?,
    @ColumnInfo(name = "station_name_snapshot")
    val stationNameSnapshot: String,
    @ColumnInfo(name = "lat_snapshot")
    val latSnapshot: Double,
    @ColumnInfo(name = "lng_snapshot")
    val lngSnapshot: Double,
    @ColumnInfo(name = "created_at")
    val createdAt: Long,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Int = 0,
)

@Entity(
    tableName = "track_points",
    indices = [
        Index(value = ["recorded_at"], name = "idx_track_recorded_at"),
        Index(value = ["session_id", "recorded_at"], name = "idx_track_session"),
    ],
)
data class TrackPointEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "session_id")
    val sessionId: String,
    @ColumnInfo(name = "recorded_at")
    val recordedAt: Long,
    @ColumnInfo(name = "lat")
    val lat: Double,
    @ColumnInfo(name = "lng")
    val lng: Double,
    @ColumnInfo(name = "accuracy_meters")
    val accuracyMeters: Float,
    @ColumnInfo(name = "speed_mps")
    val speedMps: Float?,
    @ColumnInfo(name = "nearest_station_id")
    val nearestStationId: String?,
)

@Dao
interface UserDao {
    // --- Normal SELECT / COUNT queries: ALL MUST include WHERE is_deleted = 0 ---

    @Query("SELECT * FROM station_accesses WHERE is_deleted = 0 ORDER BY last_accessed_at DESC")
    suspend fun getAllActiveAccesses(): List<StationAccessEntity>

    @Query("SELECT * FROM station_accesses WHERE is_deleted = 0 AND station_id = :stationId LIMIT 1")
    suspend fun getActiveAccess(stationId: String): StationAccessEntity?

    @Query("SELECT COUNT(*) FROM station_accesses WHERE is_deleted = 0")
    suspend fun countActiveAccesses(): Int

    @Query("SELECT * FROM target_stations WHERE is_deleted = 0 ORDER BY updated_at DESC")
    suspend fun getAllActiveTargets(): List<TargetStationEntity>

    @Query("SELECT * FROM target_stations WHERE is_deleted = 0 AND station_id = :stationId LIMIT 1")
    suspend fun getActiveTarget(stationId: String): TargetStationEntity?

    @Query("SELECT COUNT(*) FROM target_stations WHERE is_deleted = 0")
    suspend fun countActiveTargets(): Int

    // --- Internal raw lookup for Upsert / future cloud sync ONLY ---

    @Query("SELECT * FROM station_accesses WHERE station_id = :stationId LIMIT 1")
    suspend fun findAccessRawForUpsert(stationId: String): StationAccessEntity?

    @Query("SELECT * FROM target_stations WHERE station_id = :stationId LIMIT 1")
    suspend fun findTargetRawForUpsert(stationId: String): TargetStationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAccess(entity: StationAccessEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTarget(entity: TargetStationEntity)

    @Query("UPDATE station_accesses SET is_deleted = 1, updated_at = :nowMs WHERE station_id = :stationId")
    suspend fun softDeleteAccess(stationId: String, nowMs: Long)

    @Query("UPDATE target_stations SET is_deleted = 1, updated_at = :nowMs WHERE station_id = :stationId")
    suspend fun softDeleteTarget(stationId: String, nowMs: Long)

    @Query("UPDATE station_accesses SET is_deleted = 1, updated_at = :nowMs WHERE is_deleted = 0")
    suspend fun softDeleteAllActiveAccesses(nowMs: Long)

    @Query("UPDATE target_stations SET is_deleted = 1, updated_at = :nowMs WHERE is_deleted = 0")
    suspend fun softDeleteAllActiveTargets(nowMs: Long)

    /**
     * Upserts a station access record following docs/01 §3.3 rules:
     * - Absent or logically deleted (`is_deleted == 1`): fresh initialization & revive.
     * - Active (`is_deleted == 0`): keep firstAccessedAt/accessSource (unless merge uses older),
     *   take max lastAccessedAt, increment/merge count, refresh snapshots.
     */
    @Transaction
    suspend fun upsertAccess(
        stationId: String,
        eventTimestampMs: Long,
        accessSource: AccessSource,
        stationNameSnapshot: String,
        lineNameSnapshot: String,
        latSnapshot: Double,
        lngSnapshot: Double,
        nowMs: Long,
        importedCountOrOne: Int = 1,
        isMergeImport: Boolean = false,
        mergeSumCount: Boolean = false,
    ) {
        val existing = findAccessRawForUpsert(stationId)
        val record = if (existing == null || existing.isDeleted == 1) {
            StationAccessEntity(
                stationId = stationId,
                firstAccessedAt = eventTimestampMs,
                lastAccessedAt = eventTimestampMs,
                accessCount = importedCountOrOne.coerceAtLeast(1),
                accessSource = accessSource.code,
                stationNameSnapshot = stationNameSnapshot,
                lineNameSnapshot = lineNameSnapshot,
                latSnapshot = latSnapshot,
                lngSnapshot = lngSnapshot,
                updatedAt = nowMs,
                isDeleted = 0,
            )
        } else {
            val firstAt = if (isMergeImport) minOf(existing.firstAccessedAt, eventTimestampMs) else existing.firstAccessedAt
            val lastAt = maxOf(existing.lastAccessedAt, eventTimestampMs)
            val newCount = when {
                isMergeImport && mergeSumCount -> existing.accessCount + importedCountOrOne.coerceAtLeast(1)
                isMergeImport -> maxOf(existing.accessCount, importedCountOrOne.coerceAtLeast(1))
                else -> existing.accessCount + 1
            }
            existing.copy(
                firstAccessedAt = firstAt,
                lastAccessedAt = lastAt,
                accessCount = newCount,
                stationNameSnapshot = stationNameSnapshot,
                lineNameSnapshot = lineNameSnapshot,
                latSnapshot = latSnapshot,
                lngSnapshot = lngSnapshot,
                updatedAt = nowMs,
                isDeleted = 0,
            )
        }
        putAccess(record)
    }

    /**
     * Upserts a target station following docs/01 §3.3 rules:
     * If `existing.is_deleted == 1`, completely resets timestamps, alertEnabled=true, radius, memo, snapshots.
     */
    @Transaction
    suspend fun upsertTarget(
        stationId: String,
        alertEnabled: Boolean,
        alertRadiusMeters: Int?,
        memo: String?,
        stationNameSnapshot: String,
        latSnapshot: Double,
        lngSnapshot: Double,
        nowMs: Long,
    ) {
        val existing = findTargetRawForUpsert(stationId)
        val record = if (existing == null || existing.isDeleted == 1) {
            TargetStationEntity(
                stationId = stationId,
                alertEnabled = if (alertEnabled || existing?.isDeleted == 1) 1 else 0,
                alertRadiusMeters = alertRadiusMeters,
                memo = memo,
                stationNameSnapshot = stationNameSnapshot,
                latSnapshot = latSnapshot,
                lngSnapshot = lngSnapshot,
                createdAt = nowMs,
                updatedAt = nowMs,
                isDeleted = 0,
            )
        } else {
            existing.copy(
                alertEnabled = if (alertEnabled) 1 else 0,
                alertRadiusMeters = alertRadiusMeters,
                memo = memo,
                stationNameSnapshot = stationNameSnapshot,
                latSnapshot = latSnapshot,
                lngSnapshot = lngSnapshot,
                updatedAt = nowMs,
                isDeleted = 0,
            )
        }
        putTarget(record)
    }

    // --- track_points ---

    @Insert
    suspend fun insertTrackPoints(points: List<TrackPointEntity>)

    @Query("SELECT COUNT(*) FROM track_points")
    suspend fun countTrackPoints(): Int

    @Query("SELECT * FROM track_points ORDER BY recorded_at ASC")
    suspend fun getAllTrackPoints(): List<TrackPointEntity>

    @Query("SELECT * FROM track_points WHERE session_id = :sessionId ORDER BY recorded_at ASC")
    suspend fun getTrackPointsForSession(sessionId: String): List<TrackPointEntity>

    @Query("DELETE FROM track_points WHERE session_id = :sessionId")
    suspend fun deleteTrackSession(sessionId: String): Int

    @Query("DELETE FROM track_points WHERE recorded_at < :cutoffEpochMs")
    suspend fun deleteTrackPointsOlderThan(cutoffEpochMs: Long): Int

    @Query(
        """
        DELETE FROM track_points
        WHERE id IN (
            SELECT id FROM track_points ORDER BY recorded_at ASC LIMIT max(:limit, 0)
        )
        """,
    )
    suspend fun deleteOldestTrackPoints(limit: Int): Int

    @Query("DELETE FROM track_points")
    suspend fun deleteAllTrackPoints(): Int
}

@Database(
    entities = [
        StationAccessEntity::class,
        TargetStationEntity::class,
        TrackPointEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class UserDatabase : RoomDatabase() {
    abstract fun userDao(): UserDao

    fun runVacuum() {
        openHelper.writableDatabase.execSQL("VACUUM")
    }

    companion object {
        const val DB_NAME = "user.db"
        const val ESTIMATED_BYTES_PER_TRACK_ROW = 128L

        fun create(context: Context, name: String = DB_NAME): UserDatabase =
            Room.databaseBuilder(context.applicationContext, UserDatabase::class.java, name)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .build()
    }
}
