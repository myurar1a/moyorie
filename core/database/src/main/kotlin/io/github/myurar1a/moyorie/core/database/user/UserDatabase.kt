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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationEvent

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

    @Query("SELECT * FROM station_access_months WHERE is_deleted = 0 ORDER BY station_id, year_month")
    suspend fun getAllActiveAccessMonths(): List<StationAccessMonthEntity>

    @Query(
        "SELECT * FROM station_access_months WHERE is_deleted = 0 AND year_month = :yearMonth " +
            "ORDER BY station_id",
    )
    suspend fun getActiveAccessMonths(yearMonth: String): List<StationAccessMonthEntity>

    @Query(
        "SELECT * FROM station_access_months WHERE is_deleted = 0 AND station_id = :stationId " +
            "ORDER BY year_month",
    )
    suspend fun getActiveAccessMonthsForStation(stationId: String): List<StationAccessMonthEntity>

    /**
     * Access facts for every active access, keyed by station_id, for
     * pre-display new-station classification (red/yellow/today candidates).
     * Stations absent from the map have never been accessed. A
     * `lastAccessedAtMs` of 0 means the access date is unknown.
     */
    @Transaction
    suspend fun getAllAccessFacts(): Map<String, AccessFacts> =
        getAllActiveAccesses().associate {
            it.stationId to AccessFacts(it.firstAccessedAt, it.lastAccessedAt)
        }

    /** Access facts for one station, or null if never accessed / deleted. */
    suspend fun getAccessFacts(stationId: String): AccessFacts? =
        getActiveAccess(stationId)?.let { AccessFacts(it.firstAccessedAt, it.lastAccessedAt) }

    /**
     * New-station summary for the month containing [nowMs] (Asia/Tokyo),
     * estimated from moyorie's own records. See [MonthlyAccessSummary]
     * for how inferred month rows and unknown dates are counted.
     */
    @Transaction
    suspend fun getMonthlyAccessSummary(nowMs: Long): MonthlyAccessSummary {
        val yearMonth = NewStationClassifier.yearMonthKey(nowMs)
        val accessesById = getAllActiveAccesses().associateBy { it.stationId }
        val monthStationIds = getActiveAccessMonths(yearMonth)
            .map { it.stationId }
            .filter { it in accessesById }
            .toSet()
        var red = 0
        var yellow = 0
        for (stationId in monthStationIds) {
            val first = accessesById.getValue(stationId).firstAccessedAt
            when {
                first <= 0L -> Unit // unknown first date: unclassifiable
                NewStationClassifier.yearMonthKey(first) == yearMonth -> red++
                NewStationClassifier.yearMonthKey(first) < yearMonth -> yellow++
                // first in a future month (clock skew / imported future
                // date): not a new station this month.
            }
        }
        return MonthlyAccessSummary(
            yearMonth = yearMonth,
            redNewCount = red,
            yellowNewCount = yellow,
            accessedThisMonthCount = monthStationIds.size,
        )
    }

    // --- Internal raw lookup for Upsert / future cloud sync ONLY ---

    @Query("SELECT * FROM station_accesses WHERE station_id = :stationId LIMIT 1")
    suspend fun findAccessRawForUpsert(stationId: String): StationAccessEntity?

    @Query("SELECT * FROM target_stations WHERE station_id = :stationId LIMIT 1")
    suspend fun findTargetRawForUpsert(stationId: String): TargetStationEntity?

    @Query(
        "SELECT * FROM station_access_months WHERE station_id = :stationId AND year_month = :yearMonth LIMIT 1",
    )
    suspend fun findAccessMonthRawForUpsert(stationId: String, yearMonth: String): StationAccessMonthEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAccess(entity: StationAccessEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putTarget(entity: TargetStationEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun putAccessMonth(entity: StationAccessMonthEntity)

    @Query("UPDATE station_accesses SET is_deleted = 1, updated_at = :nowMs WHERE station_id = :stationId")
    suspend fun softDeleteAccessRow(stationId: String, nowMs: Long)

    @Query("UPDATE station_access_months SET is_deleted = 1 WHERE station_id = :stationId")
    suspend fun softDeleteAccessMonths(stationId: String)

    /** Logically deletes an access and all of its month rows together. */
    @Transaction
    suspend fun softDeleteAccess(stationId: String, nowMs: Long) {
        softDeleteAccessRow(stationId, nowMs)
        softDeleteAccessMonths(stationId)
    }

    @Query("UPDATE target_stations SET is_deleted = 1, updated_at = :nowMs WHERE station_id = :stationId")
    suspend fun softDeleteTarget(stationId: String, nowMs: Long)

    @Query("UPDATE station_accesses SET is_deleted = 1, updated_at = :nowMs WHERE is_deleted = 0")
    suspend fun softDeleteAllActiveAccessRows(nowMs: Long)

    @Query("UPDATE station_access_months SET is_deleted = 1 WHERE is_deleted = 0")
    suspend fun softDeleteAllActiveAccessMonths()

    /** Logically deletes every active access and month row together. */
    @Transaction
    suspend fun softDeleteAllActiveAccesses(nowMs: Long) {
        softDeleteAllActiveAccessRows(nowMs)
        softDeleteAllActiveAccessMonths()
    }

    /**
     * Union-merges one month row (backup restore): the earlier
     * `first_accessed_at` and the larger `access_count` win, and the row
     * stays inferred only if both sides were inferred. A logically deleted
     * existing row is replaced by [incoming] as-is, so months erased by a
     * delete are not resurrected with their old counts.
     */
    @Transaction
    suspend fun mergeAccessMonth(incoming: StationAccessMonthEntity) {
        val existing = findAccessMonthRawForUpsert(incoming.stationId, incoming.yearMonth)
        if (existing == null || existing.isDeleted == 1) {
            putAccessMonth(incoming.copy(isDeleted = 0))
            return
        }
        putAccessMonth(
            existing.copy(
                firstAccessedAt = minPositive(existing.firstAccessedAt, incoming.firstAccessedAt),
                accessCount = maxOf(existing.accessCount, incoming.accessCount).coerceAtLeast(1),
                isInferred = if (existing.isInferred == 1 && incoming.isInferred == 1) 1 else 0,
                isDeleted = 0,
            ),
        )
    }

    @Query("UPDATE target_stations SET is_deleted = 1, updated_at = :nowMs WHERE is_deleted = 0")
    suspend fun softDeleteAllActiveTargets(nowMs: Long)

    /**
     * Upserts a station access record following docs/01 §3.3 rules, in one
     * transaction with its monthly row (`station_access_months`):
     * - Absent or logically deleted (`is_deleted == 1`): fresh initialization
     *   & revive. Previously deleted month rows stay deleted, except the
     *   event month, which is reset rather than merged with erased history.
     * - Active (`is_deleted == 0`): keep firstAccessedAt/accessSource (merge
     *   imports adopt the older known first date), take max lastAccessedAt,
     *   increment/merge count, refresh snapshots.
     * - `eventTimestampMs == 0` means "accessed at an unknown date" (CSV
     *   import without a datetime): first/last stay/become 0 for a fresh
     *   record, known dates are never overwritten by 0, and no month row is
     *   written. The 0 sentinel is excluded from every min/max comparison.
     *
     * Returns the new-station event this access represents, classified from
     * the pre-record state at [eventTimestampMs] (RED = first ever, YELLOW =
     * first this month, TODAY = first today, NONE = already accessed today
     * or unknown date). Existing callers may ignore the return value.
     *
     * [recordMonth] is false only for backup merge restore, which writes
     * month rows explicitly from the backup's `access_months` (or inferred
     * rows) so the total access count is not mistaken for a monthly count.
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
        recordMonth: Boolean = true,
    ): NewStationEvent {
        val existing = findAccessRawForUpsert(stationId)
        val activeExisting = existing?.takeIf { it.isDeleted == 0 }
        val event = if (eventTimestampMs <= 0L) {
            NewStationEvent.NONE
        } else {
            NewStationClassifier.eventAt(
                activeExisting?.let { AccessFacts(it.firstAccessedAt, it.lastAccessedAt) },
                eventTimestampMs,
            )
        }
        val record = if (activeExisting == null) {
            StationAccessEntity(
                stationId = stationId,
                firstAccessedAt = eventTimestampMs.coerceAtLeast(0L),
                lastAccessedAt = eventTimestampMs.coerceAtLeast(0L),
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
            val firstAt = when {
                // Unknown-date import must not erase a known first date, and
                // a known date must not be hidden behind the 0 sentinel.
                eventTimestampMs <= 0L -> activeExisting.firstAccessedAt
                isMergeImport -> minPositive(activeExisting.firstAccessedAt, eventTimestampMs)
                else -> activeExisting.firstAccessedAt
            }
            val lastAt = maxOf(activeExisting.lastAccessedAt, eventTimestampMs)
            val newCount = when {
                isMergeImport && mergeSumCount -> activeExisting.accessCount + importedCountOrOne.coerceAtLeast(1)
                isMergeImport -> maxOf(activeExisting.accessCount, importedCountOrOne.coerceAtLeast(1))
                else -> activeExisting.accessCount + 1
            }
            activeExisting.copy(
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
        if (recordMonth && eventTimestampMs > 0L) {
            recordAccessMonth(
                stationId = stationId,
                eventTimestampMs = eventTimestampMs,
                importedCountOrOne = importedCountOrOne,
                isMergeImport = isMergeImport,
                mergeSumCount = mergeSumCount,
                freshRecord = activeExisting == null,
            )
        }
        return event
    }

    /**
     * Manual "record access" action, separate from the toggle-delete UI:
     * records an access at [nowMs] whether or not the station was already
     * accessed (last-accessed and counts advance; first-accessed is kept),
     * and returns the new-station event it produced.
     */
    @Transaction
    suspend fun recordManualAccess(
        stationId: String,
        stationNameSnapshot: String,
        lineNameSnapshot: String,
        latSnapshot: Double,
        lngSnapshot: Double,
        nowMs: Long,
    ): NewStationEvent = upsertAccess(
        stationId = stationId,
        eventTimestampMs = nowMs,
        accessSource = AccessSource.MANUAL,
        stationNameSnapshot = stationNameSnapshot,
        lineNameSnapshot = lineNameSnapshot,
        latSnapshot = latSnapshot,
        lngSnapshot = lngSnapshot,
        nowMs = nowMs,
    )

    private suspend fun recordAccessMonth(
        stationId: String,
        eventTimestampMs: Long,
        importedCountOrOne: Int,
        isMergeImport: Boolean,
        mergeSumCount: Boolean,
        freshRecord: Boolean,
    ) {
        val yearMonth = NewStationClassifier.yearMonthKey(eventTimestampMs)
        val existing = findAccessMonthRawForUpsert(stationId, yearMonth)
        val monthCount = importedCountOrOne.coerceAtLeast(1)
        val row = when {
            // Fresh record (absent or revived after delete): never inherit
            // counts/first dates from an erased month row.
            freshRecord || existing == null || existing.isDeleted == 1 ->
                StationAccessMonthEntity(
                    stationId = stationId,
                    yearMonth = yearMonth,
                    firstAccessedAt = eventTimestampMs,
                    accessCount = monthCount,
                    isInferred = 0,
                    isDeleted = 0,
                )
            isMergeImport -> existing.copy(
                firstAccessedAt = minPositive(existing.firstAccessedAt, eventTimestampMs),
                accessCount = if (mergeSumCount) {
                    existing.accessCount + monthCount
                } else {
                    maxOf(existing.accessCount, monthCount)
                },
                // A real imported timestamp for this month replaces inference.
                isInferred = 0,
                isDeleted = 0,
            )
            else -> existing.copy(
                firstAccessedAt = minPositive(existing.firstAccessedAt, eventTimestampMs),
                accessCount = existing.accessCount + 1,
                isInferred = 0,
                isDeleted = 0,
            )
        }
        putAccessMonth(row)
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

/** Smaller of two timestamps, ignoring the 0 "unknown date" sentinel. */
internal fun minPositive(a: Long, b: Long): Long = when {
    a <= 0L -> b
    b <= 0L -> a
    else -> minOf(a, b)
}

@Database(
    entities = [
        StationAccessEntity::class,
        StationAccessMonthEntity::class,
        TargetStationEntity::class,
        TrackPointEntity::class,
    ],
    version = 2,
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

        /**
         * v1 -> v2: add `station_access_months` for the red/yellow/today
         * new-station estimate, backfilled with at most two inferred rows
         * per access (first month and last month, Asia/Tokyo = UTC+9; Japan
         * has no DST). Unknown dates (0) produce no rows. Logically deleted
         * accesses get logically deleted month rows, mirroring the runtime
         * delete linkage. When first and last share a month the single row
         * carries the total access count; otherwise each row carries 1.
         */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `station_access_months` (" +
                        "`station_id` TEXT NOT NULL, `year_month` TEXT NOT NULL, " +
                        "`first_accessed_at` INTEGER NOT NULL, " +
                        "`access_count` INTEGER NOT NULL DEFAULT 1, " +
                        "`is_inferred` INTEGER NOT NULL DEFAULT 0, " +
                        "`is_deleted` INTEGER NOT NULL DEFAULT 0, " +
                        "PRIMARY KEY(`station_id`, `year_month`))",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `idx_access_months_active` " +
                        "ON `station_access_months` (`is_deleted`, `year_month`)",
                )
                // First month (or the only month). Carries the total count
                // when last_accessed_at is unknown or in the same month.
                db.execSQL(
                    """
                    INSERT INTO station_access_months
                        (station_id, year_month, first_accessed_at, access_count, is_inferred, is_deleted)
                    SELECT station_id,
                           strftime('%Y-%m', first_accessed_at / 1000, 'unixepoch', '+9 hours'),
                           first_accessed_at,
                           CASE
                               WHEN last_accessed_at <= 0 THEN access_count
                               WHEN strftime('%Y-%m', first_accessed_at / 1000, 'unixepoch', '+9 hours')
                                  = strftime('%Y-%m', last_accessed_at / 1000, 'unixepoch', '+9 hours')
                                   THEN access_count
                               ELSE 1
                           END,
                           1,
                           is_deleted
                    FROM station_accesses
                    WHERE first_accessed_at > 0
                    """.trimIndent(),
                )
                // Last month, when it differs from the first month (or the
                // first date is unknown).
                db.execSQL(
                    """
                    INSERT INTO station_access_months
                        (station_id, year_month, first_accessed_at, access_count, is_inferred, is_deleted)
                    SELECT station_id,
                           strftime('%Y-%m', last_accessed_at / 1000, 'unixepoch', '+9 hours'),
                           last_accessed_at,
                           CASE WHEN first_accessed_at <= 0 THEN access_count ELSE 1 END,
                           1,
                           is_deleted
                    FROM station_accesses
                    WHERE last_accessed_at > 0
                      AND (first_accessed_at <= 0
                           OR strftime('%Y-%m', first_accessed_at / 1000, 'unixepoch', '+9 hours')
                            != strftime('%Y-%m', last_accessed_at / 1000, 'unixepoch', '+9 hours'))
                    """.trimIndent(),
                )
            }
        }

        fun create(context: Context, name: String = DB_NAME): UserDatabase =
            Room.databaseBuilder(context.applicationContext, UserDatabase::class.java, name)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
