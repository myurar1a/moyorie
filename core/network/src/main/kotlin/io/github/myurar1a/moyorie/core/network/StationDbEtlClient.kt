package io.github.myurar1a.moyorie.core.network

import android.content.Context
import io.github.myurar1a.moyorie.core.database.preferences.DeviceLocalStateDataSource
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException

sealed interface LatestCheckResult {
    data object NotModified : LatestCheckResult
    data class Available(
        val mainVersionTag: String,
        val mainSizeBytes: Long,
        val mainEtag: String?,
        val extraVersionTag: String? = null,
        val extraSizeBytes: Long? = null,
        val extraEtag: String? = null,
    ) : LatestCheckResult
}

/**
 * Low-cost, CDN-backed ETL client targeting `raw.githubusercontent.com/Seo-4d696b75/station_database`.
 *
 * Concurrency / caching:
 * - [downloadAndBuildStagingDb] calls are serialized by an internal mutex, so
 *   concurrent update requests cannot rebuild the same staging file at once.
 * - The last built dataset is cached in memory keyed by (versionTag,
 *   includeExtra); rebuilding the same version rewrites the staging DB from
 *   cache without re-downloading the ZIPs.
 * - `latest_info` ETags are only *committed* (sent as `If-None-Match` on
 *   later checks and persisted via [DeviceLocalStateDataSource]) after the
 *   corresponding version was successfully built. Committing at check time
 *   would make a failed download look like "not modified" on the next check.
 */
