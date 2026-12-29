package io.github.myurar1a.moyorie.core.database

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.myurar1a.moyorie.core.database.backup.BackupManager
import io.github.myurar1a.moyorie.core.database.backup.BackupRestoreMode
import io.github.myurar1a.moyorie.core.database.backup.CsvColumnMapping
import io.github.myurar1a.moyorie.core.database.backup.CsvStationImporter
import io.github.myurar1a.moyorie.core.database.preferences.AppSettingsDataStore
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.database.station.DbMetadataEntity
import io.github.myurar1a.moyorie.core.database.station.LineEntity
import io.github.myurar1a.moyorie.core.database.station.LinePolylineEntity
import io.github.myurar1a.moyorie.core.database.station.StationDatabase
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.database.station.StationEntity
import io.github.myurar1a.moyorie.core.database.station.StationLineEntity
import io.github.myurar1a.moyorie.core.database.station.toDomain
import io.github.myurar1a.moyorie.core.database.user.TrackLogMaintenanceManager
import io.github.myurar1a.moyorie.core.database.user.TrackPointEntity
import io.github.myurar1a.moyorie.core.database.user.UserDatabase
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.model.AccessSource
import io.github.myurar1a.moyorie.core.model.AppSettings
import io.github.myurar1a.moyorie.core.model.DbMetadata
import io.github.myurar1a.moyorie.core.model.HudAnchorEdge
import io.github.myurar1a.moyorie.core.model.Station
import io.github.myurar1a.moyorie.core.model.TrackingState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
import java.nio.charset.Charset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DatabaseLayerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun stationDatabaseExportsMatchingIdentityHashAndHandlesBackslashPolylines() = runTest {
        val dbFile = tempFolder.newFile("station_test.db").apply { delete() }
        val db = StationDatabaseHolder.openStagingBuilder(context, dbFile)
        val encodedWithBackslash = """iykuEesznYHv@bAdLzBjV\fD"""
        try {
            val dao = db.stationDao()
            dao.replaceAll(
                metadata = DbMetadataEntity(
                    versionTag = "v20261225",
                    extraVersionTag = null,
                    sourceRepo = DbMetadata.DEFAULT_SOURCE_REPO,
                    licenseSummary = DbMetadata.DEFAULT_LICENSE_SUMMARY,
                    stationCount = 1,
                    extraStationCount = 0,
                    lineCount = 1,
                    updatedAt = 1_798_156_800_000L,
                ),
                lines = listOf(
                    LineEntity("585", "1002", "東海道新幹線", "とうかいどうしんかんせん", "JR東海", "#0000FF", 1, 17, 0),
                ),
                stations = listOf(
                    StationEntity(
                        stationId = "1",
                        sourceCode = "1110101",
                        groupCode = null,
                        name = "函館",
                        nameKana = "はこだて",
                        searchText = StationSearchNormalizer.buildStationSearchText("函館", "函館", "はこだて"),
                        lat = 41.773709,
                        lng = 140.726413,
                        prefectureCode = 1,
                        isEkimemoActive = 1,
                        isRealClosed = 0,
                        primaryLineId = "585",
                        primaryLineName = "東海道新幹線",
                        lineCount = 1,
                    ),
                ),
                stationLines = listOf(StationLineEntity("1", "585", 0, 0)),
                polylines = listOf(
                    LinePolylineEntity(
                        lineId = "585",
                        segmentIndex = 0,
                        encodedCoords = encodedWithBackslash,
                        minLat = 35.12625,
                        maxLat = 35.12741,
                        minLng = 138.90698,
                        maxLng = 138.91395,
                    ),
                ),
            )

            assertEquals("ok", db.quickCheck())
            val polys = dao.getPolylinesInBounds(35.0, 36.0, 138.0, 139.0)
            assertEquals(1, polys.size)
            assertEquals(encodedWithBackslash, polys.first().encodedCoords)

            // Verify room_master_table identity_hash matches exported Room schema JSON
            val cursor = db.openHelper.readableDatabase.query("SELECT identity_hash FROM room_master_table WHERE id = 42")
            cursor.use {
                assertTrue(it.moveToFirst())
                val dbHash = it.getString(0)
                val schemaFile = File("schemas/io.github.myurar1a.moyorie.core.database.station.StationDatabase/1.json")
                if (schemaFile.isFile) {
                    val schemaJson = Json.parseToJsonElement(schemaFile.readText()).jsonObject
                    val expectedHash = schemaJson["database"]!!.jsonObject["identityHash"]!!.jsonPrimitive.content
                    assertEquals(expectedHash, dbHash)
                } else {
                    assertTrue(dbHash.isNotBlank())
                }
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun stationDatabaseHolderAtomicSwapRemovesSidecarsAndPreservesUserDb() = runTest {
        val dbDir = tempFolder.newFolder("dbs")
        val stationFile = File(dbDir, "station.db")
        val stagingFile = File(dbDir, "station_staging.db")

        val userDb = UserDatabase.create(context, File(dbDir, "user.db").absolutePath)
        val holder = StationDatabaseHolder(context, dbFile = stationFile)
        try {
            userDb.userDao().upsertAccess(
                stationId = "1",
                eventTimestampMs = 1_000L,
                accessSource = AccessSource.MANUAL,
                stationNameSnapshot = "函館",
                lineNameSnapshot = "JR函館本線",
                latSnapshot = 41.77,
                lngSnapshot = 140.72,
                nowMs = 1_000L,
            )

            // Simulate stale sidecar files next to station.db
            val wal = File("${stationFile.absolutePath}-wal").apply { writeText("stale") }
            val shm = File("${stationFile.absolutePath}-shm").apply { writeText("stale") }
            val journal = File("${stationFile.absolutePath}-journal").apply { writeText("stale") }

            val staging = StationDatabaseHolder.openStagingBuilder(context, stagingFile)
            staging.stationDao().replaceAll(
                metadata = DbMetadataEntity(1, "v20261225", null, "repo", "CC BY-SA 4.0", 1, 0, 1, 999L),
                lines = listOf(LineEntity("1", "11101", "JR函館本線", "はこだてほんせん", "JR北海道", "#0072BC", 1, 1, 0)),
                stations = listOf(StationEntity("1", "1110101", null, "函館", "はこだて", "函館 はこだて", 41.77, 140.72, 1, 1, 0, "1", "JR函館本線", 1)),
                stationLines = listOf(StationLineEntity("1", "1", 0, 0)),
                polylines = emptyList(),
            )
            staging.close()

            assertEquals(0L, holder.stationDataVersion.value)
            holder.swapFromStaging(stagingFile)
            assertEquals(1L, holder.stationDataVersion.value)
            assertFalse(wal.exists())
            assertFalse(shm.exists())
            assertFalse(journal.exists())

            val meta = holder.withReadLockSuspend { it.getMetadata() }
            assertEquals("v20261225", meta?.versionTag)

            // user.db unaffected by station.db swap
            assertEquals(1, userDb.userDao().countActiveAccesses())
        } finally {
            holder.close()
            userDb.close()
        }
    }

    @Test
    fun userDaoEnforcesLogicalDeleteAndFreshReviveUpsert() = runTest {
        val userDb = Room.inMemoryDatabaseBuilder(context, UserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = userDb.userDao()
            dao.upsertAccess("1", 1000L, AccessSource.AUTO, "旧駅名", "旧線", 35.0, 139.0, 1000L)
            dao.upsertAccess("1", 2000L, AccessSource.MANUAL, "更新駅名", "旧線", 35.0, 139.0, 2000L)
            assertEquals(2, dao.getActiveAccess("1")!!.accessCount)
            assertEquals(1000L, dao.getActiveAccess("1")!!.firstAccessedAt)
            assertEquals(AccessSource.AUTO.code, dao.getActiveAccess("1")!!.accessSource)

            // Logical delete hides from ALL normal queries
            dao.softDeleteAccess("1", 3000L)
            assertEquals(0, dao.countActiveAccesses())
            assertNull(dao.getActiveAccess("1"))
            assertTrue(dao.getAllActiveAccesses().isEmpty())

            // Reviving resets completely (does NOT inherit old count or firstAccessedAt)
            dao.upsertAccess("1", 5000L, AccessSource.MANUAL, "新駅名", "新線", 35.1, 139.1, 5000L)
            val revived = dao.getActiveAccess("1")!!
            assertEquals(5000L, revived.firstAccessedAt)
            assertEquals(5000L, revived.lastAccessedAt)
            assertEquals(1, revived.accessCount)
            assertEquals(AccessSource.MANUAL.code, revived.accessSource)
            assertEquals("新駅名", revived.stationNameSnapshot)

            // Target station revive resets createdAt/alertEnabled/memo/radius
            dao.upsertTarget("10", false, 300, "old", "駅A", 35.0, 139.0, 1000L)
            dao.softDeleteTarget("10", 2000L)
            assertEquals(0, dao.countActiveTargets())
            dao.upsertTarget("10", false, 800, "new", "駅A改", 35.2, 139.2, 4000L)
            val revivedTarget = dao.getActiveTarget("10")!!
            assertEquals(1, revivedTarget.alertEnabled)
            assertEquals(4000L, revivedTarget.createdAt)
            assertEquals(800, revivedTarget.alertRadiusMeters)
            assertEquals("new", revivedTarget.memo)
        } finally {
            userDb.close()
        }
    }

    @Test
    fun backupSeparatesDeviceLocalStateAndSupportsMergeAndOverwrite() = runTest {
        val prefsDir = tempFolder.newFolder("prefs")
        val settingsDs = AppSettingsDataStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) {
                File(prefsDir, AppSettingsDataStore.FILE_NAME)
            },
        )
        val localDs = DeviceLocalStateDataSource(
            PreferenceDataStoreFactory.create(scope = backgroundScope) {
                File(prefsDir, DeviceLocalStateDataSource.FILE_NAME)
            },
        )
        val userDb = Room.inMemoryDatabaseBuilder(context, UserDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            settingsDs.set(AppSettings(nearbyStationCount = 20, includeExtraDataset = true))
            localDs.updateHudPosition(HudAnchorEdge.START, 0.2f, 0.7f, true)
            userDb.userDao().upsertAccess("1", 5000L, AccessSource.AUTO, "函館", "JR函館本線", 41.77, 140.72, 5000L)
            userDb.userDao().upsertAccess("2", 6000L, AccessSource.AUTO, "削除済駅", "線", 41.0, 140.0, 6000L)
            userDb.userDao().softDeleteAccess("2", 7000L)
            userDb.userDao().insertTrackPoints(
                listOf(TrackPointEntity(sessionId = "s1", recordedAt = 1000L, lat = 35.0, lng = 139.0, accuracyMeters = 10f, speedMps = null, nearestStationId = "1")),
            )

            val backup = BackupManager(userDb.userDao(), settingsDs)
            val exported = backup.exportJson("v20261225", 10_000L)
            assertTrue(exported.contains("\"station_id\": \"1\""))
            assertFalse(exported.contains("削除済駅"))
            assertFalse(exported.contains("miniHudAnchorEdge"))
            assertFalse(exported.contains("miniHudPosXRatio"))
            assertFalse(exported.contains("miniHudPosYRatio"))
            assertFalse(exported.contains("miniHudCollapsed"))
            assertFalse(exported.contains("pendingVacuumDeletedTrackCount"))
            assertFalse(exported.contains("lastTrackVacuumAtMs"))
            assertFalse(exported.contains("track_points"))

            // Unknown key tolerance + merge older firstAccessedAt
            userDb.userDao().upsertAccess("1", 8000L, AccessSource.AUTO, "函館", "JR函館本線", 41.77, 140.72, 8000L)
            val withUnknown = exported.replace("\"backup_schema_version\": 1,", "\"backup_schema_version\": 1,\n  \"future_field\": true,")
            backup.restoreJson(withUnknown, BackupRestoreMode.MERGE, 12_000L)
            assertEquals(5000L, userDb.userDao().getActiveAccess("1")!!.firstAccessedAt)
            assertEquals(8000L, userDb.userDao().getActiveAccess("1")!!.lastAccessedAt)
            assertEquals(20, settingsDs.get().nearbyStationCount)
            // DeviceLocalState untouched
            assertEquals(HudAnchorEdge.START, localDs.get().miniHudAnchorEdge)

            // Overwrite restores only backed-up records
            userDb.userDao().upsertAccess("99", 9000L, AccessSource.MANUAL, "余計駅", "線", 35.0, 139.0, 9000L)
            backup.restoreJson(withUnknown, BackupRestoreMode.OVERWRITE, 13_000L)
            assertNotNull(userDb.userDao().getActiveAccess("1"))
            assertNull(userDb.userDao().getActiveAccess("99"))
        } finally {
            userDb.close()
        }
    }

    @Test
    fun trackLogMaintenanceTriggersVacuumAndResetsCounter() = runTest {
        val prefsDir = tempFolder.newFolder("track_prefs")
        val localDs = DeviceLocalStateDataSource(
            PreferenceDataStoreFactory.create(scope = backgroundScope) {
                File(prefsDir, DeviceLocalStateDataSource.FILE_NAME)
            },
        )
        val userDb = UserDatabase.create(context, tempFolder.newFile("track.db").apply { delete() }.absolutePath)
        try {
            val manager = TrackLogMaintenanceManager(userDb, localDs)
            val now = 10_000_000_000L
            val points = (1..1_200).map { i ->
                TrackPointEntity(
                    sessionId = "s",
                    recordedAt = now - i * 1_000L,
                    lat = 35.0,
                    lng = 139.0,
                    accuracyMeters = 10f,
                    speedMps = 1f,
                    nearestStationId = "1",
                )
            }
            userDb.userDao().insertTrackPoints(points)
            assertEquals(1_200L * 128L, manager.estimateUsedBytes())

            // Manual delete >= 1000 triggers VACUUM and resets counter
            val manual = manager.deleteAllManually(now)
            assertEquals(1_200, manual.deletedRows)
            assertTrue(manual.vacuumExecuted)
            assertEquals(0, localDs.get().pendingVacuumDeletedTrackCount)
            assertEquals(now, localDs.get().lastTrackVacuumAtMs)

            // Running mode does not vacuum at 10,000, only at >= 50,000
            localDs.addPendingVacuumDeletedCount(10_500)
            val duringRunning = manager.pruneAndMaybeVacuum(-1, -1, TrackingState.Running, now + 100)
            assertFalse(duringRunning.vacuumExecuted)
            assertEquals(10_500, duringRunning.pendingVacuumCountAfter)

            val whenPaused = manager.pruneAndMaybeVacuum(-1, -1, TrackingState.Paused, now + 200)
            assertTrue(whenPaused.vacuumExecuted)
            assertEquals(0, whenPaused.pendingVacuumCountAfter)
        } finally {
            userDb.close()
        }
    }

    @Test
    fun csvImporterDetectsEncodingsAndResolvesViaPipeline() = runTest {
        val importer = CsvStationImporter()
        val fukushima1 = StationEntity("852", "100409", null, "福島(福島)", "ふくしま", StationSearchNormalizer.buildStationSearchText("福島(福島)", "福島", "ふくしま"), 37.7541, 140.4596, 7, 1, 0, "10", "JR東北本線", 1).toDomain()
        val fukushima2 = StationEntity("999", "1162302", null, "福島(大阪)", "ふくしま", StationSearchNormalizer.buildStationSearchText("福島(大阪)", "福島", "ふくしま"), 34.6972, 135.4867, 27, 1, 0, "20", "JR大阪環状線", 1).toDomain()
        val hakodate = StationEntity("1", "1110101", null, "函館", "はこだて", StationSearchNormalizer.buildStationSearchText("函館", "函館", "はこだて"), 41.7737, 140.7264, 1, 1, 0, "30", "JR函館本線", 1).toDomain()
        val stations = listOf(fukushima1, fukushima2, hakodate)

        val csvText = """
            id,code,name,line,lat,lng,ts,count
            1,,ダミー,,0,0,1000,2
            ,1110101,ダミー2,,0,0,2000,1
            ,,福島,大阪環状線,,,3000,1
            ,,福島,,,,4000,1
            ,,不明,,, ,5000,1
        """.trimIndent()
        val utf8BomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + csvText.toByteArray(Charsets.UTF_8)
        val mapping = CsvColumnMapping(
            stationIdCol = 0,
            sourceCodeCol = 1,
            stationNameCol = 2,
            lineNameCol = 3,
            latCol = 4,
            lngCol = 5,
            accessedAtCol = 6,
            accessCountCol = 7,
        )
        val plan = importer.planImport(utf8BomBytes, mapping, stations, defaultTimestampMs = 0L)
        assertEquals("UTF-8-BOM", plan.charsetName)
        assertEquals(3, plan.resolved.size) // id=1, code=1110101, original_name+line=福島(大阪)
        assertEquals(1, plan.needsReview.size) // ambiguous 福島
        assertEquals(1, plan.unresolved.size)

        // CP932 (Shift_JIS) detection
        val cp932Bytes = "駅名\n函館\n".toByteArray(Charset.forName("MS932"))
        val preview = importer.preview(cp932Bytes)
        assertEquals("MS932", preview.charsetName)
        assertEquals("函館", preview.rows[1][0])
    }

    @Test
    fun stationDatabaseHolderHandlesCrossThreadSuspendReadsAndConcurrentSwap() = runTest {
        val dbDir = tempFolder.newFolder("concurrent_dbs")
        val stationFile = File(dbDir, "station.db")
        val holder = StationDatabaseHolder(context, dbFile = stationFile)
        try {
            // Seed initial station DB v1
            val staging1 = File(dbDir, "staging_v1.db")
            StationDatabaseHolder.openStagingBuilder(context, staging1).let { s ->
                s.stationDao().replaceAll(
                    metadata = DbMetadataEntity(1, "v1", null, "repo", "CC BY-SA 4.0", 1, 0, 1, 1L),
                    lines = listOf(LineEntity("1", "11101", "線1", "せん1", null, null, 1, 1, 0)),
                    stations = listOf(StationEntity("1", "1110101", null, "駅1", "えき1", "駅1 えき1", 41.7, 140.7, 1, 1, 0, "1", "線1", 1)),
                    stationLines = listOf(StationLineEntity("1", "1", 0, 0)),
                    polylines = emptyList(),
                )
                s.close()
            }
            holder.swapFromStaging(staging1)

            // Prepare v2 staging file before launching concurrent readers + writer swap
            val staging2 = File(dbDir, "staging_v2.db")
            StationDatabaseHolder.openStagingBuilder(context, staging2).let { s ->
                s.stationDao().replaceAll(
                    metadata = DbMetadataEntity(1, "v2", null, "repo", "CC BY-SA 4.0", 1, 0, 1, 2L),
                    lines = listOf(LineEntity("1", "11101", "線1", "せん1", null, null, 1, 1, 0)),
                    stations = listOf(StationEntity("1", "1110101", null, "駅1改", "えき1", "駅1改 えき1", 41.7, 140.7, 1, 1, 0, "1", "線1", 1)),
                    stationLines = listOf(StationLineEntity("1", "1", 0, 0)),
                    polylines = emptyList(),
                )
                s.close()
            }

            // Force suspension & thread switches across Dispatchers.Default and Dispatchers.IO
            val jobs = (0 until 12).map { idx ->
                async(if (idx % 2 == 0) Dispatchers.Default else Dispatchers.IO) {
                    repeat(5) {
                        val tag = holder.withReadLockSuspend { dao ->
                            yield()
                            withContext(Dispatchers.Default) {
                                yield()
                                dao.getMetadata()?.versionTag
                            }
                        }
                        assertTrue(tag == "v1" || tag == "v2")
                    }
                }
            }
            val swapJob = async(Dispatchers.IO) {
                holder.swapFromStaging(staging2)
            }
            (jobs + swapJob).awaitAll()

            assertEquals("v2", holder.withReadLockSuspend { it.getMetadata()?.versionTag })
            assertEquals("ok", holder.quickCheck())
        } finally {
            holder.close()
        }
    }

    @Test
    fun appSettingsDataStoreMigratesLegacyDarkStyleUrlOnReadAndUpdateWithoutTouchingAutoFill() = runTest {
        val prefsFile = tempFolder.newFile("legacy_settings.preferences_pb").apply { delete() }
        val ds = PreferenceDataStoreFactory.create(scope = backgroundScope) { prefsFile }
        val store = AppSettingsDataStore(ds)

        store.set(
            AppSettings(
                autoFillEnabled = false,
                darkStyleUrl = AppSettings.LEGACY_BUGGY_DARK_STYLE_URL,
            ),
        )
        val afterRead = store.get()
        assertEquals(AppSettings.DEFAULT_DARK_STYLE_URL, afterRead.darkStyleUrl)
        assertFalse(afterRead.autoFillEnabled)

        store.update { it.copy(showVoronoi = false) }
        val afterUpdate = store.get()
        assertEquals(AppSettings.DEFAULT_DARK_STYLE_URL, afterUpdate.darkStyleUrl)
        assertFalse(afterUpdate.autoFillEnabled)
        assertFalse(afterUpdate.showVoronoi)
    }
}
