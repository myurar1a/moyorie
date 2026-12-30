package io.github.myurar1a.moyorie.core.database.user

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import io.github.myurar1a.moyorie.core.model.NewStationClassifier

/**
 * One row per station per calendar month (Asia/Tokyo) in which the station
 * was accessed, backing the red/yellow/today new-station estimate.
 *
 * [isInferred] rows were reconstructed from `station_accesses`
 * first/last timestamps (v1→v2 migration or a pre-months backup), so only
 * the first and last months are known; intermediate months are absent.
 * Rows follow the parent access row's logical deletion: deleting an access
 * sets `is_deleted = 1` here too, and reviving an access only revives the
 * month row(s) written by the new record.
 */
@Entity(
    tableName = "station_access_months",
    primaryKeys = ["station_id", "year_month"],
    indices = [
        Index(value = ["is_deleted", "year_month"], name = "idx_access_months_active"),
    ],
)
data class StationAccessMonthEntity(
    @ColumnInfo(name = "station_id")
    val stationId: String,
    /** "yyyy-MM" in Asia/Tokyo. */
    @ColumnInfo(name = "year_month")
    val yearMonth: String,
    /** First known access within this month (epoch millis, > 0). */
    @ColumnInfo(name = "first_accessed_at")
    val firstAccessedAt: Long,
    @ColumnInfo(name = "access_count", defaultValue = "1")
    val accessCount: Int,
    @ColumnInfo(name = "is_inferred", defaultValue = "0")
    val isInferred: Int = 0,
    @ColumnInfo(name = "is_deleted", defaultValue = "0")
    val isDeleted: Int = 0,
)

/**
 * Current-month new-station summary, estimated from moyorie's own records.
 *
 * - [redNewCount]: stations whose first-ever access falls in this month.
 * - [yellowNewCount]: stations accessed this month whose first-ever access
 *   predates this month (the first access this month was a yellow new).
 *   Stations with an unknown first-access date (`first_accessed_at = 0`)
 *   are excluded: their event cannot be classified.
 * - [accessedThisMonthCount]: distinct stations with a month row for this
 *   month. Inferred rows count: an inferred first/last month is a month in
 *   which an access definitely happened, even if the exact day is the
 *   first/last timestamp itself.
 */
data class MonthlyAccessSummary(
    val yearMonth: String,
    val redNewCount: Int,
    val yellowNewCount: Int,
    val accessedThisMonthCount: Int,
)

/**
 * Reconstructs at most two inferred month rows (first month and last month)
 * from a `station_accesses` first/last pair. Unknown dates (0) produce no
 * rows. When both timestamps share a month, the single row carries the
 * total [accessCount]; otherwise each row carries 1, since the split of
 * the total between months is unknown.
 */
fun inferredAccessMonths(
    stationId: String,
    firstAccessedAt: Long,
    lastAccessedAt: Long,
    accessCount: Int,
    isDeleted: Int = 0,
): List<StationAccessMonthEntity> {
    val first = firstAccessedAt.takeIf { it > 0L }
    val last = lastAccessedAt.takeIf { it > 0L }
    if (first == null && last == null) return emptyList()
    if (first == null || last == null) {
        val only = first ?: last!!
        return listOf(
            StationAccessMonthEntity(
                stationId = stationId,
                yearMonth = NewStationClassifier.yearMonthKey(only),
                firstAccessedAt = only,
                accessCount = accessCount.coerceAtLeast(1),
                isInferred = 1,
                isDeleted = isDeleted,
            ),
        )
    }
    val firstMonth = NewStationClassifier.yearMonthKey(first)
    val lastMonth = NewStationClassifier.yearMonthKey(last)
    if (firstMonth == lastMonth) {
        return listOf(
            StationAccessMonthEntity(
                stationId = stationId,
                yearMonth = firstMonth,
                firstAccessedAt = first,
                accessCount = accessCount.coerceAtLeast(1),
                isInferred = 1,
                isDeleted = isDeleted,
            ),
        )
    }
    return listOf(
        StationAccessMonthEntity(stationId, firstMonth, first, 1, isInferred = 1, isDeleted = isDeleted),
        StationAccessMonthEntity(stationId, lastMonth, last, 1, isInferred = 1, isDeleted = isDeleted),
    )
}
