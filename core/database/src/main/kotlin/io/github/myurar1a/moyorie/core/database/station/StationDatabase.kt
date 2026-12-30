package io.github.myurar1a.moyorie.core.database.station

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Transaction
import io.github.myurar1a.moyorie.core.model.DbMetadata
import io.github.myurar1a.moyorie.core.model.EkimemoAttr
import io.github.myurar1a.moyorie.core.model.Line
import io.github.myurar1a.moyorie.core.model.LinePolyline
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.StationLine

@Entity(tableName = "db_metadata")
data class DbMetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: Int = DbMetadata.SINGLETON_ID,
    @ColumnInfo(name = "version_tag")
    val versionTag: String,
    @ColumnInfo(name = "extra_version_tag")
    val extraVersionTag: String?,
    @ColumnInfo(name = "source_repo")
    val sourceRepo: String,
    @ColumnInfo(name = "license_summary")
    val licenseSummary: String,
    @ColumnInfo(name = "station_count")
    val stationCount: Int,
    @ColumnInfo(name = "extra_station_count", defaultValue = "0")
    val extraStationCount: Int,
    @ColumnInfo(name = "line_count")
    val lineCount: Int,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long,
)

@Entity(tableName = "lines")
data class LineEntity(
    @PrimaryKey
    @ColumnInfo(name = "line_id")
    val lineId: String,
    @ColumnInfo(name = "source_code")
    val sourceCode: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "name_kana")
    val nameKana: String,
    @ColumnInfo(name = "company_name")
    val companyName: String?,
    @ColumnInfo(name = "color_hex")
    val colorHex: String?,
    @ColumnInfo(name = "is_ekimemo_active", defaultValue = "1")
    val isEkimemoActive: Int,
    @ColumnInfo(name = "active_station_count", defaultValue = "0")
    val activeStationCount: Int,
    @ColumnInfo(name = "sort_order", defaultValue = "0")
    val sortOrder: Int,
    // Formal line name (`name_formal`, omitted upstream when equal to `name`);
    // used only for search ranking (docs/02 section 5). Added in schema v2.
    @ColumnInfo(name = "name_formal")
    val nameFormal: String? = null,
)

@Entity(
    tableName = "stations",
    indices = [
        Index(value = ["is_ekimemo_active", "lat", "lng"], name = "idx_stations_active_coords"),
        Index(value = ["search_text"], name = "idx_stations_search"),
        Index(value = ["prefecture_code", "is_ekimemo_active"], name = "idx_stations_pref"),
    ],
)
data class StationEntity(
    @PrimaryKey
    @ColumnInfo(name = "station_id")
    val stationId: String,
    @ColumnInfo(name = "source_code")
    val sourceCode: String,
    @ColumnInfo(name = "group_code")
    val groupCode: String?,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "name_kana")
    val nameKana: String,
    @ColumnInfo(name = "search_text")
    val searchText: String,
    @ColumnInfo(name = "lat")
    val lat: Double,
    @ColumnInfo(name = "lng")
    val lng: Double,
    @ColumnInfo(name = "prefecture_code")
    val prefectureCode: Int,
    @ColumnInfo(name = "is_ekimemo_active", defaultValue = "1")
    val isEkimemoActive: Int,
    @ColumnInfo(name = "is_real_closed", defaultValue = "0")
    val isRealClosed: Int,
    @ColumnInfo(name = "primary_line_id")
    val primaryLineId: String,
    @ColumnInfo(name = "primary_line_name")
    val primaryLineName: String,
    @ColumnInfo(name = "line_count", defaultValue = "1")
    val lineCount: Int,
    // Station-memory attribute (`attr` upstream), stored as the EkimemoAttr
    // enum name. Display purposes only; never used for game logic.
    // NULL means "not imported" (extra-only stations, or a database built
    // before schema v3), which is distinct from UNKNOWN (main-dataset
    // closed stations). Added in schema v3.
    @ColumnInfo(name = "ekimemo_attr")
    val ekimemoAttr: String? = null,
)

@Entity(
    tableName = "station_lines",
    primaryKeys = ["station_id", "line_id"],
    indices = [
        Index(value = ["line_id", "order_in_line"], name = "idx_station_lines_line"),
    ],
)
data class StationLineEntity(
    @ColumnInfo(name = "station_id")
    val stationId: String,
    @ColumnInfo(name = "line_id")
    val lineId: String,
    @ColumnInfo(name = "display_order")
    val displayOrder: Int,
    @ColumnInfo(name = "order_in_line", defaultValue = "0")
    val orderInLine: Int,
)

