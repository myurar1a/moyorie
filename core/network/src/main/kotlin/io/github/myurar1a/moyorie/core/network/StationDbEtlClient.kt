package io.github.myurar1a.moyorie.core.network

import android.content.Context
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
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
 */
class StationDbEtlClient(
    private val okHttpClient: OkHttpClient,
    private val userAgent: String,
    private val baseRawUrl: String = DEFAULT_BASE_RAW_URL,
) {
    private val json = Json { ignoreUnknownKeys = true }

    fun checkLatest(
        includeExtra: Boolean,
        knownMainEtag: String? = null,
        knownExtraEtag: String? = null,
    ): LatestCheckResult {
        val mainInfo = fetchLatestInfo("main/latest_info.json", knownMainEtag)
        val extraInfo = if (includeExtra) {
            fetchLatestInfo("main/latest_info.extra.json", knownExtraEtag)
        } else {
            null
        }
        if (mainInfo == null && (!includeExtra || extraInfo == null)) {
            return LatestCheckResult.NotModified
        }
        val resolvedMain = mainInfo ?: fetchLatestInfo("main/latest_info.json", null)
            ?: throw IOException("Failed to fetch latest_info.json")
        return LatestCheckResult.Available(
            mainVersionTag = "v${resolvedMain.dto.version}",
            mainSizeBytes = resolvedMain.dto.size,
            mainEtag = resolvedMain.etag,
            extraVersionTag = extraInfo?.let { "v${it.dto.version}" },
            extraSizeBytes = extraInfo?.dto?.size,
            extraEtag = extraInfo?.etag,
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

    suspend fun downloadAndBuildStagingDb(
        context: Context,
        stagingFile: File,
        versionTag: String,
        includeExtra: Boolean,
        updatedAtMs: Long,
    ): BuiltMasterDataset {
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
        return built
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
