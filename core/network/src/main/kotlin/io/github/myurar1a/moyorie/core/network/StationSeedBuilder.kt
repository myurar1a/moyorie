package io.github.myurar1a.moyorie.core.network

import android.content.Context
import io.github.myurar1a.moyorie.core.database.station.StationDatabaseHolder
import java.io.File
import java.io.InputStream

/**
 * Deterministic seed DB generator for `assets/db/station_seed.db`.
 * Always builds from `out/main/` only with a fixed [fixedReleaseTimestampMs] for F-Droid
 * reproducible builds, using Room directly so `room_master_table.identity_hash` matches exactly.
 */
object StationSeedBuilder {
    suspend fun buildSeedFromMainZip(
        context: Context,
        mainZipStream: InputStream,
        outputFile: File,
        versionTag: String,
        fixedReleaseTimestampMs: Long,
        companyCsvText: String? = null,
    ): BuiltMasterDataset {
        val main = StationDbZipParser.parseZipStream(mainZipStream)
        val companyNames = companyCsvText?.let(StationDbZipParser::parseCompanyCsv).orEmpty()
        val dataset = StationDbZipParser.buildMasterDataset(
            main = main,
            extra = null,
            mainVersionTag = versionTag,
            extraVersionTag = null,
            companyNames = companyNames,
            updatedAtMs = fixedReleaseTimestampMs,
        )
        StationDbEtlClient.writeDatasetToStagingDb(context, outputFile, dataset)
        val checkDb = StationDatabaseHolder(context, dbFile = outputFile)
        try {
            val check = checkDb.quickCheck()
            require(check.equals("ok", ignoreCase = true)) {
                "Seed DB PRAGMA quick_check failed: $check"
            }
        } finally {
            checkDb.close()
        }
        return dataset
    }
}
