package io.github.myurar1a.moyorie.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.myurar1a.moyorie.core.database.backup.BackupManager
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.CsvColumnMapping
import io.github.myurar1a.moyorie.core.database.backup.CsvStationImporter
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import io.github.myurar1a.moyorie.core.model.AccessFacts
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.NewStationClassifier
import io.github.myurar1a.moyorie.core.model.NewStationEvent
import io.github.myurar1a.moyorie.core.model.NewStationState
import io.github.myurar1a.moyorie.core.model.Station
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NewStationRecordsTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    /** Epoch millis for a wall-clock time in Asia/Tokyo. */
    private fun jst(year: Int, month: Int, day: Int, hour: Int = 12, minute: Int = 0, second: Int = 0): Long =
        LocalDateTime.of(year, month, day, hour, minute, second)
            .atZone(NewStationClassifier.ZONE).toInstant().toEpochMilli()

    private fun inMemoryDb(): UserDatabase =
        Room.inMemoryDatabaseBuilder(context, UserDatabase::class.java)
            .allowMainThreadQueries()
            .build()

    private fun station(id: String) = Station(
        stationId = id,
        sourceCode = "code$id",
        name = "駅$id",
        nameKana = "えき$id",
        searchText = "駅$id えき$id",
        lat = 35.0,
        lng = 139.0,
        prefectureCode = 13,
        isEkimemoActive = true,
        isRealClosed = false,
        primaryLineId = "1",
        primaryLineName = "線",
        lineCount = 1,
    )

    @Test
    fun classifierBoundariesMonthDayAndUnknown() {
        val now = jst(2026, 12, 1, 0, 30)
        // Never accessed -> red candidate.
        assertEquals(NewStationState.RED_CANDIDATE, NewStationClassifier.stateAt(null, now))
        assertEquals(NewStationEvent.RED, NewStationClassifier.eventAt(null, now))
        // Accessed last month (Nov 30 23:59 JST) -> yellow on Dec 1.
        val lastMonth = AccessFacts(jst(2026, 11, 30, 23, 59), jst(2026, 11, 30, 23, 59))
        assertEquals(NewStationState.YELLOW_CANDIDATE, NewStationClassifier.stateAt(lastMonth, now))
        assertEquals(NewStationEvent.YELLOW, NewStationClassifier.eventAt(lastMonth, now))
        // Accessed earlier today -> already accessed.
        val today = AccessFacts(jst(2026, 11, 1), jst(2026, 12, 1, 0, 1))
        assertEquals(NewStationState.ACCESSED_TODAY, NewStationClassifier.stateAt(today, now))
        assertEquals(NewStationEvent.NONE, NewStationClassifier.eventAt(today, now))
        // Accessed this month but not today -> today candidate.
        val dec2 = jst(2026, 12, 2, 0, 1)
        assertEquals(NewStationState.TODAY_CANDIDATE, NewStationClassifier.stateAt(today, dec2))
        assertEquals(NewStationEvent.TODAY, NewStationClassifier.eventAt(today, dec2))
        // Unknown date sentinel.
        val unknown = AccessFacts(0L, 0L)
        assertEquals(NewStationState.ACCESSED_UNKNOWN_DATE, NewStationClassifier.stateAt(unknown, now))
        assertEquals(NewStationEvent.NONE, NewStationClassifier.eventAt(unknown, now))
        // Month key is Asia/Tokyo, not UTC: Dec 1 00:30 JST is Nov 30 UTC.
        assertEquals("2026-12", NewStationClassifier.yearMonthKey(now))
    }

    @Test
    fun upsertReturnsEventsWritesMonthsAndLinksDeleteRevive() = runTest {
        val db = inMemoryDb()
        try {
            val dao = db.userDao()
            // First ever access in November -> RED.
            assertEquals(
                NewStationEvent.RED,
                dao.upsertAccess("1", jst(2026, 11, 15), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 11, 15)),
            )
            // Same day again -> NONE, month count advances.
            assertEquals(
                NewStationEvent.NONE,
                dao.upsertAccess("1", jst(2026, 11, 15, 18), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 11, 15, 18)),
            )
            // Next day, same month -> TODAY.
            assertEquals(
                NewStationEvent.TODAY,
                dao.upsertAccess("1", jst(2026, 11, 16), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 11, 16)),
            )
            // Next month -> YELLOW.
            assertEquals(
                NewStationEvent.YELLOW,
                dao.upsertAccess("1", jst(2026, 12, 1), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 12, 1)),
            )
            var months = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-11", "2026-12"), months.map { it.yearMonth })
            assertEquals(3, months[0].accessCount)
            assertEquals(jst(2026, 11, 15), months[0].firstAccessedAt)
            assertEquals(1, months[1].accessCount)
            assertTrue(months.all { it.isInferred == 0 })

            // Manual re-record of an accessed station: last/count advance,
            // first is kept, event classified from the pre-state.
            assertEquals(
                NewStationEvent.TODAY,
                dao.recordManualAccess("1", "駅1", "線", 35.0, 139.0, jst(2026, 12, 2)),
            )
            val access = dao.getActiveAccess("1")!!
            assertEquals(jst(2026, 11, 15), access.firstAccessedAt)
            assertEquals(jst(2026, 12, 2), access.lastAccessedAt)
            assertEquals(5, access.accessCount)
            assertEquals(AccessFacts(access.firstAccessedAt, access.lastAccessedAt), dao.getAccessFacts("1"))
            assertEquals(setOf("1"), dao.getAllAccessFacts().keys)

            // Delete hides month rows too; revive resets the event month and
            // does not resurrect erased months.
            dao.softDeleteAccess("1", jst(2026, 12, 3))
            assertTrue(dao.getAllActiveAccessMonths().isEmpty())
            assertEquals(
                NewStationEvent.RED,
                dao.recordManualAccess("1", "駅1", "線", 35.0, 139.0, jst(2026, 12, 4)),
            )
            months = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-12"), months.map { it.yearMonth })
            assertEquals(1, months[0].accessCount)
            assertEquals(jst(2026, 12, 4), months[0].firstAccessedAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun monthlySummaryCountsRedYellowAndUnknown() = runTest {
        val db = inMemoryDb()
        try {
            val dao = db.userDao()
            // Red: first accessed this month.
            dao.upsertAccess("red", jst(2026, 12, 2), AccessSource.AUTO, "赤", "線", 35.0, 139.0, jst(2026, 12, 2))
            // Yellow: first accessed in November, again in December.
            dao.upsertAccess("yellow", jst(2026, 11, 20), AccessSource.AUTO, "黄", "線", 35.0, 139.0, jst(2026, 11, 20))
            dao.upsertAccess("yellow", jst(2026, 12, 3), AccessSource.AUTO, "黄", "線", 35.0, 139.0, jst(2026, 12, 3))
            // Accessed only in November: not counted this month.
            dao.upsertAccess("old", jst(2026, 11, 10), AccessSource.AUTO, "旧", "線", 35.0, 139.0, jst(2026, 11, 10))
            // Unknown date, then accessed this month: counted as accessed,
            // but neither red nor yellow.
            dao.upsertAccess("unknown", 0L, AccessSource.CSV_IMPORT, "不明", "線", 35.0, 139.0, jst(2026, 12, 1), isMergeImport = true)
            dao.upsertAccess("unknown", jst(2026, 12, 4), AccessSource.AUTO, "不明", "線", 35.0, 139.0, jst(2026, 12, 4))
            assertEquals(0L, dao.getActiveAccess("unknown")!!.firstAccessedAt)

            val summary = dao.getMonthlyAccessSummary(jst(2026, 12, 15))
            assertEquals("2026-12", summary.yearMonth)
            assertEquals(1, summary.redNewCount)
            assertEquals(1, summary.yellowNewCount)
            assertEquals(3, summary.accessedThisMonthCount)
        } finally {
            db.close()
        }
    }

    @Test
    fun migration1To2BackfillsInferredMonths() = runTest {
        val dbFile = File(tempFolder.newFolder("mig"), "user.db")
        // Build a v1 user.db exactly as schema 1.json describes.
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { sqlite ->
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `station_accesses` (`station_id` TEXT NOT NULL, " +
                    "`first_accessed_at` INTEGER NOT NULL, `last_accessed_at` INTEGER NOT NULL, " +
                    "`access_count` INTEGER NOT NULL DEFAULT 1, `access_source` INTEGER NOT NULL, " +
                    "`station_name_snapshot` TEXT NOT NULL, `line_name_snapshot` TEXT NOT NULL, " +
                    "`lat_snapshot` REAL NOT NULL, `lng_snapshot` REAL NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, `is_deleted` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`station_id`))",
            )
            sqlite.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_accesses_active` ON `station_accesses` " +
                    "(`is_deleted`, `last_accessed_at`)",
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `target_stations` (`station_id` TEXT NOT NULL, " +
                    "`alert_enabled` INTEGER NOT NULL DEFAULT 1, `alert_radius_meters` INTEGER, " +
                    "`memo` TEXT, `station_name_snapshot` TEXT NOT NULL, `lat_snapshot` REAL NOT NULL, " +
                    "`lng_snapshot` REAL NOT NULL, `created_at` INTEGER NOT NULL, " +
                    "`updated_at` INTEGER NOT NULL, `is_deleted` INTEGER NOT NULL DEFAULT 0, " +
                    "PRIMARY KEY(`station_id`))",
            )
            sqlite.execSQL(
                "CREATE TABLE IF NOT EXISTS `track_points` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`session_id` TEXT NOT NULL, `recorded_at` INTEGER NOT NULL, `lat` REAL NOT NULL, " +
                    "`lng` REAL NOT NULL, `accuracy_meters` REAL NOT NULL, `speed_mps` REAL, " +
                    "`nearest_station_id` TEXT)",
            )
            sqlite.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_track_recorded_at` ON `track_points` (`recorded_at`)",
            )
            sqlite.execSQL(
                "CREATE INDEX IF NOT EXISTS `idx_track_session` ON `track_points` (`session_id`, `recorded_at`)",
            )
            fun insert(id: String, first: Long, last: Long, count: Int, deleted: Int) {
                sqlite.execSQL(
                    "INSERT INTO station_accesses VALUES (?, ?, ?, ?, 0, '駅', '線', 35.0, 139.0, ?, ?)",
                    arrayOf<Any>(id, first, last, count, last, deleted),
                )
            }
            insert("span", jst(2026, 11, 15), jst(2026, 12, 2), 5, 0)
            insert("same", jst(2026, 12, 1), jst(2026, 12, 20), 3, 0)
            insert("unknown", 0L, 0L, 1, 0)
            insert("deleted", jst(2026, 10, 5), jst(2026, 12, 5), 2, 1)
            // Dec 1 00:30 JST is still November in UTC; month must be JST.
            insert("boundary", jst(2026, 12, 1, 0, 30), jst(2026, 12, 1, 0, 30), 1, 0)
            sqlite.version = 1
        }

        val db = UserDatabase.create(context, dbFile.absolutePath)
        try {
            val dao = db.userDao()
            val span = dao.getActiveAccessMonthsForStation("span")
            assertEquals(listOf("2026-11", "2026-12"), span.map { it.yearMonth })
            assertTrue(span.all { it.isInferred == 1 && it.accessCount == 1 })
            val same = dao.getActiveAccessMonthsForStation("same")
            assertEquals(1, same.size)
            assertEquals(3, same[0].accessCount)
            assertTrue(dao.getActiveAccessMonthsForStation("unknown").isEmpty())
            // Deleted access: month rows exist but are logically deleted.
            assertTrue(dao.getActiveAccessMonthsForStation("deleted").isEmpty())
            assertEquals("2026-12", dao.getActiveAccessMonthsForStation("boundary").single().yearMonth)
            db.openHelper.readableDatabase.query(
                "SELECT COUNT(*) FROM station_access_months WHERE station_id = 'deleted' AND is_deleted = 1",
            ).use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals(2, cursor.getInt(0))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun csvTimestampParserFormats() {
        val parse = CsvStationImporter::parseCsvTimestampMs
        assertEquals(jst(2026, 12, 30, 0, 0), parse("2026/12/30"))
        assertEquals(jst(2026, 12, 30, 0, 0), parse("2026-12-30"))
        assertEquals(jst(2026, 1, 5, 0, 0), parse("2026/1/5"))
        assertEquals(jst(2026, 12, 30, 13, 45), parse("2026/12/30 13:45"))
        assertEquals(jst(2026, 12, 30, 13, 45, 30), parse("2026-12-30 13:45:30"))
        assertEquals(jst(2026, 12, 30, 13, 45, 30), parse("2026-12-30T13:45:30"))
        assertEquals(jst(2026, 12, 30, 13, 45, 30), parse("2026-12-30T13:45:30+09:00"))
        assertEquals(jst(2026, 12, 30, 13, 45, 30), parse("2026-12-30T04:45:30Z"))
        assertEquals(jst(2026, 12, 30, 0, 0), parse("20261230"))
        assertEquals(jst(2026, 12, 30, 0, 0), parse("2026年12月30日"))
        assertEquals(1_798_500_000_000L, parse("1798500000000"))
        assertEquals(1_798_500_000_000L, parse("1798500000"))
        assertNull(parse(""))
        assertNull(parse("  "))
        assertNull(parse("不明"))
        assertNull(parse("2026/13/40"))
        assertNull(parse("30/12/2026"))
    }

    @Test
    fun csvImportUnknownDateMultiMonthAndBreakdown() = runTest {
        val db = inMemoryDb()
        try {
            val dao = db.userDao()
            // Pre-existing: station 2 accessed in October.
            dao.upsertAccess("2", jst(2026, 10, 10), AccessSource.AUTO, "駅2", "線", 35.0, 139.0, jst(2026, 10, 10))

            val csv = """
                id,ts,count
                1,2026/12/05,2
                1,2026/11/03,1
                2,2026/12/01,1
                3,,1
                4,解釈不能,1
            """.trimIndent()
            val importer = CsvStationImporter()
            val plan = importer.planImport(
                csv.toByteArray(Charsets.UTF_8),
                CsvColumnMapping(stationIdCol = 0, accessedAtCol = 1, accessCountCol = 2),
                listOf(station("1"), station("2"), station("3"), station("4")),
                defaultTimestampMs = jst(2026, 12, 30),
            )
            assertEquals(5, plan.resolved.size)
            // Unknown dates stay 0, never the import timestamp.
            assertEquals(2, plan.resolved.count { it.accessedAtMs == 0L })

            val result = importer.commitResolved(plan.resolved, db, jst(2026, 12, 30))
            assertEquals(5, result.importedRowCount)
            // Station 1 first-ever in November (rows reordered) and yellow
            // again in December; station 2 yellow in December. Unknown
            // rows produce no event.
            assertEquals(1, result.redNewCount)
            assertEquals(2, result.yellowNewCount)
            assertEquals(0, result.todayNewCount)
            assertEquals(2, result.unknownDateCount)

            // Same station across months gets a month row per month.
            val months1 = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-11", "2026-12"), months1.map { it.yearMonth })
            assertEquals(jst(2026, 11, 3, 0), dao.getActiveAccess("1")!!.firstAccessedAt)
            assertEquals(jst(2026, 12, 5, 0), dao.getActiveAccess("1")!!.lastAccessedAt)

            // Unknown-date stations: 0 sentinel, no month rows.
            for (id in listOf("3", "4")) {
                val access = dao.getActiveAccess(id)!!
                assertEquals(0L, access.firstAccessedAt)
                assertEquals(0L, access.lastAccessedAt)
                assertTrue(dao.getActiveAccessMonthsForStation(id).isEmpty())
            }

            // Re-importing an unknown-date row over a known record must not
            // erase the known dates (0 excluded from min/max).
            val again = importer.planImport(
                "id,ts\n1,\n".toByteArray(Charsets.UTF_8),
                CsvColumnMapping(stationIdCol = 0, accessedAtCol = 1),
                listOf(station("1")),
            )
            importer.commitResolved(again.resolved, db, jst(2026, 12, 31))
            assertEquals(jst(2026, 11, 3, 0), dao.getActiveAccess("1")!!.firstAccessedAt)
            assertEquals(jst(2026, 12, 5, 0), dao.getActiveAccess("1")!!.lastAccessedAt)
        } finally {
            db.close()
        }
    }

    @Test
    fun backupRoundTripAccessMonthsAndLegacyInference() = runTest {
        val prefsDir = tempFolder.newFolder("backup_months_prefs")
        val settingsDs = AppSettingsDataStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) {
                File(prefsDir, AppSettingsDataStore.FILE_NAME)
            },
        )
        val db = inMemoryDb()
        try {
            val dao = db.userDao()
            dao.upsertAccess("1", jst(2026, 11, 15), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 11, 15))
            dao.upsertAccess("1", jst(2026, 11, 16), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 11, 16))
            dao.upsertAccess("1", jst(2026, 12, 2), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 12, 2))
            dao.upsertAccess("2", 0L, AccessSource.CSV_IMPORT, "駅2", "線", 35.0, 139.0, jst(2026, 12, 2), isMergeImport = true)

            val backup = BackupManager(db, settingsDs)
            val exported = backup.exportJson("v20261225", jst(2026, 12, 30))
            assertTrue(exported.contains("\"access_months\""))
            assertTrue(exported.contains("\"backup_schema_version\": 1"))

            // Overwrite into a state with extra records: months restored
            // exactly, extra station's months erased.
            dao.upsertAccess("99", jst(2026, 12, 10), AccessSource.MANUAL, "余計", "線", 35.0, 139.0, jst(2026, 12, 10))
            backup.restoreJson(exported, BackupRestoreMode.OVERWRITE, jst(2026, 12, 31))
            var months = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-11", "2026-12"), months.map { it.yearMonth })
            assertEquals(2, months[0].accessCount)
            assertTrue(dao.getActiveAccessMonthsForStation("2").isEmpty())
            assertTrue(dao.getActiveAccessMonthsForStation("99").isEmpty())
            assertEquals(0L, dao.getActiveAccess("2")!!.firstAccessedAt)

            // Legacy backup without access_months: inferred first/last months.
            val legacy = exported.replace(Regex(""",\s*"access_months": \[[\s\S]*?]\s*}"""), "\n}")
            assertTrue(!legacy.contains("access_months"))
            backup.restoreJson(legacy, BackupRestoreMode.OVERWRITE, jst(2027, 1, 5))
            months = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-11", "2026-12"), months.map { it.yearMonth })
            assertTrue(months.all { it.isInferred == 1 })

            // Merge union: earlier month-first and larger count win.
            dao.upsertAccess("1", jst(2026, 12, 20), AccessSource.AUTO, "駅1", "線", 35.0, 139.0, jst(2026, 12, 20))
            backup.restoreJson(exported, BackupRestoreMode.MERGE, jst(2027, 1, 6))
            months = dao.getActiveAccessMonthsForStation("1")
            assertEquals(listOf("2026-11", "2026-12"), months.map { it.yearMonth })
            assertEquals(2, months[0].accessCount)
            assertEquals(jst(2026, 12, 2), months[1].firstAccessedAt)
            assertEquals(2, months[1].accessCount)
            // The real (non-inferred) backup rows clear the inferred flag.
            assertTrue(months.all { it.isInferred == 0 })
        } finally {
            db.close()
        }
    }
}
