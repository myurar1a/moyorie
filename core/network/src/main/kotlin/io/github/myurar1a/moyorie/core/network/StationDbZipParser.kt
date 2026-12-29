package io.github.myurar1a.moyorie.core.network

import io.github.myurar1a.moyorie.core.database.station.DbMetadataEntity
import io.github.myurar1a.moyorie.core.database.station.LineEntity
import io.github.myurar1a.moyorie.core.database.station.LinePolylineEntity
import io.github.myurar1a.moyorie.core.database.station.StationEntity
import io.github.myurar1a.moyorie.core.database.station.StationLineEntity
import io.github.myurar1a.moyorie.core.engine.PolylineCodec
import io.github.myurar1a.moyorie.core.engine.StationSearchNormalizer
import io.github.myurar1a.moyorie.core.model.DbMetadata
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.InputStream
import java.util.zip.ZipInputStream

data class ParsedDatasetPayload(
    val stations: List<RawStationDto>,
    val lines: List<RawLineDto>,
    val lineDetailsByCode: Map<Int, RawLineDetailDto>,
    val polylinesByLineCode: Map<Int, RawPolylineCollectionDto>,
)

data class BuiltMasterDataset(
    val metadata: DbMetadataEntity,
    val lines: List<LineEntity>,
    val stations: List<StationEntity>,
    val stationLines: List<StationLineEntity>,
    val polylines: List<LinePolylineEntity>,
)

/**
 * Streaming ZIP parser & Plan-B dataset builder strictly following docs/01_station_db_mapping.md.
 *
 * Plan B rules:
 * - `out/main/json.zip` is authoritative (`is_ekimemo_active = 1`, `active_station_count` = `!closed`).
 * - When `extra` is supplied, ONLY items where `extra == true` are added (`is_ekimemo_active = 0`).
 *   NEVER derive `is_ekimemo_active` from `closed`.
 * - `main` stations' `primary_line_id` / `line_count` and `main` lines' `active_station_count`
 *   are never altered by `extra` entries.
 */
object StationDbZipParser {
    private val HEX_COLOR_REGEX = Regex("^#[0-9A-F]{6}$")
    private val json = Json { ignoreUnknownKeys = true }

