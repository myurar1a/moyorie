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
    /** Ekimemo attribute for display only; null when absent upstream. */
    val ekimemoAttr: EkimemoAttr? = null,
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
    /** Formal line name for search; null when upstream omits it (= [name]). */
    val nameFormal: String? = null,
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

        // CC BY-SA 4.0 attribution + disclaimer. Must stay in sync with
        // docs/01_station_db_mapping.md (sources) and AGENTS.md rule 3.
        const val DEFAULT_LICENSE_SUMMARY =
            "CC BY-SA 4.0 (Seo-4d696b75/station_database)。" +
                "出典: 駅データ.jp、【駅メモ！】駅の思い出、国土数値情報。" +
                "正確性は保証されず、生命・安全に関わる用途には使用できません。"
        const val EXTRA_LICENSE_SUMMARY =
            "CC BY-SA 4.0 (Seo-4d696b75/station_database)。" +
                "出典: 駅データ.jp、【駅メモ！】駅の思い出、国土数値情報、" +
                "wikipedia - 日本の廃止鉄道路線。" +
                "正確性は保証されず、生命・安全に関わる用途には使用できません。"

        fun licenseSummary(includeExtra: Boolean): String =
            if (includeExtra) EXTRA_LICENSE_SUMMARY else DEFAULT_LICENSE_SUMMARY
    }
}