@Entity(
    tableName = "line_polylines",
    indices = [
        Index(value = ["min_lat", "max_lat", "min_lng", "max_lng"], name = "idx_polylines_bbox"),
    ],
)
data class LinePolylineEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "line_id")
    val lineId: String,
    @ColumnInfo(name = "segment_index")
    val segmentIndex: Int,
    @ColumnInfo(name = "encoded_coords")
    val encodedCoords: String,
    @ColumnInfo(name = "min_lat")
    val minLat: Double,
    @ColumnInfo(name = "max_lat")
    val maxLat: Double,
    @ColumnInfo(name = "min_lng")
    val minLng: Double,
    @ColumnInfo(name = "max_lng")
    val maxLng: Double,
)

@Dao
interface StationDao {
    @Query("SELECT * FROM db_metadata WHERE id = 1 LIMIT 1")
    suspend fun getMetadata(): DbMetadataEntity?

    @Query("SELECT COUNT(*) FROM stations")
    suspend fun countStations(): Int

    @Query("SELECT COUNT(*) FROM stations WHERE is_ekimemo_active = 1")
    suspend fun countActiveStations(): Int

    @Query("SELECT COUNT(*) FROM stations WHERE is_ekimemo_active = 0")
    suspend fun countExtraStations(): Int

    /**
     * Active (main-dataset) stations carrying an imported attribute.
     * Zero on a database migrated from schema v2 until the same version is
     * re-fetched; see [EkimemoAttrCoverage].
     */
    @Query(
        "SELECT COUNT(*) FROM stations " +
            "WHERE is_ekimemo_active = 1 AND ekimemo_attr IS NOT NULL",
    )
    suspend fun countActiveStationsWithEkimemoAttr(): Int

    @Query("SELECT COUNT(*) FROM lines")
    suspend fun countLines(): Int

    @Query("SELECT COUNT(*) FROM line_polylines")
    suspend fun countPolylines(): Int

    @Query("SELECT * FROM stations")
    suspend fun getAllStations(): List<StationEntity>

    @Query("SELECT * FROM stations WHERE is_ekimemo_active = 1")
    suspend fun getActiveStations(): List<StationEntity>

    @Query("SELECT * FROM stations WHERE station_id = :stationId LIMIT 1")
    suspend fun getStationById(stationId: String): StationEntity?

    @Query("SELECT * FROM stations WHERE source_code = :sourceCode LIMIT 1")
    suspend fun getStationBySourceCode(sourceCode: String): StationEntity?

    @Query("SELECT * FROM lines ORDER BY sort_order ASC")
    suspend fun getAllLines(): List<LineEntity>

    @Query("SELECT * FROM station_lines ORDER BY line_id ASC, order_in_line ASC")
    suspend fun getAllStationLines(): List<StationLineEntity>