class StationDbEtlClient(
    private val okHttpClient: OkHttpClient,
    private val userAgent: String,
    private val baseRawUrl: String = DEFAULT_BASE_RAW_URL,
    private val deviceLocalState: DeviceLocalStateDataSource? = null,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val etlMutex = Mutex()

    private data class CachedLatest(val etag: String?, val dto: LatestInfoDto) {
        val versionTag: String get() = "v${dto.version}"
    }

    @Volatile private var committedMain: CachedLatest? = null
    @Volatile private var committedExtra: CachedLatest? = null
    @Volatile private var pendingMain: CachedLatest? = null
    @Volatile private var pendingExtra: CachedLatest? = null

    private data class DatasetKey(val versionTag: String, val includeExtra: Boolean)

    @Volatile private var cachedDataset: Pair<DatasetKey, BuiltMasterDataset>? = null

    fun checkLatest(
        includeExtra: Boolean,
        knownMainEtag: String? = null,
        knownExtraEtag: String? = null,
    ): LatestCheckResult {
        val mainEtagToSend = knownMainEtag ?: committedMain?.etag
        val extraEtagToSend = knownExtraEtag ?: committedExtra?.etag
        val mainInfo = fetchLatestInfo("main/latest_info.json", mainEtagToSend)
        val extraInfo = if (includeExtra) {
            fetchLatestInfo("main/latest_info.extra.json", extraEtagToSend)
        } else {
            null
        }
        if (mainInfo == null && (!includeExtra || extraInfo == null)) {
            return LatestCheckResult.NotModified
        }
        // A 304 for one side means "unchanged since the committed ETag"; reuse
        // the committed DTO instead of refetching it unconditionally. Only an
        // explicitly supplied ETag with no cached DTO needs the refetch.
        val resolvedMain = mainInfo
            ?: committedMain?.let { LatestInfoResponse(it.dto, it.etag) }
            ?: fetchLatestInfo("main/latest_info.json", null)
            ?: throw IOException("Failed to fetch latest_info.json")
        val resolvedExtra = if (!includeExtra) {
            null
        } else {
            extraInfo ?: committedExtra?.let { LatestInfoResponse(it.dto, it.etag) }
        }
        if (mainInfo != null) {
            pendingMain = CachedLatest(mainInfo.etag, mainInfo.dto)
        }
        if (extraInfo != null) {
            pendingExtra = CachedLatest(extraInfo.etag, extraInfo.dto)
        }
        return LatestCheckResult.Available(
            mainVersionTag = "v${resolvedMain.dto.version}",
            mainSizeBytes = resolvedMain.dto.size,
            mainEtag = resolvedMain.etag,
            extraVersionTag = resolvedExtra?.let { "v${it.dto.version}" },
            extraSizeBytes = resolvedExtra?.dto?.size,
            extraEtag = resolvedExtra?.etag,
        )
    }

    fun fetchCompanyNamesBestEffort(versionTag: String): Map<Int, String> = runCatching {
        val request = Request.Builder()
            .url("$baseRawUrl/$versionTag/src/company.csv")
            .header("User-Agent", userAgent)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return@use emptyMap()
            val body = response.body.string()
            StationDbZipParser.parseCompanyCsv(body)
        }
    }.getOrDefault(emptyMap())

    /**
     * Downloads [versionTag] and builds the staging DB.
     *
     * Rebuilding the same version normally reuses the in-memory dataset
     * cache without re-downloading. Pass [forceRedownload] for an explicit
     * same-version re-fetch (e.g. populating `stations.ekimemo_attr` on a
     * database migrated from schema v2, where the caller has already
     * decided via `EkimemoAttrCoverage.needsSameVersionRefetch` that the
     * user asked for it): the ZIPs are downloaded again even when cached.
     * The caller is responsible for swapping the staging DB in via
     * `StationDatabaseHolder.swapFromStaging`, and for not skipping this
     * call just because the installed version already matches.
     */
    suspend fun downloadAndBuildStagingDb(
        context: Context,
        stagingFile: File,
        versionTag: String,
        includeExtra: Boolean,
        updatedAtMs: Long,
        forceRedownload: Boolean = false,
    ): BuiltMasterDataset = etlMutex.withLock {
        primeCommittedEtagesFromStore()
        val key = DatasetKey(versionTag, includeExtra)
        cachedDataset?.takeIf { !forceRedownload && it.first == key }?.let { (_, built) ->
            writeDatasetToStagingDb(context, stagingFile, built)
            commitPendingEtages(versionTag, includeExtra)
            return@withLock built
        }
        val mainPayload = downloadZip("$baseRawUrl/$versionTag/out/main/json.zip")
        val extraPayload = if (includeExtra) {
            downloadZip("$baseRawUrl/$versionTag/out/extra/json.zip")
        } else {
            null
        }
        val companyNames = fetchCompanyNamesBestEffort(versionTag)
        val built = StationDbZipParser.buildMasterDataset(
            main = mainPayload,
            extra = extraPayload,
            mainVersionTag = versionTag,
            extraVersionTag = if (includeExtra) versionTag else null,
            companyNames = companyNames,
            updatedAtMs = updatedAtMs,
        )
        writeDatasetToStagingDb(context, stagingFile, built)
        cachedDataset = key to built
        commitPendingEtages(versionTag, includeExtra)
        built
    }

    private suspend fun primeCommittedEtagesFromStore() {
        val store = deviceLocalState ?: return
        if (committedMain != null && committedExtra != null) return
        runCatching {
            val state = store.get()
            // The persisted ETag is only trusted together with its version
            // tag; synthesize the DTO from the tag (size is informational).
            if (committedMain == null) {
                val version = state.stationDbMainEtagVersionTag
                    ?.removePrefix("v")?.toIntOrNull()
                if (version != null && !state.stationDbMainEtag.isNullOrBlank()) {
                    committedMain = CachedLatest(
                        state.stationDbMainEtag,
                        LatestInfoDto(version = version, size = 0L),
                    )
                }
            }
            if (committedExtra == null) {
                val version = state.stationDbExtraEtagVersionTag
                    ?.removePrefix("v")?.toIntOrNull()
                if (version != null && !state.stationDbExtraEtag.isNullOrBlank()) {
                    committedExtra = CachedLatest(
                        state.stationDbExtraEtag,
                        LatestInfoDto(version = version, size = 0L),
                    )
                }
            }
        }
    }

    private suspend fun commitPendingEtages(versionTag: String, includeExtra: Boolean) {
        pendingMain?.takeIf { it.versionTag == versionTag }?.let { committedMain = it }
        if (includeExtra) {
            pendingExtra?.takeIf { it.versionTag == versionTag }?.let { committedExtra = it }
        }
        val store = deviceLocalState ?: return
        runCatching {
            store.updateStationDbEtages(
                mainEtag = committedMain?.etag,
                mainVersionTag = committedMain?.versionTag,
                extraEtag = committedExtra?.etag,
                extraVersionTag = committedExtra?.versionTag,
            )
        }
    }

    private fun downloadZip(url: String): ParsedDatasetPayload {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        okHttpClient.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} downloading $url")
            }
            return StationDbZipParser.parseZipStream(response.body.byteStream())
        }
    }

    private fun fetchLatestInfo(path: String, etag: String?): LatestInfoResponse? {
        val reqBuilder = Request.Builder()
            .url("$baseRawUrl/$path")
            .header("User-Agent", userAgent)
        if (!etag.isNullOrBlank()) {
            reqBuilder.header("If-None-Match", etag)
        }
        okHttpClient.newCall(reqBuilder.build()).execute().use { response ->
            if (response.code == 304) return null
            if (!response.isSuccessful) {
                throw IOException("HTTP ${response.code} fetching $path")
            }
            val body = response.body.string()
            val dto = json.decodeFromString(LatestInfoDto.serializer(), body)
            return LatestInfoResponse(dto = dto, etag = response.header("ETag"))
        }
    }

    private data class LatestInfoResponse(val dto: LatestInfoDto, val etag: String?)

    companion object {
        const val DEFAULT_BASE_RAW_URL = "https://raw.githubusercontent.com/Seo-4d696b75/station_database"

        suspend fun writeDatasetToStagingDb(
            context: Context,
            stagingFile: File,
            dataset: BuiltMasterDataset,
        ) {
            val db = StationDatabaseHolder.openStagingBuilder(context, stagingFile)
            try {
                // Uses Room parameterized bindings so backslashes in encoded_coords are safe.
                db.stationDao().replaceAll(
                    metadata = dataset.metadata,
                    lines = dataset.lines,
                    stations = dataset.stations,
                    stationLines = dataset.stationLines,
                    polylines = dataset.polylines,
                )
            } finally {
                db.close()
            }
        }
    }
}
