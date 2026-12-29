package io.github.myurar1a.moyorie.core.model

import kotlinx.serialization.Serializable

/**
 * Core station master model.
 * Logical & primary key is persistent [stationId] (station_database `id.toString()`).
 * [sourceCode] stores the dataset-local `code.toString()` for CSV resolution/debugging.
 */
@Serializable
data class Station(
    val stationId: String,
    val sourceCode: String,
    val groupCode: String? = null,
    val name: String,
    val nameKana: String,
    val searchText: String,
    val lat: Double,
    val lng: Double,
    val prefectureCode: Int,
    val isEkimemoActive: Boolean,
    val isRealClosed: Boolean,
    val primaryLineId: String,
    val primaryLineName: String,
    val lineCount: Int,
)

@Serializable
data class Line(
    val lineId: String,
    val sourceCode: String,
    val name: String,
    val nameKana: String,
    val companyName: String? = null,
    val colorHex: String? = null,
    val isEkimemoActive: Boolean,
    val activeStationCount: Int,
    val sortOrder: Int = 0,
)

@Serializable
data class StationLine(
    val stationId: String,
    val lineId: String,
    val displayOrder: Int,
    val orderInLine: Int,
)

@Serializable
data class LinePolyline(
    val id: Long = 0L,
    val lineId: String,
    val segmentIndex: Int,
    val encodedCoords: String,
    val minLat: Double,
    val maxLat: Double,
    val minLng: Double,
    val maxLng: Double,
)

@Serializable
data class DbMetadata(
    val id: Int = SINGLETON_ID,
    val versionTag: String,
    val extraVersionTag: String? = null,
    val sourceRepo: String = DEFAULT_SOURCE_REPO,
    val licenseSummary: String = DEFAULT_LICENSE_SUMMARY,
    val stationCount: Int,
    val extraStationCount: Int = 0,
    val lineCount: Int,
    val updatedAt: Long,
) {
    companion object {
        const val SINGLETON_ID = 1
        const val DEFAULT_SOURCE_REPO = "Seo-4d696b75/station_database"
        const val DEFAULT_LICENSE_SUMMARY = "CC BY-SA 4.0 (Seo-4d696b75/station_database)"
    }
}