    fun parseZipStream(input: InputStream): ParsedDatasetPayload {
        var stations: List<RawStationDto> = emptyList()
        var lines: List<RawLineDto> = emptyList()
        val lineDetails = HashMap<Int, RawLineDetailDto>()
        val polylines = HashMap<Int, RawPolylineCollectionDto>()

        ZipInputStream(input.buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                if (!entry.isDirectory) {
                    val name = entry.name
                    when {
                        name == "json/station.json" -> {
                            stations = json.decodeFromString(
                                ListSerializer(RawStationDto.serializer()),
                                readEntryUtf8(zis),
                            )
                        }
                        name == "json/line.json" -> {
                            lines = json.decodeFromString(
                                ListSerializer(RawLineDto.serializer()),
                                readEntryUtf8(zis),
                            )
                        }
                        name.startsWith("json/line/") && name.endsWith(".json") -> {
                            val code = name.removePrefix("json/line/").removeSuffix(".json").toIntOrNull()
                            if (code != null) {
                                lineDetails[code] = json.decodeFromString(
                                    RawLineDetailDto.serializer(),
                                    readEntryUtf8(zis),
                                )
                            }
                        }
                        name.startsWith("json/polyline/") && name.endsWith(".json") -> {
                            val code = name.removePrefix("json/polyline/").removeSuffix(".json").toIntOrNull()
                            if (code != null) {
                                polylines[code] = json.decodeFromString(
                                    RawPolylineCollectionDto.serializer(),
                                    readEntryUtf8(zis),
                                )
                            }
                        }
                        // Ignore json/tree.json, json/delaunay.json, etc.
                    }
                }
                zis.closeEntry()
            }
        }
        return ParsedDatasetPayload(
            stations = stations,
            lines = lines,
            lineDetailsByCode = lineDetails,
            polylinesByLineCode = polylines,
        )
    }

    fun parseCompanyCsv(csvText: String): Map<Int, String> {
        val result = HashMap<Int, String>()
        val lines = csvText.lineSequence().drop(1) // skip header
        for (line in lines) {
            if (line.isBlank()) continue
            val cols = line.split(',')
            val code = cols.getOrNull(0)?.trim()?.toIntOrNull() ?: continue
            val name = cols.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() && it != "NULL" } ?: continue
            result[code] = name
        }
        return result
    }

    fun buildMasterDataset(
        main: ParsedDatasetPayload,
        extra: ParsedDatasetPayload?,
        mainVersionTag: String,
        extraVersionTag: String?,
        companyNames: Map<Int, String>,
        updatedAtMs: Long,
    ): BuiltMasterDataset {
        val mainLineByCode = main.lines.associateBy { it.code }
        val mainLineIdByCode = main.lines.associate { it.code to it.id.toString() }

        // 1. Authoritative main lines
        val lineEntities = ArrayList<LineEntity>(main.lines.size + (extra?.lines?.size ?: 0))
        main.lines.forEachIndexed { sortOrder, raw ->
            val detail = main.lineDetailsByCode[raw.code]
            val activeCount = detail?.stationList?.count { !it.closed } ?: 0
            lineEntities.add(
                LineEntity(
                    lineId = raw.id.toString(),
                    sourceCode = raw.code.toString(),
                    name = raw.name,
                    nameKana = raw.nameKana,
                    companyName = raw.companyCode?.let { companyNames[it] },
                    colorHex = raw.color?.takeIf { HEX_COLOR_REGEX.matches(it) },
                    isEkimemoActive = 1,
                    activeStationCount = activeCount,
                    sortOrder = sortOrder,
                ),
            )
        }

        // 2. Authoritative main stations
        val stationEntities = ArrayList<StationEntity>(main.stations.size + (extra?.stations?.size ?: 0))
        val stationLines = ArrayList<StationLineEntity>(main.stations.size * 2)
        val mainOrderInLine = HashMap<Pair<Int, Int>, Int>()
        for ((lineCode, detail) in main.lineDetailsByCode) {
            detail.stationList.forEachIndexed { idx, st ->
                mainOrderInLine[st.code to lineCode] = idx
            }
        }

        for (raw in main.stations) {
            val primaryCode = raw.lines.first()
            val primaryLine = mainLineByCode[primaryCode]
                ?: error("Missing primary line code=$primaryCode for station id=${raw.id}")
            stationEntities.add(
                StationEntity(
                    stationId = raw.id.toString(),
                    sourceCode = raw.code.toString(),
                    groupCode = null,
                    name = raw.name,
                    nameKana = raw.nameKana,
                    searchText = StationSearchNormalizer.buildStationSearchText(raw.name, raw.originalName, raw.nameKana),
                    lat = raw.lat,
                    lng = raw.lng,
                    prefectureCode = raw.prefecture,
                    isEkimemoActive = 1,
                    isRealClosed = if (raw.closed) 1 else 0,
                    primaryLineId = primaryLine.id.toString(),
                    primaryLineName = primaryLine.name,
                    lineCount = raw.lines.size,
                ),
            )
            raw.lines.forEachIndexed { displayOrder, lineCode ->
                val lineId = mainLineIdByCode[lineCode]
                    ?: error("Missing line code=$lineCode for station id=${raw.id}")
                stationLines.add(
                    StationLineEntity(
                        stationId = raw.id.toString(),
                        lineId = lineId,
                        displayOrder = displayOrder,
                        orderInLine = mainOrderInLine[raw.code to lineCode] ?: 0,
                    ),
                )
            }
        }

        // 3. Authoritative main polylines (missing closed lines skipped cleanly)
        val polylineEntities = ArrayList<LinePolylineEntity>()
        for (rawLine in main.lines) {
            val collection = main.polylinesByLineCode[rawLine.code] ?: continue
            appendPolylines(rawLine.id.toString(), collection, polylineEntities)
        }

        // 4. Plan B: append ONLY extra == true items from out/extra/ without touching main records
        var extraStationCount = 0
        if (extra != null) {
            val combinedLineIdByCode = HashMap<Int, String>(mainLineIdByCode)
            val combinedLineNameByCode = HashMap<Int, String>(main.lines.associate { it.code to it.name })
            val extraOnlyLines = extra.lines.filter { it.extra }
            var nextSortOrder = lineEntities.size
            for (rawLine in extraOnlyLines) {
                val lid = rawLine.id.toString()
                combinedLineIdByCode[rawLine.code] = lid
                combinedLineNameByCode[rawLine.code] = rawLine.name
                lineEntities.add(
                    LineEntity(
                        lineId = lid,
                        sourceCode = rawLine.code.toString(),
                        name = rawLine.name,
                        nameKana = rawLine.nameKana,
                        companyName = rawLine.companyCode?.let { companyNames[it] },
                        colorHex = rawLine.color?.takeIf { HEX_COLOR_REGEX.matches(it) },
                        isEkimemoActive = 0, // Strictly derived from extra flag, NEVER from closed!
                        activeStationCount = 0,
                        sortOrder = nextSortOrder++,
                    ),
                )
                extra.polylinesByLineCode[rawLine.code]?.let { collection ->
                    appendPolylines(lid, collection, polylineEntities)
                }
            }

            val extraOrderInLine = HashMap<Pair<Int, Int>, Int>()
            for ((lineCode, detail) in extra.lineDetailsByCode) {
                detail.stationList.forEachIndexed { idx, st ->
                    if (st.extra) extraOrderInLine[st.code to lineCode] = idx
                }
            }

            val extraOnlyStations = extra.stations.filter { it.extra }
            for (raw in extraOnlyStations) {
                val primaryCode = raw.lines.first()
                val primaryLineId = combinedLineIdByCode[primaryCode]
                    ?: error("Missing primary line code=$primaryCode for extra station id=${raw.id}")
                val primaryLineName = combinedLineNameByCode[primaryCode]
                    ?: error("Missing primary line name code=$primaryCode for extra station id=${raw.id}")
                stationEntities.add(
                    StationEntity(
                        stationId = raw.id.toString(),
                        sourceCode = raw.code.toString(),
                        groupCode = null,
                        name = raw.name,
                        nameKana = raw.nameKana,
                        searchText = StationSearchNormalizer.buildStationSearchText(raw.name, raw.originalName, raw.nameKana),
                        lat = raw.lat,
                        lng = raw.lng,
                        prefectureCode = raw.prefecture,
                        isEkimemoActive = 0, // Strictly derived from extra flag, NEVER from closed!
                        isRealClosed = if (raw.closed) 1 else 0,
                        primaryLineId = primaryLineId,
                        primaryLineName = primaryLineName,
                        lineCount = raw.lines.size,
                    ),
                )
                raw.lines.forEachIndexed { displayOrder, lineCode ->
                    val lid = combinedLineIdByCode[lineCode] ?: return@forEachIndexed
                    stationLines.add(
                        StationLineEntity(
                            stationId = raw.id.toString(),
                            lineId = lid,
                            displayOrder = displayOrder,
                            orderInLine = extraOrderInLine[raw.code to lineCode] ?: 0,
                        ),
                    )
                }
                extraStationCount++
            }
        }

        val metadata = DbMetadataEntity(
            id = DbMetadata.SINGLETON_ID,
            versionTag = mainVersionTag,
            extraVersionTag = if (extra != null) extraVersionTag else null,
            sourceRepo = DbMetadata.DEFAULT_SOURCE_REPO,
            licenseSummary = DbMetadata.DEFAULT_LICENSE_SUMMARY,
            stationCount = main.stations.size,
            extraStationCount = extraStationCount,
            lineCount = lineEntities.size,
            updatedAt = updatedAtMs,
        )
        return BuiltMasterDataset(
            metadata = metadata,
            lines = lineEntities,
            stations = stationEntities,
            stationLines = stationLines,
            polylines = polylineEntities,
        )
    }

    private fun appendPolylines(
        lineId: String,
        collection: RawPolylineCollectionDto,
        out: MutableList<LinePolylineEntity>,
    ) {
        collection.features.forEachIndexed { segmentIndex, feature ->
            val lngLat = feature.geometry.coordinates.mapNotNull { pair ->
                if (pair.size >= 2) pair[0] to pair[1] else null
            }
            if (lngLat.size < 2) return@forEachIndexed
            val bbox = PolylineCodec.computeBoundingBoxFromGeoJsonLngLat(lngLat)
            val encoded = PolylineCodec.encodeGeoJsonLngLat(lngLat)
            out.add(
                LinePolylineEntity(
                    lineId = lineId,
                    segmentIndex = segmentIndex,
                    encodedCoords = encoded,
                    minLat = bbox.minLat,
                    maxLat = bbox.maxLat,
                    minLng = bbox.minLng,
                    maxLng = bbox.maxLng,
                ),
            )
        }
    }

    private fun readEntryUtf8(zis: ZipInputStream): String =
        zis.readBytes().toString(Charsets.UTF_8)
}