    @Query(
        """
        SELECT * FROM line_polylines
        WHERE max_lat >= :minLat AND min_lat <= :maxLat
          AND max_lng >= :minLng AND min_lng <= :maxLng
        """,
    )
    suspend fun getPolylinesInBounds(
        minLat: Double,
        maxLat: Double,
        minLng: Double,
        maxLng: Double,
    ): List<LinePolylineEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMetadata(metadata: DbMetadataEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLines(lines: List<LineEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStations(stations: List<StationEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStationLines(stationLines: List<StationLineEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPolylines(polylines: List<LinePolylineEntity>)

    @Transaction
    suspend fun replaceAll(
        metadata: DbMetadataEntity,
        lines: List<LineEntity>,
        stations: List<StationEntity>,
        stationLines: List<StationLineEntity>,
        polylines: List<LinePolylineEntity>,
    ) {
        insertLines(lines)
        insertStations(stations)
        insertStationLines(stationLines)
        insertPolylines(polylines)
        upsertMetadata(metadata)
    }
}

@Database(
    entities = [
        DbMetadataEntity::class,
        LineEntity::class,
        StationEntity::class,
        StationLineEntity::class,
        LinePolylineEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class StationDatabase : RoomDatabase() {
    abstract fun stationDao(): StationDao

    fun quickCheck(): String {
        openHelper.readableDatabase.query("PRAGMA quick_check").use { cursor ->
            return if (cursor.moveToFirst()) cursor.getString(0) ?: "" else ""
        }
    }

    companion object {
        const val DB_NAME = "station.db"
        const val STAGING_DB_NAME = "station_staging.db"

        /** v1 -> v2: add `lines.name_formal` for formal-name search. */
        val MIGRATION_1_2: Migration = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `lines` ADD COLUMN `name_formal` TEXT")
            }
        }

        /**
         * v2 -> v3: add `stations.ekimemo_attr` (display-only station-memory
         * attribute). Existing rows get NULL ("not imported"); the attribute
         * is filled by the next dataset rebuild, or by an explicit
         * same-version re-fetch when [EkimemoAttrCoverage] reports zero
         * coverage. Also applies to a v2 seed asset copied on first launch.
         */
        val MIGRATION_2_3: Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `stations` ADD COLUMN `ekimemo_attr` TEXT")
            }
        }
    }
}

fun DbMetadataEntity.toDomain(): DbMetadata = DbMetadata(
    id = id,
    versionTag = versionTag,
    extraVersionTag = extraVersionTag,
    sourceRepo = sourceRepo,
    licenseSummary = licenseSummary,
    stationCount = stationCount,
    extraStationCount = extraStationCount,
    lineCount = lineCount,
    updatedAt = updatedAt,
)

fun DbMetadata.toEntity(): DbMetadataEntity = DbMetadataEntity(
    id = id,
    versionTag = versionTag,
    extraVersionTag = extraVersionTag,
    sourceRepo = sourceRepo,
    licenseSummary = licenseSummary,
    stationCount = stationCount,
    extraStationCount = extraStationCount,
    lineCount = lineCount,
    updatedAt = updatedAt,
)

fun LineEntity.toDomain(): Line = Line(
    lineId = lineId,
    sourceCode = sourceCode,
    name = name,
    nameKana = nameKana,
    companyName = companyName,
    colorHex = colorHex,
    isEkimemoActive = isEkimemoActive == 1,
    activeStationCount = activeStationCount,
    sortOrder = sortOrder,
    nameFormal = nameFormal,
)

fun Line.toEntity(): LineEntity = LineEntity(
    lineId = lineId,
    sourceCode = sourceCode,
    name = name,
    nameKana = nameKana,
    companyName = companyName,
    colorHex = colorHex,
    isEkimemoActive = if (isEkimemoActive) 1 else 0,
    activeStationCount = activeStationCount,
    sortOrder = sortOrder,
    nameFormal = nameFormal,
)

/** Storage form of [EkimemoAttr] in `stations.ekimemo_attr`: the enum name. */
fun EkimemoAttr.toStorageValue(): String = name

/**
 * Parses a stored `ekimemo_attr` value. Null and unrecognized values (e.g.
 * written by a newer app version) map to null, i.e. "not imported", so an
 * unknown attribute degrades to the no-attribute display instead of
 * crashing.
 */
fun String?.toEkimemoAttrOrNull(): EkimemoAttr? =
    EkimemoAttr.entries.firstOrNull { it.name == this }

fun StationEntity.toDomain(): Station = Station(
    stationId = stationId,
    sourceCode = sourceCode,
    groupCode = groupCode,
    name = name,
    nameKana = nameKana,
    searchText = searchText,
    lat = lat,
    lng = lng,
    prefectureCode = prefectureCode,
    isEkimemoActive = isEkimemoActive == 1,
    isRealClosed = isRealClosed == 1,
    primaryLineId = primaryLineId,
    primaryLineName = primaryLineName,
    lineCount = lineCount,
    ekimemoAttr = ekimemoAttr.toEkimemoAttrOrNull(),
)

fun Station.toEntity(): StationEntity = StationEntity(
    stationId = stationId,
    sourceCode = sourceCode,
    groupCode = groupCode,
    name = name,
    nameKana = nameKana,
    searchText = searchText,
    lat = lat,
    lng = lng,
    prefectureCode = prefectureCode,
    isEkimemoActive = if (isEkimemoActive) 1 else 0,
    isRealClosed = if (isRealClosed) 1 else 0,
    primaryLineId = primaryLineId,
    primaryLineName = primaryLineName,
    lineCount = lineCount,
    ekimemoAttr = ekimemoAttr?.toStorageValue(),
)

fun StationLineEntity.toDomain(): StationLine = StationLine(
    stationId = stationId,
    lineId = lineId,
    displayOrder = displayOrder,
    orderInLine = orderInLine,
)

fun StationLine.toEntity(): StationLineEntity = StationLineEntity(
    stationId = stationId,
    lineId = lineId,
    displayOrder = displayOrder,
    orderInLine = orderInLine,
)

fun LinePolylineEntity.toDomain(): LinePolyline = LinePolyline(
    id = id,
    lineId = lineId,
    segmentIndex = segmentIndex,
    encodedCoords = encodedCoords,
    minLat = minLat,
    maxLat = maxLat,
    minLng = minLng,
    maxLng = maxLng,
)

fun LinePolyline.toEntity(): LinePolylineEntity = LinePolylineEntity(
    id = id,
    lineId = lineId,
    segmentIndex = segmentIndex,
    encodedCoords = encodedCoords,
    minLat = minLat,
    maxLat = maxLat,
    minLng = minLng,
    maxLng = maxLng,
)
