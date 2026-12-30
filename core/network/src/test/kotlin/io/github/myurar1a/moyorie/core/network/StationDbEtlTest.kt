package io.github.myurar1a.moyorie.core.network

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class StationDbEtlTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private lateinit var server: MockWebServer

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun buildZipBytes(entries: Map<String, String>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zos ->
            for ((path, content) in entries) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(content.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** Two stored (uncompressed) local-file entries sharing one name. */
    private fun buildDuplicateEntryZipBytes(name: String, content: String): ByteArray {
        val nameBytes = name.toByteArray(Charsets.UTF_8)
        val data = content.toByteArray(Charsets.UTF_8)
        val crc = java.util.zip.CRC32().apply { update(data) }.value
        val out = ByteArrayOutputStream()
        repeat(2) {
            val header = java.nio.ByteBuffer.allocate(30)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN)
            header.putInt(0x04034b50) // local file header signature
            header.putShort(20) // version needed
            header.putShort(0x0800) // UTF-8 filename flag
            header.putShort(0) // stored
            header.putShort(0) // mod time
            header.putShort(0x21) // mod date (1980-01-01)
            header.putInt(crc.toInt())
            header.putInt(data.size)
            header.putInt(data.size)
            header.putShort(nameBytes.size.toShort())
            header.putShort(0) // extra length
            out.write(header.array())
            out.write(nameBytes)
            out.write(data)
        }
        return out.toByteArray()
    }

    private fun mainZipBytes(): ByteArray = buildZipBytes(
        mapOf(
            "json/tree.json" to """{"ignored":true}""",
            "json/line.json" to """[
                {"code":1002,"id":585,"name":"東海道新幹線","name_kana":"とうかいどうしんかんせん","name_formal":"東海道新幹線正式","station_size":2,"company_code":3,"closed":false,"color":"#0000FF"},
                {"code":99349,"id":623,"name":"鉄道院中央本線","name_kana":"てつどういんちゅうおうほんせん","station_size":1,"closed":true}
            ]""",
            "json/station.json" to """[
                {"code":100201,"id":1,"name":"東京","original_name":"東京","name_kana":"とうきょう","closed":false,"lat":35.6812,"lng":139.7671,"prefecture":13,"lines":[1002],"attr":"eco"},
                {"code":1110107,"id":7,"name":"仁山","original_name":"仁山","name_kana":"にやま","closed":true,"lat":41.9300,"lng":140.6352,"prefecture":1,"lines":[99349],"attr":"unknown"}
            ]""",
            "json/line/1002.json" to """{
                "code":1002,"id":585,
                "station_list":[
                    {"code":100201,"id":1,"name":"東京","original_name":"東京","name_kana":"とうきょう","closed":false,"lat":35.6812,"lng":139.7671,"prefecture":13,"lines":[1002]}
                ]
            }""",
            "json/line/99349.json" to """{
                "code":99349,"id":623,
                "station_list":[
                    {"code":1110107,"id":7,"name":"仁山","original_name":"仁山","name_kana":"にやま","closed":true,"lat":41.9300,"lng":140.6352,"prefecture":1,"lines":[99349]}
                ]
            }""",
            // Note: 99349 polyline intentionally omitted (must skip cleanly).
            "json/polyline/1002.json" to """{
                "features":[
                    {"geometry":{"coordinates":[[138.91395,35.12741],[138.91367,35.12736],[138.91156,35.12702],[138.90782,35.1264],[138.90698,35.12625]]}}
                ]
            }""",
        ),
    )

    private fun extraZipBytes(): ByteArray = buildZipBytes(
        mapOf(
            "json/line.json" to """[
                {"code":1002,"id":585,"name":"東海道新幹線","name_kana":"とうかいどうしんかんせん","station_size":3,"company_code":3,"closed":false,"color":"#0000FF","extra":false},
                {"code":99349,"id":623,"name":"鉄道院中央本線","name_kana":"てつどういんちゅうおうほんせん","station_size":1,"closed":true,"extra":false},
                {"code":99234,"id":2063,"name":"福島臨海鉄道","name_kana":"ふくしまりんかいてつどう","station_size":1,"closed":false,"extra":true}
            ]""",
            // Extra deliberately tries to reorder main station's lines[] and add extra=false entry -> Plan B MUST ignore those diffs!
            "json/station.json" to """[
                {"code":100201,"id":1,"name":"東京","original_name":"東京","name_kana":"とうきょう","closed":false,"lat":35.6812,"lng":139.7671,"prefecture":13,"lines":[99349,1002],"extra":false},
                {"code":1110107,"id":7,"name":"仁山","original_name":"仁山","name_kana":"にやま","closed":true,"lat":41.9300,"lng":140.6352,"prefecture":1,"lines":[99349],"extra":false},
                {"code":9923406,"id":20747,"name":"小名浜","original_name":"小名浜","name_kana":"おなはま","closed":false,"lat":36.9471,"lng":140.9045,"prefecture":7,"lines":[99234],"attr":"heat","extra":true}
            ]""",
            "json/line/1002.json" to """{
                "code":1002,"id":585,"extra":false,
                "station_list":[
                    {"code":100201,"id":1,"name":"東京","original_name":"東京","name_kana":"とうきょう","closed":false,"lat":35.6812,"lng":139.7671,"prefecture":13,"lines":[1002],"extra":false},
                    {"code":1110107,"id":7,"name":"仁山","original_name":"仁山","name_kana":"にやま","closed":false,"lat":41.9300,"lng":140.6352,"prefecture":1,"lines":[99349],"extra":false}
                ]
            }""",
            "json/line/99234.json" to """{
                "code":99234,"id":2063,"extra":true,
                "station_list":[
                    {"code":9923406,"id":20747,"name":"小名浜","original_name":"小名浜","name_kana":"おなはま","closed":false,"lat":36.9471,"lng":140.9045,"prefecture":7,"lines":[99234],"extra":true}
                ]
            }""",
            "json/polyline/99234.json" to """{
                "features":[
                    {"geometry":{"coordinates":[[140.89,36.94],[140.91,36.95]]}}
                ]
            }""",
        ),
    )

    @Test
    fun checkLatestSendsUserAgentAndHandlesEtag304() {
        val baseUrl = server.url("/repo").toString().removeSuffix("/")
        val client = StationDbEtlClient(OkHttpClient(), userAgent = "Moyorie/test", baseRawUrl = baseUrl)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"etag-1\"")
                .setBody("""{"version":20261225,"size":5572906}"""),
        )
        val avail = client.checkLatest(includeExtra = false) as LatestCheckResult.Available
        assertEquals("v20261225", avail.mainVersionTag)
        assertEquals("\"etag-1\"", avail.mainEtag)
        assertEquals("Moyorie/test", server.takeRequest().getHeader("User-Agent"))

        server.enqueue(MockResponse().setResponseCode(304))
        val notMod = client.checkLatest(includeExtra = false, knownMainEtag = "\"etag-1\"")
        assertTrue(notMod is LatestCheckResult.NotModified)
        assertEquals("\"etag-1\"", server.takeRequest().getHeader("If-None-Match"))
    }

    @Test
    fun planBMergesOnlyExtraTruePreservingMainAndSurvivingCompanyCsvFailure() = runTest {
        val baseUrl = server.url("/repo").toString().removeSuffix("/")
        val client = StationDbEtlClient(OkHttpClient(), userAgent = "Moyorie/test", baseRawUrl = baseUrl)

        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(mainZipBytes())))
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(extraZipBytes())))
        server.enqueue(MockResponse().setResponseCode(404)) // company.csv best-effort failure -> NULL

        val staging = File(tempFolder.newFolder("etl"), "station_staging.db")
        val built = client.downloadAndBuildStagingDb(
            context = context,
            stagingFile = staging,
            versionTag = "v20261225",
            includeExtra = true,
            updatedAtMs = 1_798_156_800_000L,
        )

        // extra build carries Wikipedia attribution + disclaimer
        assertTrue(built.metadata.licenseSummary.contains("CC BY-SA 4.0"))
        assertTrue(built.metadata.licenseSummary.contains("wikipedia"))
        assertTrue(built.metadata.licenseSummary.contains("生命・安全"))
        assertEquals(
            "東海道新幹線正式",
            built.lines.first { it.lineId == "585" }.nameFormal,
        )
        assertEquals(2, built.metadata.stationCount) // main count
        assertEquals(1, built.metadata.extraStationCount) // extra-only count
        assertEquals("v20261225", built.metadata.extraVersionTag)
        assertEquals(3, built.metadata.lineCount)

        // main station #1 keeps primaryLineId=585 (NOT reordered to 623 from extra)
        val tokyo = built.stations.first { it.stationId == "1" }
        assertEquals("585", tokyo.primaryLineId)
        assertEquals(1, tokyo.lineCount)
        assertEquals(1, tokyo.isEkimemoActive)
        // Display-only attribute imported from main attr (enum-name storage).
        assertEquals("ECO", tokyo.ekimemoAttr)

        // main closed station #7 stays is_ekimemo_active=1, is_real_closed=1
        val niyama = built.stations.first { it.stationId == "7" }
        assertEquals(1, niyama.isEkimemoActive)
        assertEquals(1, niyama.isRealClosed)
        // UNKNOWN is a real imported value, distinct from NULL.
        assertEquals("UNKNOWN", niyama.ekimemoAttr)

        // extra=true && closed=false station #20747 & line #2063 MUST be is_ekimemo_active=0
        val onahama = built.stations.first { it.stationId == "20747" }
        assertEquals(0, onahama.isEkimemoActive)
        assertEquals(0, onahama.isRealClosed)
        // Extra-only stations never carry an attribute, even if present.
        assertNull(onahama.ekimemoAttr)
        val rinkai = built.lines.first { it.lineId == "2063" }
        assertEquals(0, rinkai.isEkimemoActive)
        assertNull(rinkai.colorHex)
        assertNull(rinkai.companyName)

        // main line #585 keeps active_station_count=1 (main basis)
        assertEquals(1, built.lines.first { it.lineId == "585" }.activeStationCount)

        // Backslash polyline survived Room insertion
        val holder = StationDatabaseHolder(context, dbFile = staging)
        try {
            val polys = holder.withReadLockSuspend { it.getPolylinesInBounds(35.0, 36.0, 138.0, 139.0) }
            assertEquals(1, polys.size)
            assertEquals("""iykuEesznYHv@bAdLzBjV\fD""", polys.first().encodedCoords)
            assertEquals("ok", holder.quickCheck())
            // Both main stations carry an attribute: full coverage, so no
            // same-version re-fetch is needed for attribute display.
            val coverage = holder.getEkimemoAttrCoverage()
            assertEquals(2, coverage.activeStationCount)
            assertEquals(2, coverage.attributedStationCount)
            assertTrue(coverage.hasAnyAttr)
            assertTrue(!coverage.needsSameVersionRefetch)
        } finally {
            holder.close()
        }
    }

    @Test
    fun seedBuilderCreatesMainOnlyDeterministicDatabase() = runTest {
        val outFile = File(tempFolder.newFolder("seed"), "station_seed.db")
        val fixedTs = 1_798_156_800_000L
        val companyCsv = "code,rail_code,name\n3,11,JR東海\n"
        val built = StationSeedBuilder.buildSeedFromMainZip(
            context = context,
            mainZipStream = ByteArrayInputStream(mainZipBytes()),
            outputFile = outFile,
            versionTag = "v20261225",
            fixedReleaseTimestampMs = fixedTs,
            companyCsvText = companyCsv,
        )
        assertNull(built.metadata.extraVersionTag)
        assertEquals(0, built.metadata.extraStationCount)
        assertEquals(fixedTs, built.metadata.updatedAt)
        assertEquals("JR東海", built.lines.first { it.lineId == "585" }.companyName)
        // main-only seed: sources + disclaimer, no Wikipedia attribution
        assertTrue(built.metadata.licenseSummary.contains("駅データ.jp"))
        assertTrue(!built.metadata.licenseSummary.contains("wikipedia"))
        assertTrue(outFile.isFile && outFile.length() > 0L)
    }

    @Test
    fun zipParserRejectsMissingOrDuplicateRequiredEntries() {
        assertThrows(IllegalArgumentException::class.java) {
            StationDbZipParser.parseZipStream(
                ByteArrayInputStream(buildZipBytes(mapOf("json/line.json" to "[]"))),
            )
        }
        // ZipOutputStream refuses duplicate entries itself, so hand-craft
        // two stored local-file entries with the same name to exercise the
        // parser's own duplicate check.
        val dup = buildDuplicateEntryZipBytes("json/station.json", "[]")
        assertThrows(IllegalArgumentException::class.java) {
            StationDbZipParser.parseZipStream(ByteArrayInputStream(dup))
        }
    }

    @Test
    fun buildMasterDatasetRejectsExtraCollidingWithMain() {
        val main = StationDbZipParser.parseZipStream(ByteArrayInputStream(mainZipBytes()))
        val collidingStation = RawStationDto(
            code = 999999, id = 1, name = "衝突", originalName = "衝突", nameKana = "しょうとつ",
            closed = false, lat = 35.0, lng = 139.0, prefecture = 13, lines = listOf(1002), extra = true,
        )
        val extra = ParsedDatasetPayload(
            stations = listOf(collidingStation),
            lines = emptyList(),
            lineDetailsByCode = emptyMap(),
            polylinesByLineCode = emptyMap(),
        )
        assertThrows(IllegalArgumentException::class.java) {
            StationDbZipParser.buildMasterDataset(main, extra, "v1", "v1", emptyMap(), 0L)
        }
    }

    @Test
    fun etagIsCommittedOnlyAfterSuccessfulBuildAndDatasetIsCached() = runTest {
        val baseUrl = server.url("/repo").toString().removeSuffix("/")
        val client = StationDbEtlClient(OkHttpClient(), userAgent = "Moyorie/test", baseRawUrl = baseUrl)

        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"etag-9\"")
                .setBody("""{"version":20261225,"size":5572906}"""),
        )
        val avail = client.checkLatest(includeExtra = false) as LatestCheckResult.Available
        assertEquals("\"etag-9\"", avail.mainEtag)
        server.takeRequest()

        // Before a successful build the ETag must not be sent back: a failed
        // download would otherwise look like "not modified" next time.
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("ETag", "\"etag-9\"")
                .setBody("""{"version":20261225,"size":5572906}"""),
        )
        client.checkLatest(includeExtra = false)
        assertNull(server.takeRequest().getHeader("If-None-Match"))

        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(mainZipBytes())))
        server.enqueue(MockResponse().setResponseCode(404)) // company.csv
        val staging = File(tempFolder.newFolder("etag_etl"), "station_staging.db")
        client.downloadAndBuildStagingDb(
            context = context,
            stagingFile = staging,
            versionTag = "v20261225",
            includeExtra = false,
            updatedAtMs = 1_798_156_800_000L,
        )
        server.takeRequest() // main zip
        server.takeRequest() // company.csv
        val requestsAfterBuild = server.requestCount

        // Rebuilding the same version hits the in-memory dataset cache:
        // no ZIP download, staging DB is rewritten from cache.
        val staging2 = File(tempFolder.newFolder("etag_etl2"), "station_staging.db")
        client.downloadAndBuildStagingDb(
            context = context,
            stagingFile = staging2,
            versionTag = "v20261225",
            includeExtra = false,
            updatedAtMs = 1_798_156_800_000L,
        )
        assertEquals(requestsAfterBuild, server.requestCount)
        assertTrue(staging2.isFile && staging2.length() > 0L)

        // Explicit same-version re-fetch bypasses the cache and downloads
        // the ZIP again (attribute population on a migrated database).
        server.enqueue(MockResponse().setResponseCode(200).setBody(Buffer().write(mainZipBytes())))
        server.enqueue(MockResponse().setResponseCode(404)) // company.csv
        val staging3 = File(tempFolder.newFolder("etag_etl3"), "station_staging.db")
        client.downloadAndBuildStagingDb(
            context = context,
            stagingFile = staging3,
            versionTag = "v20261225",
            includeExtra = false,
            updatedAtMs = 1_798_156_800_000L,
            forceRedownload = true,
        )
        assertEquals(requestsAfterBuild + 2, server.requestCount)
        server.takeRequest() // main zip
        server.takeRequest() // company.csv

        // After the successful build the committed ETag is sent and a 304
        // short-circuits the check.
        server.enqueue(MockResponse().setResponseCode(304))
        val notMod = client.checkLatest(includeExtra = false)
        assertTrue(notMod is LatestCheckResult.NotModified)
        assertEquals("\"etag-9\"", server.takeRequest().getHeader("If-None-Match"))
    }
}
