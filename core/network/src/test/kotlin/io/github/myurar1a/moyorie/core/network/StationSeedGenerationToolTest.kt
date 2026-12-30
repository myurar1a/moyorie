package io.github.myurar1a.moyorie.core.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Opt-in E2E tool & verifier using [StationSeedBuilder] and [StationDbZipParser] with real
 * `Seo-4d696b75/station_database` data. Skipped during normal offline unit test runs.
 *
 * Usage (generate `app/src/main/assets/db/station_seed.db` from live GitHub CDN):
 * ```
 * ./gradlew :core:network:testDebugUnitTest \
 *   --tests "*.StationSeedGenerationToolTest.generateAndVerifySeedDb" \
 *   -Dmoyorie.runSeedTool=true \
 *   --no-daemon
 * ```
 *
 * Usage (verify Plan B `out/extra/` real-data parse + merge without touching `station_seed.db`):
 * ```
 * ./gradlew :core:network:testDebugUnitTest \
 *   --tests "*.StationSeedGenerationToolTest.verifyLivePlanBExtraMerge" \
 *   -Dmoyorie.runExtraVerify=true \
 *   --no-daemon
 * ```
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StationSeedGenerationToolTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun generateAndVerifySeedDb() = runTest {
        assumeTrue(System.getProperty("moyorie.runSeedTool") == "true")

        val client = OkHttpClient()
        val etl = StationDbEtlClient(client, userAgent = "Moyorie-SeedBuilder/0.1.0")
        val versionTag = System.getProperty("moyorie.seedVersionTag")
            ?.takeIf { it.isNotBlank() }
            ?: run {
                val avail = etl.checkLatest(includeExtra = false) as LatestCheckResult.Available
                avail.mainVersionTag
            }
        val fixedTimestampMs = releaseDateUtcMidnightMs(versionTag)

        val mainZipPath = System.getProperty("moyorie.mainZipPath")?.takeIf { it.isNotBlank() }
        val mainZipBytes = if (mainZipPath != null) {
            File(mainZipPath).readBytes()
        } else {
            downloadBytes(client, "${StationDbEtlClient.DEFAULT_BASE_RAW_URL}/$versionTag/out/main/json.zip")
        }

        val companyCsvPath = System.getProperty("moyorie.companyCsvPath")?.takeIf { it.isNotBlank() }
        val companyCsvText = if (companyCsvPath != null) {
            File(companyCsvPath).readText(Charsets.UTF_8)
        } else {
            runCatching {
                String(
                    downloadBytes(client, "${StationDbEtlClient.DEFAULT_BASE_RAW_URL}/$versionTag/src/company.csv"),
                    Charsets.UTF_8,
                )
            }.getOrNull()
        }

        val repoRoot = findRepoRoot()
        val outputPath = System.getProperty("moyorie.seedOutputPath")?.takeIf { it.isNotBlank() }
        val outputFile = if (outputPath != null) {
            File(outputPath)
        } else {
            File(repoRoot, "app/src/main/assets/db/station_seed.db")
        }

        val built = StationSeedBuilder.buildSeedFromMainZip(
            context = context,
            mainZipStream = ByteArrayInputStream(mainZipBytes),
            outputFile = outputFile,
            versionTag = versionTag,
            fixedReleaseTimestampMs = fixedTimestampMs,
            companyCsvText = companyCsvText,
        )
        // Ensure no SQLite sidecar files remain in assets directory.
        StationDatabaseHolder.deleteSidecars(outputFile)

        // Comprehensive verification by reopening outputFile via StationDatabaseHolder
        val holder = StationDatabaseHolder(context, dbFile = outputFile)
        try {
            assertEquals("ok", holder.quickCheck())

            val schemaFile = File(
                repoRoot,
                "core/database/schemas/io.github.myurar1a.moyorie.core.database.station.StationDatabase/3.json",
            )
            assertTrue("Room schema JSON missing: ${schemaFile.absolutePath}", schemaFile.isFile)
            val expectedHash = json.parseToJsonElement(schemaFile.readText())
                .jsonObject["database"]!!.jsonObject["identityHash"]!!.jsonPrimitive.content

            val meta = holder.withReadLockSuspend { it.getMetadata() }
            assertNotNull(meta)
            assertEquals(versionTag, meta!!.versionTag)
            assertNull(meta.extraVersionTag)
            assertEquals(0, meta.extraStationCount)
            assertEquals(fixedTimestampMs, meta.updatedAt)
            assertTrue(meta.licenseSummary.contains("CC BY-SA 4.0"))

            val totalStations = holder.withReadLockSuspend { it.countStations() }
            val activeStations = holder.withReadLockSuspend { it.countActiveStations() }
            val extraStations = holder.withReadLockSuspend { it.countExtraStations() }
            val totalLines = holder.withReadLockSuspend { it.countLines() }
            val totalPolylines = holder.withReadLockSuspend { it.countPolylines() }
            val allStationLines = holder.withReadLockSuspend { it.getAllStationLines() }
            val allLines = holder.withReadLockSuspend { it.getAllLines() }
            val allStations = holder.withReadLockSuspend { it.getAllStations() }
            val allPolylines = holder.withReadLockSuspend {
                it.getPolylinesInBounds(-90.0, 90.0, -180.0, 180.0)
            }

            assertEquals(built.stations.size, totalStations)
            assertEquals(totalStations, activeStations)
            // Seed must carry the display-only attribute for every main
            // station (unknown included), so fresh installs need no refetch.
            val attrCoverage = holder.getEkimemoAttrCoverage()
            assertEquals(activeStations, attrCoverage.activeStationCount)
            assertEquals(activeStations, attrCoverage.attributedStationCount)
            assertTrue(!attrCoverage.needsSameVersionRefetch)
            assertEquals(0, extraStations)
            assertEquals(built.lines.size, totalLines)
            assertEquals(built.stationLines.size, allStationLines.size)
            assertEquals(built.polylines.size, totalPolylines)

            val closedStations = allStations.count { it.isRealClosed == 1 }
            val companyFilled = allLines.count { it.companyName != null }
            val colorNullLines = allLines.count { it.colorHex == null }
            val activeStationCountSum = allLines.sumOf { it.activeStationCount }
            val fukushima = allStations.firstOrNull { it.name == "福島(福島)" }
            assertNotNull(fukushima)
            assertTrue(fukushima!!.searchText.contains("福島"))

            // Verify backslash polylines round-trip through Room/SQLite intact
            val backslashPolys = allPolylines.filter { it.encodedCoords.contains('\\') }
            assertTrue("Expected polylines containing backslash", backslashPolys.isNotEmpty())
            var decodedPointsTotal = 0
            for (poly in allPolylines) {
                val decoded = PolylineCodec.decode(poly.encodedCoords)
                assertTrue(decoded.size >= 2)
                decodedPointsTotal += decoded.size
                // Verify segment bbox tightly wraps decoded points
                for (pt in decoded) {
                    assertTrue(pt.lat in (poly.minLat - 1e-5)..(poly.maxLat + 1e-5))
                    assertTrue(pt.lng in (poly.minLng - 1e-5)..(poly.maxLng + 1e-5))
                }
            }

            // Re-verify room_master_table identity_hash directly via SQLiteDatabase
            val rawDb = android.database.sqlite.SQLiteDatabase.openDatabase(
                outputFile.absolutePath,
                null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY,
            )
            val actualHash = rawDb.use { sdb ->
                sdb.rawQuery("SELECT identity_hash FROM room_master_table WHERE id = 42", null).use { c ->
                    assertTrue(c.moveToFirst())
                    c.getString(0)
                }
            }
            assertEquals("Room identity_hash mismatch!", expectedHash, actualHash)

            println("=== SEED DB VERIFICATION PASSED ===")
            println("file=${outputFile.absolutePath} (${outputFile.length()} bytes)")
            println("versionTag=$versionTag fixedUpdatedAtMs=$fixedTimestampMs")
            println("identityHash=$actualHash (matches StationDatabase/3.json)")
            println("stations=$totalStations (active=$activeStations, extra=0, realClosed=$closedStations)")
            println("lines=$totalLines (companyFilled=$companyFilled, colorNull=$colorNullLines)")
            println("stationLines=${allStationLines.size} activeStationCountSum=$activeStationCountSum")
            println("polylines=$totalPolylines (backslashCount=${backslashPolys.size}, decodedPoints=$decodedPointsTotal)")
        } finally {
            holder.close()
        }
        StationDatabaseHolder.deleteSidecars(outputFile)
        assertFalse(File("${outputFile.absolutePath}-wal").exists())
        assertFalse(File("${outputFile.absolutePath}-shm").exists())
        assertFalse(File("${outputFile.absolutePath}-journal").exists())
    }

    @Test
    fun verifyLivePlanBExtraMerge() = runTest {
        assumeTrue(System.getProperty("moyorie.runExtraVerify") == "true")

        val client = OkHttpClient()
        val versionTag = System.getProperty("moyorie.seedVersionTag")
            ?.takeIf { it.isNotBlank() }
            ?: run {
                val avail = StationDbEtlClient(client, userAgent = "Moyorie-ExtraVerify/0.1.0")
                    .checkLatest(includeExtra = true) as LatestCheckResult.Available
                avail.mainVersionTag
            }

        val mainZipPath = System.getProperty("moyorie.mainZipPath")?.takeIf { it.isNotBlank() }
        val mainZipBytes = if (mainZipPath != null) {
            File(mainZipPath).readBytes()
        } else {
            downloadBytes(client, "${StationDbEtlClient.DEFAULT_BASE_RAW_URL}/$versionTag/out/main/json.zip")
        }

        val extraZipPath = System.getProperty("moyorie.extraZipPath")?.takeIf { it.isNotBlank() }
        val extraZipBytes = if (extraZipPath != null) {
            File(extraZipPath).readBytes()
        } else {
            downloadBytes(client, "${StationDbEtlClient.DEFAULT_BASE_RAW_URL}/$versionTag/out/extra/json.zip")
        }

        val companyCsvPath = System.getProperty("moyorie.companyCsvPath")?.takeIf { it.isNotBlank() }
        val companyCsvText = if (companyCsvPath != null) {
            File(companyCsvPath).readText(Charsets.UTF_8)
        } else {
            runCatching {
                String(
                    downloadBytes(client, "${StationDbEtlClient.DEFAULT_BASE_RAW_URL}/$versionTag/src/company.csv"),
                    Charsets.UTF_8,
                )
            }.getOrNull()
        }

        val mainPayload = StationDbZipParser.parseZipStream(ByteArrayInputStream(mainZipBytes))
        val extraPayload = StationDbZipParser.parseZipStream(ByteArrayInputStream(extraZipBytes))
        val companyNames = companyCsvText?.let(StationDbZipParser::parseCompanyCsv).orEmpty()
        val fixedTs = releaseDateUtcMidnightMs(versionTag)

        val mainOnly = StationDbZipParser.buildMasterDataset(
            main = mainPayload,
            extra = null,
            mainVersionTag = versionTag,
            extraVersionTag = null,
            companyNames = companyNames,
            updatedAtMs = fixedTs,
        )
        val withExtra = StationDbZipParser.buildMasterDataset(
            main = mainPayload,
            extra = extraPayload,
            mainVersionTag = versionTag,
            extraVersionTag = versionTag,
            companyNames = companyNames,
            updatedAtMs = fixedTs,
        )

        // Verify Plan B invariants: main records are bit-for-bit identical in both builds.
        val mainOnlyStationsById = mainOnly.stations.associateBy { it.stationId }
        val withExtraActiveStations = withExtra.stations.filter { it.isEkimemoActive == 1 }
        assertEquals(mainOnly.stations.size, withExtraActiveStations.size)
        for (st in withExtraActiveStations) {
            assertEquals("Main station modified under Plan B: ${st.stationId}", mainOnlyStationsById[st.stationId], st)
        }

        val mainOnlyLinesById = mainOnly.lines.associateBy { it.lineId }
        val withExtraActiveLines = withExtra.lines.filter { it.isEkimemoActive == 1 }
        assertEquals(mainOnly.lines.size, withExtraActiveLines.size)
        for (ln in withExtraActiveLines) {
            assertEquals("Main line modified under Plan B: ${ln.lineId}", mainOnlyLinesById[ln.lineId], ln)
        }

        // Verify extra-only records use `extra` flag, NOT `closed`.
        val extraOnlyStations = withExtra.stations.filter { it.isEkimemoActive == 0 }
        val extraOnlyLines = withExtra.lines.filter { it.isEkimemoActive == 0 }
        assertEquals(withExtra.metadata.extraStationCount, extraOnlyStations.size)
        assertTrue(extraOnlyStations.isNotEmpty())
        assertTrue(extraOnlyLines.isNotEmpty())

        val onahama = withExtra.stations.firstOrNull { it.stationId == "20747" }
        if (onahama != null) {
            assertEquals(0, onahama.isEkimemoActive)
            assertEquals(0, onahama.isRealClosed)
        }
        val rinkai = withExtra.lines.firstOrNull { it.lineId == "2063" }
        if (rinkai != null) {
            assertEquals(0, rinkai.isEkimemoActive)
        }

        // Write into temp DB to verify Room constraints & PRAGMA quick_check & polyline round-trip
        val tempDb = File.createTempFile("extra_plan_b_", ".db")
        try {
            StationDbEtlClient.writeDatasetToStagingDb(context, tempDb, withExtra)
            val holder = StationDatabaseHolder(context, dbFile = tempDb)
            try {
                assertEquals("ok", holder.quickCheck())
                assertEquals(withExtra.stations.size, holder.withReadLockSuspend { it.countStations() })
                assertEquals(withExtra.metadata.stationCount, holder.withReadLockSuspend { it.countActiveStations() })
                assertEquals(withExtra.metadata.extraStationCount, holder.withReadLockSuspend { it.countExtraStations() })
                assertEquals(withExtra.lines.size, holder.withReadLockSuspend { it.countLines() })
                assertEquals(withExtra.polylines.size, holder.withReadLockSuspend { it.countPolylines() })
                val polys = holder.withReadLockSuspend { it.getPolylinesInBounds(-90.0, 90.0, -180.0, 180.0) }
                assertTrue(polys.any { it.encodedCoords.contains('\\') })
                for (p in polys) {
                    assertTrue(PolylineCodec.decode(p.encodedCoords).size >= 2)
                }
            } finally {
                holder.close()
            }

            println("=== PLAN B EXTRA REAL-DATA VERIFICATION PASSED ===")
            println("versionTag=$versionTag tempDbBytes=${tempDb.length()}")
            println("mainStations=${withExtra.metadata.stationCount} extraStations=${extraOnlyStations.size} total=${withExtra.stations.size}")
            println("mainLines=${withExtraActiveLines.size} extraLines=${extraOnlyLines.size} total=${withExtra.lines.size}")
            println("extraOpenStations=${extraOnlyStations.count { it.isRealClosed == 0 }}")
            println("extraLineCompanyFilled=${extraOnlyLines.count { it.companyName != null }} extraLineColorFilled=${extraOnlyLines.count { it.colorHex != null }}")
            println("stationLines=${withExtra.stationLines.size} (mainOnly=${mainOnly.stationLines.size})")
            println("polylines=${withExtra.polylines.size} (mainOnly=${mainOnly.polylines.size})")
        } finally {
            StationDatabaseHolder.deleteSidecars(tempDb)
            tempDb.delete()
        }
    }

    private fun releaseDateUtcMidnightMs(versionTag: String): Long {
        val digits = versionTag.removePrefix("v")
        val date = LocalDate.parse(digits, DateTimeFormatter.BASIC_ISO_DATE)
        return date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    }

    private fun downloadBytes(client: OkHttpClient, url: String): ByteArray {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "Moyorie-SeedBuilder/0.1.0")
            .build()
        client.newCall(req).execute().use { resp ->
            check(resp.isSuccessful) { "HTTP ${resp.code} downloading $url" }
            return resp.body.bytes()
        }
    }

    private fun findRepoRoot(): File {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            if (File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        error("Could not locate repo root (settings.gradle.kts)")
    }
}
