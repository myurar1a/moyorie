package io.github.myurar1a.moyorie.core.network

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class LatestInfoDto(
    val version: Int,
    val size: Long,
)

@Serializable
data class RawStationDto(
    val code: Int,
    val id: Int,
    val name: String,
    @SerialName("original_name") val originalName: String,
    @SerialName("name_kana") val nameKana: String,
    val closed: Boolean,
    val lat: Double,
    val lng: Double,
    val prefecture: Int,
    val lines: List<Int>,
    /**
     * Station-memory attribute, display purposes only. Present on every
     * main-dataset station (`eco` / `heat` / `cool` / `unknown`); omitted
     * for extra-only stations. Validate via [EkimemoAttrParser] before use.
     */
    val attr: String? = null,
    val extra: Boolean = false,
)

@Serializable
data class RawLineDto(
    val code: Int,
    val id: Int,
    val name: String,
    @SerialName("name_kana") val nameKana: String,
    @SerialName("name_formal") val nameFormal: String? = null,
    @SerialName("station_size") val stationSize: Int,
    @SerialName("company_code") val companyCode: Int? = null,
    val closed: Boolean,
    val color: String? = null,
    val extra: Boolean = false,
)

@Serializable
data class RawLineDetailDto(
    val code: Int,
    val id: Int,
    @SerialName("station_list") val stationList: List<RawStationDto>,
    val extra: Boolean = false,
)

@Serializable
data class RawPolylineCollectionDto(
    val features: List<RawPolylineFeatureDto>,
)

@Serializable
data class RawPolylineFeatureDto(
    val geometry: RawPolylineGeometryDto,
)

@Serializable
data class RawPolylineGeometryDto(
    val coordinates: List<List<Double>>,
)
